# 后端开发下一步计划

## 当前进度（2026-07-18 更新）

- **数据库严格落地**：`V1__Init_Schema.sql` 已对齐设计文档，包含 `users`, `categories`, `bills`, `saving_goals`, `shared_books`, `shared_book_members` 表结构及索引、约束。默认分类数据已初始化。
- **账单主流程打通**：`TransactionController` 及 Service 层已实现基于数据库的 CRUD（增删改查）。
- **自动化验证通过**：`TransactionApiTest` 集成测试验证了数据库连接、Flyway 迁移、数据初始化及 API 契约一致性；测试使用独立 PostgreSQL 16 容器和 test profile。
- **接口契约升级**：`Create/UpdateTransactionRequest` 已升级为强类型校验（`categoryId`, `merchant`, `remark`），符合前端对接需求。
- **基础安全规范化**：正式数据源改为必填环境变量，错误响应使用稳定 DTO，默认关闭内部错误详情和 SQL 输出，Flyway 默认校验 migration。
- **后端认证完成**：11 个认证端点、Argon2id、RS256 Access Token、滑动 Session、严格 Refresh 轮换、邮箱 challenge 和 PostgreSQL 限流已实现并通过 postgres-test。
- **用户隔离完成**：Transaction、Budget、Category 使用 JWT `sub` 下推查询；运行时不再依赖 `default_user`。

## 已完成任务

### 1. 数据库基线建设
- [x] 完成 `V1__Init_Schema.sql` 编写，包含完整约束与默认分类初始化。
- [x] 配置 Flyway migration 与测试数据库安全隔离；测试不执行 Flyway clean。
- [x] 验证 PostgreSQL 连接与 Schema 落地。

### 2. 核心业务接口实现（Bills）
- [x] `BillEntity` 与数据库表结构对齐（字段类型、索引、外键）。
- [x] `TransactionService` 实现分类 ID 关联查找和认证用户所有权隔离。
- [x] 实现并验证 POST/GET/PUT/DELETE `/api/transactions` 接口。

### 3. 工程质量保障
- [x] 创建 `TransactionApiTest` 集成测试，覆盖全链路。
- [x] 修复 DTO 校验规则与 Entity 映射逻辑。

## 下一步计划（Next Steps）

### 阶段一：前端联调与体验优化（优先）
目标：支持前端完成核心记账功能的对接与演示。

1. **接口文档与契约冻结**
   - 输出详细接口文档（API Markdown 或 Swagger/OpenAPI），明确字段类型与错误码。
   - 确认 `categoryId` 获取接口（需提供 `GET /api/categories`）。

2. **分类管理接口**
   - 实现 `GET /api/categories`：查询系统默认 + 用户自定义分类。
   - 实现 `POST /api/categories`：用户新增自定义分类。

3. **异常处理深化**
   - [x] `GlobalExceptionHandler` 使用类型明确的错误 DTO，Validation 和 404/500 响应具有稳定结构。
   - [x] HTTP 500 只返回通用消息，必要异常堆栈保留在服务端安全日志。
   - [ ] 后续设计追踪标识、国际化和正式生产日志平台。

### 阶段二：高级功能扩展（业务闭环）
目标：完成储蓄目标与共享账本逻辑。

1. **储蓄目标（Saving Goals）**
   - 建立 `SavingGoalService`。
   - 实现与账单的关联（存钱也是一种支出/转账？需明确业务逻辑）。

2. **共享账本（Shared Books）**
   - 实现账本创建与邀请码生成（`InviteCode` 逻辑）。
   - 实现成员加入与鉴权（Middleware/Interceptor 验证 `shared_book_id` 权限）。

3. **Android 认证接入**
   - 在独立 `feature/android-auth` 阶段接入后端 Token 契约、凭据安全存储和刷新 single-flight。

4. **发布数据门禁**
   - `LEGACY_DEFAULT_USER_REMOVAL`：发布前确认历史 `default_user` 数据保留、迁移或删除策略；当前实现不自动迁移或删除。

## 如何验证当前功能

### 1. 自动化测试（推荐）

测试不会自动启动 PostgreSQL。先从仓库根目录显式启动独立测试 service：

```powershell
docker compose up -d postgres-test
docker compose ps postgres-test
```

确认 service 为 healthy 后，在同一 PowerShell 会话设置 `TEST_DB_*` 并运行：

```powershell
cd backend
$env:TEST_DB_URL = "jdbc:postgresql://localhost:15433/account_book_test"
$env:TEST_DB_USERNAME = "account_book_test"
$env:TEST_DB_PASSWORD = "<本地测试数据库密码>"
.\gradlew.bat test
```

test profile 不读取普通 `DB_*`，并在 Flyway migration 前校验端口、数据库、用户和实际数据库名。测试不执行 Flyway clean，业务数据由 `@Transactional` 回滚。

查看测试报告：`backend/build/reports/tests/test/index.html`

### 2. 手工验证（使用 PowerShell）

**前提**：从仓库根目录启动并确认 `postgres-dev` 为 healthy：

```powershell
docker compose up -d postgres-dev
docker compose ps postgres-dev
```

启动服务：

```powershell
cd backend
$env:DB_URL = "jdbc:postgresql://localhost:15432/account_book"
$env:DB_USERNAME = "account_book_dev"
$env:DB_PASSWORD = "<本地开发数据库密码>"
# 继续按 backend/.env.example 注入全部 AUTH_* 与 SMTP_* 变量。
.\gradlew.bat bootRun
```

验证流程：

1. **健康检查**: `Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/health"`
2. **创建账单**:
   ```powershell
   $body = @{
       amount = 88.88
       categoryId = 1  # 假设 '餐饮' ID 为 1，若失败请先查询分类
       remark = "周末聚餐"
       merchant = "海底捞"
       date = "2026-03-14"
   } | ConvertTo-Json
   Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/transactions" -Headers @{Authorization="Bearer $env:ACCESS_TOKEN"} -ContentType "application/json" -Body $body
   ```
3. **查询账单**: `Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/transactions" -Headers @{Authorization="Bearer $env:ACCESS_TOKEN"}`

### 3. 数据库验证
不仅看接口返回，还可直接查询数据库确认落库：
```sql
SELECT * FROM bills;
SELECT * FROM categories;
```

