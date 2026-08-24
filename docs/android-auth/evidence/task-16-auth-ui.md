# Task 16 — Cutover 认证 UI 证据

日期：2026-08-24
分支：`feature/android-auth-cutover`
任务基线：`886f2eec3a6b013c6f24339c45ed632c31e18027`

## 开始门禁与范围

- Cutover 开始分支、HEAD、干净状态与无 upstream 均符合门禁。Stable 分支保持 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净。
- 修改限于 Task 16 计划范围，以及用户预先授权的 `AppContainer.kt`、`AuthCoordinator.kt` 和后续明确授权的 `CutoverMaintenanceEntryInstrumentedTest.kt`。最后一项只把过时的静态维护页断言更新为 SignedOut 认证入口语义；包身份、Stable/Cutover 共存、零用户数据库、零自动网络和业务入口隔离仍受测试约束。
- 未修改设计、实施计划、Gradle、Manifest、Room schema、后端或旧业务实现；未新增手写 `.java`。

## UI 与安全接线

- `MainActivity` 的 Cutover 入口只渲染 `AuthStateRoot`。SignedOut 提供登录、注册、邮箱验证与重发、忘记密码和重置密码；LockedOffline、FatalLocalDataError、Authenticated preparing 与在线/离线退出分别使用受控页面。
- UI 只通过既有 public-auth、authorized client 和 Task 15 串行状态机操作；没有第四个 OkHttpClient、第二套 CredentialStore、通用 DI 框架、数据库直连或旧 Repository/NavHost 入口。
- 登录和邮箱验证响应在发起用户数据库门禁前严格验证 Bearer 类型、ACTIVE 用户、canonical userId、canonical sessionId、有限 Token 大小和正数过期时间。Refresh credential 保存成功后才进入 Task 15 owner/attempt 门禁；门禁失败只按精确 owner 与本流程 Token 条件清理。
- 在线退出只有在服务端 logout 返回 204 后，才关闭并锁定本地组件、清除本地凭据并进入 SignedOut；服务端失败保持 Authenticated 和本地凭据。离线退出明确提示服务端 Session 尚未撤销、未同步数据仍保留，并只关闭/锁定数据库、清本地凭据，不删除用户数据库。
- 密码与验证码只存于 `remember`，不进入 `rememberSaveable`、SavedStateHandle、Bundle、日志、异常或本证据；配置重建后为空。邮箱等普通标识字段可保留。ViewModel 使用单一提交 Mutex 抑制重复请求，UI 状态及依赖对象的字符串表示固定脱敏。
- 400/401/403/404/409/429/5xx 只映射固定受控文案；注册不确定、验证重发和忘记密码均不显示账号存在性或服务端 message。Authenticated 仍只显示“账本组件准备中”和退出入口。

## 测试与构建

- `AuthNavigationInstrumentedTest`：3/3，覆盖登录、注册、验证、忘记/重置、Fatal、preparing、LockedOffline、离线退出文案、敏感字段配置重建清空与业务入口不可达。
- `AuthErrorDisclosureInstrumentedTest`：3/3，覆盖重复登录只产生一次请求、错误信息不枚举账号、generic accepted 不显示服务端 message、验证成功按精确 owner 开库，以及在线 logout 失败保留本地状态、204 后才清理。
- 经授权更新的 `CutoverMaintenanceEntryInstrumentedTest`：1/1，证明无凭据启动进入 SignedOut，登录/注册等认证操作可点击，Stable/Cutover 完整包名同时存在；重建前后无用户数据库或 UID 网络字节变化，日志无旧 NavHost/Repository、Room/SQLite/SQLCipher、认证/业务请求或凭据模式。
- 完整 Debug JVM：100 tests，0 failures，0 errors，0 skipped。完整 Cutover instrumentation：19/19。
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest` 全部成功。Debug APK 为 `com.example.account_book.cutover`、label `Account Book Cutover`；Release APK 为 `com.example.account_book`、label `account_book`；test APK 为 `com.example.account_book.cutover.test`，target 为 `com.example.account_book.cutover`。

## 设备、入口与冻结证明

- 设备仅为 `emulator-5554`，型号 `sdk_gphone64_x86_64`，API 35，ABI `x86_64`。只以 `install -r` 安装 Cutover Debug、以 `install -r -t` 安装 Cutover test；Release 只构建、未安装。
- 最终冷启动为 COLD，前台组件精确为 `com.example.account_book.cutover/com.example.account_book.MainActivity`；可见内容为登录、创建账号和忘记密码，不显示账目、预算、AI、共享、添加账本、Category、CRUD、Outbox、Push/Pull。
- 无用户操作的启动与配置重建保持数据库目录不变、UID 收发字节不变。最终实际 Cutover PID 的 27 行 Logcat 对 Authorization/Bearer、Access/Refresh Token、认证/Category API、Room/SQLite/SQLCipher、用户数据库名和原始崩溃模式命中均为 0。
- 旧数据库哨兵结束值仍为 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`，WAL/SHM/journal 为 0；数据库目录除哨兵外无文件，测试数据库、sidecar、包装目录、临时文件和测试 alias 已归零。
- Stable Git 分支、HEAD、引用与干净状态未变化；未启动、覆盖、清除、卸载、instrument 或访问 Stable 数据。未连接真实后端或 SMTP，未操作 Docker、PostgreSQL、Redis；未 push、merge、rebase、reset 或 amend。

## 停止边界

Task 16 只交付认证 UI 与既有安全接线。Task 17 的个人账本业务界面、Category/CRUD、Outbox、Push/Pull 与同步均未开始。
