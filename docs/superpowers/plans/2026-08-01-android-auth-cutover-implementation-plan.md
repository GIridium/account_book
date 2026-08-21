# Android Auth Cutover 实施计划（Task 11A～18）

## 0. 文档状态、实施基线与权威关系

- 日期：2026-08-01
- 状态：待独立审核；审核通过前不得开始 Task 11A。
- 工作区：`D:\project\AndroidProject\account_book_android_cutover`
- 分支：`feature/android-auth-cutover`
- `EXECUTION_DESIGN_SHA=08c4cb891cab202a9c82251858aaf028f6b9fdcf`
- `PLAN_BASE_SHA=08c4cb891cab202a9c82251858aaf028f6b9fdcf`
- `IMPLEMENTATION_BASE_SHA`：本文件首次提交、且提交消息严格为 `docs: plan android authentication cutover` 的提交。实施时必须用下面的只读命令解析完整 40 位 SHA，并要求当前 `HEAD` 与其严格相等：

```powershell
$cutoverRoot = 'D:\project\AndroidProject\account_book_android_cutover'
$planPath = 'docs/superpowers/plans/2026-08-01-android-auth-cutover-implementation-plan.md'
Set-Location -LiteralPath $cutoverRoot
$implementationBase = (git log -1 --format=%H -- $planPath).Trim()
if ($implementationBase -notmatch '^[0-9a-f]{40}$') { throw 'IMPLEMENTATION_BASE_SHA_UNRESOLVED' }
if ((git log -1 --format=%s -- $planPath).Trim() -ne 'docs: plan android authentication cutover') { throw 'IMPLEMENTATION_PLAN_COMMIT_MISMATCH' }
if ((git rev-parse HEAD).Trim() -ne $implementationBase) { throw 'IMPLEMENTATION_BASE_SHA_MISMATCH' }
"IMPLEMENTATION_BASE_SHA=$implementationBase"
```

提交不能在自身内容中保存自身 SHA；因此这里不用不可验证占位符。Task 11A 的精确前置提交由上述唯一文件提交解析，后续 Task 的精确前置提交由 `git log -1 --format=%H -- 前序任务的精确 evidence 路径` 解析。每次解析结果必须是 40 位 SHA、等于当前 `HEAD`，并写入当轮命令记录。

权威顺序如下：

1. `docs/superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md` 固定产品、安全和跨端语义。
2. `docs/superpowers/specs/2026-07-31-android-auth-cutover-execution-design.md` 固定 Task 11A～18 的切换顺序、中间运行态和设备沙箱边界。
3. 本计划是 Task 11A～18 的唯一实施清单；它替代 `docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md` 中旧 Task 11～18，但不修改或删除历史计划。
4. 原计划 Task 19～26 继续有效，但只能以新 Task 18 最终提交 SHA 为新实施基线。
5. 当前代码和测试证明的事实优先于陈旧说明。当前后端已有经过认证的 `GET /api/categories`，`CategoryResponse` 只有 `code`、`name`、`type`、`icon`；Android 认证接入和 AI 仍未实现，不得写成已完成。

本计划严格只有九个顺序任务：Task 11A、11、12、13、14、15、16、17、18。不得合并、跳过、并行或重排。

## 1. 全局不可变边界

### 1.1 Git、工作区与提交

- 所有修改、测试和提交只发生在 cutover 工作区和 `feature/android-auth-cutover`。
- stable 工作区固定为 `D:\project\AndroidProject\account_book_migration`，分支固定为 `feature/android-auth`，`HEAD` 与 `refs/heads/feature/android-auth` 均必须严格等于 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区必须干净。
- Task 11A～18 期间不 push、不 merge、不 rebase、不 amend、不 reset，不移动或修改 stable 分支；每个 Task 恰好一个独立提交。
- 每个 Task 开始时工作区必须干净且 `HEAD` 严格等于该 Task 的精确前置提交；提交前只允许批准范围内的文件；提交后再次执行 scope、diff、clean、stable 检查。
- 每个 Task 都新增自己的 evidence 文件并更新 `docs/android-auth/PROGRESS.md`。Evidence 只记录固定错误类别、随机诊断 ID、命令、通过/失败、非敏感聚合信息和前置 SHA；不得记录 Token、密码、验证码、密钥、完整用户数据库路径或账目内容。
- 禁止提交 `.idea/`、`.gradle/`、`build/`、`local.properties`、`.env`、APK、数据库、sidecar、包装密文、临时文件或测试 alias 导出。

### 1.2 设备包与应用沙箱

- namespace 和 Release `applicationId` 始终为 `com.example.account_book`。
- Task 11A 第一步 Android 变更后，Debug `applicationId` 必须为 `com.example.account_book.cutover`，可见名称固定为 `Account Book Cutover`；该 `.cutover` 后缀至少保留到 Task 18 完整验收之后。
- 只允许安装、启动、instrumentation Debug cutover 包。禁止安装 cutover Release APK。
- 所有 ADB 命令必须显式使用设备 serial 和完整 cutover 包名。禁止对 stable 包执行 install 覆盖、uninstall、`pm clear`、force-stop、start、instrumentation、run-as、目录访问、数据库操作或 Keystore 操作。
- stable 与 cutover App 必须可以同时存在。首次安装 cutover 前，必须用逐行完整字符串精确匹配证明 stable 包 `com.example.account_book` 已存在；若不存在立即停止，禁止通过本计划安装 stable 包。每次设备轮次前后只读采集 stable 包 `pm path` 与 `dumpsys package` 的版本、首次安装时间、最后更新时间和 dataDir 摘要并比较；不得通过访问 stable 数据目录证明未变。Task 11～18 后续重复执行共同门禁时，必须用相同精确匹配证明两个完整包名均存在。
- cutover instrumentation 及其资源只能位于 `com.example.account_book.cutover` 的 UID/沙箱。资源归零不得依赖卸载/清除 stable 包，也不得操作 stable Keystore。

### 1.3 旧数据库、测试资源和安全日志

- `account_book_db` 永久只允许由 `LegacyDatabaseDetector` 做存在性检测，或由 cutover instrumentation 在 cutover 沙箱创建受控哨兵；正常生产路径不得 open/read/copy/migrate/upload/delete 它。
- 哨兵基线包含内容 SHA-256、长度、mtime 以及 `-wal`、`-shm`、`-journal` 不存在状态。Task 11A 首次获准安装后才能在 cutover 沙箱建立；Task 11～18 每轮前后必须证明全部字段零变化且始终无 sidecar。
- 除哨兵本身外，测试数据库必须使用 `account_book_test_` 前缀；测试目录和 Keystore alias 也必须使用 `account_book_test_` 前缀。清理只允许精确、已证明属于 cutover UID 的测试路径、sidecar、包装材料、临时文件和 alias；归属不明立即停止。
- `account_book_db` 哨兵是跨 Task 连续性证明的唯一持久测试例外：Task 11A 建立后一直保留到 Task 18 最后一轮“零变化”采样完成，期间不得重建、touch 或清理。每轮“测试资源零残留”指除该哨兵主文件以外的测试 DB、sidecar、包装材料、临时文件和 alias；哨兵自己的 sidecar 始终必须为零。Task 18 最终 evidence 固化最后一次不变结果后，才允许由该哨兵测试按精确 cutover 路径删除它，并证明删除没有访问 stable 包。
- SQLCipher 继续使用 4.17.0，AndroidX SQLite 2.6.2，Room 2.6.1。`Logger.setTarget(NoopTarget())` 必须先于 SQLCipher 类初始化、native load、factory 创建和开库；不得启用 `cipher_log`/`cipher_profile`。
- 日志只能使用 `SafeDiagnosticLogger` 的固定枚举和随机 diagnosticId。HTTP body/header、Throwable、Token、验证码、密钥、用户标识、数据库路径和业务值不得进入日志。

### 1.4 正常路径与测试路径

- Task 11A～14：正常冷启动只显示静态安全维护页；零 Room/SQLite/SQLCipher 开库、零 refresh、零业务请求、业务 UI 不可达。
- Task 15～17：正常冷启动进入认证根状态；只有服务端认证成功且 userId 匹配时打开唯一用户库，业务入口仍显示“账本组件准备中”，零 CRUD/Outbox/Push/Pull/Category 获取。
- Task 18：只有全部最终门禁通过，认证根才开放当前用户 `personal` 账本；Category 获取只在认证 userId 与 active database userId 一致后发生；仍不实现 Push/Pull。
- JVM 测试只能用 fake、内存对象和 MockWebServer；instrumentation 只用 cutover 沙箱、测试前缀资源和 Fake/loopback。不得连接真实 SMTP、真实业务服务、Docker、PostgreSQL 或 Redis。

## 2. 每个 Task 必须执行的共同门禁

以下命令是未来实施命令，本计划创建轮不得执行。每个 Task 的命令段会明确引用它们。

### 2.1 开始门禁

```powershell
$cutoverRoot = 'D:\project\AndroidProject\account_book_android_cutover'
$stableRoot = 'D:\project\AndroidProject\account_book_migration'
$stableSha = 'd84fcb673aad75e2dee31aeda13bf140eb653711'
$cutoverBranch = 'feature/android-auth-cutover'
$stableBranch = 'feature/android-auth'
$cutoverPackage = 'com.example.account_book.cutover'
$stablePackage = 'com.example.account_book'
$planPath = 'docs/superpowers/plans/2026-08-01-android-auth-cutover-implementation-plan.md'
Set-Location -LiteralPath $cutoverRoot
if ((git branch --show-current).Trim() -ne $cutoverBranch) { throw 'CUTOVER_BRANCH_MISMATCH' }
if (@(git status --short --untracked-files=all).Count -ne 0) { throw 'CUTOVER_WORKTREE_DIRTY' }
if ((git -C $stableRoot branch --show-current).Trim() -ne $stableBranch) { throw 'STABLE_BRANCH_MISMATCH' }
if ((git -C $stableRoot rev-parse HEAD).Trim() -ne $stableSha) { throw 'STABLE_HEAD_MOVED' }
if ((git -C $stableRoot rev-parse refs/heads/feature/android-auth).Trim() -ne $stableSha) { throw 'STABLE_REF_MOVED' }
if (@(git -C $stableRoot status --short --untracked-files=all).Count -ne 0) { throw 'STABLE_WORKTREE_DIRTY' }
if ($cutoverPackage -eq $stablePackage) { throw 'PACKAGE_ISOLATION_MISSING' }
```

Task 11A 再解析 `IMPLEMENTATION_BASE_SHA`；Task 11～18 用前序 evidence 路径解析前序提交，例如：

```powershell
$previousEvidence = 'docs/android-auth/evidence/task-11a-debug-identity-and-maintenance-entry.md'
$expectedTaskBase = (git log -1 --format=%H -- $previousEvidence).Trim()
if ($expectedTaskBase -notmatch '^[0-9a-f]{40}$') { throw 'PREVIOUS_TASK_SHA_UNRESOLVED' }
if ((git rev-parse HEAD).Trim() -ne $expectedTaskBase) { throw 'TASK_BASE_SHA_MISMATCH' }
"TASK_BASE_SHA=$expectedTaskBase"
```

### 2.2 构建产物身份门禁

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat :app:processDebugMainManifest :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
if ($LASTEXITCODE -ne 0) { throw 'ANDROID_BUILD_FAILED' }
$properties = ConvertFrom-StringData (Get-Content -Raw -LiteralPath 'local.properties')
$sdkDir = $properties['sdk.dir'].Replace('\\:', ':').Replace('\\\\', '\')
$aapt2 = Get-ChildItem -LiteralPath (Join-Path $sdkDir 'build-tools') -Directory |
    Sort-Object Name -Descending |
    ForEach-Object { Join-Path $_.FullName 'aapt2.exe' } |
    Where-Object { Test-Path -LiteralPath $_ } |
    Select-Object -First 1
if (-not $aapt2) { throw 'AAPT2_NOT_AVAILABLE' }
$debugApk = (Resolve-Path -LiteralPath 'app/build/outputs/apk/debug/app-debug.apk').Path
$badging = & $aapt2 dump badging $debugApk
$actualPackage = [regex]::Match(($badging -join "`n"), "package: name='([^']+)'").Groups[1].Value
$actualLabel = [regex]::Match(($badging -join "`n"), "application-label:'([^']+)'").Groups[1].Value
if ($actualPackage -ne 'com.example.account_book.cutover') { throw 'CUTOVER_APK_IDENTITY_MISMATCH' }
if ($actualLabel -ne 'Account Book Cutover') { throw 'CUTOVER_LABEL_MISMATCH' }
$releaseApk = Get-ChildItem -LiteralPath 'app/build/outputs/apk/release' -Filter '*.apk' | Select-Object -First 1
$releaseBadging = & $aapt2 dump badging $releaseApk.FullName
$releasePackage = [regex]::Match(($releaseBadging -join "`n"), "package: name='([^']+)'").Groups[1].Value
if ($releasePackage -ne 'com.example.account_book') { throw 'RELEASE_IDENTITY_CHANGED' }
```

`ManifestSecurityPolicyTest` 还必须独立解析 merged Debug Manifest、Debug APK 和 Release APK；仅扫描 `build.gradle.kts` 字符串不构成证明。

### 2.3 设备安全启动与 instrumentation 门禁

```powershell
$serial = $env:CUTOVER_ADB_SERIAL
if ([string]::IsNullOrWhiteSpace($serial)) { throw 'CUTOVER_ADB_SERIAL_REQUIRED' }
$cutoverPackage = 'com.example.account_book.cutover'
$stablePackage = 'com.example.account_book'
$testPackage = 'com.example.account_book.cutover.test'
if ($cutoverPackage -eq $stablePackage) { throw 'PACKAGE_ISOLATION_MISSING' }
$installedPackagesBefore = @(
    & adb -s $serial shell pm list packages
) | ForEach-Object { $_.Trim() }
if ($installedPackagesBefore -notcontains "package:$stablePackage") {
    throw 'STABLE_PACKAGE_MISSING_BEFORE_CUTOVER_INSTALL'
}
$stableBefore = @(
    (& adb -s $serial shell pm path $stablePackage) -join "`n"
    (& adb -s $serial shell dumpsys package $stablePackage | Select-String 'versionName=|firstInstallTime=|lastUpdateTime=|dataDir=') -join "`n"
) -join "`n"
$debugApk = (Resolve-Path -LiteralPath 'app/build/outputs/apk/debug/app-debug.apk').Path
$testApk = (Resolve-Path -LiteralPath 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk').Path
$debugBadging = & $aapt2 dump badging $debugApk
if ([regex]::Match(($debugBadging -join "`n"), "package: name='([^']+)'").Groups[1].Value -ne $cutoverPackage) { throw 'REFUSE_INSTALL_WRONG_PACKAGE' }
$testManifest = & $aapt2 dump xmltree $testApk --file AndroidManifest.xml
$testManifestText = $testManifest -join "`n"
if ($testManifestText -notmatch 'android:targetPackage[^\r\n]*="com\.example\.account_book\.cutover"') { throw 'INSTRUMENTATION_TARGET_UNPROVEN' }
if ($testManifestText -notmatch 'package[^\r\n]*="com\.example\.account_book\.cutover\.test"') { throw 'INSTRUMENTATION_APK_IDENTITY_UNPROVEN' }
& adb -s $serial install -r $debugApk
if ($LASTEXITCODE -ne 0) { throw 'CUTOVER_INSTALL_FAILED' }
& adb -s $serial install -r -t $testApk
if ($LASTEXITCODE -ne 0) { throw 'CUTOVER_TEST_INSTALL_FAILED' }
$installedPackages = @(
    & adb -s $serial shell pm list packages
) | ForEach-Object { $_.Trim() }
if ($installedPackages -notcontains "package:$stablePackage") {
    throw 'STABLE_PACKAGE_MISSING'
}
if ($installedPackages -notcontains "package:$cutoverPackage") {
    throw 'CUTOVER_PACKAGE_MISSING'
}
$instrumentation = (& adb -s $serial shell pm list instrumentation) -join "`n"
if ($instrumentation -notmatch "instrumentation:$([regex]::Escape($testPackage))/androidx\.test\.runner\.AndroidJUnitRunner \(target=$([regex]::Escape($cutoverPackage))\)") { throw 'INSTRUMENTATION_TARGET_MISMATCH' }
& adb -s $serial shell am start -W -n "$cutoverPackage/com.example.account_book.MainActivity"
if ($LASTEXITCODE -ne 0) { throw 'CUTOVER_START_FAILED' }
& adb -s $serial shell am instrument -w "$testPackage/androidx.test.runner.AndroidJUnitRunner"
if ($LASTEXITCODE -ne 0) { throw 'CUTOVER_INSTRUMENTATION_FAILED' }
$stableAfter = @(
    (& adb -s $serial shell pm path $stablePackage) -join "`n"
    (& adb -s $serial shell dumpsys package $stablePackage | Select-String 'versionName=|firstInstallTime=|lastUpdateTime=|dataDir=') -join "`n"
) -join "`n"
if ($stableAfter -ne $stableBefore) { throw 'STABLE_PACKAGE_METADATA_CHANGED' }
```

首次安装前的包检查只允许 `pm list packages`、`pm path`、`dumpsys package` 等只读包元数据查询，不授权启动、force-stop、覆盖、卸载、清除、run-as、instrumentation 或访问 stable 数据目录。Cutover 首次安装仍只能在 APK `applicationId` 已验证为 `com.example.account_book.cutover`、旧入口已切断且全部无安装静态门禁通过后发生。Task 11～18 后续重复执行该共同门禁时，必须以 `$installedPackages` 的逐行完整字符串精确匹配证明 stable 与 cutover 两个完整包名均存在。该命令块不包含也不授权任何 stable ADB 写操作。若 APK、instrumentation target、serial 或包身份无法证明，必须在 install/start/instrumentation 前停止。每个 Task 至少运行一轮；Task 18 连续运行两轮，第二轮开始前先由测试证明上一轮 cutover 测试资源零残留。

### 2.4 提交门禁

每个 Task 将 `$allowedPaths` 设置为该节列出的“已有修改/计划新增/计划删除/evidence/PROGRESS”精确路径，然后执行：

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover'
git diff --check
if ($LASTEXITCODE -ne 0) { throw 'DIFF_CHECK_FAILED' }
$changed = @(
    git diff --name-only
    git ls-files --others --exclude-standard
) | Where-Object { $_ } | Sort-Object -Unique
$outside = @($changed | Where-Object { $_ -notin $allowedPaths })
if ($outside.Count -ne 0) { throw "SCOPE_VIOLATION: $($outside -join ', ')" }
$forbiddenTracked = @(git ls-files | Where-Object { $_ -match '(^|/)(\.idea|\.gradle|build)(/|$)|(^|/)(local\.properties|\.env)$|\.apk$|\.db($|-)|-wal$|-shm$|-journal$' })
if ($forbiddenTracked.Count -ne 0) { throw "FORBIDDEN_ARTIFACT_TRACKED: $($forbiddenTracked -join ', ')" }
$secretPatterns = 'Bearer [A-Za-z0-9._-]+|refreshToken\s*[:=]\s*"[^"$]+"|password\s*[:=]\s*"[^"$]+"|BEGIN (RSA |EC )?PRIVATE KEY|api[_-]?key\s*[:=]\s*"[^"$]+"'
$secretHits = @(rg -n -i --glob '!docs/android-auth/evidence/**' --glob '!docs/superpowers/**' $secretPatterns $changed 2>$null)
if ($secretHits.Count -ne 0) { throw 'POTENTIAL_SECRET_IN_CHANGED_FILES' }
git diff --stat
git diff -- $allowedPaths
```

审阅 diff 后，只 `git add --` 精确批准路径，核对 `git diff --cached --name-only` 与 `$allowedPaths` 的实际改动子集，再使用该 Task 固定消息提交。提交后要求 cutover/stable 两个工作区干净、stable SHA/引用未变，并用 evidence 文件解析新提交 SHA。禁止 push、merge 或 amend。

## 3. Task 11A：Debug 应用身份隔离与安全维护入口

### 前置、目标与非目标

- 精确前置：`IMPLEMENTATION_BASE_SHA`，并依赖已完成 Task 08～10 的安全存储、日志、SQLCipher 验证；开始时按 2.1 解析计划提交并要求 `HEAD` 严格相等。
- 目标：先建立不会覆盖 stable App 的 Debug 身份，再切断 `MainActivity` 的旧 DB、旧全局 Repository、旧业务 NavHost 入口，交付零持久化、零业务网络的静态维护页。
- 非目标：不定义新 Room schema，不创建 UserDatabaseManager，不接认证/业务 API，不实现 Task 11，不读取或迁移任何旧数据。

### 精确文件范围

- 已有修改：
  - `android/app/build.gradle.kts`
  - `android/app/src/main/java/com/example/account_book/MainActivity.kt`
  - `android/app/src/test/java/com/example/account_book/security/ManifestSecurityPolicyTest.kt`
- 计划新增：
  - `android/app/src/debug/res/values/strings.xml`
  - `android/app/src/main/java/com/example/account_book/ui/maintenance/MaintenanceScreen.kt`
  - `android/app/src/test/java/com/example/account_book/cutover/CutoverEntrypointIsolationTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/cutover/CutoverMaintenanceEntryInstrumentedTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/cutover/LegacyDatabaseSentinelInstrumentedTest.kt`
  - `docs/android-auth/evidence/task-11a-debug-identity-and-maintenance-entry.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无。

### 固定实施顺序、红灯与最小实现

1. 执行 2.1，证明 cutover/stable Git 门禁；此时禁止任何 ADB 写操作。
2. 第一个 Android 变更只能是在 `debug` build type 增加 `applicationIdSuffix = ".cutover"`，并新增 debug resource overlay，把 `app_name` 固定为 `Account Book Cutover`。不得修改 namespace、Release `applicationId` 或 main/release 可见名称。
3. 只运行不安装的 `:app:processDebugMainManifest`/`assembleDebug`，扩展 `ManifestSecurityPolicyTest` 并用 merged manifest 与 APK 实际解析证明 Debug ID 为 cutover、Release ID 与 namespace 仍为 stable。身份不符立即停止。
4. 新增入口静态红灯和 instrumentation 测试，但此时不安装：红灯必须证明当前 `MainActivity.onCreate` 仍出现 `AppDatabase.getDatabase`、旧 Repository 初始化或直接 `AccountBookApp` 入口。随后删除 `onCreate` 的旧构造/初始化/导航，只渲染无副作用的 `MaintenanceScreen`；旧 composable 可暂留为不可达编译遗留。
5. 运行 JVM/静态/Manifest 检查：生产入口不得引用 `AppDatabase.getDatabase`，不得初始化旧 Repository，不得从维护页导航到业务 UI；正常路径不得开库或构造业务请求。
6. 再执行 2.2，解析最终 Debug APK 身份与可见名称；任一断言失败都在安装前停止。
7. 只有 1～6 全绿，且只读包元数据查询以完整包名精确证明 stable 包 `com.example.account_book` 已存在后，才允许第一次安装 Debug cutover APK；stable 包不存在时立即停止，禁止由本 Task 安装 stable 包；禁止安装 Release。
8. 按 2.3 明确安装/启动 cutover 包，使用逐行完整字符串精确匹配核对 stable/cutover 同时存在，并核对 instrumentation target。`LegacyDatabaseSentinelInstrumentedTest` 只能在 cutover 沙箱创建受控 `account_book_db` 字节哨兵，记录 SHA-256/长度/mtime/无 sidecar，冷启动维护页后证明零变化；该哨兵作为跨 Task 唯一持久测试例外保留到 Task 18 最后一次不变采样，绝不访问 stable 沙箱。

### 命令、路径区分与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.cutover.CutoverEntrypointIsolationTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.security.ManifestSecurityPolicyTest'
.\gradlew.bat testDebugUnitTest
```

- 红灯先因旧入口可达失败，绿灯后全 JVM 回归通过；随后执行 2.2 和 2.3。除跨 Task 哨兵外，Task 11A 创建的测试资源必须在当轮结束前精确清理并证明零残留。
- 正常路径：只显示维护页，零 DB、零 refresh、零业务 HTTP。测试路径：只有 cutover instrumentation 拥有的哨兵和测试前缀资源。
- 安全启动必须断言前台 Activity package 为 `com.example.account_book.cutover`、APK label 为 `Account Book Cutover`，且维护页不存在底栏、账目、AI、共享或添加账本入口。
- 停止条件：错误包名、stable metadata 变化、旧入口仍可达、任何 DB open/HTTP、哨兵变化或 sidecar、资源归属不明、日志泄漏。
- 通过后更新 evidence/PROGRESS，执行 2.4，提交消息固定为 `refactor: isolate cutover debug maintenance entry`。提交后解析该 evidence 的提交 SHA 作为 Task 11 的唯一前置提交。

## 4. Task 11：新每用户加密 Room Schema

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-11a-debug-identity-and-maintenance-entry.md` 的 40 位结果；依赖 Task 11A、08～10。
- 目标：在与旧类型静态隔离的 `data/user` 包建立 version 1、六表、每用户 SQLCipher Room schema；它是全新数据库，不是旧库 migration。
- 非目标：不提供生产开库入口，不绑定认证，不改旧 Entity/DAO/Repository，不从维护页访问新库，不实现 Push/Pull。

### 精确文件范围

- 已有修改：`android/app/build.gradle.kts`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/data/user/UserDatabase.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/UserDatabaseSchema.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/UserSyncState.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/BookEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/CategoryEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/TransactionEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/BudgetEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/SyncOperationEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/ConflictEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/BookDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/CategoryDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/TransactionDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/BudgetDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/SyncOperationDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/ConflictDao.kt`
  - `android/app/src/test/java/com/example/account_book/data/user/UserDatabaseSchemaContractTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/data/user/UserDatabaseSchemaInstrumentedTest.kt`
  - `android/app/schemas/com.example.account_book.data.user.UserDatabase/1.json`
  - `docs/android-auth/evidence/task-11-per-user-room-schema.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无。

### 红灯与最小实现

- 先写失败测试固定六表：`books`、`categories`、`transactions`、`budgets`、`sync_operations`、`conflicts`；所有业务/Outbox 行携带 `bookKey`，当前只种 `personal`，共享仅保留字段。
- `categories.code` 唯一，含 `isActive`、`lastSeenInCatalogAt`；`books` 含最后完整成功目录校验元数据。Transaction/Budget/Outbox/历史引用使用非级联外键，目录消失不能物理删除被引用 Category。
- Transaction 使用 UUID `localId`、nullable 独立 `remoteId`、`clientTransactionId`、`amountCents: Long`、稳定 `categoryCode`、serverVersion、lastMutationId、syncState。Budget 用 `bookKey + categoryCode` 唯一键及 `limitCents/spentCents: Long`。
- Outbox 固定不可复用单调 `sequence`、operationId、entity/local/remote 标识、bookKey、operationType、mutationId、expectedVersion、规范化目标、attempt/status/safeError、DELETE 创建时的曾同步成功和 remoteId 证据。Schema 不含任何认证秘密。
- instrumentation 只创建 `account_book_test_task11_*.db` 和 `account_book_test_` alias，证明文件头非明文、正确密钥重开、错误密钥/损坏不覆盖原密文、约束/索引/外键/sequence、Room schema JSON 可重复；故障后清理精确测试资源。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.data.user.UserDatabaseSchemaContractTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- 红灯先因 schema 不存在失败；绿灯后执行 2.2、2.3。正常维护页必须仍零开库；测试路径只能开测试前缀 DB。
- 每轮前后运行旧库哨兵测试，证明 SHA-256/长度/mtime 零变化且无 sidecar；证明测试 DB、sidecar、包装材料、临时文件和 alias 零残留。
- 停止条件：任何旧库 open、destructive fallback、String passphrase、schema 金额 Float/Double、认证秘密入表、错误密钥覆盖文件、正常启动开库、stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: define cutover per-user room schema`。

## 5. Task 12：UserDatabaseManager 与旧运行时入口退役

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-11-per-user-room-schema.md`；依赖 Task 09、11。
- 目标：实现安全派生文件名、包装数据库密钥、最多一个 active handle、关闭/销毁顺序、精确测试清理和旧库只检测；删除旧生产构建器与 Android 旧 migration/destructive fallback。
- 非目标：不创建认证状态机、不开放业务 UI、不迁移或删除旧库、不保留两个用户句柄、不实现账号快捷切换。

### 精确文件范围

- 已有修改：
  - `android/app/src/main/java/com/example/account_book/security/SecurityAliases.kt`
  - `android/app/src/main/java/com/example/account_book/security/SafeDiagnosticLogger.kt`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/security/DatabaseKeyStore.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/UserDatabaseFiles.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/UserDatabaseHandle.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/UserDatabaseManager.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/LegacyDatabaseDetector.kt`
  - `android/app/src/test/java/com/example/account_book/data/user/UserDatabaseFilesTest.kt`
  - `android/app/src/test/java/com/example/account_book/data/user/UserDatabaseManagerTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/data/user/UserDatabaseLifecycleInstrumentedTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/data/user/LegacyDatabaseIsolationInstrumentedTest.kt`
  - `docs/android-auth/evidence/task-12-user-database-manager.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：`android/app/src/main/java/com/example/account_book/data/local/AppDatabase.kt`

### 红灯与最小实现

- 先写失败测试：文件名由安装盐+规范 userId 安全派生且不暴露 userId/email；Manager 同时最多一个 handle；A→B 必须阻止新 A 引用、关闭 A、清零应用持有的 factory key 副本、销毁句柄后才开 B；旧 DAO/Repository 无数据库实例。
- `DatabaseKeyStore` 使用 `EncryptionPurpose.DATABASE_KEY` 包装随机二进制密钥，明文只用 ByteArray；保存/解包失败安全关闭，不创建替代同名数据库。Manager 验证 userId、alias purpose、文件归属和 active handle。
- `LegacyDatabaseDetector` 只能调用文件存在性 API返回 Boolean，不读内容、不取得句柄。生产树删除旧 `AppDatabase`、`MIGRATION_1_2`、`fallbackToDestructiveMigration()` 和旧 singleton 构建能力；后端 Flyway V1～V5 零变化。
- 精确清除 API 此阶段只供 instrumentation 测试，必须同时验证 cutover UID、测试前缀和解析后的允许根；只删指定测试 DB/sidecar/wrapped key/temp/alias。生产“清除此账号本机数据”尚不接 UI。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.data.user.UserDatabaseFilesTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.data.user.UserDatabaseManagerTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- 红灯先因 Manager/文件策略不存在和旧 builder 仍在失败；绿灯后执行 2.2、2.3。正常维护页仍不得取得 Manager handle；instrumentation 才能操作测试前缀数据库。
- 运行旧库哨兵前后不变、A/B 测试最多一个 handle、stale DAO/Repository 失败关闭、错误 key/损坏保留文件、测试资源零残留。
- 静态检查生产树无 `AppDatabase.getDatabase`、旧 migration、`fallbackToDestructiveMigration()`；`account_book_db` 只在 detector/测试中出现。
- 停止条件：路径/alias/UID 归属不明、跨用户句柄并存、stale 引用可用、旧库内容访问、错误密钥覆盖、后端/Flyway diff、stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: manage one cutover user database at a time`。

## 6. Task 13：受控网络客户端与认证 API 边界

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-12-user-database-manager.md`；依赖 Task 05～06、08、10、12 及已验证后端契约。
- 目标：建立职责隔离的 public-auth、authorized、refresh 三个独立 OkHttp client，以及 `PublicAuthApi`、`ProtectedAuthApi`、`BusinessApi`、`RefreshApi` 的严格 origin/redirect/Authorization 边界和精确 DTO/错误/金额 wire 转换。
- 非目标：不实现 refresh single-flight、`Authenticator`、认证状态机、启动联网、真实服务调用、业务 UI、Token 持久化或后端修改。

### 精确文件范围

- 已有修改：`android/app/src/main/java/com/example/account_book/network/ApprovedOriginPolicy.kt`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/network/api/AuthApi.kt`
  - `android/app/src/main/java/com/example/account_book/network/api/BusinessApi.kt`
  - `android/app/src/main/java/com/example/account_book/network/api/RefreshApi.kt`
  - `android/app/src/main/java/com/example/account_book/network/client/ApiClientFactory.kt`
  - `android/app/src/main/java/com/example/account_book/network/client/ApprovedOriginInterceptor.kt`
  - `android/app/src/main/java/com/example/account_book/network/model/v5/AuthDtos.kt`
  - `android/app/src/main/java/com/example/account_book/network/model/v5/BusinessDtos.kt`
  - `android/app/src/main/java/com/example/account_book/network/model/v5/ApiErrorDto.kt`
  - `android/app/src/main/java/com/example/account_book/network/model/v5/MoneyWireAdapter.kt`
  - `android/app/src/test/java/com/example/account_book/network/ApiSeparationTest.kt`
  - `android/app/src/test/java/com/example/account_book/network/ApprovedOriginInterceptorTest.kt`
  - `android/app/src/test/java/com/example/account_book/network/BusinessContractMockWebServerTest.kt`
  - `docs/android-auth/evidence/task-13-controlled-api-clients.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无；旧 `ApiService`/`RetrofitClient`/`NetworkTransaction` 仅为不可达旧 UI 编译遗留，Task 18 统一删除，禁止桥接或双发。
- 为保持上述精确文件范围，`PublicAuthApi` 与 `ProtectedAuthApi` 同时定义在计划中的 `AuthApi.kt`，不得为拆分接口新增第四个 API 文件。

### 认证端点、client 与真实响应契约

11 个认证端点按以下边界固定；方法、路径、状态码和响应体以当前后端 `AuthController`、`SecurityConfig`、`AuthRequests` 与 `AuthResponses` 的可验证契约为准，不猜测字段：

| 边界 | Retrofit API | 方法与路径 | 成功状态与响应体 |
| --- | --- | --- | --- |
| 公开 Auth；绝不添加 Bearer | `PublicAuthApi` | `POST /api/auth/register` | `201` + `UserResponse` |
| 公开 Auth；绝不添加 Bearer | `PublicAuthApi` | `POST /api/auth/verify-email` | `200` + `AuthTokenResponse` |
| 公开 Auth；绝不添加 Bearer | `PublicAuthApi` | `POST /api/auth/resend-verification` | `202` + `GenericAcceptedResponse` |
| 公开 Auth；绝不添加 Bearer | `PublicAuthApi` | `POST /api/auth/login` | `200` + `AuthTokenResponse` |
| 公开 Auth；绝不添加 Bearer | `PublicAuthApi` | `POST /api/auth/forgot-password` | `202` + `GenericAcceptedResponse` |
| 公开 Auth；绝不添加 Bearer | `PublicAuthApi` | `POST /api/auth/reset-password` | `204`，无响应体 |
| 受保护 Auth；只走 authorized client | `ProtectedAuthApi` | `GET /api/auth/me` | `200` + `UserResponse` |
| 受保护 Auth；只走 authorized client | `ProtectedAuthApi` | `POST /api/auth/logout` | `204`，无响应体 |
| 受保护 Auth；只走 authorized client | `ProtectedAuthApi` | `POST /api/auth/logout-all` | `204`，无响应体 |
| 受保护 Auth；只走 authorized client | `ProtectedAuthApi` | `POST /api/auth/change-password` | `200` + `AuthTokenResponse` |
| 独立 Refresh；绝不添加 Bearer | `RefreshApi` | `POST /api/auth/refresh` | `200` + `AuthTokenResponse` |

- public-auth client 只承载 `PublicAuthApi`；authorized client 同时承载 `ProtectedAuthApi` 与 `BusinessApi`；refresh client 只承载 `RefreshApi`。三个 client 必须是独立 OkHttp Client，不共享会改变上述职责的认证拦截器。
- refresh client 不安装 `Authenticator`，refresh 请求不进入普通自动重试链；Task 14 才实现 refresh single-flight 和认证恢复。

### 红灯与最小实现

- MockWebServer 红灯固定上表 11 个真实认证端点、状态码、响应体及 DTO；Business 固定 `/api/transactions`、`/api/budgets`、`GET /api/categories`，Category 只消费 `code/name/type/icon`，不得伪造 owner/userId/isSystem。
- public-auth 和 refresh client 绝不添加 Bearer；authorized client 只从进程内 Access Token 来源构造 Bearer。任何 client 发现调用方预置 `Authorization` 都必须在发网前拒绝，而不是原样发送、覆盖后发送或静默移除后继续。
- authorized client 的 `ProtectedAuthApi` 和 `BusinessApi` 请求只有在实际请求 URL 的 scheme、host、effective port 与明确批准 origin 完全相等时才能附加 Authorization；任一维度不匹配都在发网前安全失败。接口不得暴露任意 `@Url` 或手工 Authorization Header 参数，不允许调用方绕过 origin 检查；没有进程内 Access Token 时，受保护 Auth 和 Business 请求都必须在发网前安全失败。
- 三个 client 均设置 `followRedirects(false)` 和 `followSslRedirects(false)`；所有 3xx 都作为受控非成功响应处理。Token 安全不得依赖 OkHttp 默认的跨主机 Header 移除行为，也不得跟随跨 host、跨 scheme 或 effective port 变化的 redirect。
- Release 的“任意 HTTPS”不等于“已批准 origin”；必须由明确配置的 HTTPS allowlist 按 scheme、host、effective port 精确批准。本计划当前没有已批准的最终生产域名，因此 Release 必须 fail closed，不得发明域名或配置可能被误用于生产的占位地址；自动测试只能使用测试作用域的 `.invalid` HTTPS origin。
- Debug HTTP 仍只允许既有 `http://10.0.2.2:8080/`、`http://localhost:8080/`、`http://127.0.0.1:8080/`、`http://[::1]:8080/` 四个精确 loopback origin，不扩展到 LAN、wildcard、其他端口或任意 HTTP。
- 金额 wire 只用 BigDecimal/规范十进制字符串/严格 adapter；Long 分值与两位十进制确定性往返，禁止 Float/Double。错误解析固定 `ApiErrorResponse` 形状及 400/401/403/404/409/429/5xx 分类，未知/截断 body 安全失败。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.ApiSeparationTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.ApprovedOriginInterceptorTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.BusinessContractMockWebServerTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- 红灯先因单全局 client、旧 Double DTO、无认证 API 失败；绿灯后执行 2.2、2.3。
- 正常维护页不得构造请求；测试只用进程内 MockWebServer/批准 loopback，不接 Docker/真实服务。旧库哨兵和测试资源门禁保持。
- 停止条件：跨 origin Token、body/header 日志、refresh client 有递归 authenticator、金额二进制浮点、正常启动网络、真实服务流量、后端 diff、stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: split controlled cutover api clients`。

## 7. Task 14：Refresh single-flight 与认证恢复基础

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-13-controlled-api-clients.md`；依赖 Task 09、13。
- 目标：把 authorized 初始请求使用的认证身份与 access generation 原子绑定到请求；并发业务 401 只在同一 canonical userId/generation 内合并为一次 refresh，每请求最多重放一次。新 Refresh Token 原子持久化成功且身份/generation 复核通过后，才一次发布内存 AccessSession，并定义安全 reauthentication 与受控临时失败结果。
- 非目标：不创建 UI 或认证状态页面，不打开 `UserDatabaseManager`，不创建 `AppContainer`，不实现 Task 15 状态机，不启动自动联网，不开放业务入口，不执行业务 CRUD/Outbox/Push/Pull，不修改后端，不持久化 Access Token。

### 精确文件范围

- 已有修改：
  - `android/app/src/main/java/com/example/account_book/security/CredentialStore.kt`
  - `android/app/src/main/java/com/example/account_book/network/client/ApiClientFactory.kt`
  - `android/app/src/main/java/com/example/account_book/network/client/ApprovedOriginInterceptor.kt`
  - `android/app/src/test/java/com/example/account_book/network/ApiSeparationTest.kt`
  - `android/app/src/test/java/com/example/account_book/network/ApprovedOriginInterceptorTest.kt`
  - `android/app/src/test/java/com/example/account_book/network/BusinessContractMockWebServerTest.kt`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/auth/AccessSession.kt`
  - `android/app/src/main/java/com/example/account_book/auth/TokenCoordinator.kt`
  - `android/app/src/main/java/com/example/account_book/auth/RefreshSingleFlight.kt`
  - `android/app/src/main/java/com/example/account_book/auth/ReauthenticationRequired.kt`
  - `android/app/src/main/java/com/example/account_book/network/client/BusinessAuthenticator.kt`
  - `android/app/src/test/java/com/example/account_book/auth/RefreshSingleFlightTest.kt`
  - `android/app/src/test/java/com/example/account_book/auth/RefreshAtomicPublicationTest.kt`
  - `android/app/src/test/java/com/example/account_book/network/BusinessAuthenticatorMockWebServerTest.kt`
  - `docs/android-auth/evidence/task-14-refresh-recovery.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无。
- `ApprovedOriginInterceptor.kt` 的范围扩展用于把一次原子认证快照同时绑定到 Authorization 和请求 tag。三个既有 Task 13 测试文件只允许适配 session-bound provider/API 并加强断言，不得删除、跳过、改名规避或弱化原三客户端、origin、redirect、金额与错误解析安全语义。

### 请求认证快照与内部 tag

- 每个 authorized 初始请求必须从 `TokenCoordinator` 原子取得一份不可变认证快照，至少包含 canonical userId、access generation 和 Access Token。同一份快照同时用于构造 Authorization Header 与写入请求内部 tag；禁止分别读取 userId、generation 和 Token，避免混合身份竞态。
- 请求 tag 使用自定义不可变 Kotlin 类型，内部只保存 canonical userId、generation 和 replay 次数。canonical userId 仅用于请求身份绑定；tag 不得保存 Access Token、Refresh Token、sessionId、数据库密钥或其他凭据。
- tag 只存在于内存请求生命周期，不持久化、不序列化、不发送到服务器。不得使用会自动泄漏字段的默认 data class `toString()`；必须提供固定脱敏 `toString()`，确保 canonical userId、Token 和其他凭据不进入字符串表示。
- tag、内部 userId 和 generation 不得进入日志、异常、诊断信息。测试必须证明 `tag.toString()`、日志和异常均不泄漏内部字段。

### AccessSession 与 generation

- `AccessSession` 只存在内存，至少记录 canonical userId、Access Token、access generation、sessionId 和服务端返回的必要过期信息；Access Token 永不持久化。
- 每次成功发布新 Access Token 时 generation 必须单调前进。身份切换不得继承旧用户 generation/tag；清除认证状态后不得再取得 Access Token。
- 不宣称 JVM `String` 可物理清零，但必须及时撤销所有应用可访问引用。不得让 Token 出现在 data class 默认 `toString()`、日志、异常、诊断信息或请求 tag 中；如使用 data class，必须覆盖安全字符串表示，或把秘密放入不参与输出的封装。

### CredentialStore 原子身份保护

- 在 `CredentialStore.kt` 内增加最小内部抽象，供生产实现与 JVM Fake 共用，不新增计划外文件。
- 读取 credential 时必须严格解析并验证 canonical owner；owner 已知时执行 owner 比较。
- compare-and-rotate 只有在当前 credential owner 与预期 canonical userId 相同，且当前旧 Refresh Token 与调用方提供的旧 Token 常量时间相等时，才允许写入新 Refresh Token。owner 或 Token 任一不匹配均不得写入。
- owner-scoped invalidation 只清除仍属于预期用户的 credential；若当前 credential 已切换为另一用户，不得清除、覆盖或损坏新用户 credential。
- 以上语义必须防止 A 的延迟 refresh 覆盖 B 的 credential，以及 A 的失败清理误删 B 的 credential。并发登录、退出或身份切换不得造成跨用户凭据污染。
- `RefreshCredential` 持有的 `ByteArray` 必须有明确销毁/清零生命周期；所有 defensive copy 使用后必须清零。Token 比较不得使用普通早退字符串比较。

### 401、A→B 与 replay 决策

- `BusinessAuthenticator` 收到 401 时，必须比较失败请求 tag 的 userId/generation 与 `TokenCoordinator` 当前不可变认证快照：
  1. 当前 userId 已变化：返回 `null`，不 refresh、不 replay；绝不能把 A 的 URL、query、body 或业务操作携带 B Token 重放。
  2. userId 相同但当前 generation 已前进：说明另一请求已成功刷新；使用当前新 Token 最多 replay 一次，不再次调用 refresh。
  3. userId 和 generation 均未变化：才允许加入该 identity/generation 对应的 single-flight refresh。
  4. 请求 tag 已标记 replay 一次：后续任何 401 均返回 `null`，不再次 refresh，不继续 replay。
- Authenticator 构造 follow-up 前必须自行重新检查 exact approved origin；不得假设 application interceptor 会在 OkHttp follow-up 上再次运行。
- A 请求延迟返回 401、期间切换到 B 时，A 请求必须零 refresh、零 replay，且 B Token 不得出现在 A 请求、日志或异常中。

### Refresh 成功发布顺序与不可信响应

- 成功路径固定为：
  1. 读取当前 credential 的 canonical owner 与旧 Refresh Token。
  2. 通过唯一独立 `RefreshApi` 发起一次 refresh。
  3. 完整读取并解析 200 响应。
  4. 显式校验：`tokenType` 精确为 `Bearer`；`user.id` 为 canonical UUID 且等于旧 credential owner；`accountStatus` 精确为 `ACTIVE`；Access/Refresh Token 非空、长度受限且不含空白或控制字符；新旧 Refresh Token 不相同；expiry 为正值；sessionId 合法。
  5. 通过 compare-and-rotate 原子保存新 Refresh Token。
  6. 再次确认当前身份/generation 未被另一用户或更新的会话替换。
  7. 只有前述步骤全部成功，才一次发布新的内存 `AccessSession`。
  8. `AccessSession` 发布完成后，才允许等待中的业务请求 replay。
- Retrofit/Gson DTO 一律视为不可信输入。即使 Kotlin 属性声明为非空，缺失字段、错误类型或 Gson 产生的运行时 null 也必须进入固定失败结果，不得通过 NPE、原始 Throwable 或提前发布泄漏。

### Refresh 失败与 429 语义

- refresh 401（含 `AUTH_REAUTHENTICATION_REQUIRED`）、未取得完整成功响应、200 body 缺失/截断/解析或字段校验失败、响应丢失、请求发送后连接中断/超时、userId 不匹配、compare-and-rotate 失败、`IO_FAILURE`、`PUBLISH_UNCERTAIN`、新 credential 保存结果无法证明，以及非 429 的异常或未批准状态，都必须清除可用 Access 状态并要求重新登录；不得回退或复用旧 Refresh Token。
- 失败清理必须调用 owner-scoped invalidation：若当前 credential 仍属于原用户则清除；若已切换为另一用户则保留新用户 credential。A 的失败不得删除 B 的凭据。
- 对后端已证明在轮换事务前拒绝的 429：不 replay 原业务请求，清除不可用的内存 Access 状态，可以保留仍匹配原 owner 的旧 Refresh credential，并返回受控临时失败；不得自动无限重试。`Retry-After` 只使用 Task 13 已验证的受控非负整数值。

### single-flight 生命周期

- single-flight key 至少包含 canonical userId 与 access generation。50 个同身份同 generation 的并发 401 必须恰好产生一次 refresh；每个业务请求最多两次网络发送（初始一次、replay 一次）。
- 使用 Mutex + 共享 Deferred/等价结构区分 leader/waiter。首个调用者取消不得取消其他等待者共享的 refresh；不使用 `GlobalScope`。
- refresh 工作使用调用方注入、可销毁的 `CoroutineScope`/`SupervisorJob` 或等价生命周期。flight 完成后按对象身份安全移除，不得误删后来为相同 key 建立的新 flight。
- scope 销毁时，仍在进行且结果无法证明的 refresh 按重新登录规则处理。并发测试使用 barrier/latch 与有界 timeout，禁止固定 sleep。

### ApiClientFactory 构造边界

- Task 14 必须保持恰好三个 OkHttpClient：public-auth、authorized、refresh；不得为绕过构造依赖重复创建第二套 public 或 refresh client。
- 允许在 `ApiClientFactory.kt` 内采用两阶段构造：先创建唯一 public-auth 与独立 refresh client/API，再创建 `TokenCoordinator`/`BusinessAuthenticator`，最后创建唯一 authorized client/API。
- public-auth 与 refresh 始终使用 `Authenticator.NONE`；`BusinessAuthenticator` 只安装在 authorized client。正常构造不得发起网络，不创建全局 singleton，不把 CredentialStore 或 Token 保存到 Retrofit DTO 之外的新持久化位置。

### 红灯、测试与最小实现

- 先以计划测试建立红灯，至少证明：
  - A 的请求延迟 401、期间切换为 B：A 零 replay，B Token 不进入 A 请求。
  - A refresh 完成前 credential 已切换为 B：A 不覆盖、不清除 B credential。
  - 同用户新 generation 已发布后收到旧 generation 401：直接使用新 Token replay 一次，不再次 refresh；两个并发波次含迟到旧 401 时总 refresh 仍为 1。
  - compare-and-rotate owner/token mismatch 不写入；owner-scoped invalidation 不删除其他用户 credential。
  - 50 并发请求只产生一次 refresh，且每个业务请求最多初始一次、replay 一次；replay 后第二个 401 不 refresh、不 replay。
  - waiter 取消不取消共享 refresh；refresh 401 不递归。
  - 200 缺字段、runtime null、错误 userId、非 `ACTIVE`、新旧 Refresh 相同、非法 Token、无效 expiry 均不发布。
  - 响应丢失、保存失败与 `PUBLISH_UNCERTAIN` 后旧 Token 不再使用；429 保留仍匹配 owner 的 Refresh credential，但不 replay。
  - 请求 tag 内部保存 canonical userId，但 `tag.toString()`、日志、异常与诊断信息不包含 userId、Access Token、Refresh Token、sessionId 或其他凭据。
  - 原 Task 13 三客户端、origin、redirect、金额和错误解析测试继续全部通过。
- 使用最小实现满足上述红灯，不实现 Task 15 状态机、启动联网、真实服务调用或业务入口。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.auth.RefreshSingleFlightTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.auth.RefreshAtomicPublicationTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.BusinessAuthenticatorMockWebServerTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.ApiSeparationTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.ApprovedOriginInterceptorTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.BusinessContractMockWebServerTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- 红灯先出现混合身份快照、跨用户 replay、多 refresh、递归、旧 credential 覆盖/误删或提前 Access 发布；绿灯后将 barrier/latch 并发测试重复运行至少 20 次，再执行 2.2、2.3。
- 正常维护页零 refresh/业务请求；测试只用 Fake CredentialStore/MockWebServer 和测试前缀材料。旧库哨兵不变，测试资源中的 alias/temp/包装材料零残留。
- 停止条件：非原子身份读取、A 请求携带 B Token replay、无限重试、超过一次 replay、旧 Token 复用、落盘前发布、userId 不符仍发布、owner/token mismatch 仍写入、A 失败清除 B credential、tag/日志/异常泄漏身份或凭据、正常路径网络、真实服务流量、计划外文件或 stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: coordinate cutover token refresh recovery`。

## 8. Task 15：认证状态机与安全用户库打开

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-14-refresh-recovery.md`；依赖 Task 12、14。
- 目标：建立进程 `AppContainer`、串行认证状态机和当前 `UserSessionComponent`；只有服务端重新认证且 userId 与 credential/database owner 一致后才开唯一用户库。
- 非目标：不交付完整表单、不执行业务 CRUD/Outbox/Push/Pull/Category 获取、不开放旧业务 NavHost。

### 精确文件范围

- 已有修改：
  - `android/app/src/main/java/com/example/account_book/AccountBookApplication.kt`
  - `android/app/src/main/java/com/example/account_book/MainActivity.kt`
  - `android/app/src/main/java/com/example/account_book/ui/maintenance/MaintenanceScreen.kt`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/di/AppContainer.kt`
  - `android/app/src/main/java/com/example/account_book/di/UserSessionComponent.kt`
  - `android/app/src/main/java/com/example/account_book/auth/AuthState.kt`
  - `android/app/src/main/java/com/example/account_book/auth/AuthCoordinator.kt`
  - `android/app/src/main/java/com/example/account_book/auth/BootstrapCoordinator.kt`
  - `android/app/src/main/java/com/example/account_book/auth/ConnectivityObserver.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/AuthStateRoot.kt`
  - `android/app/src/test/java/com/example/account_book/auth/AuthCoordinatorTest.kt`
  - `android/app/src/test/java/com/example/account_book/auth/BootstrapCoordinatorTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/auth/AuthDatabaseGateInstrumentedTest.kt`
  - `docs/android-auth/evidence/task-15-auth-state-database-gate.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无。

### 红灯与最小实现

- 红灯固定状态：`SignedOut`、`Registering`、`AwaitingEmailVerification`、`RestoringSession`、`LockedOffline`、`Authenticated`、`FatalLocalDataError`；非法/并发转换串行拒绝。
- 无凭据→SignedOut；有旧 refresh 且联网→RestoringSession，经真实契约 refresh 成功并核对同 userId 后才调用 Manager；冷启动断网→LockedOffline 且零 DAO/Room；错误 userId/密钥/损坏→安全关闭或 FatalLocalDataError，保留文件。
- `AppContainer` 只持进程级服务；`UserSessionComponent` 绑定单一 userId、database handle、scope 和实例 repository provider。A→B 固定先停 A scope/阻止新引用、关 A DB、清 key/销毁 component，再认证并开 B；任何时刻最多一个 handle。
- `AccountBookApplication` 不再依赖旧 Retrofit singleton 作为运行时入口；`MainActivity` 只渲染 `AuthStateRoot`。Authenticated 此时只显示“账本组件准备中”，不创建旧 NavHost 或业务请求。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.auth.AuthCoordinatorTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.auth.BootstrapCoordinatorTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- 红灯先因 Activity 直接维护页且无状态/绑定失败；绿灯后执行 2.2、2.3。
- 正常路径：未认证/离线冷启动零 DB；隔离测试可用 Fake auth 与测试前缀 DB 驱动 Authenticated。不得为了测试在生产入口注入匿名用户、固定 key 或假数据库。
- 验收覆盖双用户顺序、stale repository/DAO 不可用、认证丢失先销毁组件、旧库哨兵不变、测试资源归零、Auth 前无 Category/业务请求。
- 停止条件：Authenticated 前开库、userId 不符、双句柄、A stale 引用可读 B、异常时恢复旧链路、正常路径业务 UI/Category、stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: gate cutover user database behind authentication`。

## 9. Task 16：认证 UI

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-15-auth-state-database-gate.md`；依赖 Task 15 和 Task 13 认证契约。
- 目标：交付登录、注册、邮箱验证/重发、忘记/重置密码、LockedOffline、FatalLocalDataError、退出确认页面，并保持业务入口关闭。
- 非目标：不显示个人账本、不实现账号历史/快速切换、不接 AI/共享/添加账本、不实现同步成功语义。

### 精确文件范围

- 已有修改：
  - `android/app/src/main/java/com/example/account_book/MainActivity.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/AuthStateRoot.kt`
  - `android/app/src/main/res/values/strings.xml`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/ui/auth/AuthViewModel.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/LoginScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/RegisterScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/VerificationScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/ForgotPasswordScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/ResetPasswordScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/LockedOfflineScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/FatalLocalDataErrorScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/auth/OfflineLogoutDialog.kt`
  - `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthNavigationInstrumentedTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthErrorDisclosureInstrumentedTest.kt`
  - `docs/android-auth/evidence/task-16-auth-ui.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无。

### 红灯与最小实现

- Compose 红灯覆盖全部状态/动作、重复点击抑制、验证码重发、后退导航、字段可访问标签、安全错误映射；未认证和 Authenticated-preparing 都找不到业务底栏/账目/预算/AI/共享/添加账本。
- UI 单向事件进入 AuthCoordinator。密码、验证码、Access/Refresh 不进入 `rememberSaveable`、SavedStateHandle、Bundle、日志或 evidence；配置重建后敏感输入为空。
- 注册 201 后进入等待验证；验证/登录成功按 Task 15 绑定；404/409/429/5xx 和 generic accepted 文案不泄露账号存在性或服务端内部信息。
- 在线退出先服务端 logout，再销毁本地用户组件/凭据。离线退出对话框必须明确未同步本机数据与服务端会话可能仍存在；用户确认后关闭 DB、清本地凭据但保留用户 DB，绝不把“未联系服务端”显示成服务端已退出。清除本机数据入口此时不开放。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- 先运行指定两个 Compose instrumentation class 建红灯；最小实现后运行全 instrumentation、2.2、2.3。
- 正常路径可执行认证 API，但 Authenticated 仍只有“账本组件准备中”，零 Category/CRUD/Outbox/Push/Pull；测试使用 Fake API/MockWebServer 和 cutover 测试资源。
- 验收包含敏感输入重建清空、错误不枚举、离线退出语义、旧库提示只来自 detector Boolean、哨兵不变、资源归零。
- 停止条件：敏感输入持久化/日志、业务 UI 可达、离线退出声称服务端成功、未认证开库、真实 SMTP/服务调用、stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: add cutover authentication ui`。

## 10. Task 17：Transaction 本地 CRUD 与 Outbox

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-16-auth-ui.md`；依赖 Task 11、12、15、16。
- 目标：建立仅属于当前 `UserSessionComponent` 的 Transaction domain/repository/local data source，实现 UUID、Long 分值以及实体变更与 Outbox 原子事务。
- 非目标：不开放业务 UI，不发 Push/Pull，不适配 Budget/Category UI，不删除旧 Transaction 编译遗留，不建立新旧桥接/双写。

### 精确文件范围

- 已有修改：
  - `android/app/src/main/java/com/example/account_book/data/user/dao/TransactionDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/SyncOperationDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/TransactionEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/SyncOperationEntity.kt`
  - `android/app/src/main/java/com/example/account_book/di/UserSessionComponent.kt`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/domain/transaction/Transaction.kt`
  - `android/app/src/main/java/com/example/account_book/domain/money/MoneyCents.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/TransactionLocalDataSource.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/TransactionRepository.kt`
  - `android/app/src/main/java/com/example/account_book/sync/OutboxWriter.kt`
  - `android/app/src/main/java/com/example/account_book/sync/NormalizedTransactionTarget.kt`
  - `android/app/src/test/java/com/example/account_book/domain/money/MoneyCentsTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/data/user/TransactionRepositoryInstrumentedTest.kt`
  - `docs/android-auth/evidence/task-17-transaction-outbox.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：无；旧 `data/local` Transaction、旧 model/mapper/global repository 继续不可达，仅到 Task 18 删除。

### 红灯与最小实现

- 红灯固定 `localId: UUID` 与 nullable `remoteId: Long?` 分离、`clientTransactionId` 稳定、`bookKey=personal`、categoryCode 稳定、`amountCents: Long`；输入 String 经严格十进制/两位/范围/溢出验证后直接转 Long，绝不先转 Float/Double。
- 新 Repository 是用户组件实例，不是 object。CREATE/UPDATE/DELETE 在单个 Room `withTransaction` 中同时写实体/删除占位和 `sync_operations`；故障注入必须两者同回滚。
- Outbox sequence 全库单调不可复用；operationId/mutationId/expectedVersion/规范化目标/attempt/status 持久化。已确认远端资源 DELETE 固化 `remoteId` 与“曾同步成功”证据；从未尝试的本地 CREATE→DELETE 可原子移除实体和 operation。
- 不自动访问网络，不在 update 失败后 create，不把认证/Category 请求写 Outbox，不允许 shared book 写入。Repository 被组件销毁后所有入口 fail closed。

### 命令、正常/测试路径与验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.domain.money.MoneyCentsTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

- instrumentation 红灯先因新 repo 不存在失败；绿灯后运行 `TransactionRepositoryInstrumentedTest`、全 instrumentation、2.2、2.3。
- 正常 Authenticated 路径仍显示准备中，不能调用 CRUD；测试通过 Fake session+测试 DB 直接驱动 repository。哨兵不变，测试资源零残留。
- 验收覆盖 CRUD、事务故障、sequence、DELETE 证据、stale component、A/B 隔离、金额边界；没有任何业务 HTTP 或“同步成功”。
- 停止条件：实体/Outbox 半提交、remoteId 当主键、金额 Float/Double、全局 repo、自动网络/双写、旧库访问、stable 变化。
- Evidence/PROGRESS 更新后执行 2.4，提交 `feat: make cutover transaction writes outbox atomic`。

## 11. Task 18：Budget/Category/业务 UI 最终切换与旧持久化源删除

### 前置、目标与非目标

- 精确前置：`git log -1 --format=%H -- docs/android-auth/evidence/task-17-transaction-outbox.md`；依赖 Task 11A～17 全部提交和真实后端 V5/Category 契约。
- 目标：完成 Budget 原子本地写、Category 完整目录验证与原子缓存发布、Transaction/Budget UI 对新实例 repository/UUID/Long/categoryCode 的适配，删除全部旧生产持久化源；全部最终门禁通过后才开放当前用户 personal 账本。
- 非目标：不实现 Push/Pull、冲突解决 UI、AI、共享账本、添加账本、账号快速切换，不安装 Release，不合入 stable/master，不宣称可发布或已同步。

### 精确文件范围

- 已有修改：
  - `android/app/src/main/java/com/example/account_book/MainActivity.kt`
  - `android/app/src/main/java/com/example/account_book/AddTransactionScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ProfileScreen.kt`
  - `android/app/src/main/java/com/example/account_book/ui/BudgetEditDialog.kt`
  - `android/app/src/main/java/com/example/account_book/ui/CategoryDropdown.kt`
  - `android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt`
  - `android/app/src/main/java/com/example/account_book/utils/BudgetProgressBar.kt`
  - `android/app/src/main/java/com/example/account_book/di/UserSessionComponent.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/BudgetDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/CategoryDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/dao/SyncOperationDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/BudgetEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/CategoryEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/entity/SyncOperationEntity.kt`
  - `android/app/src/main/java/com/example/account_book/network/api/BusinessApi.kt`
  - `android/app/src/main/java/com/example/account_book/network/model/v5/BusinessDtos.kt`
  - `android/app/src/main/res/values/strings.xml`
  - `README.md`
  - `docs/architecture.md`
  - `docs/android-auth/README.md`
- 计划新增：
  - `android/app/src/main/java/com/example/account_book/domain/budget/Budget.kt`
  - `android/app/src/main/java/com/example/account_book/domain/category/Category.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/BudgetLocalDataSource.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/BudgetRepository.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/CategoryRepository.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/CategoryCatalogValidator.kt`
  - `android/app/src/main/java/com/example/account_book/data/user/CategoryCatalogPublisher.kt`
  - `android/app/src/main/java/com/example/account_book/sync/NormalizedBudgetTarget.kt`
  - `android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt`
  - `android/app/src/main/java/com/example/account_book/ui/business/BusinessUiState.kt`
  - `android/app/src/test/java/com/example/account_book/data/user/CategoryCatalogValidatorTest.kt`
  - `android/app/src/test/java/com/example/account_book/cutover/LegacyPersistenceSourceBanTest.kt`
  - `android/app/src/test/java/com/example/account_book/cutover/MoneyTypeBanTest.kt`
  - `android/app/src/test/java/com/example/account_book/network/CategoryWireContractMockWebServerTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/data/user/BudgetRepositoryInstrumentedTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/data/user/CategoryCatalogPublisherInstrumentedTest.kt`
  - `android/app/src/androidTest/java/com/example/account_book/ui/business/PersonalBookCutoverInstrumentedTest.kt`
  - `docs/android-auth/evidence/task-18-business-cutover.md`
- 已有更新：`docs/android-auth/PROGRESS.md`
- 计划删除：
  - `android/app/src/main/java/com/example/account_book/data/local/SyncState.kt`
  - `android/app/src/main/java/com/example/account_book/data/local/dao/BudgetDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/local/dao/TransactionDao.kt`
  - `android/app/src/main/java/com/example/account_book/data/local/entity/BudgetEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/local/entity/TransactionEntity.kt`
  - `android/app/src/main/java/com/example/account_book/data/mapper/Mappers.kt`
  - `android/app/src/main/java/com/example/account_book/data/BudgetRepository.kt`
  - `android/app/src/main/java/com/example/account_book/data/TransactionRepository.kt`
  - `android/app/src/main/java/com/example/account_book/model/Budget.kt`
  - `android/app/src/main/java/com/example/account_book/model/Category.kt`
  - `android/app/src/main/java/com/example/account_book/model/Transaction.kt`
  - `android/app/src/main/java/com/example/account_book/network/ApiService.kt`
  - `android/app/src/main/java/com/example/account_book/network/RetrofitClient.kt`
  - `android/app/src/main/java/com/example/account_book/network/model/NetworkTransaction.kt`
  - `android/app/src/main/java/com/example/account_book/utils/Mapper.kt`

`AccountBookManagementScreen.kt`、`data/AccountRepository.kt`、`model/Account.kt`、`AiChatScreen.kt` 可以继续留作不可达非持久化源码，但生产导航必须完全隐藏；不得用其假数据或入口通过验收。若删除这些非持久化 UI 文件成为编译所需，必须先单独修订并重审本计划范围，当前 Task 不擅自扩大删除集。

### 红灯与最小实现：Budget/Outbox

- 红灯固定 `bookKey + categoryCode` 唯一、`limitCents/spentCents: Long`、create expectedVersion=0、update/delete 正版本、稳定 mutationId/sequence 和 DELETE 证据。
- Budget CREATE/UPDATE/DELETE 与对应 Outbox 必须在同一 Room transaction 同提交/同回滚；Category 请求失败不得清空本地 Budget，也不代表空完整快照。
- Transaction/Budget 共享同一个 sequence 空间和相同 OutboxWriter；仍只记录待处理事实，不启动 Push/Pull。

### 红灯与最小实现：Category 契约与缓存

- Wire test 证明只消费 `code/name/type/icon`；禁止依赖/生成 owner、userId、isSystem。请求必须来自批准 origin、有效认证 userId，完成期间 userId 和 active DB owner 不变，body 完整读取/解析后才可发布。
- 系统 code 只允许 `income.`+与 `INCOME` 匹配或 `expense.`+与 `EXPENSE` 匹配，后缀为一个以上小写 ASCII 字母/数字/下划线，总长不超过 64；用户 code 严格由小写 `user.` 前缀和 canonical UUID 组成。不得硬编码后端 categoryId、中文名或完整分类全集。
- `name` 非空、无控制字符、最多 50 字符；type 只为 `INCOME`/`EXPENSE`；icon 可 null，否则 trim 后相同、无控制字符、长度 1～50。同响应 code 唯一；任一行、duplicate、截断、解析、范围或身份检查失败使整批无效。
- 先在内存完成整批校验，再在当前用户单一 Room transaction upsert 本批 active、更新目录/lastSeen 元数据、把消失旧项转 inactive、保留所有历史引用；任一写入/约束/提交/取消失败整体回滚，保留原缓存、active 集合和成功时间。
- 较旧但结构、来源、事务完整性和用户绑定有效的缓存仍可用并显示刷新提示。无有效缓存时可查看引用完整的既有安全本地数据，显示“分类暂不可用”，禁止新增/编辑 Transaction/Budget并提供重试；不得造替代 Category 或猜 code。
- inactive 分类仅用于历史展示，不能新建/编辑；删除既有记录可使用其自身已持久化 code，但必须同 userId/DB、记录存在、带真实 expectedVersion/remoteId/同步证据，并原子写删除占位+DELETE Outbox。

### 红灯与最小实现：UI、旧源与文档

- Transaction 路由、选择、编辑、删除全部改用 UUID localId；remoteId 保持 nullable 独立。金额输入 String→Long 分值，domain/repository/outbox/计算/汇总/预算比较无 Float/Double。Compose 布局/动画/非金额比例可用 Float，但不得反向生成权威金额。
- 业务根只从当前 UserSessionComponent 取得实例 repository。只有全部自动门禁通过才从 Authenticated-preparing 切到 `PersonalBookRoot`；隐藏 AI、共享、添加账本和同步入口。
- 本地写只显示“待同步”或“仅本机”；源码、测试和 UI 不出现“同步成功”或等价承诺。
- 删除列表中的所有旧 production persistence 源。静态测试要求无旧 AppDatabase、旧 Entity/DAO/Mapper/global Repository、Long 自增业务 ID 和金额 Float/Double 路径；不得通过 reflection、旧 ViewModel、UI 或桥接恢复。
- 最后才修正 `README.md`、`docs/architecture.md`、`docs/android-auth/README.md` 的已验证事实：Category API 已存在；Android 安全存储/新认证 cutover 的实际完成范围；明确 Push/Pull、AI、共享和发布仍未完成。文档不得先于通过的代码/测试宣称完成。

### 命令、正常/测试路径与最终验收

```powershell
Set-Location -LiteralPath 'D:\project\AndroidProject\account_book_android_cutover\android'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.data.user.CategoryCatalogValidatorTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.cutover.LegacyPersistenceSourceBanTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.cutover.MoneyTypeBanTest'
.\gradlew.bat testDebugUnitTest --tests 'com.example.account_book.network.CategoryWireContractMockWebServerTest'
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
.\gradlew.bat testDebugUnitTest
```

再运行全部 instrumentation 和 2.2、2.3，连续两轮。第二轮前必须先证明第一轮除跨 Task 哨兵主文件外的测试 DB、WAL/SHM/journal、包装密文、临时文件和 test alias 零残留；哨兵四元组不变且自身 sidecar 为零。第二轮最后一次不变采样写入 evidence 后，哨兵测试才按全局精确清理规则删除哨兵。正常路径只在认证 userId=active DB userId 后获取 Category/开放个人账本；测试路径仅 Fake/MockWebServer/loopback 与测试前缀资源。

Task 18 还必须全部满足：

1. Task 11A～18 的 schema、Manager、auth、Transaction、Budget、Category、Outbox 定向与回归测试全绿。
2. 生产树无旧持久化引用、`AppDatabase.getDatabase`、旧 migration/destructive fallback；`account_book_db` 仅 detector/安全测试。
3. UUID、Long 分值、原子实体+Outbox、双用户顺序切换、stale 引用和 Category 整批发布/回滚均有成功与故障注入证明。
4. 哨兵从 Task 11A 基线到本轮两次运行的 SHA-256/长度/mtime 零变化、无 sidecar。
5. 所有测试资源仅在 cutover UID 且每轮归零；stable 包 metadata、worktree、HEAD/ref 零变化。
6. Debug merged manifest/APK 均为 cutover、Release/namespace 为 stable；两个 App 同时存在；所有 start/instrumentation 显式目标 cutover；Release 从未安装。
7. 无秘密/HTTP body/header/SQL 内容日志；Task 08～10 安全测试继续全绿。
8. Backend、Flyway V1～V5、Docker、Redis、AI、共享业务零修改；`.cutover` 后缀保留。
9. Category 相关的执行设计最终门禁全部由 wire/JVM/instrumentation/UI 测试覆盖；失败不产生部分缓存或“同步成功”。
10. `git diff --check`、秘密扫描、批准范围、两工作区 clean 和提交历史检查通过。

- 停止条件：任何半提交/部分 Category 发布、缓存跨用户、无缓存仍允许新增编辑、inactive 被新用、金额浮点、旧链路可达、虚假同步、哨兵或 stable 变化、Release 安装、真实服务调用。
- Evidence/PROGRESS 和最终文档同步完成后执行 2.4，提交 `feat: complete android auth business cutover`。
- 提交后解析 `git log -1 --format=%H -- docs/android-auth/evidence/task-18-business-cutover.md`，记录完整 `TASK_18_SHA`。它是原计划 Task 19～26 的唯一新实施基线；Task 19 开始前再次要求 `HEAD` 严格等于该 SHA。Task 18 完成仍不代表发布，不授权 push/merge/master 或 Release 安装。

## 12. 每个 Task 的 evidence 与提交后记录模板

每个 evidence 文件至少包含：Task 名、开始门禁解析出的完整前置 SHA、批准路径、红灯命令及失败原因、最小实现摘要、JVM/instrumentation/build/安全启动结果、正常与测试路径断言、APK/manifest/package/label/instrumentation target 结果、stable 前后只读摘要是否相同、旧库哨兵四元组是否相同、测试资源前后零残留、秘密/日志扫描、`git diff --check`、scope 检查、停止条件审计、未实现能力声明。只写非敏感聚合结论。

每次提交后运行：

```powershell
$taskEvidence = 'docs/android-auth/evidence/task-18-business-cutover.md'
$taskSha = (git log -1 --format=%H -- $taskEvidence).Trim()
if ($taskSha -notmatch '^[0-9a-f]{40}$') { throw 'TASK_SHA_UNRESOLVED' }
if ((git rev-parse HEAD).Trim() -ne $taskSha) { throw 'TASK_COMMIT_NOT_HEAD' }
if (@(git status --short --untracked-files=all).Count -ne 0) { throw 'CUTOVER_NOT_CLEAN_AFTER_COMMIT' }
if ((git -C 'D:\project\AndroidProject\account_book_migration' rev-parse HEAD).Trim() -ne 'd84fcb673aad75e2dee31aeda13bf140eb653711') { throw 'STABLE_HEAD_MOVED' }
if ((git -C 'D:\project\AndroidProject\account_book_migration' rev-parse refs/heads/feature/android-auth).Trim() -ne 'd84fcb673aad75e2dee31aeda13bf140eb653711') { throw 'STABLE_REF_MOVED' }
if (@(git -C 'D:\project\AndroidProject\account_book_migration' status --short --untracked-files=all).Count -ne 0) { throw 'STABLE_NOT_CLEAN' }
"TASK_SHA=$taskSha"
```

此处 Task 18 路径只是完整示例；每个 Task 必须替换为本节列出的自己的 evidence 精确路径。提交后只报告 SHA 和验收结果，不修改提交、不 push。

## 13. 实施前最终自检

- [ ] 文件只规划九个严格顺序 Task，名称和边界与执行设计一致。
- [ ] 每个 Task 都有可解析的精确前置 SHA、依赖、目标/非目标、精确已有/新增/删除路径、红灯、最小实现、命令、正常/测试路径、哨兵、清理、stable/package 保护、停止条件、独立提交、evidence/PROGRESS、diff/scope/clean 检查。
- [ ] Task 11A 固定了“先 Debug 身份→产物证明→切旧入口→静态证明→再次产物证明→首次安装→安全启动/哨兵”的八步顺序，任何红灯都不要求安装 stable applicationId APK。
- [ ] 所有设备写操作只目标 `com.example.account_book.cutover`；无 stable ADB 写操作；Release 只构建不安装。
- [ ] `account_book_db` 正常路径只存在性检测，测试哨兵只在 cutover 沙箱；测试 DB/目录/alias 使用测试前缀并精确清理。
- [ ] Category 只消费真实四字段，整批验证后原子发布；无有效缓存的安全 UI、inactive/历史引用、删除例外和跨用户隔离明确。
- [ ] 金额权威路径只用 Long 分值，wire 精确十进制；允许的 UI Float 不回写金额。
- [ ] Task 18 删除旧生产持久化源、隐藏未实现入口、禁止虚假“同步成功”，并把文档同步放在事实验收之后。
- [ ] 每个 Task 一提交、无 amend/push/merge；Task 18 SHA 成为 Task 19～26 新基线。
