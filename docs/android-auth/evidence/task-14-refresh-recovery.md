# Task 14 — Refresh single-flight 与认证恢复证据

日期：2026-08-21
分支：`feature/android-auth-cutover`
任务基线：`ed6d0549be0413cc6c4bb46b90ddb2009cca93d2`

## 开始门禁与范围

- Cutover 开始分支、HEAD、无 upstream 与干净工作区均符合门禁；Task 13 evidence 提交 `64c447a4cc841373c52bcc094aadd6332916169f` 是当前基线祖先。
- Stable 分支保持 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净。
- `emulator-5554` 精确处于 `device`；型号 `sdk_gphone64_x86_64`，API 35，ABI `x86_64`。Stable 与 Cutover 完整包名逐行精确存在。
- 修改严格限于 Task 14 的 14 个 Kotlin 实现/测试路径、本 evidence 与追加式 `PROGRESS.md`；没有新增 `.java`，没有修改 Gradle、Manifest、资源、MainActivity、Room schema、后端或计划文档。

## 测试先行与最小实现

先新增三份计划内测试。生产类型尚不存在时，定向测试在 `compileDebugUnitTestKotlin` 按预期失败，缺失符号包括 `AccessSession`、`TokenCoordinator`、`RefreshSingleFlight`、`RefreshCredentialStore`、compare-and-rotate、owner-scoped invalidation 与新 Factory 依赖；测试因此真实约束了 Task 14 输出。

最小实现包括：

- `AccessSession` 与 `TokenCoordinator` 在单一锁内发布不可变的 canonical userId、Access Token 与单调 generation 快照；同一快照同时生成 Authorization 和请求 tag，避免分离读取产生混合身份。
- 请求 tag 是自定义不可变类型，仅内部保存 canonical userId、generation 和 replay 次数；不保存 Token、sessionId 或其他凭据，所有相关类型使用固定脱敏 `toString()`，生产代码没有日志调用。
- `CredentialStore` 增加生产/Fake 共用的最小接口；严格校验 canonical owner，使用常量时间旧 Token 比较执行 compare-and-rotate，并以 canonical owner + expected Refresh Token 的常量时间匹配执行条件失效。`RefreshCredential` 支持显式销毁，内部字节与生产 defensive copy 在使用后清零。
- `RefreshSingleFlight` 以 canonical userId + generation 为 key，共享注入 scope 中的 `Deferred`；调用者取消不取消共享 refresh，完成后按对象身份移除 flight，scope 可显式销毁。
- `BusinessAuthenticator` 只安装在 authorized client。它拒绝 A→B 重放、对已前进 generation 只使用当前 Token replay 一次、同 generation 才加入 single-flight，并在 follow-up 前独立复核 exact origin。
- refresh 成功路径先完整验证不可信 DTO，再 compare-and-rotate 新 Refresh Token，之后复核身份/generation 并一次发布 AccessSession。401、响应丢失、无效 200、未知状态、存储失败或 `PUBLISH_UNCERTAIN` 均清除匹配 Access；只有已安全持有具体预期 Token 时才做 owner + Token 条件失效。429 清除 Access、不 replay，且保留当前匹配 Refresh credential。
- `ApiClientFactory` 采用两阶段构造，始终恰好三个 OkHttpClient：public-auth 与 refresh 使用 `Authenticator.NONE`，authorized 使用唯一 `BusinessAuthenticator`；构造不联网，正常入口未接入新客户端。

Task 15 状态机、认证 UI、启动联网、用户数据库打开、业务 CRUD/同步、Token 持久化与后端修改均未实现。

## 并发、隔离与失败证明

- 50 个同 userId/generation 的并发 401 恰好产生 1 个 refresh；50 个业务请求各恰好发送 2 次，未出现第三次发送。
- 上述 50 并发测试与首个 waiter 取消测试通过 20/20 独立重复轮次；共享 refresh 未被 waiter 取消。
- A 请求延迟 401、期间切换 B：A 为 0 refresh、0 replay，B Token 未进入 A 请求。
- A refresh 返回前 credential 切到 B：A 的 compare-and-rotate 失败且 owner + Token 条件清理保留 B credential，A 未发布或 replay。
- 同用户 generation 已前进时，旧 401 直接使用当前新 Token replay 一次，不再次 refresh；replay 后第二个 401 停止，不递归 refresh。
- owner/旧 Token 任一不匹配均不写入；owner 或预期 Token 任一不匹配均不删除。Refresh credential defensive copy 与销毁语义通过测试。
- 缺字段/runtime null、错误 tokenType/userId/account status、相同新旧 Refresh Token、非法 Token、无效 expiry/sessionId 与截断 JSON 均不发布；refresh 401、响应丢失与不确定持久化进入 reauthentication；429 保留匹配 Refresh 且不 replay。
- tag、snapshot、flight key、结果、协调器、credential 与 Authenticator 的字符串表示和固定异常均未包含内部 userId、Access Token、Refresh Token 或 sessionId；新生产代码没有日志/Throwable 输出路径。

## JVM、构建与产物身份

- Task 14 定向：17 tests，0 failures，0 errors，0 skipped。
- Task 13 三组回归：20 tests，0 failures，0 errors，0 skipped；三客户端、origin、redirect、金额 wire 与错误解析语义未弱化。
- 完整 Debug JVM：86 tests，0 failures，0 errors，0 skipped。
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest` 与 Debug merged Manifest processing 全部成功。
- Debug APK：`com.example.account_book.cutover`，label `Account Book Cutover`。
- Release APK：`com.example.account_book`，label `account_book`；仅构建，未安装。
- test APK：`com.example.account_book.cutover.test`，target `com.example.account_book.cutover`；namespace 保持 `com.example.account_book`。

## 设备、维护入口与冻结证明

- 只以 `install -r` 安装 Cutover Debug，以 `install -r -t` 安装 test APK；两条命令均成功。未安装 Release。
- 完整 Cutover instrumentation：11 tests，0 failures，0 errors，0 skipped。真实 Keystore/SQLCipher、用户库生命周期与清理回归继续通过。
- 正常冷启动前台组件精确为 `com.example.account_book.cutover/com.example.account_book.MainActivity`；UI hierarchy 显示安全维护标题，clickable 节点为 0，底部导航与账目、预算、AI、共享/添加账本等业务入口节点为 0。
- instrumentation 以 UID `TrafficStats` 和数据库快照证明维护启动零 refresh/业务网络、零 Room/SQLite/SQLCipher 打开；新客户端未接入启动入口。最终目标进程 26 行 Logcat 对 Token/Header、认证/业务 API、数据库名、Room/SQLite/SQLCipher、业务值和原始异常的禁止模式命中为 0。
- 旧库哨兵保持 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、长度 40 bytes、mtime `1785651825805`；任务前后零变化，WAL/SHM/journal 为 0/0/0。数据库目录最终仅有哨兵主文件，no-backup 测试资源为空；instrumentation setup/teardown 同时证明测试 alias 与其余测试资源归零。
- Stable 包只执行 `pm list packages`、`pm path` 与批准字段的 `dumpsys package` 只读查询；本轮 metadata 前后 SHA-256 均为 `f1b0bce08104e7cfea0a55b22d74978cd5313a3f5b6f07a7c70831ba7c17556d`。未启动、覆盖、清除、卸载、instrument 或访问 Stable 数据。
- Stable Git 分支、HEAD、引用与干净状态未变化。未连接真实后端/SMTP，未操作 Docker、PostgreSQL 或 Redis。

## 同用户并发复核修复

- 修复基线为 `31f6995cecc6a07e083402f22a05702951aae938`。失败清理不再执行可删除凭据的 owner-only 操作；兼容入口固定 fail closed，生产恢复路径只调用 owner + expected Refresh Token 条件失效，Token 比较继续使用 `MessageDigest.isEqual`。
- 轮换前的失败只以旧 Token 为预期值；compare-and-rotate 返回不确定结果时只尝试本流程持有的新/旧 Token；轮换成功但 AccessSession 发布失败时只以本流程刚写入的新 Token 为预期值。尚未安全读取具体 Refresh Token 时不删除持久凭据，429 语义不变。
- 确定性测试分别在旧失败清理前保存同用户新 Token，以及在 compare-and-rotate 成功后、AccessSession 发布前保存同用户更新 Token；两者均保留后来凭据。owner 与 Token 精确匹配时旧凭据删除，任一不匹配时保留。
- 修复后 Task 14 定向 17/17；50 并发 single-flight 独立 20/20 轮通过；完整 Debug JVM 86/86。新增敏感值断言只报告布尔匹配结果，生产与新增测试均没有 Token/userId 日志或异常输出。
- Debug、Release 与 test APK 构建成功；仅安装 Cutover Debug 和以 `-r -t` 安装 test，未安装 Release。完整 Cutover instrumentation 11/11；维护入口零数据库、零业务网络、零业务入口与禁止日志模式命中 0。
- 哨兵保持 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`、sidecar 0/0/0，其他数据库测试资源为 0。Stable metadata 本修复轮次同口径前后 SHA-256 均为 `fda6070dfa6b4104607dad666ca5ce8d3edf94d0aa04e3660fb587a5633db862`；Stable Git 冻结不变。
- 修复只涉及批准的两个生产 Kotlin、两个 JVM 测试、本 evidence 与 `PROGRESS.md`；未修改设计或实施计划，未开始 Task 15。

## 提交门禁

UTF-8、尾随空白、`git diff --check`、精确范围、Kotlin-only、秘密模式、固定 origin、禁止构建/数据库产物入 Git 与 Stable 冻结检查均通过后，只暂存实际 Task 14 文件并创建独立提交 `feat: coordinate cutover token refresh recovery`。不 amend、不 push、不 merge；Task 15 未开始。
