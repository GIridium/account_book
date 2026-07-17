# 仓库协作规则

本文件适用于整个仓库。进入 `backend/` 工作时，还必须遵守 `backend/AGENTS.md`。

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
