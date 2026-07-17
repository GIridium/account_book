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
.\gradlew.bat bootRun
```

访问 `GET http://localhost:8080/api/health` 验证服务。Spring Boot 不会自动读取根 `.env` 或 `backend/.env`，真实值必须通过当前进程环境或 IDE Run Configuration 注入。

## 测试

测试必须使用独立的 `postgres-test`，不得连接开发数据库、主机 `5432` 或生产数据库：

```powershell
docker compose up -d postgres-test
docker compose ps postgres-test
cd backend
$env:TEST_DB_URL = "jdbc:postgresql://localhost:15433/account_book_test"
$env:TEST_DB_USERNAME = "account_book_test"
$env:TEST_DB_PASSWORD = "<本地测试数据库密码>"
.\gradlew.bat test
```

test profile 不回退到普通 `DB_*`。数据库目标和实际数据库名会在 Flyway migration 前校验；测试不执行 Flyway clean，业务测试数据通过事务回滚。测试不会自动删除数据库或 volume。

测试报告位于 `backend/build/reports/tests/test/index.html`。
