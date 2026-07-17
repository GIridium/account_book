# Account Book Backend

后端使用 Kotlin、Spring Boot、Java 21、PostgreSQL、JPA 和 Flyway。完整的本地数据库准备、安全测试流程和停止方式以仓库根目录 `README.md` 为准。

## 环境要求

- JDK 21
- Docker Desktop 或兼容 Docker Engine
- 使用 `backend/gradlew.bat`，不要求全局安装 Gradle

## 本地运行

以下命令假设当前位于仓库根目录，并且根 `.env` 已由开发者根据 `.env.example` 手动创建：

```powershell
docker compose up -d postgres-dev
docker compose ps postgres-dev
cd backend
$env:DB_URL = "jdbc:postgresql://localhost:15432/account_book"
$env:DB_USERNAME = "account_book_dev"
$env:DB_PASSWORD = "<本地开发数据库密码>"
# 认证与 SMTP 的完整变量清单见 backend/.env.example；所有占位值必须替换。
.\gradlew.bat bootRun
```

访问 `GET http://localhost:8080/api/health` 验证服务。Spring Boot 不会自动读取根 `.env` 或 `backend/.env`，真实值必须通过当前进程环境或 IDE Run Configuration 注入。

`DB_URL`、`DB_USERNAME` 和 `DB_PASSWORD` 都是必填项；后端没有 localhost 或默认用户名回退。项目继续通过 Gradle Java 21 toolchain 要求 JDK 21，不依赖个人绝对 JDK 路径。

认证配置同样 fail-closed：必须提供匹配的 RSA PKCS#8/X.509 密钥、issuer、audience、kid、独立验证码/限流 pepper、mail from 和 Spring Mail 配置。手工验证可将 SMTP 指向不可达 localhost，但不要调用注册、重发或忘记密码端点。

## 已实现认证边界

- 公开端点支持注册、邮箱验证/重发、登录、Refresh、忘记/重置密码。
- Bearer 端点支持当前/全部设备退出、修改密码和 `/api/auth/me`。
- Access Token 是固定 RS256、900 秒的无状态 JWT；普通业务请求不查询撤销状态。
- Session 为 30 天滑动有效期；Refresh Token 严格轮换并保留重放检测链。
- 邮箱验证返回 Token 并自动登录；密码重置返回 204 且不自动登录。
- PostgreSQL 执行 email/identifier/Session 与 IP 双维度限流；没有 Redis。
- `default_user` 只保留为不可登录 LEGACY 历史主体。发布门禁：`LEGACY_DEFAULT_USER_REMOVAL`。

## 测试

测试必须使用独立的 `postgres-test`，不得连接开发数据库、主机 `5432` 或生产数据库：

```powershell
docker compose up -d postgres-test
docker compose ps postgres-test
cd backend
$env:TEST_DB_URL = "jdbc:postgresql://localhost:15433/account_book_test"
$env:TEST_DB_USERNAME = "account_book_test"
$env:TEST_DB_PASSWORD = "<本地测试数据库密码>"
.\gradlew.bat test --rerun-tasks
```

test profile 不回退到普通 `DB_*`。数据库目标和实际数据库名会在 Flyway migration 前校验；测试不执行 Flyway clean，业务测试数据通过事务回滚。测试不会自动删除数据库或 volume。

测试报告位于 `backend/build/reports/tests/test/index.html`。

## 安全默认值

- 默认不向 HTTP 响应返回堆栈或内部异常消息。
- 未知异常返回稳定的 `ApiErrorResponse` 和通用 HTTP 500 消息。
- 默认关闭 Hibernate SQL 和参数绑定日志。
- 默认不记录 Flyway 的完整 JDBC URL。
- Flyway 默认校验 migration，并拒绝自动 baseline 非空的未知 Schema。
- 服务端可以记录必要异常堆栈，但不主动记录请求体、Header、query string、密码、Token 或完整 JDBC URL。
