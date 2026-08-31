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

认证配置同样 fail-closed：活动 RSA 私钥和所有受信任公钥至少 2048 位，`kid` 不得重复；`AUTH_CODE_PEPPER` 与 `AUTH_RATE_LIMIT_PEPPER` 必须用途隔离、不得回退或复用，且各自至少 32 UTF-8 字节。必须同时提供 issuer、audience、mail from 和 Spring Mail 配置。手工验证可将 SMTP 指向不可达 localhost，但不要调用注册、重发或忘记密码端点。

## 已实现认证边界

- 公开端点支持注册、邮箱验证/重发、登录、Refresh、忘记/重置密码。
- Bearer 端点支持当前/全部设备退出、修改密码和 `/api/auth/me`。
- Access Token 是固定 RS256、900 秒的无状态 JWT；普通业务请求不查询撤销状态。
- Session 为 30 天滑动有效期；Refresh Token 严格轮换并保留重放检测链。
- 邮箱验证返回 Token 并自动登录；密码重置返回 204 且不自动登录。
- PostgreSQL 执行 email/identifier/Session 与 IP 双维度限流；没有 Redis。
- 每次限流先在独立事务中提交 IP Bucket；IP 拒绝后不计算 subject HMAC，也不访问 subject Repository。数据库异常按 fail-closed 返回 503。
- 重发验证邮件和忘记密码使用专用有界执行器，默认 4 个 `auth-mail-` 线程、队列 256、关闭等待 10 秒。请求线程只做 DTO 校验、邮箱规范化、限流和入队；成功入队统一 202，队列满或关闭统一 503 `AUTH_ASYNC_UNAVAILABLE`。
- 后台任务使用独立 `TransactionTemplate` 查询账号并更新 challenge，事务提交后才调用 SMTP。不存在账号走同一任务和事务入口但不写入、不发信；后台失败不改变已返回的 202，用户可以重新请求。进程崩溃可能丢失已接受但尚未执行的任务。
- 注册邮件继续同步发送；邮件不可用时注册返回 503。SMTP connection/read/write timeout 分别由 `SPRING_MAIL_PROPERTIES_MAIL_SMTP_CONNECTIONTIMEOUT`、`SPRING_MAIL_PROPERTIES_MAIL_SMTP_TIMEOUT`、`SPRING_MAIL_PROPERTIES_MAIL_SMTP_WRITETIMEOUT` 配置，默认均为 5000ms，允许范围为 1–30000ms。
- 限流 Bucket 与 Token/Session 清理均使用小批量有界循环；每批由独立事务 Bean 执行，候选查询使用稳定顺序和 `FOR UPDATE SKIP LOCKED`，单次调度最多 20 批或 5 秒。
- `default_user` 只保留为不可登录 LEGACY 历史主体。发布门禁：`LEGACY_DEFAULT_USER_REMOVAL`。

## 已实现 V5 personal 业务契约

- `GET /api/categories` 返回当前用户可访问的稳定 `code/name/type/icon`，不向 Android 暴露数据库 categoryId。
- Transaction 使用当前用户范围的 `clientTransactionId`、`mutationId`、`expectedVersion` 与稳定 `bookKey=personal`；相同幂等标识的相同内容安全重放，不同内容或版本冲突稳定返回 409。
- Budget 使用 `bookKey + categoryCode` 作为业务身份，并以 `mutationId` 和 `expectedVersion` 提供幂等与乐观并发控制。
- Transaction/Budget 的跨用户与不存在继续统一 404；普通业务请求只验证无状态 Access Token，不逐请求查询 Session、Refresh Token、用户状态或 tokenVersion。
- 数据库 migration 当前为 V1～V5；V1～V4 受保护且未在 Android Cutover 实施中修改。
- Redis 尚未接入；限流、Session 和 Refresh 状态继续由 PostgreSQL 承担。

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

2026-07-19 审计验收在安全重建且标签验证通过的本项目 dev/test volume 上完成：dev/test 的 V1–V4 均各有一条成功记录，122 个后端测试连续运行两次均为 0 failures/0 errors，两次 `bootRun` 的 `/api/health` 均返回 200，31 字节 `AUTH_CODE_PEPPER` 的负向启动以非零状态拒绝且 8080 未监听。验收未调用任何真实邮件端点。

Task 25 最终验收使用 healthy `postgres-test`、`TEST_DB_*` 和随机临时 schema；V1～V5 各有一条成功 migration。完整后端测试通过 `--rerun-tasks` 连续两轮均为 162 tests、0 failures、0 errors。普通阶段唯一按环境条件跳过的 Device harness 已设置 `TASK25_DEVICE_E2E=true` 单独真实执行为 1/1、无跳过，覆盖 Fake 邮件、Android 双设备认证/Refresh、V5 CRUD、响应丢失重放、冲突和账户生命周期；未连接真实 SMTP。

## 安全默认值

- 默认不向 HTTP 响应返回堆栈或内部异常消息。
- 未知异常返回稳定的 `ApiErrorResponse` 和通用 HTTP 500 消息。
- 默认关闭 Hibernate SQL 和参数绑定日志。
- 默认不记录 Flyway 的完整 JDBC URL。
- Flyway 默认校验 migration，并拒绝自动 baseline 非空的未知 Schema。
- 邮件失败日志只记录随机事件 ID、动作和异常类别，不记录邮箱、验证码、正文、凭据、Token 或原始异常消息。
- 服务端可以记录必要异常堆栈，但不主动记录请求体、Header、query string、密码、Token、Pepper 或完整 JDBC URL。
