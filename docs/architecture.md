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
- 当前模拟器后端地址为 `http://10.0.2.2:8080/`。
- Transaction/Budget 本地写与 Outbox 已原子提交；Category 响应完整验证后整批发布。网络 Push/Pull、冲突处理和远端同步状态尚未实现。
- 已存在 AI 聊天界面，但当前仅使用本地固定规则生成示例回复，不是正式 AI 集成。

### Backend

当前后端位于 `backend/`：

- Spring Boot 暴露 `/api` 下的 HTTP 接口。
- Controller 调用 Service，Service 通过 Repository 访问数据。
- Spring Data JPA 负责对象与关系数据库之间的数据访问。
- Flyway 管理 PostgreSQL 数据库结构。
- 已实现健康检查、11 个认证端点、账单 CRUD 和预算相关接口。
- Spring Security 验证 15 分钟 RS256 Access Token；Transaction、Budget、Category 按 JWT `sub` 在 Repository 查询中隔离。
- PostgreSQL 保存 Session、Refresh Token、challenge 和限流桶；`default_user` 仅保留为不可登录 LEGACY 历史主体。

### PostgreSQL

PostgreSQL 是后端持久化数据库：

- 只能由后端通过受控配置访问。
- Android 客户端不得直接连接 PostgreSQL。
- Android 客户端不得保存后端数据库地址、用户名或密码。
- 数据库结构变更通过新增 Flyway migration 管理。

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

当前 Cutover Android Repository 属于活动用户组件，Room 本地写不直接发网。以下问题仍属于后续事项：

- 本地记录与服务端记录的主键和状态如何对应。
- 离线修改如何排队和重试。
- 同一记录在两端同时修改时如何解决冲突。
- 拉取失败、部分成功或重复请求时如何保证一致性。
- 用户切换后如何隔离本地数据。

## 目标架构规则

以下规则中后端认证与用户隔离、Android Cutover 认证及 personal 本地业务入口已经实现；AI 和业务同步仍未完成：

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
- Android 凭据安全存储、刷新 single-flight 与 Room 用户绑定仍属于 `feature/android-auth`。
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
