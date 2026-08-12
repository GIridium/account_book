# 仓库协作规则

本文件适用于整个仓库。进入 `backend/` 工作时，还必须遵守 `backend/AGENTS.md`。

## 源码语言规则

- Android 与后端的手写生产源码、测试源码统一使用 Kotlin；后端技术栈为 Kotlin + Spring Boot。
- 禁止在 `android/app/src` 和 `backend/src` 中新增或提交手写 `.java` 源文件。
- Kotlin 代码可正常使用 `java.math.BigDecimal`、`java.util.UUID`、`java.time.*` 等 JVM 标准库；导入 `java.*` 不代表使用 Java 源码。
- Gradle Kotlin DSL、SQL migration、YAML、XML、JSON 及其他资源文件不受 `.kt` 要求影响。
- `build/` 或工具生成目录中的 Java 产物不属于手写源码，但不得提交到 Git。
- 若实现确需新增手写 Java，Codex 必须停止并取得用户明确授权，不得自行引入或将 Kotlin 改写为 Java。

- 修改前先阅读 `README.md`、`docs/architecture.md` 以及与改动相关的架构文档。
- `android/` 与 `backend/` 是同一仓库中的两个子项目；不得恢复已废弃的 `frontend/` 目录。
- 不得提交 `.idea/`、`.gradle/`、`build/`、`local.properties`、`.env` 等本地产物或环境文件。
- 不得提交密码、Token、数据库凭据、AI API Key 或其他秘密。
- 不得在同一任务中同时进行无关的前后端大规模修改。
- 修改 API 路径、请求、响应或状态码时，必须检查 Android 与后端两端。
- 修改后必须运行与改动范围匹配的测试；无法运行时应说明原因。
- 不得未经说明更换 Kotlin、Jetpack Compose、Room、Retrofit、Spring Boot、PostgreSQL、Flyway 等核心技术路线。
- 不得擅自执行 `git commit`、`git push`、分支合并、分支删除或其他发布动作。
- 文档、代码和实际行为不一致时，先报告差异；当前事实以可验证的代码和运行结果为准。
- 后端认证实现以 `docs/superpowers/specs/2026-07-18-backend-authentication-design.md` v2.1 为安全与产品依据；Android 认证接入和 AI 功能不得写成已经实现。
- 认证数据库测试只能使用 `postgres-test` 与 `TEST_DB_*`；邮件测试只能使用 Fake/mock，不得连接真实 SMTP。
