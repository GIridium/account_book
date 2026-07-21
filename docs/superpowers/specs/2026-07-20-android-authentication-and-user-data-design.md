# Android 认证与用户数据设计 v1.0

## 文档状态

- 状态：已确认，等待单独编写和审核 implementation plan
- 日期：2026-07-20
- 适用分支：`feature/android-auth`
- 基线：`01ea4563f146d9a2b9b517bfd1a4903910efc0a7`
- 适用范围：Android 认证、每用户本地数据、个人账本离线同步，以及必要的后端增量契约

本文是本阶段“做什么、为什么”的最高权威。它不表示 Android 认证、加密 Room、业务 V5 或 Session 上限已经实现，也不提供逐文件、逐命令实施步骤。

后端既有认证安全与产品语义继续以 `2026-07-18-backend-authentication-design.md` v2.1 及 `2026-07-18-backend-authentication-audit-remediation-design.md` 为依据。本文只增加 Android 客户端设计、每用户数据设计、V5 业务同步契约和设备 Session 上限；发生冲突时必须停止并请求确认。

## 1. 背景与可验证现状

后端已经实现 11 个认证端点、15 分钟 RS256 无状态 Access Token、严格轮换的 Refresh Token、30 天滑动 Session、密码流程、限流、用户级 Transaction/Budget 隔离和审计修复。当前没有公开 Category API，Session 也没有每用户设备数量上限。

Android 当前在 `MainActivity.onCreate` 中直接打开全局明文 `account_book_db`，初始化全局 `object` Repository，并立即创建主界面 NavHost 和底部导航。网络层只有一个使用全局明文 HTTP 与 BODY 日志的 Retrofit Client，没有认证接口、Authorization 边界或 refresh single-flight。Transaction 使用自增本地 ID 和 `Double` 金额，Budget 使用 `Float`，同步逻辑把本地 ID 当远端 ID，并在更新失败后尝试创建。现有“添加账本”只是进程内模拟入口。

这些现状均是待替换的原型行为，不是本设计的安全边界。

## 2. 目标

1. 在任何用户数据可见或可打开前建立不可绕过的认证状态门。
2. 使用 Android Keystore、no-backup 私有存储和用途隔离密钥保护 Refresh Token、deviceId、待验证邮箱和数据库密钥包装结果。
3. 为每个用户建立独立、加密、同一时刻最多打开一个的 Room 数据库。
4. 允许已认证用户在主界面存活期间离线操作个人账本，并把变更原子写入持久化 outbox。
5. 用稳定 category code、客户端 UUID、幂等 mutation UUID 和 expectedVersion 建立可重试、可检测冲突的 V5 契约。
6. 将同步状态、部分失败和冲突准确呈现给用户，不把网络或认证恢复误报为业务同步成功。
7. 把有效设备 Session 限制为每用户最多五个，并保持既有 Access Token 最多 15 分钟延迟失效语义。

## 3. 非目标

- Redis。
- 正式 AI 服务。
- 共享账本 Controller、Service、API、成员管理或协作写入。
- WorkManager 长时间后台同步。
- 历史账号列表或快速账号切换。
- 生物识别离线解锁。
- 多币种、汇率与换算。
- 旧版明文数据库自动导入、自动归属、自动上传或自动删除。
- 生产部署、监控、备份和运维平台设计。

## 4. 总体架构

```text
Application
  └─ AppContainer（进程级）
       ├─ AuthApi + 独立 refresh client
       ├─ BusinessApi + Authorization 边界
       ├─ SecureAuthStore / DeviceIdentityStore
       ├─ AuthenticationCoordinator
       ├─ UserDatabaseManager
       └─ SyncCoordinator
              │
              └─ UserSessionComponent（仅 Authenticated 存在）
                   ├─ 当前用户加密 Room
                   ├─ 当前用户 Repository
                   ├─ outbox/sync engine
                   └─ 明确的 ViewModel Factory
```

本阶段采用显式 `AppContainer` 和动态 `UserSessionComponent`，不引入 Hilt 或 Koin。进程级组件可以存在于未登录状态；任何持有用户 DAO、Repository 或数据库句柄的组件只在 `Authenticated` 状态创建。全局静态状态不得用于偷取当前用户 DAO。

## 5. 应用入口与认证状态机

### 5.1 状态

状态至少包括：

| 状态 | 含义 | 用户数据库 |
| --- | --- | --- |
| `Bootstrapping` | 读取非秘密状态标记、初始化进程级组件 | 关闭 |
| `SignedOut` | 无可恢复身份或需要重新登录 | 关闭 |
| `PendingEmailVerification` | 注册已建立，等待邮箱验证 | 不创建 |
| `RestoringSession` | 使用加密 Refresh Token 联网恢复身份 | 关闭 |
| `LockedOffline` | 存在上次身份但冷启动无法联网验证 | 关闭且不可展示 |
| `Authenticated` | 身份已验证且用户数据库已安全打开 | 当前用户唯一数据库打开 |
| `FatalLocalDataError` | 密钥丢失、密文损坏或数据库无法安全打开 | 关闭 |

### 5.2 启动规则

- 不提供游客模式。
- 认证成功前不创建主界面 NavHost，不显示底部导航，不读取或展示用户 Room 数据。
- 第一次使用且无网络时保持在登录/注册流程；离线认证动作不可用。
- 已有登录记录的真正冷启动必须联网，用 Refresh Token 恢复身份。无网络时进入 `LockedOffline`，不能以旧 UI 状态、深链接或本地缓存绕过。
- Refresh 成功后必须确认服务端 `user.id` 与本地凭据归属一致，才允许打开对应数据库并创建 `UserSessionComponent`。
- Activity 重建和普通短暂后台恢复复用进程级协调器状态，不重复刷新、不重复打开数据库。
- App 已进入主界面后断网，可以继续操作当前用户个人账本本地数据。离线期间进程被杀后，下次启动重新执行冷启动规则。
- 导航历史、深链接、saved state 和异常恢复都只能向认证状态机请求目标页面，不能直接创建主界面图。

## 6. Token、设备身份与安全存储

- Access Token 只保存在进程内存；锁定、退出或进程结束后消失。
- Refresh Token 使用 Android Keystore 中不可导出的 AES-GCM 密钥加密，密文存入 no-backup 私有文件。
- Refresh Token、deviceId、待验证邮箱和包装后的数据库密钥均位于 no-backup 私有存储。
- 不使用已弃用的 `EncryptedSharedPreferences`。
- Refresh Token 包装密钥与数据库密钥包装密钥使用不同 alias、不同用途和不同密文格式，不允许相互回退。
- deviceId 是安装级高熵稳定随机值；服务端继续只保存其 SHA-256。卸载后重新生成，不依赖可迁移设备标识。
- 待验证注册只持久化规范化所需邮箱，不保存密码、验证码或注册请求体。
- Refresh Token、数据库、包装密钥、身份状态和 deviceId 全部禁止云备份与设备迁移；备份规则和 no-backup 路径必须双重验证。
- 加密写入使用临时文件、完整写入、同步和原子替换语义；新 Refresh Token 安全保存成功前不得发布新 Access Token。
- Refresh 响应已经轮换但客户端保存失败或响应丢失时安全失败，清除不可证明有效的凭据并要求重新登录。

## 7. 每用户独立加密 Room

### 7.1 文件与密钥

- 每个登录用户有独立 Room 数据库文件和独立随机数据库密钥。
- 使用仍在维护且与 Room 兼容的 SQLCipher 实现文件加密；具体依赖版本在 implementation plan 阶段核对官方维护状态后固定。
- 数据库密钥由用途专属的 Android Keystore AES-GCM 密钥包装，包装结果存入 no-backup 私有存储。
- 文件名由安装盐与服务端不可变 userId 计算哈希，不包含邮箱、用户名或原始 userId。
- 同一时刻只允许一个用户数据库处于打开状态。切换认证身份前必须关闭旧数据库并销毁旧 `UserSessionComponent`。
- 正常退出或锁定只关闭并保留数据库；不得将“关闭”实现为删除。
- 禁止 `fallbackToDestructiveMigration()`。所有 schema 变化必须有显式、可测试的迁移。
- 密钥丢失、密文损坏或打开失败进入 `FatalLocalDataError`。禁止创建同名明文数据库、自动覆盖密文或静默清空数据。

### 7.2 清除本机数据

“清除此账号的本机数据”只删除当前账号的数据库主文件、WAL/SHM、同库同步队列和对应包装数据库密钥。它不删除服务端数据、账号、其他用户数据库、Refresh Token 包装密钥或旧版 `account_book_db`。存在未同步数据时，必须先显示明确的不可恢复警告并要求二次确认。

## 8. 旧版数据库隔离

现有 `account_book_db` 是旧版明文数据库，必须原样隔离保留。正常认证流程不得打开、读取、上传、自动归属或自动删除它。客户端只允许检查该确切文件是否存在，并在“我的”页面显示“检测到旧数据”的提示。

旧数据导入属于个人账本稳定后的独立设计。正式发布必须同时满足：

- `LEGACY_ANDROID_DATABASE_DISPOSITION`
- `LEGACY_DEFAULT_USER_REMOVAL`

前者决定设备上旧明文数据库的用户处置，后者决定服务端 LEGACY `default_user` 数据处置；两者不得相互替代。

## 9. 账本模型、金额与用户 Room Schema

### 9.1 账本模型

- 第一版每用户只有一个个人账本，默认 `bookKey=personal`。
- 当前内存模拟的“添加账本”入口隐藏，不把它连接到服务端。
- 所有 Transaction、Budget 和同步操作都携带 `bookKey`。
- 未来共享账本使用 `shared:{remoteId}` 形式；共享账本是独立阶段。
- `books` 预留 `type`、`remoteBookId`、`memberRole`、`currencyCode` 和 `syncState`，但当前只创建个人账本记录。

### 9.2 金额

- 第一版只支持人民币，`currencyCode=CNY`。
- Room 所有金额以分为单位使用 `Long`。
- 禁止使用 `Float` 或 `Double` 做金额计算或 API 转换。
- Android 分值与后端 `BigDecimal/NUMERIC(12,2)` 使用十进制精确转换；拒绝超过后端范围、超过两位小数或发生溢出的值。

### 9.3 表与职责

| 表 | 核心职责 |
| --- | --- |
| `books` | 本地账本边界和未来共享账本元数据 |
| `categories` | 服务端稳定 code、名称、类型、图标和同步元数据；业务引用 code，不硬编码数据库 ID |
| `transactions` | Android UUID `localId`、独立 `remoteId`、`bookKey`、金额分值、categoryCode、业务字段、serverVersion、最近 mutation UUID 与同步状态 |
| `budgets` | 以 `bookKey + categoryCode` 为本地业务唯一键，保存金额分值、serverVersion、最近 mutation UUID 与同步状态 |
| `sync_operations` | 持久化、有序、可重试的 outbox |

`sync_operations` 至少保存 operationId、稳定单调 sequence、实体类型、实体本地 ID、已知 remoteId、bookKey、CREATE/UPDATE/DELETE 操作类型、mutation UUID、expectedVersion、规范化请求目标状态、从未尝试/可能已发送的尝试状态、重试次数、下次尝试时间、最后错误分类和安全失败分类。为已同步资源创建的 DELETE 还必须持久化“创建时已确认同步”和 remoteId 证据，不能在收到 404 后临时猜测。队列不得保存密码、Token、密钥、验证码或认证请求。

账单/预算变更和对应同步操作必须在同一个 Room transaction 内提交。成功合并服务端结果与完成 outbox 操作也必须原子提交，避免业务数据与队列分叉。

## 10. 后端 V5 最小业务契约

### 10.1 迁移边界

- 只新增 `V5`，严禁修改 V1–V4。
- V5 为 Category 增加非空、唯一、不可随显示名称变化的 `code`。现有系统分类使用 `expense.food`、`expense.transport`、`expense.shopping`、`expense.entertainment`、`expense.study`、`expense.housing`、`expense.medical`、`expense.other`、`income.salary`、`income.overtime`、`income.bonus`、`income.part_time`、`income.business`、`income.investment`、`income.gift` 和 `income.other`；用户分类使用服务端生成且创建后不可变的 `user.{uuid}`。
- Bill 增加 `client_transaction_id UUID NOT NULL`、`version BIGINT NOT NULL DEFAULT 1` 和 `last_mutation_id UUID NOT NULL`；同一 `user_id + client_transaction_id` 建立数据库唯一约束，版本必须大于零。
- Budget 增加非空 `category_code`、`version BIGINT NOT NULL DEFAULT 1` 和 `last_mutation_id UUID NOT NULL`，业务唯一约束改为 `user_id + category_code`，版本必须大于零。V5 对现有系统分类名称执行固定 code 映射；遇到无法唯一映射的历史 Budget 必须让 migration 失败并要求人工处置，不得猜测、删除或归入“其他”。
- 其他认证、健康检查和无关业务接口不受影响。

### 10.2 Category

新增经过认证的 `GET /api/categories`，只返回系统分类和当前用户可访问分类。每项固定返回 `code`、`name`、`type`、`icon`；不向 Android 返回数据库 categoryId。Android 使用稳定 `code` 作为业务引用。显示名称和图标可以变化，code 不变。

### 10.3 幂等与版本

- 规范化请求目标状态是幂等比较的唯一输入。Transaction 使用已验证的 `bookKey`、精确到两位小数的十进制 `amount`、稳定 `categoryCode`、trim 后空串转 null 的 `remark`/`merchant` 和 ISO 日期；Budget 使用已验证的 `bookKey`、稳定 `categoryCode` 和精确到两位小数的十进制 `limit`。`mutationId`、`clientTransactionId` 和 `expectedVersion` 是并发控制元数据，不属于业务目标状态。
- Transaction 创建继续使用 `POST /api/transactions`，请求固定携带 `bookKey`、`clientTransactionId`、`mutationId`、`amount`、`categoryCode`、`remark`、`merchant` 和 `date`。首版只接受 `bookKey=personal`。`clientTransactionId` 在已认证 userId 范围内唯一。首次成功保持 `201 Created`；相同 clientTransactionId 和相同规范化内容的重试返回 `200 OK` 和已创建资源，不产生重复账单；相同 clientTransactionId 携带不同规范化内容返回 409 `IDEMPOTENCY_CONFLICT`。
- Transaction 更新以及 Budget 创建或更新必须先按已认证 userId 和 bookKey 定位资源、验证所有权与 categoryCode 可访问性，再按以下固定顺序判定：
  1. 如果传入 `mutationId` 等于资源当前 `lastMutationId`，先比较规范化请求目标状态与当前资源状态。内容一致时返回当前成功结果，不再次写入且不增加 version；内容不同返回 409 `IDEMPOTENCY_CONFLICT`。
  2. 只有 `mutationId` 不同才检查 `expectedVersion`。版本不匹配返回 409 `VERSION_CONFLICT`。
  3. 版本匹配时执行一次原子写入，version 只增加一次，并把 `lastMutationId` 更新为本次 mutationId。
- Budget 创建时先验证已认证 userId、`bookKey=personal` 和 categoryCode 可访问性，再按 userId、bookKey 与 categoryCode 查找资源。不存在时只接受 `expectedVersion=0` 并创建 version 1；已存在时执行前述相同 mutation 优先与版本检查顺序。
- 相同 mutationId 的幂等检查必须发生在 expectedVersion 冲突检查之前。否则服务端已成功写入但响应丢失时，客户端携带原 expectedVersion 的安全重试会被错误拒绝。
- Transaction 更新继续使用 `PUT /api/transactions/{id}`，请求固定携带 `bookKey`、`mutationId`、`expectedVersion` 和完整业务内容。删除继续使用 `DELETE /api/transactions/{id}`，并要求 query 参数 `bookKey`、`mutationId`、`expectedVersion`；成功仍为 `204 No Content`。
- Budget 设置继续使用 `POST /api/budgets`，请求固定携带 `bookKey`、`categoryCode`、`limit`、`mutationId` 和 `expectedVersion`。创建时 `expectedVersion=0`；更新时必须等于当前正版本。删除继续使用 `DELETE /api/budgets/{categoryCode}`，要求 query 参数 `bookKey`、`mutationId`、`expectedVersion`；成功仍为 200 和既有消息结构。
- 缺少 `expectedVersion` 返回 400 `EXPECTED_VERSION_REQUIRED`；不提供无版本写入入口或旧 Android 后门。
- 每个逻辑 mutation 最多使 version 增加一次；版本冲突返回足以让客户端重新拉取的当前资源标识，不自动选择本地或远端覆盖。
- Android 与后端在同一交付中升级。既有 Transaction/Budget 成功路径、方法和状态码只在明确的 V5 设计范围内做增量扩展。

Transaction 响应固定包含 `id`、`bookKey`、`clientTransactionId`、`amount`、`categoryCode`、`categoryName`、`type`、`remark`、`merchant`、`date`、`createdAt`、`version` 和 `lastMutationId`。Budget 响应固定包含 `bookKey`、`categoryCode`、`limit`、`spent`、`version` 和 `lastMutationId`。JSON 金额继续使用后端十进制数，Android 必须通过十进制字符串语义精确转成分值 Long。

稳定错误分类为：同一幂等标识携带不同内容返回 409 `IDEMPOTENCY_CONFLICT`；expectedVersion 与当前版本不一致返回 409 `VERSION_CONFLICT`；不支持的 bookKey 返回 400 `UNSUPPORTED_BOOK_KEY`。冲突响应沿用 `ApiErrorResponse`，不泄露其他用户资源；跨用户与不存在继续统一 404 `RESOURCE_NOT_FOUND`。

### 10.4 物理删除与重试语义

本阶段继续物理删除 Transaction 和 Budget，不增加服务端 mutation receipt、删除回执表或 tombstone 表。

pending DELETE 只能由两种相互独立的证据完成：本节定义的“直接 DELETE 响应证据”，或者第 13.5 节定义的“完整快照缺失证据”。两者不能混用；完整快照缺失不是 DELETE 404。

- 对应 DELETE 成功返回 Transaction `204 No Content` 或 Budget 200 时，直接完成该 pending DELETE。
- 资源存在时，服务端先按已认证 userId 和 bookKey 验证所有权，再检查 expectedVersion 并执行删除；mutationId 用于该请求的识别、日志关联和并发控制。
- 物理删除后资源的 `lastMutationId` 一并消失，服务端不承诺第二次请求能重放第一次删除的 204/200 响应；再次删除按资源不存在返回 404。
- Android 只有同时满足以下全部条件，才能把 DELETE 返回的 404 解释为“删除目标状态已经达成”：当前用户已重新通过服务端认证；当前打开的是同一 userId 的独立 Room；该 Outbox 项由本地为一个以前已确认同步成功且具有 remoteId 的资源创建；该 404 明确来自该项 DELETE 请求，而不是 create、update、pull、普通查询或未知请求。
- 对应 DELETE 返回成功，或其 404 满足上述全部条件后，Android 在同一 Room transaction 中把该 DELETE Outbox 标记完成并移除本地删除占位。任一条件不满足时保留本地数据和 Outbox，进入可诊断失败状态。
- 不能因另一个账号、错误数据库或未知资源的 404 删除本地数据。普通查询、创建、更新、pull 或来源不明的 404 都不能解释为同步成功。
- mutationId 在资源存在期间仍承担请求识别与并发控制，但物理删除后不具备永久服务器重放能力。

因此“相同业务结果”分为两类：create/update 重放返回同一资源状态和同一 version，且不发生第二次写入；delete 只能由直接响应证据或第 13.5 节的完整快照缺失证据证明目标已不存在，不能声称服务端重放了原 204/200。

## 11. 多设备 Session 上限

- 每用户最多五个未撤销且未过期的有效设备 Session。
- 同一 deviceId 再次登录时，在同一事务中撤销并替换原 Session，不累计重复 Session。
- 第六台新设备成功登录时，在同一事务中撤销 `lastUsedAt` 最早、再以 `createdAt` 和 ID 稳定排序的有效 Session。
- 对用户 Session 集合使用数据库锁和事务串行化并发登录，数据库约束或等价串行化策略保证提交后不超过五个。
- 被撤销 Session 的活动 Refresh Token 立即失效。
- 已签发无状态 Access Token 仍最多延迟 15 分钟失效，不得宣称立即撤销。

## 12. 网络客户端与刷新

- `AuthApi` 与 `BusinessApi` 分离。
- refresh 使用独立 OkHttp Client，不安装普通业务 Authenticator，不进入通用自动重试链。
- Business client 只向配置的可信 API origin 附加 Authorization；重定向或跨主机请求不得携带凭据。
- 多个并发 401 通过进程级 single-flight 共享一个 refresh 结果。每个等待请求最多在成功 refresh 后重试一次。
- refresh 调用自身的 401 不得递归触发 refresh；禁止无限 401 循环和通用 POST 重放。
- Release 只允许 HTTPS。Debug 仅对明确的模拟器本地后端允许 HTTP，不继续使用全局 `usesCleartextTraffic=true`。
- Release 关闭 HTTP 日志。Debug 最多记录方法、受控路径模板、状态码和耗时。
- 禁止记录 Header、query、请求体、密码、验证码、Token、邮箱正文、账目内容、数据库密钥或完整异常中的敏感内容。

## 13. 离线业务与同步

### 13.1 离线边界

已认证并已打开数据库的当前用户可以离线查看、新增、修改、删除个人账本本地数据，所有写操作进入 outbox。离线不允许登录、注册、邮箱验证、密码流程、退出全部设备、AI 请求或共享账本写操作。未来共享账本离线第一版最多只读已缓存数据。

网络恢复后顺序固定为：

1. 恢复认证。
2. 确认返回 userId 与已打开数据库归属一致。
3. 获取分类。
4. 按顺序上传本地操作。
5. 拉取服务端账单和预算。
6. 合并无冲突数据，保留失败和冲突项。

Refresh 失败时立即停止业务请求和同步，关闭并锁定数据库，清除内存 Access Token，进入带原因提示的登录页。待同步数据只允许同一 userId 重新登录后恢复，绝不能上传到其他账号。

### 13.2 触发与互斥

第一版只在登录或冷启动恢复成功、App 回到前台、App 正在前台且网络恢复、本地变更短暂防抖后触发同步。所有触发汇入一个 single-flight 同步任务。App 被关闭、处于锁定状态或未完成身份确认时，不打开数据库、不执行同步。第一版不引入 WorkManager。

### 13.3 Outbox 顺序与失败隔离

- Outbox 的 `sequence` 在当前用户数据库内稳定、单调且不可复用。同一实体的操作严格按 sequence 执行，前序未完成时后序不得越过。
- 一个实体进入版本冲突、远端删除冲突或永久失败时，只阻塞该实体后续依赖操作。不相关实体可以继续同步；未来不同 bookKey 也彼此隔离。单个坏操作不能让整个用户 Outbox 永久停住。
- 网络错误、5xx、429 和其他明确可重试失败使用有上限的指数退避与抖动，保留原 mutationId、operationId、expectedVersion 和规范化请求内容。
- 请求一旦可能已经发送到服务端，包括连接在完整响应前中断或结果未知，operationId、mutationId 和规范化请求内容立即冻结，不得修改 payload 后复用同一个 mutationId。
- 认证失败先停止全部业务同步并恢复身份；userId 或数据库归属不一致立即安全停止，不能作为普通实体失败继续。

### 13.4 Outbox 合并边界

- 对尚未尝试发送的本地新建实体，CREATE 后的多次本地 UPDATE 可以在同一 Room transaction 中合并进 CREATE 的最终内容，沿用尚未发送的 CREATE mutationId。
- CREATE 后又 DELETE，且 CREATE 从未尝试发送，可以在同一 Room transaction 中删除本地实体和对应 Outbox，不请求服务端。
- CREATE 一旦尝试发送或结果未知，原 CREATE 的 mutationId 和规范化内容冻结；后续 UPDATE/DELETE 生成新的 mutationId，并按 sequence 等待 CREATE 结果确定。
- 对已同步实体，多个从未尝试发送的连续 UPDATE 可以合并为最终目标状态，保留最早未发送 UPDATE 的 operationId、sequence 和 mutationId，并原子替换其规范化目标状态。某个 UPDATE 一旦尝试发送，其 operationId、mutationId、expectedVersion 和内容冻结；后续修改生成新 mutationId。
- 从未发送的 UPDATE 后出现 DELETE 时，DELETE 可以在同一 Room transaction 中取代该 UPDATE，但 DELETE 必须携带当前已知 serverVersion 作为 expectedVersion，并使用新的 mutationId。
- 冲突不能通过静默覆盖、自动增加 expectedVersion、改写已发送 payload 或丢弃 Outbox 解决。

### 13.5 全量 Pull 与合并

当前阶段没有增量 cursor 或删除 tombstone API。Transaction 和 Budget pull 是已认证当前用户 `bookKey=personal` 的服务端全量快照；共享账本仍只保留 bookKey 与模型扩展点，不实现共享成员、权限或离线写入。

#### 13.5.1 完整快照验收

只有同时满足以下条件，某一实体类型、某一 bookKey 的响应才能被标记为完整快照：

- HTTP 请求成功，响应体已经完整读取，并且 JSON/DTO 完整解析和校验成功。
- 响应范围已经确认属于当前重新认证的 userId、目标实体类型和 bookKey。
- 当前第一版没有分页，因此 Transaction 与 Budget 各自以一次完整成功响应作为该实体类型的完整快照；两个实体类型分别验收，互不替代。
- 如果未来引入分页，必须成功取得所有页面，验证页序连续、无缺页、无重复页，并确认服务端结束条件成立。
- 该实体类型的全部结果准备完成后，才允许在当前 userId 的独立 Room transaction 中执行 merge。

超时、断网、取消、非成功 HTTP 响应、响应体截断、JSON/DTO 解析或校验失败、分页缺页或重复、无法确认最后一页，或者 userId、实体类型、bookKey 范围无法确认时，该实体类型的快照整体验收失败，不进入 merge，也不得执行任何基于“服务端缺失”的本地删除。merge transaction 失败时必须整体回滚，不发布任何合并结果或缺失项删除。

不同实体类型的快照分别验收和合并。例如 Transaction 快照完整而 Budget 请求失败时，只能在当前用户 Room 中合并 Transaction；Budget 本地状态保持不变，绝不能把失败请求解释为空 Budget 快照。

#### 13.5.2 合并规则

通过完整性验收的快照才能在当前 userId 的独立数据库内使用 Room transaction 执行以下合并。merge 不能跨 userId、跨数据库或通过清空 Room 表后重插实现：

- 服务端存在、本地不存在：插入本地 `SYNCED` 数据。
- 两端都存在且本地没有 pending/conflict：以服务端版本更新本地。
- 两端都存在且本地有 pending：服务端 version 等于本地操作的基准 version 时保留本地待同步内容；服务端 version 已前进时进入明确版本冲突，不静默覆盖。
- 本地为 `SYNCED` 但服务端快照不存在：视为可能在另一设备删除，删除该本地同步副本。
- 本地有 pending CREATE：即使服务端快照不存在也保留。
- 本地有 pending UPDATE 但服务端快照不存在：标记“远端已删除”冲突，保留本地草稿和 Outbox。
- 本地有 pending DELETE 时，完整快照缺失证据必须同时满足：当前 userId 已重新认证；当前打开同一 userId 的 Room；该 Outbox 创建时已经持久化目标曾确认同步成功及其 remoteId；当前实体类型和 bookKey 的快照已通过第 13.5.1 节的完整性验收；该 remoteId 在完整快照中不存在。满足全部条件后，在本次 merge transaction 中完成 pending DELETE，并移除本地删除占位和 Outbox。
- 本地 `CONFLICT` 数据不得被全量快照静默覆盖或删除。

完整快照缺失证据证明的是目标在当前完整服务端集合中已经不存在，不是 DELETE 404，也不代表服务端重放了原 204/200。它与第 10.4 节的直接 DELETE 响应证据相互独立，任一证据完整成立即可完成 pending DELETE；两者都不成立时必须保留本地删除占位和 Outbox。

### 13.6 冲突

- 幂等重复和响应丢失由 mutation UUID、客户端 UUID 与服务端唯一约束处理。
- 版本冲突和远端删除冲突保留本地待处理操作及已知服务端状态，不自动 last-write-wins。
- 用户通过冲突入口查看两侧信息后选择重新应用、接受服务端或取消本地变更；选择本身产生新的、带当前 expectedVersion 的 mutation。
- 认证失败、永久校验失败、版本冲突、远端删除冲突和可重试网络失败必须使用不同安全分类，避免无限重试。

## 14. 同步 UI

- 正常联网且无待处理状态时不显示网络组件。
- 离线时持续显示“离线模式，N 项待同步”。
- 网络恢复并真正开始业务同步时显示“正在同步”。
- 只有 outbox 提交、拉取和合并完成后才短暂提示“同步成功”。
- 网络恢复或 Refresh 成功不能单独触发“同步成功”。
- 部分失败和版本冲突持续显示，并提供查看、重试或处理入口。
- 状态同时使用文字、图标和可访问语义，不能只靠颜色。
- 第一版只使用 App 内提示，不使用 Android 系统通知。

## 15. 认证与账户页面

必须覆盖登录、注册、邮箱验证、重发验证邮件、忘记密码、重置密码、`LockedOffline`、本地数据库错误、修改密码、当前设备退出、退出全部设备和清除此账号本机数据。

- 注册成功进入验证码页，不创建 Room。
- 注册初次邮件发送失败时账号可能已经创建；客户端进入待验证流程并提供重发，不盲目重复注册。
- 邮箱验证成功自动登录，然后按安全顺序保存凭据并打开用户数据库。
- 密码重置成功不自动登录，回到登录流程。
- 不提供历史账号列表或快速账号切换。
- “我的”页面显示当前认证用户，不再显示“默认用户”，并可提示旧数据库文件存在。

## 16. 退出、锁定与清除

### 16.1 在线

当前设备退出先请求服务端撤销当前 Session；无论响应是否可确认，都清除本机 Token、销毁用户组件并关闭数据库。无法确认服务端结果时，UI 说明本机已退出但服务端撤销状态未知。退出全部设备必须联网成功后才宣称完成；成功后清除本机凭据并关闭数据库。

### 16.2 离线退出对话框

- “锁定应用”（推荐）：关闭数据库、销毁用户组件、清除内存 Access Token，保留加密 Refresh Token、数据库和 outbox。
- “仅从本机退出”：清除本机 Access/Refresh Token，关闭并锁定数据库；服务端 Session 未撤销。待同步数据只允许同一账号重新登录后恢复。
- “取消”：继续离线使用。

不得把“仅从本机退出”描述为服务端已经安全退出。

## 17. 错误与安全失败

- 认证恢复失败：关闭数据库并进入带原因的 `SignedOut`。
- 冷启动无网：`LockedOffline`，不显示用户数据。
- Keystore 密钥失效、数据库密钥缺失、SQLCipher 密文损坏：`FatalLocalDataError`，保留原文件，不创建明文替代品。
- Refresh 响应丢失或新 Token 保存失败：清除不可证明有效的凭据并重新登录。
- 用户归属不匹配：立即中止同步、关闭数据库、记录不含标识值的安全事件分类。
- V5 幂等冲突或版本冲突：保留 outbox，进入可处理状态，不自动覆盖。
- 日志只记录随机事件 ID、受控动作、错误分类、状态码和耗时；不记录秘密或账目。

## 18. 测试与验收原则

实现必须覆盖 Android 单元测试、MockWebServer、Room/SQLCipher instrumentation、Compose UI、后端 PostgreSQL migration/integration、多设备并发、响应丢失、版本冲突、双账号隔离、错误密钥、冷启动/弱网/离线恢复、退出锁定、备份排除、日志秘密扫描、真机冷启动性能和完整端到端流程。

最终合并门禁包括：

- Android `testDebugUnitTest`
- Android `assembleDebug`
- Android instrumentation
- 后端完整测试连续两次
- `GET /api/health` 返回 200
- `git diff --check`
- 真机冷启动性能记录
- 敏感值日志扫描
- 受保护范围检查

数据库认证测试仍只能使用 `postgres-test` 与 `TEST_DB_*`；邮件测试只使用 Fake/mock，不连接真实 SMTP。

## 19. 交付边界

后续 implementation plan 必须按工作流拆分并保持跨端契约的原子交付：V5 Android 与后端共同升级；Session 上限与并发测试共同交付；安全存储、数据库管理器和认证门完成前不得接入主界面；outbox 与服务端幂等/版本契约完成前不得启用离线写同步。

规划或实施不得修改 V1–V4，不得恢复 `frontend/`，不得引入本设计非目标，也不得在缺少审核计划时直接编码。

## 20. 已确认决策追踪

| 需求组 | 本文位置 |
| --- | --- |
| A 应用入口和认证状态 | 第 5 节 |
| B 离线业务边界 | 第 13 节 |
| C 离线退出 | 第 16 节 |
| D Token 与安全存储 | 第 6 节 |
| E 每用户独立加密 Room | 第 7 节 |
| F 旧版数据库 | 第 8 节 |
| G 账本模型与共享预留 | 第 9 节 |
| H 金额 | 第 9 节 |
| I 用户 Room Schema | 第 9 节 |
| J 后端 V5 最小契约 | 第 10 节 |
| K 多设备 Session | 第 11 节 |
| L 网络客户端 | 第 12 节 |
| M 同步触发 | 第 13 节 |
| N 同步 UI | 第 14 节 |
| O 认证页面 | 第 15–16 节 |
| P 依赖组织 | 第 4 节 |
| Q 不在范围 | 第 3 节 |

本文的产品、安全和跨端契约决策均已确定。SQLCipher 具体依赖版本只允许在 implementation plan 阶段从仍受维护且与当前 Room 兼容的版本中核对并固定，不得改变本文已经确定的加密、隔离和安全失败语义。
