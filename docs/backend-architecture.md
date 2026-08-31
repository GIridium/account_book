# 后端架构 v0.1

## 文档状态

- 版本：v0.1
- 适用目录：`backend/`
- 状态：仓库规范基线
- 目的：记录当前可验证实现、团队确定的后端规则和待审查事项

后端认证以已确认的 v2.1 设计文档为准；本文记录实际实现架构。Android Cutover 认证与 personal 账本同步已经实现并通过 Task 25 跨端验收；共享账本授权、正式 AI 与生产部署仍保持未实现状态。

## 当前技术栈

| 类别 | 当前实现 |
| --- | --- |
| 语言 | Kotlin 2.0.21 |
| 应用框架 | Spring Boot 3.3.5 |
| Java | Java 21 toolchain |
| 构建 | Gradle Wrapper |
| Web | Spring MVC |
| 数据访问 | Spring Data JPA |
| 数据库 | PostgreSQL |
| 数据库迁移 | Flyway |
| 参数校验 | Jakarta Validation |
| 测试 | JUnit 5、Spring Boot Test、MockMvc |

H2 runtime 依赖已移除。正式运行和 test profile 都明确使用 PostgreSQL driver，测试目标由独立 PostgreSQL 16 Compose service 提供。

## 为什么暂时保留 Kotlin + Spring Boot

当前 Android 和后端都使用 Kotlin，后端账单、预算、健康检查、JPA 实体、Repository、Flyway migration 和集成测试已经建立。现阶段保留 Kotlin + Spring Boot 可以：

- 避免在 monorepo 迁移刚完成时引入无关的框架迁移风险。
- 复用现有实现和测试基础。
- 继续使用 Spring 在 Web、Validation、JPA 和配置管理方面的能力。
- 让后续审查集中在安全、数据一致性和接口契约，而不是重写技术栈。

这是一项当前阶段的工程约束，不代表永远禁止评估其他方案；任何核心技术变更都必须先说明动机、成本和迁移计划。

## 当前目录与分层

```text
backend/
├── src/main/kotlin/com/example/app/
│   ├── controller/
│   ├── dto/
│   ├── exception/
│   ├── model/
│   ├── repository/
│   └── service/
├── src/main/resources/
│   ├── application.yml
│   └── db/migration/
├── src/test/kotlin/com/example/app/
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew / gradlew.bat
```

当前已有：

- `HealthController`、`TransactionController`、`BudgetController`。
- `HealthService`、`TransactionService`、`BudgetService`。
- 认证邮件使用专用有界执行器、`AuthMailTaskDispatcher` 和后台事务处理器；限流与认证状态清理使用独立批次事务 Bean。
- Bill、Budget、Category、User、SavingGoal、SharedBook 等 Entity 或模型。
- 对应的 JPA Repository。
- 请求 DTO、类型明确的 `ApiErrorResponse` 和 `GlobalExceptionHandler`。
- Flyway `V1` 至 `V5` migration；V5 增加 Android personal 同步契约，V1～V4 受保护且保持不变。
- 认证、Refresh 并发、限流并发、用户隔离、健康检查和业务回归测试。

当前已实现注册、登录、Spring Security、Token/Session、密码流程、V5 Transaction/Budget/Category 与业务所有权隔离；Android 已消费这些契约。AI 后端接口和共享账本授权尚未实现。

## 目标分层职责

### Controller

- 映射 HTTP 路径和方法。
- 接收请求 DTO。
- 触发 Jakarta Validation。
- 将 Service 结果转换为合适的 HTTP 响应和状态码。
- 不直接访问 Repository，不承载核心业务逻辑。

### Service

- 实现业务规则。
- 协调多个 Repository 或外部服务。
- 定义事务边界。
- 根据认证上下文处理当前用户；业务运行时不得依赖硬编码默认用户。

### Repository

- 封装持久化查询和写入。
- 使用 Spring Data JPA 或经过审查的自定义查询。
- 不负责 HTTP 响应和接口协议。

### DTO

- 表达外部 API 请求或响应契约。
- 请求模型使用 Jakarta Validation 声明输入约束。
- 不直接把持久化 Entity 暴露为请求模型。
- Entity 与 API 模型的边界应在后端审查中继续核对。

### Entity

- 映射数据库表、字段和关系。
- 与 Flyway 管理的数据库结构保持一致。
- 不承载客户端输入校验或 HTTP 协议职责。

## API 规则

- 当前 API 路径以 `/api` 开头。
- 优先使用标准 HTTP 状态码表达结果。
- 当前 `POST /api/transactions` 成功返回 `201 Created`。
- 当前 `DELETE /api/transactions/{id}` 成功返回 `204 No Content`，响应不得包含 body。
- 不机械地为所有成功结果增加统一 JSON 包装。
- 完整统一响应格式尚未确定，不应提前写成既定规则。
- 新增或变更 API 时必须检查 Android Retrofit 定义、后端实现、测试和文档。

## 参数校验与异常

- 当前请求 DTO 使用 Jakarta Validation。
- `GlobalExceptionHandler` 统一返回 `ApiErrorResponse`，字段为 `timestamp`、`status`、`code`、`error`、`message` 和 `fieldErrors`。
- Validation 错误使用类型明确的 `FieldValidationError` 列表，不返回 rejected value。
- 受控 4xx 保留安全业务消息；未知异常和其他 5xx 只返回通用消息。
- `server.error` 默认不包含堆栈、异常、内部消息或 binding error。
- 服务端可以记录必要异常堆栈和不含 query string 的 method、URI，但不主动记录请求体、Header、密码、Token 或完整 JDBC URL。
- 追踪标识和国际化方式仍需后续设计。

## 数据库与 Flyway

- PostgreSQL 是当前主数据库。
- 数据库结构通过 `src/main/resources/db/migration/` 下的 Flyway migration 管理。
- `spring.jpa.hibernate.ddl-auto` 当前为 `validate`，由 Hibernate 校验映射而不是自动修改 Schema。
- 数据库结构变更应新增 migration。
- 不得随意修改已经执行或已经共享的旧 migration。
- `spring.flyway.validate-on-migrate` 当前为 `true`，启动 migration 前校验历史和 checksum。
- `spring.flyway.baseline-on-migrate` 当前为 `false`，不会自动接管非空且没有 Flyway history 的未知 Schema。
- migration 的约束、索引、兼容性、回滚和生产执行流程仍需专项审查。
- 当前 V1～V4 已作为受保护历史由 Git blob 与规范 LF SHA-256 固定，不再允许修改；Android 同步增量只由 V5 提供。

## 配置、环境与秘密

当前 `application.yml` 使用：

```text
DB_URL
DB_USERNAME
DB_PASSWORD
```

- `DB_URL`、`DB_USERNAME` 和 `DB_PASSWORD` 都是必填项，没有 localhost 或默认用户名回退。
- `application-test.yml` 只读取无默认值的 `TEST_DB_URL`、`TEST_DB_USERNAME` 和 `TEST_DB_PASSWORD`，不回退到普通 `DB_*`。
- `backend/.env.example` 只说明 Windows 主机运行所需变量并提供安全占位值。
- 活动 RSA 私钥和所有受信任公钥至少 2048 位，重复 `kid` 在构建 Map 前拒绝；验证码与限流两个 Pepper 各自至少 32 UTF-8 字节且不得复用。
- SMTP connection/read/write timeout 默认均为 5000ms，配置范围为 1–30000ms。
- Spring Boot 读取系统环境变量；项目没有配置自动加载根 `.env` 或 `backend/.env`。根 `.env` 只供 Docker Compose 使用。
- `application.yml`、测试代码和仓库文档不得包含真实密码、Token 或 AI API Key。
- 生产环境的秘密管理方式和最终部署平台尚未确定。

## 开发与生产配置边界

当前已经建立安全隔离的 test profile 和安全主配置默认值，但开发与生产 profile 仍未分离：

- `server.error` 默认不返回 stacktrace、exception、内部 message 或 binding errors。
- `spring.jpa.show-sql` 当前为 `false`。
- Hibernate SQL 和参数绑定 logger 默认为 `OFF`。
- Flyway executor 的数据库连接 INFO 日志默认为 `WARN`，避免记录完整 JDBC URL。
- Flyway 默认 validate，并关闭 baseline-on-migrate。

生产环境仍需单独确定日志采集、访问控制、保留期限、敏感字段脱敏、监控和告警规则；安全默认值不替代正式生产 profile 和运维设计。

## 测试数据库安全

后端数据库集成测试统一使用 `@PostgresIntegrationTest`，组合 Spring Boot、MockMvc、test profile 和测试数据库安全配置。

当前安全流程：

1. `application-test.yml` 只读取 `TEST_DB_*`，没有默认值或 `DB_*` 回退。
2. 纯 Kotlin 校验器要求 host 为 `localhost` 或 `127.0.0.1`、主机端口为 `15433`、数据库和用户均为 `account_book_test`。
3. 测试 Flyway strategy 先校验配置目标，再连接并通过 `SELECT current_database()` 校验实际数据库名。
4. 只有全部检查通过后才调用 `flyway.migrate()`；测试代码不调用 `flyway.clean()`，并保持 `clean-disabled: true`。
5. `TransactionApiTest` 显式使用 `@Transactional`，每个测试方法产生的业务数据由事务回滚。

本地 `postgres-test` 使用 PostgreSQL 16、`127.0.0.1:15433` 和独立 `postgres_test_data` volume；它不与 `postgres-dev` 共享数据库、用户或 volume。测试不会自动启动容器，也不会自动删除数据库或 volume。

## 用户与认证：已实现后端边界

- 注册使用用户名、邮箱和 Argon2id 密码；邮箱验证成功创建 Session 并自动登录。
- Access Token 为固定 RS256、15 分钟的无状态 JWT。普通业务请求只验证签名和 Claims，不查询 Session、Refresh Token、用户状态或 tokenVersion。
- PostgreSQL Session 为 30 天滑动有效期；不透明 Refresh Token 只存 secret SHA-256，严格轮换并对 USED 重放撤销 Session。
- 修改密码撤销旧 Session 并为当前设备创建新 Session；密码重置撤销全部 Session 且不自动登录。
- PostgreSQL 对 email/identifier/Session 与 IP 实施双维度限流；IP Bucket 先通过独立短事务消费并提交，IP 拒绝后不计算 subject HMAC 或访问 subject Repository；验证码五次失败由 challenge 状态保证。
- 忘记密码与重发验证邮件的 HTTP 线程只执行 DTO、规范化、限流和有界入队。后台处理器使用独立 `TransactionTemplate` 查询用户并更新 challenge，提交后才发信；入队成功统一 202，队列满或关闭统一 503。注册发信仍同步。
- 限流 Bucket 和认证 Token/Session 清理按每批最多 100、每次最多 20 批或 5 秒执行；每批为独立事务，候选查询使用 `FOR UPDATE SKIP LOCKED`。Refresh Token 的原始 `expiresAt`、自引用先后顺序和 Session 后置删除语义保持不变。
- Transaction 与 Budget API 把 `sub=userId` 下推到 Repository；跨用户与不存在统一 404。Budget 删除成功保持 200 和 `{"message":"Budget deleted"}`，删除影响 0 行时统一返回 `RESOURCE_NOT_FOUND`。认证 `GET /api/categories` 返回当前用户可访问的 `code/name/type/icon`；交易写入只允许引用系统分类或当前用户拥有的分类。
- `default_user` 只保留为不可登录 LEGACY 历史主体。发布门禁为 `LEGACY_DEFAULT_USER_REMOVAL`。
- Android 凭据保存、Refresh single-flight、每用户数据库和 personal Push/Pull 已实现；共享账本授权和最终角色体系仍待后续阶段。

## 认证审计验收

- Task 2–6 的 PostgreSQL/Spring/Flyway 集成测试在正则受限的随机 `auth_audit_*` Schema 中执行并逐次清理，不使用 public Schema、Flyway repair 或 Flyway clean。
- 2026-07-19 最终验收先确认临时 Schema 零残留以及 Compose project、service 和两个 volume 标签归属，再仅重建本项目 dev/test volume。
- dev/test 的 Flyway V1–V4 均各有一条成功记录；122 个后端测试连续运行两次均为 0 failures/0 errors。
- 两次 `bootRun` 的 `/api/health` 均返回 200；31 字节验证码 Pepper 的负向启动以非零状态拒绝，8080 未监听。启动日志秘密扫描通过，验收未调用真实邮件端点。
- Task 25 使用 `postgres-test` 与随机临时 schema 完成 V1～V5、认证 11 端点、V5 幂等/版本、双设备 Session 和 Android 跨端验收。完整后端测试连续两轮均为 162 tests、0 failures、0 errors；普通阶段唯一条件跳过的 Device harness 随后以 `TASK25_DEVICE_E2E=true` 显式执行为 1/1、无跳过。邮件只使用 Fake，未连接真实 SMTP。

## AI 集成：待设计

AI 调用原则上放在后端，Android 只通过受控后端 API 发起请求。AI API Key 不得进入 Android 客户端、代码仓库或普通日志。

功能开发前必须确定：

- AI 服务提供商、模型和可替换边界。
- Key 的注入、轮换和权限管理。
- 请求限流、并发、超时、重试和熔断。
- 单用户及全局费用控制。
- 输入输出的数据脱敏和保留期限。
- 日志中允许记录的内容。
- AI 生成记账操作时的用户确认、幂等和审计机制。

当前 Android 的 AI 页面仅为本地模拟回复，后端没有正式 AI 接口。

## 当前发现与后端审查对象

以下问题在 v0.1 中继续记录，不在本阶段扩展业务范围：

1. 团队记录指出 `backend/README.md` 和 `backend/DEVELOPMENT_NEXT_STEPS.md` 曾出现中文乱码；严格 UTF-8 检查显示两者均为有效 UTF-8 且可正常读取，当前未复现，仍保留为显示或工具链兼容观察项。
2. `TransactionService` 和 `BudgetService` 已使用 JWT `sub` 下推所有权查询；历史 `default_user` 不再是运行时主体。
3. 完整生产 profile、日志平台、监控和秘密管理方案尚未设计。
4. 错误响应的追踪标识和国际化方式尚未设计。

本地运行文档、Java 21 toolchain、测试数据库隔离、错误响应、SQL 输出和 Flyway 安全默认值已经按本节所述规范化。

## 后端审查清单

- [ ] 核对 Controller、Service、Repository、DTO、Entity 的边界。
- [x] 核对 V5 API 请求、响应、状态码与 Android Retrofit 契约。
- [x] 核对 V1～V5 Entity 与 Flyway Schema、约束和索引。
- [x] 建立安全隔离的测试数据库和 test profile。
- [x] 移除测试中的 Flyway clean，并在 migration 前校验测试目标。
- [ ] 区分开发、测试、生产配置。
- [x] 默认关闭 HTTP 堆栈、内部错误详情和 SQL 输出。
- [x] 使用类型明确的错误 DTO，同时保持成功响应不包装。
- [x] 按 v2.1 设计实现注册、登录、Token、Session、密码流程和限流。
- [x] 移除业务运行时硬编码默认用户并实现用户级数据隔离。
- [ ] 设计 AI 服务边界、秘密管理和成本安全措施。
- [ ] 补充完整 API 文档。

## 文档更新规则

- 代码、配置或行为变化后，应更新本文中的“当前实现”。
- 团队确定新的约束后，应更新“目标规则”。
- 未决事项在设计确认前必须保留“待设计”标记。
- API 契约变化时同步更新 Android、后端测试、根 README 和总体架构文档。
- 文档与代码冲突时先报告差异，以可验证代码和运行结果为当前事实，不得通过文档掩盖实现问题。
