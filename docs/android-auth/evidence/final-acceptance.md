# Task 25 Android 认证跨端最终验收证据

- 日期：2026-08-29～2026-08-31
- 分支：`feature/android-auth-cutover`
- `TASK_BASE_SHA`：`626d6dbcf3892271cc105ca4c2de5eac7815585f`
- Stable 基线：`feature/android-auth` / `d84fcb673aad75e2dee31aeda13bf140eb653711`
- 设备：物理设备 TGR-W10（API 31、arm64-v8a）与 `emulator-5554`（API 35、x86_64）

## 安全门禁

- 只使用 Compose project `account_book_migration` 的 healthy `postgres-test`，目标为 loopback `15433` 上的 `account_book_test`；`TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD` 只验证存在性，没有回显值、读取 `.env` 或回退到 `DB_*`。
- 每个真实 E2E 使用随机 `task25_...` PostgreSQL schema，并在 `finally` 精确删除；最终残留为 0。没有执行 Flyway clean/repair、删除 volume 或连接 `postgres-dev`。
- 邮件只由既有 `FakeEmailSender` 和 loopback fixture 提供；验证码、测试密码、临时 JWT/Pepper 未写入本证据或日志，没有连接真实 SMTP。
- 所有 ADB 操作显式使用 `44XUN25113G07005` 或 `emulator-5554`。Release APK 仅构建，没有安装；没有启动、停止、覆盖、卸载、清除、instrumentation、`run-as` 或访问 Stable 应用数据目录。

## Migration 保护

从 Git blob 原始字节复核 V1～V4；Stable、Cutover implementation base、Task 25 base 与当前 HEAD 的 blob object ID 全部一致：

| Migration | Git blob object ID | 规范 LF SHA-256 |
| --- | --- | --- |
| V1 | `2241764b03909892ff77ba29a24aa97e008293bf` | `f3a4e350745fef2794d1ba3c695cfa6830658a44c5660b2ef002f76324c72a57` |
| V2 | `a8f969d244a23b35aa0e7e76bf09283165d35575` | `12432a01156ac5fa4adb423c085b526393e4b6983ecbe88c80d6f5e21633d908` |
| V3 | `3e95c62524b1c1c30697949df5687204e8bb2a80` | `a4d739c713f074e52d67fdcf2b2f2dca4e145718c5eebf4d95a8bc5bb9a5054e` |
| V4 | `4650d23c7c5b9c83e182ebc085f7f92aa35979fc` | `c8bab8856c660f2bea65502a97c257a69e9528451ff5a048d32130ace609d9fc` |

旧 V1～V3 常量精确等于同一 Git 内容的 CRLF checkout 哈希；保护测试现只规范化 CRLF 为 LF，BOM、孤立 CR、尾随内容和真实字符变化继续失败。`AndroidSyncV5MigrationTest` 6/6 通过；V1～V5 migration 文件零修改，V1～V5 在随机 schema 中各有一条成功记录。

## Android 身份、Push 与 Budget DELETE

- Android canonical userId 统一为 `1..Long.MAX_VALUE` 的无前导零 ASCII 十进制字符串；非规范、溢出、Unicode 数字和旧 UUID owner 均 fail closed。Session、设备、mutation、operation 与 client transaction 的 UUID 契约保持不变。
- Debug origin 集中选择：标准模拟器只用 `http://10.0.2.2:8080/`，非模拟器 Debug 只用 `http://127.0.0.1:8080/`；无探测或回退。Release HTTPS allowlist 和 fail-closed 策略不变。
- Budget DELETE 继续使用 `BUDGET + personal + categoryCode` 的稳定业务身份，没有伪造 remoteId。直接 DELETE 404 与完整 Budget 快照缺失证据类型隔离，并绑定 canonical user、组件、数据库、recovery generation 与冻结 operation。
- 真实后端验收证明：已同步 Budget 的首次 DELETE 已在服务端完成但响应被客户端丢失，冻结 Outbox 保留；以同一 mutation/expectedVersion 重试取得对应 404 后最终完成。CREATE、UPDATE、GET、错误 category、未确认同步、A→B 或 stale generation 的 404 均不能完成 DELETE；事务失败时 tombstone 与 Outbox 整体回滚。

## 认证 UI 异步准备与主线程 I/O

首次真机 StrictMode 红灯精确定位到 `MainActivity.onCreate -> AppContainer.authUiDependencies -> DeviceIdentityStore/AtomicEncryptedFileStore` 的主线程文件读取。最小修复只调整 `MainActivity.kt` 与 `AppContainer.kt`：

- Device Identity、CredentialStore 与 UserDatabaseManager 的文件依赖在单一 app-scope IO 准备任务中初始化；不修改 alias、AAD、加密格式、原子发布或持久化位置。
- Activity 先显示固定“正在安全准备认证入口”，生命周期协程成功取得依赖后才创建现有 `AuthViewModel` 并启动既有 bootstrap；销毁会取消旧 Activity 的结果发布。
- 失败只显示固定“认证入口暂时不可用”，不启动 bootstrap、Refresh、数据库或业务入口，也不显示异常、路径、alias 或身份。
- 模拟器和真机最终 StrictMode 定向测试均为 1/1，应用栈主线程磁盘/网络违规均为 0。真机另记录 1 次华为系统资源读取，未将其混入应用结果；模拟器平台观察为 0。

真机受控分段样本：Bootstrapping `687234 us`、Refresh `178 us`、SQLCipher 开库 `661596 us`、凭据发布 `898 us`、组件确认 `59 us`、Activity 首帧 `795447 us`；没有重复 Refresh/开库、ANR 或无限等待。真实后端冷启动到个人账本首屏为 `TotalTime 578 ms`、`WaitTime 581 ms`。这些是 TGR-W10 单次观测值，不是新增产品阈值。

## 后端与跨端 E2E

- 完整后端测试使用 `--rerun-tasks` 连续两轮均为 162 tests、0 failures、0 errors、1 skipped。
- 唯一条件跳过项为 `Task25DeviceBackendHarnessTest.emulator and physical device use the real isolated backend with fake mail()`，原因是普通后端阶段未设置 `TASK25_DEVICE_E2E=true`。
- 随后显式设置该变量并真实执行最终 Device harness：1 test、0 failures、0 errors、0 skipped，39.764 秒。
- `GET /api/health` 返回 200；Fake 邮件完成注册、验证、重发与密码流程；真实注册、登录、Refresh userId 通过 Android 十进制身份门并打开匹配 SQLCipher Room。
- 两设备使用不同 deviceId/Session；共享测试账号产生两个有效且不同的 device hash。模拟器创建基线、真机推进版本、模拟器收到 409 后基于重新验证的当前版本解决冲突。
- Transaction、Budget、Category、离线 Outbox、响应丢失重放、Push/Pull、冲突、当前设备退出、全部设备退出、离线锁定/本机退出和本地数据删除路径通过受控 E2E；没有连接真实服务。

## Android 完整验收与清理

- 完整 Android JVM：140 tests、0 failures、0 errors、0 skipped。
- Debug、Release、Debug test APK 构建全部成功。实际身份分别为 `com.example.account_book.cutover`（label `Account Book Cutover`）、`com.example.account_book`（label `account_book`）、`com.example.account_book.cutover.test`，test target 为 `com.example.account_book.cutover`。
- 最终完整模拟器 instrumentation：87 tests、0 failures、0 errors、6 skipped。6 项均为需要显式真实后端参数的方法，并已由上述 Device harness 实际执行通过。
- 最终 `postgres-test` 临时 schema 为 0，8080 无监听，两个设备无本轮 ADB reverse；测试数据库、WAL/SHM/journal、包装密钥材料、临时文件和 test alias 均归零。Task 18 已退役的 `account_book_db` 未被创建、读取、打开或删除。
- 秘密扫描负向 fixture 正确以退出码 7 拒绝；删除 fixture 后，源码、测试/JUnit 输出和真机目标进程 Logcat 扫描退出码 0。没有输出 Token、密码、验证码、完整响应、数据库密钥、userId 或完整数据库路径。
- Stable 两设备的包路径、version、签名与安装时间稳定字段保持不变；Stable Git 分支、HEAD/ref 与工作区保持冻结。

截至 Task 25 提交，Task 26 尚未开始；没有 push、merge 或 amend。

## Task 26 文档同步与发布范围审计

- `TASK_26_BASE_SHA`：`c277925e6b73559fc736fd9576c53f2380e17db9`。
- Task 25 evidence 与基线提交范围一致；其中明确记录普通后端阶段的条件 skipped，以及随后 `TASK25_DEVICE_E2E=true` 的真实执行结果 1/1、0 skipped、39.764 秒。
- 本轮只修改 10 份既有权威文档并新增 2 份 Legacy 门禁文档；Android/后端生产源码、测试、Gradle、Manifest、资源、Room schema、Flyway migration 与 `compose.yaml` 零修改。
- TM-001～TM-070 的需求和断言没有改变。`TEST_MATRIX.md` 仅按 Task 26 当前用户明确授权追加验收关闭审计，是原计划只读清单的唯一显式例外。

以下命令均从仓库根目录执行；`IMPLEMENTATION_BASE_SHA=8d21a92a8d7bfaeb1d2e0588e70bd955b350972d`，Task 26 提交前以 `HEAD=c277925e6b73559fc736fd9576c53f2380e17db9` 加工作树候选 diff 审计：

```powershell
git status --short --branch
git log --oneline --decorate 8d21a92a8d7bfaeb1d2e0588e70bd955b350972d..HEAD
git log --merges --oneline 8d21a92a8d7bfaeb1d2e0588e70bd955b350972d..HEAD
git diff --check 8d21a92a8d7bfaeb1d2e0588e70bd955b350972d HEAD
git diff --exit-code 8d21a92a8d7bfaeb1d2e0588e70bd955b350972d HEAD -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql
git diff --exit-code 8d21a92a8d7bfaeb1d2e0588e70bd955b350972d HEAD -- compose.yaml docs/superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md docs/android-auth/DECISIONS.md docs/android-auth/INVARIANTS.md docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md
git diff --check
git diff --name-only c277925e6b73559fc736fd9576c53f2380e17db9 -- backend/src/main/resources/db/migration
git diff --name-only -- android/app/src backend/src android/app/build.gradle.kts backend/build.gradle.kts compose.yaml
rg -n "account_book_db" android/app/src/main/java --glob '*.kt'
rg -n -i "redis|lettuce|redisson" android/app/src/main/java backend/src/main/kotlin android/app/build.gradle.kts backend/build.gradle.kts --glob '*.kt' --glob '*.kts'
android/scripts/check-sensitive-output.ps1 -Mode Scan
```

结果摘要：

- 上述 Git 命令退出码均为 0；Redis `rg` 扫描退出码 1 表示零命中；实施历史共 36 个普通提交，merge commit 为 0。
- `IMPLEMENTATION_BASE_SHA..Task 25 HEAD` 的 V1～V4 和五个其他受保护文件零差异；Task 26 候选对 V1～V5、Room schema、源码、测试、Gradle、Manifest、资源和 Compose 均为零修改。
- 旧库生产扫描只命中 `LegacyDatabaseDetector` 的精确常量；实现仅调用 `File.isFile`，没有 open/read/upload/delete。
- Redis 客户端/依赖扫描零命中。旧 AI 本地示例只有定义文件、无 Cutover 调用点；共享只保留历史后端实体和 schema/bookKey 扩展位，没有共享 Controller/Service/API、Android入口、成员权限或同步实现。
- Room 继续为每用户 SQLCipher `UserDatabase` schema version 1；未新增 migration。
- Task 26 文档执行 UTF-8 无 BOM、尾随空白、占位符、秘密和 `git diff --check` 检查；最终提交后同一范围命令须再次复核，并在 Task 26 最终报告中记录完整 SHA。

发布结论：Task 11A～25 的计划实现与本地验收已经完成，Task 26 文档同步完成；但 `LEGACY_ANDROID_DATABASE_DISPOSITION` 与 `LEGACY_DEFAULT_USER_REMOVAL` 均未取得产品数据处置决定，继续阻断公开发布。本分支不得自行合入 `feature/android-auth`。

## 终局审计修复复验

基线为 `7a8a2a0d62fc29e6f2980325ad5e99b1b29d58fd`，P2 代码提交为 `1733c60c99bcaa040fa564269d860eb9bee5c782`。

- Token 响应校验统一到 `auth.requireValidRawToken`。`AccessSession.create` 自身拒绝空、纯空白、前后/内部空白、控制字符、CR/LF、大小写任意 `Bearer ` 前缀及超过 8 KiB UTF-8 的 Token；登录/邮箱验证在保存 Refresh、开始认证或开库前校验 Access 与 Refresh，Refresh recovery 复用同一入口。正常 JWT 形 Access 与 opaque Refresh 继续通过。
- `SyncCoordinator` 以单调 LOCAL_WRITE epoch 覆盖运行中写入。Push 后 Pull 阻塞期间的写入触发串行补跑，多次写入合并为一轮；补跑期间再次写入不会丢失；最大并行 flight 为 1；只有最终 quiet cycle 发布 Success。offline 等待既有网络恢复，close/revoke 丢弃待补跑且不启动新 cycle。
- 红灯基线：修复前 `AccessSessionTokenValidationTest.accessSessionRejectsEveryInvalidRawAccessTokenForm` 失败，`SyncUiStateTest.localWritesAfterPushAreCoveredBySerializedQuietCycleBeforeSuccess` 超时。绿灯：定向 Token/Authenticator/Sync JVM 通过，`AuthErrorDisclosureInstrumentedTest` 5/5 通过，非法响应下凭据保存、认证开始、认证完成和数据库打开计数均为 0。
- 后端完整测试两轮均为 162 tests、0 failures、0 errors、1 skipped；唯一 skipped 为未设置 `TASK25_DEVICE_E2E=true` 的 harness。随后显式 Device E2E 为 1 test、0 failures/errors/skipped，模拟器与真机均真实执行。机器结果见 [backend-round-2.json](reports/backend-round-2.json) 和 [device-e2e.json](reports/device-e2e.json)。
- Android 完整 JVM 为 145 tests、0 failures/errors/skipped；Debug、Release、Debug test APK 构建成功，Release 只构建未安装；完整模拟器 instrumentation XML 为 89 tests、0 failures/errors、6 skipped，均为已由显式 Device harness 覆盖的参数门禁项。
- 最终 8080 无监听、两设备 ADB reverse 为空；两设备 Cutover `databases` 目录为空，数据库包装目录为空或不存在，仅保留正常的 install device identity。源码、JUnit/Android 输出与机器报告秘密扫描通过。
- TM-010、TM-021、TM-042、TM-043 已按最终树真实类/方法重映射并删除不存在的旧类名。TM-042 的 Android `503 -> awaitEmailVerification` 分支没有独立直接测试，现明确记录为非阻断追踪缺口。
- Room schema version 1、V1～V5 migration、后端生产代码、Stable Git 与 Stable 包 metadata 均未变化。两个 Legacy 发布门禁继续未解决；本次没有实现、弱化或关闭它们。

## 2026-09-02 Android 产品体验修复终局补充

- 实施基线为 `099130d205101e558ec04bcee28687d95009880b`；Task 02～08 的七个独立提交完成字段校验、单页找回密码、正式四页导航、首页/账目/预算产品界面、同步展示与安全策略测试。
- Task 09 最终测试树补齐 UX-001～UX-044 的直接自动化证明。定向 JVM 14/14；两类定向 Compose instrumentation 在模拟器与真机各 14/14；完整 JVM 173/173；完整 instrumentation 每台 109 项、0 failures/errors、6 skipped。
- 6 个 skipped 是显式真实后端参数门禁。随后在 healthy `postgres-test`、随机临时 schema、Fake 邮件和两台已验证设备上运行 `Task25DeviceBackendHarnessTest`：1/1、0 skipped、38.003 秒；物理设备冷启动 `TotalTime 584 ms`、`WaitTime 586 ms`，正式“首页”门禁为 true。
- 用户授权的一行范围扩展只把 `AndroidSyncEndToEndTest.kt` 的旧首屏标题“个人账本”改为当前正式标题“首页”；没有改动 harness 的流程、断言范围、后端生产代码或 API。
- 最终 `postgres-test` healthy；临时 `ux_*`、`uxh_*`、`task25_*` schema 为 0；V1～V5 成功记录各一条、失败记录 0；8080 监听和两台设备 ADB reverse 均为 0；两台设备测试数据库/no-backup 测试文件均为 0。
- 敏感输出扫描为 clean；Room schema、V1～V5 migration、后端生产代码、Gradle、Manifest、资源、依赖和 Compose 零变化；实施增量 merge commit 为 0。
- 详细 UX 映射、测试命令和资源清理记录见 `android-product-experience-remediation.md`。两个 Legacy 门禁仍未解决并继续阻断公开发布。
