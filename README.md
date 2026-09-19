# Account Book Monorepo

这是一个 Kotlin 记账应用单仓库：Android 使用 Kotlin + Jetpack Compose，后端使用 Kotlin + Spring Boot。当前 Cutover 客户端已接入认证、每用户加密数据库和 personal 个人账本前台同步，主界面为“首页、账本、AI、统计、我的”五个导航入口。AI 暂未开放，多账本及成员编辑仅有 Preview 内存示例，尚未接入真实账户。

本次为 UI 接入阶段交付，不是 Release 或生产发布。用户已最终确认本阶段真机实际人工覆盖范围验收通过，并授权交付；该结论不外推为全部场景或逐笔服务端数据验收完成，历史跨端测试结果也不能代替当前 UI 的完整验收。当前功能、验证边界和遗留事项见 [2026-09-19 UI 接入阶段进度](docs/android-auth/2026-09-19-ui-integration-progress.md)。

## 当前开发状态

### 当前已实现（实现状态不等于本轮全量验收）

- 首页展示个人收支概览、最近账目和必要的同步问题提示；账本页进入当前唯一真实的“日常账本”（`personal`），支持账目新增、编辑、删除和筛选。
- 新增和编辑表单支持业务日期选择；新增默认日期按 `Asia/Shanghai` 计算，编辑保留原日期。保存先写入本机，再由已有同步链路处理，保存成功不能单独证明服务端已落库。
- 统计页根据当前用户本地账目按日期区间汇总收支、结余、日均支出、趋势、分类和明细；预算管理位于“我的”，使用当前月个人分类预算及本地支出汇总。
- “我的”包含账户信息、预算管理、当前个人账本入口、数据更新问题和账户安全操作。登录、注册、邮箱验证、找回/重置密码已有正式认证调用链。
- 下拉刷新复用现有同步入口，并重新读取当前用户 Room；“我的”还刷新账户摘要。离线保存、恢复前台、前台网络恢复、失败与冲突处理继续使用同一用户组件；不承诺应用后台或进程被杀后的自动同步。
- AI 导航仅显示“暂未开放”。正式账本页面的共享筛选显示未开放状态；新建/编辑多账本、家庭/情侣示例和成员编辑只存在于 Preview，不能视为共享权限或持久化功能。

以下基础能力与历史测试数字来自既有阶段记录；本轮仅核对相关代码和文档，未重新运行完整测试。

- Android 客户端位于 `android/`，使用 Kotlin、Jetpack Compose、Room 和 Retrofit。
- 后端服务位于 `backend/`，使用 Kotlin、Spring Boot、Spring Data JPA、Flyway 和 PostgreSQL。
- Android Task 25 完整 JVM 为 140/140；Debug、Release、Test APK 均构建成功，完整 Cutover instrumentation 为 87 tests、0 failures、0 errors，真实设备参数用例由显式 Device E2E 单独执行通过。Release APK 只构建、未安装。
- 后端 Task 25 完整测试在独立 PostgreSQL 16 `postgres-test` 上连续两轮均为 162 tests、0 failures、0 errors；唯一环境条件跳过的 Device harness 已通过 `TASK25_DEVICE_E2E=true` 显式执行为 1/1、无跳过。
- `GET /api/health` 返回 `HTTP 200 OK`。
- `DELETE /api/transactions/{id}` 成功时返回 `HTTP 204 No Content`。
- 后端错误响应使用稳定 DTO，HTTP 500 不返回内部异常消息；默认关闭堆栈和 SQL 输出。
- 后端提供 11 个 `/api/auth` 端点，使用 Argon2id、15 分钟 RS256 Access Token、30 天滑动 Session 和严格轮换的不透明 Refresh Token。
- 邮箱验证成功自动登录；密码重置成功不自动登录。V5 Transaction、Budget 与 Category API 按 JWT `sub` 隔离，并提供稳定 categoryCode、幂等 mutation 与乐观版本契约。
- Android Cutover 已实现安全凭据、每用户 SQLCipher Room、登录/注册/邮箱验证与密码流程，以及 personal 账本 Transaction/Budget/Category UI、本地原子 Outbox、Push、完整 Pull、冲突处理、同步状态和账户生命周期。
- 同步展示由真实状态驱动，正常状态保持安静；离线、连接失败、持久失败、冲突和重新认证按受控状态显示。手动刷新结果与“已保存到本机”的提示不代表全部服务端数据已验收。
- 忘记密码和重发验证邮件只在请求线程完成规范化、双维度限流和有界入队：接受后统一返回 202，执行器不可用时统一返回 503，不在响应时序中查询账号或等待 SMTP。
- 认证限流先在独立短事务中消费 IP Bucket，再消费 subject Bucket；IP 已拒绝时不计算或写入 subject。限流 Bucket、Refresh Token 和 Session 都由有界多批任务清理。
- 2026-07-19 认证审计验收在重建后的独立 dev/test 数据库上完成：V1–V4 各一条成功记录，后端 122 个测试连续运行两次均为 0 failures/0 errors，两次 `bootRun` health 均为 200，弱 Pepper 启动被拒绝。

### 尚未完成

- `LEGACY_ANDROID_DATABASE_DISPOSITION`：旧 `account_book_db` 继续隔离保留，尚未决定迁移、导出或删除方案。
- `LEGACY_DEFAULT_USER_REMOVAL`：后端不可登录 LEGACY `default_user` 的数据处置仍是公开发布阻断项。
- BUG-02 已有待验证账号清理实现，清理资格定向测试据阶段交接已通过；验证与清理的并发验收尚未正式完成，不能据此全量关闭。
- 真实多账本模型与生命周期，以及共享账本成员、权限、API 和同步；现有 Preview 不提供这些能力。
- AI 服务集成；后续顺序为真实多账本 → 共享成员与权限 → AI。
- 完整 API 文档。
- 面向生产环境的配置、日志、安全和部署方案。

共享账本授权、AI 提供商、最终角色体系和生产部署平台仍需后续设计确认。Redis、WorkManager 后台同步、快速账号切换和多币种不属于当前已实现范围。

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

Android 模拟器 Debug 访问本机后端时使用 `http://10.0.2.2:8080/`；非模拟器 Debug 使用 `http://127.0.0.1:8080/`，真机联调通过显式 ADB reverse 映射。客户端不自动探测或回退局域网地址；Release HTTPS allowlist 为空时 fail closed。不得把后端数据库凭据或 AI API Key 放入客户端。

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

数据库结构由 Flyway migration 管理。默认启用 `validate-on-migrate` 并关闭 `baseline-on-migrate`：空数据库和已有 Flyway history 的数据库可以正常迁移，非空但未受 Flyway 管理的数据库会拒绝自动接管。当前包含 V1～V5；V5 提供 Android 同步契约，V1～V4 已由 Git blob 与规范 LF SHA-256 保护，不得修改。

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

- Android Auth Cutover 当前验收分支为 `feature/android-auth-cutover`；在最终安全整合指令前不得自行合入 `feature/android-auth`。
- 修改前先阅读本 README、相关 `AGENTS.md` 和架构文档。
- API 契约变更必须同时检查 Android 与后端调用方。
- 避免在同一改动中混入无关的前后端大规模修改。
- 根据改动范围运行相应测试，并在交付说明中记录结果。
- 未经明确授权，不得自行提交、推送、合并或删除分支。
