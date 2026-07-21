# Android 认证与用户数据实施计划

> 本文是经审计的实施顺序，不表示任何任务已经实现。执行者必须逐项先制造受控失败、再做最小实现、最后通过本任务门禁；不得通过改写正式设计或测试矩阵来迁就实现。

**目标：** 在不改变既有认证安全语义的前提下，交付 Android 认证门、每用户 SQLCipher Room、V5 业务同步契约、最多五个有效设备 Session、离线 Outbox、完整快照合并、冲突与账户生命周期 UI，并完成 TM-001～TM-070 的分层和端到端验收。

**架构：** 后端继续以 15 分钟 RS256 无状态 Access Token完成普通请求鉴权；V5 只扩展当前用户的 Category、Transaction、Budget 同步契约和 Session 创建事务。Android 使用进程级 `AppContainer` 与仅在 `Authenticated` 存在的 `UserSessionComponent`，认证凭据和数据库包装密钥用途隔离，每个 userId 只对应一个加密 Room；本地业务变更和 Outbox 在同一事务，Push 与完整 Pull 由单用户互斥协调器串行收敛。

**固定技术基线：** Kotlin 2.0.21、Android Gradle Plugin 8.12.2、Gradle 8.13、Room 2.6.1、Retrofit 2.9.0、OkHttp 4.12.0、minSdk 24；后端 Kotlin 2.0.21、Java 21、Spring Boot 3.3.5、PostgreSQL 16、Flyway。SQLCipher 固定为官方维护的 `net.zetetic:sqlcipher-android:4.17.0@aar`，同时固定 `androidx.sqlite:sqlite:2.6.2`，使用 `System.loadLibrary("sqlcipher")` 与 `SupportOpenHelperFactory` 接入 Room。版本证据固定为 Zetetic 官方 2026-07-08 发布且签名验证的 v4.17.0 release/tag 与官方迁移说明：<https://github.com/sqlcipher/sqlcipher-android/releases/tag/v4.17.0>、<https://github.com/sqlcipher/android-database-sqlcipher/blob/master/README.md#migration-from-android-database-sqlcipher-to-sqlcipher-android>。

---

## 0. 权威、提交基线与实施范围

- 目标分支：`feature/android-auth`
- `DESIGN_SHA`：`91a722836d2b25feac7620f3d6054939f0fe8fc5`
- `PLAN_BASE_SHA`：`91a722836d2b25feac7620f3d6054939f0fe8fc5`
- `IMPLEMENTATION_BASE_SHA`：本计划文件首次作为唯一变更独立提交后的最终提交 SHA。Git 提交不能在自身内容中可靠地字面保存自己的 SHA，因此权威解析方式固定为在计划提交后执行 `git log -1 --format=%H -- docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md`；开始实施前必须把该命令结果与当前 HEAD 完整 SHA 一并写入外部执行记录，不再修改本计划。
- 最终实施范围：`${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}`。`FINAL_HEAD` 是全部实施、文档和验收任务完成后的非 merge commit HEAD。
- 本计划创建门禁实测：分支为 `feature/android-auth`、工作区干净、HEAD 等于 `DESIGN_SHA`，且 `git merge-base --is-ancestor DESIGN_SHA HEAD` 成功。

权威关系固定如下：

1. `docs/superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md` 决定本阶段产品、安全和跨端契约。
2. `docs/android-auth/DECISIONS.md` 记录不可在实施中重新选择的决策；`INVARIANTS.md` 是每次提交必须维持的安全不变量。
3. `docs/android-auth/TEST_MATRIX.md` 把上述要求映射到 TM-001～TM-070；测试不得通过降低断言绕过设计。
4. 后端既有认证语义继续受 `docs/superpowers/specs/2026-07-18-backend-authentication-design.md` v2.1 和审计修复设计约束。发生真实冲突时停止当前任务并请求修订权威文档，不能在代码中自行折中。

以下范围受保护：

- `backend/src/main/resources/db/migration/V1__Init_Schema.sql` 至 `V4__Add_Authentication_Schema.sql` 的内容与 checksum。
- 已有 11 个认证端点、Refresh 严格轮换、密码流程、限流、邮件 Fake/mock 边界、15 分钟 Access Token 延迟失效语义。
- 与 V5 无关的成功 API 状态码和响应结构，尤其 `/api/health`。
- 普通业务鉴权仍只解析 JWT，不逐请求查询 Session、Refresh Token、`tokenVersion` 或 `userStatus`。
- `Redis`、AI 业务、共享成员/权限/共享同步、旧 `account_book_db` 内容、真实开发/生产数据库。
- 正式设计、`DECISIONS.md`、`INVARIANTS.md`、`TEST_MATRIX.md` 和本计划；实施任务只可更新明确列出的进度/说明文档。

## 1. 全局安全与执行约定

### 1.1 提交和停止规则

- 每个任务开始前确认 `git status --short` 只包含上个任务明确留下的内容；建议提交前运行 `git diff --check`，只暂存该任务列出的文件。
- 每个任务的建议提交均为普通单父提交；不 push、不 merge，不修改正式设计提交，不把多个无关任务揉成一个提交。
- 首个预期失败若没有按描述失败，先检查测试是否真正覆盖目标；不得直接实施。最小实现后若目标测试之外出现回归，保留失败证据，撤销本任务未提交改动或修正本任务，不越界修改受保护范围。
- 回滚优先使用对本任务文件的普通反向补丁；不得使用 `git reset --hard`、不得修改历史 migration、不得删除未经核验的数据目录或 volume。

### 1.2 PostgreSQL 安全

- 所有写数据库的测试只使用 Compose 服务 `postgres-test` 和 `TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD`。禁止读取或回显真实 `.env`，禁止回退到 `DB_*`。
- 连接前必须由 `TestDatabaseTargetValidator` 验证 loopback 主机、端口 `15433`、数据库 `account_book_test`、用户 `account_book_test`，并核对 Compose project、服务名与健康状态。
- migration 契约测试优先使用 `FlywaySchemaTestSupport.withRandomSchema` 创建随机 schema，并由该 helper 在 `finally` 中核验并删除同一个随机 schema；测试不得调用 `Flyway.clean()`、`repair()`，不得设置允许 clean 的配置。
- 普通任务不删除 volume。只有 Task 25 在证明测试 volume 状态不可恢复时允许执行受控重建：先记录 BASE/HEAD 和 migration 历史，核验 Compose project、服务和精确 volume 名，仅删除已核验的测试 volume，重建后证明 V1～V5 各有一条成功记录；开发 volume 不在授权范围。
- 邮件测试只使用 `FakeEmailSender` 或 mock `JavaMailSender`，不连接真实 SMTP。

### 1.3 Android 测试数据安全

- JVM 测试不访问真实 Keystore 或生产文件。instrumentation 使用测试专属临时目录、随机测试 userId、随机数据库名和前缀为 `account_book_test_` 的测试 Keystore alias。
- 每个 instrumentation suite 在 `finally`/`@After` 中关闭 Room，删除测试 DB、WAL、SHM、包装密钥文件和测试 alias；失败时保留诊断文本但不输出 Token、数据库密钥、验证码或业务内容。
- 错误密钥、密钥缺失或密文损坏测试必须保留原密文，禁止创建明文替代库。
- Release 只允许 HTTPS；Debug 仅允许明确白名单的 emulator/本地测试地址使用 HTTP。任何 Token 都不得跨 host、跨 scheme downgrade 或随重定向泄露。

### 1.4 通用命令

后端命令从 `backend/` 执行：

```powershell
.\gradlew.bat test --tests "完整测试类名"
.\gradlew.bat test
```

Android 命令从 `android/` 执行：

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
.\gradlew.bat connectedDebugAndroidTest
```

数据库测试只在 1.2 的目标校验通过后运行；`connectedDebugAndroidTest` 只在 Task 08 验证过 SDK/emulator 后运行。无设备时不能伪造成功，必须在 Task 24/25 的设备门禁补跑。

## 2. 阶段与工作流映射

| 阶段 | 任务 | 工作流 | 交付主题 |
| --- | --- | --- | --- |
| A | 01 | WS-01 | 双端基线、受保护 checksum、失败契约 |
| B | 02～07 | WS-02、WS-03 | V5 migration/API、Session 上限 |
| C | 08～12 | WS-04、WS-05、WS-10、WS-11 | Android 依赖、安全存储、SQLCipher Room、旧库隔离 |
| D | 13～16 | WS-06、WS-07 | 网络、refresh、认证状态机、Compose 认证门 |
| E | 17～21 | WS-08、WS-09 | Repository/Outbox、Push、完整 Pull |
| F | 22～23 | WS-09、WS-10 | 同步/冲突 UI、退出锁定清除 |
| G | 24～25 | WS-11 | 分层、跨端、真机性能验收 |
| H | 26 | WS-12 | 文档、两个旧数据门禁、发布范围审计 |

WS 到任务的完整映射：WS-01→01；WS-02→02～06；WS-03→07；WS-04→08～10；WS-05→11～12；WS-06→13～14；WS-07→15～16；WS-08→17～21；WS-09→20～22；WS-10→12、23；WS-11→08、24～25；WS-12→26。

---

## 3. 可独立验收任务

### Task 01（WS-01）：冻结双端基线与受保护契约

- **目标与依赖：** 以 `IMPLEMENTATION_BASE_SHA` 为唯一实施起点，记录 Android/后端构建与测试基线、V1～V4 checksum、当前 API/Room/NavHost 原型事实和工具链可用性；无前置实现任务。
- **精确文件：** `docs/android-auth/PROGRESS.md`（追加基线记录）；`docs/android-auth/evidence/implementation-baseline.md`（计划新增）。
- **先失败：** 写入只读核验脚本命令和期望值后，故意以错误 DESIGN SHA/变化后的 migration 副本验证门禁会非零退出；不修改生产文件。
- **最小步骤：** 记录 `git rev-parse`/祖先关系、`git diff DESIGN_SHA..IMPLEMENTATION_BASE_SHA`、V1～V4 `git hash-object`、Java 21、SDK/emulator 列表；Android 可直接运行 `testDebugUnitTest` 和 `assembleDebug`。后端完整 `test` 前，确认当前 shell 已安全提供 `TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD` 且不回显值；使用显式空临时 env-file 阻止 Compose 自动读取仓库 `.env`，只安全启动或检查 `postgres-test`；核验 Compose project、`postgres-test` 服务归属和容器 `healthy`，再通过现有 test profile 的 `TestDatabaseTargetValidator` 在 Flyway/测试写入前验证 loopback host、端口 `15433`、数据库 `account_book_test`、用户 `account_book_test`，最后运行后端完整测试。明确当前 Android 启动即打开 `account_book_db`、全局 Repository、硬编码 HTTP 和主 NavHost 的事实。
- **命令与预期：** `git diff --exit-code ${DESIGN_SHA} ${IMPLEMENTATION_BASE_SHA} -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql` 应成功；错误 SHA 门禁应失败。Android `./gradlew.bat testDebugUnitTest assembleDebug` 应成功。后端依次执行不回显 `TEST_DB_*` 的存在性检查、`docker compose --env-file $emptyComposeEnv up -d postgres-test`、`docker compose --env-file $emptyComposeEnv ps postgres-test`，并由现有 test profile 的 `TestDatabaseSafetyConfig` 在 Spring/Flyway 写入前调用 `TestDatabaseTargetValidator`，随后执行 `./gradlew.bat test`；只有目标校验与 `postgres-test` 健康检查通过后，完整测试才允许开始并必须成功。Task 01 使用当前测试数据库原有安全测试流程；Task 02 起的 migration 契约继续使用随机临时 schema。
- **安全/受保护：** Task 01 只可安全启动或检查 `postgres-test`，不得连接 `postgres-dev`、使用 `DB_*`、读取 `.env`、删除或重建任何 volume、执行 Flyway clean/repair；显式空临时 env-file 必须在 `finally` 删除且不得包含秘密。不修改任何代码、Gradle、migration、设计或测试矩阵。
- **完成定义：** 基线证据包含完整 SHA、命令、退出码、checksum、Android 两条基线结果、经校验的后端完整测试结果和当前测试数，且工作区只含两份计划文档变更。`TEST_DB_*` 缺失、密码不匹配、TestDatabaseTargetValidator/Compose 归属校验失败或 `postgres-test` 不健康时，Task 01 必须暂停并报告，不能跳过基线进入 Task 02。
- **建议提交：** `docs: record android auth implementation baseline`
- **安全停止/回滚：** 任一 SHA、分支、migration checksum、`TEST_DB_*`、密码、数据库目标、Compose project/服务归属或健康状态不符立即停止；安全停止 `postgres-test` 不得附带 volume 删除参数，删除无秘密的临时空 env-file、新增 evidence，并反向恢复本任务对 PROGRESS 的追加即可。

### Task 02（WS-02）：先建立 V5 migration 失败契约

- **目标与依赖：** Task 01 后，用隔离 schema 证明空库升级、V1～V4 历史库升级、历史数据回填、唯一约束及失败原子性尚未满足。
- **精确文件：** `backend/src/test/kotlin/com/example/app/migration/AndroidSyncV5MigrationTest.kt`（计划新增）；`backend/src/test/kotlin/com/example/app/migration/FlywaySchemaTestSupport.kt`（扩展随机 schema 名和 V4 fixture helper）。
- **先失败：** 测试断言 V5 存在并为 categories/bills/budgets 回填 code、UUID、`book_key=personal`、version、last mutation 字段；断言同用户 clientTransactionId、同用户/book/category 唯一；断言无效历史数据导致 V5 整体失败且 V1～V4 不变。当前应因缺 V5 失败。
- **最小步骤：** 只新增测试/fixture；每例 `withRandomSchema`，分别迁移空 schema 和 target V4 schema，插入最小历史行，再调用 migrate。
- **命令与预期：** `./gradlew.bat test --tests "com.example.app.migration.AndroidSyncV5MigrationTest"` 在 V5 前应以缺列/版本失败；测试本身不得因目标校验或清理泄漏失败。
- **安全/受保护：** 仅 `postgres-test`/`TEST_DB_*`；随机 schema 在 `finally` 清理；禁止 clean/repair、V1～V4 修改、volume 操作。
- **完成定义：** 所有 V5 正向断言因未实现而红灯，安全校验和 schema 清理保持绿灯。
- **建议提交：** `test: define v5 sync migration contract`
- **安全停止/回滚：** 若实际数据库不是严格测试目标或 schema 无法清理，立即停止并人工核验精确 schema；回滚仅删除新增测试和 helper 增量。

### Task 03（WS-02）：实现 V5 Schema、历史回填与持久化模型

- **目标与依赖：** 使 Task 02 通过，并让 JPA 模型表达正式 V5 字段；依赖 Task 02 的红灯测试。
- **精确文件：** `backend/src/main/resources/db/migration/V5__Add_Android_Sync_Contract.sql`（计划新增）；修改 `backend/src/main/kotlin/com/example/app/model/BillEntity.kt`、`backend/src/main/kotlin/com/example/app/model/BudgetEntity.kt`、`backend/src/main/kotlin/com/example/app/model/CategoryEntity.kt`、`backend/src/main/kotlin/com/example/app/model/Transaction.kt`、`backend/src/main/kotlin/com/example/app/model/Budget.kt`、`backend/src/main/kotlin/com/example/app/repository/BillRepository.kt`、`backend/src/main/kotlin/com/example/app/repository/BudgetRepository.kt`、`backend/src/main/kotlin/com/example/app/repository/CategoryRepository.kt`；修改 Task 02 计划新增的 `backend/src/test/kotlin/com/example/app/migration/AndroidSyncV5MigrationTest.kt`。
- **先失败：** 保留 Task 02 红灯，并新增 Spring `ddl-auto=validate` 上下文断言，确保实体映射与 V5 一致。migration 测试明确断言历史 Bill/Budget 的 `client_transaction_id` 与 `last_mutation_id` 均非空且两者不同，不同行不碰撞，V5 后所有 NOT NULL/唯一约束成立；两次独立构造相同 V4 fixture 必须得到相同合成值。
- **最小步骤：** 一次 migration 增加稳定 category code、personal bookKey、client transaction UUID、mutation/version 字段和设计要求的唯一索引；系统分类按正式 code 表回填，用户分类生成不可变 `user.{uuid}`。每条历史 Bill/Budget 都以稳定表类型和历史主键等非敏感历史标识派生非空、稳定、不可碰撞的合成 UUID；`clientTransactionId` 与 `lastMutationId` 使用两个固定且相互隔离的确定性命名域，确保同一行两值不同、同一迁移输入结果稳定，且不依赖新增不受控 PostgreSQL extension。合成值不得包含或派生自邮箱、用户名等敏感字段，并通过固定命名域明确不是 Android 客户端真实提交的 mutation；历史行初始 `version=1`。JPA 只映射新列。
- **命令与预期：** 目标 migration test 先红后绿；`./gradlew.bat test --tests "com.example.app.ApplicationTest"` 应通过 schema validation。
- **安全/受保护：** 不改 V1～V4；不实现 shared book，只接受/回填 `personal`；不连接开发/生产库；不改变认证表。无法满足数据库 UUID 类型、NOT NULL、唯一性、确定性和命名域隔离时，V5 migration 必须原子失败；禁止回填 null、全零 UUID、跨行共享 sentinel 或猜测值。
- **完成定义：** 空库和 V4 历史库升级均通过；每条历史 Bill/Budget 的 client transaction UUID 与 last mutation UUID 非空、互异、跨行不碰撞、重复 fixture 结果稳定且 version 为 1；所有 NOT NULL/唯一约束成立。失败 case 无部分结构，V1～V5 history 各一条且 V1～V4 checksum 原样。
- **建议提交：** `feat: add v5 android sync persistence contract`
- **安全停止/回滚：** 任何历史回填无法唯一确定或现有数据违反约束则停止并保留随机 schema 之外零变更；未提交时反向补丁删除 V5/模型增量，不修改旧 migration。

### Task 04（WS-02）：交付当前用户 Category 查询契约

- **目标与依赖：** 在 V5 模型上提供当前用户可见 Category 列表；依赖 Task 03。
- **精确文件：** `backend/src/main/kotlin/com/example/app/controller/CategoryController.kt`、`backend/src/main/kotlin/com/example/app/dto/CategoryResponse.kt`、`backend/src/main/kotlin/com/example/app/service/CategoryService.kt`、`backend/src/test/kotlin/com/example/app/CategoryApiTest.kt`（均计划新增）；修改 `backend/src/main/kotlin/com/example/app/repository/CategoryRepository.kt`、`backend/src/main/kotlin/com/example/app/config/SecurityConfig.kt`、`backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`。
- **先失败：** MockMvc 断言未认证 401、当前用户看到系统+自有分类和稳定 code、看不到其他用户分类、排序稳定、不支持 shared 范围；当前因端点不存在失败。
- **最小步骤：** Controller→Service→Repository，以 JWT `userId` 查询 `user_id IS NULL OR current user`，返回 code/name/type/icon，不暴露拥有者或内部实体。
- **命令与预期：** `./gradlew.bat test --tests "com.example.app.CategoryApiTest" --tests "com.example.app.auth.BusinessOwnershipIsolationTest"` 先 404 红灯，后全部通过。
- **安全/受保护：** 普通请求不查 Session；不增加 category 写 API；不改变认证端点和无关成功响应。
- **完成定义：** Category API 的认证、可见性、稳定 code 和错误结构全部受测试保护。
- **建议提交：** `feat: expose authenticated category catalog`
- **安全停止/回滚：** 若需改变既有系统分类语义或认证配置全局策略，停止；回滚新增三层文件及最小 security/repository 增量。

### Task 05（WS-02）：交付 Transaction V5 幂等、版本和删除契约

- **目标与依赖：** 原子升级 Transaction create/update/delete/list/detail；依赖 Task 03～04。
- **精确文件：** 修改 `backend/src/main/kotlin/com/example/app/controller/TransactionController.kt`、`backend/src/main/kotlin/com/example/app/service/TransactionService.kt`、`backend/src/main/kotlin/com/example/app/repository/BillRepository.kt`、`backend/src/main/kotlin/com/example/app/dto/CreateTransactionRequest.kt`、`backend/src/main/kotlin/com/example/app/dto/UpdateTransactionRequest.kt`、`backend/src/main/kotlin/com/example/app/model/BillEntity.kt`、`backend/src/main/kotlin/com/example/app/model/Transaction.kt`、`backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`、`backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`、`backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`；`backend/src/main/kotlin/com/example/app/dto/DeleteMutationRequest.kt`、`backend/src/main/kotlin/com/example/app/service/CanonicalTransactionState.kt`（计划新增）。
- **先失败：** 测试固定 request/response 字段、201 首创/200 同内容重放、不同内容 `IDEMPOTENCY_CONFLICT`、相同 mutation 优先于 expectedVersion、`VERSION_CONFLICT`、缺 version `EXPECTED_VERSION_REQUIRED`、unsupported book、跨用户/不存在统一 404、DELETE 仍 204。
- **最小步骤：** DTO 严格要求 V5 元数据；规范化 amount/category/nullable 文本/date；仓库按 userId+bookKey+remote id/client UUID 定位；Service 在单事务按“同 mutation 内容比较→版本→写入”顺序处理并递增 version；删除不虚构永久 tombstone replay。
- **命令与预期：** `./gradlew.bat test --tests "com.example.app.TransactionApiTest" --tests "com.example.app.auth.BusinessOwnershipIsolationTest" --tests "com.example.app.exception.GlobalExceptionHandlerTest"` 先因旧 DTO/行为失败，后通过。
- **安全/受保护：** 无旧客户端无 version 后门；不泄露他人资源；DELETE 404 不是服务器重放证据；无关成功接口不变。
- **完成定义：** 正式设计 10.3/10.4 的所有 Transaction 分支都有 PostgreSQL+MockMvc 证明，响应金额仍为十进制。
- **建议提交：** `feat: enforce transaction v5 mutation contract`
- **安全停止/回滚：** 若必须保留双写旧契约或改变 404/204，停止；反向恢复本任务文件，不回退 V5 schema。

### Task 06（WS-02）：交付 Budget V5 幂等、版本和删除契约

- **目标与依赖：** 原子升级 Budget create/update/delete/list；依赖 Task 03～04。
- **精确文件：** 修改 `backend/src/main/kotlin/com/example/app/controller/BudgetController.kt`、`backend/src/main/kotlin/com/example/app/service/BudgetService.kt`、`backend/src/main/kotlin/com/example/app/repository/BudgetRepository.kt`、`backend/src/main/kotlin/com/example/app/dto/SetBudgetRequest.kt`、`backend/src/main/kotlin/com/example/app/model/BudgetEntity.kt`、`backend/src/main/kotlin/com/example/app/model/Budget.kt`、`backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`、`backend/src/test/kotlin/com/example/app/auth/BusinessOwnershipIsolationTest.kt`、`backend/src/test/kotlin/com/example/app/exception/GlobalExceptionHandlerTest.kt`；修改 Task 05 计划新增的 `backend/src/main/kotlin/com/example/app/dto/DeleteMutationRequest.kt`；`backend/src/main/kotlin/com/example/app/service/CanonicalBudgetState.kt`（计划新增）。
- **先失败：** 测试固定 personal book/categoryCode、expectedVersion=0 创建 version1、相同 mutation 优先、不同内容幂等冲突、版本冲突、缺 version、跨用户/不存在 404，以及 DELETE 成功仍为 200 既有 message。
- **最小步骤：** 按 userId+bookKey+categoryCode 唯一定位；复用固定错误分类；单事务执行同 mutation 内容比较、版本校验、一次写入/版本递增；删除要求 query 元数据。
- **命令与预期：** `./gradlew.bat test --tests "com.example.app.BudgetApiTest" --tests "com.example.app.auth.BusinessOwnershipIsolationTest"` 先红后绿；Transaction 回归同时保持绿。
- **安全/受保护：** 不把失败 Budget 请求解释为空列表；不改变 DELETE 200 message；不实现共享账本。
- **完成定义：** Budget 所有 V5 写入和隔离分支受集成测试保护，Transaction/Budget API 一致使用稳定 categoryCode。
- **建议提交：** `feat: enforce budget v5 mutation contract`
- **安全停止/回滚：** 若需改变无关 Budget 成功结构或突破 personal 边界，停止；反向恢复本任务代码/测试。

### Task 07（WS-03）：限制每用户最多五个有效设备 Session

- **目标与依赖：** 在不增加逐请求 DB 查询的情况下，串行化 Session 创建并执行同 device 替换和第六设备淘汰；依赖 Task 01，且可与 V5 API 后顺序交付。
- **精确文件：** 修改 `backend/src/main/kotlin/com/example/app/service/SessionTokenService.kt`、`backend/src/main/kotlin/com/example/app/service/AuthService.kt`、`backend/src/main/kotlin/com/example/app/service/PasswordService.kt`、`backend/src/main/kotlin/com/example/app/repository/AuthSessionRepository.kt`、`backend/src/main/kotlin/com/example/app/model/AuthSessionEntity.kt`、`backend/src/test/kotlin/com/example/app/auth/AuthLoginApiTest.kt`、`backend/src/test/kotlin/com/example/app/auth/RefreshTokenConcurrencyTest.kt`、`backend/src/test/kotlin/com/example/app/auth/AuthSessionRevocationApiTest.kt`、`backend/src/test/kotlin/com/example/app/security/SecurityConfigTest.kt`；`backend/src/test/kotlin/com/example/app/auth/AuthSessionLimitIntegrationTest.kt`（计划新增）。
- **先失败：** 测试覆盖同 device 重登只保留新 Session、六设备淘汰 lastUsedAt 最旧者、稳定 tie-break、并发第六/第七登录提交后不超过五个、被淘汰 refresh 失效而已签 Access 最多延迟 15 分钟。
- **最小步骤：** 在 Session 创建事务获取用户级锁/等价 PostgreSQL 串行化；先撤销同 device，再按 lastUsedAt/createdAt/id 排序淘汰，最后创建；所有调用点进入同一事务。
- **命令与预期：** 目标四类测试先显示数量超过五或竞态失败，后重复运行并发类至少 20 次均绿；完整 auth suite 通过。
- **安全/受保护：** 不在 JWT filter/普通业务请求查询 Session、状态或版本；不缩短/延长 Access 15 分钟语义；邮件仍 Fake/mock。
- **完成定义：** 顺序与并发创建后有效 Session≤5，同 device 唯一，refresh 撤销和现有认证回归均通过。
- **建议提交：** `feat: cap active sessions per user`
- **安全停止/回滚：** 出现数据库死锁无法界定或普通请求查询回归立即停止；反向恢复 Session 创建相关增量。

### Task 08（WS-04、WS-11）：建立 Android 依赖、测试与设备基线

- **目标与依赖：** 固定 SQLCipher/SQLite、协程测试、MockWebServer、Room test、Compose/navigation test 等依赖并验证当前工具链；依赖 Task 01。
- **精确文件：** 修改 `android/gradle/libs.versions.toml`、`android/app/build.gradle.kts`；删除 `android/app/src/test/java/com/example/account_book/ExampleUnitTest.kt`、`android/app/src/androidTest/java/com/example/account_book/ExampleInstrumentedTest.kt`；`android/app/src/test/java/com/example/account_book/TestDependencySmokeTest.kt`、`android/app/src/androidTest/java/com/example/account_book/SqlCipherFactorySmokeTest.kt`（计划新增）。
- **先失败：** 编译引用 `SupportOpenHelperFactory`、`Logger`/`NoopTarget`、MockWebServer、coroutines-test 和 Compose test rule；添加 native `libsqlcipher.so` 加载、加密库创建/关闭/重开和基本 DAO 查询冒烟，依赖加入前应编译或运行失败。测试还必须证明在任何 SQLCipher 初始化或开库前执行 `Logger.setTarget(new NoopTarget())`，并准备 Logcat 扫描断言。
- **最小步骤：** 先核对官方 v4.17.0 release/tag 和批准仓库依赖元数据，再只加精确 catalog alias/依赖；固定 `net.zetetic:sqlcipher-android:4.17.0@aar`、androidx.sqlite 2.6.2，保留 Room 2.6.1。用 `dependencyInsight` 或等价 Gradle 报告记录 SQLCipher/SQLite 最终解析版本，确认缓存或传递依赖没有替换 4.17.0。实现前检查 4.17.0 `SupportOpenHelperFactory` 对 passphrase 的复制、持有、延迟打开和连接重开语义；记录 JDK21、SDK36、minSdk24、设备 API 和当前 emulator ABI。
- **命令与预期：** `./gradlew.bat dependencyInsight --dependency sqlcipher-android --configuration debugRuntimeClasspath`（或等价配置）必须显示最终唯一解析为 4.17.0；SQLite insight 必须显示 2.6.2。`./gradlew.bat testDebugUnitTest assembleDebug` 先缺符号失败后成功；真实 `connectedDebugAndroidTest` 冒烟必须在 API 24+、当前 emulator ABI 上证明 Room 2.6.1 + androidx.sqlite 2.6.2 + SQLCipher 4.17.0 可组合，`libsqlcipher.so` 可加载，加密库可创建、关闭、重开并完成基本 DAO 查询。无设备时只可记录环境缺口，Task 24 前必须补跑。
- **安全/受保护：** 在 `System.loadLibrary("sqlcipher")`、SQLCipher 类初始化或开库前设置 NoopTarget；不启用 `cipher_log`、`cipher_profile` 或其他数据库内容日志。不升级现有核心版本、不加入 EncryptedSharedPreferences/Hilt/Koin/WorkManager，不写密钥到 Gradle/BuildConfig。4.17.0 无法从批准仓库解析或与 Room 2.6.1 不兼容时立即暂停并报告，不得静默回退 4.15.0、旧 `android-database-sqlcipher` 或明文 SQLite。
- **完成定义：** 官方来源/依赖元数据证据、dependencyInsight 最终解析记录、debug assemble、JVM smoke 和真实 instrumentation 冒烟全部通过；NoopTarget 在所有初始化前生效，instrumentation 环境状态明确且没有本地构建产物被暂存。
- **建议提交：** `build: add android auth test and encryption dependencies`
- **安全停止/回滚：** 官方 artifact/API 无法解析或 Room factory 不兼容时停止并重新核对官方版本，不自行换加密路线；回滚 catalog/build/test增量。

### Task 09（WS-04）：实现用途隔离的 Keystore、原子凭据与 deviceId

- **目标与依赖：** 为 Refresh Token、数据库包装密钥、安装盐提供分离的 AES-GCM 包装和原子文件发布；依赖 Task 08。
- **精确文件：** `android/app/src/main/java/com/example/account_book/security/KeystoreAesGcm.kt`、`android/app/src/main/java/com/example/account_book/security/AtomicEncryptedFileStore.kt`、`android/app/src/main/java/com/example/account_book/security/CredentialStore.kt`、`android/app/src/main/java/com/example/account_book/security/DeviceIdentityStore.kt`、`android/app/src/main/java/com/example/account_book/security/SecurityAliases.kt`、`android/app/src/test/java/com/example/account_book/security/KeystoreAesGcmTest.kt`、`android/app/src/test/java/com/example/account_book/security/AtomicEncryptedFileStoreTest.kt`、`android/app/src/test/java/com/example/account_book/security/CredentialStoreTest.kt`、`android/app/src/test/java/com/example/account_book/security/DeviceIdentityStoreTest.kt`、`android/app/src/androidTest/java/com/example/account_book/security/KeystoreStorageInstrumentedTest.kt`（均计划新增）。
- **先失败：** JVM fake-keystore 测试覆盖用途不可互换、临时文件/rename 原子性、响应丢失前后状态；instrumentation 覆盖重启可读、篡改/错误 alias/失效 key 安全失败、deviceId 稳定且不进入日志。
- **最小步骤：** 抽象最小密钥接口，生产用 Android Keystore AES-GCM；每类材料独立 alias/AAD；写临时 no-backup 文件、fsync/原子替换；deviceId 为安装级随机 UUID。
- **命令与预期：** security JVM tests 先缺实现失败后绿；目标 instrumentation 在设备上通过且 `@After` 删除 `account_book_test_` alias/临时文件。
- **安全/受保护：** 不用 EncryptedSharedPreferences；不存 Access Token 持久副本；不输出明文 Token/密钥/AAD 内容；错误时不覆盖旧密文。
- **完成定义：** 原子性、用途隔离、重启、篡改、安全失败和清理均有自动测试。
- **建议提交：** `feat: add atomic android credential storage`
- **安全停止/回滚：** 任何测试留下 alias/密文或日志含秘密立即停止并清理测试前缀；反向删除新增安全组件。

### Task 10（WS-04）：收紧备份、数据提取、日志与网络安全策略

- **目标与依赖：** 确保凭据/用户 DB 不备份，Release 禁止明文，Debug 只放行本地白名单；依赖 Task 09。
- **精确文件：** 修改 `android/app/src/main/AndroidManifest.xml`、`android/app/src/main/res/xml/backup_rules.xml`、`android/app/src/main/res/xml/data_extraction_rules.xml`、`android/app/src/main/java/com/example/account_book/network/RetrofitClient.kt`；`android/app/src/main/res/xml/network_security_config.xml`、`android/app/src/main/java/com/example/account_book/network/ApprovedOriginPolicy.kt`、`android/app/src/test/java/com/example/account_book/security/ManifestSecurityPolicyTest.kt`、`android/app/src/test/java/com/example/account_book/security/SecretLoggingPolicyTest.kt`、`android/app/src/androidTest/java/com/example/account_book/security/SqlCipherLogcatInstrumentedTest.kt`（均计划新增）。
- **先失败：** 解析合并 manifest/XML，证明当前 `usesCleartextTraffic=true`、备份规则缺失、BODY logger 可泄密；扫描禁止 Authorization/refresh/database key/验证码/业务值日志。instrumentation 对错误密钥、损坏密文和开库失败路径注入随机测试 passphrase、测试业务值和完整测试数据库路径，当前 Logcat 扫描应能捕获泄漏并失败。
- **最小步骤：** Release 默认 HTTPS/cleartext false；Debug 通过 manifest overlay 或 BuildConfig 之外的资源策略仅放行 10.0.2.2/loopback；排除 no-backup、DB/WAL/SHM 和包装材料；移除生产 BODY logging。在 Release 和 Debug 共用的生产初始化入口、任何 SQLCipher 初始化或开库前调用 `Logger.setTarget(new NoopTarget())`，且不设置 `cipher_log`、`cipher_profile` 或其他数据库内容日志。生产日志禁止数据库密码/包装密钥、SQLCipher passphrase、完整数据库路径/可关联用户文件名、SQL 参数和账目内容；失败只记录固定错误分类与随机诊断 ID。
- **命令与预期：** JVM policy tests 和 `processDebugMainManifest` 先红后绿；`assembleDebug`/`assembleRelease` 都通过，release merged manifest 无明文放行。
- **安全/受保护：** 不把 host、Token、密钥写入 secrets/resources；approved origin 仍由 Task 13 严格判断；不修改后端 TLS策略。
- **完成定义：** backup/data extraction、debug/release 网络策略和源码扫描均自动可验；错误密钥、损坏密文、开库失败的 instrumentation Logcat 中不存在测试 passphrase、测试业务值或完整测试数据库路径，且只出现固定错误分类和随机诊断 ID。
- **建议提交：** `security: harden android backup network and logging`
- **安全停止/回滚：** Release 出现 cleartext 或规则无法证明排除时停止；反向恢复 manifest/XML/network 增量。

### Task 11（WS-05）：建立每用户 SQLCipher Room Schema

- **目标与依赖：** 用 UUID localId、独立 remoteId、分值 Long、Outbox/冲突元数据建立每用户加密库；依赖 Task 08～10。
- **精确文件：** 重构 `android/app/src/main/java/com/example/account_book/data/local/AppDatabase.kt`、`android/app/src/main/java/com/example/account_book/data/local/SyncState.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/TransactionEntity.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/BudgetEntity.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/TransactionDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/BudgetDao.kt`，修改 `android/app/build.gradle.kts`；`android/app/src/main/java/com/example/account_book/data/local/entity/CategoryEntity.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/SyncOperationEntity.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/ConflictEntity.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/CategoryDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/SyncOperationDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/ConflictDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/UserDatabaseSchema.kt`、`android/app/schemas/`（导出目录）、`android/app/src/androidTest/java/com/example/account_book/data/local/UserDatabaseInstrumentedTest.kt`、`android/app/src/test/java/com/example/account_book/data/local/UserDatabaseKeyLifecycleTest.kt`（均计划新增）。
- **先失败：** instrumentation 断言 NoopTarget 先于 SQLCipher 初始化/开库、文件头非明文 SQLite、正确密钥重开、错误密钥/损坏保留密文、唯一键/外键/sequence、金额 Long、无 destructive migration；错误路径同时复用 Task 10 的 Logcat 泄漏扫描。JVM 生命周期测试断言临时 key ByteArray 在安全交付后清零、数据库关闭与 `UserSessionComponent` 销毁后应用侧不再持有可访问的明文密钥引用；当前 schema/生命周期应失败。
- **最小步骤：** 定义 version1 的新“每用户库”而非迁移旧库；在任何 SQLCipher 初始化或开库前调用 `Logger.setTarget(new NoopTarget())`，不启用 `cipher_log`/`cipher_profile`；以 `SupportOpenHelperFactory` 打开。随机数据库密钥始终保持二进制，不转换为 String；只在打开对应用户库所需的最短窗口解包，以新分配的 ByteArray 交给工厂，并根据 Task 08 已核实的 4.17.0 复制/持有与延迟重开语义，在不破坏延迟打开或连接重开后清零应用仍持有的临时数组。所有表携带 personal bookKey/扩展字段；DAO 不暴露跨用户全局 singleton。
- **命令与预期：** schema compile 和 instrumentation 先红后绿；Room schema JSON 可重复，错误 key 不生成替代库。
- **安全/受保护：** 绝不打开/读取/上传/删除 `account_book_db`；不使用 `fallbackToDestructiveMigration`；不实现共享写入。明文数据库密钥不得进入 singleton、ViewModel、SavedState、Bundle 或日志；Release/Debug 均不得记录 passphrase、包装密钥、完整路径/可关联用户文件名、SQL 参数或账目。数据库关闭和 `UserSessionComponent` 销毁后，应用不得保留可访问的明文 key 引用；测试只证明应用控制范围的临时数组清理和引用不可达边界，不声称 JVM/ART 内存绝对不存在历史副本。
- **完成定义：** 加密、schema、约束、正确/错误 key、关闭重开和临时资源清理全部通过；NoopTarget 先行、Logcat 零敏感值、临时 ByteArray 清零和组件销毁后应用侧明文 key 引用不可达均有自动测试。
- **建议提交：** `feat: define encrypted per-user room schema`
- **安全停止/回滚：** 检测到旧库被 open 或密文被覆盖立即停止；关闭测试 DB、删除测试 alias/临时库，只反向本任务代码。

### Task 12（WS-05、WS-10）：实现 UserDatabaseManager、组件销毁与旧库只检测

- **目标与依赖：** 同时只打开一个 userId 数据库，安全切换/锁定/删除精确当前用户文件，并只检测旧库存在；依赖 Task 09、11。
- **精确文件：** `android/app/src/main/java/com/example/account_book/data/local/UserDatabaseManager.kt`、`android/app/src/main/java/com/example/account_book/data/local/UserDatabaseFiles.kt`、`android/app/src/main/java/com/example/account_book/data/local/LegacyDatabaseDetector.kt`、`android/app/src/main/java/com/example/account_book/di/UserSessionComponent.kt`、`android/app/src/test/java/com/example/account_book/data/local/UserDatabaseManagerTest.kt`、`android/app/src/androidTest/java/com/example/account_book/data/local/LegacyDatabaseIsolationInstrumentedTest.kt`（均计划新增）；修改 `android/app/src/main/java/com/example/account_book/data/TransactionRepository.kt`、`android/app/src/main/java/com/example/account_book/data/BudgetRepository.kt`。
- **先失败：** 测试覆盖盐哈希文件名不暴露 userId/email、双用户隔离、切换先关旧库并使旧 DAO/Repo 不可用、锁定关闭、仅删除当前 DB/WAL/SHM/key、旧 `account_book_db` 零 open/read/upload/delete。
- **最小步骤：** 文件名用安装盐+userId 的不可逆哈希；Manager 持有唯一 active handle；组件 close 取消 scope/销毁 repository；Legacy detector 只用文件存在性 API并返回门禁状态。
- **命令与预期：** JVM 生命周期测试和设备隔离测试先因全局 singleton/旧库打开失败，重构后绿；测试清理不触碰非测试文件。
- **安全/受保护：** 旧库只检测；错误密钥保留文件；精确路径核验后才允许删除当前用户文件；不得删除其他用户库。
- **完成定义：** 双账号、锁定、切换、精确删除、旧库隔离和 stale reference 销毁均受测。
- **建议提交：** `feat: manage one encrypted user database at a time`
- **安全停止/回滚：** 路径无法证明属于测试/当前用户时禁止删除；关闭已开句柄并反向恢复 Manager/Repository 增量。

### Task 13（WS-06）：分离 AuthApi、BusinessApi 与严格 origin 客户端

- **目标与依赖：** 建立认证/业务/refresh 三条网络通道，V5 DTO 精确转换金额和错误；依赖 Task 05～06、08、10。
- **精确文件：** 重构 `android/app/src/main/java/com/example/account_book/network/ApiService.kt`、`android/app/src/main/java/com/example/account_book/network/RetrofitClient.kt`、`android/app/src/main/java/com/example/account_book/network/model/NetworkTransaction.kt`；`android/app/src/main/java/com/example/account_book/network/AuthApi.kt`、`android/app/src/main/java/com/example/account_book/network/BusinessApi.kt`、`android/app/src/main/java/com/example/account_book/network/RefreshApi.kt`、`android/app/src/main/java/com/example/account_book/network/ApiClientFactory.kt`、`android/app/src/main/java/com/example/account_book/network/ApprovedOriginInterceptor.kt`、`android/app/src/main/java/com/example/account_book/network/model/AuthDtos.kt`、`android/app/src/main/java/com/example/account_book/network/model/BusinessDtos.kt`、`android/app/src/main/java/com/example/account_book/network/model/ApiErrorDto.kt`、`android/app/src/main/java/com/example/account_book/network/MoneyJsonAdapter.kt`、`android/app/src/test/java/com/example/account_book/network/ApprovedOriginInterceptorTest.kt`、`android/app/src/test/java/com/example/account_book/network/BusinessContractMockWebServerTest.kt`（均计划新增）。
- **先失败：** MockWebServer 覆盖 approved origin 带 Bearer、跨 host/scheme/redirect 无 Token、auth/refresh 无递归 authenticator、V5 字段/分值往返、404/409/429/5xx 分类。
- **最小步骤：** 三个独立 OkHttp client；只 Business client在请求发送前精确比较 scheme/host/effective port并注入内存 Access；禁自动跨 origin Authorization；严格 DTO adapter。
- **命令与预期：** 两类 JVM tests 先因单全局 client/Double DTO 失败，后绿；`testDebugUnitTest` 通过。
- **安全/受保护：** 认证请求不入 Outbox；不在日志显示 header/body；Release 仅 HTTPS；不改变后端无关接口。
- **完成定义：** origin、重定向、三 client 分离、金额和 V5 schema 都有 wire-level 测试。
- **建议提交：** `feat: split secure android api clients`
- **安全停止/回滚：** 任一跨 origin 测试观测到 Authorization 立即停止；反向恢复网络层，不降低断言。

### Task 14（WS-06）：实现 strict single-flight refresh 与原子 Token 发布

- **目标与依赖：** 并发 401 只触发一次 refresh，每请求最多重放一次，Refresh Token 保存成功后才发布 Access；依赖 Task 09、13。
- **精确文件：** `android/app/src/main/java/com/example/account_book/auth/TokenCoordinator.kt`、`android/app/src/main/java/com/example/account_book/auth/RefreshSingleFlight.kt`、`android/app/src/main/java/com/example/account_book/network/BusinessAuthenticator.kt`、`android/app/src/main/java/com/example/account_book/auth/ReauthenticationRequired.kt`、`android/app/src/test/java/com/example/account_book/auth/RefreshSingleFlightTest.kt`、`android/app/src/test/java/com/example/account_book/auth/RefreshAtomicPublicationTest.kt`、`android/app/src/test/java/com/example/account_book/network/BusinessAuthenticatorMockWebServerTest.kt`（均计划新增）；修改 Task 09 计划新增的 `android/app/src/main/java/com/example/account_book/security/CredentialStore.kt` 和 Task 13 计划新增的 `android/app/src/main/java/com/example/account_book/network/ApiClientFactory.kt`。
- **先失败：** 50 并发 401 只允许一个 refresh；业务请求最多一次 replay；refresh 自身 401 不递归；响应收到后进程/存储故障不得发布新 Access；userId 不一致锁定并要求重登。
- **最小步骤：** Mutex/Deferred 共享单次结果；请求标记防二次重放；先原子持久化新 Refresh，再在内存发布 Access/user；任何未知持久化结果清空可用 Access并转 reauthentication。
- **命令与预期：** 三类 JVM tests 先多 refresh/递归/错误发布失败，后重复运行稳定通过。
- **安全/受保护：** 不持久化 Access；不复用旧 Refresh；不吞并 reauth 状态；不把 refresh 放入业务 Outbox。
- **完成定义：** single-flight、一次 replay、原子发布、响应丢失、保存失败、身份归属全部可测。
- **建议提交：** `feat: coordinate atomic single-flight token refresh`
- **安全停止/回滚：** 出现无限重试、旧 Refresh 复用或错误 user DB 打开立即停止；取消 scope、清内存 Access、反向恢复本任务。

### Task 15（WS-07）：实现认证状态机、AppContainer 与冷启动门

- **目标与依赖：** 未重新认证前绝不构造用户组件；支持 SignedOut、Registering、AwaitingEmailVerification、RestoringSession、LockedOffline、Authenticated、FatalLocalDataError；依赖 Task 12、14。
- **精确文件：** `android/app/src/main/java/com/example/account_book/di/AppContainer.kt`、`android/app/src/main/java/com/example/account_book/auth/AuthState.kt`、`android/app/src/main/java/com/example/account_book/auth/AuthCoordinator.kt`、`android/app/src/main/java/com/example/account_book/auth/BootstrapCoordinator.kt`、`android/app/src/main/java/com/example/account_book/auth/ConnectivityObserver.kt`、`android/app/src/test/java/com/example/account_book/auth/AuthCoordinatorTest.kt`、`android/app/src/test/java/com/example/account_book/auth/BootstrapCoordinatorTest.kt`（均计划新增）；修改 `android/app/src/main/java/com/example/account_book/MainActivity.kt`。
- **先失败：** 测试覆盖无凭据 SignedOut、旧凭据联网 refresh 后同 user 才开库、冷启动断网 LockedOffline 且零 DAO、错误 userId/FatalLocalDataError、应用内断网仍允许已认证 personal CRUD、网络恢复只触发同步请求而非宣称成功。
- **最小步骤：** AppContainer只含进程服务；Coordinator 串行状态转换；Authenticated 创建 UserSessionComponent，离开时 close；MainActivity 只渲染状态根组件。
- **命令与预期：** JVM state tests 先因 Activity 直接开库失败，后绿；`assembleDebug` 成功。
- **安全/受保护：** 未认证不创建 NavHost/底栏/DAO/Room；冷启动离线不展示账目；不靠全局 static 偷取当前用户。
- **完成定义：** 每条状态迁移及资源创建/销毁顺序有确定断言，主入口零旧库打开。
- **建议提交：** `feat: gate android user session behind authentication`
- **安全停止/回滚：** 任一测试在 Authenticated 前观察到数据库句柄立即停止；关闭组件并反向恢复入口/状态机。

### Task 16（WS-07）：交付完整 Compose 认证页面与导航门

- **目标与依赖：** 提供登录、注册、验证码、重发、忘记/重置密码及 Locked/Fatal 页面，只有 Authenticated 渲染业务 NavHost；依赖 Task 15。
- **精确文件：** 修改 `android/app/src/main/java/com/example/account_book/MainActivity.kt`、`android/app/src/main/res/values/strings.xml`；`android/app/src/main/java/com/example/account_book/ui/auth/AuthRoot.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/LoginScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/RegisterScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/VerificationScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/ForgotPasswordScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/ResetPasswordScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/LockedOfflineScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/FatalLocalDataErrorScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/auth/AuthViewModel.kt`、`android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthNavigationTest.kt`、`android/app/src/androidTest/java/com/example/account_book/ui/auth/AuthErrorDisclosureTest.kt`（均计划新增）。
- **先失败：** Compose tests 断言各状态可达、未认证找不到业务底栏/账目、按钮防重复、验证码重发状态、错误不泄露账号存在性/服务端细节、Authenticated 才有主 NavHost。
- **最小步骤：** 单向状态事件接 AuthCoordinator；输入只存在 UI state；统一安全错误文案；业务 `AccountBookApp` 作为 Authenticated 分支。
- **命令与预期：** UI tests 先因无页面/主界面泄露失败，后设备上全绿；JVM/assemble 回归通过。
- **安全/受保护：** 不在 saveable state/log 保存密码、验证码或 Token；不实现 AI/共享 UI；错误不得账号枚举。
- **完成定义：** 完整页面流、状态门、可访问标签和安全错误均受 Compose 测试保护。
- **建议提交：** `feat: add authenticated compose application gate`
- **安全停止/回滚：** 主 NavHost 可在未认证出现或敏感输入跨重建持久化时停止；反向恢复 UI 层。

### Task 17（WS-08）：Transaction 本地 CRUD 与 Outbox 原子事务

- **目标与依赖：** 替换全局 TransactionRepository，使本地实体变更和 operation 在同一 Room transaction；依赖 Task 11～12、15。
- **精确文件：** 重构 `android/app/src/main/java/com/example/account_book/data/TransactionRepository.kt`、`android/app/src/main/java/com/example/account_book/data/mapper/Mappers.kt`、`android/app/src/main/java/com/example/account_book/model/Transaction.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/TransactionDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/TransactionEntity.kt`；修改 Task 11 计划新增的 `android/app/src/main/java/com/example/account_book/data/local/dao/SyncOperationDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/SyncOperationEntity.kt`；`android/app/src/main/java/com/example/account_book/data/local/TransactionLocalDataSource.kt`、`android/app/src/main/java/com/example/account_book/sync/OutboxWriter.kt`、`android/app/src/main/java/com/example/account_book/sync/NormalizedTransactionTarget.kt`、`android/app/src/androidTest/java/com/example/account_book/data/TransactionRepositoryInstrumentedTest.kt`（均计划新增）。
- **先失败：** 测试覆盖 UUID localId/remoteId 分离、分值 Long、personal book、CREATE/UPDATE/DELETE 与 Outbox 同成功同回滚、stable monotonic sequence、已同步 DELETE 固化曾同步成功+remoteId 证据。
- **最小步骤：** repository 成为 UserSessionComponent 实例；所有写用 Room `withTransaction`；operation 保存 operationId/mutationId/expectedVersion/规范化目标/尝试状态/安全错误分类。
- **命令与预期：** instrumentation 先因 Long id/Double/非事务失败，后目标测试绿；错误注入时实体和 Outbox 均不产生半提交。
- **安全/受保护：** 不上传旧库；认证请求不得写 Outbox；不自动在 update 失败后 create；shared book 离线写拒绝。
- **完成定义：** Transaction local CRUD、事务原子性、证据字段和失败回滚全部通过。
- **建议提交：** `feat: make transaction writes outbox-atomic`
- **安全停止/回滚：** 发现实体/operation 半提交立即停止；关闭测试 DB并反向恢复本任务数据层。

### Task 18（WS-08）：Budget 本地 CRUD 与 Outbox 原子事务

- **目标与依赖：** 为 bookKey+categoryCode 预算提供相同原子离线语义；依赖 Task 17 的通用 Outbox writer。
- **精确文件：** 重构 `android/app/src/main/java/com/example/account_book/data/BudgetRepository.kt`、`android/app/src/main/java/com/example/account_book/model/Budget.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/BudgetDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/BudgetEntity.kt`；修改 Task 11 计划新增的 `android/app/src/main/java/com/example/account_book/data/local/dao/SyncOperationDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/SyncOperationEntity.kt`；`android/app/src/main/java/com/example/account_book/data/local/BudgetLocalDataSource.kt`、`android/app/src/main/java/com/example/account_book/sync/NormalizedBudgetTarget.kt`、`android/app/src/androidTest/java/com/example/account_book/data/BudgetRepositoryInstrumentedTest.kt`（均计划新增）。
- **先失败：** 测试覆盖唯一业务键、分值、expectedVersion=0 create/正版本 update、DELETE 证据、Outbox 同事务、Transaction/Budget sequence 共用且稳定。
- **最小步骤：** Budget repository 实例化；用相同 Outbox writer 和错误分类；禁止网络失败返回空预算覆盖本地状态。
- **命令与预期：** Budget instrumentation 先因 Float/全局 repo/网络空列表失败，后绿；Transaction 测试继续通过。
- **安全/受保护：** Budget 请求失败不等于完整空快照；不跨用户/Room；不实现共享写。
- **完成定义：** Budget 原子 CRUD、唯一键、证据和跨实体 sequence 均有测试。
- **建议提交：** `feat: make budget writes outbox-atomic`
- **安全停止/回滚：** 观察到失败请求删除/清空本地 Budget 即停止；反向恢复本任务文件。

### Task 19（WS-08）：实现 Outbox 合并、冻结、顺序与失败隔离

- **目标与依赖：** 精确实现未发送合并规则和“可能已发送后元数据冻结”；依赖 Task 17～18。
- **精确文件：** 修改 Task 17 计划新增的 `android/app/src/main/java/com/example/account_book/sync/OutboxWriter.kt` 以及 Task 11 计划新增的 `android/app/src/main/java/com/example/account_book/data/local/dao/SyncOperationDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/SyncOperationEntity.kt`；`android/app/src/main/java/com/example/account_book/sync/OutboxCoalescer.kt`、`android/app/src/main/java/com/example/account_book/sync/OperationAttemptState.kt`、`android/app/src/main/java/com/example/account_book/sync/RetryPolicy.kt`、`android/app/src/main/java/com/example/account_book/sync/OutboxDispatcher.kt`、`android/app/src/androidTest/java/com/example/account_book/sync/OutboxCoalescingInstrumentedTest.kt`、`android/app/src/test/java/com/example/account_book/sync/OutboxFailureIsolationTest.kt`（均计划新增）。
- **先失败：** 覆盖未发送 CREATE+UPDATE、CREATE+DELETE、连续 UPDATE、UPDATE+DELETE；一旦尝试/结果未知后 operationId/mutationId/expectedVersion/payload 冻结；同实体有序、坏实体阻塞自身而不阻塞其他实体；退避有界且有抖动。
- **最小步骤：** 所有合并在单 Room transaction；尝试前原子标记；dispatcher 按 sequence 和 entity dependency 选取可运行项；可重试错误只更新重试元数据。
- **命令与预期：** 两类 tests 先因无合并/冻结模型失败，后在故障注入和重复调度下通过。
- **安全/受保护：** 不静默丢冲突、不改写已发送 payload、不自动抬 expectedVersion、不让一个坏 operation 卡住全队列。
- **完成定义：** 正式设计 13.3/13.4 每条组合与冻结边界都有确定断言。
- **建议提交：** `feat: enforce ordered frozen outbox semantics`
- **安全停止/回滚：** 任何已发送 mutation 被改写或 operation 被无证据删除时停止；保留 DB 诊断副本但不输出内容，反向恢复算法。

### Task 20（WS-08、WS-09）：实现 Push、冲突与直接 DELETE 响应证据

- **目标与依赖：** 合并触发器为单一同步任务，安全重放 create/update/delete并持久化冲突；依赖 Task 13～14、19。
- **精确文件：** `android/app/src/main/java/com/example/account_book/sync/SyncCoordinator.kt`、`android/app/src/main/java/com/example/account_book/sync/PushEngine.kt`、`android/app/src/main/java/com/example/account_book/sync/PushResult.kt`、`android/app/src/main/java/com/example/account_book/sync/ConflictRepository.kt`、`android/app/src/test/java/com/example/account_book/sync/PushEngineMockWebServerTest.kt`、`android/app/src/androidTest/java/com/example/account_book/sync/PushConflictInstrumentedTest.kt`（均计划新增）；修改 Task 19 计划新增的 `android/app/src/main/java/com/example/account_book/sync/OutboxDispatcher.kt` 以及 Task 11 计划新增的 `android/app/src/main/java/com/example/account_book/data/local/dao/ConflictDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/entity/ConflictEntity.kt`。
- **先失败：** 覆盖登录/回前台/网络恢复/本地写合并成单任务；create/update 响应丢失安全重放；204/200 完成；DELETE 404 仅在重新认证同 user、同 Room、创建时持久化曾同步+remoteId、且 404 明确来自对应 DELETE 时完成；其他 404 不完成；409 持久冲突并停同实体后续。
- **最小步骤：** Coordinator 单用户 Mutex；PushEngine 映射稳定错误；成功在 Room transaction 更新 remoteId/version/lastMutationId并删除 operation；严格 `DeleteCompletionEvidence.DirectResponse` 类型承载来源。
- **命令与预期：** MockWebServer/instrumentation 先因旧盲目 create/无证据失败，后所有响应丢失、404 来源和隔离 case 通过。
- **安全/受保护：** 不用无身份 WorkManager 开库；不把普通 query/create/update/未知 404 当删除成功；认证成功或网络恢复不等于同步成功。
- **完成定义：** Push 互斥、幂等重放、冲突、退避和直接 DELETE 两种成功码/严格404 证据均受测。
- **建议提交：** `feat: push frozen outbox operations safely`
- **安全停止/回滚：** 出现无证据 operation 删除或跨 user DB 访问立即停止；取消 coordinator、关闭 Room、反向恢复本任务。

### Task 21（WS-08、WS-09）：实现完整 Pull、事务 merge 与快照缺失证据

- **目标与依赖：** Transaction/Budget 分别验收完整快照，按本地状态事务合并，并把完整缺失作为独立 DELETE 完成证据；依赖 Task 18～20。
- **精确文件：** `android/app/src/main/java/com/example/account_book/sync/SnapshotEnvelope.kt`、`android/app/src/main/java/com/example/account_book/sync/CompleteSnapshotValidator.kt`、`android/app/src/main/java/com/example/account_book/sync/PullEngine.kt`、`android/app/src/main/java/com/example/account_book/sync/SnapshotMerger.kt`、`android/app/src/main/java/com/example/account_book/sync/DeleteCompletionEvidence.kt`、`android/app/src/test/java/com/example/account_book/sync/CompleteSnapshotValidatorTest.kt`、`android/app/src/androidTest/java/com/example/account_book/sync/SnapshotMergeInstrumentedTest.kt`、`android/app/src/test/java/com/example/account_book/sync/PartialEntitySnapshotTest.kt`（均计划新增）；修改 Task 13 计划新增的 `android/app/src/main/java/com/example/account_book/network/BusinessApi.kt`、Task 20 计划新增的 `android/app/src/main/java/com/example/account_book/sync/SyncCoordinator.kt`、Task 11 计划新增的 `android/app/src/main/java/com/example/account_book/data/local/dao/SyncOperationDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/ConflictDao.kt`，并修改既有 `android/app/src/main/java/com/example/account_book/data/local/dao/TransactionDao.kt`、`android/app/src/main/java/com/example/account_book/data/local/dao/BudgetDao.kt`。
- **先失败：** 覆盖 HTTP 成功、body 完读、DTO 完整校验、重新认证 userId/实体类型/bookKey 范围；当前无分页时每类型一次完整成功响应，未来分页需页连续/无重复/明确终页；超时/取消/非2xx/截断/解析失败/缺页/范围不明/merge失败零缺失删除；TM-068～070 明确覆盖快照完成 pending DELETE、保留所有状态和类型部分成功。
- **最小步骤：** 先在内存完整准备某类型结果，再进当前 user Room transaction；按 SYNCED、pending CREATE/UPDATE/DELETE、CONFLICT 分支 merge，不清表重插；只有 `CompleteSnapshotEvidence` 同时含归属、曾同步+remoteId、已验收范围和确实缺失才删除占位/Outbox。
- **命令与预期：** 三类 tests 先因无 validator/旧 pull 只 upsert 失败，后通过；故障注入下 Transaction 成功可提交而 Budget 失败完全不变。
- **安全/受保护：** 完整快照证据不是 DELETE 404/204 replay；不完整快照绝不触发缺失删除；不同实体类型独立验收/事务；不跨 user/Room/book。
- **完成定义：** 设计 13.5.1/13.5.2 和 TM-068～070 的每个前提、回滚与部分成功均有自动证明。
- **建议提交：** `feat: merge only validated complete snapshots`
- **安全停止/回滚：** 任一故障 case 删除本地记录立即停止；回滚测试 DB、保留密文，反向恢复 Pull/merge 实现。

### Task 22（WS-09）：交付同步状态、失败与冲突 UI

- **目标与依赖：** 只在真实 push/pull/merge 事件后展示状态，提供持久失败/冲突查看处理入口；依赖 Task 20～21。
- **精确文件：** 修改 `android/app/src/main/java/com/example/account_book/MainActivity.kt`、`android/app/src/main/java/com/example/account_book/ProfileScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt`；`android/app/src/main/java/com/example/account_book/ui/sync/SyncUiState.kt`、`android/app/src/main/java/com/example/account_book/ui/sync/SyncStatusHost.kt`、`android/app/src/main/java/com/example/account_book/ui/sync/ConflictListScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/sync/ConflictDetailScreen.kt`、`android/app/src/main/java/com/example/account_book/ui/sync/ConflictViewModel.kt`、`android/app/src/androidTest/java/com/example/account_book/ui/sync/SyncStatusUiTest.kt`、`android/app/src/androidTest/java/com/example/account_book/ui/sync/ConflictResolutionUiTest.kt`（均计划新增）。
- **先失败：** Compose tests 覆盖正常联网无常驻“已联网”、离线/同步中/成功/部分失败/冲突、成功仅在完整事件后、状态非仅颜色、无重复 Toast/闪烁、冲突选择产生新 mutation/当前 expectedVersion。
- **最小步骤：** Coordinator 输出事件流与持久摘要；UI 消费一次性事件+稳定状态；冲突页面读取当前 user repository并发出重新应用/接受服务端/取消命令。
- **命令与预期：** UI tests 先无状态/错误成功提示失败，后设备上通过；JVM sync tests 保持绿。
- **安全/受保护：** refresh/网络恢复不发布业务成功；UI 不显示敏感 payload/其他用户冲突；不静默自动解冲突。
- **完成定义：** 五类状态、可访问表达、持久入口和冲突动作均可自动验收。
- **建议提交：** `feat: surface sync failures and conflicts`
- **安全停止/回滚：** UI 能误报成功或跨账号显示冲突时停止；清除测试用户数据并反向恢复 UI。

### Task 23（WS-10）：实现在线/离线退出、锁定和精确清除本机数据

- **目标与依赖：** 完成当前设备退出、全部设备退出、离线三选项、锁定和带未同步警告的精确删除；依赖 Task 12、15、22。
- **精确文件：** 修改既有 `android/app/src/main/java/com/example/account_book/ProfileScreen.kt`，并修改 Task 15 计划新增的 `android/app/src/main/java/com/example/account_book/auth/AuthCoordinator.kt`、Task 12 计划新增的 `android/app/src/main/java/com/example/account_book/data/local/UserDatabaseManager.kt`、Task 09 计划新增的 `android/app/src/main/java/com/example/account_book/security/CredentialStore.kt`；`android/app/src/main/java/com/example/account_book/auth/LogoutCoordinator.kt`、`android/app/src/main/java/com/example/account_book/ui/account/LogoutDialog.kt`、`android/app/src/main/java/com/example/account_book/ui/account/LocalDataDeletionDialog.kt`、`android/app/src/test/java/com/example/account_book/auth/LogoutCoordinatorTest.kt`、`android/app/src/androidTest/java/com/example/account_book/ui/account/LogoutAndDeletionUiTest.kt`、`android/app/src/androidTest/java/com/example/account_book/data/local/LocalDataDeletionInstrumentedTest.kt`（均计划新增）。
- **先失败：** 覆盖在线当前 Session 调用后本机总清、网络结果未知只宣称本机退出；全部设备仅联网成功才完成；离线锁定/仅本机退出/取消；锁定保留 token/DB/key但关闭 Room；精确删除当前 DB/WAL/SHM/Outbox/key且保留其他用户和旧库。
- **最小步骤：** LogoutCoordinator 明确远端结果与本机动作；删除前枚举并验证精确派生路径；未同步/冲突先显示不可跳过警告；所有动作最终销毁 UserSessionComponent。
- **命令与预期：** JVM/UI/instrumentation 先因当前假退出卡片失败，后通过；断网 case 不声称服务端撤销。
- **安全/受保护：** 仅本机退出不上传/删除业务；不删其他用户或 `account_book_db`；锁定不删凭据；路径不确定时拒绝删除。
- **完成定义：** 在线/离线所有分支、文案、资源关闭、精确文件结果和未同步警告均受测。
- **建议提交：** `feat: implement safe account lock and logout flows`
- **安全停止/回滚：** 路径解析涉及非当前测试用户或旧库立即停止；关闭 Room但不继续删除，反向恢复本任务。

### Task 24（WS-11）：完成 Android 分层测试、故障注入和秘密扫描

- **目标与依赖：** 汇总并补齐 JVM、MockWebServer、SQLCipher/Room instrumentation、Compose、双账号、冷启动、响应丢失、日志扫描；依赖 Task 08～23。
- **精确文件：** `android/app/src/test/java/com/example/account_book/acceptance/AndroidAuthUnitAcceptanceTest.kt`、`android/app/src/test/java/com/example/account_book/acceptance/SecretLeakRegressionTest.kt`、`android/app/src/androidTest/java/com/example/account_book/acceptance/AndroidAuthInstrumentedAcceptanceTest.kt`、`android/app/src/androidTest/java/com/example/account_book/acceptance/DualAccountIsolationTest.kt`、`android/app/src/androidTest/java/com/example/account_book/acceptance/ColdStartAndNetworkRecoveryTest.kt`、`android/scripts/check-sensitive-output.ps1`（均计划新增）。
- **先失败：** 对照 TM-001～TM-070 建覆盖索引，新增缺失 case；故障注入覆盖存储、网络、事务、进程边界；秘密扫描以受控假 secret 证明可失败，再对真实源码/测试输出通过。
- **最小步骤：** 只补测试和安全脚本，不新增产品语义；统一测试资源 cleanup rule，收集每个 TM 对应类/方法。
- **命令与预期：** `testDebugUnitTest assembleDebug connectedDebugAndroidTest` 应全部通过；注入假 secret 的自测应失败、移除 fixture 后扫描成功；无设备则本任务不能完成。
- **安全/受保护：** 临时目录/alias/DB 在 finally 清理；不输出真实 secret；不连接真实 SMTP/开发后端；不读取旧库。
- **完成定义：** Android 层所有适用 TM 有自动测试映射，双账号/两种 DELETE 证据/完整快照/冷启动均在设备通过。
- **建议提交：** `test: complete android auth layered coverage`
- **安全停止/回滚：** 清理失败先处理测试资源，不继续运行更多 suite；反向恢复本任务测试/脚本不降低产品测试。

### Task 25（WS-11）：完成后端双轮、跨端 E2E 与真机性能验收

- **目标与依赖：** 在隔离环境覆盖全部 TM-001～TM-070、真实 wire contract、多设备与真机冷启动性能；依赖 Task 04～07、24。
- **精确文件：** `backend/src/test/kotlin/com/example/app/auth/AndroidSyncEndToEndTest.kt`、`android/app/src/androidTest/java/com/example/account_book/acceptance/EndToEndDeviceTest.kt`、`android/app/src/androidTest/java/com/example/account_book/acceptance/ColdStartPerformanceTest.kt`、`docs/android-auth/evidence/final-acceptance.md`（均计划新增）；修改 `backend/src/test/kotlin/com/example/app/auth/AuthenticationAcceptanceTest.kt`、`backend/src/test/kotlin/com/example/app/TransactionApiTest.kt`、`backend/src/test/kotlin/com/example/app/BudgetApiTest.kt`。
- **先失败：** 用 E2E 驱动注册/验证/登录/CRUD/断网写/恢复同步/冲突/多设备/退出/双账号；性能测试分别标记 bootstrap、refresh、开库、首屏并检测主线程磁盘/网络 I/O；先确认缺失覆盖或超阈值会失败。
- **最小步骤：** 使用 Fake 邮件取验证码、`postgres-test`、Debug 白名单后端和测试账号；后端完整 suite 连续两轮；Android三条 Gradle 门禁；验证 `/api/health` 200、结束后 8080 无遗留监听。
- **命令与预期：** 后端 `./gradlew.bat test` 连续两次通过；Android unit/assemble/instrumentation 通过；E2E 与真机阶段测量通过正式设计阈值/记录；`git diff --check` 成功。
- **安全/受保护：** 严格 TEST_DB 校验、Fake SMTP；无真实账号/secret；普通情况下零 volume 删除。仅当已核验测试 volume 的 migration 状态不可恢复时，单独记录并执行受控重建，精确核验 project/service/volume 后只删测试 volume，随后证明 V1～V5 history。
- **完成定义：** TM-001～070 全映射且通过，后端双轮稳定、真机性能/主线程 I/O 通过、health/端口/secret 清理通过。
- **建议提交：** `test: verify android auth end to end acceptance`
- **安全停止/回滚：** 目标校验、Compose label、volume 精确名或 Fake SMTP 任一不符立即停止；关闭测试服务/设备应用，保留无 secret 证据，不删除未知资源。

### Task 26（WS-12）：更新文档、处理两个 LEGACY 门禁并执行发布范围审计

- **目标与依赖：** 把已验证事实写入文档，要求产品明确处理两个独立旧数据门禁，并证明最终 diff 只含批准范围；依赖 Task 25 全绿。
- **精确文件：** 修改 `README.md`、`docs/architecture.md`、`docs/backend-architecture.md`、`docs/android-auth/README.md`、`docs/android-auth/WORKSTREAMS.md`、`docs/android-auth/RISK_REGISTER.md`、`docs/android-auth/PROGRESS.md`、`backend/README.md` 和 Task 25 计划新增的 `docs/android-auth/evidence/final-acceptance.md`；`docs/android-auth/LEGACY_ANDROID_DATABASE_DISPOSITION.md`、`docs/android-auth/LEGACY_DEFAULT_USER_REMOVAL.md`（均计划新增）。`docs/superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md`、`docs/android-auth/DECISIONS.md`、`docs/android-auth/INVARIANTS.md`、`docs/android-auth/TEST_MATRIX.md`、`docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md` 只读。
- **先失败：** 静态审计在未记录实现/命令/两个产品决定时失败；scope 脚本对受保护 migration、Redis/AI/shared、compose.yaml、旧库访问、逐请求 session 查询、merge commit、secret 模式设零容忍。
- **最小步骤：** 只记录已经运行且有证据的行为；两个 LEGACY 文件分别给出已批准的用户处置决定、负责人和发布阻断状态，不能互相替代；更新运行/测试/故障恢复说明和最终 PROGRESS。
- **命令与预期：** `git diff --exit-code ${IMPLEMENTATION_BASE_SHA} ${FINAL_HEAD} -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql` 成功；`git log --merges ${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}` 空；`rg` 范围扫描与 secret scan 成功；完整测试引用 evidence；`git diff --check ${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}` 成功。
- **安全/受保护：** V1～V4 零变更；旧 `account_book_db` 零 open/read/upload/delete；Redis/AI/shared 实现为零；`compose.yaml` 正常零变更；无关成功 API、逐请求鉴权、正式设计/决策/不变量/矩阵/本计划零改写；无真实秘密和 merge commit。
- **完成定义：** 两个 LEGACY 决定均被明确批准且不再阻断发布，所有范围门禁为零差异/零命中，文档只陈述已验证事实。
- **建议提交：** `docs: finalize android auth implementation evidence`
- **安全停止/回滚：** 任一 LEGACY 决定未获产品批准、范围扫描命中或证据缺失则保持发布阻断，不猜测决定；反向恢复未经证实的文档陈述。

---

## 4. 最终自动范围门禁

Task 26 必须把以下命令的完整命令、退出码与摘要写入 `docs/android-auth/evidence/final-acceptance.md`；路径可用 PowerShell 数组传入，不能用宽泛删除或修改命令。

```powershell
git status --short --branch
git log --oneline --decorate ${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}
git log --merges --oneline ${IMPLEMENTATION_BASE_SHA}..${FINAL_HEAD}
git diff --check ${IMPLEMENTATION_BASE_SHA} ${FINAL_HEAD}
git diff --exit-code ${IMPLEMENTATION_BASE_SHA} ${FINAL_HEAD} -- backend/src/main/resources/db/migration/V1__Init_Schema.sql backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql
git diff --exit-code ${IMPLEMENTATION_BASE_SHA} ${FINAL_HEAD} -- compose.yaml docs/superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md docs/android-auth/DECISIONS.md docs/android-auth/INVARIANTS.md docs/android-auth/TEST_MATRIX.md docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md
```

另须以语义测试和静态扫描共同证明：

1. 旧 `account_book_db` 没有 open、read、upload、delete 调用；仅 `LegacyDatabaseDetector` 的 existence check 可命中名称。
2. 没有 Redis 客户端、AI 实现、共享成员/权限/同步代码；`bookKey` 仅保留扩展字段且第一版只接受 `personal`。
3. 普通业务请求没有 Session/Refresh/userStatus/tokenVersion 数据库查询；认证事件中的查询不属于误报。
4. 无关成功接口状态码与响应字段无差异，`/api/health` 为 200；Transaction/Budget 的变化仅为已批准 V5 原子契约。
5. 源码、资源、Gradle、测试输出、提交 diff 无真实 Token、验证码、密码、数据库凭据、Keystore material 或敏感业务 payload。
6. 最终工作区干净；本计划提交之后的实现历史无 merge commit。

## 5. 任务完成检查表

- [ ] Task 01 固定基线与受保护契约
- [ ] Task 02～07 完成后端 V5 与 Session 上限
- [ ] Task 08～12 完成 Android 安全基础和每用户 SQLCipher Room
- [ ] Task 13～16 完成网络、refresh、认证状态机与 Compose 门
- [ ] Task 17～21 完成 Repository、Outbox、Push 和完整 Pull
- [ ] Task 22～23 完成同步/冲突 UI 与账户生命周期
- [ ] Task 24～25 完成 Android 分层、跨端、真机和后端双轮验收
- [ ] Task 26 完成文档、两个 LEGACY 决定与发布范围审计

本计划共 **26** 个可独立验收任务，覆盖 **WS-01～WS-12** 和 **TM-001～TM-070**。任何任务未满足其完成定义时，不得把对应工作流标记完成，也不得进入发布。
