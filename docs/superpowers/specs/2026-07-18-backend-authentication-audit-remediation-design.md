# 后端认证审计修复设计补充

## 文档状态与优先关系

- 状态：已确认，待按本文实施
- 日期：2026-07-18
- 适用范围：`backend/` 与明确列出的后端文档
- 认证实现审计基线：`d89534e132fec3f397ce31fe7c1ebac21fdba864`
- 原设计基线：`docs/superpowers/specs/2026-07-18-backend-authentication-design.md` v2.1

本文是 v2.1 认证设计的审计修复补充，只修正本文明确列出的迁移兼容性、限流顺序与清理、邮件时序防枚举、SMTP 安全、密钥与 Pepper 校验、认证状态清理和 Budget 删除语义。本文与 v2.1 或原实施计划发生冲突时，以本文为准；本文未涉及的 API、数据模型和安全语义继续以 v2.1 为准。

本文不表示修复已经实施，也不是实施计划。设计阶段不修改代码、测试、迁移、配置或现有文档，不操作数据库、容器或 Docker volume。

以下既有不变量不变：

1. Access Token 仍是固定 RS256、15 分钟有效的短期无状态 Token。
2. 普通业务请求只验证 JWT，不查询 Session、Refresh Token、`userStatus`、`tokenVersion` 或撤销状态。
3. Session 仍采用 30 天滑动有效期；普通业务请求不更新 `lastUsedAt`。
4. Session 与 Refresh Token 在退出、改密、重置密码或禁用时立即失效；已签发 Access Token 最多延迟 15 分钟失效。
5. Refresh Token 继续严格轮换，使用事务、行锁、每 Session 一个 `ACTIVE` Token 的 partial unique index 和 `USED` Token 重放检测。
6. 邮箱验证成功仍自动创建 Session 和 Token；密码重置成功仍返回 204 且不自动登录。
7. PostgreSQL 仍是 Session、Refresh Token、challenge 和首版限流状态的事实源。
8. `default_user` 仍只作为不可登录的 `LEGACY` 历史主体保留；发布门禁 `LEGACY_DEFAULT_USER_REMOVAL` 不在本次修复中处理。

## 1. V4 迁移兼容性修复

### 1.1 允许的迁移修改边界

当前分支尚未发布，因此允许直接修正现有 `V4__Add_Authentication_Schema.sql`。不得创建用于掩盖错误 V4 的补偿迁移，也不得修改 `V1__Init_Schema.sql`、`V2__Add_Income_Categories.sql` 或 `V3__Add_Budget_Table.sql`。

V4 必须把所有 V4 前已存在的用户安全迁移为 `LEGACY`，并同时满足：

- 原始 `users.id`、`username`、密码哈希、创建时间和全部业务外键关系保持不变。
- 不为历史用户伪造邮箱、邮箱验证时间或可登录状态。
- 每个历史用户的 `username_normalized` 固定为 `legacy:<userId>`，其中 `<userId>` 是该行原始十进制主键。该值由不可重复主键派生，不受原用户名大小写或 Unicode 规范化碰撞影响。
- 非 `LEGACY` 用户继续使用 NFKC、trim 和 `Locale.ROOT` 小写化后的正常 `username_normalized`。
- “用户名不得包含 `@`”的数据库检查约束只适用于非 `LEGACY` 用户。等价约束为：`account_status = 'LEGACY' OR position('@' in username) = 0`。
- 非 `LEGACY` 用户的邮箱、邮箱验证和用户名约束继续遵循 v2.1；`LEGACY` 用户仍不能登录或刷新。

V4 必须先增加可回填字段，再回填历史行，最后建立非空、唯一和状态检查约束，避免在历史数据回填前启用新约束。

### 1.2 历史兼容测试

真实 `postgres-test` 的隔离 Schema migration 测试必须至少覆盖：

1. V3 中同时存在 `Alice` 和 `alice` 两个历史用户时，V4 迁移成功；两行原始用户名和 ID 不变，`username_normalized` 分别为各自的 `legacy:<userId>`。
2. V3 中存在包含 `@` 的历史用户名时，V4 迁移成功；该用户保持 `LEGACY`，原始用户名不变。
3. 历史用户关联的 transaction、budget、category 和其他业务数据行及外键关系保持不变。
4. 新建非 `LEGACY` 用户仍不能使用包含 `@` 的用户名，规范化用户名和邮箱唯一约束仍生效。
5. 空库执行 V1–V4 与 V1–V3 历史库升级到 V4 均成功。

测试只允许使用 `postgres-test` 和随机隔离 Schema，不调用 `flyway.clean()`，不连接开发数据库。

### 1.3 本地数据库重建边界

由于直接修正已在本地执行过的 V4 会改变 Flyway checksum，只有在修复实现、测试和对应提交全部完成后，才允许重建本项目的本地 `postgres-dev`、`postgres-test` 数据库及其专用 volume。当前已确认 `postgres-dev` 没有需要保留的数据，但该事实不授权在设计阶段执行删除。

执行重建前必须根据 Compose 项目归属和 volume 标签确认目标只属于本仓库；无法证明专用归属时必须停止。不得停止、删除、重建或修改其他 Docker 项目的容器、网络、数据库或 volume，也不得修改 `compose.yaml`。

## 2. PostgreSQL 限流修复

### 2.1 IP 优先的消费顺序

`PostgresAuthRateLimiter.check(action, subject, clientIp)` 必须按以下固定顺序执行：

1. 对可信解析后的客户端 IP 计算带 `AUTH_RATE_LIMIT_PEPPER` 的 HMAC。
2. 在独立短事务中原子消费 IP Bucket，并提交该次消费。
3. IP Bucket 拒绝时立即返回统一 429，不计算 subject HMAC，不调用 subject Bucket Repository，也不创建或更新 username、email 或 Session Bucket。
4. 只有 IP 允许时，才在另一个独立短事务中原子消费适用的 subject Bucket。
5. subject 拒绝时，已经提交的 IP 消费保留；请求返回统一 429。
6. 任一数据库读写或事务错误都必须 fail-closed，返回不含账号信息的通用 503，不得降级为允许。

IP 和 subject 的每次消费继续使用 PostgreSQL 原子 `INSERT ... ON CONFLICT ... DO UPDATE ... RETURNING`。并发请求不得通过读后写竞争超过阈值。验证码 challenge 的失败次数仍由 challenge 行锁、`attempt_count` 和状态保证，不得创建普通 identifier 时间窗口替代。

限流值保持为：

| 动作 | subject 限制 | IP 限制 |
| --- | --- | --- |
| 注册 | email 3 次/小时 | 20 次/小时 |
| 登录 | identifier 10 次/15 分钟 | 30 次/15 分钟 |
| 初次发送/重发邮箱验证码 | email 3 次/小时，最短间隔 60 秒 | 20 次/小时 |
| 忘记密码 | email 3 次/小时 | 20 次/小时 |
| 验证邮箱/重置密码 | 不创建 subject 时间窗口；每个 challenge 最多失败 5 次 | 30 次/15 分钟 |
| 刷新 Token | Session 10 次/分钟 | 60 次/分钟 |

429 继续返回 `AUTH_RATE_LIMITED` 和整数秒 `Retry-After`。限流存储不可包含原始邮箱、用户名、登录 identifier、Session 标识或 IP。

### 2.2 限流 Bucket 清理

为 `auth_rate_limit_buckets` 增加受控过期清理：

- 每 15 分钟触发一次。
- 每批最多删除 100 行，按 `expires_at` 和稳定主键顺序选择。
- 一次调度最多执行 20 批或 5 秒，以先到者为准。
- 每批使用独立 `REQUIRES_NEW` 事务；一批失败只回滚该批并立即终止本次调度。
- 多实例并发执行时使用等价于 `FOR UPDATE SKIP LOCKED` 的候选锁定，避免重复处理和长时间互相等待。
- 查询不到候选或本批少于 100 行时结束本次调度。
- 日志只记录随机事件 ID、删除行数、批次数、耗时和异常类别，不记录 Bucket key。

### 2.3 限流验收

测试必须证明：

- 同一 IP 使用大量随机 email 或 username 时，IP 达到阈值后不再产生新的 subject Bucket，存储增长被 IP 阈值界定。
- 并发消费同一 Bucket 不超过允许次数，IP 拒绝时 subject Repository 没有调用。
- IP 允许但 subject 拒绝时，IP 计数仍保留。
- 过期 Bucket 可在多个小批次中删除，达到批次数或时间预算时停止，未过期 Bucket 保留。
- 数据库异常和事务异常均 fail-closed，且响应不泄漏 subject 是否存在。

## 3. 忘记密码与重发验证邮件的时序防枚举

### 3.1 专用有界执行器

`POST /api/auth/forgot-password` 与 `POST /api/auth/resend-verification` 共用一个专用进程内执行器，固定配置为：

- 核心线程数 4，最大线程数 4。
- 有界队列容量 256。
- 线程名前缀 `auth-mail-`。
- 拒绝策略为立即抛出拒绝异常；禁止 `CallerRunsPolicy`，避免在 HTTP 请求线程执行账号查询、challenge 或 SMTP。
- 应用关闭时先停止接收新任务，最多等待 10 秒让已入队或正在运行的任务完成；超时后取消剩余任务并继续关闭。
- 不使用公共线程池、无界队列或临时创建线程。

线程数、容量和关闭等待时间可以通过受控配置修改，但生产配置必须是正数并保持队列有界；配置非法时应用拒绝启动。测试使用相同执行器边界或确定性的受控测试执行器，不连接真实 SMTP。

### 3.2 HTTP 请求线程边界

两个端点的请求线程只执行：

1. DTO 校验和 email 规范化。
2. 使用规范化 email 和可信客户端 IP 执行既有双维度 PostgreSQL 限流；限流内部必须遵循 IP 优先顺序。
3. 把只携带动作类型、规范化 email 和随机内部事件 ID 的统一任务入队。
4. 入队成功立即返回既有通用 202 响应。

请求线程不得查询用户、检查账号状态、读取或创建 challenge，也不得调用 SMTP。这里的“不等待数据库账号查询”不排除统一的 PostgreSQL 限流操作。

账号是否存在只在后台任务开始后确定，因此队列接收和拒绝在结构上无法依赖账号存在性。队列已满或执行器正在关闭时，所有请求统一返回 503 `AUTH_ASYNC_UNAVAILABLE`，消息固定为“Unable to accept the request at this time. Please try again later.”；不得查询账号后再决定 503，也不得把任务转移到请求线程。

### 3.3 后台任务与事务边界

后台任务执行固定流程：

1. 在一个独立 `REQUIRES_NEW` 事务中查询用户和状态。
2. 对符合条件的用户失效同类型旧 challenge 并创建新 challenge；不存在或不符合条件时执行同一事务入口并走不写入数据的空分支。
3. 提交事务后，只有真实任务调用相应 `EmailSender`；SMTP 绝不包含在数据库事务中。
4. 空任务经过相同的任务调度、事务入口、完成指标和安全日志路径，但不创建 challenge、不发送邮件。

后台事务失败或 SMTP 失败不改变已经返回的 202，不进行进程内自动重试，以免产生重复 challenge 或邮件。失败按第 4 节记录安全遥测；用户可以再次调用公开端点，新请求重新经过限流。

进程崩溃可能丢失已经返回 202、但尚未执行完毕的内存任务。这是首版明确接受的可用性限制；服务不声称 202 表示邮件已经发送，用户可以在限流允许后重新请求。本文不引入 Redis、消息中间件或事务 Outbox。

### 3.4 保持不变的邮件与密码语义

- 注册初次验证邮件继续同步发送。注册已持久化用户和 challenge 后，SMTP 失败仍返回 503 `EMAIL_DELIVERY_UNAVAILABLE`，使客户端知道初次邮件不可用。
- 邮箱验证成功继续自动登录。
- 密码重置成功继续撤销全部 Session，返回 204，且不创建 Session 或 Token。
- 忘记密码和重发验证邮件的正常 202 响应体保持既有通用结构；账号存在性、状态、后台数据库结果和 SMTP 结果都不改变该响应。

## 4. SMTP 安全、超时与可观测性

生产 SMTP 必须同时设置以下有限超时，默认值均为 5000 毫秒：

| JavaMail 属性 | 环境示例变量 | 默认值 |
| --- | --- | --- |
| `mail.smtp.connectiontimeout` | `SPRING_MAIL_PROPERTIES_MAIL_SMTP_CONNECTIONTIMEOUT` | 5000 |
| `mail.smtp.timeout` | `SPRING_MAIL_PROPERTIES_MAIL_SMTP_TIMEOUT` | 5000 |
| `mail.smtp.writetimeout` | `SPRING_MAIL_PROPERTIES_MAIL_SMTP_WRITETIMEOUT` | 5000 |

三个值必须为正数，并设置可接受的受控上限 30000 毫秒；缺失时使用 5000，超出范围时应用拒绝启动。

每次邮件异常只记录：

- 随机生成、不可由邮箱推导的事件 ID。
- 动作类型：`REGISTRATION_VERIFICATION`、`VERIFICATION_RESEND` 或 `PASSWORD_RESET`。
- 异常类别：`CONNECTION_TIMEOUT`、`READ_TIMEOUT`、`WRITE_TIMEOUT`、`AUTHENTICATION`、`TRANSPORT`、`MESSAGE_BUILD` 或 `UNKNOWN`。
- 发生时间和成功/失败计数。

日志、指标标签和异常响应不得包含邮箱、用户名、验证码、邮件主题或正文、认证请求内容、SMTP 主机凭据、Access Token、Refresh Token 或 JavaMail 原始异常消息。生产日志不得序列化 MIME message。

注册同步邮件失败通过随机事件 ID 关联内部遥测，并按既有契约返回通用 503。异步重发或密码重置任务失败只增加按动作和异常类别聚合的计数并记录安全事件；已经返回的 202 不改变，用户重试是首版恢复路径。

## 5. RSA 密钥与 Pepper 启动校验

所有校验必须在 Web 端口开始接受请求前完成。以下任一条件成立时应用拒绝启动：

1. 活动 RSA 私钥无法解析、与活动 `kid` 对应公钥不匹配，或模数少于 2048 位。
2. 任一受信任 RSA 公钥无法解析或模数少于 2048 位。
3. 受信任公钥集合中存在重复 `kid`；校验必须在构造 Map 前完成，不能让后项静默覆盖前项。
4. 活动 `kid` 不存在于受信任公钥集合。
5. `AUTH_CODE_PEPPER` 按 UTF-8 编码后少于 32 字节。
6. `AUTH_RATE_LIMIT_PEPPER` 按 UTF-8 编码后少于 32 字节。

错误日志只指出配置类别和拒绝原因，不输出 PEM/DER/Base64 密钥、Pepper 值、派生摘要或凭据长度之外的秘密特征。

`AUTH_CODE_PEPPER` 只用于验证码 HMAC，`AUTH_RATE_LIMIT_PEPPER` 只用于限流 key HMAC。两者必须用途隔离，不得相互回退或复用；配置校验、异常或日志均不得记录 Pepper 内容。

Refresh Token 摘要继续完全遵循 v2.1，不增加新的 Pepper、环境变量或配置项：

```text
secret_hash = SHA-256(ASCII(secret))
```

Refresh Token secret 继续由密码学安全随机数生成器产生，原始随机量至少 32 字节，并按原设计使用 URL-safe Base64 无填充编码，以保持高随机强度。数据库只保存 32 字节 SHA-256 摘要，不保存完整 Token 或明文 secret；验证时重新计算 SHA-256 并使用常量时间比较。

本次审计修复不改变 Refresh Token 摘要算法，不使现有 Token 因算法变更失效。Refresh Token 的 `rt_<tokenId>.<secret>` 格式、严格轮换、事务与行锁、重放检测、Session 语义和 API 契约均不改变。

后续实施必须同步 `backend/.env.example` 和运维文档，只为 `AUTH_CODE_PEPPER` 与 `AUTH_RATE_LIMIT_PEPPER` 写明至少 32 个 UTF-8 字节的要求，并提供不可直接使用的安全占位符；不得写入真实 Pepper 或其他秘密。

## 6. Refresh Token、Session 与限流状态清理

### 6.1 调度与循环上限

认证状态清理不再采用“每天调用一次并只删除固定一批”的方式。固定运行规则为：

- Refresh Token 与 Session 清理每小时触发一次。
- 每批最多处理 100 条 Refresh Token 候选，再处理最多 100 条已满足条件的 Session 候选。
- 每次调度最多执行 20 批或 5 秒，以先到者为准。
- 每批通过独立 `REQUIRES_NEW` 事务执行。
- 查询不到候选或一批处理数少于批量上限时正常结束。
- 任一批失败只回滚该批，记录随机事件 ID 和异常类别，并终止本次调度；不得在同一调度中无限重试。
- 多实例使用有序候选查询和等价于 `FOR UPDATE SKIP LOCKED` 的行锁，避免并发删除冲突。

限流 Bucket 使用第 2.2 节独立的 15 分钟调度，但遵循相同的独立事务、批次数和时间预算安全门禁。

### 6.2 保留和外键顺序

v2.1 的保留语义保持不变：

1. `ACTIVE`、`USED` 和 `REVOKED` Refresh Token 在各自签发时确定的原始 `expiresAt` 之前不得物理删除，也不得因使用、撤销或 Session 滑动而改写该时间。
2. 清理按前驱到后继、原始到期时间和稳定主键顺序处理 `replacedBy` 链；先删除已到期前驱，绝不级联删除未到期后继。
3. 若自引用仍阻止删除，当前批只解除或删除已经满足保留期限记录的引用，不修改未到期记录。
4. 已撤销或过期 Session 只有在其全部 Refresh Token 均满足原始保留期限且已经清理后才可删除；Session 外键继续使用 `RESTRICT`。
5. 清理事务不得覆盖正在进行的刷新、轮换或撤销状态转换；被并发事务锁定的候选留给后续调度。

不设计 Redis 清理方案，不增加 Refresh 结果缓存或分布式锁。

## 7. Budget 删除语义修复

`DELETE /api/budgets/{category}` 的成功契约保持不变：

- 当前用户拥有对应 Budget 时删除成功，HTTP 200，响应继续为 `{"message":"Budget deleted"}`。
- Transaction 和 Budget 的其他既有成功状态码、字段和响应结构不变。

不存在与跨用户行为统一为：

- 当前用户下不存在对应 category 的 Budget：HTTP 404、`RESOURCE_NOT_FOUND`。
- 对应 Budget 只属于其他用户：同样返回 HTTP 404、`RESOURCE_NOT_FOUND`。
- 两种 404 使用相同 `ApiErrorResponse` code、message 和字段，不泄漏其他用户是否拥有该资源。

Repository 必须执行带 `userId` 和 `categoryName` 条件的单条删除并返回受影响行数。Service 将返回值 0 转换为统一 `RESOURCE_NOT_FOUND`；不得先按 category 全局查询，也不得用第二次查询区分“不存在”和“属于其他用户”。Controller 只在受影响行数为 1 时返回现有成功响应。

## 8. 测试验收矩阵

所有数据库集成测试只使用 `postgres-test`、`TEST_DB_*` 和既有目标安全校验。禁止连接开发数据库，禁止 `flyway.clean()`。邮件测试只使用 `FakeEmailSender`、mock `JavaMailSender` 或确定性的测试执行器，禁止真实 SMTP。

| 修复域 | 必须覆盖的自动化测试 | 关键断言 |
| --- | --- | --- |
| V4 历史兼容 | 空库迁移、V1–V3 升级、`Alice`/`alice`、带 `@` 的旧用户名、历史业务外键 | 原 ID/username/数据不变；LEGACY 规范化值唯一；V1–V3 无差异 |
| IP 优先限流 | 随机账号存储放大、同 Bucket 并发、IP 先拒绝、subject 后拒绝、数据库失败 | IP 拒绝后无 subject 写入；并发不越阈值；异常 fail-closed |
| 限流清理 | 多批过期数据、未过期数据、批次数上限、时间预算、单批失败 | 小事务；有界退出；不记录 key |
| 异步防枚举 | 存在/不存在/不可用账号、后台数据库失败、SMTP 失败、队列满、关闭过程 | 正常统一 202；队列拒绝统一 503；请求线程无账号查询或 SMTP |
| SMTP | connection/read/write timeout、异常分类、安全日志 | 三类超时有限；日志无邮箱、code、正文、凭据或 Token |
| 密钥与 Pepper | 1024 位活动私钥、1024 位受信任公钥、重复 kid、短 `AUTH_CODE_PEPPER`、短 `AUTH_RATE_LIMIT_PEPPER` | Spring context 在监听前失败；两个 Pepper 均至少 32 个 UTF-8 字节；错误不输出秘密 |
| Refresh 摘要 | 高随机强度 secret、SHA-256 存储、常量时间比较、严格轮换和重放 | 数据库只有 32 字节 SHA-256 摘要且无明文；既有 Token 与轮换语义不变 |
| Token/Session 清理 | 多批、批次上限、时间预算、批次事务、自引用链、Session 后置删除 | 未到期 Token 保留；失败不形成长事务或无限循环 |
| Budget 删除 | 当前用户成功、当前用户不存在、跨用户目标 | 成功仍为 200 和原响应；两种失败完全相同的 404 |
| 回归契约 | Transaction 与 Budget 正向 API | 恢复并固定既有成功状态码和完整响应结构断言 |
| 无状态边界 | 普通 transaction/budget 请求的查询计数或 Repository spy | 不查询认证状态、用户状态或版本号 |

并发测试必须使用独立线程和独立数据库事务，不依赖测试方法外层事务串行化。异步测试必须用 barrier/latch 或受控执行器确定任务开始、完成和拒绝时点，不使用不稳定的固定睡眠推断时序。

完整后端测试必须连续运行两次，以证明迁移、清理、异步队列和并发测试没有顺序依赖或残留状态依赖。

## 9. 文档与运维同步范围

修复实施和验收完成后，只同步实际实现的事实：

- 根 `README.md`：审计修复后的运行门禁、异步 202/503 语义和本地数据库重建边界。
- `backend/README.md`：SMTP timeout、异步执行器、限流 IP 优先、清理调度和用户重试语义。
- `backend/.env.example`：JWT、现有两个用途隔离 Pepper、异步执行器和 SMTP timeout 的安全占位配置；两个 Pepper 只提供不可直接使用的占位符及至少 32 个 UTF-8 字节的长度说明。
- 根 `.env.example`：继续只用于 Compose；只指向 `backend/.env.example`，不得暗示 Spring Boot 会自动读取根 `.env` 中的认证秘密。
- `docs/backend-architecture.md`：异步任务、独立事务、限流顺序、清理循环和失败边界。
- 存在 Category API 的错误描述必须从文档中删除；不得为了匹配文档创建 Category Controller、Service 或公开端点。

文档示例不得包含真实 RSA 密钥、Pepper、SMTP 密码、验证码或 Token。`LEGACY_DEFAULT_USER_REMOVAL` 发布门禁提醒必须保留。

## 10. 明确非目标

- 不增加 Redis、消息中间件或事务 Outbox。
- 不升级 Spring Boot、Kotlin、Gradle、Flyway、PostgreSQL 或其他核心技术大版本。
- 不修改 Android、Room、AI 或 `compose.yaml`。
- 不修改 Flyway V1–V3。
- 不新增 Category API。
- 不改变既有成功 API 契约；唯一 API 语义修正是 Budget 删除不存在或跨用户目标时统一返回 404。
- 不增加 Access Token 逐请求数据库撤销检查，不增加 `tokenVersion` 或 `ver` Claim。
- 不改变 15 分钟 Access Token、30 天滑动 Session、邮箱验证自动登录或密码重置不自动登录。
- 不处理 `LEGACY_DEFAULT_USER_REMOVAL`；该项继续作为正式发布门禁。

## 11. 完成条件

本补充设计的修复实施只有在以下条件全部成立时才算完成：

1. V4 可安全迁移大小写重名和带 `@` 的历史用户，且 V1–V3 未改变。
2. 限流严格先消费 IP，IP 拒绝后不产生 subject 存储写入，并具备有界过期清理。
3. 忘记密码和重发验证邮件的 HTTP 路径不查询账号或等待 SMTP；队列接收与拒绝不依赖账号存在性。
4. SMTP 三类超时均有限，异步失败可观测且所有日志遵守秘密边界。
5. RSA 位数和重复 kid 在启动时被验证；`AUTH_CODE_PEPPER` 与 `AUTH_RATE_LIMIT_PEPPER` 均被验证为至少 32 个 UTF-8 字节，且不得回退或复用。
6. Refresh Token 继续使用高随机强度 secret 和 32 字节 SHA-256 摘要，不改变摘要算法或现有 Token 有效性。
7. Refresh Token、Session 和限流 Bucket 清理均为有界多批循环，每批独立事务。
8. Budget 删除成功契约不变，不存在与跨用户目标返回不可区分的 404。
9. Transaction/Budget 成功响应结构断言已恢复，错误的 Category API 文档已删除但未创建 Category API。
10. Android、Room、Redis、AI、`compose.yaml` 和 V1–V3 均无变更。
11. `LEGACY_DEFAULT_USER_REMOVAL` 发布门禁仍存在。
