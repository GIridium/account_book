# 后端认证审计修复 Implementation Plan

> 本计划只执行已确认的认证审计修复设计，不重新设计认证功能。后续执行者按 Task 1–8 连续实施；每个任务先建立预期失败的测试，再做最小修复并运行目标验证。正常任务之间不要求逐项等待人工确认。

**Goal:** 修复当前后端认证实现的 V4 历史兼容、限流存储放大、邮件时序防枚举、SMTP 安全、启动配置校验、有界清理和 Budget 删除审计问题，同时保持 v2.1 的 Token、Session、限流阈值和成功 API 契约。

**Architecture:** 保留现有 Controller → Service → Repository 分层和 PostgreSQL 事实源。Task 4 与 Task 6 的独立批次事务固定通过独立 Spring Bean 的代理调用完成，Task 5 的后台事务固定使用显式 `TransactionTemplate`；HTTP 请求线程只负责忘记密码/重发邮件的规范化、限流和有界入队，后台处理账号查询、challenge 事务和事务提交后的邮件发送。

**Tech Stack:** Kotlin 2.0.21、Java 21、Spring Boot 3.3.5、Spring Security、Spring Mail、Spring Data JPA/JDBC、Flyway、PostgreSQL 16、JUnit 5、MockMvc

---

## 0. 固定基线与实施范围

- 目标分支：`feature/backend-auth`
- `DESIGN_SHA=719921a304483012534df8e51c82f22067385045`
- 当前实现基线：`CODE_BASE_SHA=d89534e132fec3f397ce31fe7c1ebac21fdba864`，即 `DESIGN_SHA` 的父提交
- 已确认修复设计：`docs/superpowers/specs/2026-07-18-backend-authentication-audit-remediation-design.md`
- 原认证设计：`docs/superpowers/specs/2026-07-18-backend-authentication-design.md`
- 原认证实施计划：`docs/superpowers/plans/2026-07-18-backend-authentication-implementation-plan.md`
- 本计划路径：`docs/superpowers/plans/2026-07-18-backend-authentication-audit-remediation-implementation-plan.md`

本计划提交完成后，实施开始前用本计划最后一次提交解析实施基线：

```powershell
$DESIGN_SHA = "719921a304483012534df8e51c82f22067385045"
$PLAN_PATH = "docs/superpowers/plans/2026-07-18-backend-authentication-audit-remediation-implementation-plan.md"
$IMPLEMENTATION_BASE_SHA = (git log -1 --format="%H" -- $PLAN_PATH).Trim()
git merge-base --is-ancestor $DESIGN_SHA $IMPLEMENTATION_BASE_SHA
```

最终代码与运行文档范围固定为：

```powershell
$FINAL_HEAD = (git rev-parse HEAD).Trim()
$IMPLEMENTATION_RANGE = "${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}"
```

计划提交本身是 `IMPLEMENTATION_BASE_SHA`，因此不计入代码实施变更。

### 实施开始门禁

```powershell
git branch --show-current
git status --short --branch
git rev-parse HEAD
git merge-base --is-ancestor $DESIGN_SHA HEAD
git show -s --format="%H %s" $DESIGN_SHA
git show -s --format="%H %s" $IMPLEMENTATION_BASE_SHA
```

预期：

- 分支为 `feature/backend-auth`。
- 工作区干净。
- `DESIGN_SHA` 是 `IMPLEMENTATION_BASE_SHA` 的祖先。
- `IMPLEMENTATION_BASE_SHA` 是实施开始时 HEAD，或是当前 HEAD 的祖先。

任一项不满足时停止，不写测试、不改文件、不操作 Docker。

## 1. 全局安全与执行约束

1. 修复设计与原 v2.1 冲突时以修复设计为准；修复设计未涉及的认证语义保持不变。
2. Access Token 继续为固定 RS256、15 分钟无状态 JWT；普通业务请求不得查询 Session、Refresh Token、用户状态或 `tokenVersion`。
3. Session 继续为 30 天滑动有效期；Refresh Token 保持 `SHA-256(ASCII(secret))`、严格轮换、行锁和重放检测，不增加任何 Refresh Token Pepper。
4. 邮箱验证继续自动登录；密码重置继续不自动登录。
5. 限流阈值、challenge 五次失败语义和双维度规则不变。
6. 不修改 Android、Room、Redis、AI、`compose.yaml`、Flyway V1–V3、原认证设计、原实施计划或修复设计。
7. 不增加 Redis、事务 Outbox、消息中间件或 Category API。
8. 数据库测试只使用 `@PostgresIntegrationTest`、`postgres-test` 与 `TEST_DB_*`，不得回退到 `DB_*`。
9. Task 1 修改 V4 前的基线测试是最后一次允许使用 `postgres-test` public Schema 的运行。从 Task 2 修改 V4 起至 Task 6 完成，所有 PostgreSQL/Spring/Flyway 集成测试必须使用本计划定义的随机临时 Schema；不得校验、repair 或修改 public Schema。
10. 禁止 `flyway.clean()`、`clean-disabled=false` 和 `flyway repair`；Task 7 前禁止删除或重建 `postgres-dev`、`postgres-test` volume。
11. 邮件测试只使用 `FakeEmailSender` 或 mock `JavaMailSender`，不得连接真实 SMTP。
12. 不读取、打印或提交真实 `.env`；测试和运行命令不得回显数据库密码、完整 JDBC URL、数据库环境变量、RSA 私钥、Pepper、SMTP 密码、验证码或 Token。
13. 每个任务目标测试通过后运行 `git diff --check`，只暂存该任务范围并使用本计划建议消息提交。
14. 不 push、不合并 `master`、不创建 PR。

### 全局停止条件

遇到以下任一情况立即停止当前任务并报告：

- 测试目标不是 `localhost`/`127.0.0.1:15433/account_book_test` 或用户不是 `account_book_test`。
- 无法保证临时 JDBC URL 只在原 URL 后增加唯一的 `currentSchema` 参数，或原 URL 已含 `currentSchema`。
- 随机 Schema 名未通过 `^auth_audit_[0-9a-f]{32}$`。
- 测试意外连接 public Schema、`postgres-dev` 或其他数据库。
- 临时测试函数的 `finally` 无法恢复原 `TEST_DB_URL`，或临时 Schema 清理失败。
- 为绕过 V4 checksum 需要 `flyway repair`、`flyway clean`、`flyway.clean()` 或 Task 7 前删除/rebuild volume。
- 任一命令可能显示 `TEST_DB_PASSWORD`、完整 JDBC URL 或数据库环境变量。
- 需要修改 Android、Room、Redis、AI、`compose.yaml` 或 V1–V3。
- 需要真实 SMTP、生产凭据或未授权秘密。
- 需要改变 15 分钟无状态 Access Token、30 天滑动 Session、Refresh Token SHA-256、严格轮换、自动登录或密码重置语义。
- 独立事务只能通过同类 private/self-invoked `@Transactional` 才能实现。
- Docker volume 无法通过 Compose 标签证明只属于本项目。
- 需要破坏性 Git 操作、push 或合并。

## 2. 当前实现路径盘点

以下类、方法和文件已在 `DESIGN_SHA` 只读核对：

| 现有路径 | 现有类/方法 | 当前审计差距 |
| --- | --- | --- |
| `backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql` | V4 SQL | 历史用户名使用 `LOWER(BTRIM(username))`；`@` 约束错误覆盖 LEGACY |
| `backend/src/test/kotlin/com/example/app/migration/FlywaySchemaTestSupport.kt` | `withRandomSchema`、`SchemaContext.flyway` | 已安全支持随机 Schema 和 V3→V4；不调用 Flyway clean |
| `backend/src/test/kotlin/com/example/app/migration/AuthenticationMigrationTest.kt` | `V1 to V3 schema upgrades...` 等 | 尚缺 `Alice/alice`、历史 `@` 用户名和完整关系保持断言 |
| `backend/src/main/kotlin/com/example/app/config/AuthProperties.kt` | `AuthProperties.validate` | 只检查 Pepper 非空；没有 SMTP timeout/异步执行器配置校验 |
| `backend/src/main/kotlin/com/example/app/security/JwtKeyMaterial.kt` | `JwtKeyMaterialLoader.load` | `associate` 会覆盖重复 kid；未校验 RSA 位数 |
| `backend/src/main/kotlin/com/example/app/service/SmtpEmailSender.kt` | `sendVerificationCode`、`sendPasswordResetCode` | 没有三类 timeout 校验和安全异常分类 |
| `backend/src/main/kotlin/com/example/app/service/PostgresAuthRateLimiter.kt` | `check`、`consume` | 当前先消费 subject，再消费 IP |
| `backend/src/main/kotlin/com/example/app/repository/AuthRateLimitBucketRepository.kt` | `consume`、`JdbcAuthRateLimitBucketRepository` | 无过期 Bucket 小批量清理方法 |
| `backend/src/main/kotlin/com/example/app/service/AuthService.kt` | `register`、`resendVerification` | 注册同步行为正确；重发仍在请求线程查用户、建 challenge、发邮件 |
| `backend/src/main/kotlin/com/example/app/service/PasswordService.kt` | `forgotPassword`、`resetPassword` | 忘记密码仍在请求线程查用户、建 challenge、发邮件；重置不自动登录正确 |
| `backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt` | `cleanupExpiredAuthenticationState` | 单事务只处理一批；Refresh secret 已正确使用 SHA-256 |
| `backend/src/main/kotlin/com/example/app/service/TokenCleanupJob.kt` | `cleanExpiredAuthenticationState` | 每天只调用一个固定批次 |
| `backend/src/main/kotlin/com/example/app/repository/BudgetRepository.kt` | `deleteByUser_IdAndCategoryName` | 返回 `Unit`，无法区分 0 行 |
| `backend/src/main/kotlin/com/example/app/service/BudgetService.kt` | `deleteBudget` | 0 行仍返回成功 |
| `backend/src/main/kotlin/com/example/app/controller/BudgetController.kt` | `delete` | 已有成功契约为 200 和 `{"message":"Budget deleted"}` |

计划新增文件会在对应任务标为“计划新增”。不得另建含义重叠的第二套认证、Token、限流或邮件服务。

## 3. 测试类型与数据库边界

| 测试范围 | 执行方式 | 数据库/邮件边界 |
| --- | --- | --- |
| RSA、Pepper、SMTP timeout、执行器容量与拒绝 | 纯 JUnit 或 Spring context test | 不连接数据库；mock `JavaMailSender` |
| Task 1 修改前基线 | 现有目标测试直接运行 | 允许使用当前 `postgres-test` public Schema；V4 此时尚未修改 |
| Task 2–6 的 V4 历史升级 | 临时 Schema 函数运行 `AuthenticationMigrationTest` | Spring 默认 Schema 为 `auth_audit_<guid>`；测试内部继续创建 `auth_migration_<uuid>` Schema |
| Task 2–6 的限流顺序、并发、存储放大、Bucket 清理 | 临时 Schema 函数运行 `@PostgresIntegrationTest` | 只连接 `postgres-test` 随机 Schema；独立线程使用独立事务 |
| Task 2–6 的忘记密码/重发异步 HTTP 契约 | 临时 Schema 函数运行 MockMvc + `@PostgresIntegrationTest` | 随机 Schema + 受控测试队列 + `FakeEmailSender` |
| Task 2–6 的 Token/Session 清理与业务 API | 临时 Schema 函数运行 MockMvc/Repository 集成测试 | 只连接 `postgres-test` 随机 Schema |
| Task 7 重建后完整验收 | 恢复正常 `TEST_DB_URL` 后连续两次 `.\gradlew.bat test --rerun-tasks` | 全新 `postgres-test` public Schema；无真实 SMTP |

所有 Gradle 命令从 `backend/` 执行；执行前只检查必需环境变量是否存在，不输出其值。纯单元测试可以直接运行；只要测试使用 `@PostgresIntegrationTest`、启动带 Flyway 的 Spring 上下文或访问 PostgreSQL，即使本计划未逐项列名，也必须在 Task 2–6 期间通过下述函数运行。

### Task 2–6 临时 PostgreSQL Schema 辅助函数

Task 2 第一次修改 V4 前，在当前 PowerShell 会话定义下述函数。它只允许 `localhost`/`127.0.0.1:15433/account_book_test` 和 `account_book_test`，验证当前 Compose 项目的 `postgres-test` 容器 healthy 后创建本次专用 Schema。函数接受 `string[]` Gradle 参数并使用调用运算符，不得改成 `Invoke-Expression`。

```powershell
function Invoke-GradleTestInEphemeralPostgresSchema {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory = $true)]
        [string[]] $GradleArgs
    )

    foreach ($Name in @("TEST_DB_URL", "TEST_DB_USERNAME", "TEST_DB_PASSWORD")) {
        if (-not (Test-Path "Env:$Name") -or
            [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($Name, "Process"))) {
            throw "Required test database environment variable is missing"
        }
    }

    $OriginalUrlWasPresent = Test-Path Env:TEST_DB_URL
    $OriginalTestDbUrl = [Environment]::GetEnvironmentVariable("TEST_DB_URL", "Process")
    $TestDbUsername = [Environment]::GetEnvironmentVariable("TEST_DB_USERNAME", "Process")
    $TestDbPassword = [Environment]::GetEnvironmentVariable("TEST_DB_PASSWORD", "Process")
    if ($TestDbUsername -cne "account_book_test") {
        throw "Unexpected test database username"
    }

    $AllowedUrl = [regex]::Match(
        $OriginalTestDbUrl,
        '^jdbc:postgresql://(?<host>localhost|127\.0\.0\.1):15433/account_book_test(?<query>\?[^#]*)?$',
        [Text.RegularExpressions.RegexOptions]::IgnoreCase
    )
    if (-not $AllowedUrl.Success) {
        throw "TEST_DB_URL is outside the approved postgres-test endpoint"
    }
    if ($OriginalTestDbUrl -match '(?i)(?:[?&])currentSchema=') {
        throw "Original TEST_DB_URL already contains currentSchema"
    }

    $RepoRoot = (git rev-parse --show-toplevel).Trim()
    $BackendRoot = Join-Path $RepoRoot "backend"
    $Gradle = Join-Path $BackendRoot "gradlew.bat"
    $OriginalLocation = Get-Location
    $ComposeProject = $null
    $SchemaName = "auth_audit_$([Guid]::NewGuid().ToString("N").ToLowerInvariant())"
    $SchemaPattern = '^auth_audit_[0-9a-f]{32}$'
    if ($SchemaName -cnotmatch $SchemaPattern) {
        throw "Generated schema name failed validation"
    }

    $Separator = if ($OriginalTestDbUrl.Contains("?")) { "&" } else { "?" }
    $TemporaryTestDbUrl = "${OriginalTestDbUrl}${Separator}currentSchema=${SchemaName}"
    if (-not $TemporaryTestDbUrl.StartsWith($OriginalTestDbUrl, [StringComparison]::Ordinal) -or
        $TemporaryTestDbUrl.Substring($OriginalTestDbUrl.Length) -cne "${Separator}currentSchema=${SchemaName}") {
        throw "Temporary JDBC URL changed more than currentSchema"
    }

    $SchemaCreated = $false
    $GradleExitCode = $null
    $ExecutionFailure = $null
    $RestoreFailure = $null
    $CleanupFailure = $null
    try {
        Set-Location $RepoRoot
        $ComposeJson = (& docker compose config --format json 2>&1 | Out-String)
        if ($LASTEXITCODE -ne 0) { throw "Unable to resolve current Compose project" }
        $ComposeConfig = $ComposeJson | ConvertFrom-Json
        $ComposeProject = $ComposeConfig.name
        if ([string]::IsNullOrWhiteSpace($ComposeProject) -or
            "postgres-test" -notin @($ComposeConfig.services.PSObject.Properties.Name)) {
            throw "Current Compose project does not define postgres-test"
        }

        $ContainerId = (& docker compose ps -q postgres-test 2>$null | Out-String).Trim()
        if ([string]::IsNullOrWhiteSpace($ContainerId)) {
            throw "postgres-test container is not running"
        }
        $LabelsJson = (& docker inspect $ContainerId --format "{{json .Config.Labels}}" 2>$null | Out-String).Trim()
        $Health = (& docker inspect $ContainerId --format "{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}" 2>$null | Out-String).Trim()
        if ($LASTEXITCODE -ne 0) { throw "Unable to inspect postgres-test container" }
        $Labels = $LabelsJson | ConvertFrom-Json
        if ($Labels.'com.docker.compose.project' -cne $ComposeProject -or
            $Labels.'com.docker.compose.service' -cne "postgres-test" -or
            $Health -cne "healthy") {
            throw "postgres-test ownership or health verification failed"
        }

        $CreateSql = 'CREATE SCHEMA "' + $SchemaName + '";'
        $null = & docker compose exec -T postgres-test psql `
            -v ON_ERROR_STOP=1 -U account_book_test -d account_book_test -c $CreateSql 2>$null
        if ($LASTEXITCODE -ne 0) { throw "Ephemeral schema creation failed" }
        $SchemaCreated = $true
        Write-Host "Created isolated test schema $SchemaName"

        [Environment]::SetEnvironmentVariable("TEST_DB_URL", $TemporaryTestDbUrl, "Process")
        Set-Location $BackendRoot
        $GradleOutput = & $Gradle @GradleArgs 2>&1
        $GradleExitCode = $LASTEXITCODE
        $GradleOutputText = ($GradleOutput | Out-String)
        $ProtectedValues = @(
            $OriginalTestDbUrl,
            $TemporaryTestDbUrl,
            $TestDbUsername,
            $TestDbPassword
        )
        if (($ProtectedValues | Where-Object {
                -not [string]::IsNullOrEmpty($_) -and $GradleOutputText.Contains($_)
            }).Count -gt 0 -or
            $GradleOutputText -match 'TEST_DB_(URL|USERNAME|PASSWORD)') {
            throw "Gradle output contained protected database connection data"
        }
        $GradleOutput | ForEach-Object { Write-Host $_ }
    } catch {
        $ExecutionFailure = $_
    } finally {
        Set-Location $OriginalLocation
        try {
            if ($OriginalUrlWasPresent) {
                [Environment]::SetEnvironmentVariable("TEST_DB_URL", $OriginalTestDbUrl, "Process")
            } else {
                Remove-Item Env:TEST_DB_URL -ErrorAction SilentlyContinue
            }
            $Restored = [Environment]::GetEnvironmentVariable("TEST_DB_URL", "Process")
            if (($OriginalUrlWasPresent -and
                 -not [string]::Equals($Restored, $OriginalTestDbUrl, [StringComparison]::Ordinal)) -or
                (-not $OriginalUrlWasPresent -and (Test-Path Env:TEST_DB_URL))) {
                throw "TEST_DB_URL restoration verification failed"
            }
        } catch {
            $RestoreFailure = $_
        }

        if ($SchemaCreated) {
            try {
                if ($SchemaName -cnotmatch $SchemaPattern) {
                    throw "Schema name failed validation before cleanup"
                }
                Set-Location $RepoRoot
                $DropSql = 'DROP SCHEMA "' + $SchemaName + '" CASCADE;'
                $null = & docker compose exec -T postgres-test psql `
                    -v ON_ERROR_STOP=1 -U account_book_test -d account_book_test -c $DropSql 2>$null
                if ($LASTEXITCODE -ne 0) { throw "Ephemeral schema cleanup failed" }
                Write-Host "Removed isolated test schema $SchemaName"
            } catch {
                $CleanupFailure = $_
            } finally {
                Set-Location $OriginalLocation
            }
        }
    }

    if ($null -ne $RestoreFailure) {
        throw "TEST_DB_URL could not be restored; stop all subsequent tasks"
    }
    if ($null -ne $CleanupFailure) {
        throw "Ephemeral schema cleanup failed; stop all subsequent tasks"
    }
    if ($null -ne $ExecutionFailure) {
        throw $ExecutionFailure
    }
    return $GradleExitCode
}
```

函数仅在当前进程作用域临时替换 `TEST_DB_URL`，Gradle 子进程继承该值；原 URL、临时 URL、用户名、密码和环境变量内容都不写入输出或文件。创建与删除只通过容器内 `psql` 固定连接 `account_book_test`；DROP 前再次验证 Schema 正则，并用双引号限定本次标识符。Gradle 正常完成时函数返回其真实退出码，调用方必须对非零码抛错；如果 URL 恢复或 Schema 清理失败，函数改为抛错并停止后续任务。即使 Gradle 失败，`finally` 仍恢复 URL 并尝试清理。

---

## Task 1：固定基线并建立失败契约

### 目标

记录设计、代码、测试和受保护范围；只新增或修改测试，使每个审计问题先以可解释原因失败。本任务不修改任何生产功能。

### 文件范围

修改现有测试：

- `backend/src/test/kotlin/com/example/app/migration/AuthenticationMigrationTest.kt`
- `backend/src/test/kotlin/com/example/app/rate/PostgresAuthRateLimiterTest.kt`
- `backend/src/test/kotlin/com/example/app/security/AuthConfigurationTest.kt`
- `backend/src/test/kotlin/com/example/app/service/SmtpEmailSenderTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/AuthEmailVerificationApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/PasswordFlowApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/TokenCleanupIntegrationTest.kt`
- `backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`
- `backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`
- `backend/src/test/kotlin/com/example/app/support/FakeEmailSender.kt`

计划新增测试：

- `backend/src/test/kotlin/com/example/app/auth/AuthAsyncMailApiTest.kt`
- `backend/src/test/kotlin/com/example/app/rate/AuthRateLimitCleanupIntegrationTest.kt`
- `backend/src/test/kotlin/com/example/app/service/AuthMailTaskDispatcherTest.kt`

### 先写的失败测试

1. `AuthenticationMigrationTest`
   - `V3 case colliding usernames migrate to distinct legacy namespace`
   - `V3 username containing at sign migrates as legacy`
   - fixture 同时保存 user ID、原 username、bill、budget 和 category 关系。
2. `PostgresAuthRateLimiterTest`
   - `ip denial creates no random subject bucket`
   - `subject denial keeps committed ip consumption`
   - `ip denial does not invoke subject repository or subject hmac`
   - 大量随机账号来自同一 IP，subject 行数不得超过该动作 IP 允许次数。
3. `AuthRateLimitCleanupIntegrationTest`
   - 过期/未过期 Bucket、多批、20 批上限、5 秒预算、单批失败和 `SKIP LOCKED` 并发。
4. `AuthConfigurationTest`
   - 1024-bit 活动私钥、1024-bit 任一受信任公钥、重复 kid、31 UTF-8 字节 code Pepper、31 UTF-8 字节 rate-limit Pepper 均拒绝。
   - 32 UTF-8 字节两个 Pepper 和 2048-bit RSA 均接受。
5. `SmtpEmailSenderTest`
   - connection/read/write timeout 默认 5000，0 与 30001 拒绝。
   - 邮件异常只产生随机事件 ID、动作和异常类别，日志不含邮箱、验证码、正文或原始异常消息。
6. `AuthAsyncMailApiTest` 与 `AuthMailTaskDispatcherTest`
   - 请求返回 202 时，用户 Repository、challenge Repository 和 SMTP 尚未在请求线程执行。
   - 账号存在/不存在使用同一入队入口。
   - 1 个工作线程和 1 个队列槽被 barrier/latch 占满后，下一请求统一返回 503 `AUTH_ASYNC_UNAVAILABLE`。
   - 禁止固定 sleep；测试通过 `ApplicationContext` 按 bean 名取得执行器，使当前缺少生产执行器时以明确契约失败而不是编译失败。
7. `TokenCleanupIntegrationTest`
   - 单次调度跨多个批次、20 批上限、5 秒预算、每批事务独立、某批失败后停止。
8. `BudgetApiTest`、`BusinessOwnershipIsolationTest`
   - 当前用户删除存在 Budget：完整断言 200 和 `{"message":"Budget deleted"}`。
   - 当前用户不存在和目标只属于另一用户：完全相同的 404 `RESOURCE_NOT_FOUND`。
9. `TransactionApiTest`
   - 恢复现有 transaction 创建、读取、删除成功状态和完整响应结构断言。

`AuthAsyncMailApiTest` 和 `AuthRateLimitCleanupIntegrationTest` 对尚未存在的生产 bean 使用 Spring bean 名查找；当前实现应分别因缺少执行器/清理 bean 或行为不符而失败，测试源码本身必须可编译。

### 最小执行步骤

1. 记录：

```powershell
$DESIGN_SHA = "719921a304483012534df8e51c82f22067385045"
$CODE_BASE_SHA = (git rev-parse "${DESIGN_SHA}^").Trim()
$IMPLEMENTATION_BASE_SHA = (git log -1 --format="%H" -- "docs/superpowers/plans/2026-07-18-backend-authentication-audit-remediation-implementation-plan.md").Trim()
$DESIGN_ONLY_RANGE = "${CODE_BASE_SHA}..${DESIGN_SHA}"
git status --short --branch
git diff --name-status $DESIGN_ONLY_RANGE
```

2. 在改测试前运行现有目标测试，记录 `CODE_BASE_SHA` 的测试基线；不运行完整测试。此时 V4 尚未修改，因此这是本计划最后一次允许直接使用当前 `postgres-test` public Schema 的测试运行：

```powershell
.\gradlew.bat test --tests "com.example.app.migration.AuthenticationMigrationTest" `
  --tests "com.example.app.rate.PostgresAuthRateLimiterTest" `
  --tests "com.example.app.security.AuthConfigurationTest" `
  --tests "com.example.app.service.SmtpEmailSenderTest" `
  --tests "com.example.app.auth.TokenCleanupIntegrationTest" `
  --tests "com.example.app.BudgetApiTest"
```

3. 添加上述契约测试，逐类运行并记录预期失败原因。
4. 静态确认测试没有真实 SMTP、开发库或 Flyway clean。

### 验证命令

```powershell
rg -n "flyway\.clean|clean-disabled\s*[:=]\s*false" src/test
rg -n "JavaMailSenderImpl|smtp://|smtps://" src/test
git diff --check
git diff --name-only
```

### 预期结果

- 修改范围只有列出的测试文件。
- 新契约在当前实现上分别因审计差距失败，失败不来自错误数据库、真实 SMTP、随机 sleep 或编译错误。
- Task 1 基线与失败契约在旧 V4 尚未变化时运行；Task 1 完成后不再允许任何 PostgreSQL/Spring/Flyway 集成测试直接使用 public Schema。
- `AuthenticationMigrationTest` 的历史升级 fixture 只触及其自行创建的 `postgres-test` 随机 Schema。

### 停止条件

- 现有目标测试在添加新契约前已经失败。
- 新测试无法在不连接开发数据库或真实 SMTP 的条件下表达。
- 失败原因不是对应审计问题。

### 建议提交

```text
test: define authentication audit remediation contracts
```

---

## Task 2：修复 V4 历史用户兼容性

### 目标

只修正尚未发布的 V4，使任意 V1–V3 历史用户安全进入不可登录 LEGACY 命名空间，同时保留原始用户和业务关系。

### 文件范围

先使用 Task 1 已失败测试：

- `backend/src/test/kotlin/com/example/app/migration/AuthenticationMigrationTest.kt`
- `backend/src/test/kotlin/com/example/app/migration/FlywaySchemaTestSupport.kt`（只读复核；除非契约测试暴露安全缺口，否则不修改）

修改生产文件：

- `backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql`

受保护且必须零差异：

- `backend/src/main/resources/db/migration/V1__Init_Schema.sql`
- `backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql`
- `backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql`

### 最小实现

1. V4 回填历史行：

```sql
username_normalized = 'legacy:' || id::text
account_status = 'LEGACY'
```

2. 保留 `id`、原始 `username`、密码哈希、创建时间和全部业务外键。
3. 把用户名 `@` 检查改为只约束非 LEGACY：

```sql
account_status = 'LEGACY' OR POSITION('@' IN username) = 0
```

4. 非 LEGACY 的 email、验证状态和规范化唯一约束保持原设计。
5. 不增加补偿 migration，不删除或重建任何数据库或 volume。
6. 修改 V4 前先在当前 PowerShell 会话定义全局的 `Invoke-GradleTestInEphemeralPostgresSchema`；从本步骤起到 Task 6 完成，所有 PostgreSQL/Spring/Flyway 集成测试都经该函数运行。

### 验证命令

```powershell
$ExitCode = Invoke-GradleTestInEphemeralPostgresSchema -GradleArgs @(
    "test",
    "--tests",
    "com.example.app.migration.AuthenticationMigrationTest"
)
if ($ExitCode -ne 0) { throw "AuthenticationMigrationTest failed" }
git diff --exit-code -- src/main/resources/db/migration/V1__Init_Schema.sql `
  src/main/resources/db/migration/V2__Add_Income_Categories.sql `
  src/main/resources/db/migration/V3__Add_Budget_Table.sql
rg -n "flyway\.clean|clean-disabled\s*[:=]\s*false|flyway\s+repair" src/test
git diff --check
```

### 预期结果

- 新 V4 在函数创建的随机临时默认 Schema 中成功运行。
- `AuthenticationMigrationTest` 内部的 V1–V3 历史升级 Schema 继续随机创建和删除，空库 V1–V4 与 V3→V4 均通过。
- `Alice`、`alice` 和带 `@` 的旧用户名均迁移为不同 `legacy:<userId>`。
- bills、budgets、categories 与用户 ID 关系不变。
- `postgres-test` public Schema 中的旧 V4 不被校验、repair 或修改。
- V1–V3 无差异，`postgres-dev`/`postgres-test` volume 均未删除或重建。

### 停止条件

- V4 无法在不改 V1–V3 的情况下兼容历史结构。
- 测试要求连接开发数据库或删除已有 volume。
- 历史 ID、原始 username 或业务外键发生变化。
- 临时默认 Schema 未创建/清理成功，或测试启动触及 public Schema 的旧 V4 history。

### 建议提交

```text
fix: make authentication migration legacy compatible
```

---

## Task 3：加固认证配置、RSA 与 SMTP

### 目标

在应用监听端口前拒绝弱 RSA、重复 kid 和过短的两个现有 Pepper；为 SMTP 设置有限 timeout 和不泄密的错误遥测。Refresh Token SHA-256 实现保持原样。

### 文件范围

先修改测试：

- `backend/src/test/kotlin/com/example/app/security/AuthConfigurationTest.kt`
- `backend/src/test/kotlin/com/example/app/service/SmtpEmailSenderTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/AuthRegistrationApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/AuthenticationSecretLeakTest.kt`
- `backend/src/test/resources/application-test.yml`

再修改生产文件：

- `backend/src/main/kotlin/com/example/app/config/AuthProperties.kt`
- `backend/src/main/kotlin/com/example/app/security/JwtKeyMaterial.kt`
- `backend/src/main/kotlin/com/example/app/service/SmtpEmailSender.kt`
- `backend/src/main/kotlin/com/example/app/service/AuthService.kt`
- `backend/src/main/resources/application.yml`

计划新增：

- `backend/src/main/kotlin/com/example/app/exception/EmailDeliveryException.kt`
- `backend/src/main/kotlin/com/example/app/service/EmailDeliveryFailureReporter.kt`

只读回归：

- `backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- `backend/src/test/kotlin/com/example/app/auth/RefreshTokenApiTest.kt`

### 先写的失败测试

使用 Task 1 的配置/SMTP 契约，并增加：

- `JwtKeyMaterialLoader` 在构造 Map 前拒绝重复 kid。
- 活动私钥和每个受信任公钥分别校验 `modulus.bitLength() >= 2048`。
- Pepper 长度按 `toByteArray(Charsets.UTF_8).size` 计算，不按字符数。
- `AUTH_CODE_PEPPER` 和 `AUTH_RATE_LIMIT_PEPPER` 不能引用同一值。
- SMTP exception 分类不保留原始异常 message。
- 注册同步邮件失败仍返回原有 503 `EMAIL_DELIVERY_UNAVAILABLE`，用户和 challenge 保留。
- Refresh Token 数据库摘要仍等于 `SHA-256(ASCII(secret))`。

### 最小实现

1. `AuthProperties.validate` 增加：
   - 两个现有 Pepper 各至少 32 UTF-8 字节。
   - 两者值不得相同，不得互相回退。
   - SMTP connection/read/write timeout 默认 5000ms，合法范围 1–30000ms。
2. `application.yml` 使用现有 Spring Mail 属性：

```yaml
spring.mail.properties.mail.smtp.connectiontimeout: ${SPRING_MAIL_PROPERTIES_MAIL_SMTP_CONNECTIONTIMEOUT:5000}
spring.mail.properties.mail.smtp.timeout: ${SPRING_MAIL_PROPERTIES_MAIL_SMTP_TIMEOUT:5000}
spring.mail.properties.mail.smtp.writetimeout: ${SPRING_MAIL_PROPERTIES_MAIL_SMTP_WRITETIMEOUT:5000}
```

3. `JwtKeyMaterialLoader.load` 在 `associate` 前检查 kid 唯一性，再解析并校验私钥和所有公钥位数。
4. `EmailDeliveryException` 只携带固定异常类别，不携带邮箱、验证码、正文或原始 message。
5. `SmtpEmailSender` 分类 connection/read/write timeout、认证、transport、message build 和 unknown；不记录原异常。
6. `EmailDeliveryFailureReporter` 只记录随机事件 ID、动作和异常类别。`AuthService.register` 继续同步发送并用该 reporter 记录失败。
7. 不修改 `SessionTokenService.sha256`、Refresh Token 格式、轮换或测试期望，不增加新的 Pepper 配置。

### 验证命令

`AuthConfigurationTest` 与 `SmtpEmailSenderTest` 是不启动 PostgreSQL/Flyway 的纯单元测试，直接运行；三个带 `@PostgresIntegrationTest` 的认证 API 测试逐个使用临时 Schema：

```powershell
.\gradlew.bat test --tests "com.example.app.security.AuthConfigurationTest"
.\gradlew.bat test --tests "com.example.app.service.SmtpEmailSenderTest"
foreach ($TestClass in @(
    "com.example.app.auth.AuthRegistrationApiTest",
    "com.example.app.auth.AuthenticationSecretLeakTest",
    "com.example.app.auth.RefreshTokenApiTest"
)) {
    $ExitCode = Invoke-GradleTestInEphemeralPostgresSchema -GradleArgs @(
        "test",
        "--tests",
        $TestClass
    )
    if ($ExitCode -ne 0) { throw "$TestClass failed" }
}
rg -n "REFRESH_TOKEN_PEPPER|refresh-token-pepper" src/main src/test
rg -n "MessageDigest\.getInstance\\(\"SHA-256\"\\)|secretHash = sha256" `
  src/main/kotlin/com/example/app/service/SessionTokenService.kt
git diff --check
```

### 预期结果

- 弱 RSA、重复 kid、短或复用 Pepper 均在启动前失败。
- 两个现有 Pepper 都至少 32 UTF-8 字节。
- SMTP 三类 timeout 为 5000ms 默认值并限制在 1–30000ms。
- 日志不含测试邮箱、code、正文、原始异常 message 或秘密。
- 注册仍同步；Refresh Token 仍为 SHA-256 且既有 Token 不失效。

### 停止条件

- 修复要求新增 Refresh Token Pepper 或改变摘要算法。
- 安全日志只能通过记录原异常 message、邮件地址或正文才能实现。
- 需要真实 SMTP 验证。
- 任一认证 API 集成测试绕过临时 Schema 函数或触及 public Schema。

### 建议提交

```text
fix: harden authentication configuration and smtp
```

---

## Task 4：实现 IP 优先限流与 Bucket 清理

### 目标

先在独立短事务中消费并提交 IP Bucket；IP 拒绝后不计算 subject HMAC、不访问 subject Repository。增加并发安全、fail-closed 的过期 Bucket 有界清理。

### 文件范围

先修改/新增测试：

- `backend/src/test/kotlin/com/example/app/rate/PostgresAuthRateLimiterTest.kt`
- `backend/src/test/kotlin/com/example/app/rate/AuthRateLimitCleanupIntegrationTest.kt`
- `backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`

再修改生产文件：

- `backend/src/main/kotlin/com/example/app/service/PostgresAuthRateLimiter.kt`
- `backend/src/main/kotlin/com/example/app/repository/AuthRateLimitBucketRepository.kt`

计划新增：

- `backend/src/main/kotlin/com/example/app/service/AuthRateLimitKeyHasher.kt`
- `backend/src/main/kotlin/com/example/app/service/AuthRateLimitBucketTransaction.kt`
- `backend/src/main/kotlin/com/example/app/service/AuthRateLimitCleanupJob.kt`

### 先写的失败测试

- IP 拒绝后 `AuthRateLimitKeyHasher` 没有收到 subject，`AuthRateLimitBucketTransaction` 没有收到 subject dimension。
- subject 拒绝后 IP Bucket 的计数已经提交。
- 20 个随机注册 subject 达到 IP 上限后，第 21 个随机 subject 不产生数据库行。
- 多线程消费同一 IP/subject 不越阈值。
- Repository/事务异常返回通用 503 `AUTH_RATE_LIMIT_UNAVAILABLE`，绝不 allow。
- 清理每批最多 100、每次最多 20 批或 5 秒；未过期行保留。
- 两个清理实例并发时通过 `FOR UPDATE SKIP LOCKED` 等价语义处理不同候选。

### 最小实现

1. `PostgresAuthRateLimiter.check` 固定顺序：

```text
HMAC(IP)
REQUIRES_NEW consume IP and commit
if denied -> 429
HMAC(subject)
REQUIRES_NEW consume subject and commit
if denied -> 429
```

2. `AuthRateLimitKeyHasher` 是独立可 spy Bean，使测试能证明 IP 拒绝后没有 subject HMAC。
3. `AuthRateLimitBucketTransaction` 是独立 Spring Bean；其公开 `consume` 和 `deleteExpiredBatch` 使用 `@Transactional(propagation = REQUIRES_NEW)`。
4. `PostgresAuthRateLimiter` 必须通过注入的 `AuthRateLimitBucketTransaction` 调用代理方法，不能在自身 private/self-invoked 方法上添加 `REQUIRES_NEW`。
5. 本任务固定使用上述独立事务 Bean 和 Spring 代理，不再增加第二套 `TransactionTemplate` 路径；不能依赖同类自调用。
6. `JdbcAuthRateLimitBucketRepository` 增加过期候选的 CTE delete，按 `expires_at` 和完整主键排序，使用 `FOR UPDATE SKIP LOCKED`，一次最多 100。
7. `AuthRateLimitCleanupJob` 每 15 分钟运行，循环最多 20 批或 5 秒；每批经过事务 bean。空批、少于 100 行、异常或任一上限到达即停止。
8. 清理日志只含随机事件 ID、批次、数量、耗时和异常类别，不含 key。

### 验证命令

两个 PostgreSQL 限流测试使用临时 Schema；`GlobalExceptionHandlerTest` 是不加载数据库的 Web MVC slice，直接运行：

```powershell
foreach ($TestClass in @(
    "com.example.app.rate.PostgresAuthRateLimiterTest",
    "com.example.app.rate.AuthRateLimitCleanupIntegrationTest"
)) {
    $ExitCode = Invoke-GradleTestInEphemeralPostgresSchema -GradleArgs @(
        "test",
        "--tests",
        $TestClass
    )
    if ($ExitCode -ne 0) { throw "$TestClass failed" }
}
.\gradlew.bat test --tests "com.example.app.exception.GlobalExceptionHandlerTest"
rg -n "@Transactional" src/main/kotlin/com/example/app/service/AuthRateLimit*
rg -n "FOR UPDATE SKIP LOCKED" src/main
git diff --check
```

### 预期结果

- IP 先消费并独立提交；IP 拒绝时 subject 计算和写入均为零。
- 随机账号存储增长被 IP 阈值界定。
- 并发不能绕过阈值，数据库故障 fail-closed。
- Bucket 清理是有界多批循环，每批独立事务并支持多实例。

### 停止条件

- `REQUIRES_NEW` 只能通过同类 private/self-invoked 方法实现。
- IP 和 subject 无法形成两个独立提交。
- 清理需要无界循环、长事务、Redis 或全表锁。
- PostgreSQL 限流或清理测试无法在随机临时 Schema 中运行。

### 建议提交

```text
fix: enforce ip-first authentication rate limits
```

---

## Task 5：异步化忘记密码与重发验证邮件

### 目标

让两个防枚举端点的 HTTP 线程只执行 DTO、规范化、统一限流和有界入队；账号查询、challenge 更新和邮件发送全部在后台，注册邮件保持同步。

### 文件范围

先修改/新增测试：

- `backend/src/test/kotlin/com/example/app/auth/AuthAsyncMailApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/AuthEmailVerificationApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/PasswordFlowApiTest.kt`
- `backend/src/test/kotlin/com/example/app/service/AuthMailTaskDispatcherTest.kt`
- `backend/src/test/kotlin/com/example/app/support/FakeEmailSender.kt`
- `backend/src/test/kotlin/com/example/app/support/TestAuthConfiguration.kt`

计划新增测试支持：

- `backend/src/test/kotlin/com/example/app/support/TestAuthMailTaskDispatcher.kt`

再修改生产文件：

- `backend/src/main/kotlin/com/example/app/config/AuthProperties.kt`
- `backend/src/main/kotlin/com/example/app/service/AuthService.kt`
- `backend/src/main/kotlin/com/example/app/service/PasswordService.kt`
- `backend/src/main/resources/application.yml`
- `backend/src/test/resources/application-test.yml`

计划新增生产文件：

- `backend/src/main/kotlin/com/example/app/config/AuthMailExecutorConfiguration.kt`
- `backend/src/main/kotlin/com/example/app/service/AuthMailTaskDispatcher.kt`
- `backend/src/main/kotlin/com/example/app/service/AuthMailTaskProcessor.kt`

复用且不改变接口：

- `backend/src/main/kotlin/com/example/app/service/EmailSender.kt`
- `backend/src/main/kotlin/com/example/app/service/EmailDeliveryFailureReporter.kt`
- `backend/src/main/kotlin/com/example/app/controller/AuthController.kt`

### 先写的失败测试

- 存在、缺失和状态不允许的账号都先返回相同 202；受控 dispatcher 执行前没有用户/challenge/SMTP 调用。
- dispatcher 执行后，符合条件账号创建 challenge 并由 Fake 发信；空任务进入相同 processor/事务入口但不写入、不发信。
- 队列已满或 shutdown 后，存在与不存在账号均返回完全相同的 503 `AUTH_ASYNC_UNAVAILABLE`。
- 线程名以 `auth-mail-` 开头；固定 4 个 worker、队列 256。
- `CallerRunsPolicy`、公共线程池和无界队列均不存在。
- barrier/latch 控制队列占满、后台开始、事务提交和邮件发送；测试源码不使用固定 sleep。
- 后台数据库或邮件失败不改变已经返回的 202，只形成安全遥测。
- 注册仍在请求流程同步调用 `EmailSender`，失败仍为 `EMAIL_DELIVERY_UNAVAILABLE`。

### 最小实现

1. `AuthProperties` 增加有界邮件任务配置，默认：
   - `threads=4`
   - `queueCapacity=256`
   - `threadNamePrefix=auth-mail-`
   - `shutdownAwaitSeconds=10`
   - 线程数、容量和关闭等待均必须为正数。
   - 环境变量固定为 `AUTH_MAIL_TASK_THREADS`、`AUTH_MAIL_TASK_QUEUE_CAPACITY`、`AUTH_MAIL_TASK_THREAD_NAME_PREFIX`、`AUTH_MAIL_TASK_SHUTDOWN_AWAIT_SECONDS`。
2. `AuthMailExecutorConfiguration` 创建 bean 名 `authMailTaskExecutor` 的专用 `ThreadPoolTaskExecutor`：
   - core/max 都为 4；
   - queue 为 256；
   - `AbortPolicy` 拒绝；
   - 等待关闭 10 秒；
   - 禁止 `CallerRunsPolicy`、common pool 和无界队列。
3. `AuthMailTaskDispatcher` 只负责把统一 task 提交到专用执行器；`RejectedExecutionException` 转换为 503 `AUTH_ASYNC_UNAVAILABLE` 和固定通用消息。
4. `AuthService.resendVerification` 与 `PasswordService.forgotPassword` 固定顺序：

```text
DTO 已由 Controller 校验
normalize email
AuthRateLimiter.check
dispatcher.enqueue
return
```

请求线程不调用 `UserRepository`、`AuthChallengeRepository`、`AuthChallengeService` 或 `EmailSender`。
5. `AuthMailTaskProcessor` 是独立 Spring Bean，并持有专用于后台邮件任务的 `TransactionTemplate`；该模板固定设置 `PROPAGATION_REQUIRES_NEW`，完成用户查询、状态检查、旧 challenge 失效和新 challenge 创建，不依赖 `@Transactional` 自调用。
6. 后台事务提交后才调用 `EmailSender`；SMTP 不在数据库事务中。
7. 空任务进入相同 processor 和事务入口，查询无结果后提交空分支，不写 challenge、不发邮件。
8. 后台失败通过 `EmailDeliveryFailureReporter` 记录随机事件 ID、动作和异常类别；不自动重试，不改变 202。
9. `AuthService.register` 保持同步发信，不通过 dispatcher。
10. `TestAuthMailTaskDispatcher` 只位于 test source set，以 `@Primary` 覆盖接口，提供 `runNext`、`runAll`、`reject` 和 latch，不进入生产代码。

### 验证命令

`AuthMailTaskDispatcherTest` 是使用受控执行器且不启动 PostgreSQL/Flyway 的纯单元测试，直接运行；四个认证 API 集成测试逐个使用临时 Schema：

```powershell
.\gradlew.bat test --tests "com.example.app.service.AuthMailTaskDispatcherTest"
foreach ($TestClass in @(
    "com.example.app.auth.AuthAsyncMailApiTest",
    "com.example.app.auth.AuthEmailVerificationApiTest",
    "com.example.app.auth.PasswordFlowApiTest",
    "com.example.app.auth.AuthRegistrationApiTest"
)) {
    $ExitCode = Invoke-GradleTestInEphemeralPostgresSchema -GradleArgs @(
        "test",
        "--tests",
        $TestClass
    )
    if ($ExitCode -ne 0) { throw "$TestClass failed" }
}
rg -n "CallerRunsPolicy|ForkJoinPool|newCachedThreadPool|LinkedBlockingQueue\\(\\)" src/main
rg -n "Thread\.sleep|TimeUnit\\..*sleep" src/test/kotlin/com/example/app/auth/AuthAsyncMailApiTest.kt `
  src/test/kotlin/com/example/app/service/AuthMailTaskDispatcherTest.kt
git diff --check
```

### 预期结果

- 入队成功统一 202；队列满/关闭统一 503，不泄漏账号存在性。
- 请求线程不查账号、不建 challenge、不调用 SMTP。
- 后台事务独立，提交后才发信；空任务不写库、不发信。
- 注册邮件继续同步；密码重置成功仍不自动登录。

### 停止条件

- 需要 `CallerRunsPolicy`、公共线程池、无界队列、Redis、Outbox 或真实 SMTP。
- 后台事务只能依赖同类自调用 `@Transactional`。
- 账号查询或 SMTP 仍发生在 HTTP 请求线程。
- 队列拒绝响应因账号是否存在而不同。
- 任一带 PostgreSQL/Flyway 上下文的异步 API 测试绕过临时 Schema 函数。

### 建议提交

```text
fix: dispatch recovery mail work asynchronously
```

---

## Task 6：实现有界认证清理与 Budget 删除语义

### 目标

把 Token/Session 清理改为有界多批循环和独立事务；让 Budget 删除以受影响行数区分成功与统一 404。

### 文件范围

先修改测试：

- `backend/src/test/kotlin/com/example/app/auth/TokenCleanupIntegrationTest.kt`
- `backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`
- `backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`
- `backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`

再修改生产文件：

- `backend/src/main/kotlin/com/example/app/service/TokenCleanupJob.kt`
- `backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- `backend/src/main/kotlin/com/example/app/repository/RefreshTokenRepository.kt`
- `backend/src/main/kotlin/com/example/app/repository/AuthSessionRepository.kt`
- `backend/src/main/kotlin/com/example/app/repository/BudgetRepository.kt`
- `backend/src/main/kotlin/com/example/app/service/BudgetService.kt`

计划新增：

- `backend/src/main/kotlin/com/example/app/service/AuthenticationStateCleanupBatch.kt`

成功响应保持不改：

- `backend/src/main/kotlin/com/example/app/controller/BudgetController.kt`

### 先写的失败测试

- Token/Session 调度跨多批删除，单批不超过 100。
- 第 20 批后停止；5 秒预算先到时停止；批次异常后不重试或继续。
- 每批独立事务：后续批失败不回滚前面已提交批次。
- 多实例候选锁使用 `SKIP LOCKED` 等价语义。
- `ACTIVE`/`USED`/`REVOKED` 在原始 `expiresAt` 前保留；前驱先于后继；Session 最后删除。
- Budget 成功删除完整断言 200 与 `{"message":"Budget deleted"}`。
- 当前用户无目标与跨用户目标的 body/status/code/message 完全一致。
- Transaction/Budget 其他成功结构不改变。

### 最小实现

1. `AuthenticationStateCleanupBatch` 是独立 Spring Bean，公开 `cleanBatch(now, batchSize)` 使用 `REQUIRES_NEW`；`TokenCleanupJob` 通过代理调用它。
2. 不在 `TokenCleanupJob` 自身 private/self-invoked 方法上依赖 `@Transactional`。
3. `TokenCleanupJob` 每小时触发，一次最多 20 批或 5 秒；每批 100。空批、少于 100、失败或任一上限到达即停止。
4. `RefreshTokenRepository` 和 `AuthSessionRepository` 的候选查询使用稳定顺序与 `FOR UPDATE SKIP LOCKED` 等价语义。
5. 保持：
   - Token 原始 `expiresAt` 不改写；
   - 只删除已过期前驱，不级联未到期后继；
   - 关联 Token 全部清理后才删除撤销/过期 Session。
6. `BudgetRepository.deleteByUser_IdAndCategoryName` 返回 `Long` 受影响行数。
7. `BudgetService.deleteBudget` 对 0 行抛出 404 `RESOURCE_NOT_FOUND`，不做全局查询或第二次所有权查询。
8. `BudgetController.delete` 对 1 行继续返回当前 200 与 `{"message":"Budget deleted"}`。

### 验证命令

本任务四个测试都会访问 PostgreSQL 或启动带 Flyway 的 Spring 上下文，全部逐个使用临时 Schema：

```powershell
foreach ($TestClass in @(
    "com.example.app.auth.TokenCleanupIntegrationTest",
    "com.example.app.BudgetApiTest",
    "com.example.app.auth.BusinessOwnershipIsolationTest",
    "com.example.app.TransactionApiTest"
)) {
    $ExitCode = Invoke-GradleTestInEphemeralPostgresSchema -GradleArgs @(
        "test",
        "--tests",
        $TestClass
    )
    if ($ExitCode -ne 0) { throw "$TestClass failed" }
}
rg -n "@Transactional" src/main/kotlin/com/example/app/service/AuthenticationStateCleanupBatch.kt `
  src/main/kotlin/com/example/app/service/TokenCleanupJob.kt
rg -n "FOR UPDATE SKIP LOCKED" src/main/kotlin/com/example/app/repository
git diff --check
```

### 预期结果

- 清理有界、多批、每批独立提交；失败不产生长事务或无限循环。
- Refresh Token 保留、自引用和 Session 后置语义不变。
- Budget 成功契约不变；不存在和跨用户目标不可区分。
- Transaction/Budget 既有成功结构测试通过。

### 停止条件

- 清理需要修改 Token 原始到期时间、级联删除未到期 Token 或先删 Session。
- 独立事务只能通过同类自调用实现。
- Budget 404 需要先全局查询并区分其他用户所有权。
- Token、Budget、所有权或 Transaction 集成测试绕过临时 Schema 函数。

### 建议提交

```text
fix: bound authentication cleanup and budget deletion
```

---

## Task 7：完整测试并安全重建本地数据库

### 目标

所有代码、测试和 Task 2–6 提交完成后，严格验证临时 Schema 已全部清理、Compose 项目及 volume 归属，只在本任务重建本项目 dev/test 数据库，再完成 migration、双轮测试、双轮启动、health 和负向启动验收。Task 7 是整个计划唯一允许删除 dev/test volume 的阶段。

### 文件范围

- 本任务不修改或提交文件。
- 任一验收失败，停止本任务，回到责任 Task 修复其列出的文件并重新运行该 Task；不得在本任务扩大为 catch-all 改动。
- 当前用户已确认 `postgres-dev` 没有需要保留的数据，但仍必须完成下列归属门禁。

### 前置门禁

1. Task 2–6 的代码、测试和提交全部完成。
2. 工作区干净。
3. 当前 shell 已安全注入既有 `DB_*`、`TEST_DB_*`、JWT、两个 Pepper 和 SMTP 测试配置；只检查变量存在，不输出值。
4. `TEST_DB_URL` 已由临时函数恢复为实施开始时的正常值，严格指向 `localhost`/`127.0.0.1:15433/account_book_test`，且不含 `currentSchema`；不得打印该值。
5. Task 2–6 每次临时 Schema 的创建/删除输出均成对成功，没有 URL 恢复或清理异常。
6. 不调用注册、重发或忘记密码端点，不连接真实 SMTP。

### 严格重建顺序与证据

#### 1. 用 Compose config 验证项目、服务和逻辑 volume

```powershell
$RepoRoot = (git rev-parse --show-toplevel).Trim()
Set-Location $RepoRoot
docker compose config --quiet
$ComposeConfig = (docker compose config --format json | ConvertFrom-Json)
$ComposeProject = $ComposeConfig.name
$ServiceNames = @($ComposeConfig.services.PSObject.Properties.Name)
$VolumeKeys = @($ComposeConfig.volumes.PSObject.Properties.Name)
$ActualServices = (@($ServiceNames | Sort-Object) -join ",")
$ActualVolumes = (@($VolumeKeys | Sort-Object) -join ",")

if ($ActualServices -ne "postgres-dev,postgres-test") { throw "Unexpected Compose services" }
if ($ActualVolumes -ne "postgres_dev_data,postgres_test_data") { throw "Unexpected Compose volumes" }
```

不得输出 `$ComposeConfig` 或任何 `.services.*.environment` 内容。

#### 2. 验证正常 TEST_DB_URL、postgres-test 归属及无残留临时 Schema

```powershell
foreach ($Name in @("TEST_DB_URL", "TEST_DB_USERNAME", "TEST_DB_PASSWORD")) {
    if (-not (Test-Path "Env:$Name") -or
        [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($Name, "Process"))) {
        throw "Required test database environment variable is missing"
    }
}
$NormalTestDbUrl = [Environment]::GetEnvironmentVariable("TEST_DB_URL", "Process")
$NormalTestDbUsername = [Environment]::GetEnvironmentVariable("TEST_DB_USERNAME", "Process")
if ($NormalTestDbUsername -cne "account_book_test" -or
    $NormalTestDbUrl -notmatch '(?i)^jdbc:postgresql://(?:localhost|127\.0\.0\.1):15433/account_book_test(?:\?[^#]*)?$' -or
    $NormalTestDbUrl -match '(?i)(?:[?&])currentSchema=') {
    throw "TEST_DB_URL was not restored to the approved normal value"
}

$TestContainerId = (& docker compose ps -q postgres-test 2>$null | Out-String).Trim()
if ([string]::IsNullOrWhiteSpace($TestContainerId)) {
    throw "postgres-test container is not running"
}
$TestLabels = ((& docker inspect $TestContainerId `
    --format "{{json .Config.Labels}}" 2>$null | Out-String).Trim() | ConvertFrom-Json)
$TestHealth = (& docker inspect $TestContainerId `
    --format "{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}" 2>$null | Out-String).Trim()
if ($TestLabels.'com.docker.compose.project' -cne $ComposeProject -or
    $TestLabels.'com.docker.compose.service' -cne "postgres-test" -or
    $TestHealth -cne "healthy") {
    throw "postgres-test ownership or health verification failed"
}

$ResidualSchemas = @(
    & docker compose exec -T postgres-test psql `
        -v ON_ERROR_STOP=1 -U account_book_test -d account_book_test -Atc `
        "SELECT nspname FROM pg_namespace WHERE nspname ~ '^auth_audit_[0-9a-f]{32}$' ORDER BY nspname" `
        2>$null |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
)
if ($LASTEXITCODE -ne 0) { throw "Unable to inspect ephemeral schema residue" }
if ($ResidualSchemas.Count -ne 0) {
    throw "Ephemeral auth_audit schema residue exists; stop and investigate without broad deletion"
}
```

该检查只读取固定测试数据库的 Schema 名，不修改数据库。发现任何 `auth_audit_*` 残留时立即停止并调查对应的函数运行记录；不得在 Task 7 用扩大正则、批量 DROP、Flyway repair/clean 或提前 volume 删除来掩盖清理失败。

#### 3. 用 Docker Compose 标签验证实际 volume 专属归属

```powershell
$ExpectedKeys = @("postgres_dev_data", "postgres_test_data")
$ProjectVolumes = @(docker volume ls `
  --filter "label=com.docker.compose.project=$ComposeProject" `
  --format "{{.Name}}")

if ($ProjectVolumes.Count -ne 2) { throw "Compose project volume count is not exactly two" }

$VerifiedVolumes = foreach ($VolumeName in $ProjectVolumes) {
    $Labels = (docker volume inspect $VolumeName --format "{{json .Labels}}" | ConvertFrom-Json)
    if ($Labels.'com.docker.compose.project' -ne $ComposeProject) { throw "Volume project label mismatch" }
    if ($Labels.'com.docker.compose.volume' -notin $ExpectedKeys) { throw "Unexpected project volume" }
    [pscustomobject]@{
        Name = $VolumeName
        Project = $Labels.'com.docker.compose.project'
        LogicalName = $Labels.'com.docker.compose.volume'
    }
}

$VerifiedVolumes | Sort-Object LogicalName | Format-Table
```

证据只显示 volume 名、Compose project 标签和逻辑 volume 标签。无法证明两个 volume 均专属于本项目时立即停止，不停止容器、不删除任何资源。

#### 4. 只停止并删除已验证的 dev/test 容器和 volume

```powershell
docker compose stop postgres-dev postgres-test
docker compose rm -f postgres-dev postgres-test
docker volume rm -- $VerifiedVolumes.Name
```

禁止使用无范围的 `docker compose down -v`，禁止操作 `$VerifiedVolumes` 以外的 volume。

#### 5. 重建并验证两个数据库 healthy

```powershell
docker compose up -d postgres-dev postgres-test
docker compose ps postgres-dev postgres-test

$Deadline = [DateTime]::UtcNow.AddMinutes(2)
do {
    $Rows = @(docker compose ps --format json | ConvertFrom-Json)
    $Ready = @($Rows | Where-Object {
        $_.Service -in @("postgres-dev", "postgres-test") -and $_.Health -eq "healthy"
    }).Count -eq 2
    if (-not $Ready) { Start-Sleep -Seconds 1 }
} until ($Ready -or [DateTime]::UtcNow -ge $Deadline)
if (-not $Ready) { throw "postgres-dev/postgres-test did not become healthy" }
```

重建后再次执行标签检查，证据必须仍只有同一 Compose 项目的两个预期 volume。此后所有测试恢复使用已经验证的正常 `TEST_DB_URL`，不得再附加 `currentSchema`。

#### 安全 bootRun/health 辅助函数

后续 dev 迁移和两轮启动统一使用以下 PowerShell 函数。日志只写入 `$env:TEMP`，函数退出前扫描已注入秘密是否泄漏并删除日志；不得输出日志原文：

```powershell
function Invoke-BackendHealthCycle {
    param(
        [Parameter(Mandatory = $true)]
        [int] $Port
    )

    $BackendRoot = Join-Path $RepoRoot "backend"
    $RunId = [Guid]::NewGuid().ToString("N")
    $StdoutPath = Join-Path $env:TEMP "auth-audit-$RunId.stdout.log"
    $StderrPath = Join-Path $env:TEMP "auth-audit-$RunId.stderr.log"
    $TempRoot = [IO.Path]::GetFullPath($env:TEMP).TrimEnd('\') + '\'
    foreach ($Path in @($StdoutPath, $StderrPath)) {
        if (-not [IO.Path]::GetFullPath($Path).StartsWith($TempRoot, [StringComparison]::OrdinalIgnoreCase)) {
            throw "Boot log path is outside TEMP"
        }
    }

    $Process = Start-Process `
        -FilePath (Join-Path $BackendRoot "gradlew.bat") `
        -ArgumentList @("bootRun", "--args=--server.port=$Port") `
        -WorkingDirectory $BackendRoot `
        -WindowStyle Hidden `
        -RedirectStandardOutput $StdoutPath `
        -RedirectStandardError $StderrPath `
        -PassThru

    try {
        $Health = $null
        for ($Attempt = 0; $Attempt -lt 120; $Attempt++) {
            if ($Process.HasExited) { break }
            try {
                $Health = Invoke-WebRequest `
                    -Method Get `
                    -Uri "http://localhost:$Port/api/health" `
                    -UseBasicParsing `
                    -TimeoutSec 2
                if ($Health.StatusCode -eq 200) { break }
            } catch {
                $Health = $null
            }
            Start-Sleep -Seconds 1
        }
        if ($null -eq $Health -or $Health.StatusCode -ne 200) {
            throw "Backend health did not reach HTTP 200"
        }
        [pscustomobject]@{ Port = $Port; StatusCode = $Health.StatusCode }
    } finally {
        if (-not $Process.HasExited) {
            Stop-Process -Id $Process.Id
            $Process.WaitForExit(30000) | Out-Null
        }
        if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
            throw "Backend port remained listening after shutdown"
        }

        $LogText = @(
            if (Test-Path -LiteralPath $StdoutPath) { Get-Content -LiteralPath $StdoutPath -Raw }
            if (Test-Path -LiteralPath $StderrPath) { Get-Content -LiteralPath $StderrPath -Raw }
        ) -join "`n"
        foreach ($SecretName in @(
            "DB_PASSWORD",
            "TEST_DB_PASSWORD",
            "AUTH_JWT_PRIVATE_KEY_PKCS8",
            "AUTH_CODE_PEPPER",
            "AUTH_RATE_LIMIT_PEPPER",
            "SMTP_PASSWORD"
        )) {
            $SecretValue = [Environment]::GetEnvironmentVariable($SecretName)
            if (-not [string]::IsNullOrEmpty($SecretValue) -and $LogText.Contains($SecretValue)) {
                throw "Boot log contains a protected value"
            }
        }
        Remove-Item -LiteralPath $StdoutPath, $StderrPath -Force -ErrorAction SilentlyContinue
    }
}
```

#### 6. 迁移 dev/test 并验证 V1–V4 各一条成功记录

先以安全注入的 dev 配置启动一次后端在临时端口 `18080`，只调用 health，使 Flyway 迁移 dev；正常停止。随后使用正常且不含 `currentSchema` 的 `TEST_DB_URL` 运行 migration 目标测试，使全新的 test public Schema 和测试内部随机 Schema 完成验证：

```powershell
Invoke-BackendHealthCycle -Port 18080
Set-Location (Join-Path $RepoRoot "backend")
.\gradlew.bat test --tests "com.example.app.migration.AuthenticationMigrationTest"
```

dev 临时启动不调用邮件端点。

查询两个数据库的 Flyway history：

```powershell
Set-Location $RepoRoot
docker compose exec -T postgres-dev psql -U account_book_dev -d account_book -Atc `
  "SELECT version || ':' || success || ':' || COUNT(*) FROM flyway_schema_history WHERE version IN ('1','2','3','4') GROUP BY version, success ORDER BY version"
docker compose exec -T postgres-test psql -U account_book_test -d account_book_test -Atc `
  "SELECT version || ':' || success || ':' || COUNT(*) FROM flyway_schema_history WHERE version IN ('1','2','3','4') GROUP BY version, success ORDER BY version"
```

两个输出都必须精确包含 `1:t:1`、`2:t:1`、`3:t:1`、`4:t:1`，且没有失败或重复记录。

#### 7. 连续运行两次完整后端测试

```powershell
Set-Location (Join-Path $RepoRoot "backend")
.\gradlew.bat test --rerun-tasks
.\gradlew.bat test --rerun-tasks
```

两次均必须 `BUILD SUCCESSFUL`，failures=0、errors=0；不得依赖执行顺序或残留数据。

#### 8. bootRun 两次并验证 health

```powershell
Invoke-BackendHealthCycle -Port 8080
Invoke-BackendHealthCycle -Port 8080
```

两轮都必须通过；第二轮 Flyway 只 validate，不重复执行 V4。

#### 9. 负向配置启动

在独立子进程中把 `AUTH_CODE_PEPPER` 设置为 31 UTF-8 字节，启动 `bootRun`：

```powershell
$SavedCodePepper = $env:AUTH_CODE_PEPPER
$NegativeRunId = [Guid]::NewGuid().ToString("N")
$NegativeOut = Join-Path $env:TEMP "auth-audit-negative-$NegativeRunId.stdout.log"
$NegativeErr = Join-Path $env:TEMP "auth-audit-negative-$NegativeRunId.stderr.log"
$NegativeProcess = $null
try {
    $env:AUTH_CODE_PEPPER = "1234567890123456789012345678901"
    $NegativeProcess = Start-Process `
        -FilePath (Join-Path $RepoRoot "backend\gradlew.bat") `
        -ArgumentList @("bootRun", "--args=--server.port=8080") `
        -WorkingDirectory (Join-Path $RepoRoot "backend") `
        -WindowStyle Hidden `
        -RedirectStandardOutput $NegativeOut `
        -RedirectStandardError $NegativeErr `
        -PassThru

    if (-not $NegativeProcess.WaitForExit(60000)) {
        Stop-Process -Id $NegativeProcess.Id
        throw "Negative configuration process did not fail within 60 seconds"
    }
    if ($NegativeProcess.ExitCode -eq 0) {
        throw "Negative configuration start unexpectedly succeeded"
    }
    if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) {
        throw "Port 8080 is listening after negative configuration start"
    }

    $NegativeLog = @(
        Get-Content -LiteralPath $NegativeOut -Raw -ErrorAction SilentlyContinue
        Get-Content -LiteralPath $NegativeErr -Raw -ErrorAction SilentlyContinue
    ) -join "`n"
    foreach ($ProtectedValue in @(
        $SavedCodePepper,
        $env:AUTH_RATE_LIMIT_PEPPER,
        $env:AUTH_JWT_PRIVATE_KEY_PKCS8,
        $env:DB_PASSWORD,
        $env:SMTP_PASSWORD
    )) {
        if (-not [string]::IsNullOrEmpty($ProtectedValue) -and $NegativeLog.Contains($ProtectedValue)) {
            throw "Negative boot log contains a protected value"
        }
    }
} finally {
    $env:AUTH_CODE_PEPPER = $SavedCodePepper
    if ($null -ne $NegativeProcess -and -not $NegativeProcess.HasExited) {
        Stop-Process -Id $NegativeProcess.Id
    }
    Remove-Item -LiteralPath $NegativeOut, $NegativeErr -Force -ErrorAction SilentlyContinue
}
```

进程必须在 60 秒内以非零退出，8080 不监听。安全日志只允许配置类别和拒绝原因，不得包含 key、Pepper、SMTP password、完整 JDBC URL 或真实环境值；finally 块恢复父 shell 原变量，不输出保存值。

### 验证证据

最终报告保存以下不含秘密的结果：

- Compose project 名、两个 service 名。
- 正常 `TEST_DB_URL` 已恢复且不含 `currentSchema` 的布尔检查结果；不记录 URL 本身。
- Task 2–6 临时 Schema 创建/删除记录成对成功，Task 7 前残留 Schema 数为 0。
- 删除前后两个 volume 的 name/project/logical-volume 标签。
- 删除和重建命令退出码。
- 两个容器的 healthy 状态。
- dev/test 的四条成功 Flyway version 记录。
- 两次完整测试摘要。
- 两次 bootRun health=200。
- 负向启动非零退出且 8080 未监听。

### 预期结果

- 只重建本项目 `postgres-dev`、`postgres-test` 及其两个专用 volume。
- 重建前没有残留 `auth_audit_*` Schema；重建后所有测试恢复使用全新 public Schema 的正常 URL。
- migration、两次完整测试、两次 bootRun 和 health 全部通过。
- 不连接或删除其他 Docker 项目资源，不连接真实 SMTP。

### 停止条件

- Compose config 不是两个预期 service 和两个预期逻辑 volume。
- 实际 volume 缺少或不匹配 `com.docker.compose.project` / `com.docker.compose.volume` 标签。
- 项目标签下存在多于或少于两个 volume。
- `TEST_DB_URL` 未恢复、含 `currentSchema`，或任一 Task 2–6 临时 Schema 缺少成对清理记录。
- 查询到任何 `auth_audit_*` 残留 Schema；此时只调查，不直接扩大删除范围。
- 任一容器不 healthy、migration history 重复/失败、完整测试或启动验收失败。
- 任何命令将影响其他项目、容器、网络或 volume。

### 建议提交

- 本任务是运行验收，不提交。

---

## Task 8：同步文档并完成最终范围验收

### 目标

只记录 Task 2–7 已经实现和验证的事实，清除不存在的 Category API 描述，并证明实施范围没有越界。

### 文件范围

修改：

- `README.md`
- `backend/README.md`
- `backend/.env.example`
- `docs/backend-architecture.md`

不得修改：

- 根 `.env.example`
- `AGENTS.md`
- `backend/AGENTS.md`
- 原认证设计、原实施计划和审计修复设计

### 先写的失败检查

```powershell
rg -n "Transaction、Budget、Category|Category API|分类.*API" `
  README.md backend/README.md docs/backend-architecture.md
rg -n "SPRING_MAIL_PROPERTIES_MAIL_SMTP_(CONNECTIONTIMEOUT|TIMEOUT|WRITETIMEOUT)" `
  backend/.env.example backend/README.md
rg -n "LEGACY_DEFAULT_USER_REMOVAL" README.md backend/README.md docs/backend-architecture.md
```

第一条应先命中不存在的 Category API/查询描述；第二条应先缺少完整 timeout 文档；发布门禁必须已经存在。

### 最小文档同步

1. `README.md`：记录异步 202/503、IP 优先、V4 本地重建门禁和实际验收结果；删除“Category 查询/API 已实现”的错误表述。
2. `backend/README.md`：记录有界执行器、SMTP timeout、异步失败与用户重试、限流/清理事务边界。
3. `backend/.env.example`：
   - 只加入两个现有 Pepper 的至少 32 UTF-8 字节说明和不可直接使用占位符；
   - 加入三项 Spring Mail timeout 变量，默认 5000、范围 1–30000；
   - 加入异步线程/队列/关闭配置的安全示例；
   - 不增加 Refresh Token Pepper，不写真实秘密。
4. `docs/backend-architecture.md`：记录后台任务、独立事务 bean/`TransactionTemplate`、IP 优先、`SKIP LOCKED` 清理和 Budget 404；删除不存在的 Category API 描述。
5. 保留 `LEGACY_DEFAULT_USER_REMOVAL`。

### 最终范围与安全检查

```powershell
$DESIGN_SHA = "719921a304483012534df8e51c82f22067385045"
$PLAN_PATH = "docs/superpowers/plans/2026-07-18-backend-authentication-audit-remediation-implementation-plan.md"
$IMPLEMENTATION_BASE_SHA = (git log -1 --format="%H" -- $PLAN_PATH).Trim()
$FINAL_HEAD = (git rev-parse HEAD).Trim()
$IMPLEMENTATION_RANGE = "${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}"

git merge-base --is-ancestor $DESIGN_SHA $IMPLEMENTATION_BASE_SHA
git diff --check $IMPLEMENTATION_RANGE
git diff --name-status $IMPLEMENTATION_RANGE
git diff --name-only $IMPLEMENTATION_RANGE -- android
git diff --exit-code $IMPLEMENTATION_RANGE -- compose.yaml
git diff --exit-code $IMPLEMENTATION_RANGE -- `
  backend/src/main/resources/db/migration/V1__Init_Schema.sql `
  backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql `
  backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql
git diff --name-only $IMPLEMENTATION_RANGE -- `
  docs/superpowers/specs/2026-07-18-backend-authentication-design.md `
  docs/superpowers/plans/2026-07-18-backend-authentication-implementation-plan.md `
  docs/superpowers/specs/2026-07-18-backend-authentication-audit-remediation-design.md

rg -n "REFRESH_TOKEN_PEPPER|refresh-token-pepper" `
  backend/src backend/.env.example README.md backend/README.md docs/backend-architecture.md
rg -n "MessageDigest\.getInstance\\(\"SHA-256\"\\)|secretHash = sha256" `
  backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt
rg -n "spring-data-redis|REDIS_" backend/build.gradle.kts backend/src
rg -n "LEGACY_DEFAULT_USER_REMOVAL" README.md backend/README.md docs/backend-architecture.md
git status --short --branch
```

预期：

- 设计是计划提交的祖先。
- Android/Room、`compose.yaml`、V1–V3、三个已确认设计/计划文档路径均无输出。
- Refresh Token 仍使用 SHA-256，仓库实施范围没有新增 Refresh Token Pepper。
- 没有 Redis 依赖或配置，没有 AI 或 Category API 新文件。
- `git diff --check` 通过，工作区最终干净。

### 验证命令

```powershell
.\gradlew.bat test --tests "com.example.app.auth.AuthenticationAcceptanceTest" `
  --tests "com.example.app.auth.AuthenticationSecretLeakTest" `
  --tests "com.example.app.TransactionApiTest" `
  --tests "com.example.app.BudgetApiTest"
git diff --check
```

### 停止条件

- 文档要求描述尚未通过 Task 7 验证的行为。
- 必须创建 Category API 才能使文档成立。
- 最终范围包含 Android、Room、Redis、AI、`compose.yaml` 或 V1–V3。
- 工作区不干净或任何秘密扫描失败。

### 建议提交

```text
docs: document authentication audit remediation
```

---

## 4. 阶段矩阵与提交拆分

| 阶段 | Task | 交付 | 建议提交 |
| --- | --- | --- | --- |
| 契约基线 | 1 | 全部审计问题的可解释失败测试 | `test: define authentication audit remediation contracts` |
| 数据兼容 | 2 | V4 LEGACY 历史兼容；启用临时默认 Schema | `fix: make authentication migration legacy compatible` |
| 配置与邮件安全 | 3 | RSA、两个 Pepper、SMTP timeout/日志；DB 测试隔离 | `fix: harden authentication configuration and smtp` |
| 限流安全 | 4 | IP 优先、独立事务、Bucket 清理；DB 测试隔离 | `fix: enforce ip-first authentication rate limits` |
| 防枚举异步化 | 5 | 有界队列、后台事务、统一 202/503；DB 测试隔离 | `fix: dispatch recovery mail work asynchronously` |
| 状态与业务语义 | 6 | Token/Session 多批清理、Budget 404；DB 测试隔离 | `fix: bound authentication cleanup and budget deletion` |
| 运行验收 | 7 | 临时 Schema 零残留门禁、唯一受控重建、migration、双轮测试/启动 | 不提交 |
| 文档与范围 | 8 | 实际文档事实与最终范围证据 | `docs: document authentication audit remediation` |

任务总数：8。正常情况下产生 7 个实施提交；Task 7 不制造空提交。若验收暴露实现缺陷，停止验收并回到责任 Task，使用该 Task 的文件范围和验证命令修复后再继续，不把修复混入文档提交。

## 5. 最终不可变验收

1. V4 使用 `legacy:<userId>`，历史 `Alice/alice` 和带 `@` 用户名可升级，V1–V3 不变。
2. 两个现有 Pepper 均至少 32 UTF-8 字节且用途隔离；RSA 均至少 2048 位，重复 kid 在 Map 前拒绝。
3. Refresh Token 仍保存 `SHA-256(ASCII(secret))`，不增加新的 Pepper，严格轮换与 Session 语义不变。
4. SMTP connection/read/write timeout 默认均为 5000ms、范围 1–30000ms；日志不泄密。
5. IP Bucket 先独立提交；IP 拒绝后无 subject HMAC、Repository 或存储写入。
6. 限流、Token 和 Session 清理均为有界多批循环，每批独立事务；不存在同类自调用事务假设。
7. 忘记密码和重发邮件请求线程只做 DTO、规范化、限流和入队；正常 202、队列拒绝 503。
8. 注册邮件保持同步；密码重置仍不自动登录。
9. Budget 删除成功仍为 200 和原响应，不存在与跨用户目标为不可区分的 404。
10. Task 1 是 V4 修改前最后一次 public Schema 测试；Task 2–6 的所有 PostgreSQL/Spring/Flyway 集成测试只使用正则受限、逐次清理的 `auth_audit_*` 临时默认 Schema，不 repair/clean public history。
11. Task 7 前不删除或重建 dev/test volume；Task 7 在正常 URL 已恢复、临时 Schema 零残留且 Compose/volume 归属验证通过后，作为唯一 volume 删除阶段执行。
12. migration、完整测试两次、bootRun 两次、health 和负向启动均通过。
13. Android、Room、Redis、AI、Category API、`compose.yaml` 和 V1–V3 零变更。
14. `LEGACY_DEFAULT_USER_REMOVAL` 发布门禁保留。
15. 所有提交留在 `feature/backend-auth`；不 push、不合并。
