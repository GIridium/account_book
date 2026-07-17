# Account Book Monorepo

这是一个采用 Kotlin 技术栈的记账应用单仓库，包含 Android 客户端和 Spring Boot 后端服务。当前仓库已完成前后端 monorepo 迁移，现阶段重点是稳定现有记账能力，并为后端审查、用户认证和 AI 功能设计建立规范基础。

## 当前开发状态

### 已实现并验证

- Android 客户端位于 `android/`，使用 Kotlin、Jetpack Compose、Room 和 Retrofit。
- 后端服务位于 `backend/`，使用 Kotlin、Spring Boot、Spring Data JPA、Flyway 和 PostgreSQL。
- Android `testDebugUnitTest` 和 `assembleDebug` 已通过，能够生成 debug APK。
- 后端 `clean test` 和 `TransactionApiTest` 已通过。
- `GET /api/health` 返回 `HTTP 200 OK`。
- `DELETE /api/transactions/{id}` 成功时返回 `HTTP 204 No Content`。

### 尚未完成

- 正式用户注册、登录、身份认证和权限校验。
- AI 服务集成。
- 完整 API 文档。
- 面向生产环境的配置、日志、安全和部署方案。

这些未完成功能的具体方案仍需设计确认。当前不得假定已经采用 JWT、Session、特定登录标识、特定 AI 提供商、最终角色体系或部署平台。

## 仓库结构

```text
account_book_migration/
├── android/                     # Android Kotlin/Compose 客户端
├── backend/                     # Kotlin/Spring Boot 后端
├── docs/                        # 架构与工程文档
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
- PostgreSQL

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

## 后端启动

以下代码块假设当前位于仓库根目录。

```powershell
cd backend
$env:DB_URL = "jdbc:postgresql://localhost:5432/account_book"
$env:DB_USERNAME = "postgres"
$env:DB_PASSWORD = "your_local_password"
.\gradlew.bat bootRun
```

服务默认监听 `http://localhost:8080`，健康检查地址为：

```text
GET http://localhost:8080/api/health
```

## 后端测试

运行测试前，必须先在 PostgreSQL 中创建独立测试数据库 `account_book_test`。以下代码块假设当前位于仓库根目录。执行测试前必须明确覆盖当前 PowerShell 会话的数据库环境变量：

```powershell
cd backend
$env:DB_URL = "jdbc:postgresql://localhost:5432/account_book_test"
$env:DB_USERNAME = "postgres"
$env:DB_PASSWORD = "your_local_password"
.\gradlew.bat clean test
```

> **测试数据库警告：** `TransactionApiTest` 会执行 `flyway.clean()`，清除当前连接数据库中的对象后再执行 migration。严禁将测试连接到 `account_book` 开发数据库、任何保存真实数据的数据库或生产数据库。

测试结束后，可以清除当前 PowerShell 会话中的环境变量：

```powershell
Remove-Item Env:DB_URL
Remove-Item Env:DB_USERNAME
Remove-Item Env:DB_PASSWORD
```

清除环境变量不会自动删除 `account_book_test` 数据库。

## 数据库配置

后端 `application.yml` 当前从系统环境变量读取以下配置：

```text
DB_URL
DB_USERNAME
DB_PASSWORD
```

本地安全示例见 `backend/.env.example`。项目当前没有配置让 Spring Boot 自动加载 `.env` 文件，因此应通过操作系统环境变量、IDE Run Configuration、容器或部署环境注入变量。

数据库结构由 Flyway migration 管理。已执行或已共享的旧 migration 不应被直接修改；结构变更应新增 migration。

## 安全提醒

- 不得提交 `.env`、`local.properties` 或任何真实密码、Token、数据库凭据、AI API Key。
- `backend/.env.example` 只能保存变量名和安全占位值。
- Android 客户端不得直接连接 PostgreSQL。
- AI 功能原则上应由后端调用外部 AI 服务，密钥不得保存在 Android 客户端。
- 当前后端仍有原型阶段的硬编码默认用户，不代表已经实现身份认证。
- 当前后端的详细错误堆栈和 SQL 输出配置仅适合审查或开发环境，生产策略尚未确定。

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
