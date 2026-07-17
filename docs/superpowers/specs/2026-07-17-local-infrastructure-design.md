# 本地容器化基础设施与测试数据库安全隔离设计

## 文档状态

- 日期：2026-07-17
- 状态：已确认设计
- 适用仓库：Account Book monorepo
- 适用阶段：本地开发基础设施和后端测试数据库安全隔离
- 性质：本地开发方案，不是生产部署方案

## 1. 背景和问题

Account Book 采用 monorepo：

- `android/` 是 Kotlin、Jetpack Compose、Room、Retrofit 客户端。
- `backend/` 是 Kotlin 2.0.21、Spring Boot 3.3.5、Java 21、PostgreSQL、Spring Data JPA、Flyway 后端。
- Spring Boot 当前直接运行在 Windows 主机。
- 开发电脑已有 PostgreSQL 占用主机 `5432` 端口。
- 团队尚无统一的 PostgreSQL 版本、端口、用户、密码和启动方式。

当前后端测试存在 P0 数据安全风险。`TransactionApiTest` 显式设置 `spring.flyway.clean-disabled=false`，并在测试上下文启动时调用 `flyway.clean()` 后再执行 `flyway.migrate()`。测试没有 test profile，也没有在代码中强制校验目标数据库。如果普通数据库环境变量错误或残留，执行测试可能清空开发数据库或其他重要数据库。

团队未来计划评估 Redis，但用途尚未确定。若继续让每位成员分别在 Windows 安装 PostgreSQL 和 Redis，会进一步放大版本、端口和启动方式差异。

## 2. 目标

本设计的目标是：

1. 使用 Docker Compose 统一团队本地 PostgreSQL 16 运行环境。
2. 将开发数据库与测试数据库放在不同容器、端口、数据库、用户和 volume 中。
3. 避开主机现有 PostgreSQL 的 `5432` 端口。
4. 保持 Spring Boot 在 Windows 主机运行，仅把数据库基础设施容器化。
5. 移除测试中的 `flyway.clean()`，从根源上消除普通测试清空 Schema 的路径。
6. 让测试只读取 `TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD`，不回退到开发数据库变量。
7. 在 Flyway migration 前验证测试连接目标，错误目标必须直接失败。
8. 为未来扩展 Compose 保留清晰入口，但不提前加入 Redis。
9. 保持 V1–V3 Flyway migration 不变。

## 3. 非目标

本阶段明确不做：

- 不加入 Redis 容器。
- 不加入 Spring Data Redis。
- 不增加 `REDIS_*` 环境变量。
- 不决定 Redis 用于 Session、Token、限流、缓存还是 AI。
- 不加入 Testcontainers。
- 不使用 H2 替代 PostgreSQL。
- 不修改 Android Room。
- 不修复 Android `localId` / `remoteId` 同步模型。
- 不容器化 Spring Boot。
- 不创建后端 Dockerfile。
- 不设计生产容器编排、生产网络、生产持久化或生产秘密管理。
- 不修改登录、注册、权限或 AI 业务代码。
- 不升级 Spring Boot、Kotlin、Flyway 或数据库驱动依赖。
- 不修改已经共享的 V1–V3 migration。
- 不创建没有当前用途的 `docker/` 目录或初始化 SQL。

## 4. 当前架构

```text
Android
  ├─ Room：Android 客户端本地数据库
  └─ Retrofit
       │ HTTP
       ▼
Windows 主机上的 Spring Boot
       │ JDBC
       ▼
Windows 主机上的 PostgreSQL
       └─ 当前占用 localhost:5432
```

当前测试和开发启动都从普通 `application.yml` 获取数据库配置。测试可以通过环境变量覆盖连接目标，但代码没有强制测试数据库边界。

Room 仅属于 Android 客户端，与后端 PostgreSQL、Docker Compose volume 和后端测试数据库没有关系。

## 5. 目标本地开发架构

```text
Android
  └─ Retrofit
       │ HTTP
       ▼
Windows 主机上的 Spring Boot
       ├─ 开发运行
       │    └─ localhost:15432
       │         ▼
       │    postgres-dev
       │    PostgreSQL 16
       │    database: account_book
       │
       └─ 测试运行
            └─ localhost:15433
                 ▼
            postgres-test
            PostgreSQL 16
            database: account_book_test

Docker Compose
  ├─ postgres-dev  ── postgres_dev_data
  └─ postgres-test ── postgres_test_data

Windows 已有 PostgreSQL
  └─ localhost:5432，不被 Compose 占用或修改
```

两个容器只绑定 `127.0.0.1`，不向局域网或公网暴露。Spring Boot 仍由开发者在 Windows 主机使用 Gradle Wrapper 启动。

## 6. 文件和目录位置

实施阶段涉及的目标文件如下：

```text
account_book_migration/
├── compose.yaml
├── .env.example
├── .env                              # 本地真实值，已被 .gitignore 忽略
├── backend/
│   └── src/
│       ├── main/resources/
│       │   └── application.yml       # 本阶段不把测试配置放入此文件
│       ├── test/kotlin/
│       │   └── ...                   # 测试安全校验和测试调整
│       └── test/resources/
│           └── application-test.yml
└── docs/
    └── superpowers/specs/
        └── 2026-07-17-local-infrastructure-design.md
```

暂时不创建 `docker/`、Dockerfile、自定义镜像或初始化 SQL。`compose.yaml` 使用 PostgreSQL 官方镜像和标准环境变量即可完成当前目标。

## 7. postgres-dev 参数

| 参数 | 值 |
| --- | --- |
| Compose service | `postgres-dev` |
| Image | `postgres:16` |
| Host bind | `127.0.0.1` |
| Host port | `15432` |
| Container port | `5432` |
| Database | `account_book` |
| Username | `account_book_dev` |
| Password source | 根目录真实 `.env` 中的开发库密码变量 |
| Volume | `postgres_dev_data` |
| Healthcheck database | `account_book` |
| Healthcheck user | `account_book_dev` |

端口映射必须使用显式回环地址：

```text
127.0.0.1:15432:5432
```

开发容器不得挂载测试 volume，也不得创建或使用 `account_book_test`。

## 8. postgres-test 参数

| 参数 | 值 |
| --- | --- |
| Compose service | `postgres-test` |
| Image | `postgres:16` |
| Host bind | `127.0.0.1` |
| Host port | `15433` |
| Container port | `5432` |
| Database | `account_book_test` |
| Username | `account_book_test` |
| Password source | 根目录真实 `.env` 中的测试库密码变量 |
| Volume | `postgres_test_data` |
| Healthcheck database | `account_book_test` |
| Healthcheck user | `account_book_test` |

端口映射必须使用显式回环地址：

```text
127.0.0.1:15433:5432
```

测试容器不得挂载开发 volume，也不得创建或使用 `account_book` 作为测试目标。

## 9. 端口选择原因

主机现有 PostgreSQL 已占用 `5432`。Compose 若继续绑定该端口会启动失败，或诱导开发者停用现有服务。

本设计固定使用：

- `15432`：开发 PostgreSQL。
- `15433`：测试 PostgreSQL。

两个端口连续、含义清晰，并与本机现有 `5432` 分离。端口不是为了生产部署，也不对外网开放；绑定地址必须是 `127.0.0.1`，不能简写为仅端口映射。

## 10. PostgreSQL 16 选择原因

现有测试报告显示当前 Spring Boot/Flyway 组合在 PostgreSQL 18.3 上会发出兼容性警告，日志说明该 Flyway 版本明确测试到 PostgreSQL 16。

本阶段不升级 Spring Boot、Flyway 或数据库驱动，因此选择 `postgres:16`：

- 与当前 Flyway 声明的已测试范围一致。
- 避免把基础设施统一任务扩大为依赖升级任务。
- 开发库和测试库使用同一主版本，减少行为差异。
- 保留以后在独立兼容性评估中升级 PostgreSQL 的空间。

本选择只适用于当前本地开发基础设施，不代表生产数据库版本决策。

## 11. 环境变量和秘密管理

仓库根目录新增 `.env.example` 作为 Compose 变量说明文件。真实根目录 `.env` 已被 `.gitignore` 忽略，不得提交。

Compose 至少使用两个独立密码变量：

```dotenv
POSTGRES_DEV_PASSWORD=change_me_dev
POSTGRES_TEST_PASSWORD=change_me_test
```

以上值仅是安全占位符。真实 `.env` 必须为开发库和测试库设置不同密码。

非秘密参数数据库名、用户名和端口按本设计固定写入 `compose.yaml`，避免团队成员产生不兼容变体。Compose 中密码引用应使用“缺失即失败”的变量表达式，不能提供可运行的默认密码。

Spring Boot 在 Windows 主机运行，不会自动读取根目录 `.env`。开发者必须通过 PowerShell 会话、IDE Run Configuration 或其他本地进程环境注入：

- 开发：`DB_URL`、`DB_USERNAME`、`DB_PASSWORD`。
- 测试：`TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD`。

不得让测试变量回退到普通 `DB_*`。不得在 Compose、YAML、测试代码、文档或 Git 历史中写入真实密码。

## 12. volume 与数据持久化

Compose 定义两个独立 named volume：

- `postgres_dev_data`：仅供 `postgres-dev` 使用。
- `postgres_test_data`：仅供 `postgres-test` 使用。

规则：

- 两个 service 不得共享同一个 volume。
- `docker compose stop` 和 `docker compose down` 默认保留 named volume。
- 开发数据在容器停止或重建后仍应存在。
- 测试 Schema 和 Flyway history 可以持久化；测试业务数据通过事务回滚，不依赖每次清空 Schema。
- 只有在开发者明确接受删除本地 Compose 数据时，才可以执行带 volume 删除参数的清理操作。
- 删除 test volume 不能被描述为普通测试流程，也不能自动连带删除开发 volume。

volume 只用于本地开发数据，不构成备份方案或生产持久化方案。

## 13. 容器健康检查

两个 PostgreSQL service 都使用 `pg_isready`：

```text
postgres-dev:
  pg_isready -U account_book_dev -d account_book

postgres-test:
  pg_isready -U account_book_test -d account_book_test
```

健康检查建议参数：

- interval：5 秒
- timeout：5 秒
- retries：10
- start_period：5 秒

健康状态只表示 PostgreSQL 已接受连接，不表示 Spring Boot 已启动，也不表示 Flyway migration 或业务 API 已验证。

本地流程在启动后使用 `docker compose ps` 检查两个 service 都为 healthy。失败时使用对应 service 的 Compose 日志定位，不在命令行或日志中打印密码。

## 14. Spring Boot 连接方式

### 开发运行

Spring Boot 从 Windows 主机连接：

```text
jdbc:postgresql://localhost:15432/account_book
```

对应用户为 `account_book_dev`。运行时继续使用普通 `DB_*` 环境变量，真实密码由本地进程环境注入。

### 测试运行

测试从 Windows 主机连接：

```text
jdbc:postgresql://localhost:15433/account_book_test
```

对应用户为 `account_book_test`。测试只读取 `TEST_DB_*`，不得读取或回退到普通 `DB_*`。

### application-test.yml

`backend/src/test/resources/application-test.yml` 必须：

- 从 `${TEST_DB_URL}` 读取测试 URL，不提供默认值。
- 从 `${TEST_DB_USERNAME}` 读取测试用户，不提供默认值。
- 从 `${TEST_DB_PASSWORD}` 读取测试密码，不提供默认值。
- 保持 PostgreSQL driver。
- 保持 Flyway migration 开启。
- 保持 Flyway clean 禁用。
- 不复制开发库连接默认值。

所有需要数据库的 Spring Boot 测试必须显式启用 `test` profile。

## 15. 测试数据库安全策略

测试安全采用多层保护，单一环境变量约定不足以作为安全边界。

### 第一层：变量命名隔离

- 测试只使用 `TEST_DB_*`。
- 任何测试变量缺失时，Spring 配置解析必须失败。
- 不允许 `${TEST_DB_URL:${DB_URL}}` 之类的回退。

### 第二层：连接目标预检

测试启动时必须解析 `TEST_DB_URL`，并在 Flyway migration 前验证：

- host 为 `localhost` 或 `127.0.0.1`。
- host port 为 `15433`。
- URL database path 精确为 `account_book_test`。
- `TEST_DB_USERNAME` 精确为 `account_book_test`。

校验必须解析 JDBC URL 结构，不能只用字符串包含判断。

### 第三层：实际数据库校验

在调用 `flyway.migrate()` 前，测试专用 Flyway strategy 使用连接查询当前数据库名，结果必须精确为 `account_book_test`。连接可以建立，但任何 migration 都必须在校验通过后执行。

主机端口从已解析的 JDBC URL 校验。PostgreSQL 容器内部监听 `5432`，因此不能使用服务端内部端口代替主机端口 `15433` 的校验。

### 第四层：数据回滚

- 集成测试继续使用 `@Transactional` 回滚测试方法产生的业务数据。
- Flyway Schema 和 migration history 不依赖事务回滚，也不在每次测试前删除。
- 测试不得依赖全新空库；需要的基线数据由 V1–V3 migration 提供。

### 第五层：共享测试入口

所有数据库集成测试通过共享测试注解、基类或统一测试配置启用：

- `test` profile。
- 测试数据库安全校验。
- Spring Boot 测试上下文。

不得只在 `TransactionApiTest` 中局部启用保护，否则其他 `@SpringBootTest` 仍可能绕过安全边界。

## 16. flyway.clean() 移除方案

实施阶段必须从 `TransactionApiTest` 删除：

- `spring.flyway.clean-disabled=false` 临时配置。
- 调用 `flyway.clean()` 的 `FlywayMigrationStrategy`。
- “通过 clean 保持测试数据库干净”的假设。

替代流程：

1. test profile 只读取 `TEST_DB_*`。
2. 测试专用安全策略先校验 URL、端口、用户名和实际数据库名。
3. 校验通过后只调用 `flyway.migrate()`。
4. Flyway 根据 schema history 仅执行尚未应用的 migration。
5. 测试方法写入的数据由 `@Transactional` 回滚。

测试专用 strategy 的职责是“先验证再 migrate”，不允许调用 clean。

V1–V3 migration 已经共享，本阶段不修改其内容、版本或 checksum。

## 17. 启动、停止和状态检查流程

以下流程均假设当前位于仓库根目录。

### 首次准备

1. 安装并启动 Docker Desktop 或兼容 Docker Engine。
2. 将根目录 `.env.example` 复制为 `.env`。
3. 为开发库和测试库设置不同的本地密码。
4. 使用 `docker compose config` 验证 Compose 变量和结构；输出中如果包含解析后的秘密，不得复制到文档、Issue 或聊天。

### 启动数据库

```powershell
docker compose up -d postgres-dev postgres-test
docker compose ps
```

两个 service 都变为 healthy 后，再启动 Spring Boot 或执行测试。

### 查看状态和日志

```powershell
docker compose ps
docker compose logs postgres-dev
docker compose logs postgres-test
```

日志命令用于定位容器启动、认证或健康检查问题，不应记录应用业务请求。

### 停止但保留数据

```powershell
docker compose stop postgres-dev postgres-test
```

### 删除容器但保留数据

```powershell
docker compose down
```

普通停止流程不删除 named volume，也不声称测试数据库会自动删除。

## 18. 错误场景和失败保护

| 场景 | 预期行为 |
| --- | --- |
| 主机 `5432` 已占用 | 无影响；Compose 使用 `15432` 和 `15433` |
| `15432` 已占用 | `postgres-dev` 启动失败，开发者释放端口后重试，不自动换端口 |
| `15433` 已占用 | `postgres-test` 启动失败，测试不得回退到其他端口 |
| Compose 密码变量缺失 | `docker compose config` 或启动失败，不使用默认密码 |
| 测试变量缺失 | Spring 测试上下文在创建数据源或 migration 前失败 |
| 测试 URL 指向 `account_book` | 安全校验失败，Flyway 不执行 migration |
| 测试 URL 使用端口 `5432` 或 `15432` | 安全校验失败，Flyway 不执行 migration |
| 测试用户不是 `account_book_test` | 安全校验失败，Flyway 不执行 migration |
| URL 声明正确但实际数据库名不正确 | 实际数据库校验失败，Flyway 不执行 migration |
| PostgreSQL 尚未 healthy | 后端连接或测试失败；先通过 Compose 状态和日志处理 |
| migration 失败 | 测试失败并保留错误状态供排查，不执行 clean |
| 测试方法失败 | 当前测试事务回滚；不删除 Schema 或 volume |
| 开发容器停止 | 测试容器可独立运行，不共享数据或 volume |
| 测试容器停止 | 开发容器可独立运行，不回退到开发数据库执行测试 |

所有安全失败必须提供目标类型、期望数据库名和期望端口等非秘密信息，不得在异常中输出密码。

## 19. 验收标准

实施完成后必须满足：

1. 仓库根目录存在 `compose.yaml` 和安全的 `.env.example`。
2. 真实根目录 `.env` 保持忽略且未被提交。
3. `docker compose config` 成功，且只定义 `postgres-dev`、`postgres-test` 两个 service。
4. 两个 service 都使用 `postgres:16`。
5. 开发库只绑定 `127.0.0.1:15432`，测试库只绑定 `127.0.0.1:15433`。
6. 两个 service 使用不同数据库、用户、密码变量和 named volume。
7. 两个 service 都有正确的 `pg_isready` 健康检查。
8. 主机现有 `5432` 不被 Compose 占用或修改。
9. Spring Boot 可从 Windows 主机连接开发容器。
10. 测试只读取 `TEST_DB_*`，变量没有默认值和 `DB_*` 回退。
11. `TransactionApiTest` 不再调用 `flyway.clean()`，不再放开 clean。
12. 错误数据库名、错误端口或错误用户会在 migration 前失败。
13. 正确测试目标只执行 migrate，测试业务数据通过事务回滚。
14. V1–V3 migration 未修改。
15. 没有新增 H2 使用、Testcontainers、Redis、Dockerfile 或后端容器。
16. Android Room 和同步代码未修改。
17. 文档明确这是本地开发基础设施，不是生产部署方案。
18. 仓库中没有真实数据库密码或其他秘密。

## 20. 回退方式

如果实施后的本地 Compose 方案需要回退：

1. 停止 Compose service：

   ```powershell
   docker compose down
   ```

2. 默认保留 `postgres_dev_data` 和 `postgres_test_data`，避免回退过程附带数据删除。
3. 通过 Git revert 撤销实施提交，不使用会丢弃其他工作区改动的破坏性重置。
4. Spring Boot 可以重新通过本地进程环境连接原有 Windows PostgreSQL `5432`；该服务在本方案中从未被修改。
5. 只有确认不再需要 Compose 本地数据时，才单独执行 volume 删除；volume 删除不是代码回退的必要步骤。

回退不修改 V1–V3 migration，也不自动迁移 Compose volume 中的数据到 Windows PostgreSQL。

## 21. 后续阶段

完成本设计的实施和验收后，后续工作按独立阶段进行：

1. 修复 Android Room `localId` / `remoteId` 同步模型。
2. 设计并实现用户注册、登录、身份认证和数据所有权。
3. 独立确定 Redis 的业务用途和安全边界。
4. Redis 设计通过后，再修改 Compose 和后端依赖。
5. 在认证、权限和财务数据边界稳定后，设计 AI 后端接口。

这些阶段不与本地 PostgreSQL 和测试安全隔离实施混合提交。

## 22. Redis 和 Room 为何不在本阶段

### Redis

Redis 的业务用途尚未确定。Session、Token、限流、缓存和 AI 状态具有不同的数据生命周期、一致性、安全和失效要求，不能仅因为未来可能使用 Redis 就提前加入容器、依赖或变量。

Redis 不属于本设计范围。进入 Redis 阶段前必须重新设计其用途、数据模型、持久化、认证、端口、健康检查和故障行为，再决定是否加入 Compose。

### Room

Room 是 Android 客户端本地数据库，用于设备上的离线数据和界面数据流。它不属于后端基础设施，不连接 Docker PostgreSQL，也不参与 Flyway。

本阶段只隔离后端开发和测试 PostgreSQL。Android Room 的本地/远端 ID同步问题属于后续独立阶段，不能通过新增 PostgreSQL 容器解决。
