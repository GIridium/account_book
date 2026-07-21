# Android 认证与用户数据不变量

任何实现、重构、测试替身或迁移都必须满足以下规则。违反任一安全不变量时应安全失败，不得通过降级为明文、跳过认证或清空数据继续运行。

## 身份与导航

- INV-AUTH-001：只有 `Authenticated` 可以创建主 NavHost、底部导航和 `UserSessionComponent`。
- INV-AUTH-002：冷启动必须联网恢复身份；`LockedOffline` 不打开、不读取、不展示用户 Room。
- INV-AUTH-003：Activity 重建、短暂后台、深链接、saved state 和导航历史不能绕过认证门，也不能重复初始化数据库。
- INV-AUTH-004：网络恢复后必须先恢复认证并核对 userId，再同步。
- INV-AUTH-005：待同步数据只能由其原 userId 继续处理，绝不能上传到其他账号。

## Token 与 Session 生命周期

- INV-TOKEN-001：Access Token 只存在于进程内存。
- INV-TOKEN-002：Refresh Token 每次使用严格轮换；客户端 refresh single-flight，等待请求最多重试一次。
- INV-TOKEN-003：新 Refresh Token 原子加密保存成功后，才发布新 Access Token。
- INV-TOKEN-004：Refresh 保存失败、响应丢失或状态不可证明时要求重新登录，不回退旧 Token。
- INV-TOKEN-005：Session 与 Refresh Token 撤销立即生效；已签发无状态 Access Token 最多延迟 15 分钟失效。
- INV-TOKEN-006：每用户最多五个有效设备 Session；同 deviceId 不累计重复 Session。

## 密钥与本地存储

- INV-KEY-001：Refresh Token 使用不可导出的 Keystore AES-GCM 密钥包装。
- INV-KEY-002：数据库密钥与 Refresh Token 密钥用途、alias 和密文格式严格隔离。
- INV-KEY-003：Refresh Token、deviceId、待验证邮箱和包装数据库密钥只进入 no-backup 私有存储。
- INV-KEY-004：Refresh Token、数据库、密钥和认证状态禁止云备份与设备迁移。
- INV-KEY-005：不使用 `EncryptedSharedPreferences`，不在日志或队列保存密码、验证码、Token 或密钥。

## 每用户数据库隔离

- INV-DB-001：每个 userId 独立数据库文件、独立随机密钥；文件名不暴露邮箱、用户名或原始 userId。
- INV-DB-002：同一时刻最多打开一个用户数据库，Repository 只能绑定该数据库。
- INV-DB-003：数据库打开前必须完成身份恢复和 userId 归属确认。
- INV-DB-004：密钥丢失、密文损坏或打开失败时保留原数据并进入 `FatalLocalDataError`，禁止同名明文替代或自动覆盖。
- INV-DB-005：禁止 `fallbackToDestructiveMigration()`。
- INV-DB-006：清除本机数据只影响当前账号数据库、WAL/SHM、outbox 和对应数据库包装密钥。

## bookKey、Schema 与金额

- INV-DATA-001：所有 Transaction、Budget 和 sync operation 必须携带 bookKey；个人账本固定为 `personal`。
- INV-DATA-002：Transaction 的 Android UUID localId 与服务端 ID 分离。
- INV-DATA-003：Budget 的本地业务唯一键是 `bookKey + categoryCode`。
- INV-DATA-004：业务变更和 outbox 操作在同一 Room transaction 内提交。
- INV-DATA-005：金额只以 CNY 分值 `Long` 持久化和计算，禁止 Float/Double；与 BigDecimal 精确转换。
- INV-DATA-006：Android 业务引用稳定 categoryCode，不硬编码数据库 categoryId。

## 同步、幂等与版本

- INV-SYNC-001：多个同步触发只运行一个同步任务。
- INV-SYNC-002：创建重试不得生成重复账单；同一幂等标识携带不同内容必须冲突。
- INV-SYNC-003：已存在 Transaction/Budget 的更新和删除必须携带 expectedVersion；缺少版本必须拒绝，无绕过入口。
- INV-SYNC-004：版本冲突保留本地操作和服务端状态，不自动 last-write-wins。
- INV-SYNC-005：网络恢复、Refresh 成功和业务同步成功是三个不同状态，UI 不得混淆。
- INV-SYNC-006：相同 mutationId 的规范化内容幂等检查必须先于 expectedVersion 检查；每个逻辑 mutation 最多使 version 增加一次。
- INV-SYNC-007：一旦请求可能已经发送，operationId、mutationId、expectedVersion 和规范化请求内容不可变；退避重试必须复用原请求。
- INV-SYNC-008：同一实体严格按稳定单调 sequence 执行；冲突或永久失败只阻塞该实体，独立实体允许继续。
- INV-SYNC-009：pull 不得静默覆盖或丢弃 pending CREATE、pending UPDATE 或 CONFLICT 数据，也不得通过清空 Room 表后重插实现。
- INV-SYNC-010：只有已重新认证同一 userId、已打开同一用户 Room、目标曾确认同步且有 remoteId、404 明确来自对应 pending DELETE 时，Android 才能把 404 视为删除目标状态成功。
- INV-SYNC-011：全量 pull 和 merge 只能在当前已认证 userId 的独立 Room transaction 内执行，禁止跨 userId 或跨数据库处理。
- INV-SYNC-012：只有 HTTP 成功、响应完整读取并解析校验、userId/实体类型/bookKey 范围确认，且未来分页时所有页面连续完整并确认结束的快照，才能触发基于缺失的本地删除；不完整快照绝不能触发缺失项删除，不同实体类型必须分别验收。

## 后端与兼容性

- INV-BE-001：V1–V4 不变；所有数据库增量只通过新 V5。
- INV-BE-002：Transaction/Budget 既有成功路径、方法和状态码只做明确的增量扩展。
- INV-BE-003：健康检查、认证和无关业务接口不得因 V5 受影响。
- INV-BE-004：普通业务请求继续使用 15 分钟无状态 Access Token，不增加逐请求 Session 查询。
- INV-BE-005：邮箱验证成功自动登录；密码重置成功不自动登录。

## 日志与秘密

- INV-SEC-001：Release 只允许 HTTPS并关闭 HTTP 日志；Debug 明文 HTTP 仅限明确本地模拟器 origin。
- INV-SEC-002：Authorization 只发送到可信 API origin，不随跨主机重定向传播。
- INV-SEC-003：日志不得包含 Header、query、请求体、密码、验证码、Token、邮箱内容、账目、数据库密钥、私钥、Pepper 或凭据。
- INV-SEC-004：环境检查只记录变量是否存在，不读取或输出真实值；不得读取真实 `.env`。

## LEGACY 发布门禁

- INV-LEGACY-001：`account_book_db` 正常流程只检查存在性，不打开、读取、上传、归属或自动删除。
- INV-LEGACY-002：正式发布必须完成 `LEGACY_ANDROID_DATABASE_DISPOSITION`。
- INV-LEGACY-003：正式发布必须保留并完成 `LEGACY_DEFAULT_USER_REMOVAL`。
