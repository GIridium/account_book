# Account Book Monorepo

这是一个采用 Kotlin 技术栈的记账应用单仓库，包含 Android 客户端和 Spring Boot 后端服务。后端认证、Token 生命周期、基础限流和业务数据用户隔离已经实现；Android 认证接入与 AI 功能仍在后续阶段。

## 当前开发状态

### 已实现并验证

- Android 客户端位于 `android/`，使用 Kotlin、Jetpack Compose、Room 和 Retrofit。
- 后端服务位于 `backend/`，使用 Kotlin、Spring Boot、Spring Data JPA、Flyway 和 PostgreSQL。
- Android `testDebugUnitTest` 和 `assembleDebug` 已通过，能够生成 debug APK。
- 后端测试已在独立 PostgreSQL 16 测试容器上通过，`TransactionApiTest` 不再执行 Flyway clean。
- `GET /api/health` 返回 `HTTP 200 OK`。
- `DELETE /api/transactions/{id}` 成功时返回 `HTTP 204 No Content`。
- 后端错误响应使用稳定 DTO，HTTP 500 不返回内部异常消息；默认关闭堆栈和 SQL 输出。
- 后端提供 11 个 `/api/auth` 端点，使用 Argon2id、15 分钟 RS256 Access Token、30 天滑动 Session 和严格轮换的不透明 Refresh Token。
- 邮箱验证成功自动登录；密码重置成功不自动登录。Transaction、Budget 与 Category API 按 JWT `sub` 隔离。
- Android Cutover 已实现认证、安全凭据、每用户 SQLCipher Room，以及 personal 账本的 Transaction/Budget 本地原子 Outbox 和 Category 完整缓存；网络 Push/Pull 与冲突处理仍未实现。
- 忘记密码和重发验证邮件只在请求线程完成规范化、双维度限流和有界入队：接受后统一返回 202，执行器不可用时统一返回 503，不在响应时序中查询账号或等待 SMTP。
- 认证限流先在独立短事务中消费 IP Bucket，再消费 subject Bucket；IP 已拒绝时不计算或写入 subject。限流 Bucket、Refresh Token 和 Session 都由有界多批任务清理。
- 2026-07-19 认证审计验收在重建后的独立 dev/test 数据库上完成：V1–V4 各一条成功记录，后端 122 个测试连续运行两次均为 0 failures/0 errors，两次 `bootRun` health 均为 200，弱 Pepper 启动被拒绝。

### 尚未完成

- Android 业务 Outbox 的网络 Push/Pull、冲突解决与发布验收。
- AI 服务集成。
- 完整 API 文档。
- 面向生产环境的配置、日志、安全和部署方案。

共享账本授权、Android 认证接入、AI 提供商、最终角色体系和生产部署平台仍需后续设计确认。

## 仓库结构

```text
account_book_migration/
├── android/                     # Android Kotlin/Compose 客户端
├── backend/                     # Kotlin/Spring Boot 后端
├── docs/                        # 架构与工程文档
├── compose.yaml                 # 本地 PostgreSQL 开发库与测试库
├── .env.example                 # Compose 本地变量安全示例
├── AGENTS.md                    # 仓库级协作规则
├── README.md                    # 仓库入口
└── .gitignore
```

`android/` 和 `backend/` 是同一 Git 仓库中的两个独立 Gradle 子项目，各自使用自己的 Gradle Wrapper。

## 技术栈

### Android

- Kotlin
- Jetpack Compose
- Room
- Retrofit / OkHttp
- Gradle Wrapper
- Android SDK：`compileSdk 36`、`targetSdk 36`、`minSdk 24`

### Backend

- Kotlin 2.0.21
- Spring Boot 3.3.5
- Java 21
- Gradle Wrapper
- PostgreSQL
- Spring Data JPA
- Flyway
- Jakarta Validation

## 环境要求

- Git
- Android Studio 及 Android SDK 36
- 可供 Android Gradle Plugin 使用的 JDK
- 后端使用 JDK 21
- Docker Desktop 或兼容 Docker Engine

优先使用仓库内的 Gradle Wrapper，不要求全局安装 Gradle。

## Android 构建与测试

以下代码块假设当前位于仓库根目录。

```powershell
cd android
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

debug APK 通常生成在：

```text
android/app/build/outputs/apk/debug/app-debug.apk
```

Android 模拟器访问本机后端时，当前客户端默认使用 `http://10.0.2.2:8080/`。真机联调需要根据本地网络环境调整地址；不得把后端数据库凭据或 AI API Key 放入客户端。

## 本地 PostgreSQL

仓库根目录的 `compose.yaml` 只提供本地后端开发基础设施，不是生产部署方案。它定义两个互相隔离的 PostgreSQL 16 service：

| Service | 主机地址 | 数据库 | 用户 | Volume |
| --- | --- | --- | --- | --- |
| `postgres-dev` | `127.0.0.1:15432` | `account_book` | `account_book_dev` | `postgres_dev_data` |
| `postgres-test` | `127.0.0.1:15433` | `account_book_test` | `account_book_test` | `postgres_test_data` |

两个 service 不占用主机 `5432`，也不共享业务数据或 volume。

首次使用时，由开发者在仓库根目录手动准备本地 `.env`：

```powershell
Copy-Item .env.example .env
```

随后在本地编辑 `.env`，为开发库和测试库填写两个不同的真实密码。不要提交、打印或发送 `.env` 内容。根 `.env` 只供 Docker Compose 读取，Spring Boot 不会自动加载它。

启动并检查两个数据库：

```powershell
docker compose up -d postgres-dev postgres-test
docker compose ps
```

停止容器但保留数据：

```powershell
docker compose stop postgres-dev postgres-test
```

删除容器和默认 network、同时保留 named volume：

```powershell
docker compose down
```

除非明确接受删除本地数据，否则不要删除 `postgres_dev_data` 或 `postgres_test_data`。

本分支在尚未发布时修正了 V4 的 LEGACY 历史兼容逻辑。本地重建 dev/test volume 只能在实现和提交完成后执行，并且必须先用 Compose project、service 数量及 `com.docker.compose.project` / `com.docker.compose.volume` 标签证明两个目标 volume 专属于本仓库；不得使用无范围的 `docker compose down -v`，也不得操作其他 Docker 项目资源。

## 后端启动

以下代码块假设当前位于仓库根目录。

```powershell
cd backend
$env:DB_URL = "jdbc:postgresql://localhost:15432/account_book"
$env:DB_USERNAME = "account_book_dev"
$env:DB_PASSWORD = "<本地开发数据库密码>"
.\gradlew.bat bootRun
```

`DB_PASSWORD` 由开发者在当前进程环境中设置，应与本地开发容器的密码一致，不要把真实值写入命令记录、文档或聊天。

服务默认监听 `http://localhost:8080`，健康检查地址为：

```text
GET http://localhost:8080/api/health
```

## 后端测试

运行测试前，先确认 `postgres-test` 为 healthy。该 service 首次初始化其独立 volume 时会创建 `account_book_test`。以下代码块假设当前位于仓库根目录：

```powershell
docker compose up -d postgres-test
docker compose ps postgres-test
cd backend
$env:TEST_DB_URL = "jdbc:postgresql://localhost:15433/account_book_test"
$env:TEST_DB_USERNAME = "account_book_test"
$env:TEST_DB_PASSWORD = "<本地测试数据库密码>"
.\gradlew.bat test
```

测试 profile 只读取 `TEST_DB_*`，不会回退到普通 `DB_*`。测试启动时会在 Flyway migration 前强制校验 host、端口、数据库名、用户名和实际连接数据库；只有 `localhost` 或 `127.0.0.1`、端口 `15433`、数据库和用户均为 `account_book_test` 才能继续。`TransactionApiTest` 不执行 `flyway.clean()`，测试方法产生的业务数据通过 `@Transactional` 回滚。

严禁将测试连接到 `account_book` 开发数据库、主机 `5432`、任何保存真实数据的数据库或生产数据库。测试不会自动删除数据库或 named volume。

测试结束后，可以清除当前 PowerShell 会话中的环境变量：

```powershell
Remove-Item Env:TEST_DB_URL
Remove-Item Env:TEST_DB_USERNAME
Remove-Item Env:TEST_DB_PASSWORD
```

清除环境变量不会自动删除 `account_book_test` 数据库或 `postgres_test_data` volume。

## 数据库配置

后端 `application.yml` 当前从系统环境变量读取以下配置：

```text
DB_URL
DB_USERNAME
DB_PASSWORD
```

这三个正式运行变量都是必填项，没有 localhost、默认用户名或默认密码回退；缺少任一变量时后端应拒绝启动。

测试 profile 从系统环境变量读取独立的 `TEST_DB_URL`、`TEST_DB_USERNAME` 和 `TEST_DB_PASSWORD`。本地安全示例见 `backend/.env.example`。

项目没有配置让 Spring Boot 自动加载根 `.env` 或 `backend/.env`，因此后端变量应通过当前进程环境、IDE Run Configuration 或部署环境注入。根 `.env` 仅用于 Docker Compose。

数据库结构由 Flyway migration 管理。默认启用 `validate-on-migrate` 并关闭 `baseline-on-migrate`：空数据库和已有 Flyway history 的数据库可以正常迁移，非空但未受 Flyway 管理的数据库会拒绝自动接管。V1–V3 不得修改；V4 的本次修正仅适用于尚未发布的当前分支，后续已经执行或共享的 migration 不应直接修改。

## 错误响应

错误响应统一包含 `timestamp`、`status`、`code`、`error`、`message` 和类型明确的 `fieldErrors`。Validation 错误使用字段对象列表；未知异常的 HTTP 500 只返回通用消息，必要堆栈仅记录在服务端。

本次规范化不改变任何成功 API 的路径、状态码或响应结构。

## 安全提醒

- 不得提交 `.env`、`local.properties` 或任何真实密码、Token、数据库凭据、AI API Key。
- `backend/.env.example` 只能保存变量名和安全占位值。
- Android 客户端不得直接连接 PostgreSQL。
- AI 功能原则上应由后端调用外部 AI 服务，密钥不得保存在 Android 客户端。
- 历史 `default_user` 只保留为不可登录 LEGACY 数据主体；发布前必须完成 `LEGACY_DEFAULT_USER_REMOVAL` 数据处置门禁。
- 默认配置不向 HTTP 响应暴露堆栈或内部异常消息，也不输出 Hibernate SQL；服务端异常日志不得主动记录请求体、Header、query string、密码、Token 或完整 JDBC URL。

## 文档索引

- [仓库协作规则](AGENTS.md)
- [总体架构](docs/architecture.md)
- [后端架构 v0.1](docs/backend-architecture.md)
- [后端专用协作规则](backend/AGENTS.md)

## 分支协作

- 当前 monorepo 迁移分支为 `chore/monorepo-migration`。
- 修改前先阅读本 README、相关 `AGENTS.md` 和架构文档。
- API 契约变更必须同时检查 Android 与后端调用方。
- 避免在同一改动中混入无关的前后端大规模修改。
- 根据改动范围运行相应测试，并在交付说明中记录结果。
- 未经明确授权，不得自行提交、推送、合并或删除分支。
