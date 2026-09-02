# Android 认证执行进度

本文件是追加式日志。新记录只能追加在文件末尾，不得改写历史记录。未执行测试必须记录原因；偏离设计必须先获确认并引用新的决策。

## 记录模板

### YYYY-MM-DD — 任务名称

- 日期：
- 分支：
- BASE_SHA：
- FINAL_HEAD：
- 完成工作流和任务：
- 修改文件范围：
- 执行测试及结果：
- 未执行测试及原因：
- 偏离设计之处：
- 新发现风险：
- 当前阻断：
- 下一任务：
- 是否 push/merge：
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：
- `LEGACY_DEFAULT_USER_REMOVAL`：

## 2026-07-21 — 设计文档准备

- 日期：2026-07-21
- 分支：`feature/android-auth`
- BASE_SHA：`01ea4563f146d9a2b9b517bfd1a4903910efc0a7`
- FINAL_HEAD：在本次文档提交完成后记录于 Git 历史
- 完成工作流和任务：建立 Android 认证正式设计与项目记忆结构；尚未实施任何代码工作流
- 修改文件范围：仅 `docs/android-auth/` 与正式设计文档
- 执行测试及结果：文档静态检查和 Git 范围检查将在提交前执行
- 未执行测试及原因：按任务边界不运行 Docker、数据库迁移或业务测试；本轮没有代码、配置、依赖或 migration 变更
- 偏离设计之处：无
- 新发现风险：现有 Android 原型的启动即开库、全局 Repository、Float/Double 金额和更新失败后 create 已纳入设计风险
- 当前阻断：无
- 下一任务：由用户审核设计；审核通过后单独创建正式 implementation plan
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本阶段只建立门禁
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；继续保留既有门禁

## 2026-07-21 — 幂等、Outbox 与全量 Pull 定向补充

- 日期：2026-07-21
- 分支：`feature/android-auth`
- BASE_SHA：`9c9bfd390eef53dcea57d96622ffb5a990e9c4a8`
- FINAL_HEAD：本记录所在的 amend 后文档提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：补充 WS-02、WS-08、WS-09 的幂等判定顺序、物理删除 404、实体级 Outbox 失败隔离与合并、全量快照 merge 设计；未实施代码工作流
- 修改文件范围：正式设计及 `docs/android-auth/` 七份项目记忆文档
- 执行测试及结果：文档占位、交叉引用、编号、UTF-8、尾随空白、秘密特征、提交范围和 `git diff --check` 静态检查
- 未执行测试及原因：按任务边界不运行 Docker、数据库迁移、写数据库测试或业务测试；本轮没有代码、配置、依赖或 migration 变更
- 偏离设计之处：无；保留认证、冷启动、每用户 Room、共享账本预留和五 Session 既有决策
- 新发现风险：删除响应丢失、全局 Outbox 队头阻塞、全量 pull 误删、已发送 payload 改写、跨用户 404 误恢复已纳入 R-023 至 R-028
- 当前阻断：无
- 下一任务：由用户审核 amend 后文档；审核通过后再单独决定是否创建 implementation plan
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；状态不变
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-21 — DELETE 完成证据与完整快照一致性修订

- 日期：2026-07-21
- 分支：`feature/android-auth`
- BASE_SHA：`e97ed40753e0e28eabe7d1e3ea2c867837d11815`
- FINAL_HEAD：本记录所在的 amend 后文档提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：区分直接 DELETE 响应证据与完整快照缺失证据；定义逐实体类型的完整快照验收、失败隔离和 merge 边界；未实施任何代码工作流
- 修改文件范围：正式设计及 `docs/android-auth/` 七份项目记忆文档
- 执行测试及结果：文档交叉引用、编号、占位、UTF-8、尾随空白、秘密特征、提交范围和 `git diff --check` 静态检查
- 未执行测试及原因：按任务边界不运行 Docker、数据库或业务测试；本轮没有代码、测试代码、配置、依赖或 migration 变更
- 偏离设计之处：无；修复第 10.4 与 13.5 节之间的证据类型矛盾，未放宽 userId、Room、remoteId 或曾确认同步要求
- 新发现风险：不完整快照批量误删与实体类型部分成功误当空结果已纳入 R-029、R-030
- 当前阻断：无
- 下一任务：由用户审核 amend 后文档
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；状态不变
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-24 — Task 01 双端实施基线

- 日期：2026-07-24
- 分支：`feature/android-auth`
- BASE_SHA：`8d21a92a8d7bfaeb1d2e0588e70bd955b350972d`
- FINAL_HEAD：本记录所在 Task 01 提交；执行 `git log -1 --format=%H -- docs/android-auth/evidence/implementation-baseline.md` 取得
- 完成工作流和任务：WS-01 / Task 01；冻结 Git、V1～V4、受保护文档、Android 原型、工具链、Android unit/build 与后端完整测试基线；未开始 Task 02
- 修改文件范围：仅 `docs/android-auth/evidence/implementation-baseline.md` 和本文件
- 执行测试及结果：Android `testDebugUnitTest --rerun-tasks` 为 1 tests、0 failures、0 errors、0 skipped；`assembleDebug` 成功并生成 debug APK；后端 `test --rerun-tasks` 为 137 tests、0 failures、0 errors、0 skipped；`postgres-test` 最终 healthy，残留临时 schema 为 0
- 未执行测试及原因：未运行 `connectedDebugAndroidTest`；当前无已连接 emulator/device，已记录 `Pixel_9_Pro_XL` AVD，按计划留给 Task 08/24
- 偏离设计之处：无；只记录已运行和已观察事实，没有修改代码、测试、Gradle、migration、配置、正式设计、决策、不变量、测试矩阵或实施计划
- 新发现风险：Android 编译有两个 deprecated API 警告；后端报告 Gradle 9.0 不兼容的 deprecated feature 警告；cmdline-tools 未配置。三者不阻断当前 Gradle 8.13 / Task 01 基线
- 当前阻断：无；`postgres-dev` 在检查时已预先运行，但本 Task 未启动、连接或读取它
- 下一任务：Task 02 尚未开始；必须由后续独立任务按实施计划重新执行开始门禁
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 只记录旧 `account_book_db` 源码事实，未打开、读取、上传或删除旧库
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-24 — Task 02 V5 migration 失败契约

- 日期：2026-07-24
- 分支：`feature/android-auth`
- BASE_SHA：`79a7ad572dc54dfb9f62c44db106e20ad26bde02`
- FINAL_HEAD：本记录所在 Task 02 提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：WS-02 / Task 02；建立 V5 空库、V4 历史回填、确定性 UUID、业务唯一约束、无效历史 Budget 原子失败和 V1～V4 checksum 契约；未开始 Task 03
- 修改文件范围：新增 `backend/src/test/kotlin/com/example/app/migration/AndroidSyncV5MigrationTest.kt`，扩展 `backend/src/test/kotlin/com/example/app/migration/FlywaySchemaTestSupport.kt`，并追加本文件
- 执行测试及结果：`.\gradlew.bat test --tests "com.example.app.migration.AndroidSyncV5MigrationTest" --rerun-tasks --console=plain` 为 5 tests、5 failures、0 errors、0 skipped；预期红灯分别证明当前最高 migration 仍为 V4、V5 列不存在、无效历史 Budget 尚不会使 V5 失败；安全校验通过且 `auth_migration_%` 随机 schema 残留为 0
- 未执行测试及原因：Task 02 只建立预期红灯契约，按批准计划不运行完整后端回归；Task 03 实现 V5 后再运行绿色 migration 与 schema validation
- 偏离设计之处：无；测试只使用 `postgres-test`/`TEST_DB_*`，没有读取 `.env`、使用 `DB_*`、执行 clean/repair 或操作 volume
- 新发现风险：Kotlin daemon 首次编译会话失效后由 Gradle 自动回退到进程内编译，测试仍正常执行并产生预期功能红灯；不影响数据库安全结论
- 当前阻断：无；红灯原因仅为 Task 03 尚未实现的 V5 功能
- 下一任务：Task 03，实现 V5 Schema、历史回填与持久化模型
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-27 — Task 05/06 并发幂等创建补强

- 日期：2026-07-27
- 分支：`feature/android-auth`
- BASE_SHA：`97948d94676b4a0273ab13f56d480b04e6811470`
- FINAL_HEAD：本记录所在独立修复提交；完整 SHA 以 Git 历史为准
- 完成范围：只补强 Transaction 与 Budget 首次创建的数据库串行化，不修改顺序请求契约、migration、正式设计或实施计划，也未开始 Task 08
- 红灯证据：双闩锁同时放行时，Transaction 同内容实际为 `[201,500]`、不同内容为 `[201,500]`；Budget 同内容为 `[200,500]`、不同内容为 `[200,500]`，四项均稳定暴露不存在目标行时唯一约束竞态
- 锁策略：新增单一职责 `BusinessMutationLockRepository`，使用 PostgreSQL 两整数 transaction advisory lock；第一整数为固定独立命名空间 `TXNC=1415073347` 或 `BUDG=1112884295`，第二整数分别为 `userId + bookKey + clientTransactionId` 或 `userId + bookKey + categoryCode` 的分隔 `hashtext`；两整数锁域与 Session 的单 bigint 用户锁域不重叠，锁在首次存在性查询前取得并随事务释放
- 业务并发验证：`BusinessMutationConcurrencyIntegrationTest` 连续 20 轮、每轮 4 tests，共 80/80，0 failures/errors/skipped；每轮使用独立随机 schema，测试内用户及关联认证/业务聚合归零，schema 在 finally 删除，public 聚合零增长
- 限流复核：`PostgresAuthRateLimiterTest.concurrent bucket increments cannot exceed threshold` 与 `AuthRateLimitCleanupIntegrationTest.concurrent cleanup transactions skip locked rows without duplicate counts or deadlock` 分别连续 20/20 通过；每轮有 120 秒进程硬超时、独立随机 schema 删除和 public rate-limit 聚合零增长
- 原瞬时失败信息：Task 07 验收时精确失败为 `AuthRateLimitCleanupIntegrationTest.concurrent cleanup transactions skip locked rows without duplicate counts or deadlock`，断言 expected 250、actual 262；原始 XML/report 已被后续 Gradle 运行覆盖，无法恢复原文件，只能依据当时命令输出及已提交 PROGRESS 记录报告；本轮未复现，也未修改限流实现
- 回归与完整验收：Task 04～07 定向回归 42/42，隔离 schema 内十项聚合归零；完整后端测试在两个独立随机 schema 中连续两轮均为 159 tests、0 failures、0 errors、0 skipped，两个 schema 均删除且 public 十一项聚合不变
- 迁移与数据库门禁：V1～V5 文件与 SHA-256 零变化；V1～V5 各一条成功记录、失败记录 0；临时 schema 残留 0；`postgres-test` 最终 healthy
- 当前阻断：无；`git diff --check` 通过
- 下一任务：按本轮边界停止；Task 08 未开始
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本修复未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-26 — Task 07 每用户最多五个有效设备 Session

- 日期：2026-07-26
- 分支：`feature/android-auth`
- BASE_SHA：`11e9bf16e1aa29d7c3d6d15e8dc1318ecd7d8372`
- FINAL_HEAD：本记录所在 Task 07 提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：WS-03 / Task 07；Session 创建统一进入同一事务，在 PostgreSQL 用户级 advisory lock 与有效 Session 行锁下执行同 device 替换和超过五台设备时的稳定淘汰；排序固定为 lastUsedAt、createdAt、id
- 修改文件范围：Session model/repository/service、改密重建锁序、计划指定的登录/撤销/Refresh 并发测试、新增 `AuthSessionLimitIntegrationTest`、授权扩展的 `PasswordFlowApiTest` 测试清理和本追加式进度记录
- 撤销语义：同 device 替换和上限淘汰均写入非空 `SessionRevokeReason.LOGOUT`；旧 ACTIVE Refresh Token 立即转为 REVOKED 并返回 401，新 Session 可正常刷新；旧 Access Token 仍按原有 15 分钟无状态语义工作
- 测试隔离处置：只读归因 `2026-07-24 19:42:00～19:43:00 +08:00` 窗口内恰好 5 个 AuthTestData 随机用户、8 个 Session（Password 6、Login 2）、8 个 Refresh Token、8 个 Challenge，且无业务依赖；单事务精确删除 8/8/8/5 条对应记录
- 执行测试及结果：PasswordFlow 连续两轮均 5/5 且十项聚合零增量；Session 上限连续 20 轮共 60/60，每轮有效 Session 恰好 5、无超时/死锁且聚合零增量；Task 07 定向回归 21/21；完整 auth suite 62/62；最终连续两轮完整后端测试均为 155 tests、0 failures、0 errors、0 skipped
- 测试过程说明：最终双轮验收前，一次完整测试的既有 `AuthRateLimitCleanupIntegrationTest` 并发计数出现 250/262 瞬时失败；该范围外测试独立重跑通过，随后从头连续执行的两轮完整测试均通过，未修改该测试或 rate-limit 实现
- 迁移与静态门禁：V1～V5 文件相对 Task 03 HEAD 零变化，V1～V5 各一条成功记录、失败记录 0、临时 migration schema 0；普通业务和 JWT/security 路径未出现 Session、Refresh、userStatus 或 tokenVersion 数据库查询
- 当前阻断：无；`postgres-test` 最终 healthy，`git diff --check` 通过
- 下一任务：按本轮边界停止；Task 08 未开始
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-24 — Task 06 Budget V5 幂等、版本与删除契约

- 日期：2026-07-24
- 分支：`feature/android-auth`
- BASE_SHA：Task 05 提交；完整 SHA 以 Git 历史为准
- FINAL_HEAD：本记录所在 Task 06 提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：WS-02 / Task 06；Budget 以当前 userId、`personal` bookKey 和 categoryCode 唯一定位，实现新建 `expectedVersion=0`、mutation-first 幂等、版本冲突、可访问分类校验和带版本的物理删除
- 修改文件范围：Budget Controller/Service/DTO/model/repository、`CanonicalBudgetState`、Budget API 测试、ownership 测试 V5 适配和本追加式进度记录
- 执行测试及结果：Budget 5、ownership 4、Transaction 回归 5，共 14 tests、0 failures、0 errors、0 skipped；同一定向套件连续两轮通过，运行前后 users、用户分类、bills、budgets、sessions 聚合计数完全不变
- 未执行测试及原因：完整后端双轮测试和 Session 并发重复测试按 Task 07 后统一门禁执行；未运行 Android 或 Task 08
- 偏离设计之处：无；缺失 expectedVersion 被拒绝，同 mutation 不同内容返回 `IDEMPOTENCY_CONFLICT`，版本不符返回 `VERSION_CONFLICT`，跨用户和不存在统一 404，成功删除保持 200 与 `Budget deleted`
- 新发现风险：无；Budget 响应不再暴露旧 category 名称字段，金额继续使用精确十进制
- 当前阻断：无；`postgres-test` 最终 healthy
- 下一任务：Task 07 每用户最多五个有效设备 Session
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-24 — Task 05 Transaction V5 幂等、版本与删除契约

- 日期：2026-07-24
- 分支：`feature/android-auth`
- BASE_SHA：`b9155f623b00586f4b5fdcf57c3140eba430ea6b`
- FINAL_HEAD：本记录所在 Task 05 提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：WS-02 / Task 05；Transaction create/update/delete/list/detail 升级为 personal bookKey、clientTransactionId 创建幂等、mutation-first 更新、强制 expectedVersion 和物理删除契约
- 修改文件范围：Transaction Controller/Service/DTO/model/repository、DeleteMutationRequest、CanonicalTransactionState、TransactionApiTest、ownership 测试适配和本追加式进度记录
- 执行测试及结果：Transaction 5、ownership 4、GlobalException 4、Category 3，共 16 tests、0 failures、0 errors、0 skipped；定向测试前后 users、用户分类、bills、budgets、sessions 聚合计数增量均为 0
- 未执行测试及原因：完整后端双轮测试按 Task 07 后统一门禁执行；未运行 Android、Task 06 或 Task 07 测试
- 偏离设计之处：无；首次创建 201、同内容重放 200、不同内容 `IDEMPOTENCY_CONFLICT`，相同 mutation 先比较内容，版本冲突稳定，DELETE 成功 204 且二次请求仍为 404
- 新发现风险：测试数据库包含早期遗留 Bill，不能用全表 count 证明单请求幂等；测试已改为按当前 userId/bookKey/clientTransactionId 精确计数，不删除或掩盖未知历史数据
- 当前阻断：无
- 下一任务：Task 06 Budget V5 契约
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-24 — Task 04 当前用户 Category 查询契约

- 日期：2026-07-24
- 分支：`feature/android-auth`
- BASE_SHA：`4839f7534782cf06e77fed0850385553623a8e7b`
- FINAL_HEAD：本记录所在 Task 04 提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：WS-02 / Task 04；新增认证只读 `GET /api/categories`，仅返回系统分类与当前用户分类的 code/name/type/icon，并按 code 稳定排序
- 修改文件范围：Category Controller/Service/Response、CategoryRepository、SecurityConfig、CategoryApiTest 和本追加式进度记录
- 执行测试及结果：Category 3、ownership 4、SecurityConfig 3，共 10 tests、0 failures、0 errors、0 skipped；目标测试前后 users、用户分类、bills、budgets、sessions 聚合计数增量均为 0
- 未执行测试及原因：完整后端双轮测试按 Task 07 后统一门禁执行；未运行 Android 或 Task 05～07 测试
- 偏离设计之处：无；未返回数据库 ID/owner，未增加 Category 写 API、共享账本或逐请求 Session 查询
- 新发现风险：未映射 Category POST 原先会被通用异常处理成 500；已在允许的 SecurityConfig 范围明确拒绝所有非 GET Category 请求并返回 403
- 当前阻断：无
- 下一任务：Task 05 Transaction V5 契约
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变

## 2026-07-24 — Task 03 V5 Schema、历史回填与持久化模型

- 日期：2026-07-24
- 分支：`feature/android-auth`
- BASE_SHA：Task 03 原始工作从 `f93672415d2d035ece5de416f57d544208a064a2` 开始；独立测试隔离修复后提交基线为 `d5302dd06b594254a4f7703124b7ceb47a66c349`
- FINAL_HEAD：本记录所在 Task 03 提交；完整 SHA 以 Git 历史为准
- 完成工作流和任务：WS-02 / Task 03；新增 V5 Android 同步持久化契约、固定系统 category code、personal bookKey、历史 Bill/Budget 确定性合成 UUID、version/last mutation、唯一与正版本约束，并同步 JPA 模型和仓库；未开始 Task 04
- 修改文件范围：Task 03 计划内 V5 migration、五个 model、三个 repository、`AndroidSyncV5MigrationTest`，用户授权的一行 `AuthenticationMigrationTest` V4 target 修复，以及本追加式进度记录
- 执行测试及结果：`AuthenticationMigrationTest` 11/11、`AndroidSyncV5MigrationTest` 5/5、JPA schema validation 1/1、Transaction/Budget/ownership 受影响回归 7/7；后端完整 `test --rerun-tasks` 为 142 tests、0 failures、0 errors、0 skipped
- 未执行测试及原因：未运行 Android、Docker 以外服务、真实 SMTP 或 Task 04～07 测试；均不属于 Task 03
- 偏离设计之处：无；历史 UUID 只由固定表类型命名域和历史主键派生，不使用敏感字段或新增 PostgreSQL extension；不可映射历史 Budget 继续使 V5 原子失败
- 新发现风险：`BusinessOwnershipIsolationTest` 曾遗留 15 条随机 Budget fixture；已由独立提交增加事务回滚，并在严格 10 条 `isolated-%`、5 条 `delete-%`、其他 0 的只读归因后用单事务精确删除
- 当前阻断：无；V1～V5 各一条成功记录、失败记录 0、随机 migration schema 残留 0，`postgres-test` 最终 healthy
- 下一任务：按本轮边界停止；Task 04 尚未开始
- 是否 push/merge：不 push、不 merge
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：发布前未完成；本 Task 未修改 Android
- `LEGACY_DEFAULT_USER_REMOVAL`：发布前未完成；状态不变
## 2026-07-31 — Task 08 Android 依赖、测试与设备基线

- 开始 HEAD：`d43831d48c351cfe16fb070a555c579ad916e4eb`；分支 `feature/android-auth`；开始时工作区干净。
- 固定依赖：SQLCipher Android 4.17.0 AAR、AndroidX SQLite 2.6.2；Room 保持 2.6.1。未升级 Kotlin、AGP、Gradle、Retrofit、OkHttp 或其他核心版本，未加入旧 `android-database-sqlcipher`。
- 官方证据：v4.17.0 Release/Tag 对应 `ae57a61`，GitHub 显示 GPG key `2F87304808D40CEC` 的 verified signature；Maven Central AAR SHA-256 与本地解析文件一致。
- factory 语义：4.17.0 `SupportOpenHelperFactory`/`SupportHelper`/`SQLiteOpenHelper` 持有同一传入 `byte[]` 引用且延迟开库；关闭重开仍需该数组。Task 11 必须使用专用副本，并只在最终关闭且不再重开后清零 factory 持有数组。
- 依赖红灯：加入依赖前 JVM 测试缺 coroutines-test/MockWebServer，instrumentation 编译缺 SQLCipher/Room testing/navigation testing；加入批准依赖后转绿。
- 解析结果：SQLCipher 唯一为 4.17.0 AAR；SQLite、sqlite-android、sqlite-framework 最终均为 2.6.2；Room 2.6.1 请求的 SQLite 2.4.0 被固定的 2.6.2 统一解析。
- 设备：`emulator-5554` 为 `device`；`Pixel_9_Pro_XL(AVD)` / `sdk_gphone64_x86_64`，API 35，ABI x86_64。
- 验收：JVM 1/1；`assembleDebug` 成功并生成 18,524,425 字节 APK；真实 instrumentation 2/2。SQLCipher native 加载、加密头、DAO、关闭重开、错误密钥、截断密文保留、Logcat marker 扫描和测试资源清理均通过。
- 完整证据：`docs/android-auth/evidence/task-08-android-dependency-and-sqlcipher-baseline.md`。
- 范围：未修改业务 UI、认证状态机、Repository、backend、migration、Docker、数据库或后端文档；Task 09 未开始；不 push、不 merge。

## 2026-07-31 — Task 09 用途隔离 Keystore、原子凭据与 deviceId

- 开始 HEAD：`1147fbf1a01625d25be25148601899d1c4c2861a`；分支 `feature/android-auth`；开始时工作区干净，`emulator-5554` 为 `device`（API 35、x86_64）。
- 用途隔离：Refresh、数据库密钥、install/device identity 和待验证邮箱预留分别使用独立 alias、固定 AAD、purpose 与 cipher type；测试 alias 统一为 `account_book_test_` 前缀。生产 Keystore 为不可导出 AES-256-GCM、随机化加密，每次 IV 由 Android Keystore/Cipher 生成。
- 密文与错误：新增严格版本化 `ABES` 二进制封装；拒绝错误用途/type、未知版本、超长、截断、尾随垃圾和篡改。异常只暴露固定分类，不包含 Token、密钥、明文、alias 或完整路径。
- 原子存储：no-backup 同文件系统唯一临时文件、完整写入、flush、文件 fsync、`Os.rename` 原子替换、父目录 fsync、finally 清理；发布前失败保留旧密文，替换后结果不确定返回 `PUBLISH_UNCERTAIN`。
- 凭据语义：Refresh Token 与 userId 归属原子保存/轮换/精确清除，返回 defensive copy；Access Token 没有持久化入口。后续 Task 14 只能在保存成功后发布 Access，保存失败或状态不确定必须重新登录，不回退旧 Token。
- deviceId：`SecureRandom` 生成安装级 UUID v4，组件重建后稳定，精确删除测试存储后重新生成；不使用 Android ID、硬件 ID、广告 ID 或可迁移标识。
- 红灯：生产实现缺失时 security JVM tests 在 `compileDebugUnitTestKotlin` 因五个计划组件缺少符号而失败；实现后完整 JVM 15/15。
- 验收：`assembleDebug` 成功；Task 08 SQLCipher 4.17.0、SQLite 2.6.2、Room 2.6.1 不变。真实 Task 09 instrumentation 定向 1/1；完整 instrumentation 连续两轮均 3/3，第二轮在创建资源前证明上轮 alias、密文与临时文件零残留。
- 安全扫描：Logcat 未发现受控 Refresh、数据库密钥、待验证邮箱、deviceId 或完整测试路径；未使用 EncryptedSharedPreferences、SharedPreferences 明文、BuildConfig secret 或 Android ID。
- 完整证据：`docs/android-auth/evidence/task-09-atomic-credential-storage.md`。
- 范围：未修改 backend、migration、Docker、业务 UI、Room Schema、网络认证、Task 08 证据或旧数据库；Task 10 未开始；不 push、不 merge。

## 2026-07-31 — Task 10 备份、网络与日志安全收紧

- 开始 HEAD：`9d0455dfecdedb1e78b13cd196171bb47edc259b`；分支 `feature/android-auth`；开始时工作区干净，Task 08/09 为祖先，`emulator-5554` 为 `device`（API 35、x86_64）。
- 红灯：生产修改前 Task 10 策略测试 7/7 失败，确定性证明 Manifest 允许备份/明文、两套规则无排除、Retrofit BODY logging、18 处不安全异常日志、生产 NoopTarget 门禁和专用 SQLCipher Logcat 契约缺失。
- 备份：正式 Manifest 固定 `allowBackup=false`；legacy 规则 9 个私有 domain 全排除，Android 12+ Cloud/D2D 各 9 个 domain 全排除。merged Manifest 与最终 Debug/Release APK 编译 XML 自动验证通过。
- 网络：主配置与 Release 全局 cleartext=false；Debug 只精确放行 `10.0.2.2`、`localhost`、`127.0.0.1`、`::1` 的本地联调。ApprovedOriginPolicy 只接受 HTTPS 或上述 Debug origin；Release 未配置批准 HTTPS 时安全失败，不虚构域名或回退 HTTP。
- 日志：生产 Application 在其他初始化前安装 SQLCipher `NoopTarget`，删除 HTTP BODY/HEADERS logger；类型受限 logger 只输出固定分类与内部随机 UUID。
- 范围扩展日志修复：按追加授权精确替换 BudgetRepository 3、TransactionRepository 9、MainViewModel 6，共 18 处；除 imports 与日志表达式外未改变 API/DAO、catch、异常语义、返回/UI state、协程、重试或接口。完整源码扫描及 canary 注入测试通过。
- 验收：Task 10 定向 JVM 13/13；完整 JVM 28/28；Debug/Release Manifest processing 与 assemble 均成功。完整 instrumentation 连续两轮均 4/4，第二轮创建资源前证明上轮 alias、密文和临时文件零残留；错误密钥、损坏密文和开库失败均保留密文且 Logcat 无受控秘密、业务值、文件名或完整路径。
- 固定版本：SQLCipher Android 4.17.0、AndroidX SQLite 2.6.2、Room 2.6.1；Task 09 密文/原子发布与 Access Token 不持久化语义不变。
- 完整证据：`docs/android-auth/evidence/task-10-android-backup-network-logging-hardening.md`。
- 范围：backend、V1～V5、Docker、数据库、Redis、AI、共享账本、后端文档与旧 `account_book_db` 零修改；Task 11 未开始；不 push、不 merge。

## 2026-08-02 — Task 11A Debug 身份隔离与安全维护入口

- 开始 HEAD：`d058e82c0244b8383b4761b156631d6796ce47ba`；分支 `feature/android-auth-cutover`；恢复时仅有 8 个批准范围内未暂存文件、staged 为 0、无 upstream。
- 身份隔离：Debug 为 `com.example.account_book.cutover`、标签 `Account Book Cutover`；Release 保持 `com.example.account_book` 与正式名称 `account_book`；test 为 `com.example.account_book.cutover.test` 且只目标 Cutover；namespace 保持 `com.example.account_book`。
- 入口切断：红灯精确证明旧 `AppDatabase.getDatabase`、两个 Repository 初始化与 `AccountBookApp` 从 `onCreate` 可达；转绿后 `MainActivity` 只渲染无副作用静态维护页，旧业务 composable 仅为不可达编译遗留。
- 无安装门禁：入口测试 1/1、Manifest 安全测试 6/6、完整 JVM 30/30；Debug、Release 与 test APK 均构建成功，实际 Manifest/APK 身份解析通过。
- 设备：`emulator-5554` 为 `device`，`Pixel_9_Pro_XL` / `sdk_gphone64_x86_64`，API 35、ABI x86_64；只安装 Cutover Debug 与 test APK，test 安装明确使用 `-r -t`，Release 未安装。
- 设备验收：Cutover 前台 Activity、维护页定向 1/1、哨兵定向初始与最终各 1/1、完整 instrumentation 6/6；维护页无底部导航、业务入口、数据库打开或业务网络，Cutover 进程日志禁止模式命中 0。
- 哨兵：SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`；完整套件前后零变化，WAL/SHM/journal 均为 0；主文件保留给 Task 11～18，其余测试资源清理断言全绿。
- Stable：任务外预先安装；Task 11A 仅执行批准的只读 metadata 查询。安装前后摘要 SHA-256 均为 `f1b0bce08104e7cfea0a55b22d74978cd5313a3f5b6f07a7c70831ba7c17556d`；Stable Git HEAD/引用保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 完整证据：`docs/android-auth/evidence/task-11a-debug-identity-and-maintenance-entry.md`。
- 范围：未定义新 Room schema、未接认证/业务 API、未读取或迁移旧数据；未安装 Release，未写 Stable，未操作 backend、Docker、PostgreSQL、Redis 或 SMTP；Task 11 未开始；不 push、不 merge、不 amend。

## 2026-08-02 — Task 11 新每用户加密 Room Schema

- 开始 HEAD：`49a8255c7cc69dbd9332a9aa7eb7abfd3d8b3279`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Task 11A evidence 提交与 HEAD 一致。
- 红灯：只新增 JVM schema 合同测试后为 4 tests、4 failures，失败仅因批准的 `data.user` 六表定义与导出 schema 不存在；最小实现后定向 4/4、完整 JVM 34/34。
- Schema：新增 version 1、`exportSchema=true` 的 `UserDatabase`，固定 books/categories/transactions/budgets/sync_operations/conflicts 六表；所有业务/Outbox/Conflict 行携带 bookKey，Transaction UUID localId 与 nullable remoteId 分离，Budget 使用复合键，三个金额列均为 Long/SQLite INTEGER。
- 完整性：Category code 为主键并保留 active/lastSeen；Transaction、Budget、Outbox 的 Category 引用及 Conflict 的 operation/bookKey 关联均使用非级联复合外键；Outbox sequence 为 AUTOINCREMENT 且 operationId 唯一，保存幂等、尝试、错误和 DELETE 证据。
- Room 导出：`android/app/schemas/com.example.account_book.data.user.UserDatabase/1.json` 包含 6 entities，identity hash `4868a77867917a122c9fced943721210`，SHA-256 `cbbf61a1d07f60f8fb34318bd5c9c64f3483272997dfa5df3e2bc02609315ab6`；Debug/Release 重复生成字节级一致。
- 固定依赖：SQLCipher Android 4.17.0、AndroidX SQLite 2.6.2、Room 2.6.1；测试使用 SecureRandom 二进制 ByteArray 密钥和最终关闭后清零的 factory 专用副本，无 String passphrase、destructive fallback 或生产开库入口。
- 设备验收：`emulator-5554`（API 35、x86_64）；Task 11 定向 instrumentation 1/1，最终完整 Cutover instrumentation 7/7。正确密钥重开、加密文件头、错误密钥/损坏密文不覆盖、DAO/约束/sequence、日志安全与测试资源前后归零均通过。
- 安全启动：最终 Cutover 冷启动为 COLD，前台 Activity 属于 Cutover；维护页继续零旧/新数据库、零认证/业务网络、零业务入口，目标进程 23 行 Logcat 的禁止模式命中 0。
- 哨兵：SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`；Task 11 前后零变化，WAL/SHM/journal 均为 0，主文件继续保留。
- Stable：metadata 摘要前后均为 `f1b0bce08104e7cfea0a55b22d74978cd5313a3f5b6f07a7c70831ba7c17556d`；Git HEAD/引用保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 完整证据：`docs/android-auth/evidence/task-11-per-user-room-schema.md`。
- 范围：未修改旧持久化源码、认证、网络、backend、Flyway、Docker、PostgreSQL、Redis、SMTP、AI 或共享业务；未安装 Release，未 push、merge、rebase、reset 或 amend；Task 12 未开始。

## 2026-08-12 — Task 11 Category 用户级目录独立复核修复

- 修复基线：`3421972b5a669658f692c99d2a00b3a699f2d6d1`；独立提交消息 `fix: keep category catalog user scoped`，不 amend 原 Task 11。
- 复核结论：Category 是当前已认证用户独立 SQLCipher Room 中的用户级目录，不属于 book；移除 Category 的 `bookKey`、Book 外键和冗余 `(code, bookKey)` 唯一索引，`code` 继续作为用户数据库内唯一主键。
- 引用合同：Transaction、Budget、SyncOperation 的 `bookKey` 与 Book 外键不变，Category 外键改为单列 `categoryCode → categories.code` 且保持 `NO ACTION`；Budget `(bookKey, categoryCode)` 主键、Transaction 身份/金额、Outbox 字段及 Book shared reservations 均不变。
- DAO/语义：CategoryDao 只提供按 code、完整目录和 active 目录查询，不按 book 查询、不物理清理 inactive、不暴露生产删除方法；instrumentation 用受控 raw SQL 分别证明 Transaction/Budget/Outbox 任一引用均阻止删除。
- TDD：红灯定向 JVM 6 tests、3 failures，只指向复核问题；修复后定向 6/6、完整 JVM 36/36。
- Schema：仍为 version 1、6 表，不新增 1→2 migration；identity hash `916fdd90fdf6306ed4e1581514c15919`，JSON SHA-256 `0a8c647da9eeb8bf6453766afebe68cafea94eb3cabbffdb97325d25aea5140b`，构建前后可重复。
- 验收：Debug/Release/Test 构建成功；实际包身份与 label/target 不变。Task 11 schema instrumentation 1/1，完整 Cutover instrumentation 7/7；personal 与 synthetic shared book 的三类业务/Outbox 行可同时引用同一 Category code，但未实现共享业务、成员、权限、UI 或网络。
- 安全启动：Cutover 冷启动 COLD、前台组件正确，维护页仍零数据库、零业务网络、零业务入口；目标 PID 21 行日志的数据库/网络/秘密/原始异常命中均为 0。
- 哨兵：SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`、sidecars 0，任务前后零变化；其余测试 DB/sidecar/包装材料/临时文件/alias 归零。
- Stable：metadata 同口径前后 SHA-256 均为 `fda6070dfa6b4104607dad666ca5ce8d3edf94d0aa04e3660fb587a5633db862`；Git HEAD/引用均保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净，未对 Stable 包执行任何写操作。
- 范围：只修改复核批准的 10 个文件；未修改 Gradle、Manifest、资源、网络、认证、旧数据库、backend 或 Flyway；未安装 Release，未操作 Docker/PostgreSQL/Redis/SMTP，未 push/merge/rebase/reset/amend；Task 12 未开始。

## 2026-08-12 — Task 12 单活用户数据库管理与旧运行时入口退役

- 开始 HEAD：`00c1aa915caddd6d6a16c7f76418cfd2c7b24f27`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Task 11 evidence 最新提交等于 HEAD。
- 文件与密钥：规范小写 UUID 经安装 identity 作为 HMAC key 安全派生 opaque 文件名；每用户独立 `SecureRandom` 32-byte `ByteArray` SQLCipher key 与版本化 owner/purpose-bound 包装记录。原始 userId/邮箱/用户名不进入路径、alias 或日志，无裸 hash 或 String passphrase。
- 单活生命周期：Mutex 串行 open/close/switch/destroy；同用户重入复用 handle；A→B 固定撤销 A、关库、清零 factory passphrase、清引用后才开 B。B 失败保持空状态；40 并发切换最大 active session 为 1，stale handle/DAO fail closed。
- 初始化与退役：首次成功开库幂等只种一个 `personal` / `PERSONAL` / `CNY` / `LOCAL_ONLY` Book，不种 shared/sample/default Category。删除旧 `AppDatabase` builder、`MIGRATION_1_2` 和 destructive fallback；`LegacyDatabaseDetector` 只报告 `account_book_db` 主文件存在性。
- TDD：红灯在计划生产类型不存在时按预期编译失败；最终定向 JVM 10/10、完整 JVM 46/46。Debug、Release、test APK 构建全部成功；schema version 1、identity hash `916fdd90fdf6306ed4e1581514c15919` 与 JSON SHA-256 `0a8c647da9eeb8bf6453766afebe68cafea94eb3cabbffdb97325d25aea5140b` 不变。
- 设备：`emulator-5554` 为 `device`，`sdk_gphone64_x86_64`，API 35、ABI x86_64。Debug/test 实际身份分别为 `com.example.account_book.cutover` 与 `com.example.account_book.cutover.test`，test target 为 Cutover；Release 保持 `com.example.account_book`。只安装 Debug 和 test，test 明确使用 `-r -t`，Release 未安装。
- 设备验收：Task 12 定向 instrumentation 4/4；最终完整 Cutover instrumentation 连续两轮 11/11。真实 SQLCipher/Keystore 证明 encrypted header、重开持久、personal 不重复、A→B 单活、key/包装独立，以及错误 alias/AAD、缺失/损坏包装、owner/purpose mismatch、错误 key、损坏 DB 全部 fail closed 并保留输入 SHA。
- 安全启动：最终 Cutover 冷启动为 COLD、前台组件精确；维护页仍零数据库打开、零认证/业务网络、零业务入口。目标 PID 23 行 Logcat 的数据库、网络、秘密、原始异常与业务模式命中均为 0。
- 哨兵与清理：SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`、WAL/SHM/journal 0/0/0，任务前后零变化；除哨兵外，测试 DB、sidecar、包装记录、临时文件、test alias 与 Task 12 no-backup 目录全部归零。
- Stable：只读 metadata 同口径前后 SHA-256 均为 `41d1612e350d7bd9f5a5fbb6283003e21dab5f79647fa49c5c2adae0566f622f`；Git 分支 `feature/android-auth`，HEAD/引用均保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净，未启动或写入 Stable 包。
- 完整证据：`docs/android-auth/evidence/task-12-user-database-manager.md`。
- 范围：未修改 Gradle、Manifest、资源、MainActivity、UserDatabase schema、认证、网络、backend 或 Flyway；未操作 Docker/PostgreSQL/Redis/SMTP，未 push/merge/rebase/reset/amend；Task 13 未开始。

## 2026-08-12 — Task 13 受控认证与业务 API 客户端

- 开始 HEAD：`50606d6eb5969e3f7770ea4a591a31dbe4de049f`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Stable Git 与 Task 12 哨兵门禁通过。
- 三客户端：public-auth 只承载 6 个公开 Auth；authorized 同时承载 4 个 Protected Auth 和 9 个 Business V5；refresh 只承载 refresh。三者实例独立、关闭 redirect/连接重试、timeout 有限、无 HTTP logger；refresh 无 Authenticator，Task 14 single-flight 未实现。
- 安全边界：调用方预置 Authorization、缺失/非法 Access Token、非精确 scheme/host/effective port 均在发网前失败。Release 默认 allowlist 为空并 fail closed；测试 `.invalid` origin 只作为显式测试参数，未进入 production 默认值、BuildConfig、Manifest 或资源。Debug 只保留四个 8080 loopback origin。
- 真实契约：11 个认证端点的方法、固定路径、状态码、请求/响应字段全部对齐后端。BusinessApi 覆盖 5 Transaction、3 Budget、1 Category；Category 仅四个真实字段。金额只以 Long cents 暴露，严格普通十进制 wire 转换不舍入并拒绝指数、负数、溢出、字符串、NaN/Infinity。
- 错误处理：16 KiB 有界读取；400/401/403/404/409/429/5xx 受控分类；status mismatch、缺失/类型/重复/未知字段、空/截断/超限 body 均 fail closed；204 不解析，5xx 不暴露服务端细节，Retry-After 只接受非负十进制整数。
- 唯一范围扩展：`ManifestSecurityPolicyTest.kt` 经用户明确授权，只把旧“Release 接受任意 HTTPS”断言强化为默认 fail closed 与显式测试 allowlist 精确匹配；Manifest、备份、包身份、Debug 网络等既有安全断言未删除、跳过、弱化或改名规避。
- TDD：生产类型缺失时 20 个 Task 13 测试与 6 个 Manifest 安全测试在编译门禁按预期失败；实现后定向 26/26，完整 JVM 66/66。Debug、Release、test APK 构建成功；实际身份分别为 `com.example.account_book.cutover`、`com.example.account_book`、`com.example.account_book.cutover.test`，test target 为 Cutover。
- 设备：`emulator-5554`（`sdk_gphone64_x86_64`、API 35、ABI x86_64）；只安装 Cutover Debug 与 `-r -t` test APK，Release 未安装。完整 instrumentation 连续两轮均 11/11；冷启动前台精确为 Cutover MainActivity，维护页 0 clickable/0 业务入口，零数据库、零业务网络、零旧 DAO/Repository 初始化，目标进程敏感日志命中 0。
- 冻结：哨兵 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`、sidecar 0/0/0 前后零变化；其余测试资源归零。Stable metadata 前后 SHA-256 均为 `d95cdb1bc50f98a8258b3952d55d95eb2021245cd44ded08a9048e905a0ef939`，Stable HEAD/ref 保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 完整证据：`docs/android-auth/evidence/task-13-controlled-api-clients.md`。未修改 Gradle、Manifest、资源、Application、MainActivity、旧网络文件、后端、Flyway、V1～V5 或 Room schema；未连接真实服务，未操作 Docker/PostgreSQL/Redis/SMTP；未 push/merge/rebase/reset/amend；Task 14 未开始。

## 2026-08-21 — Task 14 Refresh single-flight 与认证恢复

- 开始 HEAD：`ed6d0549be0413cc6c4bb46b90ddb2009cca93d2`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Task 13 evidence 为祖先，Stable Git 与旧库哨兵门禁通过。
- 原子快照：`TokenCoordinator` 单锁发布 canonical userId、Access Token 与单调 generation 的不可变快照；authorized 初始请求以同一快照构造 Authorization 和脱敏请求 tag，tag 不保存 Token/sessionId，固定 `toString()` 不泄漏内部身份或凭据。
- 凭据轮换：`CredentialStore` 严格验证 canonical owner，以常量时间比较旧 Refresh Token 后 compare-and-rotate；owner-scoped invalidation 保留另一用户凭据。Refresh credential 支持显式销毁与字节清零；Access Token 只在内存。
- 恢复语义：A→B 的延迟 401 为零 refresh/零 replay且绝不使用 B Token；同用户新 generation 最多 replay 一次；同 generation 才加入 userId+generation single-flight。新 Refresh 持久化成功并复核身份后才发布 Access；401、响应丢失、无效响应和不确定保存要求重新登录，429 不 replay且保留仍匹配 owner 的旧 Refresh。
- 三客户端：继续恰好 public-auth、authorized、refresh 三个 OkHttpClient；public/refresh 为 `Authenticator.NONE`，唯一 `BusinessAuthenticator` 只属于 authorized。三者禁 redirect，构造与正常维护入口均不联网。
- TDD 与并发：生产类型缺失时三组计划测试按预期编译红灯；最终 Task 14 定向 17/17，Task 13 回归 20/20。50 并发 401 恰好一次 refresh、每业务请求最多两次发送，连同 waiter cancellation 连续 20/20 轮通过。
- 完整验收：完整 JVM 83/83；Debug/Release/test 构建成功。实际身份依次为 Cutover、Stable、Cutover test，test 只目标 Cutover；Release 仅构建未安装。设备 `emulator-5554`（API 35、x86_64）完整 instrumentation 11/11。
- 安全启动：Cutover 冷启动前台组件精确，维护页 0 clickable/0 业务入口；instrumentation 证明零数据库打开、零 refresh/业务网络，最终目标进程 26 行日志禁止模式命中 0。新认证恢复组件未接入正常入口。
- 冻结：哨兵 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`、sidecar 0/0/0 前后零变化；其余测试资源归零。Stable metadata 前后 SHA-256 均为 `f1b0bce08104e7cfea0a55b22d74978cd5313a3f5b6f07a7c70831ba7c17556d`，Stable HEAD/ref 保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 完整证据：`docs/android-auth/evidence/task-14-refresh-recovery.md`。未修改 Gradle、Manifest、资源、MainActivity、Room schema、后端或计划文档；未连接真实服务/SMTP，未操作 Docker/PostgreSQL/Redis；未 push/merge/rebase/reset/amend；Task 15 未开始。

## 2026-08-21 — Task 14 同用户新凭据并发保护修复

- 修复基线：`31f6995cecc6a07e083402f22a05702951aae938`；只修复 Task 14 失败清理在同用户重新登录时可能删除较新 Refresh Token 的竞态。
- 条件清理：生产恢复路径只在 canonical owner 与本失败流程持有的 expected Refresh Token 同时匹配时删除，Token 使用常量时间比较；未安全读取具体 Token 时不删除，429 保留匹配凭据。
- 发布竞态：轮换成功而 AccessSession 发布失败时只条件删除该流程刚写入的新 Token；同用户或其他用户后来写入的 Token 均保留。compare-and-rotate 不确定时只尝试本流程新/旧 Token，不执行 owner-only 删除。
- 确定性证明：同用户新 Token 在旧失败清理前写入、在轮换后/AccessSession 发布前写入的两种场景均保留；owner + Token 精确匹配时旧凭据删除。A→B、429、每请求最多一次 replay 与 50 并发 single-flight 回归通过；50 并发独立 20/20 轮全绿。
- 验收：Task 14 定向 17/17、完整 JVM 86/86；Debug/Release/test 构建成功；`emulator-5554` 完整 Cutover instrumentation 11/11。维护入口前台精确、0 clickable/0 业务入口、零数据库/零业务网络、禁止日志模式命中 0。
- 冻结：哨兵 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805`、sidecar 0/0/0 不变，其他数据库测试资源为 0；Stable metadata 前后 SHA-256 均为 `fda6070dfa6b4104607dad666ca5ce8d3edf94d0aa04e3660fb587a5633db862`，Stable Git HEAD/ref/status 不变。
- 范围：两个生产 Kotlin、两个 JVM 测试、Task 14 evidence 与 `PROGRESS.md`；未修改设计/实施计划、Gradle、Manifest、资源、Room schema、后端或外部服务；Task 15 未开始。

## 2026-08-24 — Task 15 认证状态机与安全用户数据库门禁

- 开始 HEAD：`88001240d1bf569c647065a644ad8e13cf4184ff`；分支 `feature/android-auth-cutover`；工作区干净、无 upstream，Stable Git 与跨 Task 哨兵门禁通过。
- 七状态：`SignedOut`、`Registering`、`AwaitingEmailVerification`、`RestoringSession`、`LockedOffline`、`Authenticated`、`FatalLocalDataError`；单一 Mutex 串行转换并拒绝 stale/非法事件。
- 冷启动：无凭据为 SignedOut 且零网络/零数据库；离线或暂时不可用为 LockedOffline 且不开 Room。严格发现的 credential owner 通过共享 Task 14 Refresh 核心完成轮换与响应核对后，状态机再次核对 owner/attempt，才打开唯一用户库并发布 AccessSession。
- A→B：先阻止 A 新引用/停 scope、撤销 handle、关 A 库、清 factory passphrase/组件引用，再认证并开 B；任何时刻最多一个 handle，stale component/handle fail closed。Authenticated 仅显示“账本组件准备中”，没有旧 NavHost、Category、CRUD、Outbox 或同步。
- 范围扩展：仅按用户明确授权修改 `BusinessAuthenticator.kt`、`ApiClientFactory.kt`、`CredentialStore.kt`，分别用于共享安全恢复核心、把同一能力交给 AppContainer、严格读取当前可销毁 credential；仍恰好三个 OkHttpClient、一个 RefreshApi、一个 CredentialStore，未复制 Refresh 校验/轮换/条件清理。
- 测试：Task 15 JVM 14/14；Task 14 三组回归 20/20，50 并发 single-flight 保持通过；完整 JVM 100/100。Debug/Release/test 构建成功，Release 未安装。
- 设备：`emulator-5554`（`sdk_gphone64_x86_64`、API 35、x86_64）；只安装 Cutover Debug 与 `-r -t` test。Task 15 定向 instrumentation 2/2，完整 Cutover instrumentation 13/13；正常维护入口 COLD、前台精确、零用户数据库、零网络收发、零业务入口，敏感日志禁止模式命中 0。
- 冻结：哨兵 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`、sidecar 0/0/0 前后不变；其余 Task 15 测试 DB/包装/alias 归零。Stable metadata 前后相同，Git HEAD/ref 保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 完整证据：`docs/android-auth/evidence/task-15-auth-state-database-gate.md`。未修改设计/实施计划、Gradle、Manifest、资源、Room schema 或后端；未连接真实服务/SMTP，未操作 Docker/PostgreSQL/Redis；未 push/merge/rebase/reset/amend；Task 16 未开始。

## 2026-08-24 — Task 16 Cutover 认证 UI

- 开始 HEAD：`886f2eec3a6b013c6f24339c45ed632c31e18027`；分支 `feature/android-auth-cutover`；工作区干净、无 upstream，Stable Git 与跨 Task 哨兵门禁通过。
- 认证入口：SignedOut 提供登录、注册、邮箱验证/重发、忘记/重置密码；另有 LockedOffline、本地安全错误、Authenticated preparing 和在线/离线退出。MainActivity 只渲染 AuthStateRoot，未恢复旧 NavHost、Repository、用户数据库直连或业务 UI。
- 安全接线：UI 复用既有 public-auth/authorized client、CredentialStore 和 Task 15 串行状态机；登录/验证响应严格核对身份后才进入数据库门禁。在线 logout 仅在服务端 204 后关闭组件并清凭据；离线退出明确保留服务端 Session 与未同步本地数据，不删除用户数据库。
- 敏感状态：密码/验证码只使用 `remember`，配置重建后清空；不进入 Saveable/SavedState/Bundle/日志/异常/evidence。单一提交锁抑制重复请求，固定错误文案不枚举账号或显示服务端内部信息。
- 授权范围：除计划文件外，用户预先授权 `AppContainer.kt`、`AuthCoordinator.kt`；全量回归发现旧维护页测试语义冲突后，用户另行明确授权只更新 `CutoverMaintenanceEntryInstrumentedTest.kt`。该测试继续验证精确包身份、零用户数据库、零自动网络、日志安全和业务入口不可达。
- 验收：两组 Task 16 Compose instrumentation 合计 6/6，更新的 SignedOut 入口测试 1/1，完整 Cutover instrumentation 19/19；完整 JVM 100/100。Debug/Release/test APK 构建成功，Release 未安装。
- 设备与冻结：`emulator-5554`（`sdk_gphone64_x86_64`、API 35、x86_64）冷启动 COLD 且前台组件精确；登录入口零用户数据库、零自动认证/业务网络，实际 PID 27 行日志禁止模式命中 0。哨兵 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`、sidecar 0/0/0 不变；其余测试资源归零。Stable HEAD/ref 保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 完整证据：`docs/android-auth/evidence/task-16-auth-ui.md`。未修改设计/实施计划、Gradle、Manifest、Room schema 或后端；未连接真实服务/SMTP，未操作 Docker/PostgreSQL/Redis；未 push/merge/rebase/reset/amend；Task 17 未开始。

## 2026-08-25 — Task 17 Transaction 本地 CRUD 与原子 Outbox

- 开始 HEAD：`6871e5fc33da7916cebdc110899e016ac66d84c7`；分支 `feature/android-auth-cutover`；工作区干净、无 upstream，Stable Git 与跨 Task 哨兵门禁通过。
- 金额与身份：`MoneyCents` 只以 Long cents 保存严格普通十进制，拒绝零、负数、空白、指数、舍入、超过两位小数和溢出；localId、clientTransactionId、operationId、mutationId 职责分离，remoteId 仅为可空远端身份。
- 原子写入：CREATE/UPDATE/DELETE 在单一 Room transaction 中同时处理实体与 Outbox；双向故障注入均整体回滚。sequence 全库 AUTOINCREMENT 不复用，规范化 target 固定版本/顺序/长度前缀，UPDATE 不降级 CREATE。
- 删除语义：未尝试的本地 CREATE→DELETE 合并为零实体/零 operation；已尝试 CREATE 保留 DELETE，已同步 DELETE 固化精确 remoteId、version 与 confirmed-synced 证据，不猜测远端身份。
- 用户边界：Repository 由当前 `UserSessionComponent` 持有，每次操作前后验证组件和 handle；A→B 后 stale component/Repository/DAO fail closed。只允许 `personal`，shared book 写入拒绝；不接旧 Repository、不双写旧库、不联网。
- TDD 与验收：MoneyCents 定向 3/3，Repository instrumentation 5/5；完整 JVM 103/103，完整 Cutover instrumentation 24/24。Debug/Release/test 构建成功，Release 未安装；正常认证入口保持零用户数据库、零 Category/业务请求，Authenticated 仍只显示 preparing。
- 冻结：哨兵 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`、sidecar 0/0/0 不变；其余测试 DB/包装/alias 归零。Stable HEAD/ref 保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净，package metadata 不变。
- 完整证据：`docs/android-auth/evidence/task-17-transaction-outbox.md`。未修改设计/实施计划、Gradle、Manifest、资源、Room schema、认证 UI、网络客户端或后端；未连接真实服务/SMTP，未操作 Docker/PostgreSQL/Redis；未 push/merge/rebase/reset/amend；Task 18 未开始。

## 2026-08-25 — Task 18 personal 业务最终 Cutover

- 开始 HEAD：`877fe439f20b650d2a1595935a0f2ae09c3b90e4`；Budget/Transaction 共享原子 Outbox 与全库 sequence，Category 完整验证后整批缓存。
- Authenticated personal UI 只使用当前用户组件的实例 Repository；Long cents、UUID localId、inactive/无缓存门禁和待同步文案生效，AI/共享/添加账本/Push/Pull 隐藏。
- 删除计划 15 个旧持久化、model、Mapper、global Repository 和 Retrofit 源；无桥接、双写、destructive fallback 或旧业务入口。
- 定向 JVM 5/5、完整 JVM 108/108；Task 18 instrumentation 5/5，完整 instrumentation 双轮 29/29；三个 APK 构建通过，Release 未安装。
- 哨兵最终 SHA/40 bytes/mtime/sidecar 零变化，随后按计划受控删除；测试资源归零。Stable HEAD/ref/status 和包 metadata 不变。
- 终局删除后误执行了一次额外完整 instrumentation：测试初始化在 Cutover 沙箱重建相同 SHA、40-byte 哨兵但产生新 mtime；29 项中 23 项通过，6 个失败均为固定 `1785651825805` mtime 门禁，未发现生产路径读取、打开或改写旧数据库。未修改测试基线或伪造时间。
- 再次精确核对 Cutover 包、UID 数据目录与 Stable 隔离后，按批准流程删除误重建哨兵及显式 sidecar；最终 Cutover 数据库、sidecar及其他测试资源为零。终局后不再运行 instrumentation；Task 19 必须先调整已退役跨 Task 哨兵的测试生命周期。
- 完整证据：`docs/android-auth/evidence/task-18-business-cutover.md`。未实现远端同步/冲突解决，未操作后端或外部基础设施；Task 19 未开始。

## 2026-08-26 — Task 19 Outbox 合并、冻结、顺序与失败隔离

- 开始 HEAD：`22691eeee18e1d1616c41d3bf308133cb5ea1f19`；分支 `feature/android-auth-cutover`；工作区干净、无 upstream，Stable Git 与 Task 18 哨兵退役门禁通过。
- 合并：正式 `OutboxCoalescer` 统一 Transaction/Budget 未尝试操作；CREATE+UPDATE、连续 UPDATE 保留最早身份与版本，CREATE+DELETE 原子折叠，UPDATE+DELETE 使用新 mutationId 转 DELETE。attempted CREATE/UPDATE 内容冻结，后续 DELETE 使用新 sequence。
- 调度：Room transaction 中按同实体 sequence 选择并在尝试前原子标记 `MAY_HAVE_BEEN_SENT`；20 并发重复领取只有一个成功。retry 只更新计数、到期时间和安全分类；整数千分比随机源提供有界指数退避/抖动，无固定 sleep。
- 隔离：冲突/永久失败只阻塞同一实体；其他 Transaction/Budget 继续。A/B、stale component/repository/dispatcher fail closed；未实现网络 Push/Pull、自动 expectedVersion 提升、静默冲突解决或无证据 operation 删除。
- TDD 与验收：Task 19 JVM 3/3、完整 JVM 111/111；新合并/冻结 instrumentation 4/4，加强回归与哨兵生命周期定向 12/12；完整 Cutover instrumentation 连续两轮均 33/33。Debug/Release/test 构建成功，Release 未安装。
- Schema：Room version 1 和导出 JSON SHA-256 `0a8c647da9eeb8bf6453766afebe68cafea94eb3cabbffdb97325d25aea5140b` 不变，Transaction/Budget 共用 AUTOINCREMENT sequence。
- 哨兵退役：正常启动和完整测试不再创建 `account_book_db`；Detector 单测只在 Cutover 沙箱 try/finally 临时创建、验证并删除 marker。两轮前后数据库、sidecar、临时 marker、包装材料、临时文件和 test alias 均归零。
- Stable：包 metadata 不变；Git 分支 `feature/android-auth`，HEAD/ref 均保持 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。未连接真实服务或操作外部基础设施。
- 完整证据：`docs/android-auth/evidence/task-19-ordered-frozen-outbox.md`。未 push/merge/amend；Task 20 未开始。

## 2026-08-27 — Task 22 同步状态、失败与冲突 UI

- 开始 HEAD：`4b73d95adc95b4ce1da8fed9d9646394fceef8c1`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Stable Git 固定门禁通过。
- 真实状态来源：`Syncing`、`Success`、`PartialFailure`、`Failed`和 `Conflict` 只由 Task 20 Push、Task 21 Pull 及当前用户加密 Room 中的持久失败/冲突产生；`Offline` 只来自经验证的网络能力。Token 恢复成功、登录成功或普通联网不会伪造业务同步成功。一次性完成事件不 replay，成功状态短暂显示后回到 Idle。
- 触发与隔离：认证完成、回前台、网络恢复和本地写入只请求现有 single-flight `SyncCoordinator`。退出、锁定、A→B 切换或组件撤销会清除旧内存状态并拒绝迟到事件/响应；未新增客户端、认证实现、持久化或全局事件框架。
- 冲突解决：只在用户明确点击后，Transaction 使用现有单项 GET，Budget 完整读取并验证全列表。离线、404、401、非 2xx、解析/字段/重复身份错误及 stale 用户/组件/数据库/generation 全部保留原冲突、业务记录和 Outbox。保留本地会使用刚验证的 server version 创建新 operationId/mutationId；采用服务器版本不产生 Outbox；两者均在单一 Room transaction 内变更。同一冲突并发操作只有一个成功，新 mutation 再次 409 会形成新冲突而不自动循环。
- UI：正常 Idle 不显示常驻“已联网”；离线保留个人账本本地操作并显示待同步语义。持久失败和当前用户冲突可在页面重建后重新读取；状态有文本/可访问语义，不只依赖颜色，不显示 Token、userId、完整 payload、数据库路径或原始响应/异常。
- 验收：Task 22 状态 JVM 6/6，Compose UI 4/4，冲突解决 9/9，Task 20/21 Room 回归 15/15；完整 JVM 125/125。Debug、Release、test APK 构建成功，Release 未安装。唯一一轮完整 instrumentation 共 60 项：59 项通过，新增的“新 mutation 再次 409”用例因测试夹具使用不可发送的占位 normalized payload 被现有冻结校验拒绝；更正为真实规范化 payload 后该用例 1/1、完整冲突类 9/9 和同步 Compose 类 4/4 定向通过，未机械重跑其他已通过项。
- 冻结与清理：Cutover `databases` 目录无测试 DB、sidecar 或已退役 `account_book_db` marker，冲突测试前后均证明 Task 测试 alias 为零。Stable 包 metadata 前后一致，Stable Git HEAD/ref 保持 `d84fcb673aad75e2dee31aeda13bf140eb653711`且工作区干净。未连接真实后端/SMTP，未修改 Room schema、后端或同步协议。
- Task 25 待办证据：验证 Budget DELETE 响应丢失及后续 404/快照缺失情况下不会永久滞留 Outbox。本轮未实现该待办，Task 23 未开始。

## 2026-08-28 — Task 24 Android 分层验收、故障注入与秘密扫描

- 开始 HEAD：`a8727ae9b7210b8b76edd9a17612fba476cf1e2f`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Stable Git 固定门禁通过。
- 覆盖索引：TM-001～TM-070 共 70 条全部逐项映射。47 条由既有 Android 测试完整覆盖，8 条由本轮新增组合测试强化，15 条主要留给 Task 25；共有 26 条仍包含真实跨端、Fake SMTP、postgres-test、正式 E2E 或真机性能余项。
- 新增组合证明：无凭据冷启动零 Refresh/零数据库；离线凭据保持 LockedOffline，组件重建并恢复联网后只有 matching owner 的成功 Refresh 才打开一个对应加密数据库；错误 owner 不开库、不覆盖凭据。A→B 切换后数据库、Repository、Outbox、冲突和同步 UI 状态联合隔离，stale 引用 fail closed。
- 故障注入：既有 Fake、MockWebServer、原子文件和加密 Room 回归覆盖超时/连接/截断、401/429/409/5xx、Refresh/Push 响应丢失、Pull 部分成功、Room 回滚、CredentialStore 发布/损坏、SQLCipher 错误密钥/损坏库、迟到响应与组件重建；全部通过。
- 验收：新增 JVM 4/4、新增 instrumentation 5/5；完整 JVM 137/137；Debug/Release/test APK 构建成功；完整 Cutover instrumentation 69/69，无跳过、无失败。Release 只构建未安装。
- 秘密扫描：受控 fixture 存在时非零退出且只报告类别/规则/脱敏位置，删除后真实源码与测试报告扫描退出 0；Cutover Debug COLD 启动后采集当前 PID 的 4,686-byte Logcat，最终扫描退出 0。未读取真实 `.env`，未扫描无关缓存或系统目录。
- 清理与冻结：Cutover `account_book_db`、测试数据库、sidecar、测试包装目录、fixture 和 test alias 均归零；正常启动未创建用户数据库。Stable metadata SHA-256 为 `fda6070dfa6b4104607dad666ca5ce8d3edf94d0aa04e3660fb587a5633db862`，与既有冻结证据一致；Stable 分支 `feature/android-auth`、HEAD/ref `d84fcb673aad75e2dee31aeda13bf140eb653711`、工作区干净。
- 范围：没有修改生产代码、产品行为、Room schema、同步协议、后端、设计或计划；未连接真实后端/SMTP，未操作 Docker/PostgreSQL/Redis。Task 25 保留“验证Budget DELETE响应丢失后的最终收敛，不允许Outbox永久滞留。”，本轮未开始 Task 25。

## 2026-08-31 — Task 25 跨端 E2E、双设备与真机性能验收

- 开始 HEAD：`626d6dbcf3892271cc105ca4c2de5eac7815585f`；分支 `feature/android-auth-cutover`；Stable Git 固定为 `feature/android-auth` / `d84fcb673aad75e2dee31aeda13bf140eb653711`。
- 数据库与 migration：只使用 healthy `postgres-test`、`TEST_DB_*` 和随机临时 schema；V1～V5 各一条成功记录。V1～V4 Git blob 在 Stable、Cutover implementation base、Task 25 base 与当前 HEAD 一致；只修正 migration 保护测试的 CRLF checkout 基线，V1～V5 文件零修改，临时 schema 最终为 0。
- 身份与设备：Android userId 统一为后端 Long ID 的 canonical ASCII 十进制字符串；Session/device/mutation/operation UUID 语义不变。模拟器 Debug origin 为 `10.0.2.2`，真机 Debug origin 为 `127.0.0.1` 配合显式 ADB reverse；Release 策略不变。
- Budget DELETE：真实后端完成 DELETE 但首个响应丢失后，冻结 operation 使用相同 mutation/version 重试取得严格对应 404 并最终清除 Outbox；不接受其他方法、category、用户、组件、数据库、generation 或不完整快照证据。
- 异步准备修复：真机 StrictMode 红灯定位到认证 UI 初始化的 Device Identity 主线程文件读取。`MainActivity` 先渲染安全准备页，`AppContainer` 在 IO 准备 Device Identity、CredentialStore 与 UserDatabaseManager，成功后才启动既有 bootstrap；失败固定 fail closed。模拟器和真机应用栈主线程 I/O 均为 0，真机单列 1 次华为系统资源读取。
- 后端：完整测试连续两轮均为 162 tests、0 failures/errors、1 个按 `TASK25_DEVICE_E2E` 条件跳过；随后显式 Device harness 为 1/1、无跳过，覆盖 Fake 邮件、真实认证/Refresh、双设备冲突与 Session、业务 CRUD、同步恢复、退出和精确本地数据删除。
- Android：完整 JVM 140/140；Debug/Release/test APK 构建成功，Release 未安装；最终完整模拟器 instrumentation 为 87 tests、0 failures/errors、6 个真实 E2E 参数门禁跳过，均由显式 Device harness 覆盖。
- 真机：TGR-W10、API 31、arm64-v8a；真实冷启动个人账本首屏 `TotalTime 578 ms`、`WaitTime 581 ms`。受控分段无 ANR、无限等待、重复 Refresh/开库或应用主线程 I/O；没有新增产品毫秒阈值。
- 清理与冻结：Fake 邮件、后端、8080、ADB reverse、随机 schema、测试 DB/sidecar、包装材料、临时文件、fixture 和 test alias 全部归零；秘密扫描负向退出 7、真实范围退出 0。Stable 包稳定 metadata、Git HEAD/ref/status 不变，未访问 Stable 数据目录。
- 完整证据：`docs/android-auth/evidence/final-acceptance.md`。Task 26 未开始；未 push、merge 或 amend。

## 2026-08-31 — Task 26 最终文档同步与发布范围审计

- 开始 HEAD：`c277925e6b73559fc736fd9576c53f2380e17db9`；分支 `feature/android-auth-cutover`；开始时工作区干净、无 upstream，Stable HEAD/ref 为 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- Task 11A～12：Debug/Stable 包身份隔离、新每用户 Room schema、Category 用户级目录、单活 SQLCipher 数据库管理与旧运行时入口退役均已实现；旧 `account_book_db` 只允许存在性检查。
- Task 13～16：三客户端与 V5 API、Refresh single-flight/条件凭据轮换、认证状态机/数据库门，以及登录、注册、验证、重发、忘记/重置密码 Compose 流程均已实现。
- Task 17～21：Transaction/Budget/Category personal UI、本地原子 Outbox、合并与冻结、顺序/失败隔离、安全 Push 和逐实体类型完整 Pull 均已实现。
- Task 22～23：真实同步事件驱动的状态/失败/冲突 UI，以及当前设备退出、全部设备退出、离线锁定/本机退出和当前账号本机数据清除均已实现；正常 Idle 不显示常驻联网或同步横幅。
- Task 24～25：TM-001～TM-070 分层覆盖、后端双轮、Fake 邮件、双设备跨端 E2E、Budget DELETE 收敛、真机冷启动/主线程 I/O 和秘密扫描均已完成；显式 Device harness 为 1/1、无跳过。
- Task 26：仅同步 README、架构、后端、项目记忆、工作流、风险、测试矩阵、进度和最终 evidence，并新增两个 Legacy 门禁文件；没有修改业务代码、测试行为、Room schema、Flyway migration、Gradle、Manifest 或资源。
- 未重复完整 E2E：本任务为纯文档，引用基线提交中的 `docs/android-auth/evidence/final-acceptance.md`；只执行文档编码、占位符、秘密、受保护范围、提交历史和 `git diff --check` 门禁。
- 未完成功能：Redis、正式 AI、共享账本成员/权限/API/同步、WorkManager 后台同步、快速账号切换、多币种、生产部署与完整生产 API/运维文档。
- `LEGACY_ANDROID_DATABASE_DISPOSITION`：未解决并阻断公开发布；旧库继续隔离保留，不读取、不迁移、不覆盖、不静默删除，等待产品明确迁移、导出或删除方案。
- `LEGACY_DEFAULT_USER_REMOVAL`：未解决并阻断公开发布；Task 26 不删除或修改 LEGACY `default_user`，等待独立后端设计、测试、migration/数据处置验收。
- 下一步：暂停并等待最终复审和安全整合指令；不得自行合入 `feature/android-auth`。
- 未 push、merge、rebase、reset 或 amend。

## 2026-08-31 — 终局审计 P2/P3 修复

- 基线 HEAD：`7a8a2a0d62fc29e6f2980325ad5e99b1b29d58fd`；P2 代码提交：`1733c60c99bcaa040fa564269d860eb9bee5c782`。
- Token 门禁：`requireValidRawToken` 成为登录、邮箱验证、Refresh 与 `AccessSession.create` 共用的唯一响应 Token 校验入口；非法 Access/Refresh 在凭据保存、认证完成和数据库打开前 fail closed，且不泄漏原值。
- 同步补跑：`SyncCoordinator` 使用单调 LOCAL_WRITE epoch；运行中写入由同一 single-flight 串行补跑覆盖，多个写入合并，补跑期间新增写入继续保留，最终 quiet cycle 前不完成等待者或发布 Success；offline、close、revoke 不立即错误补跑。
- 红灯与绿灯：修复前 `AccessSessionTokenValidationTest` 接受非法 Token，`SyncUiStateTest.localWritesAfterPushAreCoveredBySerializedQuietCycleBeforeSuccess` 超时；修复后定向 JVM、Authenticator 回归及模拟器认证 instrumentation 5/5 通过。完整 Android JVM 为 145 tests、0 failures/errors/skipped；完整模拟器 instrumentation XML 为 89 tests、0 failures/errors、6 个显式 E2E 条件跳过。
- 完整验收：后端 `--rerun-tasks` 两轮均为 162 tests、0 failures/errors、1 个设计条件跳过；随后 `TASK25_DEVICE_E2E=true` 显式 harness 为 1/1、0 skipped，覆盖模拟器、TGR-W10 真机、Fake 邮件、双设备冲突/Session 与冷启动/StrictMode。Debug、Release、test APK 均构建成功，Release 未安装。
- P3 追踪：删除三项不存在的旧测试类映射，TM-010/021/042/043 改为最终树中真实类和方法。TM-042 仅有后端失败持久状态及状态机合法性直接证明，Android `503 -> awaitEmailVerification` 分支明确保留为非阻断追踪缺口，不再误报完成。
- 机器证据：`docs/android-auth/evidence/reports/backend-round-2.json` 与 `device-e2e.json` 保存执行 SHA、命令、UTC 时间、exit code、汇总、testcase 状态及原始 JUnit XML SHA-256；不保存系统输出正文或秘密。
- 冻结：Room schema version 1、V1～V5 migration、后端生产代码和 Stable 均零变化。`LEGACY_ANDROID_DATABASE_DISPOSITION` 与 `LEGACY_DEFAULT_USER_REMOVAL` 仍未解决并阻断公开发布。
- 未 push、merge、rebase 或 amend；不得自行快进 `feature/android-auth`。

## 2026-09-02 — Android 产品界面与认证体验修复 Task 01～09

- 固定实施基线：`099130d205101e558ec04bcee28687d95009880b`，权威设计 `46fed692f0e3311c5cfd8eb3f5e0a6d5026f143a`；Task 01 基线后连续完成 Task 02～09。
- 产品结果：登录、注册和找回密码采用字段级错误；找回密码合并为单页，严格验证码、新密码、确认密码及 202/429 单调倒计时；业务根恢复首页、账目、预算、我的四页且只连接当前用户的新数据栈。
- 同步展示：正常在线和正常 Outbox 排队保持安静，离线只显示统一横幅；真实失败与冲突可处理，`SYNCED` 不显示状态，`PENDING_DELETE` 不作为正常可编辑条目。
- Task 09 补强：用户授权扩展五个既有认证体验测试文件，新增 7 项 JVM 与 7 项 instrumentation 方法；定向 JVM 14/14，定向 instrumentation 在模拟器和真机各 14/14。两次中间红灯均为测试对滚动可见性和既有注册 5xx 安全文案的预期不精确，修正测试断言后转绿；没有发现或修改生产缺陷。
- 最终 Android：完整 JVM 173/173；完整 instrumentation 在 Pixel_9_Pro_XL（API 35、x86_64）与 TGR-W10（API 31、arm64-v8a）各 109 项，均 0 failures/errors、6 skipped。skipped 均为显式后端条件门禁，随后真实 `Task25DeviceBackendHarnessTest` 1/1、0 skipped、38.003 秒通过。
- harness 覆盖真实 Fake 邮件认证、密码重置、旧密码失效、新密码登录、双设备业务与同步流程；用户授权将旧冷启动标题断言从“个人账本”精确改为当前正式首屏“首页”，没有修改其他后端测试逻辑。
- 清理与冻结：`postgres-test` healthy，临时 schema 0，V1～V5 各一条成功记录且失败记录 0；两台设备 ADB reverse、测试数据库和 no-backup 测试文件均为 0，8080 无监听；敏感输出扫描通过。
- 受保护范围：Room schema、V1～V5 migration、后端生产代码、Gradle、Manifest、依赖、资源和 `compose.yaml` 零变化；实施增量无 merge commit。两个 Legacy 发布门禁继续开放，不代表允许公开发布。
- Task 09 提交为本记录所在提交；未 push、merge、rebase 或 amend 既有提交。
