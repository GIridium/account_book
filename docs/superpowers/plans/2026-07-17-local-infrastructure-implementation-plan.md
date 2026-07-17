# 本地容器化基础设施与测试数据库安全隔离实施计划

## 计划状态

- 日期：2026-07-17
- 状态：待实施
- 设计依据：`docs/superpowers/specs/2026-07-17-local-infrastructure-design.md`
- 目标分支：`chore/monorepo-migration`
- 实施范围：本地 PostgreSQL Compose 基础设施、测试数据库隔离、相关测试与文档
- 当前阶段限制：本文件只描述实施步骤，不修改配置、测试或业务代码

## 1. 实施目标

按已批准的方案 A 完成以下结果：

1. 根目录提供两个 PostgreSQL 16 Compose service。
2. 开发库和测试库使用不同端口、数据库、用户、密码变量和 named volume。
3. Spring Boot 继续在 Windows 主机运行。
4. 后端测试只读取 `TEST_DB_*`，没有普通 `DB_*` 回退。
5. 所有数据库集成测试在 Flyway migration 前验证测试目标。
6. 删除 `TransactionApiTest` 中的 `flyway.clean()` 和 clean 临时放开。
7. 测试业务数据通过 `@Transactional` 回滚。
8. 更新会因新基础设施而失效的运行与架构文档。

## 2. 实施约束

实施期间不得：

- 修改 Android 代码或 Room Schema。
- 修复 `localId` / `remoteId`。
- 修改后端业务 Controller、Service、Repository、DTO 或 Entity。
- 修改 `backend/src/main/resources/application.yml`。
- 修改 V1–V3 Flyway migration。
- 新增、删除或升级 Gradle 依赖。
- 使用 H2 或 Testcontainers。
- 加入 Redis、`REDIS_*`、Spring Data Redis 或 Redis 业务设计。
- 创建 Dockerfile、自定义 PostgreSQL 镜像、初始化 SQL 或 `docker/` 目录。
- 容器化 Spring Boot。
- 将真实密码写入受版本控制文件、命令输出、测试报告、完成报告或聊天；真实密码仅允许由用户保存在被 Git 忽略的根 `.env` 和当前进程环境变量中。
- 将本地 Compose 描述为生产部署方案。

实施提交必须按仓库授权规则执行。本计划中的提交消息是建议检查点，不代表自动获得提交或推送权限。

## 3. 预期文件变更

### 新增

| 文件 | 用途 |
| --- | --- |
| `compose.yaml` | 定义 `postgres-dev` 和 `postgres-test` |
| `.env.example` | 说明 Compose 密码变量，只有安全占位值 |
| `backend/src/test/resources/application-test.yml` | 只从 `TEST_DB_*` 读取测试数据源 |
| `backend/src/test/kotlin/com/example/app/support/TestDatabaseTargetValidator.kt` | 解析并校验测试 JDBC URL 和用户名 |
| `backend/src/test/kotlin/com/example/app/support/TestDatabaseSafetyConfig.kt` | 在 Flyway migrate 前校验配置目标和实际数据库 |
| `backend/src/test/kotlin/com/example/app/support/PostgresIntegrationTest.kt` | 统一启用 test profile 和安全配置 |
| `backend/src/test/kotlin/com/example/app/support/TestDatabaseTargetValidatorTest.kt` | 不连接数据库的目标校验单元测试 |

### 修改

| 文件 | 修改目的 |
| --- | --- |
| `backend/src/test/kotlin/com/example/app/ApplicationTest.kt` | 使用统一数据库集成测试入口 |
| `backend/src/test/kotlin/com/example/app/TransactionApiTest.kt` | 移除 clean，使用统一测试入口并保留事务回滚 |
| `README.md` | 增加 Compose 流程，更新开发和测试连接方式 |
| `backend/README.md` | 删除旧 JDK、旧路径和不安全测试说明，指向安全流程 |
| `backend/.env.example` | 更新 Windows 主机运行所需开发和测试变量示例 |
| `backend/DEVELOPMENT_NEXT_STEPS.md` | 删除“自动启动 PostgreSQL 容器”的错误描述 |
| `docs/architecture.md` | 记录 Windows Spring Boot 与本地 Compose PostgreSQL 的关系 |
| `docs/backend-architecture.md` | 将 clean 风险更新为已移除后的测试隔离事实 |

### 明确不修改

- `.gitignore`：已忽略真实 `.env` 并允许 `.env.example`。
- `backend/build.gradle.kts`：不改变 H2、PostgreSQL、Flyway 或测试依赖。
- `backend/src/main/resources/application.yml`。
- `backend/src/main/resources/db/migration/V1__Init_Schema.sql`。
- `backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql`。
- `backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql`。
- `android/` 下所有文件。

## 4. 实施顺序总览

```text
基线确认
  ↓
Compose 与根环境示例
  ↓
测试目标校验单元测试
  ↓
测试目标校验实现
  ↓
application-test.yml 与统一测试入口
  ↓
移除 flyway.clean()
  ↓
静态安全检查
  ↓
启动 postgres-test 并验证失败保护
  ↓
运行后端测试
  ↓
启动 postgres-dev 并验证后端连接
  ↓
更新文档
  ↓
最终范围与安全检查
```

在 clean 调用删除、安全配置生效之前，不运行现有 Spring Boot 数据库测试。

## 5. 任务 0：实施前基线确认

本任务只在本实施计划已经提交、团队明确授权正式实施后开始。开始任何方案 A 文件修改前，必须记录一次不可变实施基线。

### 读取

- `README.md`
- `AGENTS.md`
- `backend/AGENTS.md`
- `docs/architecture.md`
- `docs/backend-architecture.md`
- 已批准设计文档
- 本实施计划

### 检查

在仓库根目录执行：

```powershell
git status --short --branch
git log -1 --oneline --decorate
$BASE_SHA = (git rev-parse HEAD).Trim()
docker version
docker compose version
```

`BASE_SHA` 规则：

- `$BASE_SHA` 必须在计划文档提交完成后、正式实施的第一处文件修改前记录。
- 该值表示方案 A 实施前的仓库提交，不得在中间提交后重新计算或覆盖。
- 实施期间的未提交变更仍使用 `git diff` 检查，暂存变更仍使用 `git diff --cached` 检查。
- 最终验收使用 `$BASE_SHA..HEAD`，覆盖已经提交的全部实施变更；普通 `git diff` 不能替代该提交范围。
- 如果 PowerShell 会话结束，继续实施前必须使用任务 0 已记录的同一 SHA 恢复 `$BASE_SHA`，不得改用当时的新 `HEAD`。
- 完成报告必须记录 `BASE_SHA` 和最终 `HEAD`。

### 通过条件

- 没有来源不明的工作区改动。
- 当前分支符合任务要求。
- `BASE_SHA` 已记录，且对应正式实施开始前的 `HEAD`。
- Docker Engine 和 Compose 可用。
- 主机已有 `5432` 不需要停止。

如果工作区有其他改动，先报告，不覆盖、不暂存、不清理。

## 6. 任务 1：添加 Compose PostgreSQL 基础设施

### 文件

- 新增：`compose.yaml`
- 新增：`.env.example`

### 1.1 先创建安全环境示例

根 `.env.example` 只包含：

```dotenv
# Docker Compose 本地 PostgreSQL 密码示例；真实 .env 不得提交。
POSTGRES_DEV_PASSWORD=change_me_dev
POSTGRES_TEST_PASSWORD=change_me_test
```

要求：

- 两个变量使用不同安全占位值。
- 不加入 `DB_*`、`TEST_DB_*` 或 `REDIS_*`。
- 不加入真实凭据。
- 注释说明 Spring Boot 不会自动读取根 `.env`。

根 `.env` 的责任和边界：

- 根 `.env` 是被 Git 忽略的本地运行文件，不属于仓库交付文件。
- 默认由用户根据根 `.env.example` 手动创建 `.env`，并填写两个不同的真实密码。
- 真实数据库密码只允许存在于本地 `.env` 和用户当前进程的环境变量中。
- 不得把真实密码写入受版本控制文件、命令输出、测试报告、完成报告或聊天。
- Codex 不创建、不填充、不读取、不输出 `.env` 内容，也不要求用户把密码粘贴到聊天。
- Codex 对 `.env` 只允许检查文件是否存在、是否被 Git 忽略，以及 `docker compose config --quiet` 是否通过。
- 不得使用 `Get-Content .env`、`type .env`、`cat .env` 或会输出解析后 Compose 配置的命令。
- “不得写入真实密码”指不得写入仓库交付物和任何输出；用户在本机手动写入被忽略的 `.env` 是运行前提，不构成仓库变更。

### 1.2 创建 compose.yaml

`postgres-dev` 必须配置：

- image：`postgres:16`
- bind：`127.0.0.1:15432:5432`
- database：`account_book`
- username：`account_book_dev`
- password：`${POSTGRES_DEV_PASSWORD:?请在根目录 .env 中设置开发数据库密码}`
- volume：`postgres_dev_data`
- healthcheck：`pg_isready -U account_book_dev -d account_book`

`postgres-test` 必须配置：

- image：`postgres:16`
- bind：`127.0.0.1:15433:5432`
- database：`account_book_test`
- username：`account_book_test`
- password：`${POSTGRES_TEST_PASSWORD:?请在根目录 .env 中设置测试数据库密码}`
- volume：`postgres_test_data`
- healthcheck：`pg_isready -U account_book_test -d account_book_test`

两个 healthcheck 统一使用：

```yaml
interval: 5s
timeout: 5s
retries: 10
start_period: 5s
```

Compose 顶层定义两个不同 named volume，不增加 Redis、应用 service、自定义 network 或 Dockerfile。

### 1.3 静态验证

先从仓库根目录执行：

```powershell
Test-Path -LiteralPath .env
git check-ignore -q -- .env
docker compose config --quiet
```

通过条件：

- `Test-Path` 返回 `True`。
- `git check-ignore -q -- .env` 退出码为 0。
- `docker compose config --quiet` 无输出且退出码为 0。
- 通过 `compose.yaml` 的受版本控制内容确认 service 只有 `postgres-dev`、`postgres-test`，volume 只有 `postgres_dev_data`、`postgres_test_data`。

如果 `.env` 尚不存在，Codex 必须在执行 `docker compose config --quiet` 和任何容器启动验证前暂停，并明确通知用户：

1. 在仓库根目录手动将 `.env.example` 复制为 `.env`。
2. 在本地编辑 `.env`，为开发库和测试库填写两个不同的真实密码。
3. 不要在聊天中发送密码；保存文件后只需确认准备完成。

用户确认完成后，Codex只能执行上述三项检查；不要把 `.env` 内容或解析后的完整 Compose 配置复制到日志或报告。

### 建议提交检查点

```text
chore: add local postgres compose services
```

仅在获得提交授权后执行。

## 7. 任务 2：先编写测试目标校验单元测试

### 文件

- 新增：`backend/src/test/kotlin/com/example/app/support/TestDatabaseTargetValidatorTest.kt`

### 测试用例

为纯 Kotlin 校验器定义以下行为：

1. 接受 `localhost:15433/account_book_test` 和用户 `account_book_test`。
2. 接受 `127.0.0.1:15433/account_book_test`。
3. 拒绝主机端口 `5432`。
4. 拒绝开发端口 `15432`。
5. 拒绝数据库 `account_book`。
6. 拒绝用户名 `account_book_dev`。
7. 拒绝非本机 host。
8. 拒绝无显式端口的 URL。
9. 拒绝格式错误、空白或非 PostgreSQL JDBC URL。
10. 错误消息只能包含期望 host、端口、数据库和用户名，不包含密码。

### 首次运行

在 `backend/` 目录只运行该纯单元测试：

```powershell
.\gradlew.bat test --tests "com.example.app.support.TestDatabaseTargetValidatorTest"
```

首次应因实现尚不存在而失败。该测试不能加载 Spring 上下文或连接数据库。

## 8. 任务 3：实现测试连接目标校验器

### 文件

- 新增：`backend/src/test/kotlin/com/example/app/support/TestDatabaseTargetValidator.kt`

### 职责

实现纯函数或无状态对象：

```text
validate(jdbcUrl, username)
```

校验流程：

1. 确认 URL 以 `jdbc:postgresql://` 开头。
2. 使用 URI/JDBC 结构解析，不使用字符串包含判断。
3. host 必须为 `localhost` 或 `127.0.0.1`。
4. port 必须精确为 `15433`。
5. database path 去掉前导 `/` 后必须精确为 `account_book_test`。
6. username 必须精确为 `account_book_test`。
7. 失败时抛出启动阻断异常。
8. 异常不得接收、保存或输出密码。

### 验证

再次运行：

```powershell
.\gradlew.bat test --tests "com.example.app.support.TestDatabaseTargetValidatorTest"
```

预期全部通过。此时仍不运行任何 Spring Boot 集成测试。

## 9. 任务 4：增加 test profile 和 Flyway 前安全校验

### 文件

- 新增：`backend/src/test/resources/application-test.yml`
- 新增：`backend/src/test/kotlin/com/example/app/support/TestDatabaseSafetyConfig.kt`

### 4.1 application-test.yml

配置必须采用无默认值占位符：

```yaml
spring:
  datasource:
    url: ${TEST_DB_URL}
    username: ${TEST_DB_USERNAME}
    password: ${TEST_DB_PASSWORD}
    driver-class-name: org.postgresql.Driver
  flyway:
    enabled: true
    clean-disabled: true
```

禁止：

- `${TEST_DB_URL:${DB_URL}}`
- 测试 URL、用户或密码默认值
- H2 driver 或内存数据库
- `clean-disabled: false`

### 4.2 TestDatabaseSafetyConfig

创建 test-scope `@TestConfiguration`，提供安全 `FlywayMigrationStrategy`。

策略执行顺序必须是：

1. 从 Spring Environment 使用 `getRequiredProperty` 读取 `TEST_DB_URL` 和 `TEST_DB_USERNAME`。
2. 调用 `TestDatabaseTargetValidator.validate(...)`。
3. 只有配置目标通过后，才从 Flyway DataSource 获取连接。
4. 执行只读查询 `SELECT current_database()`。
5. 实际数据库名必须精确为 `account_book_test`。
6. 关闭 ResultSet、Statement 和 Connection。
7. 只有全部检查通过后调用 `flyway.migrate()`。
8. 不调用 `flyway.clean()`。

主机端口必须从 `TEST_DB_URL` 校验。数据库内部端口是容器内 `5432`，不能拿它代替主机端口 `15433`。

错误信息允许包含：

- 期望端口 `15433`
- 期望数据库 `account_book_test`
- 期望用户 `account_book_test`
- 实际非秘密 host、port、database、username

错误信息不得包含密码或完整连接属性。

## 10. 任务 5：建立统一数据库集成测试入口

### 文件

- 新增：`backend/src/test/kotlin/com/example/app/support/PostgresIntegrationTest.kt`

### 统一注解职责

创建测试元注解，将以下能力组合：

- `@SpringBootTest`
- `@AutoConfigureMockMvc`
- `@ActiveProfiles("test")`
- `@Import(TestDatabaseSafetyConfig::class)`

`@Transactional` 不放入共享注解。需要事务回滚的测试类继续显式声明，避免未来非事务型集成测试被隐式包裹。

### 应用规则

所有加载数据库的 `@SpringBootTest` 必须使用该入口。任何新增数据库集成测试如果未启用 test profile 和安全配置，应在代码审查中拒绝。

## 11. 任务 6：迁移现有测试并移除 clean

### 文件

- 修改：`backend/src/test/kotlin/com/example/app/ApplicationTest.kt`
- 修改：`backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`

### ApplicationTest

- 用 `@PostgresIntegrationTest` 替代直接的 `@SpringBootTest` 和 `@AutoConfigureMockMvc`。
- 保留现有健康检查断言。
- 不增加业务写入。

### TransactionApiTest

删除：

- `@TestPropertySource(properties = ["spring.flyway.clean-disabled=false"])`
- 嵌套 `FlywayConfig`
- `flyway.clean()`
- 手动 `flyway.migrate()`
- 关于 clean 保持测试数据库干净的注释

替换：

- 使用 `@PostgresIntegrationTest`
- 保留类级 `@Transactional`
- 保留账单 CRUD 和 DELETE 204 断言
- 将事务注释改为“回滚本测试方法产生的业务数据”，不声称回滚 Flyway

### 静态安全检查

在仓库根目录执行：

```powershell
rg -n "flyway\.clean|clean-disabled\s*[:=]\s*false" backend/src/test
rg -n "\$\{DB_URL|\$\{DB_USERNAME|\$\{DB_PASSWORD" backend/src/test/resources
```

预期两条命令都无输出。

同时执行：

```powershell
rg -n "TEST_DB_URL|TEST_DB_USERNAME|TEST_DB_PASSWORD" backend/src/test
```

预期只出现在 test profile、安全配置和必要测试说明中。

### 建议提交检查点

```text
test: isolate postgres integration database
```

仅在获得提交授权后执行。

## 12. 任务 7：启动测试 PostgreSQL 并验证失败保护

以下步骤只在任务 1–6 完成并通过静态检查后执行。

本任务中的 Gradle 命令从 `backend/` 目录执行；Docker Compose 命令从仓库根目录执行。

### 7.1 启动测试容器

从仓库根目录执行：

```powershell
docker compose up -d postgres-test
docker compose ps postgres-test
```

预期 `postgres-test` 为 healthy。此时不需要启动 `postgres-dev`。

### 7.2 设置正确测试环境

在当前 PowerShell 会话设置：

```powershell
$env:TEST_DB_URL = "jdbc:postgresql://localhost:15433/account_book_test"
$env:TEST_DB_USERNAME = "account_book_test"
$env:TEST_DB_PASSWORD = "<本地测试数据库密码>"
```

尖括号内容是本地输入说明。真实密码由用户在自己的当前 PowerShell 会话中设置；Codex 不读取、不回显，也不要求用户将其复制到文档、报告或聊天。

### 7.3 验证错误端口会提前失败

临时把测试 URL 改为开发端口和开发数据库：

```powershell
$env:TEST_DB_URL = "jdbc:postgresql://localhost:15432/account_book"
.\gradlew.bat test --tests "com.example.app.ApplicationTest"
```

预期：

- 测试失败。
- 错误明确指出测试目标不安全。
- 不尝试连接数据库。
- Flyway 不执行 migration。

随后立即恢复正确 `TEST_DB_URL`。

### 7.4 验证错误用户名会提前失败

临时把 `TEST_DB_USERNAME` 设置为非测试用户并运行同一目标测试。

预期：

- 在数据库连接和 migration 前失败。
- 错误不包含密码。

随后恢复 `account_book_test`。

### 7.5 验证变量缺失会失败

在独立 PowerShell 会话或保存并恢复原值后，移除一个 `TEST_DB_*` 变量并运行目标测试。

预期 Spring 配置解析失败，不回退到 `DB_*`。

负向验证必须确保环境变量在每次检查后恢复，不能把错误目标遗留给后续正向测试。

## 13. 任务 8：验证实际数据库和无 clean 行为

### 8.1 正向集成测试

确认三个 `TEST_DB_*` 都是正确测试目标后，在 `backend/` 执行：

```powershell
.\gradlew.bat test --rerun-tasks
```

预期：

- `ApplicationTest` 通过。
- `TransactionApiTest` 通过。
- DELETE 仍返回 204。
- Flyway 只 migrate 尚未执行的 migration。
- 没有 clean 日志。

### 8.2 运行两次

再次执行：

```powershell
.\gradlew.bat test --rerun-tasks
```

预期第二次同样通过，证明测试不依赖每次清空 Schema。

### 8.3 sentinel 验证

在测试数据库中创建无业务数据的临时 sentinel table：

```powershell
docker compose exec postgres-test psql -U account_book_test -d account_book_test -c "CREATE TABLE IF NOT EXISTS test_clean_sentinel (id INTEGER PRIMARY KEY);"
```

运行一次完整测试后查询：

```powershell
docker compose exec postgres-test psql -U account_book_test -d account_book_test -c "SELECT to_regclass('public.test_clean_sentinel');"
```

预期返回 `test_clean_sentinel`，证明测试没有删除 Schema。

验证后删除 sentinel：

```powershell
docker compose exec postgres-test psql -U account_book_test -d account_book_test -c "DROP TABLE test_clean_sentinel;"
```

sentinel 仅用于测试数据库安全验收，不加入 migration。

### 8.4 报告检查

检查最新测试报告：

```powershell
rg -n "Successfully cleaned|CleanExecutor" backend/build/test-results backend/build/reports
```

预期无输出。

## 14. 任务 9：验证开发 PostgreSQL 和 Windows Spring Boot

### 9.1 启动开发容器

```powershell
docker compose up -d postgres-dev
docker compose ps postgres-dev
```

预期 `postgres-dev` 为 healthy。

### 9.2 设置开发运行环境

在运行 Spring Boot 的 PowerShell 会话中设置：

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:15432/account_book"
$env:DB_USERNAME = "account_book_dev"
$env:DB_PASSWORD = "<本地开发数据库密码>"
```

真实密码由用户在自己的当前 PowerShell 会话中设置；Codex 只在用户确认环境变量已准备后继续，不读取或输出其值。

### 9.3 启动和健康检查

从 `backend/` 执行：

```powershell
.\gradlew.bat bootRun
```

在另一 PowerShell 会话检查：

```powershell
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/health"
```

预期返回现有健康响应。验证后正常停止 Spring Boot，不停止或修改主机原有 `5432` PostgreSQL。

### 9.4 隔离验证

停止 `postgres-dev`，保持 `postgres-test` healthy，再使用正确 `TEST_DB_*` 运行后端测试。

预期测试继续通过，证明测试不依赖开发容器。

恢复 `postgres-dev` 前先确认没有端口或容器异常。

## 15. 任务 10：更新运行与架构文档

文档更新必须在实际验证结果明确后进行，不能把未验证行为写成事实。

### README.md

更新：

- 环境要求加入 Docker Desktop 或兼容 Docker Engine。
- 增加由用户手动执行根 `.env.example` → `.env` 的本地准备说明，并明确 Codex 不读取 `.env`。
- 增加两个 Compose service 的启动、状态和停止命令。
- 开发连接改为 `localhost:15432/account_book` 和开发用户。
- 测试连接改为 `localhost:15433/account_book_test` 和测试用户。
- 测试命令使用 `TEST_DB_*`。
- 删除“TransactionApiTest 会执行 flyway.clean()”的当前事实描述。
- 明确测试不自动删除数据库或 volume。
- 明确 Spring Boot 和 `.env` 的加载边界。

### backend/README.md

更新：

- Java 要求改为 21。
- 删除旧绝对路径。
- 删除未设置测试数据库的裸 test 命令。
- 简化为指向根 README 的 Compose 和安全测试流程。

### backend/.env.example

更新为 Windows 主机 Spring Boot 变量说明：

- 开发 `DB_*` 示例使用端口 `15432` 和用户 `account_book_dev`。
- 测试使用独立 `TEST_DB_*` 示例，端口 `15433` 和用户 `account_book_test`。
- 明确本文件和根 `.env` 都不会被 Spring Boot 自动加载。
- 不加入真实密码、Redis、认证或 AI 变量。

### backend/DEVELOPMENT_NEXT_STEPS.md

更新：

- 删除“测试自动启动 PostgreSQL 容器”的错误描述。
- 说明 PostgreSQL test service 需要通过 Compose 显式启动。
- 说明测试使用 test profile、`TEST_DB_*` 和事务回滚，不执行 Flyway clean。

### docs/architecture.md

更新当前本地开发结构：

```text
Windows Spring Boot
  ├─ postgres-dev  / 15432
  └─ postgres-test / 15433
```

继续明确 Room 属于 Android，不把 Compose PostgreSQL 描述为 Android 数据库或生产架构。

### docs/backend-architecture.md

将测试安全章节更新为：

- test profile 已存在。
- 测试只使用 `TEST_DB_*`。
- URL、用户和实际数据库在 migration 前校验。
- `flyway.clean()` 已移除。
- 业务数据由事务回滚。
- PostgreSQL 16 Compose 仅是本地开发基础设施。

### 建议提交检查点

```text
docs: document local postgres workflow
```

仅在获得提交授权后执行。

## 16. 任务 11：最终静态检查

### 未提交与暂存检查

实施期间和每次提交前，在仓库根目录继续执行：

```powershell
git diff --check
git diff --stat
git diff --name-only
git diff --cached --check
git diff --cached --stat
git diff --cached --name-only
git status --short
```

这些命令只检查尚未提交或已暂存的变更，不能作为最终提交范围验收的替代。

### 已提交实施范围检查

所有获授权的实施提交完成后，记录最终提交并建立固定验收范围：

```powershell
$FINAL_HEAD = (git rev-parse HEAD).Trim()
$IMPLEMENTATION_RANGE = "${BASE_SHA}..${FINAL_HEAD}"
git diff --check $IMPLEMENTATION_RANGE
git diff --stat $IMPLEMENTATION_RANGE
git diff --name-status $IMPLEMENTATION_RANGE
git diff --name-only $IMPLEMENTATION_RANGE
```

通过条件：

- `$BASE_SHA` 仍是任务 0 记录的不可变值，`FINAL_HEAD` 是最终实施提交。
- `git diff --check $IMPLEMENTATION_RANGE` 无输出且退出码为 0。
- 完整文件列表只能来自本计划“新增”和“修改”列表。
- 工作区和暂存区没有遗漏在最终提交范围之外的实施变更。

如果尚未获得实施提交授权，则不得伪造提交范围验收；应将该项报告为等待授权，并继续用 `git diff` 和 `git diff --cached` 报告未提交状态。

### 受保护文件范围检查

Android、后端生产代码、构建依赖和 migration 必须基于完整提交范围检查，不能只检查当前工作区：

```powershell
git diff --name-only $IMPLEMENTATION_RANGE -- android
git diff --name-only $IMPLEMENTATION_RANGE -- backend/src/main
git diff --name-only $IMPLEMENTATION_RANGE -- backend/build.gradle.kts
```

预期：

- Android 无输出。
- `backend/src/main` 无输出。
- `backend/build.gradle.kts` 无输出。

### migration 完整性检查

```powershell
git diff --exit-code $IMPLEMENTATION_RANGE -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql
```

预期退出码 0。

### 范围关键词检查

```powershell
rg -n "redis|REDIS_|spring-data-redis|testcontainers|Dockerfile" compose.yaml .env.example backend/src/test README.md backend/README.md backend/.env.example docs/architecture.md docs/backend-architecture.md
```

允许命中文档中的“本阶段未接入”说明；不得存在 Redis service、依赖、变量或 Dockerfile 引用为已实现事实。

### 秘密检查

不得通过读取 `.env` 执行秘密检查。只允许执行：

```powershell
Test-Path -LiteralPath .env
git check-ignore -q -- .env
docker compose config --quiet
```

同时只检查受版本控制文件中是否存在明显的凭据错误；只报告命中文件和风险，不打印疑似秘密值。至少确认：

- 根 `.env` 存在、被 Git 忽略且未进入提交范围。
- `.env.example` 只有安全占位值。
- YAML 和 Kotlin 没有真实密码。
- 测试失败信息和测试报告不包含密码。

如果 `.env` 不存在，按任务 1.3 暂停容器启动和运行验证，并向用户给出手动创建说明；不得由 Codex 代填或从其他位置寻找密码。

## 17. 任务 12：最终运行验证

完成静态检查后执行：

```powershell
docker compose config --quiet
docker compose ps
```

预期：

- `postgres-dev` healthy。
- `postgres-test` healthy。

在 `backend/` 使用正确 test 环境执行：

```powershell
.\gradlew.bat test
```

记录：

- 测试总数。
- failures、errors、skipped。
- `ApplicationTest` 结果。
- `TransactionApiTest` 结果。
- 测试连接的数据库类型、数据库名和端口；不记录密码。
- 测试日志中不存在 Flyway clean。

Android 没有改动，因此不运行 Android 测试；交付报告中明确说明未运行的原因。

## 18. 建议提交拆分

提交只在用户明确授权后进行，建议顺序：

1. `chore: add local postgres compose services`
   - `compose.yaml`
   - 根 `.env.example`

2. `test: isolate postgres integration database`
   - `application-test.yml`
   - test support 文件
   - `ApplicationTest.kt`
   - `TransactionApiTest.kt`

3. `docs: document local postgres workflow`
   - README 和架构文档
   - `backend/.env.example`
   - 旧后端说明修正

每次提交前执行：

```powershell
git diff --check
git diff --name-only
git diff --cached --check
git diff --cached --name-only
git status --short
```

不得执行 `git push`，除非另行获得明确授权。

## 19. 验收矩阵

| 验收项 | 验证方式 | 通过标准 |
| --- | --- | --- |
| Compose service 范围 | `compose.yaml` 静态检查与 `docker compose config --quiet` | 只有 `postgres-dev`、`postgres-test` |
| PostgreSQL 版本 | `compose.yaml` 静态检查 / 容器状态 | 两者均为 `postgres:16` |
| 端口隔离 | `compose.yaml` 静态检查 | `127.0.0.1:15432` 与 `127.0.0.1:15433` |
| 用户隔离 | `compose.yaml` 静态检查 | 开发、测试用户不同 |
| volume 隔离 | `compose.yaml` 静态检查 | 两个独立 named volume |
| 健康检查 | `docker compose ps` | 两个 service 均 healthy |
| 主机 5432 不冲突 | Compose config / 启动结果 | Compose 不绑定 5432 |
| 测试变量隔离 | `application-test.yml` 与静态搜索 | 只有 `TEST_DB_*`，无回退 |
| 错误目标保护 | 负向测试 | migration 前失败 |
| 实际数据库保护 | 安全 strategy | `current_database()` 为 `account_book_test` |
| Flyway clean 移除 | `rg` 与测试日志 | 无 clean 调用、配置或日志 |
| 事务回滚 | 测试重复运行 | 两次运行均通过，无数据依赖 |
| Schema 保留 | sentinel 验证 | 完整测试后 sentinel 仍存在 |
| 开发连接 | bootRun + health | Windows Spring Boot 连接 15432 成功 |
| 测试独立 | 停止 dev 后运行 test | 测试继续通过 |
| 完整实施文件范围 | `git diff --name-only $BASE_SHA..HEAD` | 只有计划批准的新增和修改文件 |
| migration 未修改 | `git diff --exit-code $BASE_SHA..HEAD -- V1–V3` | V1–V3 无差异 |
| 后端生产代码未修改 | `git diff --name-only $BASE_SHA..HEAD -- backend/src/main` | 无差异 |
| 依赖未修改 | `git diff --name-only $BASE_SHA..HEAD -- backend/build.gradle.kts` | 无差异 |
| Android 未修改 | `git diff --name-only $BASE_SHA..HEAD -- android` | 无差异 |
| Redis 未接入 | Compose、依赖和变量检查 | 无 Redis service、依赖、变量 |
| 无真实秘密 | Git 状态和内容检查 | 只有安全占位值 |

## 20. 回退计划

如果实施验证失败：

1. 停止本次 Compose service：

   ```powershell
   docker compose down
   ```

2. 默认保留两个 named volume。
3. 不执行带 volume 删除参数的命令，除非用户明确接受删除 Compose 本地数据。
4. 不修改或停止 Windows 现有 PostgreSQL `5432`。
5. 撤回尚未提交的本任务文件时，仅处理本任务明确范围，不覆盖用户其他改动。
6. 已提交变更使用 Git revert 形成回退提交，不使用破坏性 reset。
7. 恢复旧连接方式时，通过 Windows 进程环境重新指定原有数据库，不把旧密码写入仓库。

测试安全代码如果未通过验收，不得通过重新加入 `flyway.clean()` 来绕过。

## 21. 实施完成报告

实施完成后向用户报告：

1. 任务 0 记录的 `BASE_SHA`。
2. 最终实施提交的 `HEAD`，以及实际验收范围 `BASE_SHA..HEAD`。
3. 新增和修改的文件。
4. Compose service、端口、数据库、用户和 volume 摘要。
5. `docker compose config --quiet` 和健康状态。
6. 负向安全测试结果。
7. 后端测试结果。
8. sentinel 无 clean 验证结果。
9. 使用完整提交范围证明 V1–V3、后端生产代码、Android 和依赖未修改。
10. 文档更新摘要。
11. Git 状态。
12. 未执行的操作，特别是未推送、未加入 Redis、未容器化后端。

完成报告不得包含真实密码、`.env` 内容或可还原秘密的命令输出。
