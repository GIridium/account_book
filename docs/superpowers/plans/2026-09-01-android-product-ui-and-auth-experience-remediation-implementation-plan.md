# Android 产品界面与认证体验修复实施计划

> 日期：2026-09-01
> 状态：待实施
> 工作分支：`feature/android-auth`
> `DESIGN_SHA`：`46fed692f0e3311c5cfd8eb3f5e0a6d5026f143a`
> `PLAN_BASE_SHA`：`46fed692f0e3311c5cfd8eb3f5e0a6d5026f143a`
> 权威设计：`docs/superpowers/specs/2026-09-01-android-product-ui-and-auth-experience-remediation-design.md`

## 1. 目标、权威关系与完成边界

本计划只实现已批准设计中的产品 UI、找回密码和同步展示修复。它不重新设计认证、每用户 SQLCipher Room、`UserSessionComponent`、Long cents、Outbox、Push/Pull、完整快照、冲突、多设备 Session、密钥、日志、备份或 Release 网络安全。

完成后必须同时满足：

- UX-001～UX-044 每条都有真实自动化证明；
- 找回密码是单页流程，注册/reset 使用后端同源的 Unicode code point 规则，登录只要求密码非空；
- 业务根固定为“首页、账目、预算、我的”，只连接当前认证用户的 `PersonalBookRuntime`；
- Transaction/Budget 写入继续由现有 Repository 保证业务实体或删除占位与 Outbox 同一 Room transaction；
- 正常排队状态不再暴露工程术语，真实失败和冲突仍可发现与处理；
- Room schema version/hash、后端 V1～V5 migration、后端生产代码、Gradle/Manifest/依赖版本保持不变；
- Debug、Release、test 包身份继续分别为 `com.example.account_book.cutover`、`com.example.account_book`、`com.example.account_book.cutover.test`，Release 只构建不安装；
- `LEGACY_ANDROID_DATABASE_DISPOSITION` 与 `LEGACY_DEFAULT_USER_REMOVAL` 仍为独立发布门禁，不因本计划自动关闭。

旧提交 `d84fcb673aad75e2dee31aeda13bf140eb653711` 只可只读参考顶部栏、卡片、金额颜色、底部导航和添加按钮。不得复制或重新接线其中的 `AppDatabase.getDatabase`、旧全局 Repository、旧 Entity/DAO/Mapper、Float/Double 金额、旧 Retrofit、匿名数据库、AI、共享账本或添加账本入口。

## 2. 全程门禁

### 2.1 Git 与范围

每个任务开始前从仓库根目录执行：

```powershell
$expectedBranch = 'feature/android-auth'
$branch = (& git branch --show-current).Trim()
if ($LASTEXITCODE -ne 0 -or $branch -ne $expectedBranch) { throw 'WRONG_BRANCH' }
if ((& git status --porcelain).Count -ne 0) { throw 'DIRTY_WORKTREE' }
git rev-parse --show-toplevel
git rev-parse HEAD
git status --short --branch
```

Task 01 还必须断言 HEAD 严格等于实施计划提交后的 `IMPLEMENTATION_BASE_SHA`；后续任务断言上一任务提交为 HEAD。发现用户修改、未知未跟踪文件、范围外差异或提交历史偏移时立即停止，不得 reset、checkout、stash、覆盖或丢弃用户工作。

实施复审批准计划提交后，在执行 shell 中将最终 40 位计划提交 SHA 设置为 `IMPLEMENTATION_BASE_SHA`，并先验证格式和当前祖先关系；不得从分支名猜测：

```powershell
if ($env:IMPLEMENTATION_BASE_SHA -notmatch '^[0-9a-f]{40}$') { throw 'IMPLEMENTATION_BASE_SHA_MISSING' }
git merge-base --is-ancestor $env:IMPLEMENTATION_BASE_SHA HEAD
if ($LASTEXITCODE -ne 0) { throw 'IMPLEMENTATION_BASE_NOT_ANCESTOR' }
```

每个实施任务遵守同一 TDD 顺序：先加入本任务的精确测试并运行到预期红灯，再做最小生产修改，再运行绿灯、范围检查和 `git diff --check`，最后提交。不得把未来任务的红灯测试提前留在主工作树中；不得提交已知失败的全局测试树。Task 01 是无文件、无提交的基线门禁，Tasks 02～09 共建议 8 个提交。

禁止通过删除断言、跳过测试、宽泛 allowlist、忽略 production UI 目录、伪造同步事件、替换真实 Repository、先改内存后补写数据库、兼容旧数据库或临时页面使测试通过。

### 2.2 Android 包、设备与数据安全

首次设备操作及每个 instrumentation 里程碑前执行：

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
if (-not (Test-Path -LiteralPath $adb)) { throw 'ADB_NOT_FOUND' }
& $adb devices -l
if ((& $adb -s emulator-5554 get-state).Trim() -ne 'device') { throw 'EMULATOR_NOT_READY' }
$debugPackage = 'com.example.account_book.cutover'
$testPackage = 'com.example.account_book.cutover.test'
$releasePackage = 'com.example.account_book'
& $adb -s emulator-5554 shell getprop ro.product.model
& $adb -s emulator-5554 shell getprop ro.build.version.sdk
& $adb -s emulator-5554 shell getprop ro.product.cpu.abi
```

- 所有 ADB 命令显式带 serial；routine instrumentation 使用 `emulator-5554`。终局双设备 harness 只接受门禁验证后的 `$env:PHYSICAL_ADB_SERIAL`。
- 只允许安装/启动 Debug 和 test 包。禁止安装 Release APK，禁止对 `com.example.account_book` 或其他包执行 `run-as`、`pm clear`、force-stop、卸载、instrumentation 或数据目录读写。
- 测试只清理 `account_book_test_` 前缀的数据库、sidecar、包装材料、临时文件和 alias。不得打开、读取、迁移、覆盖或删除 `account_book_db`。
- 模拟器可保持运行；offline/unauthorized、API 低于 24、ABI 无法运行 SQLCipher、test target 不等于 Debug 包或包身份漂移时立即停止。
- 不新增手写 Java；不修改 Gradle、Manifest、资源、依赖版本或应用 ID。若现有依赖无法实现最终 UI，停止并请求授权，不得静默扩展依赖。

### 2.3 PostgreSQL、邮件与端口

Tasks 01～08 的 Android UI/JVM/MockWebServer 测试不依赖后端数据库。Task 09 真实后端验收前才执行以下门禁：

```powershell
$required = @('TEST_DB_URL', 'TEST_DB_USERNAME', 'TEST_DB_PASSWORD')
$missing = $required | Where-Object { [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($_)) }
if ($missing.Count -ne 0) { throw 'TEST_DB_ENV_MISSING' }
$emptyComposeEnv = Join-Path ([IO.Path]::GetTempPath()) ('account-book-empty-' + [guid]::NewGuid().ToString('N') + '.env')
$priorComposeTestPassword = [Environment]::GetEnvironmentVariable('POSTGRES_TEST_PASSWORD')
$priorComposeDevPassword = [Environment]::GetEnvironmentVariable('POSTGRES_DEV_PASSWORD')
try {
    [IO.File]::WriteAllBytes($emptyComposeEnv, [byte[]]::new(0))
    if ((Get-Item -LiteralPath $emptyComposeEnv).Length -ne 0) { throw 'COMPOSE_ENV_NOT_EMPTY' }
    $containers = @(& docker ps -a --filter 'label=com.docker.compose.project=account_book_migration' --filter 'label=com.docker.compose.service=postgres-test' --format '{{.ID}}') | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    if ($LASTEXITCODE -ne 0 -or $containers.Count -gt 1) { throw 'POSTGRES_TEST_CONTAINER_MISMATCH' }
    if ($containers.Count -eq 0) {
        $env:POSTGRES_TEST_PASSWORD = [Environment]::GetEnvironmentVariable('TEST_DB_PASSWORD')
        $env:POSTGRES_DEV_PASSWORD = 'not-used-compose-interpolation-only'
        $services = & docker compose --project-name account_book_migration --env-file $emptyComposeEnv config --services
        if ($LASTEXITCODE -ne 0 -or $services -notcontains 'postgres-test') { throw 'POSTGRES_TEST_SERVICE_MISMATCH' }
        & docker compose --project-name account_book_migration --env-file $emptyComposeEnv up -d --no-deps postgres-test
        if ($LASTEXITCODE -ne 0) { throw 'POSTGRES_TEST_START_FAILED' }
        $containers = @(& docker ps -a --filter 'label=com.docker.compose.project=account_book_migration' --filter 'label=com.docker.compose.service=postgres-test' --format '{{.ID}}') | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
        if ($containers.Count -ne 1) { throw 'POSTGRES_TEST_CONTAINER_MISSING' }
    }
    $containerId = $containers[0].Trim()
    $running = (& docker inspect --format '{{.State.Running}}' $containerId).Trim()
    if ($running -ne 'true') {
        & docker start $containerId | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'POSTGRES_TEST_START_FAILED' }
    }
    $projectLabel = (& docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' $containerId).Trim()
    $serviceLabel = (& docker inspect --format '{{index .Config.Labels "com.docker.compose.service"}}' $containerId).Trim()
    $binding = (& docker port $containerId '5432/tcp').Trim()
    if ($projectLabel -ne 'account_book_migration' -or $serviceLabel -ne 'postgres-test' -or $binding -ne '127.0.0.1:15433') { throw 'POSTGRES_TEST_OWNERSHIP_MISMATCH' }
    $health = ''
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        $health = (& docker inspect --format '{{.State.Health.Status}}' $containerId).Trim()
        if ($health -eq 'healthy') { break }
        Start-Sleep -Seconds 1
    }
    if ($health -ne 'healthy') { throw 'POSTGRES_TEST_NOT_HEALTHY' }
} finally {
    if ($null -eq $priorComposeTestPassword) { Remove-Item Env:\POSTGRES_TEST_PASSWORD -ErrorAction SilentlyContinue } else { $env:POSTGRES_TEST_PASSWORD = $priorComposeTestPassword }
    if ($null -eq $priorComposeDevPassword) { Remove-Item Env:\POSTGRES_DEV_PASSWORD -ErrorAction SilentlyContinue } else { $env:POSTGRES_DEV_PASSWORD = $priorComposeDevPassword }
    if (Test-Path -LiteralPath $emptyComposeEnv) { Remove-Item -LiteralPath $emptyComposeEnv -Force }
}
```

随后必须由现有 `TestDatabaseSafetyConfig`/`TestDatabaseTargetValidator` 在 Flyway 或写入前验证 loopback、端口 `15433`、数据库 `account_book_test`、用户 `account_book_test`、Compose project `account_book_migration`、service `postgres-test` 和 healthy 容器。需要 schema 的测试只使用随机临时 schema，并在 `finally` 精确删除该 schema。

禁止读取 `.env`、使用 `DB_*`、输出 `TEST_DB_*` 值、连接 `postgres-dev`、删除或重建 volume、执行 Flyway clean/repair、连接真实 SMTP。邮件只使用 `FakeEmailSender`、`TestAuthMailTaskDispatcher` 和 loopback fixture。

进入 8080 真实 harness 前执行：

```powershell
$listeners = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
if ($listeners) { throw 'PORT_8080_ALREADY_IN_USE_STOP_OWNED_BOOTRUN_FIRST' }
```

如果占用者是本轮操作者明确启动且仍持有句柄的 `backend bootRun`，先用原 Gradle session 的 Ctrl+C 安全停止并再次验证端口；未知 PID 一律停止报告，不得 kill。PostgreSQL/Mailpit 可以按已验证门禁保留，禁止删除其 volume。

## 3. 阶段与任务顺序

| 阶段 | 任务 | 可见结果 |
| --- | --- | --- |
| A：认证体验 | Task 01～03 | 基线、字段错误、单页找回密码、202/429 倒计时 |
| B：产品界面 | Task 04～06 | 四页导航、账户安全、首页/账目/预算最终界面 |
| C：同步与安全 | Task 07～08 | 状态展示、文案、可访问性、隔离与安全回归 |
| D：终局 | Task 09 | 完整本地/设备/真实后端验收与权威文档同步 |

任务必须严格顺序执行；任一停止条件触发后不得开始下一任务。

## 4. 任务明细

### Task 01：基线与红灯契约门禁

**目标与依赖**

以本计划提交 SHA 作为 `IMPLEMENTATION_BASE_SHA`，记录真实 Android 基线、包身份、设备能力和 UX-001～044 的责任映射。Task 01 不改文件、不提交；各功能红灯测试必须在对应 Task 02/03/04/05/06/07/08 的第一步加入，并在同一任务内转绿后提交，避免制造跨任务长期失败的测试树。

**只读现有文件**

- `android/app/build.gradle.kts`
- `android/gradle/libs.versions.toml`
- `android/app/src/main/java/com/example/account_book/MainActivity.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/AuthViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/AuthStateRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/ForgotPasswordScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/ResetPasswordScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/sync/SyncStatusHost.kt`
- `android/app/src/main/java/com/example/account_book/ProfileScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/account/LogoutDialog.kt`
- `android/app/src/main/java/com/example/account_book/ui/account/LocalDataDeletionDialog.kt`
- 现有 `android/app/src/test` 与 `android/app/src/androidTest` 全部测试清单

**基线命令**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'BASELINE_JVM_FAILED' }
    & .\gradlew.bat assembleDebug assembleRelease
    if ($LASTEXITCODE -ne 0) { throw 'BASELINE_ASSEMBLE_FAILED' }
} finally { Pop-Location }
```

设备可用时由 Gradle 安装当前 Debug/test 并运行一个入口基线，再确认包 target；不安装 Release：

```powershell
Push-Location android
try {
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.cutover.CutoverMaintenanceEntryInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'BASELINE_ENTRY_TEST_FAILED' }
} finally { Pop-Location }
$debugPath = (& $adb -s emulator-5554 shell pm path $debugPackage).Trim()
$testPath = (& $adb -s emulator-5554 shell pm path $testPackage).Trim()
if ([string]::IsNullOrWhiteSpace($debugPath) -or [string]::IsNullOrWhiteSpace($testPath)) { throw 'DEBUG_TEST_PACKAGE_MISSING' }
$testDump = & $adb -s emulator-5554 shell dumpsys package $testPackage
if ($testDump -notmatch 'targetPackage=com\.example\.account_book\.cutover') { throw 'TEST_TARGET_MISMATCH' }
```

**红灯责任清单**

- Task 02 的 `AuthInputValidationTest`/`AuthFieldValidationInstrumentedTest` 证明短注册密码仍可到达 API；
- Task 03 的 `PasswordRecoveryInstrumentedTest` 证明找回密码仍分两页，`PasswordRecoveryPolicyTest` 证明不存在严格 `Retry-After` 展示；
- Task 04 的 `ProductNavigationInstrumentedTest` 证明业务根仍只有账目/预算；
- Task 07 的 `SyncPresentationPolicyTest`/`SyncStatusUiTest` 证明 `SYNCED` 条目仍显示“待同步”；
- Task 08 的 `ProductExperienceSourcePolicyTest` 证明工程化文案仍可从 production 用户可见字符串到达。

每个红灯必须先确认编译、设备、端口和测试夹具正常，再确认失败断言精确指向缺少的目标行为；环境失败不能充当红灯。

**完成定义**

- JVM 与 Debug/Release build 基线真实通过并记录实际 test 数；
- Debug/Release/test 身份与固定值一致，Release 未安装；
- emulator 型号/API/ABI 与状态已记录；
- UX-001～044 映射无遗漏、无重复责任；
- 工作区仍干净。

**建议提交**：无提交；这是实施前门禁，不制造测试失败提交。

**停止条件**

基线测试或构建失败、包身份漂移、设备非 `device`、Release 已被安装、现有工作区不干净或需要修改 Gradle/Manifest 才能继续时立即停止。

### Task 02：字段级校验与登录/注册体验

**精确文件**

修改：

- `android/app/src/main/java/com/example/account_book/ui/auth/AuthViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/LoginScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/RegisterScreen.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthNavigationInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthErrorDisclosureInstrumentedTest.kt`

计划新增：

- `android/app/src/main/java/com/example/account_book/ui/auth/AuthInputValidation.kt`
- `android/app/src/test/java/com/example/account_book/ui/auth/AuthInputValidationTest.kt`
- `android/app/src/test/java/com/example/account_book/ui/auth/AuthViewModelValidationTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthFieldValidationInstrumentedTest.kt`

**先红**

先加入测试并运行：

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.auth.AuthInputValidationTest' --tests 'com.example.account_book.ui.auth.AuthViewModelValidationTest' --rerun-tasks
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_AUTH_VALIDATION_RED' }
} finally { Pop-Location }
```

预期只因当前短注册密码仍发送、UTF-16 长度与 code point 未统一、空字段只产生页面 notice、登录 401 文案不符而失败。随后运行新增 Compose 类，预期字段错误位置、`isError`、error semantics 和编辑清除断言失败；不得接受设备/安装失败。

**最小实现**

- `AuthInputValidation.kt` 只提供登录非空、注册新密码 10～128 Unicode code point 和固定产品错误的纯 Kotlin 函数；使用 `String.codePointCount(0, length)`，不建立通用表单框架。
- Login 的空账号/空密码在对应输入框正上方显示红色固定文案，设置 `isError` 与 Compose error semantics；任一非空短密码允许提交。
- Register 的空/9/129 code-point 密码阻止请求，10/128 允许；普通辅助文字不使用错误色。
- 用户修改相关字段后立即重新校验并清除已经失效的本地字段错误。密码只使用 `remember`，不得进入 `rememberSaveable`、SavedStateHandle、Bundle、日志或异常。
- `AuthViewModel` 将所有登录 401 统一为“账号或密码错误。”；注册不可安全归因的冲突继续使用页面级通用文案，不读取 error body。
- 429、网络、5xx 和不可验证响应保持页面级安全错误，不伪装成字段格式错误。

**转绿与回归**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.auth.AuthInputValidationTest' --tests 'com.example.account_book.ui.auth.AuthViewModelValidationTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'AUTH_VALIDATION_GREEN_FAILED' }
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'AUTH_VALIDATION_BUILD_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.auth.AuthFieldValidationInstrumentedTest,com.example.account_book.ui.auth.AuthNavigationInstrumentedTest,com.example.account_book.ui.auth.AuthErrorDisclosureInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'AUTH_VALIDATION_DEVICE_FAILED' }
} finally { Pop-Location }
git diff --check
```

**完成定义**

UX-001～003、030～032、034～039、044 的本任务部分转绿；登录、注册、邮箱验证回归通过；生产路径无密码持久化或日志；Debug 可安全启动。

**建议提交**：`feat: validate android authentication fields`

**停止条件与禁止范围**

若后端实际密码边界不再是 10～128 code point、必须修改 API/后端/Gradle、需要按登录密码长度拒绝历史密码或服务端错误无法安全归因时停止。不得修改验证码、找回密码路由、Room、同步或账户页面。

### Task 03：单页找回密码与独立限流门禁

**精确文件**

修改：

- `android/app/src/main/java/com/example/account_book/ui/auth/AuthViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/AuthStateRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/LoginScreen.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthNavigationInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthErrorDisclosureInstrumentedTest.kt`

删除：

- `android/app/src/main/java/com/example/account_book/ui/auth/ForgotPasswordScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/ResetPasswordScreen.kt`

计划新增：

- `android/app/src/main/java/com/example/account_book/ui/auth/PasswordRecoveryPolicy.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/PasswordRecoveryScreen.kt`
- `android/app/src/test/java/com/example/account_book/ui/auth/PasswordRecoveryPolicyTest.kt`
- `android/app/src/test/java/com/example/account_book/ui/auth/AuthExperienceMockWebServerTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/PasswordRecoveryInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthSensitiveStateInstrumentedTest.kt`

**先红**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.auth.PasswordRecoveryPolicyTest' --tests 'com.example.account_book.ui.auth.AuthExperienceMockWebServerTest' --rerun-tasks
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_PASSWORD_RECOVERY_RED' }
} finally { Pop-Location }
```

预期因严格 ASCII 验证码、单调截止时间、checked arithmetic、202/429 双门禁、错误 header 分类和统一 challenge 文案尚不存在而失败。新增 Compose 测试先证明当前两页导航、缺确认密码、202 后缺倒计时及敏感重建行为不符合设计。

**最小实现**

- Signed-out 只保留 `LOGIN` 与单一 `PASSWORD_RECOVERY`；删除旧 reset route 和两个旧 screen，不保留转发或兼容壳。
- 页面严格按邮箱、发送验证码、验证码、重新发送/倒计时、新密码、确认密码、重置、返回登录排列。验证码和两个密码仅 `remember`；邮箱可在当前进程恢复，但不得自动发请求。
- reset 前依次验证邮箱非空、验证码 `[0-9]{6}`、新密码 10～128 code point、确认密码非空且相同；本地失败零请求并使用字段就近错误。
- `PasswordRecoveryPolicy` 接收可注入单调纳秒时钟，保存 202 客户端截止与 429 服务端截止。202 只建立固定 60 秒门禁；合法 `Retry-After` 只接受无符号 ASCII 正整数秒，`toLongOrNull` 后用 `Math.multiplyExact`/`Math.addExact` 证明安全，实际门禁取较晚截止。
- 缺失、空白、符号、小数、全角数字、零、负值、数值或截止时间溢出不建立服务端门禁，不改变已有 202 截止，不自动重试；只在响应处理 single-flight 内抑制重复点击，处理结束后允许用户再次明确操作并继续接受服务端判定。
- 合法 429 显示“请求次数较多，请在 X 分 Y 秒后重试。”；非法 429 显示通用限流文案。不得从 body 推测时间。
- 202 成功留在同页并启动 60 秒；204 清空易失敏感值、回登录并显示“密码已修改，请使用新密码登录。”；challenge 失败统一为“验证码错误或已过期，请重新获取。”。
- 页面离开、取消、组件/认证 generation 变化后的迟到响应不得发布或自动重发。

**转绿与里程碑**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.auth.AuthInputValidationTest' --tests 'com.example.account_book.ui.auth.AuthViewModelValidationTest' --tests 'com.example.account_book.ui.auth.PasswordRecoveryPolicyTest' --tests 'com.example.account_book.ui.auth.AuthExperienceMockWebServerTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'PASSWORD_RECOVERY_JVM_FAILED' }
    & .\gradlew.bat testDebugUnitTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'AUTH_MILESTONE_JVM_FAILED' }
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'PASSWORD_RECOVERY_BUILD_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.auth.PasswordRecoveryInstrumentedTest,com.example.account_book.ui.auth.AuthSensitiveStateInstrumentedTest,com.example.account_book.ui.auth.AuthNavigationInstrumentedTest,com.example.account_book.ui.auth.AuthErrorDisclosureInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'PASSWORD_RECOVERY_DEVICE_FAILED' }
} finally { Pop-Location }
git diff --check
```

**完成定义**

UX-004～010、028～029、031～033、040～044 的本地/MockWebServer部分转绿；Debug App 可完整操作单页找回流程；不存在旧 route/screen；无后端、API 或认证安全语义变化。

**建议提交**：`feat: unify android password recovery`

**停止条件与禁止范围**

若 Retrofit 无法可靠读取 `Retry-After`、后端状态码与权威设计不一致、单调计时需要新增依赖或敏感值只能通过 SavedState 恢复时停止。不得新增接口、持久化验证码/密码或修改 Session 撤销语义。

### Task 04：正式四页导航与账户页面

**精确文件**

修改：

- `android/app/src/main/java/com/example/account_book/MainActivity.kt`
- `android/app/src/main/java/com/example/account_book/di/UserSessionComponent.kt`
- `android/app/src/main/java/com/example/account_book/ui/auth/AuthViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/BusinessUiState.kt`
- `android/app/src/main/java/com/example/account_book/ProfileScreen.kt`（迁移后删除该旧位置）
- `android/app/src/main/java/com/example/account_book/ui/account/LogoutDialog.kt`
- `android/app/src/main/java/com/example/account_book/ui/account/LocalDataDeletionDialog.kt`
- `android/app/src/test/java/com/example/account_book/cutover/CutoverEntrypointIsolationTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/auth/AuthDatabaseGateInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthNavigationInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/account/LogoutAndDeletionUiTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/PersonalBookCutoverInstrumentedTest.kt`

计划新增：

- `android/app/src/main/java/com/example/account_book/ui/business/ProductDestination.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/HomeScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/TransactionScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/BudgetScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/account/ProfileScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/account/AccountSecurityScreen.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/ProductNavigationInstrumentedTest.kt`

**先红**

新增导航测试断言四个固定目的地、未认证零可达、owner 三方一致、AI/共享/添加账本零节点、普通退出两按钮和高级操作分层。运行：

```powershell
Push-Location android
try {
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.business.ProductNavigationInstrumentedTest,com.example.account_book.ui.account.LogoutAndDeletionUiTest'
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_PRODUCT_NAVIGATION_RED' }
} finally { Pop-Location }
```

预期只因当前两页壳、顶部堆叠账户按钮、旧退出弹窗和旧文案失败。

**最小实现**

- `PersonalBookRoot` 成为最终单 Activity Compose 导航宿主，固定首页/账目/预算/我的；各 route 从第一版起连接真实 `BusinessUiState`，不得创建空白临时页。
- `MainActivity` 继续只在 `Authenticated` 且 `personalBookRuntime()` 返回当前有效 owner runtime 后渲染业务根；`PersonalBookRuntime` 只读暴露 canonical owner 用于迟到结果校验，不把 userId 写入日志或 UI。
- `/api/auth/me` 仅在进入“我的”后按需取得当前账户摘要；响应发布前再次验证 Authenticated、runtime owner、active database owner。它不查询本地 Session 表，不持久化用户摘要。
- 首页/账目/预算先使用当前真实列表与操作入口，Task 05/06 在相同最终 route 上完善展示；不得插入“建设中”页面。
- AI、共享账本、添加账本不进入 route、菜单、semantics 或深链。
- “我的”提供账户信息、账户设置、账户与安全和普通退出。普通退出弹窗严格只有标题、说明、“取消”“退出登录”。
- “退出所有设备”和“清除本地数据”只在账户与安全；保持现有 `LogoutCoordinator`、风险检查、二次确认、关库、精确删除和服务端撤销调用不变。清除文案完整表达四项影响且不夸大无未上传数据。
- 更新陈旧的 `CutoverEntrypointIsolationTest`，删除依赖注释命中 `MaintenanceScreen(` 的假证明，改为断言入口只通过认证 owner 门禁连接新业务根；不得降低旧持久化禁令。

**转绿与里程碑**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.cutover.CutoverEntrypointIsolationTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_ENTRY_JVM_FAILED' }
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_NAVIGATION_BUILD_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.business.ProductNavigationInstrumentedTest,com.example.account_book.ui.business.PersonalBookCutoverInstrumentedTest,com.example.account_book.ui.account.LogoutAndDeletionUiTest,com.example.account_book.auth.AuthDatabaseGateInstrumentedTest,com.example.account_book.ui.auth.AuthNavigationInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_NAVIGATION_DEVICE_FAILED' }
} finally { Pop-Location }
git diff --check
```

**完成定义**

UX-017～019、022、024～026 的导航/账户部分转绿；四页均是真实数据路径；A→B 迟到 `/me` 或 UI 回调不能发布；Debug 可安全启动。

**建议提交**：`feat: restore authenticated product navigation`

**停止条件与禁止范围**

若必须修改 `LogoutCoordinator`、数据库删除、安全状态机、Room schema、Gradle/navigation 依赖或新增账户 API 才能完成，立即停止报告。不得接回旧 `AccountRepository`、`AccountBookManagementScreen`、AI 或共享业务。

### Task 05：首页与账目产品化

**精确文件**

修改：

- `android/app/src/main/java/com/example/account_book/ui/business/BusinessUiState.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/HomeScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/TransactionScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt`
- `android/app/src/main/java/com/example/account_book/AddTransactionScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/CategoryDropdown.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/PersonalBookCutoverInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/data/user/TransactionRepositoryInstrumentedTest.kt`

计划新增：

- `android/app/src/main/java/com/example/account_book/ui/business/ProductBookPresentation.kt`
- `android/app/src/test/java/com/example/account_book/ui/business/ProductBookPresentationTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/ProductBusinessFlowsInstrumentedTest.kt`

**先红**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.business.ProductBookPresentationTest' --rerun-tasks
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_HOME_TRANSACTION_RED' }
} finally { Pop-Location }
```

预期因首页余额/收支/近期聚合、稳定排序和日期/类型/分类筛选尚不存在而失败。新增 Compose/Room 测试先证明 UUID 选择、分类 fallback、inactive 编辑门禁和 CRUD transaction/outbox 仍必须通过最终 UI 路由。

**最小实现**

- `ProductBookPresentation` 从当前用户 Repository 返回值派生首页与筛选结果；收入、支出和余额全部以 Long cents 及 `Math.addExact` 聚合，格式化复用 `MoneyCents`，不使用 Float/Double 权威金额。
- 首页显示余额、收入/支出卡片、近期账目和醒目记账入口；近期列表稳定排序，收入绿色、支出红色且同时有文本/符号语义。
- 账目页支持现有模型足够表达的日期区间、INCOME/EXPENSE 和 categoryCode 筛选；UI key 和编辑/删除路由只用 UUID `localId`。
- 分类显示优先使用当前用户目录；inactive 仅用于历史名称，缺失名称显示“分类暂不可用”，不创建替代 Category。
- 新增/编辑只允许 active 且 type 匹配的 Category；无有效目录缓存时保留安全只读和重试入口。
- 新增、编辑、删除仍只调用现有 `TransactionRepository`；不直接调用 DAO，不预写 UI 列表，不改 `TransactionLocalDataSource` 的 Room/Outbox transaction。
- `AddTransactionScreen` 按钮改为“保存”，保持 Long cents 解析；pending delete 从正常列表过滤且不可编辑/再次删除。

**转绿与回归**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.business.ProductBookPresentationTest' --tests 'com.example.account_book.domain.money.MoneyCentsTest' --tests 'com.example.account_book.cutover.MoneyTypeBanTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'HOME_TRANSACTION_JVM_FAILED' }
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'HOME_TRANSACTION_BUILD_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.business.ProductBusinessFlowsInstrumentedTest,com.example.account_book.data.user.TransactionRepositoryInstrumentedTest,com.example.account_book.ui.business.PersonalBookCutoverInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'HOME_TRANSACTION_DEVICE_FAILED' }
} finally { Pop-Location }
git diff --check
```

**完成定义**

UX-020～022 的 Transaction/首页部分转绿；边界金额精确；筛选、CRUD、回滚和 inactive Category 门禁通过；Room schema 零变化。

**建议提交**：`feat: productize home and transaction screens`

**停止条件与禁止范围**

金额聚合溢出、现有字段无法支持筛选、需要 schema/migration、需要 DAO 绕过 Repository 或发现现有 transaction/outbox 原子性缺陷时停止。不得自行修同步协议或复制旧 Float/Double 实现。

### Task 06：预算产品化

**精确文件**

修改：

- `android/app/src/main/java/com/example/account_book/ui/business/BusinessUiState.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/BudgetScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/ProductBookPresentation.kt`
- `android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/BudgetEditDialog.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/ProductBusinessFlowsInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/data/user/BudgetRepositoryInstrumentedTest.kt`

计划新增：

- `android/app/src/test/java/com/example/account_book/ui/business/BudgetPresentationTest.kt`

**先红**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.business.BudgetPresentationTest' --rerun-tasks
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_BUDGET_PRODUCT_RED' }
} finally { Pop-Location }
```

预期因总额度/已用/剩余精确聚合、边界与进度策略未实现而失败；Compose/Room 红灯必须指向最终预算页缺编辑、分类门禁或原子写入证明。

**最小实现**

- 预算页提供总览、分类卡片、设置、编辑和删除；limit/spent/remaining 全部以 Long cents 和 checked arithmetic 计算。
- 视觉进度只在最后一步从已校验 Long 比值派生并 clamp 到显示范围；该 Float 不进入 domain、Repository、Entity、DAO、请求或持久化。
- active Category 可设置/编辑；inactive 只展示历史预算且不能成为新选择。目录不可用时保留已有安全展示并禁写、提供重试。
- `BudgetEditDialog` 按钮改为“保存”，继续使用 `BudgetCents.parse`；所有写删只走现有 `BudgetRepository` 和 `BudgetLocalDataSource` 原子 transaction。
- 不新增预算 schema、远端身份或共享 bookKey 行为。

**转绿与业务里程碑**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.business.ProductBookPresentationTest' --tests 'com.example.account_book.ui.business.BudgetPresentationTest' --tests 'com.example.account_book.domain.money.MoneyCentsTest' --tests 'com.example.account_book.cutover.MoneyTypeBanTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'BUDGET_PRODUCT_JVM_FAILED' }
    & .\gradlew.bat testDebugUnitTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'BUSINESS_MILESTONE_JVM_FAILED' }
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'BUDGET_PRODUCT_BUILD_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.business.ProductBusinessFlowsInstrumentedTest,com.example.account_book.data.user.TransactionRepositoryInstrumentedTest,com.example.account_book.data.user.BudgetRepositoryInstrumentedTest,com.example.account_book.data.user.CategoryCatalogPublisherInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'BUSINESS_MILESTONE_DEVICE_FAILED' }
} finally { Pop-Location }
git diff --check
```

**完成定义**

UX-020～022 的 Budget 部分转绿；Long cents、inactive/无缓存门禁、Room/Outbox 回滚和四页真实 route 通过。

**建议提交**：`feat: productize budget experience`

**停止条件与禁止范围**

若 spent/limit 语义需要后端或 schema 变化、现有复合身份不足或视觉 Float 渗入权威金额路径，立即停止。不得实现共享账本、多币种或后台同步。

### Task 07：同步展示与条目状态修复

**精确文件**

修改：

- `android/app/src/main/java/com/example/account_book/sync/ConflictRepository.kt`
- `android/app/src/main/java/com/example/account_book/sync/SyncCoordinator.kt`
- `android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/BusinessUiState.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/HomeScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/TransactionScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/business/BudgetScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/sync/SyncStatusHost.kt`
- `android/app/src/main/java/com/example/account_book/ui/sync/SyncUiState.kt`
- `android/app/src/main/java/com/example/account_book/ui/sync/ConflictListScreen.kt`
- `android/app/src/main/java/com/example/account_book/ui/sync/ConflictViewModel.kt`
- `android/app/src/test/java/com/example/account_book/ui/sync/SyncUiStateTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/sync/SyncStatusUiTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/ProductBusinessFlowsInstrumentedTest.kt`

计划新增：

- `android/app/src/main/java/com/example/account_book/ui/sync/SyncPresentationPolicy.kt`
- `android/app/src/test/java/com/example/account_book/ui/sync/SyncPresentationPolicyTest.kt`

**先红**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.sync.SyncPresentationPolicyTest' --tests 'com.example.account_book.ui.sync.SyncUiStateTest' --rerun-tasks
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_SYNC_PRESENTATION_RED' }
} finally { Pop-Location }
```

预期因条目硬编码状态、无 failure-to-entity 投影、无变化完整 pull 仍发布 Completed Snackbar 和问题页旧文案而失败。Compose 红灯必须使用真实 `UserSyncState`/Room operation 数据，不得构造虚假“成功”按钮。

**最小实现**

- `SyncPresentationPolicy` 只映射底层状态到 UI：SYNCED/在线 LOCAL_ONLY/PENDING_CREATE/PENDING_UPDATE 无文字，PENDING_DELETE 不进入正常列表，CONFLICT 显示“需要处理”。
- `ConflictRepository.listPersistentFailures()` 在内存 DTO 中增加精确 entity 关联供 UI 使用；不加 schema，不显示 operationId/entityLocalId，不改变冻结、重试或冲突协议。
- 真实 RETRYABLE_FAILURE/PERMANENT_FAILURE 才进入“数据更新问题”；正常 PENDING 不进入。空状态只在当前用户失败与未解决冲突均为空时显示。
- `MainViewModel` 本地 transaction/outbox 成功只发布一次性“保存成功”；删除也使用普通产品文案。UI 不声称远端成功。
- Offline 只在业务根顶部显示一次“当前离线，数据已保存在本机，联网后将自动更新。”；Idle/Success 无常驻横幅；Syncing 轻量非阻塞；失败/冲突提供重试或处理入口。
- `MergeSummary` 已有 inserted/updated/deleted；只在 push 确实完成业务 operation 或完整 pull 产生真实 inserted/updated/deleted 时发一次 `SyncUiEvent.Completed`。仅登录、Refresh、联网恢复、Category refresh 或无变化快照不得发“数据已更新”。事件继续使用 non-replay `SharedFlow`，revoke/generation guard 不变。
- 不改变 `SyncCoordinator` single-flight、LOCAL_WRITE epoch 补跑、Push/Pull 顺序、失败分类或生命周期 publication guard；任何需要改变这些契约的发现都停止。

**转绿与同步回归**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.ui.sync.SyncPresentationPolicyTest' --tests 'com.example.account_book.ui.sync.SyncUiStateTest' --tests 'com.example.account_book.sync.PartialEntitySnapshotTest' --tests 'com.example.account_book.sync.OutboxFailureIsolationTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'SYNC_PRESENTATION_JVM_FAILED' }
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'SYNC_PRESENTATION_BUILD_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.ui.sync.SyncStatusUiTest,com.example.account_book.ui.sync.ConflictResolutionInstrumentedTest,com.example.account_book.ui.business.ProductBusinessFlowsInstrumentedTest,com.example.account_book.sync.OutboxCoalescingInstrumentedTest,com.example.account_book.sync.SnapshotMergeInstrumentedTest'
    if ($LASTEXITCODE -ne 0) { throw 'SYNC_PRESENTATION_DEVICE_FAILED' }
} finally { Pop-Location }
git diff --check
```

**完成定义**

UX-011～016 全部转绿；正常排队安静、失败/冲突可发现、空状态一致、真实更新 Snackbar 单次且不重放；原同步安全契约回归通过。

**建议提交**：`fix: align android sync presentation`

**停止条件与禁止范围**

若必须改 schema、Outbox 状态机、Push/Pull 协议、完整快照证据或 single-flight 才能展示，立即停止。不得把普通 pending 提升为失败、把查询/认证成功伪造成业务更新或清除失败记录以通过 UI 测试。

### Task 08：文案、可访问性、隔离与安全回归

**精确文件**

修改：

- `android/app/src/test/java/com/example/account_book/cutover/CutoverEntrypointIsolationTest.kt`
- `android/app/src/test/java/com/example/account_book/cutover/LegacyPersistenceSourceBanTest.kt`
- `android/app/src/test/java/com/example/account_book/cutover/MoneyTypeBanTest.kt`
- `android/app/src/test/java/com/example/account_book/security/SecretLoggingPolicyTest.kt`
- `android/app/src/test/java/com/example/account_book/acceptance/SecretLeakRegressionTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/acceptance/AndroidAuthInstrumentedAcceptanceTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/acceptance/DualAccountIsolationTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/acceptance/ColdStartAndNetworkRecoveryTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/acceptance/EndToEndDeviceTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthSensitiveStateInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/ProductNavigationInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/business/ProductBusinessFlowsInstrumentedTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/ui/account/LogoutAndDeletionUiTest.kt`

计划新增：

- `android/app/src/test/java/com/example/account_book/acceptance/ProductExperienceSourcePolicyTest.kt`
- `android/app/src/androidTest/java/com/example/account_book/acceptance/ProductExperienceAccessibilityInstrumentedTest.kt`

**先红**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.acceptance.ProductExperienceSourcePolicyTest' --rerun-tasks
    if ($LASTEXITCODE -eq 0) { throw 'EXPECTED_PRODUCT_POLICY_RED' }
} finally { Pop-Location }
```

测试扫描实际传入 `Text`、label、supporting/error text、按钮和 semantics/contentDescription 的 production 字符串，精确拒绝 UX-023 全部术语；扫描范围不能通过排除新增 UI 目录或宽泛 allowlist 缩小。Compose 红灯覆盖图标描述、字段 error semantics、点击目标、敏感重建和 A→B 迟到发布。

**最小实现与证明**

- 统一最终产品文案；删除用户可见“账号与会话”“退出当前设备”“退出全部设备”“清除此账号的本机数据”“同步问题”“保存为待同步”“待同步”“持久失败”“Session”“Outbox”“本机待同步变更”。内部 enum/type 可保留，但不能进入 UI/semantics。
- 所有无文字图标有稳定 contentDescription；四个导航标签可见；错误文字在输入框上方且红色、`isError=true`、error semantics 可读；编辑后过期错误语义消失。
- 敏感 canary 覆盖登录/注册/reset 密码、确认密码、验证码、Token、路径与异常，检查 SavedState、Bundle、no-backup/file/database 目录、Logcat 和 JUnit 输出。
- 静态断言 `android/app/src`/`backend/src` 无手写 `.java`；产品入口不引用旧数据库、旧全局 Repository、旧 Entity/DAO/Mapper、AI、共享、添加账本或 Float/Double 权威金额。
- 更新 `EndToEndDeviceTest` 的既有真实密码流程断言：reset 204 后旧密码 401、新密码 200；不新增后端测试端点或 fixture 协议。该条件测试只在 Task 09 显式 harness 运行，不伪造结果。
- 复用现有 SQLCipher、Keystore、Manifest、日志和 schema 测试；V1～V5 与 Room schema JSON 只读比对基线，不修改生成文件。

**转绿与安全里程碑**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.acceptance.ProductExperienceSourcePolicyTest' --tests 'com.example.account_book.cutover.CutoverEntrypointIsolationTest' --tests 'com.example.account_book.cutover.LegacyPersistenceSourceBanTest' --tests 'com.example.account_book.cutover.MoneyTypeBanTest' --tests 'com.example.account_book.security.SecretLoggingPolicyTest' --tests 'com.example.account_book.security.ManifestSecurityPolicyTest' --tests 'com.example.account_book.data.user.UserDatabaseSchemaContractTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_SECURITY_TARGETED_FAILED' }
    & .\gradlew.bat testDebugUnitTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_SECURITY_FULL_JVM_FAILED' }
    & .\gradlew.bat assembleDebug assembleRelease assembleDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_SECURITY_ASSEMBLE_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.account_book.acceptance.ProductExperienceAccessibilityInstrumentedTest,com.example.account_book.acceptance.AndroidAuthInstrumentedAcceptanceTest,com.example.account_book.acceptance.DualAccountIsolationTest,com.example.account_book.acceptance.ColdStartAndNetworkRecoveryTest,com.example.account_book.ui.auth.AuthSensitiveStateInstrumentedTest,com.example.account_book.ui.account.LogoutAndDeletionUiTest'
    if ($LASTEXITCODE -ne 0) { throw 'PRODUCT_SECURITY_DEVICE_FAILED' }
} finally { Pop-Location }
& android\scripts\check-sensitive-output.ps1 -Mode Scan
if ($LASTEXITCODE -ne 0) { throw 'SENSITIVE_OUTPUT_SCAN_FAILED' }
git diff --check
```

只读保护检查：

```powershell
git diff --exit-code $env:IMPLEMENTATION_BASE_SHA HEAD -- android/app/schemas backend/src/main/resources/db/migration compose.yaml android/app/build.gradle.kts android/gradle/libs.versions.toml android/app/src/main/AndroidManifest.xml
if ($LASTEXITCODE -ne 0) { throw 'PROTECTED_RANGE_CHANGED' }
$javaSources = @(rg --files android/app/src backend/src | Where-Object { $_ -match '\.java$' })
if ($javaSources.Count -ne 0) { throw 'HANDWRITTEN_JAVA_FOUND' }
```

**完成定义**

UX-009、017～027、040 的跨层安全证明转绿；禁止词、semantics、双账号、冷启动、退出/删除、秘密扫描、schema/migration/依赖保护全部通过；Release 只构建未安装。

**建议提交**：`test: enforce android product experience safety`

**停止条件与禁止范围**

扫描出现真实秘密、测试需要访问 Stable/其他包数据、Room hash 变化、V1～V5 变化、旧链路重新可达、Release 被安装或任何安全回归失败时立即停止。不得用 allowlist 掩盖命中。

### Task 09：终局验收与权威文档同步

**精确文件**

本任务不再修改生产源码或测试。只有全部验收成功后修改：

- `docs/android-auth/PROGRESS.md`
- `docs/android-auth/TEST_MATRIX.md`
- `docs/android-auth/RISK_REGISTER.md`
- `docs/android-auth/evidence/final-acceptance.md`

计划新增：

- `docs/android-auth/evidence/android-product-experience-remediation.md`

**验收前红灯核对**

先从 UX 映射生成实际类/方法清单，逐项验证文件和测试方法存在；任一 UX 只有文字声明、条件 skip 未被显式运行或映射到不存在的方法时，Task 09 直接失败，不允许用文档补齐。

**完整 Android 验收**

```powershell
Push-Location android
try {
    & .\gradlew.bat testDebugUnitTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'FINAL_ANDROID_JVM_FAILED' }
    & .\gradlew.bat assembleDebug assembleRelease assembleDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw 'FINAL_ANDROID_ASSEMBLE_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw 'FINAL_ANDROID_INSTRUMENTATION_ROUND_1_FAILED' }
    & .\gradlew.bat connectedDebugAndroidTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'FINAL_ANDROID_INSTRUMENTATION_ROUND_2_FAILED' }
} finally { Pop-Location }
```

两轮记录实际 tests/failures/errors/skipped；条件 E2E skip 只有在后续显式 harness 同一方法真实通过时才可接受。第二轮开始前与结束后证明 test DB/sidecar、包装材料、临时文件和 `account_book_test_` alias 零残留。Release APK 只验证存在和包身份，禁止安装。

**后端契约与真实设备 harness**

先执行第 2.3 节数据库/端口门禁。后端无生产改动，因此不重复完整后端双轮；认证、密码与业务契约回归仍必须运行在本轮独立随机 schema。schema 名只由本地 UUID 产生并先通过固定正则，连接仍是同一个已验证 `account_book_test` 数据库：

```powershell
$baseTestDbUrl = [Environment]::GetEnvironmentVariable('TEST_DB_URL')
$contractSchema = 'ux_' + [guid]::NewGuid().ToString('N')
if ($contractSchema -notmatch '^ux_[0-9a-f]{32}$') { throw 'UNSAFE_CONTRACT_SCHEMA' }
$contractContainers = @(& docker ps --filter 'label=com.docker.compose.project=account_book_migration' --filter 'label=com.docker.compose.service=postgres-test' --format '{{.ID}}')
if ($LASTEXITCODE -ne 0 -or $contractContainers.Count -ne 1) { throw 'POSTGRES_TEST_CONTAINER_MISMATCH' }
$containerId = $contractContainers[0].Trim()
$createSchemaSql = 'CREATE SCHEMA "' + $contractSchema + '" AUTHORIZATION account_book_test'
& docker exec $containerId psql --username account_book_test --dbname account_book_test --set ON_ERROR_STOP=1 --command $createSchemaSql
if ($LASTEXITCODE -ne 0) { throw 'CONTRACT_SCHEMA_CREATE_FAILED' }
$separator = if ($baseTestDbUrl.Contains('?')) { '&' } else { '?' }
$env:TEST_DB_URL = $baseTestDbUrl + $separator + 'currentSchema=' + $contractSchema
try {
    Push-Location backend
    try {
        & .\gradlew.bat test --tests 'com.example.app.auth.AuthenticationAcceptanceTest' --tests 'com.example.app.auth.AuthRegistrationApiTest' --tests 'com.example.app.auth.AuthEmailVerificationApiTest' --tests 'com.example.app.auth.AuthLoginApiTest' --tests 'com.example.app.auth.PasswordFlowApiTest' --tests 'com.example.app.auth.RefreshTokenApiTest' --tests 'com.example.app.auth.AuthSessionRevocationApiTest' --tests 'com.example.app.TransactionApiTest' --tests 'com.example.app.BudgetApiTest' --tests 'com.example.app.CategoryApiTest' --rerun-tasks
        if ($LASTEXITCODE -ne 0) { throw 'FINAL_BACKEND_CONTRACT_FAILED' }
    } finally { Pop-Location }
} finally {
    $env:TEST_DB_URL = $baseTestDbUrl
    $dropSchemaSql = 'DROP SCHEMA "' + $contractSchema + '" CASCADE'
    & docker exec $containerId psql --username account_book_test --dbname account_book_test --set ON_ERROR_STOP=1 --command $dropSchemaSql
    if ($LASTEXITCODE -ne 0) { throw 'CONTRACT_SCHEMA_DROP_FAILED' }
    $verifySchemaSql = "SELECT COUNT(*) FROM pg_namespace WHERE nspname = '$contractSchema'"
    $remaining = (& docker exec $containerId psql --username account_book_test --dbname account_book_test --tuples-only --no-align --set ON_ERROR_STOP=1 --command $verifySchemaSql).Trim()
    if ($LASTEXITCODE -ne 0 -or $remaining -ne '0') { throw 'CONTRACT_SCHEMA_REMAINS' }
}
```

显式真实 harness 要求 emulator 与 `$env:PHYSICAL_ADB_SERIAL` 均为 `device`、Debug/test 包身份正确、8080 空闲。设置进程级非秘密控制参数，不输出数据库值：

```powershell
if ([string]::IsNullOrWhiteSpace($env:PHYSICAL_ADB_SERIAL)) { throw 'PHYSICAL_SERIAL_MISSING' }
if ((& $adb -s $env:PHYSICAL_ADB_SERIAL get-state).Trim() -ne 'device') { throw 'PHYSICAL_DEVICE_NOT_READY' }
$env:ADB = $adb
$env:EMULATOR_ADB_SERIAL = 'emulator-5554'
$env:TASK25_DEVICE_E2E = 'true'
Push-Location backend
try {
    & .\gradlew.bat test --tests 'com.example.app.auth.Task25DeviceBackendHarnessTest' --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw 'FINAL_DEVICE_E2E_FAILED' }
} finally {
    Pop-Location
    Remove-Item Env:\TASK25_DEVICE_E2E -ErrorAction SilentlyContinue
}
```

该 harness 必须用 Fake 邮件和随机临时 schema 真实覆盖注册、邮箱验证、登录、Refresh、forgot/reset、旧密码失效、新密码登录、CRUD、离线保存、网络恢复、冲突、当前设备退出、退出所有设备和当前用户本地数据删除。现有跨设备步骤继续证明不同设备身份和冲突；禁止连接真实 SMTP。

**清理与文档**

- finally 清理 harness 创建的随机 schema、Fake mail、ADB reverse `tcp:8080`/`tcp:18080`、测试 DB/WAL/SHM/journal、包装材料、临时文件和 test alias；不清除正常 install device identity，不操作 Stable 包。
- 最终确认 8080 无监听、`postgres-test` healthy、临时 schema 0、V1～V5 各一条成功记录且失败记录 0。
- 运行受控负向秘密 fixture，确认扫描非零且只输出分类/脱敏位置；删除 fixture 后扫描源码、JUnit、Android test 输出、机器报告和目标 Debug PID Logcat，必须退出 0。
- `TEST_MATRIX.md` 精确追加 UX-001～044 的最终类/方法/结果；`RISK_REGISTER.md` 只更新本设计直接风险；`PROGRESS.md` 追加事实；两份 evidence 记录命令、SHA、数量、清理和仍未解决的两个 Legacy 门禁。
- 文档只记录真实观测，不复制 Token、密码、验证码、完整路径、userId、响应正文或数据库凭据。

**最终范围与提交**

```powershell
git diff --check
git status --short
git diff --name-only
git diff --exit-code $env:IMPLEMENTATION_BASE_SHA HEAD -- android/app/schemas backend/src/main/resources/db/migration compose.yaml android/app/build.gradle.kts android/gradle/libs.versions.toml android/app/src/main/AndroidManifest.xml
if ($LASTEXITCODE -ne 0) { throw 'FINAL_PROTECTED_RANGE_CHANGED' }
```

只有五份授权文档发生变化时提交。

**完成定义**

UX-001～044 每项映射到实际通过的测试；完整 JVM、两轮 instrumentation、build、定向后端 suite、显式真实 harness、秘密与资源清理全部通过；两个 Legacy 发布门禁仍明确开放。

**建议提交**：`docs: record android product experience acceptance`

**停止条件与禁止范围**

任何真实 E2E 条件 skip 未补跑、设备异常、8080 未知占用、数据库门禁失败、schema/alias/ADB reverse 无法清理、秘密命中或范围外文件需要修改时立即停止，不提交不完整 evidence。不得 push、merge、发布或关闭 Legacy 门禁。

## 5. UX-001～UX-044 完整映射

下表中的“新增”均指计划新增路径；现有文件在仓库中已核实。

| UX | Task | 自动化证明 |
| --- | --- | --- |
| UX-001 | 02 | 新增 `AuthInputValidationTest`：reset/register 共用 9 code-point 下界；Task 03 `PasswordRecoveryInstrumentedTest` 断言 reset 零请求 |
| UX-002 | 02/03 | 新增 `AuthInputValidationTest`：10/128 可提交、129 拒绝；`PasswordRecoveryInstrumentedTest` 验证 reset 请求计数 |
| UX-003 | 02 | 新增 `AuthInputValidationTest`：代理对按 code point 计数 |
| UX-004 | 03 | 新增 `PasswordRecoveryInstrumentedTest`：确认密码空/不一致的字段错误与零请求 |
| UX-005 | 03 | 新增 `PasswordRecoveryInstrumentedTest`：202 后仍在同页且全部区域可达 |
| UX-006 | 03 | 新增 `PasswordRecoveryPolicyTest` + `PasswordRecoveryInstrumentedTest`：单调 60 秒、single-flight、结束后重发 |
| UX-007 | 03 | 扩展 `AuthErrorDisclosureInstrumentedTest`：合法 code 的 challenge 失败统一文案 |
| UX-008 | 03 | 新增 `AuthExperienceMockWebServerTest`：5xx/断网/截断/不可验证响应安全失败且无倒计时/正文泄漏 |
| UX-009 | 03/08 | 新增 `AuthSensitiveStateInstrumentedTest`：重建、磁盘、Bundle、日志零敏感值 |
| UX-010 | 08/09 | 扩展 `EndToEndDeviceTest`，Task 09 显式 `Task25DeviceBackendHarnessTest`：204、回登录、旧密码 401、新密码 200 |
| UX-011 | 07 | 新增 `SyncPresentationPolicyTest` + 扩展 `ProductBusinessFlowsInstrumentedTest`：SYNCED 无条目状态 |
| UX-012 | 07 | 同上：在线 pending 静默、PENDING_DELETE 不可见/不可编辑 |
| UX-013 | 07 | 扩展 `SyncStatusUiTest`：业务根只有一次固定离线横幅 |
| UX-014 | 07 | 扩展 `SyncStatusUiTest`/`ConflictResolutionInstrumentedTest`：真实 failure/conflict 入口，普通 pending 不进入 |
| UX-015 | 07 | 扩展 `SyncStatusUiTest`：问题页空状态与 Room 两类数据同时为空 |
| UX-016 | 07 | 扩展 `SyncUiStateTest`/`ProductBusinessFlowsInstrumentedTest`：非业务事件无 Snackbar，真实变化一次且不重放 |
| UX-017 | 04 | 扩展 `AuthNavigationInstrumentedTest` + 新增 `ProductNavigationInstrumentedTest`：六种非业务状态零 NavHost |
| UX-018 | 04 | 扩展 `AuthDatabaseGateInstrumentedTest`/新增 `ProductNavigationInstrumentedTest`：认证/组件/DB owner 三方一致 |
| UX-019 | 04/08 | 扩展 `DualAccountIsolationTest`：A→B 的 UI/Room/Repository/Outbox/conflict/sync/Snackbar/迟到回调隔离 |
| UX-020 | 05/06 | 新增 `ProductBusinessFlowsInstrumentedTest` + 现有两个 Repository instrumentation：最终路由 CRUD 与 Outbox 同事务/回滚 |
| UX-021 | 05/08 | 新增 `ProductExperienceSourcePolicyTest` + 现有 `LegacyPersistenceSourceBanTest`/`MoneyTypeBanTest`/`CutoverEntrypointIsolationTest` |
| UX-022 | 04～06 | 新增 `ProductNavigationInstrumentedTest`/`ProductBusinessFlowsInstrumentedTest`：四页、卡片、颜色、筛选/添加可达，AI/共享/添加账本零可达 |
| UX-023 | 08 | 新增 `ProductExperienceSourcePolicyTest` + `ProductExperienceAccessibilityInstrumentedTest`：完整用户可见字符串/semantics 禁止词扫描 |
| UX-024 | 04 | 扩展 `LogoutAndDeletionUiTest`：普通退出严格两按钮，高级操作只在账户安全 |
| UX-025 | 04/08 | 扩展 `LogoutAndDeletionUiTest` + 现有 `LocalDataDeletionInstrumentedTest`：四项文案、二次确认、只删当前用户 |
| UX-026 | 02～04/08 | 现有 Auth/Refresh/ColdStart/Logout acceptance + 本计划 auth/account instrumentation 回归 |
| UX-027 | 08/09 | 现有 `SecretLoggingPolicyTest`、`ManifestSecurityPolicyTest`、SQLCipher/Keystore instrumentation 和敏感输出脚本 |
| UX-028 | 03 | 新增 `PasswordRecoveryPolicyTest`/`PasswordRecoveryInstrumentedTest`：`[0-9]{6}` 全边界和零请求 |
| UX-029 | 03 | 新增 `AuthExperienceMockWebServerTest` + `PasswordRecoveryInstrumentedTest`：本地格式错误与后端 challenge 错误分层 |
| UX-030 | 02 | 新增 `AuthInputValidationTest`/`AuthFieldValidationInstrumentedTest`：register 9/10/128/129 与请求计数 |
| UX-031 | 02 | 新增 `AuthInputValidationTest`：register/reset 同一 code-point 计数器 |
| UX-032 | 02/03 | 新增 auth validator/Compose 测试：空/短/长固定错误、零请求、普通辅助色 |
| UX-033 | 03 | 新增 `PasswordRecoveryInstrumentedTest`：确认密码错误位置、`isError`、semantics、零请求 |
| UX-034 | 02 | 新增 `AuthFieldValidationInstrumentedTest`：空账号/密码就近错误和零 login 请求 |
| UX-035 | 02 | 新增 `AuthViewModelValidationTest`/`AuthFieldValidationInstrumentedTest`：非空短登录密码真实发请求 |
| UX-036 | 02 | 扩展 `AuthErrorDisclosureInstrumentedTest`：两类 401 完全相同且不枚举 |
| UX-037 | 02/03/08 | auth Compose 测试 + `ProductExperienceAccessibilityInstrumentedTest`：红色、上方、`isError`、error semantics |
| UX-038 | 02/03 | auth Compose 测试：编辑字段清除过期错误，不覆盖其他字段/页面错误 |
| UX-039 | 02 | 扩展 `AuthErrorDisclosureInstrumentedTest`：注册冲突只显示页面通用文案，不进密码字段 |
| UX-040 | 02/03/08 | `AuthSensitiveStateInstrumentedTest` + 敏感输出扫描：四类敏感输入不进入状态/磁盘/日志 |
| UX-041 | 03 | 新增 `PasswordRecoveryPolicyTest`/`PasswordRecoveryInstrumentedTest`：合法 429 倒计时、X/Y 展示、较晚截止 |
| UX-042 | 03 | 新增 `PasswordRecoveryPolicyTest`/`AuthExperienceMockWebServerTest`：缺失、非法、零、负、溢出全安全失败 |
| UX-043 | 03 | 新增 `PasswordRecoveryInstrumentedTest`/`AuthExperienceMockWebServerTest`：等待期间零新增请求、非法 header 无自动重试、不改 202 门禁 |
| UX-044 | 02/03 | 扩展 `AuthErrorDisclosureInstrumentedTest` + 新增 `AuthExperienceMockWebServerTest`：登录/注册请求级错误保持页面级安全提示 |

映射验收规则：必须得到恰好 `UX-001`～`UX-044` 连续 44 项；每项可以有多个层级，但不能只有文档断言。Task 09 将最终实际类和方法名写回 `TEST_MATRIX.md`，不得保留不存在的类名。

## 6. 测试节奏与提交策略

### 6.1 每任务必跑

- 本任务新增/修改测试先红后绿；
- 与改动直接相邻的现有回归；
- `assembleDebug`；
- 涉及 Compose/Room/设备语义时运行精确 instrumentation 类；
- `git diff --check`、范围检查、工作区检查；
- 提交前确认 build 产物未暂存。

### 6.2 里程碑才跑

- Task 03：完整 JVM + auth instrumentation 组；
- Task 04：入口/owner/nav/account instrumentation 组；
- Task 06：完整 JVM + Transaction/Budget/Category 业务 instrumentation 组；
- Task 08：完整 JVM、三类 APK 构建、跨层安全 instrumentation；Release 只构建；
- Task 09：完整 JVM、完整 instrumentation 连续两轮、定向后端契约、显式真实设备 harness、清理和秘密扫描。

不在 Tasks 02～08 重复完整后端 suite；Android UI/JVM 优先使用 pure Kotlin、Fake API、MockWebServer 与 instrumentation 自有加密测试库。

### 6.3 推荐提交数

Task 01 无提交；推荐 8 个实施提交：

1. `feat: validate android authentication fields`
2. `feat: unify android password recovery`
3. `feat: restore authenticated product navigation`
4. `feat: productize home and transaction screens`
5. `feat: productize budget experience`
6. `fix: align android sync presentation`
7. `test: enforce android product experience safety`
8. `docs: record android product experience acceptance`

每次提交只包含对应任务文件；不 amend 设计或既有提交，不 push、不 merge。Task 09 文档提交必须与前七个代码/测试提交分离。

## 7. 最终受保护范围

计划全程零修改：

- `backend/src/main` 与后端生产配置；
- `backend/src/main/resources/db/migration/V1__Init_Schema.sql`～`V5__Add_Android_Sync_Contract.sql`；
- `android/app/schemas`、Room `version=1`、Entity 字段与 migration；
- `android/app/build.gradle.kts`、`android/gradle/libs.versions.toml`、Manifest、backup/network XML 与应用 ID；
- SQLCipher 4.17.0、AndroidX SQLite 2.6.2、Room 2.6.1 及 Kotlin/AGP/Gradle/Retrofit/OkHttp 版本；
- CredentialStore、Keystore alias/AAD、数据库密钥生命周期、NoopTarget 与 Release HTTPS 策略；
- Compose/Docker/Redis/AI/共享账本、真实 SMTP、Stable/其他包数据；
- 旧 `account_book_db` 内容。

只读实施审计若证明必须修改 Room schema、后端 API、安全协调器契约、Gradle/Manifest/资源或上述受保护范围，必须立即停止并申请新设计/授权，不能自行扩大。
