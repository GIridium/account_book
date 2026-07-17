# 后端认证 Implementation Plan

> **执行方式：** 如果环境提供 `executing-plans` 或 `subagent-driven-development`，可以使用；如果没有这些技能，则严格按本计划顺序连续执行。缺少可选技能不能阻止实施，也不能成为跳过测试或安全门禁的理由。步骤使用 checkbox（`- [ ]`）跟踪。

**Goal:** 按已确认的 v2.1 设计，在 Kotlin/Spring Boot 后端实现注册、邮箱验证、登录、Session、Access/Refresh Token、密码流程、PostgreSQL 限流和用户级数据隔离。

**Architecture:** Spring Security 只在请求入口验证固定 RS256 的 15 分钟无状态 Access Token，并从 `sub` 建立当前用户上下文；认证状态变更通过 Service 和 PostgreSQL 管理用户、30 天滑动 Session、严格轮换 Refresh Token、challenge 与限流桶。普通业务请求不查询 Session、Refresh Token、用户状态或版本号，业务 Repository 直接以当前 `userId` 约束资源所有权。

**Tech Stack:** Kotlin 2.0.21、Java 21、Spring Boot 3.3.5、Spring Security、Spring OAuth2 Resource Server/Jose、Spring Mail、Spring Data JPA、Flyway、PostgreSQL 16、Argon2id、JUnit 5、MockMvc

---

## 0. 计划状态与固定基线

- 日期：2026-07-18
- 目标分支：`feature/backend-auth`
- `DESIGN_SHA`：`8ceddab46c62d81b065e0f31d85d1dfdb6445cb3`，只用于验证已确认设计提交是实施基线的祖先。
- `IMPLEMENTATION_BASE_SHA`：实施开始前通过本计划文档最后一次提交自动取得，用于界定最终代码实施范围；计划文档提交本身不计入代码实施变更。
- 唯一产品与安全依据：`docs/superpowers/specs/2026-07-18-backend-authentication-design.md`
- 实施开始门禁：当前分支正确、工作区干净、`DESIGN_SHA` 是 `IMPLEMENTATION_BASE_SHA` 的祖先、`IMPLEMENTATION_BASE_SHA` 是当前 HEAD 的祖先。
- 当前后端：尚未实现正式认证，`TransactionService` 与 `BudgetService` 仍依赖 `default_user`
- 本文件只规定实施顺序；创建本文件时不执行任何实施步骤

实施期间不得修改已确认设计来迁就代码。实现与设计冲突时，停止当前实现任务并修正代码方案，不在实现提交中改写安全语义。

## 1. 全局执行约束

1. 不升级 Spring Boot 3.3.5、Kotlin 2.0.21、Java 21、PostgreSQL 16、Flyway 或 Gradle Wrapper 大版本。
2. 不修改 Android、Room、`android/` 下任何文件，不加入 Redis 或 AI。
3. 不修改 `V1__Init_Schema.sql`、`V2__Add_Income_Categories.sql`、`V3__Add_Budget_Table.sql`。
4. 所有数据库集成测试使用 `@PostgresIntegrationTest`、test profile 和 `TEST_DB_*`；禁止读取或回退到 `DB_*`。
5. 测试数据库只能是 `localhost`/`127.0.0.1:15433/account_book_test`、用户 `account_book_test`。
6. 禁止调用 `flyway.clean()`，禁止设置 `clean-disabled=false`。
7. 邮件测试只使用 `FakeEmailSender` 或 mock `JavaMailSender`，禁止连接真实 SMTP。
8. 普通业务请求只验证 JWT，不增加 Session、Refresh Token、`tokenVersion`、`ver` 或 `userStatus` 的逐请求查询。
9. 邮箱验证成功自动创建 Session 和 Token；密码重置成功不自动登录。
10. Session/Refresh Token 在安全事件后立即失效；已签发 Access Token 最多延迟 15 分钟失效。
11. 每个任务完成其失败测试、最小实现和验证后即可连续进入下一任务；不要求逐文件等待人工确认。
12. 每个建议提交执行前运行 `git diff --check`，只暂存该任务列出的文件；不 push，不合并 `master`。

## 2. 测试命令约定

所有 Gradle 命令从 `backend/` 执行。纯单元测试不连接数据库：

```powershell
.\gradlew.bat test --tests "完整测试类名"
```

数据库与 MockMvc 集成测试前，由执行者在当前 PowerShell 会话安全设置 `TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD`；计划和日志不得读取或回显密码。随后从仓库根目录执行：

```powershell
docker compose up -d postgres-test
docker compose ps postgres-test
```

预期 `postgres-test` 为 `healthy`。进入 `backend/` 后运行目标测试。测试安全入口必须在 Flyway migration 前拒绝开发库、主机 `5432`、错误用户和非 loopback 主机。

测试类型固定如下：

| 测试类型 | 数据库 | HTTP/邮件边界 |
| --- | --- | --- |
| 规范化、Argon2、JWT、配置 | 不连接数据库 | 纯 JUnit/Spring context slice |
| `SmtpEmailSenderTest` | 不连接数据库 | mock `JavaMailSender`，不打开网络 |
| migration、Repository、Refresh 并发、清理、限流 | 只用 `postgres-test` | 不连接 SMTP |
| 认证 API、密码流程、业务隔离 | 只用 `postgres-test` | MockMvc + `FakeEmailSender` |
| health/transaction/budget 回归 | 只用 `postgres-test` | MockMvc；认证后使用 test JWT/fixture |

## 3. 当前路径盘点

### 3.1 当前存在且会修改

- `backend/build.gradle.kts`
- `backend/src/main/resources/application.yml`
- `backend/src/test/resources/application-test.yml`
- `backend/src/main/kotlin/com/example/app/model/UserEntity.kt`
- `backend/src/main/kotlin/com/example/app/repository/UserRepository.kt`
- `backend/src/main/kotlin/com/example/app/repository/BillRepository.kt`
- `backend/src/main/kotlin/com/example/app/repository/BudgetRepository.kt`
- `backend/src/main/kotlin/com/example/app/repository/CategoryRepository.kt`
- `backend/src/main/kotlin/com/example/app/service/TransactionService.kt`
- `backend/src/main/kotlin/com/example/app/service/BudgetService.kt`
- `backend/src/main/kotlin/com/example/app/dto/ApiErrorResponse.kt`
- `backend/src/main/kotlin/com/example/app/exception/GlobalExceptionHandler.kt`
- `backend/src/test/kotlin/com/example/app/support/PostgresIntegrationTest.kt`
- `backend/src/test/kotlin/com/example/app/ApplicationTest.kt`
- `backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`
- `backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`
- `backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`
- `README.md`
- `backend/README.md`
- `backend/DEVELOPMENT_NEXT_STEPS.md`
- `.env.example`
- `backend/.env.example`
- `AGENTS.md`
- `backend/AGENTS.md`
- `docs/architecture.md`
- `docs/backend-architecture.md`
- `backend/test_api.http`
- `backend/verify_installation.ps1`

### 3.2 当前存在且保持不变

- `compose.yaml`
- `backend/settings.gradle.kts`
- `backend/gradle.properties`
- `backend/gradle/wrapper/gradle-wrapper.properties`
- `backend/src/main/resources/db/migration/V1__Init_Schema.sql`
- `backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql`
- `backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql`
- `backend/src/test/kotlin/com/example/app/support/TestDatabaseSafetyConfig.kt`
- `backend/src/test/kotlin/com/example/app/support/TestDatabaseTargetValidator.kt`
- `backend/src/test/kotlin/com/example/app/support/TestDatabaseTargetValidatorTest.kt`
- `backend/src/main/kotlin/com/example/app/controller/HealthController.kt`
- `backend/src/main/kotlin/com/example/app/controller/TransactionController.kt`
- `backend/src/main/kotlin/com/example/app/controller/BudgetController.kt`
- `backend/src/main/kotlin/com/example/app/model/BillEntity.kt`
- `backend/src/main/kotlin/com/example/app/model/BudgetEntity.kt`
- `backend/src/main/kotlin/com/example/app/model/CategoryEntity.kt`
- `backend/src/main/kotlin/com/example/app/model/Transaction.kt`
- `backend/src/main/kotlin/com/example/app/model/Budget.kt`
- `android/` 下全部文件

### 3.3 计划新增

```text
backend/src/main/kotlin/com/example/app/
├── config/
│   ├── AuthProperties.kt
│   ├── ClockConfig.kt
│   └── SecurityConfig.kt
├── controller/
│   └── AuthController.kt
├── dto/
│   ├── AuthRequests.kt
│   └── AuthResponses.kt
├── exception/
│   ├── AuthException.kt
│   └── RateLimitException.kt
├── model/
│   ├── AccountStatus.kt
│   ├── AuthChallengeEntity.kt
│   ├── AuthSessionEntity.kt
│   ├── RefreshTokenEntity.kt
│   └── AuthTypes.kt
├── repository/
│   ├── AuthChallengeRepository.kt
│   ├── AuthRateLimitBucketRepository.kt
│   ├── AuthSessionRepository.kt
│   └── RefreshTokenRepository.kt
├── security/
│   ├── Argon2PasswordHasher.kt
│   ├── AuthAccessDeniedHandler.kt
│   ├── AuthAuthenticationEntryPoint.kt
│   ├── CurrentUserProvider.kt
│   ├── JwtKeyMaterial.kt
│   ├── JwtTokenService.kt
│   └── PasswordHasher.kt
└── service/
    ├── AuthChallengeService.kt
    ├── AuthRateLimiter.kt
    ├── AuthService.kt
    ├── ClientIpResolver.kt
    ├── EmailSender.kt
    ├── IdentifierNormalizer.kt
    ├── PasswordService.kt
    ├── PostgresAuthRateLimiter.kt
    ├── SessionTokenService.kt
    ├── SmtpEmailSender.kt
    └── TokenCleanupJob.kt
```

```text
backend/src/main/resources/db/migration/
└── V4__Add_Authentication_Schema.sql
```

```text
backend/src/test/kotlin/com/example/app/
├── auth/
│   ├── AuthEmailVerificationApiTest.kt
│   ├── AuthLoginApiTest.kt
│   ├── AuthPersistenceIntegrationTest.kt
│   ├── AuthRegistrationApiTest.kt
│   ├── AuthSessionRevocationApiTest.kt
│   ├── BusinessOwnershipIsolationTest.kt
│   ├── PasswordFlowApiTest.kt
│   ├── RefreshTokenApiTest.kt
│   ├── RefreshTokenConcurrencyTest.kt
│   └── TokenCleanupIntegrationTest.kt
├── migration/
│   ├── AuthenticationMigrationTest.kt
│   └── FlywaySchemaTestSupport.kt
├── rate/
│   ├── ClientIpResolverTest.kt
│   └── PostgresAuthRateLimiterTest.kt
├── security/
│   ├── Argon2PasswordHasherTest.kt
│   ├── AuthConfigurationTest.kt
│   ├── JwtTokenServiceTest.kt
│   └── SecurityConfigTest.kt
├── service/
│   ├── IdentifierNormalizerTest.kt
│   └── SmtpEmailSenderTest.kt
└── support/
    ├── AuthTestData.kt
    ├── FakeEmailSender.kt
    ├── TestAuthConfiguration.kt
    └── TestAuthRateLimiter.kt
```

文件名已根据当前分层和职责确定；实施时不得另建含义重叠的 `util`、`helper` 或第二套 Token/认证服务。

### 3.4 当前验证过的调用结构

```text
HealthController -> HealthService
TransactionController -> TransactionService -> BillRepository/CategoryRepository/UserRepository
BudgetController -> BudgetService -> BudgetRepository/UserRepository
GlobalExceptionHandler -> ApiErrorResponse
PostgresIntegrationTest -> test profile + TestDatabaseSafetyConfig
```

- `TransactionService` 当前在 `@PostConstruct` 中创建 `default_user`，列表/按 ID 查询没有 userId 条件。
- `BudgetService` 当前通过 `getDefaultUser()` 读取用户；Budget Repository 已按 User Entity 查询，但仍依赖硬编码用户。
- `CategoryRepository` 当前只有全局 `findByName`，尚未表达系统分类与当前用户分类边界。
- Android `ApiService.kt` 当前只声明 transaction/budget API，`RetrofitClient.kt` 没有 Authorization 拦截器；本分支只读检查这两个文件，不修改它们。
- `PostgresIntegrationTest` 已统一启用 test profile、MockMvc 和 migration 前数据库安全校验，本计划扩展该入口而不绕过它。

---

## 阶段 1：基线与依赖检查

### Task 1：固定双基线、确认环境和依赖边界

**目标**

在任何实现前确认分支、工作区、设计祖先关系、计划文档实施基线、Java/Gradle/PostgreSQL 环境和当前依赖，形成不可变实施边界，并把计划提交排除在最终代码实施范围之外。

**修改/新增文件**

- 不修改文件。
- 只读检查：`backend/build.gradle.kts`
- 只读检查：`backend/gradle/wrapper/gradle-wrapper.properties`
- 只读检查：`compose.yaml`
- 只读检查：`backend/src/test/kotlin/com/example/app/support/PostgresIntegrationTest.kt`

**先写的失败测试**

- 本任务不写测试；它是所有后续任务的硬门禁。
- 任一门禁命令失败即停止，不创建修复提交。

**最小实施步骤**

- [ ] 记录设计提交，并从计划文档最后一次提交自动取得实施基线：

```powershell
$DESIGN_SHA = "8ceddab46c62d81b065e0f31d85d1dfdb6445cb3"
$IMPLEMENTATION_BASE_SHA = (git log -1 --format="%H" -- "docs/superpowers/plans/2026-07-18-backend-authentication-implementation-plan.md").Trim()
```

- [ ] 验证分支、干净工作区、设计祖先关系和实施基线包含关系：

```powershell
git branch --show-current
git status --short --branch
git merge-base --is-ancestor $DESIGN_SHA $IMPLEMENTATION_BASE_SHA
git merge-base --is-ancestor $IMPLEMENTATION_BASE_SHA HEAD
git show -s --format="%H %s" $DESIGN_SHA
git show -s --format="%H %s" $IMPLEMENTATION_BASE_SHA
```

- [ ] 确认当前版本，不执行升级：

```powershell
Select-String -Path backend/build.gradle.kts -Pattern '3.3.5|2.0.21|JavaLanguageVersion.of\(21\)'
Select-String -Path compose.yaml -Pattern 'postgres:16'
Select-String -Path backend/gradle/wrapper/gradle-wrapper.properties -Pattern 'gradle-8.13-bin.zip'
```

- [ ] 确认待增加的依赖只有：

```kotlin
implementation("org.springframework.boot:spring-boot-starter-security")
implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
implementation("org.springframework.boot:spring-boot-starter-mail")
implementation("org.bouncycastle:bcprov-jdk18on")
testImplementation("org.springframework.security:spring-security-test")
```

版本由现有 Spring Boot dependency management 管理，不增加独立 JWT 库，不显式覆盖 Spring Security、Nimbus、Bouncy Castle 或 Mail 版本。

**精确验证命令**

```powershell
git diff --check
git status --short --branch
```

**预期结果**

- 分支为 `feature/backend-auth`。
- 状态只有 `## feature/backend-auth`。
- 两次 `merge-base --is-ancestor` 退出码均为 0。
- `DESIGN_SHA` 指向已确认设计提交，`IMPLEMENTATION_BASE_SHA` 指向实施开始前本计划文档的最后一次提交。
- 版本仍为 Spring Boot 3.3.5、Kotlin 2.0.21、Java 21、PostgreSQL 16、Gradle 8.13。

**建议提交信息**

- 不提交；本任务必须保持只读。

---

## 阶段 2：V4 数据库迁移

### Task 2：先用隔离 Schema 锁定 V4 空库和升级行为

**目标**

在创建 V4 前写出会失败的 PostgreSQL migration 测试，覆盖 V1–V4 空库迁移、V1–V3 升级、LEGACY 数据、约束、索引和禁止 `flyway.clean()`。

**修改/新增文件**

- 计划新增：`backend/src/test/kotlin/com/example/app/migration/FlywaySchemaTestSupport.kt`
- 计划新增：`backend/src/test/kotlin/com/example/app/migration/AuthenticationMigrationTest.kt`

**先写的失败测试**

- [ ] 创建 `FlywaySchemaTestSupport`：只在已经通过 `TestDatabaseTargetValidator` 的 `postgres-test` DataSource 中创建随机 `auth_migration_<uuid>` Schema；使用 Flyway `defaultSchema` 和 `target("3")`，绝不调用 `clean()`。
- [ ] 创建以下测试方法：

```kotlin
@Test fun `empty schema migrates through V4`()
@Test fun `V1 to V3 schema upgrades to V4 without losing legacy data`()
@Test fun `V4 enforces normalized username and email uniqueness`()
@Test fun `V4 allows only one active refresh token per session`()
@Test fun `V4 keeps refresh token primary key without duplicate unique index`()
@Test fun `V4 foreign keys preserve refresh token retention order`()
```

- [ ] 升级测试在 V3 后插入 `default_user`、系统分类、账单和预算，再继续 migrate；断言用户为 `LEGACY`、email 为空、历史外键和业务行仍存在。

**最小实施步骤**

- [ ] 测试支持类只允许以下流程：

```kotlin
val schema = "auth_migration_" + UUID.randomUUID().toString().replace("-", "")
createSchema(schema)
val v3 = flyway(schema, target = "3")
v3.migrate()
// insert fixture through JDBC
val latest = flyway(schema, target = null)
latest.migrate()
```

- [ ] 测试结束后仅对随机测试 Schema 执行受控 `DROP SCHEMA ... CASCADE`；Schema 名必须由固定前缀和服务端生成 UUID 构成，不能接受外部输入。
- [ ] 静态断言测试源码不包含 `flyway.clean()` 或 `clean-disabled=false`。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.migration.AuthenticationMigrationTest"
```

**预期结果**

- 初次运行因 `V4__Add_Authentication_Schema.sql` 不存在而失败。
- 失败只发生在 `postgres-test` 的随机 Schema，不连接开发数据库。
- 测试代码中没有 Flyway clean。

**建议提交信息**

```text
test: define authentication migration contract
```

### Task 3：实现 V4 Schema、LEGACY 迁移和清理约束

**目标**

用单个新增 migration 实现设计中的认证表、约束、索引和历史用户安全迁移，不修改 V1–V3。

**修改/新增文件**

- 计划新增：`backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql`
- 修改：`backend/src/test/kotlin/com/example/app/migration/AuthenticationMigrationTest.kt`

**先写的失败测试**

- 使用 Task 2 已失败的测试。
- 增加 `ACTIVE` 用户没有 `email_verified_at` 时失败、用户名包含 `@` 时失败、非 LEGACY 用户没有 email 时失败的约束断言。

**最小实施步骤**

- [ ] `users` 增加 `username_normalized`、`email`、`email_normalized`、`email_verified_at`、`account_status`、`password_changed_at`、`updated_at`。
- [ ] V4 对所有 V4 前已存在、无法证明邮箱已验证的行使用 `LEGACY` 安全状态；其中 `default_user` 明确保持原 ID、空 email 和历史关系。
- [ ] 为 `username_normalized`、非空 `email_normalized` 建立数据库唯一约束；加入 username 不含 `@`、状态枚举、ACTIVE 必须已验证、非 LEGACY 必须有 email 的 CHECK。
- [ ] 创建 `auth_sessions`，UUID 主键，保存 `user_id`、设备哈希/名称、创建/最近使用/过期/撤销时间与原因。
- [ ] 创建 `refresh_tokens`，UUID 主键、`BYTEA secret_hash`、状态、不可变原始 `expires_at`、`replaced_by` 自引用；`session_id` 使用 `ON DELETE RESTRICT`。
- [ ] 创建且只创建一个 ACTIVE partial unique index：

```sql
CREATE UNIQUE INDEX uq_refresh_tokens_one_active_per_session
    ON refresh_tokens (session_id)
    WHERE status = 'ACTIVE';
```

- [ ] 创建 `auth_challenges`，类型为 `EMAIL_VERIFICATION`/`PASSWORD_RESET`，保存 `BYTEA code_mac`、次数、发送/到期/消费时间。
- [ ] 创建 `auth_rate_limit_buckets`，主键为 `(action, dimension, key_mac, window_started_at)`，保存计数和过期时间；原始 identifier/email/Session/IP 不落库。
- [ ] 为用户、Session 活跃查询、Token Session/状态/到期、challenge 用户/类型/到期和 Bucket 过期建立索引。
- [ ] 自引用不使用会删除未到期后继的级联；Session 只能在关联 Token 已清理后删除。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.migration.AuthenticationMigrationTest"
rg -n "flyway\.clean|clean-disabled\s*[:=]\s*false" src/test
git diff --exit-code -- src/main/resources/db/migration/V1__Init_Schema.sql src/main/resources/db/migration/V2__Add_Income_Categories.sql src/main/resources/db/migration/V3__Add_Budget_Table.sql
```

**预期结果**

- migration 测试全部通过。
- 静态搜索无输出。
- V1–V3 完全无差异。
- `default_user` 为 `LEGACY`，不伪造邮箱，不删除历史数据。

**建议提交信息**

```text
feat: add authentication database schema
```

### Task 4：映射认证 Entity 与行锁 Repository

**目标**

让 JPA 模型严格匹配 V4，并为注册冲突、挑战消费、Refresh Token 严格轮换、Session 撤销和清理提供明确查询边界。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/model/UserEntity.kt`
- 修改：`backend/src/main/kotlin/com/example/app/repository/UserRepository.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/model/AccountStatus.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/model/AuthTypes.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/model/AuthSessionEntity.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/model/RefreshTokenEntity.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/model/AuthChallengeEntity.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/repository/AuthSessionRepository.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/repository/RefreshTokenRepository.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/repository/AuthChallengeRepository.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/AuthPersistenceIntegrationTest.kt`

**先写的失败测试**

```kotlin
@Test fun `find refresh token for update obtains one mutable row`()
@Test fun `challenge attempt increment and consume are transactional`()
@Test fun `session revoke keeps token rows until original expiry`()
@Test fun `user lookup uses normalized username or email`()
```

测试使用 `@PostgresIntegrationTest` 和 `@Transactional`，直接验证 Repository，不启动真实 SMTP。

**最小实施步骤**

- [ ] `UserEntity` 增加设计字段并允许 `LEGACY` email 为空；新注册用户必须由 Service 显式设置 `PENDING_VERIFICATION`。
- [ ] 定义精确枚举：

```kotlin
enum class AccountStatus { PENDING_VERIFICATION, ACTIVE, DISABLED, LEGACY }
enum class RefreshTokenStatus { ACTIVE, USED, REVOKED }
enum class AuthChallengeType { EMAIL_VERIFICATION, PASSWORD_RESET }
enum class SessionRevokeReason {
    LOGOUT, LOGOUT_ALL, PASSWORD_CHANGED, PASSWORD_RESET,
    ACCOUNT_DISABLED, REFRESH_TOKEN_REUSE, EXPIRED
}
```

- [ ] `RefreshTokenRepository.findByIdForUpdate(id)` 和 `AuthChallengeRepository.findCurrentForUpdate(...)` 使用 `PESSIMISTIC_WRITE`。
- [ ] `AuthSessionRepository` 提供按 user 撤销、按 sid/user 读取和到期清理候选查询。
- [ ] `RefreshTokenRepository` 提供当前 ACTIVE、Session 全部 Token、到期前驱清理候选查询；不提供物理删除未到期 Token 的方法给业务 Service。
- [ ] `UserRepository` 增加 `findByUsernameNormalized`、`findByEmailNormalized`、存在性检查；保留 `findByUsername` 只供 migration/LEGACY 测试，认证服务不得使用它登录。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.AuthPersistenceIntegrationTest"
.\gradlew.bat test --tests "com.example.app.migration.AuthenticationMigrationTest"
```

**预期结果**

- Repository 测试和 migration 测试通过。
- Hibernate `ddl-auto=validate` 与 V4 一致。
- 行锁查询在真实 `postgres-test` 上运行。

**建议提交信息**

```text
feat: map authentication persistence model
```

---

## 阶段 3：认证配置与安全基础设施

### Task 5：一次性建立依赖、RSA/JWT、Argon2、Security Filter Chain 与统一错误

**目标**

在一个可构建提交中增加所需依赖和完整安全入口，避免加入 starter-security 后留下默认登录页、随机密码或破坏现有测试。

**修改/新增文件**

- 修改：`backend/build.gradle.kts`
- 修改：`backend/src/main/resources/application.yml`
- 修改：`backend/src/test/resources/application-test.yml`
- 修改：`backend/src/main/kotlin/com/example/app/dto/ApiErrorResponse.kt`
- 修改：`backend/src/main/kotlin/com/example/app/exception/GlobalExceptionHandler.kt`
- 修改：`backend/src/test/kotlin/com/example/app/support/PostgresIntegrationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/ApplicationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/config/AuthProperties.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/config/ClockConfig.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/config/SecurityConfig.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/exception/AuthException.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/PasswordHasher.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/Argon2PasswordHasher.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/JwtKeyMaterial.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/JwtTokenService.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/CurrentUserProvider.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/AuthAuthenticationEntryPoint.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/security/AuthAccessDeniedHandler.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/security/Argon2PasswordHasherTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/security/AuthConfigurationTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/security/JwtTokenServiceTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/security/SecurityConfigTest.kt`
- 计划新增：`backend/src/test/kotlin/com/example/app/support/TestAuthConfiguration.kt`

**先写的失败测试**

- [ ] Argon2 测试：10/128 code point 成功、9/129 拒绝、编码以 Argon2id 格式保存、不同盐不同哈希、正确密码验证。
- [ ] 配置测试：缺 issuer/audience/active kid/private key/public key/pepper 任一项均拒绝启动；active kid 不在公钥集合、RSA 公私钥不匹配均拒绝。
- [ ] JWT 测试：Header 含 `alg=RS256`、`typ=at+jwt`、正确 `kid`；Claims 完整；900 秒寿命和 30 秒时钟偏差。
- [ ] JWT 负向测试：拒绝 HS256/none、错误 `iss`/`aud`、未知 kid、缺失 `sub/sid/jti/scope`、过期 `exp`、未来 `nbf`。
- [ ] Security MockMvc 测试：`/api/health` 公开；业务 API 无 Token 为统一 `ApiErrorResponse` 401；scope 不足为统一 403；没有 HTML 登录页。
- [ ] CurrentUserProvider 测试：只从已验证 `JwtAuthenticationToken` 的 `sub`/`sid` 解析，不查询 Repository。

**最小实施步骤**

- [ ] 在 `backend/build.gradle.kts` 只增加 Task 1 固定的五项依赖。
- [ ] `AuthProperties` 使用 `@ConfigurationProperties("auth")` + Bean Validation；RSA 私钥采用 PKCS#8 Base64，受信任公钥采用带 kid 的 X.509 Base64 列表。
- [ ] 配置名称固定为 `AUTH_JWT_ISSUER`、`AUTH_JWT_AUDIENCE`、`AUTH_JWT_ACTIVE_KID`、`AUTH_JWT_PRIVATE_KEY_PKCS8`、`AUTH_JWT_PUBLIC_KEYS_0_KID`、`AUTH_JWT_PUBLIC_KEYS_0_X509`、`AUTH_CODE_PEPPER`、`AUTH_RATE_LIMIT_PEPPER`、`AUTH_REQUIRE_HTTPS` 和 `AUTH_MAIL_FROM`；SMTP 连接使用 Spring 标准 `SPRING_MAIL_*` 变量。
- [ ] `AUTH_REQUIRE_HTTPS=true` 时对 `/api/**` 强制安全通道；test/local 显式设为 false，从而只在 localhost/10.0.2.2 开发边界允许 HTTP。
- [ ] production `JwtKeyMaterial` loader 在缺少或无法解析 key 时拒绝创建安全配置；`TestAuthConfiguration` 以 `@Primary` test bean 覆盖 loader，并通过动态测试属性提供 issuer、audience、kid、pepper 和 `AUTH_REQUIRE_HTTPS=false`。
- [ ] test profile 不提交固定私钥；`TestAuthConfiguration` 每个 Spring test context 生成 2048-bit RSA KeyPair，提供测试 `JwtKeyMaterial`。
- [ ] `PasswordHasher` 固定 Argon2id 下限：

```kotlin
interface PasswordHasher {
    fun hash(rawPassword: String): String
    fun matches(rawPassword: String, encodedPassword: String): Boolean
}
```

实现参数为 19 MiB、2 iterations、parallelism 1、salt 16 bytes、hash 32 bytes；执行哈希前校验 10–128 code point。

- [ ] `JwtTokenService` 只签发 RS256，Header 固定 `typ=at+jwt` 和 active `kid`，Claims 固定 `iss/aud/sub/sid/jti/iat/nbf/exp/scope`；`scope="account:read account:write"`。
- [ ] `JwtDecoder` 固定信任 RS256 公钥集合；自定义 validator 检查 Header、kid、所有 Claims、issuer、audience、最大 15 分钟寿命和 30 秒偏差，不根据 Token Header 改算法。
- [ ] `CurrentUserProvider` 暴露：

```kotlin
interface CurrentUserProvider {
    fun currentUserId(): Long
    fun currentSessionId(): UUID
}
```

- [ ] `SecurityFilterChain` 使用 `STATELESS`，禁用 form login、HTTP Basic、CSRF；公开 health 和设计列出的公开 auth 路径，保护其余 `/api/**`。
- [ ] EntryPoint、DeniedHandler、`AuthException` 和 `GlobalExceptionHandler` 都复用 `ApiErrorResponse`；未知 500 不泄露内部信息。限流异常和 429 Header 在下一任务随生产限流实现一起加入。
- [ ] 现有 transaction/budget 测试暂时使用 `spring-security-test` 的 `jwt()` 注入合法 `sub/sid/scope`，保持现有成功响应断言；阶段 7 再改成真实用户所有权 fixture。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.security.*"
.\gradlew.bat test --tests "com.example.app.exception.GlobalExceptionHandlerTest"
.\gradlew.bat test --tests "com.example.app.ApplicationTest"
.\gradlew.bat test --tests "com.example.app.TransactionApiTest"
.\gradlew.bat test --tests "com.example.app.BudgetApiTest"
```

**预期结果**

- 所列测试全部通过。
- health 仍为 200；无 Token 的业务请求为统一 401。
- JWT 验证不查询数据库，不出现 `tokenVersion`/`ver`。
- Gradle/BOM 大版本不变。

**建议提交信息**

```text
feat: establish authentication security foundation
```

### Task 6：实现 PostgreSQL AuthRateLimiter 基础、精确规则和并发安全

**目标**

在第一个认证端点出现前建立唯一的生产限流抽象与真实 PostgreSQL Bean，固定设计确认的 subject/IP 规则、HMAC 持久化键、可信客户端 IP 解析、原子并发计数和通用 429。生产实现必须 fail-closed；测试只能通过 test-only `TestAuthRateLimiter` 覆盖，不能加入临时无限制或随后删除的假生产实现。

**修改/新增文件**

- 修改：`backend/src/main/resources/application.yml`
- 修改：`backend/src/test/resources/application-test.yml`
- 修改：`backend/src/main/kotlin/com/example/app/config/AuthProperties.kt`
- 修改：`backend/src/main/kotlin/com/example/app/exception/GlobalExceptionHandler.kt`
- 修改：`backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/security/AuthConfigurationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/support/TestAuthConfiguration.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/exception/RateLimitException.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/repository/AuthRateLimitBucketRepository.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/AuthRateLimiter.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/PostgresAuthRateLimiter.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/ClientIpResolver.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/rate/PostgresAuthRateLimiterTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/rate/ClientIpResolverTest.kt`
- 计划新增：`backend/src/test/kotlin/com/example/app/support/TestAuthRateLimiter.kt`

**先写的失败测试**

```kotlin
@Test fun `register allows email 3 per hour and ip 20 per hour`()
@Test fun `login allows identifier 10 and ip 30 per fifteen minutes`()
@Test fun `send and resend share email 3 per hour with sixty second minimum`()
@Test fun `forgot password allows email 3 and ip 20 per hour`()
@Test fun `verification and reset use only ip 30 per fifteen minutes in limiter`()
@Test fun `refresh allows session 10 and ip 60 per minute`()
@Test fun `concurrent bucket increments cannot exceed threshold`()
@Test fun `stored keys are HMAC and never raw subject or ip`()
@Test fun `repository failure never produces an allowed decision`()
@Test fun `rate limit response is generic 429 with integer Retry-After`()
@Test fun `client ip defaults to remote address and ignores untrusted forwarded headers`()
@Test fun `production context selects PostgresAuthRateLimiter`()
@Test fun `test context may explicitly override limiter with TestAuthRateLimiter`()
```

`PostgresAuthRateLimiterTest` 使用 `@PostgresIntegrationTest` 和真实 `postgres-test`，并发用独立线程和独立事务；不连接开发数据库。`ClientIpResolverTest` 和异常序列化测试不连接数据库。

**最小实施步骤**

- [ ] 定义 `AuthRateLimiter.check(action, subject, clientIp)`，动作固定为 `REGISTER`、`LOGIN`、`SEND_VERIFICATION`、`FORGOT_PASSWORD`、`VERIFY_CHALLENGE`、`REFRESH`；返回允许结果或抛出携带整数秒 `retryAfter` 的 `RateLimitException`。
- [ ] `PostgresAuthRateLimiter` 是非 test profile 的唯一 `AuthRateLimiter` Bean；它必须依赖 `AuthRateLimitBucketRepository`，数据库异常必须向上失败，绝不降级为 allow。
- [ ] `TestAuthRateLimiter` 只位于 test source set，由 `TestAuthConfiguration` 以 `@Primary` 显式覆盖；它支持按动作重置、允许和拒绝，不能进入 main source set。
- [ ] subject 与 IP 分别用 `AUTH_RATE_LIMIT_PEPPER` 做 HMAC-SHA256 后持久化；数据库和日志不得保存原始 email、identifier、Session 或 IP。
- [ ] Repository 使用 PostgreSQL 原子 `INSERT ... ON CONFLICT ... DO UPDATE ... RETURNING` 更新固定窗口 Bucket；60 秒最短发送间隔也在同一原子数据库操作中保证，并与初次发送、重发共用 `SEND_VERIFICATION` email key。
- [ ] 固定规则与受控配置默认值精确为：

| action | subject | IP |
| --- | --- | --- |
| `REGISTER` | email 3 次/小时 | 20 次/小时 |
| `LOGIN` | identifier 10 次/15 分钟 | 30 次/15 分钟 |
| `SEND_VERIFICATION` | email 3 次/小时，最短间隔 60 秒 | 20 次/小时 |
| `FORGOT_PASSWORD` | email 3 次/小时 | 20 次/小时 |
| `VERIFY_CHALLENGE` | 不创建 subject 时间窗口；每个 challenge 最多失败 5 次由 challenge 状态保证 | 30 次/15 分钟 |
| `REFRESH` | Session 10 次/分钟 | 60 次/分钟 |

- [ ] 配置允许受控覆盖窗口值，但生产配置拒绝关闭任何适用的 subject 或 IP 维度，也拒绝把阈值、窗口或最短间隔设为零或负数。
- [ ] `ClientIpResolver` 默认只使用 `request.remoteAddr`；只有显式配置可信代理且 TCP 对端匹配时，才接受代理清理后的客户端 IP Header。
- [ ] `GlobalExceptionHandler` 把 `RateLimitException` 序列化为统一 `ApiErrorResponse`：HTTP 429、code `AUTH_RATE_LIMITED`、通用消息和整数秒 `Retry-After` Header。
- [ ] 本任务不创建认证 Controller 或认证业务编排服务。后续每个端点任务直接接入这里已经存在的生产 Bean，并在密码哈希、邮件发送、Token 轮换等昂贵操作前检查。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.rate.PostgresAuthRateLimiterTest"
.\gradlew.bat test --tests "com.example.app.rate.ClientIpResolverTest"
.\gradlew.bat test --tests "com.example.app.exception.GlobalExceptionHandlerTest"
.\gradlew.bat test --tests "com.example.app.security.AuthConfigurationTest"
.\gradlew.bat test --tests "com.example.app.ApplicationTest"
```

**预期结果**

- 生产 Spring 上下文拥有真实、fail-closed 的 `PostgresAuthRateLimiter` Bean；test context 只能显式覆盖为 `TestAuthRateLimiter`。
- 所有阈值精确匹配设计，并发计数不能越界，数据库没有原始 subject/IP。
- challenge 的 5 次失败上限没有被错误实现为 identifier 时间窗口。
- 无临时无限制生产 Bean、Redis 依赖或开发数据库连接。

**建议提交信息**

```text
feat: establish postgres authentication rate limiting
```

---

## 阶段 4：用户、密码与邮箱验证

### Task 7：实现规范化、注册、唯一冲突与邮件发送边界

**目标**

实现注册和生产/测试邮件边界，先持久化 PENDING 用户与 challenge，再发送验证码；发送失败保留用户并返回受控 503。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/repository/UserRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/exception/GlobalExceptionHandler.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/dto/AuthRequests.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/dto/AuthResponses.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/IdentifierNormalizer.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/EmailSender.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/SmtpEmailSender.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/AuthChallengeService.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/AuthService.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/controller/AuthController.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/service/IdentifierNormalizerTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/service/SmtpEmailSenderTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/AuthRegistrationApiTest.kt`
- 计划新增：`backend/src/test/kotlin/com/example/app/support/FakeEmailSender.kt`

**先写的失败测试**

```kotlin
@Test fun `username uses NFKC trim and Locale ROOT lowercase`()
@Test fun `email normalization does not apply provider aliases`()
@Test fun `username containing at sign is rejected`()
@Test fun `register returns 201 pending user and sends six digit code`()
@Test fun `database conflict returns generic 409 without field disclosure`()
@Test fun `mail failure returns 503 while pending user and challenge remain`()
@Test fun `database stores HMAC code and never plaintext code`()
@Test fun `smtp sender delegates to JavaMailSender without logging message secrets`()
@Test fun `concurrent normalized registrations yield one success and one generic conflict`()
@Test fun `register checks register and send limits before password hash or persistence`()
@Test fun `limited registration performs no hash persistence challenge or mail work`()
```

MockMvc 测试使用 `@PostgresIntegrationTest`、`FakeEmailSender` 和 Task 6 已创建的 test-only `TestAuthRateLimiter`，不连接 SMTP。

**最小实施步骤**

- [ ] `RegisterRequest` 精确包含 `username,email,password,nickname?`，Jakarta Validation 与设计长度一致；密码不 trim。
- [ ] `IdentifierNormalizer` 对 username 使用 NFKC + trim + `Locale.ROOT` lowercase，对 email 只 trim + `Locale.ROOT` lowercase。
- [ ] `AuthChallengeService` 使用 `SecureRandom` 生成含前导零的 6 位 code，并以 `HMAC-SHA256(challengeId || type || code, AUTH_CODE_PEPPER)` 存储。
- [ ] challenge 有效期 10 分钟、重发间隔 60 秒、失败上限 5；所有时间使用注入的 UTC `Clock`。
- [ ] `EmailSender` 只有两个方法：

```kotlin
fun sendVerificationCode(email: String, code: String)
fun sendPasswordResetCode(email: String, code: String)
```

- [ ] `SmtpEmailSender` 使用 Spring `JavaMailSender`；测试配置以 `FakeEmailSender` 覆盖，Fake 只保存 test process 内的发送记录。
- [ ] `SmtpEmailSenderTest` 使用 mock `JavaMailSender` 验证 MIME message 构造和调用，不配置网络主机、不打开 socket。
- [ ] 注册在执行 Argon2id、写用户/challenge 或发送邮件前，先用轻量规范化后的 email 与 `ClientIpResolver` 结果依次检查 `REGISTER` 和 `SEND_VERIFICATION`；初次邮件与后续重发从一开始共享同一 email Bucket 和 60 秒间隔。
- [ ] 注册数据库事务先保存用户和 challenge 并提交；事务外发送邮件。发送失败不回滚，抛出 `EMAIL_DELIVERY_UNAVAILABLE`。
- [ ] 预检查只改善提示，最终捕获数据库唯一约束冲突并返回固定 `409 AUTH_IDENTIFIER_CONFLICT`，不暴露 username/email 哪个冲突。
- [ ] `AuthService` 构造器依赖 Task 6 已存在的 `AuthRateLimiter`；生产上下文使用真实 PostgreSQL Bean，测试只显式覆盖为可编程 `TestAuthRateLimiter`，拒绝时不继续任何昂贵操作。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.service.IdentifierNormalizerTest"
.\gradlew.bat test --tests "com.example.app.service.SmtpEmailSenderTest"
.\gradlew.bat test --tests "com.example.app.auth.AuthRegistrationApiTest"
```

**预期结果**

- 注册正向、冲突和邮件失败测试通过。
- 数据库没有明文验证码或普通 SHA-256 code。
- 测试没有网络 SMTP 调用。

**建议提交信息**

```text
feat: implement secure account registration
```

### Task 8：实现邮箱验证自动登录与安全重发

**目标**

消费 EMAIL_VERIFICATION challenge 后在同一事务中激活用户、创建 Session 和首个 ACTIVE Refresh Token，并返回 `AuthTokenResponse`；重发保持防枚举。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/dto/AuthRequests.kt`
- 修改：`backend/src/main/kotlin/com/example/app/dto/AuthResponses.kt`
- 修改：`backend/src/main/kotlin/com/example/app/controller/AuthController.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/AuthService.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/AuthChallengeService.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/AuthEmailVerificationApiTest.kt`
- 计划新增：`backend/src/test/kotlin/com/example/app/support/AuthTestData.kt`

**先写的失败测试**

```kotlin
@Test fun `verify email requires email code deviceId and deviceName`()
@Test fun `fifth failed code consumes remaining attempts`()
@Test fun `successful verification activates user and returns token response`()
@Test fun `successful verification creates exactly one active refresh token`()
@Test fun `used or expired challenge cannot verify again`()
@Test fun `resend invalidates prior challenge and returns generic 202`()
@Test fun `resend for unknown email and mail failure return same 202 body`()
@Test fun `verification applies ip limit before challenge hmac work`()
@Test fun `resend checks shared send bucket before challenge creation and mail`()
```

**最小实施步骤**

- [ ] `VerifyEmailRequest` 精确包含 `email,code,deviceId,deviceName`；设备名称清理控制字符并限制 100 字符。
- [ ] 失败 code 在行锁事务中原子增加 `attemptCount`；第 5 次失败后该 challenge 永久不可用。
- [ ] 成功事务顺序：锁 challenge → 校验 HMAC/状态/到期 → consume → user ACTIVE + `emailVerifiedAt` → 创建 Session → 创建唯一 ACTIVE Refresh Token。
- [ ] 事务提交后签发 15 分钟 Access Token，返回：

```text
tokenType=Bearer
accessTokenExpiresInSeconds=900
refreshTokenExpiresInSeconds=2592000
sessionId
user
```

- [ ] `SessionTokenService.createSession` 将原始 deviceId 做 SHA-256，只保存哈希；Session 和 Refresh Token 初始到期均为 `now+30d`。
- [ ] verify-email 在 challenge HMAC 比较、失败计数事务和 Session/Token 创建前检查 `VERIFY_CHALLENGE` 的客户端 IP 维度；每个 challenge 的 5 次失败仍只由 challenge 行锁状态保证，不创建 subject 时间窗口。
- [ ] resend-verification 在查询账号状态、创建 challenge 或发邮件前，用规范化 email 与客户端 IP 检查 Task 6 已存在的 `SEND_VERIFICATION` 共享 Bucket 和 60 秒最短间隔。
- [ ] resend 对未知 email、非待验证用户和发送失败使用相同 202；429 仍可见。成功重发使旧未消费 challenge 失效。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.AuthEmailVerificationApiTest"
.\gradlew.bat test --tests "com.example.app.auth.AuthRegistrationApiTest"
```

**预期结果**

- 邮箱验证返回 200 `AuthTokenResponse` 并完成自动登录。
- 每个 Session 只有一个 ACTIVE Refresh Token。
- 重发不泄露账号存在性。

**建议提交信息**

```text
feat: verify email and create authenticated session
```

---

## 阶段 5：Session 与 Token

### Task 9：实现登录、多设备 Session 和短期无状态 Access Token

**目标**

实现 username/email 登录、多设备 Session、30 天滑动 Session 和获取当前用户；不存在用户走伪哈希路径。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/dto/AuthRequests.kt`
- 修改：`backend/src/main/kotlin/com/example/app/controller/AuthController.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/AuthService.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/AuthLoginApiTest.kt`

**先写的失败测试**

```kotlin
@Test fun `active user logs in by normalized username`()
@Test fun `active user logs in by normalized email`()
@Test fun `wrong password unknown pending disabled and legacy users share one 401`()
@Test fun `two devices create two independent sessions`()
@Test fun `me returns current user from JWT sub`()
@Test fun `ordinary authenticated request does not load session or user status`()
@Test fun `login checks identifier and ip limits before dummy or real argon2 verification`()
```

**最小实施步骤**

- [ ] `LoginRequest` 包含 `identifier,password,deviceId,deviceName`。
- [ ] identifier 含 `@` 时按 email 查询，否则按 username 查询。
- [ ] 登录在用户查询、dummy/真实 Argon2id 验证和 Session/Token 创建前，用规范化 identifier 与客户端 IP 检查 Task 6 已存在的 `LOGIN` 规则；任一维度拒绝即返回 429。
- [ ] 不存在用户时验证预生成 Argon2id dummy hash；外部状态、错误码和消息与错误密码相同。
- [ ] 只有 `ACTIVE` 用户能登录；每次成功登录创建新的独立 Session 和 ACTIVE Refresh Token。
- [ ] Session 创建/登录时 `lastUsedAt=now`、`expiresAt=now+30d`。
- [ ] Access Token 只包含设计 Claims，不查询 Session 来处理普通请求。
- [ ] `/api/auth/me` 可以按 `sub` 读取用户资源以返回资料，但 JWT 认证本身不查询 Session、Refresh Token 或用户状态。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.AuthLoginApiTest"
.\gradlew.bat test --tests "com.example.app.security.JwtTokenServiceTest"
```

**预期结果**

- 登录和多设备测试通过。
- Access Token 固定 900 秒、RS256、无 `tokenVersion`/`ver`。
- 普通请求没有撤销状态查询。

**建议提交信息**

```text
feat: add login and multi-device sessions
```

### Task 10：实现不透明 Refresh Token 严格轮换、并发锁与重放检测

**目标**

实现 `rt_<uuid>.<secret>` Refresh Token、secret SHA-256 存储、严格轮换、行锁、并发单成功和 USED 重放撤销。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/dto/AuthRequests.kt`
- 修改：`backend/src/main/kotlin/com/example/app/controller/AuthController.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- 修改：`backend/src/main/kotlin/com/example/app/repository/RefreshTokenRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/repository/AuthSessionRepository.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/RefreshTokenApiTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/RefreshTokenConcurrencyTest.kt`

**先写的失败测试**

```kotlin
@Test fun `refresh token database row stores only secret sha256`()
@Test fun `refresh rotates active token and links predecessor to successor`()
@Test fun `two concurrent refreshes of one token have only one success`()
@Test fun `correct used token revokes current session and active successor`()
@Test fun `wrong secret for known token id does not revoke session`()
@Test fun `lost successful response followed by retry safely requires login`()
@Test fun `refresh checks session and ip limits before secret verification or rotation`()
```

并发测试不使用类级 `@Transactional`；每个线程通过独立请求/事务访问真实 `postgres-test`，用户标识使用随机 UUID 防止重复运行冲突。

**最小实施步骤**

- [ ] secret 由 `SecureRandom` 生成至少 32 bytes，URL-safe Base64 无填充；数据库只存 `SHA-256(secret)`。
- [ ] 解析失败统一 401，不把 token 片段写入日志。
- [ ] 解析 tokenId 后先取得限流所需的稳定 Session 标识，并在 secret 比较、Token 行锁和轮换事务前检查 Task 6 已存在的 `REFRESH` Session/IP 规则；超限不改变 Token 或 Session。
- [ ] 事务严格执行：

```text
SELECT old token FOR UPDATE
constant-time compare secret hash
validate ACTIVE/session ACTIVE/user ACTIVE/expiry
old.status = USED
insert new ACTIVE token
old.replacedBy = new.id
session.lastUsedAt = now
session.expiresAt = now + 30d
commit
```

- [ ] 先把旧 Token 改为 USED，再插入新 ACTIVE，避免 partial unique index 中间态冲突。
- [ ] secret 正确的 USED Token 重放：撤销 Session 和当前 ACTIVE 后继，原因 `REFRESH_TOKEN_REUSE`，统一返回 `AUTH_REAUTHENTICATION_REQUIRED`。
- [ ] 已知 ID + 错误 secret 只返回统一 401，不撤销 Session，避免拒绝服务。
- [ ] 响应丢失测试忽略第一次成功响应，再提交旧 Token；必须安全失败并撤销 Session，不返回上一轮 secret，不加宽限窗口。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.RefreshTokenApiTest"
.\gradlew.bat test --tests "com.example.app.auth.RefreshTokenConcurrencyTest"
```

**预期结果**

- 严格轮换和并发测试通过。
- 同一旧 Token 最多一次成功。
- 数据库没有完整 Refresh Token 或 secret。

**建议提交信息**

```text
feat: rotate refresh tokens with replay detection
```

### Task 11：实现 Refresh Token 与 Session 受控过期清理

**目标**

保留 ACTIVE/USED/REVOKED Token 到各自原始 `expiresAt`，按自引用外键顺序清理，并在全部 Token 满足保留要求后清理 Session。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/repository/RefreshTokenRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/repository/AuthSessionRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/TokenCleanupJob.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/TokenCleanupIntegrationTest.kt`

**先写的失败测试**

```kotlin
@Test fun `active used and revoked tokens remain before original expiry`()
@Test fun `cleanup deletes expired predecessor before referenced successor`()
@Test fun `cleanup never cascades into unexpired successor`()
@Test fun `revoked session remains while any retained refresh token exists`()
@Test fun `session deletes after every related token passes retention and is removed`()
```

**最小实施步骤**

- [ ] Token `expiresAt` 创建后不可被轮换、使用或撤销改写。
- [ ] 清理 Service 在短事务内锁定到期候选，按 predecessor/创建时间从旧到新删除；不得使用 cascade 删除后继。
- [ ] 如果 successor 未到期，只删除已经到期且引用它的 predecessor；不解除或删除未到期记录。
- [ ] Session FK 保持 RESTRICT；只在查询确认没有关联 Refresh Token 后删除已撤销/已过期 Session。
- [ ] `TokenCleanupJob` 只调 PostgreSQL 清理 Service，固定受控批量大小和 UTC 调度；单批失败回滚并记录不含 Token 的事件。
- [ ] 不加入 Redis、分布式锁或 Refresh 结果缓存。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.TokenCleanupIntegrationTest"
.\gradlew.bat test --tests "com.example.app.auth.RefreshTokenApiTest"
```

**预期结果**

- 保留期限、自引用顺序和 Session 后置清理测试通过。
- 未到期 Token 永不被清理任务删除。

**建议提交信息**

```text
feat: clean expired authentication sessions safely
```

---

## 阶段 6：密码与退出流程

### Task 12：实现退出、修改密码、忘记密码与重置密码

**目标**

完成当前/全部设备退出、修改密码后重建当前设备 Session、忘记/重置密码和设计规定的延迟失效语义。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/dto/AuthRequests.kt`
- 修改：`backend/src/main/kotlin/com/example/app/controller/AuthController.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/AuthService.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/AuthChallengeService.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`
- 计划新增：`backend/src/main/kotlin/com/example/app/service/PasswordService.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/AuthSessionRevocationApiTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/PasswordFlowApiTest.kt`

**先写的失败测试**

```kotlin
@Test fun `logout revokes only current session and active refresh token`()
@Test fun `logout all revokes every user session`()
@Test fun `change password verifies current password and creates a new current-device session`()
@Test fun `forgot password always returns same 202 for missing user and mail failure`()
@Test fun `reset consumes challenge revokes all sessions and does not return tokens`()
@Test fun `old access token remains cryptographically valid after revocation until expiry`()
@Test fun `expired access token is rejected after fifteen minutes`()
@Test fun `forgot password checks email and ip limits before challenge or mail`()
@Test fun `reset checks ip limit before challenge hmac and password hash`()
@Test fun `logout and change password use the established production authentication dependencies`()
```

**最小实施步骤**

- [ ] logout 从已验证 JWT `sid` 定位当前 Session，原因 `LOGOUT`；logout-all 按 `sub` 撤销所有 Session，原因 `LOGOUT_ALL`。
- [ ] 修改密码先验证 current password，再在事务中更新 Argon2id hash/`passwordChangedAt`、撤销全部旧 Session、复制当前设备信息创建新 Session/Token。
- [ ] 本任务的认证编排继续构造器注入 Task 6 已存在的 `AuthRateLimiter` 和 `ClientIpResolver`；不得为退出、logout-all 或改密加入设计未定义的新 action、阈值或临时绕过实现。
- [ ] forgot-password 在用户查询、challenge 创建和邮件发送前，用规范化 email 与客户端 IP 检查 `FORGOT_PASSWORD` 的双维度规则。
- [ ] reset-password 在 challenge HMAC、失败计数和 Argon2id 新密码哈希前检查 `VERIFY_CHALLENGE` 的 IP 维度；每个 challenge 最多 5 次失败仍由 challenge 行锁状态保证。
- [ ] forgot-password 对存在、缺失、不可重置用户和邮件失败保持相同 202 和响应体；不存在用户不创建 challenge。
- [ ] reset-password 锁 PASSWORD_RESET challenge，失败计数最多 5，成功时更新密码并撤销所有 Session，原因 `PASSWORD_RESET`。
- [ ] reset 成功只返回 204，不创建 Session，不返回 Access/Refresh Token。
- [ ] 失效测试使用可控 Clock：Session/Refresh 立即拒绝；旧 Access Token 在剩余有效期仍通过签名/Claims，15 分钟后拒绝。
- [ ] 禁用用户的内部 Service 路径更新状态并撤销 Session/Refresh；不增加公开禁用 API。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.AuthSessionRevocationApiTest"
.\gradlew.bat test --tests "com.example.app.auth.PasswordFlowApiTest"
```

**预期结果**

- 退出和密码流程测试全部通过。
- 邮箱验证自动登录行为不受影响。
- 密码重置不自动登录。
- 没有“所有 Token 立即失效”的实现或测试。

**建议提交信息**

```text
feat: add password recovery and session revocation
```

---

## 阶段 7：业务所有权隔离

### Task 13：移除 default_user 运行时依赖并把 userId 下推到查询

**目标**

让 Transaction、Budget、Category 的所有权由 `CurrentUserProvider` 提供，并在 Repository 查询中直接限制 `userId`；跨用户访问统一 404。

**修改/新增文件**

- 修改：`backend/src/main/kotlin/com/example/app/repository/BillRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/repository/BudgetRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/repository/CategoryRepository.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/TransactionService.kt`
- 修改：`backend/src/main/kotlin/com/example/app/service/BudgetService.kt`
- 修改：`backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`
- 计划新增测试：`backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/support/AuthTestData.kt`

**先写的失败测试**

```kotlin
@Test fun `user lists only own transactions`()
@Test fun `cross user transaction read update and delete return 404`()
@Test fun `user lists and changes only own budgets`()
@Test fun `cross user budget operation returns 404`()
@Test fun `system category is usable by every user`()
@Test fun `user category is usable only by owner`()
@Test fun `legacy default user data remains and is never exposed to new users`()
```

**最小实施步骤**

- [ ] 删除 `TransactionService.init()`、`defaultUsername`、`getDefaultUser()` 和 `UserRepository` 依赖。
- [ ] `BillRepository` 提供：

```kotlin
fun findAllWithDetailsByUserId(userId: Long): List<BillEntity>
fun findByIdAndUserId(id: Long, userId: Long): BillEntity?
fun existsByIdAndUserId(id: Long, userId: Long): Boolean
```

- [ ] Transaction create/update 的 category 查询限定为 `category.user IS NULL OR category.user.id=currentUserId`；不可访问 category 返回 404。
- [ ] Budget Repository 以 `user.id` 查询，不先全局查 Budget；跨用户和不存在统一 404，同时保留现有成功响应结构。
- [ ] Category Repository 明确提供系统分类 + 当前用户分类列表/按 ID 查询；不修改共享账本授权。
- [ ] 现有 transaction/budget 回归测试改为通过 `AuthTestData` 创建 ACTIVE 用户和合法 JWT，不再使用纯伪造 userId 或 `default_user`。
- [ ] `default_user` 及历史数据保持 LEGACY，不迁移、不删除、不归属给新用户。

**精确验证命令**

```powershell
.\gradlew.bat test --tests "com.example.app.auth.BusinessOwnershipIsolationTest"
.\gradlew.bat test --tests "com.example.app.TransactionApiTest"
.\gradlew.bat test --tests "com.example.app.BudgetApiTest"
rg -n "defaultUsername|getDefaultUser|default_user|@PostConstruct" src/main/kotlin/com/example/app/service
```

**预期结果**

- 三组测试通过。
- 最后一条搜索在运行时 Service 中无输出。
- 跨用户操作统一 404。
- 共享账本代码和授权模型没有变化。

**建议提交信息**

```text
feat: isolate business data by authenticated user
```

---

## 阶段 8：完整验收与文档同步

### Task 14：补齐认证 API、安全、并发和秘密回归矩阵

**目标**

用完整 MockMvc/PostgreSQL 测试矩阵覆盖设计全部正向、负向、安全和并发要求，并确保现有成功契约继续通过。

**修改/新增文件**

- 修改：`backend/src/test/kotlin/com/example/app/auth/AuthRegistrationApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/AuthEmailVerificationApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/AuthLoginApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/RefreshTokenApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/RefreshTokenConcurrencyTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/TokenCleanupIntegrationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/AuthSessionRevocationApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/PasswordFlowApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/rate/PostgresAuthRateLimiterTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/rate/ClientIpResolverTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/security/JwtTokenServiceTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/security/SecurityConfigTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/ApplicationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/support/TestAuthConfiguration.kt`

**先写的失败测试**

- [ ] 建立验收参数化/组合测试，明确覆盖所有 11 个 `/api/auth` 端点。
- [ ] 增加日志捕获测试，注入已知 test-only password/code/access/refresh/Authorization 值，断言响应和日志都不包含这些值。
- [ ] 增加数据库查询计数或 Repository spy 测试，证明普通 transaction/budget 请求不访问 Session、Refresh Token、`tokenVersion` 或 user status。
- [ ] 增加 Access Token 失效边界、Refresh 并发/重放/响应丢失、限流并发、跨用户 404 回归。
- [ ] 增加跨端点限流验收：注册同时占用注册与初次发送规则、初次发送/重发共享 Bucket、登录/验证/刷新/忘记/重置分别调用精确动作，且拒绝发生在密码哈希、邮件发送、challenge HMAC 或 Token 轮换前。
- [ ] 增加 Spring 上下文验收：非 test profile 只能解析到真实 `PostgresAuthRateLimiter`，test profile 只能通过显式 `TestAuthRateLimiter` 覆盖；不存在临时无限制或假生产 Bean。

**最小实施步骤**

- [ ] 所有数据库 API 测试使用 `@PostgresIntegrationTest`；所有邮件使用 `FakeEmailSender`。
- [ ] API 顺序测试使用可记录调用的 `TestAuthRateLimiter`；阈值、HMAC 持久化、并发原子性和 fail-closed 验收使用真实 `postgres-test` 上的 `PostgresAuthRateLimiter`。
- [ ] 保留 `ApplicationTest` 的 health 200。
- [ ] 保留 transaction POST 201、DELETE 204、响应字段结构。
- [ ] 保留 budget POST/GET/DELETE 的现有成功状态码和响应结构。
- [ ] 认证 401/403/409/429/503 和 validation 错误都使用 `ApiErrorResponse`。
- [ ] 静态搜索禁止：

```powershell
rg -n "flyway\.clean|clean-disabled\s*[:=]\s*false" src/test
rg -n "tokenVersion|\"ver\"|sessionRepository.*currentUser|refreshTokenRepository.*currentUser" src/main
rg -n "Redis|spring-data-redis|REDIS_" build.gradle.kts src/main src/test resources
```

第一、第二条应无危险实现命中；第三条必须无 Redis 实现命中。

**精确验证命令**

```powershell
.\gradlew.bat test --rerun-tasks
.\gradlew.bat test --rerun-tasks
```

**预期结果**

- 两次完整测试均通过，不依赖 Flyway clean 或残留测试顺序。
- 报告中 failures=0、errors=0。
- 所有认证、回归、安全和并发测试通过。
- 所有认证端点均在昂贵操作前使用 Task 6 已存在的限流基础；生产上下文没有无限制 fallback。
- 无真实 SMTP、开发数据库或 Redis 访问。

**建议提交信息**

```text
test: complete backend authentication acceptance coverage
```

### Task 15：验证 postgres-dev 启动、健康检查和重复迁移

**目标**

在不发送真实邮件的前提下验证生产配置安全失败、开发库启动、V4 migrate/validate、重复启动和 health。

**修改/新增文件**

- 不新增生产文件。
- 不修改文件；任一验收失败时返回对应 Task 的实际文件范围修正并重新执行该 Task，不在本运行任务中使用 catch-all 修改范围。

**先写的失败测试**

- 本任务以运行验收为主。
- 在独立进程缺少任一必需认证变量时启动，预期在监听端口前安全失败。

**最小实施步骤**

- [ ] 从根目录启动并确认开发 PostgreSQL：

```powershell
docker compose up -d postgres-dev
docker compose ps postgres-dev
```

- [ ] 在单独 PowerShell 会话设置开发 `DB_*`、test-only 本地 RSA key、issuer/audience/kid/pepper，以及不可达的 localhost SMTP 配置；不调用任何发信端点。
- [ ] 从 `backend/` 启动：

```powershell
.\gradlew.bat bootRun
```

- [ ] 从另一会话验证：

```powershell
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/health"
```

- [ ] 正常停止后以相同配置再次启动，验证 Flyway 只 validate 已执行 V4，不重复或修改历史 migration。
- [ ] 缺少 key/pepper 的负向启动只记录安全错误分类，不输出 key、pepper、SMTP password 或完整 JDBC URL。

**精确验证命令**

```powershell
docker compose ps postgres-dev
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/health"
git diff --exit-code -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql
```

**预期结果**

- postgres-dev healthy。
- 两次启动都成功，health 为 200。
- 两次启动均创建真实、fail-closed 的 `PostgresAuthRateLimiter` Bean。
- V4 第二次不重复执行，V1–V3 无差异。
- 没有真实 SMTP 连接或邮件发送。

**建议提交信息**

- 运行验收本身不提交；若测试修正产生变更，使用：

```text
test: harden authentication runtime validation
```

### Task 16：同步现状文档、环境示例和最终范围检查

**目标**

只在实际实现和验收通过后，把当前事实同步到运行/架构文档和安全示例，并用完整提交范围证明未修改 Android、Redis、AI 和 V1–V3。

**修改/新增文件**

- 修改：`README.md`
- 修改：`backend/README.md`
- 修改：`backend/DEVELOPMENT_NEXT_STEPS.md`
- 修改：`.env.example`
- 修改：`backend/.env.example`
- 修改：`AGENTS.md`
- 修改：`backend/AGENTS.md`
- 修改：`docs/architecture.md`
- 修改：`docs/backend-architecture.md`
- 修改：`backend/test_api.http`
- 修改：`backend/verify_installation.ps1`

**先写的失败测试**

- [ ] 静态文档测试/搜索先证明旧事实仍存在：认证“尚未实现”、`default_user` 仍是运行时主体、手工请求没有 Authorization。
- [ ] 静态检查确认示例文件没有真实 key、pepper、Token、SMTP password。

**最小实施步骤**

- [ ] `README.md` 与 `backend/README.md` 更新已实现认证 API、测试方式、后端分支边界和 Android 尚未接入认证的事实。
- [ ] `backend/.env.example` 增加安全占位变量名：JWT issuer/audience/active kid/PKCS#8 private key/X.509 public key、两个 pepper、Spring Mail 和 from address；不包含真实或可用私钥。
- [ ] 根 `.env.example` 继续只服务 Compose，并增加一行明确认证/SMTP 变量属于 Spring Boot 进程和 `backend/.env.example`，不能放入根 `.env` 作为自动加载假设。
- [ ] `AGENTS.md`、`backend/AGENTS.md` 把 v2.1 设计标记为认证实现依据，保留秘密、测试数据库和不修改旧 migration 规则。
- [ ] `docs/architecture.md`、`docs/backend-architecture.md` 区分“已实现后端认证”和“Android 认证尚待 `feature/android-auth`”；记录普通请求无状态 JWT 验证和 PostgreSQL Session/Refresh 事实源。
- [ ] `backend/DEVELOPMENT_NEXT_STEPS.md` 移除“鉴权待设计”和 default_user 运行时兜底陈述，保留 `LEGACY_DEFAULT_USER_REMOVAL` 发布门禁。
- [ ] `backend/test_api.http` 和 `backend/verify_installation.ps1` 只使用手工注入的 Token 变量，不嵌入密码、验证码或 Token；不自动发送真实邮件。
- [ ] 不修改已确认设计文档；代码必须继续与其一致。
- [ ] 文档变更通过本 Task 验证后，使用本 Task 的建议提交信息提交；提交完成后再计算 `$FINAL_HEAD` 和完整 `$IMPLEMENTATION_RANGE`。

**精确验证命令**

```powershell
$DESIGN_SHA = "8ceddab46c62d81b065e0f31d85d1dfdb6445cb3"
$IMPLEMENTATION_BASE_SHA = (git log -1 --format="%H" -- "docs/superpowers/plans/2026-07-18-backend-authentication-implementation-plan.md").Trim()
$FINAL_HEAD = (git rev-parse HEAD).Trim()
$IMPLEMENTATION_RANGE = "${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}"
git merge-base --is-ancestor $DESIGN_SHA $IMPLEMENTATION_BASE_SHA
git diff --check $IMPLEMENTATION_RANGE
git diff --name-status $IMPLEMENTATION_RANGE
git diff --name-only $IMPLEMENTATION_RANGE -- docs/superpowers/plans/2026-07-18-backend-authentication-implementation-plan.md
git diff --name-only $IMPLEMENTATION_RANGE -- android
git diff --exit-code $IMPLEMENTATION_RANGE -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql
rg -n "LEGACY_DEFAULT_USER_REMOVAL" README.md backend/README.md backend/DEVELOPMENT_NEXT_STEPS.md docs
git status --short --branch
```

**预期结果**

- `git diff --check` 通过。
- 设计祖先检查通过；计划文档路径检查无输出，计划提交未计入代码实施范围。
- Android 路径检查无输出。
- V1–V3 diff 退出码 0。
- 发布提醒存在。
- 文档无未决占位内容。
- 工作区干净；未 push、未合并 master。

**建议提交信息**

```text
docs: document backend authentication operations
```

---

## 4. 阶段完成矩阵

| 阶段 | Tasks | 可验证交付 |
| --- | --- | --- |
| 1. 基线与依赖检查 | 1 | DESIGN_SHA、IMPLEMENTATION_BASE_SHA、版本和依赖边界固定 |
| 2. V4 数据库迁移 | 2–4 | 空库/升级 migration、约束、Entity、行锁 Repository |
| 3. 认证配置与安全基础设施 | 5–6 | 固定 RS256、JWT Claims、Argon2id、Security Filter、真实 PostgreSQL 限流、统一错误 |
| 4. 用户、密码与邮箱验证 | 7–8 | 注册、邮件、challenge、邮箱验证自动登录并前置限流 |
| 5. Session 与 Token | 9–11 | 登录、多设备、严格轮换、重放检测、受控清理 |
| 6. 密码与退出流程 | 12 | 当前/全部退出、改密、忘记/重置、延迟失效 |
| 7. 业务所有权隔离 | 13 | Transaction/Budget/Category userId 查询与跨用户 404 |
| 8. 完整验收与文档同步 | 14–16 | 跨端点限流、全量测试、bootRun/health、文档和实施范围验收 |

任务总数：16。

## 5. 设计逐节覆盖索引

| 设计章节 | 实施任务 |
| --- | --- |
| 背景、目标、非目标 | Task 1、16 |
| 总体架构与无状态边界 | Task 5、9、13、14 |
| 身份规范化与 Argon2id | Task 5、7 |
| RS256 Access Token 与 Claims | Task 5、9、12 |
| Session/Refresh Token | Task 4、8–11 |
| 用户状态与安全事件 | Task 3、4、9、12 |
| V4 数据模型 | Task 2–4 |
| EmailSender/challenge | Task 7、8、12 |
| API 契约和统一错误 | Task 5–12、14 |
| 全部核心流程 | Task 7–12 |
| PostgreSQL 限流 | Task 6–10、12、14 |
| 安全边界与秘密 | Task 5–7、12、14–16 |
| 业务所有权隔离 | Task 13 |
| 测试验收 | Task 2–16 |
| 分支顺序与发布门禁 | Task 16 |

## 6. 最终不可变验收

完成全部任务后必须同时满足：

1. 邮箱验证请求包含 `deviceId/deviceName`，成功返回 `AuthTokenResponse` 并自动登录。
2. 密码重置返回 204，不自动登录。
3. Access Token 是固定 RS256、15 分钟、短期无状态 Token。
4. 普通业务请求不查询 Session、Refresh Token、`tokenVersion`、`ver` 或 `userStatus`。
5. Session/Refresh Token 安全事件后立即失效；旧 Access Token 最多延迟 15 分钟失效。
6. Session 为 30 天滑动有效期。
7. Refresh Token 严格轮换、并发单成功、USED 重放撤销、响应丢失安全失败。
8. ACTIVE/USED/REVOKED Token 保留到原始 `expiresAt`，按 `replacedBy` 顺序清理，Session 后置清理。
9. 限流值精确为设计值；challenge 五次失败不是 identifier 时间窗口。
10. 从第一个认证端点出现开始，生产上下文始终使用真实、fail-closed 的 `PostgresAuthRateLimiter`；不存在临时无限制或随后删除的假生产实现。
11. Transaction、Budget、Category 以当前 userId 查询；跨用户统一 404。
12. `default_user` 只作为 LEGACY 历史主体，存在 `LEGACY_DEFAULT_USER_REMOVAL` 发布提醒。
13. 所有数据库测试只连接 postgres-test，不调用 Flyway clean。
14. 所有邮件测试使用 Fake/mock，不连接真实 SMTP。
15. Android、Room、Redis、AI 和 V1–V3 无变化。
16. 完整后端测试、重复 migration、postgres-dev bootRun 和 `/api/health` 通过。
17. 所有实施提交均留在 `feature/backend-auth`，不 push，不合并 `master`。
