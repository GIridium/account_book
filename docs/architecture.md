# 应用总体架构

## 文档目的

本文描述 Account Book monorepo 当前可验证的总体架构、团队确定的目标规则，以及仍待设计或审查的事项。规划内容不代表已经实现。

## 当前架构

```text
┌──────────────────────────────────────────────┐
│ Android 客户端                              │
│ Kotlin + Jetpack Compose                    │
│ Room 本地数据              Retrofit/OkHttp  │
└───────────────┬───────────────────────┬──────┘
                │ 本地读写              │ HTTP / JSON
                ▼                       ▼
          Android 本地数据库      Spring Boot Backend
                                  Kotlin + JPA + Flyway
                                           │
                                           │ JDBC
                                           ▼
                                      PostgreSQL
```

### Android

当前 Android 客户端位于 `android/`：

- 使用 Jetpack Compose 构建界面。
- Cutover 使用每用户独立 SQLCipher Room 保存 personal 账目、预算、分类缓存和待处理 Outbox。
- 三个受控 OkHttp/Retrofit client 隔离 public auth、authorized 与 refresh；authorized client 承载认证后业务 API。
- Debug origin 由单一策略选择：模拟器为 `http://10.0.2.2:8080/`，非模拟器为 `http://127.0.0.1:8080/`；Release 仅接受明确配置的 HTTPS allowlist，未配置时 fail closed。
- Transaction/Budget 本地写与 Outbox 原子提交；同步使用冻结 operation/mutation/version/payload 的 Push，以及逐实体类型完整验证后事务合并的 Pull。
- Category 响应完整验证后在当前用户数据库中整批发布；同步失败与持久冲突保存在该数据库并由当前用户 UI 处理。
- 认证、回前台、前台网络恢复和本地写入只请求同一 `SyncCoordinator` single-flight；正常 Idle 不显示常驻横幅，离线、同步中、失败、冲突等状态才显示受控提示。
- 源码仍保留一个使用本地固定规则的旧 AI 示例页面，但 Cutover personal 导航不暴露该入口；它不是正式 AI 集成。

### Backend

当前后端位于 `backend/`：

- Spring Boot 暴露 `/api` 下的 HTTP 接口。
- Controller 调用 Service，Service 通过 Repository 访问数据。
- Spring Data JPA 负责对象与关系数据库之间的数据访问。
- Flyway 管理 PostgreSQL 数据库结构。
- 已实现健康检查、11 个认证端点，以及 V5 Transaction、Budget、Category 接口。
- Spring Security 验证 15 分钟 RS256 Access Token；Transaction、Budget、Category 按 JWT `sub` 在 Repository 查询中隔离。
- PostgreSQL 保存 Session、Refresh Token、challenge 和限流桶；`default_user` 仅保留为不可登录 LEGACY 历史主体。

### PostgreSQL

PostgreSQL 是后端持久化数据库：

- 只能由后端通过受控配置访问。
- Android 客户端不得直接连接 PostgreSQL。
- Android 客户端不得保存后端数据库地址、用户名或密码。
- 数据库结构变更通过新增 Flyway migration 管理；当前 V1～V5 已验证，V1～V4 受保护且未因 Cutover 修改。

### 本地后端基础设施

本地开发统一使用仓库根目录 `compose.yaml` 提供两个 PostgreSQL 16 service，Spring Boot 仍直接运行在 Windows 主机：

```text
Windows Spring Boot
  ├─ 开发运行与手工验证 → postgres-dev  → 127.0.0.1:15432/account_book
  └─ 后端自动化测试     → postgres-test → 127.0.0.1:15433/account_book_test
```

两个 service 使用不同数据库、用户、密码变量和 named volume，只监听 `127.0.0.1`，不占用主机 `5432`。测试 profile 在 Flyway migration 前校验测试 URL、端口、用户和实际数据库名，并且不执行 Flyway clean。

这套 Compose 配置仅用于本地后端开发和测试，不是生产部署方案。Spring Boot 没有被容器化，Redis 尚未接入。Android Room 仍是客户端设备上的本地数据库，不属于后端 Compose 基础设施，也不连接 PostgreSQL。

## 当前主要数据流

### 本地数据

```text
Compose UI → ViewModel/Repository → Room → Android 本地数据库
```

### 后端数据

```text
Compose UI → Repository → Retrofit → Backend API
Backend Controller → Service → Repository → JPA → PostgreSQL
```

当前 Cutover Android Repository 属于活动用户组件，Room 本地写先与 Outbox 原子提交，不在 UI 写事务中直接发网。`SyncCoordinator` 随后串行执行 Push 和完整 Pull；本地 UUID、远端身份、mutation、expectedVersion 与持久冲突各自独立。A→B 切换会撤销旧组件和数据库 handle，迟到响应不得写入新用户数据库。

## 目标架构规则

以下规则中后端认证与用户隔离、Android Cutover 认证、personal 本地业务入口及前台同步已经实现；AI、共享账本和生产部署仍未完成：

- Android 通过后端 API 访问服务端业务数据，不直接访问 PostgreSQL。
- 后端继续承担业务规则、数据访问、安全边界和外部服务集成。
- 后端从认证上下文识别真实用户，运行时已移除硬编码默认用户。
- AI 请求原则上由 Android 发往后端，再由后端调用 AI 服务。
- AI API Key 只保存在受控的后端运行环境中，不进入 Android 客户端或 Git 仓库。
- 新增跨端 API 时，同步维护 Android 调用、后端实现、测试和文档。

目标交互示意：

```text
Android
  ├─ 本地数据 → Room
  ├─ 业务 API → Backend → PostgreSQL
  ├─ 身份请求 → Backend → Spring Security / PostgreSQL 认证状态
  └─ AI 请求   → Backend → 待确认的 AI 服务
```

## 后端认证现状与待确认边界

### 登录与用户身份

- 用户名或邮箱登录，密码使用 Argon2id。
- Access Token 为 15 分钟无状态 RS256 JWT；普通业务请求不查询撤销状态。
- PostgreSQL Session 为 30 天滑动有效期，Refresh Token 严格轮换并检测 USED 重放。
- 邮箱验证成功自动登录；密码重置不自动登录。
- Android 凭据安全存储、刷新 single-flight、认证状态机与 Room 用户绑定已在 Cutover 分支实现并通过 Task 25 双设备跨端验收。
- 共享账本授权和最终角色体系不属于本阶段。

### AI 集成

当前尚未确定：

- AI 服务提供商和模型。
- 请求与响应协议。
- 流式或非流式交互。
- 限流、超时、重试和降级策略。
- 费用控制、数据脱敏和日志规则。
- AI 是否能够触发记账操作，以及相应确认和审计机制。

### 部署与运维

生产部署平台、CI/CD、环境划分、秘密管理、监控和备份方案尚未确定。

## 安全边界

- 客户端代码和版本控制中不得出现数据库密码、Token 或 AI API Key。
- 后端配置通过环境变量或部署平台的秘密管理能力注入。
- 生产环境不得无条件输出详细错误堆栈、敏感请求内容或不受控 SQL 日志。
- 已实现的 Transaction、Budget、Category 接口具备用户级所有权隔离；共享账本授权仍不得描述为已完成。

## 文档维护

当跨端数据流、认证、同步、AI 集成或部署架构发生变化时，应同时更新本文、`backend-architecture.md`、相关 `AGENTS.md` 和根目录 `README.md`。当前事实、目标规则和待确认事项必须继续分开记录。
