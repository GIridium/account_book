# Task 12 — 单活用户数据库管理与旧运行时入口退役证据

日期：2026-08-12
基线提交：`00c1aa915caddd6d6a16c7f76418cfd2c7b24f27`
分支：`feature/android-auth-cutover`

## 交付范围

本任务实现安装级 identity 加盐的 HMAC-SHA-256 用户数据库文件映射、每用户独立随机 SQLCipher 数据库密钥及版本化 owner-bound 包装记录、Mutex 串行的单活 `UserDatabaseManager`、可撤销 handle、只读旧库存在性 detector 和 instrumentation 专用精确清理边界。旧 `AppDatabase` singleton、`MIGRATION_1_2` 与 destructive fallback 已随文件删除；旧 Entity/DAO/Repository 仅保留为不可达编译遗留。

生产变更严格限于：

- `security/SecurityAliases.kt`
- `security/SafeDiagnosticLogger.kt`
- `security/DatabaseKeyStore.kt`
- `data/user/UserDatabaseFiles.kt`
- `data/user/UserDatabaseHandle.kt`
- `data/user/UserDatabaseManager.kt`
- `data/user/LegacyDatabaseDetector.kt`
- 删除 `data/local/AppDatabase.kt`

测试严格限于计划中的 `UserDatabaseFilesTest`、`UserDatabaseManagerTest`、`UserDatabaseLifecycleInstrumentedTest` 与 `LegacyDatabaseIsolationInstrumentedTest`。另更新本 evidence 与 `PROGRESS.md`。未修改 `AtomicEncryptedFileStore`、`DeviceIdentityStore`、`UserDatabase`、Gradle、Manifest、资源、MainActivity、schema、backend 或 Flyway。

## TDD 与静态合同

红灯首先在两个计划 JVM 文件中固定文件隐私、单活生命周期和旧 builder 退役；生产类型尚不存在时，定向测试按预期在编译阶段失败。最小实现后定向 JVM 最终 10/10，完整 Debug JVM 最终 46 tests、0 failures、0 errors、0 skipped。

静态与运行时合同证明：

- userId 只接受规范小写 UUID；文件名和包装目录使用安装 identity 作为 HMAC key 派生的 64 位十六进制 owner key，不使用裸 userId hash，也不暴露原始 userId、邮箱或用户名。
- 每用户生成独立 `SecureRandom` 32-byte `ByteArray` 密钥；包装记录含固定 magic/version/purpose、规范 userId 与 opaque owner，外层严格使用 `EncryptionPurpose.DATABASE_KEY`。
- 数据库已存在但包装缺失、错误 alias/AAD、包装损坏、owner/purpose mismatch、错误数据库 key、损坏 SQLCipher 文件均 fail closed；真实设备测试逐项证明数据库与包装输入 SHA-256 不变。
- 解包 raw key 在建立 factory 专用副本后立即清零；factory 持有的副本保留至最终 close，所有成功、开库失败和初始化失败路径均关闭对象并无条件清零。
- SQLCipher 顺序固定为 `Logger.setTarget(NoopTarget())` → logging policy gate → native load → factory → Room open；无 destructive fallback。
- open/close/switch/destroy 由单一 Mutex 串行。A→B 事件顺序精确为撤销 A handle、关闭 A、清零 A factory passphrase、清除 A 引用，再打开并发布 B。B 打开失败后 active 状态为空，不复活 A。
- 40 个并发 A/B open/switch 的 JVM 测试证明最大 active session 为 1，无双句柄或死锁；真实设备 A→B 测试证明 stale handle 与预先取得的 DAO 均 fail closed。
- 删除 A 的独立包装记录后 B 的包装记录和解包 key 保持有效；共享的数据库包装 alias 未被删除。
- 首次开库事务只种一个默认 `personal` / `PERSONAL` / `CNY` / `LOCAL_ONLY` Book，不创建 shared/sample Book 或默认 Category；关闭重开后 personal 不重复且数据保留。
- `LegacyDatabaseDetector` 只对 `account_book_db` 主文件执行 `isFile` 存在性判断。生产树中该名称只出现在 detector；旧 builder、migration 与 fallback 字符串均为零。
- instrumentation 清理入口同时校验 Cutover package/UID、固定测试 DB 前缀、解析后的 databases/no-backup 根和 test alias；只删除登记用户的测试 DB、sidecar、包装记录、原子临时文件和对应 test alias。

## 构建、APK 身份与设备验收

- `testDebugUnitTest`：46/46。
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest`：全部成功。
- 实际 Debug APK：`com.example.account_book.cutover`，label `Account Book Cutover`。
- 实际 Release APK：`com.example.account_book`，label `account_book`。
- 实际 test APK：`com.example.account_book.cutover.test`，target `com.example.account_book.cutover`。
- namespace：`com.example.account_book`。
- 设备：`emulator-5554`，`sdk_gphone64_x86_64`，API 35，ABI `x86_64`。
- 只使用 `install -r` 安装 Cutover Debug，使用 `install -r -t` 安装 test APK；两条命令独立退出码均为 0。Release 未安装。
- Task 12 定向 instrumentation 最终 4/4；完整 Cutover instrumentation 在最终字节码上连续两轮均 11/11，第二轮再次证明前一轮测试资源零残留。

真实 SQLCipher/Keystore 测试覆盖加密文件头、正确 key 重开、personal 幂等、A→B 单活、key/包装独立、stale 引用关闭，以及所有批准失败场景的文件保全。每个 case 的 `@Before`/`@After` 均证明 Task 12 DB、WAL/SHM/journal、包装密文、原子临时文件和 test alias 前后归零。

最终独立冷启动为 `LaunchState: COLD`，前台组件精确为 `com.example.account_book.cutover/com.example.account_book.MainActivity`。维护页 instrumentation 继续证明没有底部导航、账目、预算、AI、共享账本或添加账本入口；正常入口未取得 Manager handle，databases 目录前后都只有旧库哨兵。目标 Cutover PID 的 23 行 Logcat 在数据库、认证/业务网络、秘密、原始异常和业务对象五类禁止模式中命中均为 0。

## 冻结、哨兵与资源

跨 Task 哨兵最终仍为：

| 属性 | Task 11 最终 | Task 12 最终 |
| --- | --- | --- |
| SHA-256 | `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355` | 相同 |
| 长度 | 40 bytes | 相同 |
| mtime | `1785651825805` | 相同 |
| WAL/SHM/journal | 0/0/0 | 0/0/0 |

除哨兵外，最终测试 DB、sidecar、包装记录、原子临时文件、test alias 和 Task 12 no-backup 目录均为零。Room schema 仍为 version 1、6 表，identity hash `916fdd90fdf6306ed4e1581514c15919`，JSON SHA-256 `0a8c647da9eeb8bf6453766afebe68cafea94eb3cabbffdb97325d25aea5140b`；SQLCipher 4.17.0、AndroidX SQLite 2.6.2、Room 2.6.1 均未变化。

Stable 包只执行批准的 `pm list packages`、`pm path` 与 `dumpsys package` metadata 读取；本轮固定规范化口径的前后 SHA-256 均为 `41d1612e350d7bd9f5a5fbb6283003e21dab5f79647fa49c5c2adae0566f622f`。Stable Git 分支 `feature/android-auth`，HEAD 与引用均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净；没有启动、写入或 instrumentation Stable 包。

最终批准范围、秘密扫描、旧 runtime/legacy 引用、schema/backend/Gradle/Manifest 零变化与 `git diff --check` 均通过。未操作 Docker、PostgreSQL、Redis、SMTP 或真实网络服务；未 push、merge、rebase、reset 或 amend。Task 13 未开始。
