# 后端认证设计 v2.1

## 文档状态

- 状态：已确认，等待在 `feature/backend-auth` 实施
- 日期：2026-07-18
- 适用范围：`backend/`
- 技术路线：Kotlin、Spring Boot、Spring Security、PostgreSQL、Flyway

本文是认证功能的正式设计基线，不表示相关功能已经实现。当前代码仍没有正式的注册、登录、Spring Security 身份认证和用户级授权；`TransactionService` 与 `BudgetService` 仍依赖原型用户 `default_user`。实施必须以本文为准，并保持现有健康检查、账单和预算成功 API 契约兼容。

## 1. 背景与目标

当前后端已经具备 Spring MVC、Spring Data JPA、PostgreSQL、Flyway、统一 `ApiErrorResponse` 和数据库集成测试基础，但认证尚未实现。`users` 表只有用户名、密码哈希、昵称和创建时间，业务服务以硬编码 `default_user` 读写数据，无法提供真实用户身份和所有权隔离。

首版认证的目标是：

1. 提供注册、邮箱验证码、用户名或邮箱登录、刷新 Token、当前设备退出、全部设备退出、修改密码、忘记密码、重置密码和获取当前用户。
2. 使用 15 分钟、RS256 签名的短期无状态 JWT Access Token 保护业务 API。
3. 使用 PostgreSQL 持久化多设备 Session 和严格轮换的 30 天不透明 Refresh Token。
4. 在退出、改密、重置密码或禁用账号后立即终止 Session 与 Refresh Token 的继续使用，同时明确接受已签发 Access Token 最多 15 分钟的延迟失效。
5. 让所有业务数据访问从可信认证上下文取得 `userId`，消除对 `default_user` 的运行时依赖。
6. 使用 Argon2id、邮箱验证码保护、通用错误、基础限流和秘密日志规则建立首版安全边界。
7. 保留可替换接口，使 SMTP 测试和后续 Redis 限流实现不侵入业务服务。

## 2. 非目标

本设计不包含以下工作：

- 不修改 Android、Room 或现有 Android 网络层。
- 不引入 Redis；PostgreSQL 是 Session 与 Refresh Token 的事实源。
- 不引入 AI 功能。
- 不提供公开的账号冻结或禁用接口；`DISABLED` 仅定义内部安全事件语义。
- 不设计角色、管理员后台、MFA、第三方登录、OAuth 授权服务器或跨服务单点登录。
- 不修改 Flyway `V1` 至 `V3`，不在本次文档工作中创建 `V4`。
- 不改变现有健康检查、transaction 或 budget 的成功路径、成功状态码和成功响应结构。
- 不实现 Access Token 的逐请求数据库撤销检查，也不在首版加入无实际用途的 `tokenVersion` 或 `ver` Claim。
- 不在首版实现 Refresh Token 宽限窗口、重复返回上一次 Token 或刷新结果幂等缓存。

## 3. 总体架构

### 3.1 组件与职责

```text
Android
  │  HTTPS（本地开发可使用 localhost / 10.0.2.2 HTTP）
  ▼
Spring Security Filter Chain
  ├─ 公开认证端点：注册、验证码、登录、刷新、忘记/重置密码
  ├─ JwtDecoder：固定 RS256，验证签名、Header 与 Claims
  ├─ AuthenticationEntryPoint / AccessDeniedHandler：统一 ApiErrorResponse
  └─ 受保护端点：从 JWT sub 建立认证主体
           │
           ▼
CurrentUserProvider
  └─ 只从已验证的 SecurityContext 读取 userId
           │
           ├─ AuthService / SessionService / TokenService
           │    ├─ PasswordHasher（Argon2id）
           │    ├─ EmailSender（Spring Mail / FakeEmailSender）
           │    └─ AuthRateLimiter（首版 PostgreSQL）
           │
           └─ TransactionService / BudgetService / Category 访问
                    │
                    ▼
                PostgreSQL
```

Controller 只负责 HTTP 映射、DTO 校验和响应转换；Service 负责业务规则与事务；Repository 负责查询、行锁和持久化。Controller 不直接访问 Repository，持久化 Entity 不作为请求 DTO。

### 3.2 有状态与无状态边界

- 普通受保护业务请求只验证 JWT 签名、固定算法、Header 和必需 Claims，然后以 `sub=userId` 做所有权隔离。
- 普通业务请求不查询 Session、Refresh Token、`tokenVersion` 或 `userStatus`。
- 注册、登录、刷新、退出、改密、重置密码和账号禁用属于认证状态变更，可以并且必须访问 PostgreSQL。
- PostgreSQL 保存用户、Session、Refresh Token、验证码挑战和限流桶，是首版认证状态的事实源。
- 后续即使以 Redis 优化秒级撤销或限流，PostgreSQL 仍是 Session 与 Refresh Token 的事实源。

## 4. 身份标识与密码

### 4.1 注册字段与规范化

注册请求包含：

| 字段 | 规则 |
| --- | --- |
| `username` | 必填，去除首尾空白后 3–50 个 Unicode code point，不得包含 `@` |
| `email` | 必填，去除首尾空白后最多 254 个字符，必须通过语法校验 |
| `password` | 必填，10–128 个 Unicode code point，不去除空白、不做 Unicode 规范化 |
| `nickname` | 可选；提供时去除首尾空白后为 1–50 个字符 |

`usernameNormalized` 使用 `NFKC`、去除首尾空白并以 `Locale.ROOT` 小写化。`emailNormalized` 使用去除首尾空白并以 `Locale.ROOT` 小写化，不做提供商特有的点号删除、别名折叠或域外规则。登录、注册、重发验证码和密码重置必须复用同一规范化实现。

用户名禁止包含 `@`，因此登录标识包含 `@` 时按邮箱处理，否则按用户名处理，不产生用户名/邮箱歧义。

### 4.2 密码存储

- 密码只保存 Argon2id 编码结果，不保存明文、可逆密文或快速哈希。
- 首版参数下限为：内存 19 MiB、迭代 2 次、并行度 1、随机盐至少 16 字节、输出至少 32 字节；部署前可以在目标硬件上提高成本，但不得低于该下限。
- 编码字符串必须携带算法版本、参数和盐，以支持验证与未来重哈希。
- 不设置强制大写、小写、数字或特殊字符组合规则。
- 为抵御超长输入造成的资源消耗，在执行 Argon2id 前先执行 128 code point 的上限校验。
- 登录失败时，对不存在的账号也执行等价成本的预生成伪哈希校验路径，减少基于响应时间的账号枚举。

## 5. Access Token

### 5.1 格式与签名

Access Token 是有效期 15 分钟的短期无状态 JWT，使用 RS256 签名。私钥只供签发端使用，公钥供验证端使用；密钥材料通过受控运行环境注入，不进入代码仓库、响应或日志。

JWT Header：

| 字段 | 值与校验 |
| --- | --- |
| `alg` | 必须为 `RS256`；验证器固定配置 RS256，不根据 Header 动态选择算法 |
| `typ` | 必须为 `at+jwt` |
| `kid` | 必填，必须命中受信任 RSA 公钥集合；只用于选择同算法密钥，不改变算法 |

JWT Claims：

| Claim | 含义与校验 |
| --- | --- |
| `iss` | 必填，必须与当前环境配置的发行者完全一致 |
| `aud` | 必填，必须包含当前 API 的受众 |
| `sub` | 必填，不可变 `userId` 的十进制字符串表示 |
| `sid` | 必填，签发该 Token 的 Session ID |
| `jti` | 必填，每个 Access Token 唯一的随机 ID |
| `iat` | 必填，签发时间，不得明显晚于服务器当前时间 |
| `nbf` | 必填，在允许时钟偏差后必须已经生效 |
| `exp` | 必填，等于签发时间加 15 分钟 |
| `scope` | 必填，空格分隔字符串；首版为 `account:read account:write` |

允许的时钟偏差固定为 30 秒。验证器必须校验签名、`alg`、`typ`、`kid`、`iss`、`aud`、`sub`、`sid`、`jti`、`iat`、`nbf`、`exp` 和 `scope`；缺失、格式错误、未知密钥、错误受众、错误发行者、未生效或过期均以统一 401 拒绝。

### 5.2 失效语义

退出、修改密码、重置密码或禁用账号时：

- 对应 Session 和 Refresh Token 在 PostgreSQL 中立即失效。
- 已经签发的 Access Token不做 PostgreSQL 每请求撤销检查，仍可能继续有效，最长不超过其 15 分钟生命周期。
- 因此不得把上述事件描述为“所有 Token 立即失效”。

如果未来风险评估要求秒级撤销，可在 Redis 阶段增加 `sid`/`jti` denylist 或用户版本缓存。该能力不改变 PostgreSQL 作为 Session 与 Refresh Token 事实源的地位，也不得在首版 JWT 中预放没有实际校验用途的版本 Claim。

### 5.3 业务所有权

`CurrentUserProvider` 从已验证的 `SecurityContext` 读取 `sub` 并转换为 `userId`，不从客户端请求字段接受用户 ID，也不为普通业务请求查询用户或 Session。

所有账单、预算和用户分类查询、更新、删除都必须在 Repository 查询条件中包含当前 `userId`。跨用户 ID 与不存在的 ID 统一返回 404，不能先全局查询再在 Service 中暴露“存在但无权访问”。

## 6. Session 与 Refresh Token

### 6.1 Session

系统支持每个用户拥有多个设备 Session。登录成功创建一个新 Session；设备标识由 Android 生成高熵稳定随机值，服务端只保存其 SHA-256 哈希，不保存原始 `deviceId`。

Session 记录：

- `id`
- `userId`
- `deviceIdHash`
- `deviceName`
- `createdAt`
- `lastUsedAt`
- `expiresAt`
- `revokedAt`
- `revokeReason`

Session 采用 30 天滑动有效期：登录时 `expiresAt=now+30d`，每次成功刷新时更新 `lastUsedAt` 并把 `expiresAt` 延长到 `now+30d`。被撤销的 Session 不得恢复。

`lastUsedAt` 只在创建 Session 和成功刷新时更新，不因普通业务请求写库；它表示最近一次认证续期时间，不是逐请求活动时间。

`revokeReason` 至少支持 `LOGOUT`、`LOGOUT_ALL`、`PASSWORD_CHANGED`、`PASSWORD_RESET`、`ACCOUNT_DISABLED`、`REFRESH_TOKEN_REUSE` 和 `EXPIRED`。

### 6.2 Refresh Token 格式与存储

Refresh Token 是 30 天有效的不透明随机凭据：

```text
rt_<tokenId>.<secret>
```

- `tokenId` 是不可预测的 UUID。
- `secret` 由密码学安全随机数生成器产生，原始随机量至少 32 字节，以 URL-safe Base64 无填充编码。
- 数据库以 `tokenId` 作为 `refresh_tokens.id` 主键，不再建立重复的 UNIQUE。
- 数据库只保存 `SHA-256(secret)`，不保存完整 Token 或明文 secret。
- 服务端按 `tokenId` 查询后，以常量时间比较请求 secret 的 SHA-256 值。
- Refresh Token 不出现在 URL、日志、异常、指标标签或持久化审计文本中。

Refresh Token 状态至少包括 `ACTIVE`、`USED` 和 `REVOKED`。每条记录关联一个 Session，并保存 `createdAt`、`expiresAt`、`usedAt`、`revokedAt` 和 `replacedBy`。`replacedBy` 指向后继 Token，构成可审计的轮换链。

### 6.3 严格轮换事务

每次刷新必须轮换 Refresh Token。事务顺序固定为：

1. 解析格式并取得 `tokenId`；格式错误直接返回统一 401。
2. 执行账号/Session 标识维度和 IP 维度限流。
3. 开启数据库事务，以 `SELECT ... FOR UPDATE` 等价行锁读取旧 Token。
4. 在判断 Token 状态前先常量时间验证 secret；错误 secret 不触发 Session 撤销，避免利用已知 `tokenId` 制造拒绝服务。
5. 校验 Session 未撤销且未过期、用户为 `ACTIVE`、旧 Token 未过期。
6. 若旧 Token 为 `ACTIVE`，把它更新为 `USED`，插入同 Session 的新 `ACTIVE` Token，设置 `replacedBy`，更新 Session 的 `lastUsedAt` 与 `expiresAt`，再提交事务。
7. 事务提交后返回新的 Access Token 和新的 Refresh Token；旧 Token 永远不再恢复为 `ACTIVE`。

同一个旧 Token 的并发刷新通过行锁串行化。第一个事务成功后，第二个事务读取到 `USED`，必须按重复使用处理，因此同一个旧 Token 只能成功刷新一次。数据库 partial unique index 保证每个 Session 最多一个 `ACTIVE` Refresh Token，但它只是并发安全的最终约束，不能替代事务和行锁。

### 6.4 重复使用与响应丢失

当 secret 正确的 `USED` Token 再次出现时，服务端视为可能泄露：

1. 在事务内撤销该 Session。
2. 撤销该 Session 当前 `ACTIVE` Refresh Token。
3. 以 `REFRESH_TOKEN_REUSE` 记录原因。
4. 返回统一 401，要求重新登录。

Android 认证分支必须对刷新实现 single-flight，使同一进程内的并发 401 只触发一个刷新请求；普通网络自动重试器不得重试刷新请求。

single-flight 不能解决“服务端已提交轮换但响应在网络中丢失”的情况。客户端重试旧 Token 时会触发重复使用检测并撤销 Session。首版明确选择安全失败并要求重新登录，不返回已经签发过的 secret。宽限窗口、重复返回上一轮 Token 和刷新结果幂等缓存仅在 Redis 阶段且有明确用户体验证据时引入。

### 6.5 保留与清理

每个 Refresh Token 的 `expiresAt` 在签发时确定，此后不可因轮换、使用或撤销而延长或改写。保留与清理规则如下：

- `ACTIVE`、`USED` 和 `REVOKED` Token 在各自原始 `expiresAt` 之前都不得删除。特别是 `USED` Token 必须保留到原始过期时间，以支持完整的重复使用检测。
- Token 到达原始 `expiresAt` 后，可以由受控的 PostgreSQL 定时清理任务删除；首版不设计或依赖 Redis 清理方案。
- `replacedBy` 是前驱 Token 指向后继 Token 的自引用外键。清理轮换链时必须先删除已满足保留期限的前驱，再删除其后继，或在同一事务中以等价方式先解除已满足保留期限记录的引用；不得通过级联删除尚未到期的 Token。
- 清理任务必须在事务中按确定顺序处理引用关系，并在并发刷新或撤销期间使用必要的行锁，避免删除仍参与状态转换的记录。
- 已撤销或已过期 Session 不能先于其关联 Refresh Token 删除。只有该 Session 的全部 Refresh Token 都已到达各自原始 `expiresAt` 并按上述规则完成清理后，Session 才可以由受控任务删除。

## 7. 用户状态与安全事件

用户状态：

| 状态 | 语义 |
| --- | --- |
| `PENDING_VERIFICATION` | 已注册但邮箱未验证，不能登录或刷新 |
| `ACTIVE` | 可以登录、刷新和访问受保护资源 |
| `DISABLED` | 被内部安全或运营流程禁用，不能登录或刷新 |
| `LEGACY` | 历史原型用户，不能登录或刷新 |

登录和刷新必须读取并检查用户状态。普通业务请求不做 `userStatus` 数据库查询；禁用账号时通过撤销所有 Session 和 Refresh Token 阻止继续刷新，已签发 Access Token 最多延迟 15 分钟失效。

首版不暴露公开的禁用、冻结或恢复账号 API。内部禁用动作必须在一个事务中更新用户状态并撤销该用户全部 Session 与 Refresh Token。

## 8. 数据模型与 V4 迁移设计

实施阶段新增 `V4__Add_Authentication_Schema.sql`，本次只记录其设计，不创建迁移。

### 8.1 `users`

在现有字段基础上增加或调整：

| 列 | 约束与说明 |
| --- | --- |
| `username_normalized` | 非空，数据库唯一约束 |
| `email` | 新用户非空；`LEGACY` 可为空 |
| `email_normalized` | 新用户非空；数据库唯一约束；`LEGACY` 可为空 |
| `email_verified_at` | 可空 |
| `account_status` | 非空，枚举检查约束 |
| `password_changed_at` | 非空；注册时等于创建时间 |
| `updated_at` | 非空 |

数据库约束必须保证：

- `username_normalized` 唯一。
- `email_normalized` 唯一；PostgreSQL 唯一约束允许 `LEGACY` 的空邮箱。
- `PENDING_VERIFICATION`、`ACTIVE`、`DISABLED` 用户必须有 email 与 `email_normalized`。
- 用户名不得包含 `@`。
- `ACTIVE` 用户必须有 `email_verified_at`。

应用层可以在插入前检查冲突以改善正常路径，但数据库唯一约束是并发安全的最终保证。唯一约束冲突必须捕获并转换为受控、通用 409，不能返回 500、约束名、SQL 或数据库细节。

### 8.2 `auth_sessions`

| 列 | 说明 |
| --- | --- |
| `id` | UUID 主键 |
| `user_id` | 外键指向 `users.id`，非空 |
| `device_id_hash` | SHA-256，非空 |
| `device_name` | 清理控制字符后最多 100 字符，非空 |
| `created_at` | 非空 |
| `last_used_at` | 非空 |
| `expires_at` | 非空 |
| `revoked_at` | 可空 |
| `revoke_reason` | 可空，撤销时非空 |

为 `user_id` 和活跃 Session 查询建立普通索引。

### 8.3 `refresh_tokens`

| 列 | 说明 |
| --- | --- |
| `id` | UUID 主键；不增加重复 UNIQUE |
| `session_id` | 外键指向 `auth_sessions.id`，非空，删除行为为 `RESTRICT` |
| `secret_hash` | 32 字节 SHA-256，非空 |
| `status` | `ACTIVE`、`USED` 或 `REVOKED` |
| `created_at` | 非空 |
| `expires_at` | 非空，签发后不可变 |
| `used_at` | 可空 |
| `revoked_at` | 可空 |
| `replaced_by` | 可空，自引用后继 Token；不得级联删除尚未到期记录 |

必须创建 PostgreSQL partial unique index：

```sql
CREATE UNIQUE INDEX uq_refresh_tokens_one_active_per_session
    ON refresh_tokens (session_id)
    WHERE status = 'ACTIVE';
```

该索引阻止同一 Session 出现两个 `ACTIVE` Refresh Token；刷新业务仍必须使用事务和行锁。

### 8.4 `auth_challenges`

| 列 | 说明 |
| --- | --- |
| `id` | UUID 主键 |
| `user_id` | 外键指向 `users.id`，非空 |
| `type` | `EMAIL_VERIFICATION` 或 `PASSWORD_RESET` |
| `code_mac` | `HMAC-SHA256` 输出，非空 |
| `created_at` | 非空 |
| `expires_at` | 非空 |
| `attempt_count` | 非空，初始 0 |
| `last_sent_at` | 非空 |
| `consumed_at` | 可空 |

验证码是含前导零的 6 位数字，由密码学安全随机数生成器均匀产生。服务端使用环境变量 `AUTH_CODE_PEPPER` 对稳定编码的 `challengeId || type || code` 计算 HMAC-SHA256；不保存明文验证码或普通 SHA-256。验证码有效期 10 分钟、最短重发间隔 60 秒、每个 challenge 最多失败 5 次。重发成功创建新挑战并使该用户同类型旧的未消费挑战失效。

`AUTH_CODE_PEPPER` 是必需秘密，缺失时应用拒绝启动；它不进入数据库、邮件日志或错误响应。

### 8.5 `auth_rate_limit_buckets`

限流持久化至少记录：

- `action`
- `dimension`（`IDENTIFIER` 或 `IP`）
- `key_mac`
- `window_started_at`
- `request_count`
- `expires_at`

账号、邮箱、Session 标识和 IP 在写入前使用独立环境秘密 `AUTH_RATE_LIMIT_PEPPER` 做 HMAC-SHA256，不保存原值。Bucket 更新必须是原子操作，避免并发请求绕过限制。过期 Bucket 可由受控清理任务删除。验证码的 5 次失败上限不写入限流 Bucket，而由 `auth_challenges.attempt_count` 和挑战状态原子地保证。

### 8.6 `default_user` 迁移

V4 对已经存在的 `default_user`：

- 标记为 `LEGACY`。
- 保留原用户名和历史主键关系。
- 不伪造邮箱或邮箱验证时间。
- 不允许登录或刷新。
- 历史账单、预算和其他关联数据继续以该 `userId` 隔离，不能自动归属给新用户。

`LEGACY_DEFAULT_USER_REMOVAL` 是正式发布前必须完成的发布清单项：确认历史数据处置策略后才能删除或迁移。V4 和认证实施不得自动删除该用户或其历史数据。

## 9. 邮件与验证码

### 9.1 EmailSender 边界

业务层只依赖：

```text
EmailSender
  sendVerificationCode(email, code)
  sendPasswordResetCode(email, code)
```

生产实现使用 Spring Mail/SMTP；测试注入 `FakeEmailSender`，记录发送意图而不访问网络。SMTP 主机、账号和密码由运行环境提供，密码不得出现在配置仓库、异常或日志。

### 9.2 注册邮件失败

注册时先在数据库事务中保存 `PENDING_VERIFICATION` 用户和挑战，提交后再调用 EmailSender。发送失败时：

- 保留用户和挑战，不回滚、不删除用户。
- 返回受控 503 `EMAIL_DELIVERY_UNAVAILABLE`。
- 用户可以通过重发验证码继续流程。
- 日志只记录内部事件 ID 和安全异常分类，不记录验证码、请求体或完整邮箱。

### 9.3 忘记密码防枚举

忘记密码无论邮箱是否存在、用户状态是否允许重置、邮件是否发送成功，都返回相同的 202、相同响应体，并采用近似一致的处理路径。不存在的邮箱不创建挑战；发送失败只形成安全内部遥测，不改变外部响应。

## 10. API 契约

所有请求和响应使用 JSON；`204 No Content` 没有响应体。除注册初次邮件发送失败外，邮件相关公开端点使用通用响应避免账号枚举。

### 10.1 通用响应模型

`UserResponse`：

```json
{
  "id": "123",
  "username": "alice",
  "email": "alice@example.com",
  "nickname": "Alice",
  "accountStatus": "ACTIVE",
  "emailVerifiedAt": "2026-07-18T08:00:00Z"
}
```

`AuthTokenResponse`：

```json
{
  "tokenType": "Bearer",
  "accessToken": "<jwt>",
  "accessTokenExpiresInSeconds": 900,
  "refreshToken": "<opaque-token>",
  "refreshTokenExpiresInSeconds": 2592000,
  "sessionId": "<uuid>",
  "user": {
    "id": "123",
    "username": "alice",
    "email": "alice@example.com",
    "nickname": "Alice",
    "accountStatus": "ACTIVE",
    "emailVerifiedAt": "2026-07-18T08:00:00Z"
  }
}
```

`ApiErrorResponse` 沿用现有字段：`timestamp`、`status`、`code`、`error`、`message`、`fieldErrors`。任何响应都不得回显密码、验证码或 Token。

### 10.2 端点

| 方法与路径 | 认证 | 请求 | 成功响应 | 关键失败 |
| --- | --- | --- | --- | --- |
| `POST /api/auth/register` | 公开 | `username,email,password,nickname?` | `201`，`UserResponse`，状态为 `PENDING_VERIFICATION` | 通用 `409 AUTH_IDENTIFIER_CONFLICT`；初次邮件失败 `503` |
| `POST /api/auth/verify-email` | 公开 | `email,code,deviceId,deviceName` | `200 AuthTokenResponse`；激活用户并创建首个 Session | 通用 `400 AUTH_CHALLENGE_INVALID`；`429` |
| `POST /api/auth/resend-verification` | 公开 | `email` | 始终为通用 `202` | `429` 可见；其余存在性和发送结果不区分 |
| `POST /api/auth/login` | 公开 | `identifier,password,deviceId,deviceName` | `200 AuthTokenResponse` | 通用 `401 AUTH_INVALID_CREDENTIALS`；`429` |
| `POST /api/auth/refresh` | Refresh Token | `refreshToken` | `200 AuthTokenResponse`，包含轮换后的 Token | 通用 `401 AUTH_REAUTHENTICATION_REQUIRED`；`429` |
| `POST /api/auth/logout` | Bearer Access Token | 无 | `204` | 无效 Access Token 为统一 `401` |
| `POST /api/auth/logout-all` | Bearer Access Token | 无 | `204` | 无效 Access Token 为统一 `401` |
| `POST /api/auth/forgot-password` | 公开 | `email` | 始终为通用 `202` | `429` 可见；其余存在性和发送结果不区分 |
| `POST /api/auth/reset-password` | 公开 | `email,code,newPassword` | `204`，不自动登录 | 通用 `400 AUTH_CHALLENGE_INVALID`；`429` |
| `POST /api/auth/change-password` | Bearer Access Token | `currentPassword,newPassword` | `200 AuthTokenResponse`，当前设备获得新 Session | 通用 `400 AUTH_CURRENT_PASSWORD_INVALID`；`429` |
| `GET /api/auth/me` | Bearer Access Token | 无 | `200 UserResponse` | 无效 Access Token 为统一 `401` |

`register` 的 409 不指出冲突来自用户名还是邮箱，消息固定为“Unable to create account with the supplied details”。`login` 对不存在、密码错误、待验证、禁用和历史账号使用相同状态、错误码和消息。`forgot-password` 与 `resend-verification` 的 202 响应固定为“如果账号符合条件，我们会发送邮件”语义。

### 10.3 Spring Security 错误

- 缺失、无效或过期 Access Token 由 `AuthenticationEntryPoint` 返回统一 401 `AUTHENTICATION_REQUIRED`。
- 已认证但缺少所需 scope 由 `AccessDeniedHandler` 返回统一 403 `ACCESS_DENIED`。
- 二者必须序列化为现有 `ApiErrorResponse`，不能返回 Spring 默认 HTML、空体或不同结构。

## 11. 核心流程

### 11.1 注册与邮箱验证

1. 先执行注册动作的标识符与 IP 双维度限流。
2. 规范化 username/email，校验用户名不含 `@`、字段长度和密码长度。
3. 生成 Argon2id 密码哈希。
4. 在事务中插入 `PENDING_VERIFICATION` 用户和 `EMAIL_VERIFICATION` 挑战；唯一约束冲突转为通用 409。
5. 提交后通过 EmailSender 发送 6 位验证码；发送失败保留用户并返回受控 503。
6. 验证时锁定有效挑战，常量时间比较 HMAC；失败增加尝试次数，第 5 次失败后该挑战不可再使用。
7. 成功时在一个事务中消费挑战、设置 `emailVerifiedAt`、把状态改为 `ACTIVE`，并使用请求中的 `deviceId`、`deviceName` 创建 Session 和首个 `ACTIVE` Refresh Token。
8. 事务提交后签发 15 分钟 Access Token，返回 `200 AuthTokenResponse`；邮箱验证成功即完成当前设备登录。

### 11.2 登录

1. 按 `identifier` 是否包含 `@` 选择 email 或 username 规范化。
2. 分别执行规范化标识符和可信客户端 IP 限流。
3. 以规范化字段查用户；不存在时走伪哈希验证。
4. 使用 Argon2id 验证密码，并要求状态为 `ACTIVE`。
5. 失败统一返回 401，不区分具体原因。
6. 成功时创建 Session 与首个 `ACTIVE` Refresh Token，签发 15 分钟 Access Token。
7. 只有 Refresh Token 明文通过本次成功响应返回；数据库只保存 secret 哈希。

### 11.3 刷新

刷新严格执行第 6.3 节事务与行锁流程。成功响应必须同时返回新 Access Token 和新 Refresh Token。客户端只有在完整解析并安全保存新 Refresh Token 后才替换旧值；刷新调用不进入普通自动重试链。

### 11.4 当前设备退出

`POST /api/auth/logout` 从已验证 Access Token 的 `sid` 定位当前 Session，在事务中撤销该 Session 和其 `ACTIVE` Refresh Token，原因记为 `LOGOUT`。客户端无论网络响应是否成功都删除本地 Access Token 与 Refresh Token。

退出后该 Session 不能刷新；此前签发的 Access Token 仍可能在剩余 15 分钟内通过普通 JWT 验证。

### 11.5 全部设备退出

`POST /api/auth/logout-all` 从 `sub` 取得用户 ID，在事务中撤销该用户全部未撤销 Session 和 `ACTIVE` Refresh Token，原因记为 `LOGOUT_ALL`。调用设备也删除本地凭据。所有已签发 Access Token 最多延迟 15 分钟失效。

### 11.6 修改密码

1. 以 `sub` 读取当前用户，以 `sid` 读取当前设备信息。
2. 验证 `currentPassword`，失败返回通用受控 400。
3. 校验并计算新密码的 Argon2id 哈希。
4. 在一个事务中更新密码与 `passwordChangedAt`，撤销用户所有旧 Session 和 Refresh Token。
5. 复制当前设备的设备哈希与名称，创建一个全新 Session 和 Refresh Token。
6. 返回新 `AuthTokenResponse`；客户端替换本地凭据。

旧 Session 和 Refresh Token 立即失效，旧 Access Token 仍可能最多有效 15 分钟。

### 11.7 忘记与重置密码

1. 忘记密码先执行 email 与 IP 双维度限流。
2. 若存在可重置用户，创建 `PASSWORD_RESET` 挑战并发送验证码；若不存在或发送失败，执行等价外部流程。
3. 忘记密码始终返回相同 202。
4. 重置时锁定挑战，校验未消费、未过期、尝试次数少于 5，并常量时间验证 HMAC。
5. 成功时计算 Argon2id 哈希，在一个事务中消费挑战、更新密码与 `passwordChangedAt`、撤销该用户全部 Session 和 Refresh Token，原因记为 `PASSWORD_RESET`。
6. 重置成功返回 204，不自动登录；用户必须正常登录。

旧 Session 和 Refresh Token 立即失效，旧 Access Token 仍可能最多有效 15 分钟。

## 12. 限流

`AuthRateLimiter` 是时间窗口限流的业务层唯一依赖：

```text
check(action, subject, clientIp) -> allowed | retryAfter
```

`subject` 按动作分别表示 email、登录 identifier 或 Session。首版 PostgreSQL 实现对相应 subject 与 IP 分别计数，任一时间窗口维度超限即返回通用 429 `AUTH_RATE_LIMITED` 和整数秒 `Retry-After`。验证码验证的 challenge 失败次数由挑战记录自身累计，不作为普通 identifier 时间窗口。系统不做永久账号锁定。

安全默认值：

| 动作 | 主体限制 | IP 限制 |
| --- | --- | --- |
| 注册 | email 3 次/小时 | 20 次/小时 |
| 登录 | identifier 10 次/15 分钟 | 30 次/15 分钟 |
| 发送/重发邮箱验证码 | email 3 次/小时，且间隔至少 60 秒 | 20 次/小时 |
| 忘记密码 | email 3 次/小时 | 20 次/小时 |
| 验证邮箱/重置密码 | 每个 challenge 最多失败 5 次，由 challenge 状态保证 | 30 次/15 分钟 |
| 刷新 Token | Session 10 次/分钟 | 60 次/分钟 |

这些时间窗口值通过受控配置覆盖，但生产配置不得关闭适用的 subject 或 IP 维度。challenge 的 5 次失败上限是挑战生命周期安全不变量，不由时间窗口配置覆盖。后续 Redis 只替换 `AuthRateLimiter` 实现，不改变业务接口与错误契约，也不接管 Refresh Token 保留与清理。

客户端 IP 默认取直接 TCP 对端。部署在反向代理后时，只有在网络层限制请求只能来自可信代理，并由代理清理客户端传入同名 Header 后，应用才信任代理设置的客户端 IP Header；不能直接信任公网请求提供的 `X-Forwarded-For`。

## 13. 安全边界

### 13.1 传输与客户端存储

- 本地开发允许 `localhost` 和 Android 模拟器 `10.0.2.2` 使用 HTTP。
- 正式环境所有认证和业务 API 必须使用 HTTPS，Refresh Token 不得通过明文传输。
- Android 后续将 Access Token 只保存在进程内存。
- Android 后续使用 Android Keystore 管理不可导出的 AES-GCM 密钥，把 Refresh Token 加密后保存到 no-backup 私有存储。
- 不采用已弃用的 `EncryptedSharedPreferences`。

### 13.2 日志与遥测

禁止记录：

- 密码或密码哈希输入
- 邮箱验证码和重置验证码
- Access Token、Refresh Token 或其 secret
- `Authorization` Header
- 认证请求体
- SMTP 密码
- 完整 JDBC URL 或数据库凭据

日志可以记录随机内部事件 ID、认证动作类型、结果分类、HMAC 后的限流键和不含 query string 的路由模板。错误堆栈只在服务端受控日志中出现，不能进入 HTTP 响应。

### 13.3 密钥与 Pepper

RSA 私钥、受信任公钥集合、活动 `kid`、`AUTH_CODE_PEPPER`、`AUTH_RATE_LIMIT_PEPPER` 和 SMTP 密码由运行环境或秘密管理系统注入。必需值缺失、RSA 密钥不匹配、活动 `kid` 未配置或 Pepper 为空时，应用拒绝启动。

RSA 密钥轮换顺序是：先部署同时信任旧、新公钥的验证配置，再切换签发 `kid`，至少等待旧 Access Token 的 15 分钟最大生命周期后移除旧公钥。

## 14. 错误处理

受控错误使用稳定错误码和通用消息：

| HTTP | code | 用途 |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | DTO 字段校验失败 |
| 400 | `AUTH_CHALLENGE_INVALID` | 验证码错误、过期、已消费或尝试次数耗尽 |
| 400 | `AUTH_CURRENT_PASSWORD_INVALID` | 修改密码时当前密码不正确 |
| 401 | `AUTH_INVALID_CREDENTIALS` | 登录失败的所有外部可见原因 |
| 401 | `AUTHENTICATION_REQUIRED` | Access Token 缺失、无效或过期 |
| 401 | `AUTH_REAUTHENTICATION_REQUIRED` | Refresh Token 无效、过期、撤销或重复使用 |
| 403 | `ACCESS_DENIED` | 已认证但 scope 不足 |
| 404 | `RESOURCE_NOT_FOUND` | 资源不存在或属于其他用户 |
| 409 | `AUTH_IDENTIFIER_CONFLICT` | 注册唯一约束冲突，不指出具体字段 |
| 429 | `AUTH_RATE_LIMITED` | 任一限流维度超限 |
| 503 | `EMAIL_DELIVERY_UNAVAILABLE` | 注册已保存但初次验证码发送失败 |
| 500 | `INTERNAL_ERROR` | 未知错误，只有通用消息 |

唯一约束名、表名、SQL、堆栈、Token 解析细节和账号状态不得出现在响应中。`forgot-password` 和 `resend-verification` 除 429 外保持通用 202，不能因账号不存在或邮件发送失败改变响应。

## 15. 业务数据隔离

实施认证时必须同步完成后端现有业务服务的身份接入：

- `TransactionService` 移除 `@PostConstruct` 创建 `default_user` 的逻辑和所有 `getDefaultUser()` 调用。
- `BillRepository` 的列表、按 ID、更新和删除查询都增加 `userId` 条件，不能继续使用全局 `findAllWithDetails()` 或全局 `findById()`。
- `BudgetService` 从 `CurrentUserProvider` 取得 userId；Repository 查询必须始终包含该 userId。
- Category 明确分为系统分类（`user_id IS NULL`）与用户分类（`user_id=currentUserId`）。用户只能引用系统分类或自己的分类。
- 对他人账单、预算或用户分类的读取、修改和删除统一返回 404。
- 请求 DTO 不接受用于覆盖当前身份的 `userId`。
- 新认证流程不再创建、查询或依赖 `default_user`。

共享账本的最终成员授权不在首版认证范围内；现有共享账本结构不得被误写为已经完成授权模型。

## 16. 测试与验收

实施完成必须覆盖以下自动化测试：

### 16.1 数据库与迁移

- V1–V4 空库迁移成功。
- 已执行 V1–V3 且包含历史 `default_user` 和业务数据的数据库可升级，历史关系保持完整。
- `default_user` 被标记为 `LEGACY`、无伪造邮箱且不能登录。
- username/email 规范化唯一约束生效；两个并发注册冲突只有一个成功，失败方得到通用 409。
- `refresh_tokens.id` 只有主键约束，不存在重复 UNIQUE。
- partial unique index 阻止同一 Session 出现两个 `ACTIVE` Refresh Token。

### 16.2 密码、注册与邮件

- 密码以 Argon2id 保存，明文和可逆密文不进入数据库。
- 10 与 128 code point 密码可接受，边界外拒绝；不要求字符类别组合。
- 注册、发送失败保留待验证用户、重发、challenge 失败 5 次上限、过期和单次消费行为正确。
- 邮箱验证请求校验 `deviceId` 与 `deviceName`；成功后激活用户、创建 Session 和唯一 `ACTIVE` Refresh Token，并返回 `AuthTokenResponse`。
- `FakeEmailSender` 可断言验证码发送，不访问真实 SMTP。
- 登录和忘记密码对账号存在性、状态和发送结果使用通用响应；时序测试不出现明显快速退出分支。
- 重置成功撤销所有 Session 且不自动登录。

### 16.3 Token 与 Session

- JWT 只接受 RS256；拒绝错误 `alg`、缺失或错误 `typ`/`kid`、错误 `iss`/`aud`、缺失或非法 `sub`/`sid`/`jti`/`scope`、过期 `exp` 和未来 `nbf`。
- 普通业务请求验证 JWT 后不查询 Session、Refresh Token、`tokenVersion` 或 `userStatus`。
- Access Token 有效期为 15 分钟；退出、全部退出、改密、重置和禁用后，旧 Access Token 最多延迟 15 分钟失效的语义有明确测试。
- 每次刷新严格轮换，旧 Token 变为 `USED`，新 Token 为唯一 `ACTIVE`。
- 同一旧 Token 并发刷新只能成功一次；后续 `USED` Token 请求撤销当前活动 Token 并要求重新登录。
- 模拟数据库已提交但响应丢失后重试旧 Token，结果是安全失败并要求重新登录。
- `ACTIVE`、`USED`、`REVOKED` Token 在原始 `expiresAt` 前均被保留；过期清理按 `replacedBy` 外键顺序执行，不级联删除未到期 Token。
- 已撤销或过期 Session 只有在全部关联 Refresh Token 满足保留期限并清理后才能删除。
- 当前设备退出只撤销当前 Session；全部设备退出撤销该用户所有 Session。
- 修改密码验证当前密码、撤销全部旧 Session，并给当前设备创建新 Session 和 Token。
- 账号禁用使 Session 与 Refresh Token 立即失效，旧 Access Token 不被描述或测试为立即撤销。

### 16.4 限流、错误与秘密

- PostgreSQL 限流按动作在 email、identifier 或 Session 与 IP 维度分别生效，并发更新不能绕过阈值。
- 邮箱验证和密码重置的每个 challenge 最多失败 5 次，该上限由挑战状态而非 identifier 时间窗口保证。
- 持久化限流键是带 Pepper 的 HMAC，不含原始 email、username、Session 标识或 IP。
- 超限返回统一 429 与 `Retry-After`，不造成永久账号锁定。
- `AuthenticationEntryPoint`、`AccessDeniedHandler` 与 Controller 异常都返回现有 `ApiErrorResponse` 结构。
- 唯一约束冲突不返回 500、约束名或数据库细节。
- 日志和错误响应不泄露密码、验证码、Access Token、Refresh Token、Authorization Header、请求体或 SMTP 密码。

### 16.5 用户隔离与回归

- 两个用户之间的账单、预算和用户分类读取、更新、删除均被隔离，跨用户访问统一为 404。
- 系统分类对所有已认证用户可读，用户分类只对所有者可用。
- 现有健康检查继续通过。
- transaction/budget 既有成功状态码和响应结构继续通过；测试改为显式创建并认证用户，不依赖 `default_user`。
- Android、Room、Redis、AI、V1–V3 和现有成功 API 结构没有被修改。

## 17. 分阶段实施顺序

本节只规定分支依赖和交付边界，不创建单独的实施计划。

1. 在 `feature/backend-auth` 完成后端认证：V4、认证基础设施、API、Refresh Token 轮换、限流、业务所有权隔离和后端测试作为同一完整交付。
2. `feature/backend-auth` 完成后暂不立即合并 `master`，因为当前 Android 尚不能携带认证信息，直接合并会破坏端到端可用性。
3. 从 backend-auth 的最终提交创建 `feature/android-auth`，完成登录/注册界面、Token 拦截器、refresh single-flight、禁止刷新普通重试、Android Keystore + AES-GCM 安全存储和 Room 用户隔离。
4. 前后端端到端认证、刷新、退出和数据隔离验收通过后，再整体合并。
5. Redis 在认证与数据同步稳定后按已定义接口替换限流实现；只有明确需要秒级撤销时才增加撤销缓存。
6. AI 在认证与数据同步稳定后单独设计和实施。
7. 正式发布门禁必须包含 `LEGACY_DEFAULT_USER_REMOVAL`，在确认历史数据处置后完成。

## 18. 官方参考资料

- [RFC 9700 — Best Current Practice for OAuth 2.0 Security](https://www.rfc-editor.org/rfc/rfc9700.html)：Refresh Token 保护、轮换与重复使用检测。
- [RFC 8725 — JSON Web Token Best Current Practices](https://www.rfc-editor.org/rfc/rfc8725.html)：固定算法、显式类型和 JWT 验证边界。
- [RFC 9068 — JWT Profile for OAuth 2.0 Access Tokens](https://www.rfc-editor.org/rfc/rfc9068.html)：`at+jwt` 类型和 Access Token Claims 结构参考。
- [OWASP REST Security Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html)：REST API Token、状态码、HTTPS 与日志安全。
- [OWASP Authentication Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)：认证错误、防枚举和登录安全。
- [OWASP Forgot Password Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)：一致响应、单次验证码、限流和重置后重新登录。
- [OWASP Password Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)：Argon2id 与最低参数建议。
- [PostgreSQL Partial Indexes](https://www.postgresql.org/docs/current/indexes-partial.html)：条件唯一索引。
- [PostgreSQL Unique Indexes](https://www.postgresql.org/docs/current/indexes-unique.html)：主键/唯一约束自动创建唯一索引，避免重复索引。
- [Spring Security OAuth 2.0 Resource Server JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)：JWT 签名、`iss`、`aud`、`exp`、`nbf` 和 scope 验证。
- [Android Keystore system](https://developer.android.com/privacy-and-security/keystore)：不可导出密钥和受控密码学操作。
- [Android Cryptography](https://developer.android.com/privacy-and-security/cryptography)：AES-GCM 推荐用法。
- [Android Auto Backup](https://developer.android.com/identity/data/autobackup)：`getNoBackupFilesDir()` 的备份排除语义。
- [EncryptedSharedPreferences API](https://developer.android.com/reference/androidx/security/crypto/EncryptedSharedPreferences)：该 API 已弃用。

## 19. 设计不变量

实施和评审必须始终保持以下不变量：

1. Access Token 是 15 分钟、RS256、短期无状态 Token；普通业务请求不查询 PostgreSQL 撤销状态。
2. Session 与 Refresh Token 在退出、改密、重置和禁用时立即失效；已签发 Access Token 最多延迟 15 分钟失效。
3. Refresh Token 每次使用都严格轮换；事务、行锁和唯一约束各自承担不同职责。
4. `USED` Token 的再次使用撤销 Session 当前活动 Token；响应丢失场景安全失败并重新登录。
5. 数据库只保存 Refresh Token secret 的 SHA-256 和验证码的 HMAC-SHA256，不保存对应明文。
6. PostgreSQL 是 Session 与 Refresh Token 的事实源；Redis 不能成为唯一事实源。
7. 所有业务所有权来自已验证 JWT 的 `sub=userId`，跨用户访问统一为 404。
8. `default_user` 只作为不可登录的 `LEGACY` 历史主体保留，正式认证流程不再依赖它。
