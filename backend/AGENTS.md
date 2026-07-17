# 后端协作规则

本文件适用于 `backend/`。同时遵守仓库根目录 `AGENTS.md`，后端设计以 `docs/backend-architecture.md` 为准。

## 技术与分层

- 保持 Kotlin、Spring Boot、Java 21、Gradle、PostgreSQL、Spring Data JPA 和 Flyway 技术路线；更换核心技术前必须说明理由并获得确认。
- Controller 负责 HTTP 请求映射、校验入口和响应，不承载数据访问逻辑。
- Service 负责业务逻辑和事务边界。
- Repository 负责数据访问。
- Controller 不得直接访问 Repository。
- 请求模型优先使用 DTO，不直接接收持久化 Entity。

## API 与异常

- API 路径当前统一以 `/api` 开头。
- 优先遵守标准 HTTP 状态码；删除成功使用 `204 No Content` 时不得返回响应体。
- 不要机械地为所有成功响应套统一 JSON 包装。
- 错误响应统一使用类型明确的 `ApiErrorResponse`；不得改变现有成功响应结构。
- HTTP 500 只能返回通用消息，不得返回内部异常、SQL、堆栈、凭据或数据库细节。
- 服务端可以记录必要异常堆栈，但不得主动记录请求体、Header、query string、密码、Token 或完整 JDBC URL。
- 新增接口必须增加相应测试；确实无法测试时必须说明原因。

## 数据库与配置

- 数据库结构变更必须新增 Flyway migration。
- 不得随意修改已经执行或已经共享的旧 migration。
- `application.yml` 和源代码中不得出现真实密码、Token、数据库凭据或 AI API Key。
- 正式数据源的 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 必须由运行环境提供，不得增加本地数据库默认回退。
- Flyway migration 默认必须校验；不得自动 baseline 非空的未知 Schema。
- `.env` 不得提交；`backend/.env.example` 只能提供安全示例。
- 新增依赖前必须说明用途、必要性和影响。

## 测试

- 后端数据库集成测试只能使用独立测试数据库。
- 数据库集成测试统一使用 `@PostgresIntegrationTest` 测试入口和 test profile。
- 测试数据源只能读取 `TEST_DB_*`，不得回退到 `DB_*`。
- Flyway migration 前必须校验 host、端口、数据库名、用户名和实际数据库。
- 测试中禁止调用 `flyway.clean()` 或设置 `clean-disabled=false`。
- 测试产生的业务数据通过 `@Transactional` 回滚。
- 后端修改完成后至少运行相关测试；重要修改运行完整的 `.\gradlew.bat test`。
- 未运行测试或测试失败时，不得隐瞒，应在交付说明中记录。

## 登录认证与 AI

- 后端登录注册、身份认证、Token 与数据隔离以已确认的 v2.1 设计 `docs/superpowers/specs/2026-07-18-backend-authentication-design.md` 为依据，不得擅自改变安全语义。
- Access Token 保持 15 分钟无状态 RS256；普通业务请求不得查询 Session、Refresh Token、用户状态或 tokenVersion。
- Session/Refresh Token、PostgreSQL 限流与验证码测试只能连接 `postgres-test`；禁止 `flyway.clean()`、真实 SMTP、Redis 过渡实现和修改 V1–V3。
- AI 功能开发前必须确定服务边界、密钥管理、限流、超时、费用控制、数据脱敏和日志规则。
- 不得在 Android 客户端或仓库配置中保存 AI API Key。
