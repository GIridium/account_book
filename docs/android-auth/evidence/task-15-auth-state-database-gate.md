# Task 15 — 认证状态机与安全用户数据库门禁证据

日期：2026-08-24
分支：`feature/android-auth-cutover`
任务基线：`88001240d1bf569c647065a644ad8e13cf4184ff`

## 开始门禁与精确范围

- Cutover 开始 HEAD、分支、干净状态与无 upstream 均符合门禁；Stable 分支保持 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净。
- 旧数据库哨兵开始值为 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`，sidecar 与其他数据库文件均为 0。
- 除计划内 Task 15 路径外，用户明确追加授权了 `BusinessAuthenticator.kt`、`ApiClientFactory.kt` 与 `CredentialStore.kt`，且用途只限共享 Task 14 安全 Refresh 恢复与冷启动严格凭据发现。未修改 Gradle、Manifest、资源、Room schema、后端、设计、实施计划或 Task 14 evidence；未新增 `.java`。

## 七状态与串行门禁

- 固定七种状态为 `SignedOut`、`Registering`、`AwaitingEmailVerification`、`RestoringSession`、`LockedOffline`、`Authenticated` 与 `FatalLocalDataError`。`AuthCoordinator` 使用单一 `Mutex` 串行状态事件；非法转换固定失败，旧 recovery attempt 不能发布覆盖新 attempt。
- 无凭据冷启动直接进入 `SignedOut`，未创建网络 client、未发网络、未开数据库。有凭据但明确离线时进入 `LockedOffline`，Refresh 调用数和数据库 open 数均为 0；Refresh transport 暂时失败同样保留当前凭据并锁定离线。
- `CredentialStore.readCurrentCredential()` 复用现有 `readRecord()`、AEAD 解密、严格格式和 canonical UUID 校验，返回现有可销毁且固定脱敏的 `RefreshCredential`。无凭据返回空；损坏、错误格式、非 canonical owner 与错误 key 均安全失败且不修改原密文；调用结束销毁 credential，Token defensive copy 明确清零。
- `SharedSessionRefreshRecovery` 是 `BusinessAuthenticator.kt` 内唯一共享恢复核心。业务 401 与冷启动共同复用 Refresh DTO 验证、canonical owner 核对、常量时间 compare-and-rotate、owner + expected Token 条件清理和 AccessSession 发布；没有伪造请求 tag/generation，没有第二套 `RefreshApi`、CredentialStore 或持久化。
- 业务 401 的原语义保持：50 并发 single-flight、A→B 隔离、429 保留匹配凭据、每请求最多一次 replay、响应丢失/无效响应/轮换不确定时条件清理均通过原 Task 14 回归。

## 用户组件、数据库与 A→B 顺序

- `UserSessionComponent` 只绑定一个 canonical userId、一个 `UserDatabaseHandle` 与一个可取消 scope；阻止新引用后立即停止 scope，清理阶段移除 handle 引用，所有字符串表示固定脱敏。
- 冷启动恢复只有在后端 Refresh 完整成功、响应 userId 等于 credential owner、状态 attempt 仍为当前且数据库目标 owner 精确相同后才打开数据库、创建唯一组件并发布 AccessSession。错误响应 userId 为 0 open、0 handle、0 AccessSession。
- A→B 的固定顺序经生命周期事件证明：阻止 A 新引用并停止 scope，撤销 A handle，关闭 A 数据库，清 factory passphrase 与引用；之后才认证并打开 B。A stale component 与 handle 均 fail closed，不能访问 B；并发 recovery 只有最新 attempt 可发布，任意时刻 handle 数最多为 1。
- 错误 key、包装损坏、数据库损坏与 open 失败沿用 Task 12 fail-closed 管理器语义；状态进入 `FatalLocalDataError`，不发布 AccessSession，不恢复旧数据库或旧 Repository 链路。
- `AccountBookApplication` 建立进程 `AppContainer`；客户端延迟到确有凭据并尝试恢复时才构造。Debug 使用既有批准 loopback origin；Release allowlist 默认空，未配置正式 HTTPS origin 时 fail closed。`MainActivity.onCreate` 只渲染 `AuthStateRoot`；`Authenticated` 只显示“账本组件准备中”，不创建旧 NavHost、Category、CRUD、Outbox 或同步入口。

## JVM、并发与构建结果

- `AuthCoordinatorTest`：6/6；`BootstrapCoordinatorTest`：8/8，覆盖无凭据、离线、在线成功、Refresh 失败、错误 userId、损坏凭据、错误 key、A→B、并发 attempt、最多一个 handle、stale 引用与本地开库失败。
- Task 14 回归：`BusinessAuthenticatorMockWebServerTest` 11/11、`RefreshAtomicPublicationTest` 6/6、`RefreshSingleFlightTest` 3/3；其中 50 并发请求继续恰好共享一次 Refresh。
- 完整 Debug JVM：100 tests，0 failures，0 errors，0 skipped。
- `assembleDebug`、`assembleRelease` 与 `assembleDebugAndroidTest` 全部成功。Debug APK 为 `com.example.account_book.cutover`、label `Account Book Cutover`；Release APK 为 `com.example.account_book`、label `account_book`；test APK 为 `com.example.account_book.cutover.test`，instrumentation target 为 `com.example.account_book.cutover`，namespace 保持 `com.example.account_book`。

## 设备、安全入口与冻结证明

- 设备仅为 `emulator-5554`，状态 `device`，型号 `sdk_gphone64_x86_64`，API 35，ABI `x86_64`。逐行完整字符串精确证明 Stable 与 Cutover 两包同时存在，并精确证明 test package/target。
- 只以 `install -r` 安装 Cutover Debug，以 `install -r -t` 安装 Cutover test；两条命令独立成功。Release 只构建，未安装。
- Task 15 定向 instrumentation 2/2；完整 Cutover instrumentation 13/13。真实测试前缀 SQLCipher/Keystore 数据库证明认证前零库、匹配认证后单 handle、A→B 顺序、stale handle fail closed、personal book 可读，并在 teardown 后删除两用户测试 DB、sidecar、包装目录和测试 alias。
- 正常 COLD 启动的前台组件为 `com.example.account_book.cutover/com.example.account_book.MainActivity`；UI 仅显示安全维护标题/消息，无底部导航、认证后业务入口或 click action。数据库目录只含跨 Task `account_book_db` 哨兵；UID netstats 没有带收发字节的条目，目标进程 27 行 Logcat 对 Token、认证/业务 API、数据库名、Room/SQLite/SQLCipher、业务值和原始异常的禁止模式命中为 0。
- 哨兵结束值仍为 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`，WAL/SHM/journal 为 0/0/0，除哨兵外数据库和 Task 15 no-backup 测试资源均为 0。
- Stable 包只读取 `pm list packages`、`pm path` 与批准的 `dumpsys package` metadata；前后 code/resource path、version、安装/更新时间与 installer 完全一致，同口径 SHA-256 为 `68a933aa7ad1e6e5aa4b4d2fe994c9695cdc228109125cc3b0ec914ca5451564`。未启动、覆盖、清除、卸载、instrument 或访问 Stable 数据。
- Stable Git 分支、HEAD、引用与干净状态未变化。未连接真实后端或 SMTP，未操作 Docker、PostgreSQL 或 Redis。

## 提交门禁

`git diff --check`、精确文件范围、Kotlin-only、七状态、恰好三个 OkHttpClient、单一 RefreshApi、秘密模式、禁止本地产物入 Git、测试资源清理、Stable 冻结与哨兵复核全部通过后，只暂存实际 Task 15 文件并创建独立提交 `feat: gate cutover user database behind authentication`。不 amend、不 push、不 merge；Task 16 未开始。
