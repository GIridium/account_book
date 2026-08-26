# Task 19 — Outbox 合并、冻结、顺序与失败隔离证据

日期：2026-08-26
基线：`22691eeee18e1d1616c41d3bf308133cb5ea1f19`
分支：`feature/android-auth-cutover`

## 实现与边界

- 原计划 `data/local` 的 SyncOperation DAO/Entity 已按批准映射到 `data/user`；现有 `SyncAttemptState.NEVER_ATTEMPTED/MAY_HAVE_BEEN_SENT` 保持唯一权威模型，没有新增重复状态类型。
- `OutboxCoalescer` 是唯一正式合并决策点，Transaction/Budget 的 LocalDataSource 不再各自复制判断。CREATE+UPDATE 与连续 UPDATE 保留最早 operationId、sequence、mutationId、expectedVersion，只替换最终规范化 target；未尝试 CREATE+DELETE 原子删除实体与 CREATE operation；未尝试 UPDATE+DELETE 保留最早 operationId/sequence/expectedVersion、使用新 mutationId 转为 DELETE。
- CREATE/UPDATE 一旦为 `MAY_HAVE_BEEN_SENT`，原 operationType、target、身份、bookKey、远端证据和幂等字段不再由生产合并路径改写；后续 DELETE 使用更大 sequence 的新 operation。失败路径只通过 DAO 窄更新修改 retryCount、nextAttemptAt、安全错误分类或 terminal status。
- `OutboxDispatcher` 在当前用户 Room transaction 中按实体头部和全库 sequence 选择候选，发送尝试前原子冻结；PENDING in-flight 不重复领取，retry 到期后才重试。冲突/永久失败只阻塞同一实体，其他 Transaction/Budget 继续；stale component/handle fail closed。
- RetryPolicy 使用注入的整数千分比随机源、时钟输入和有界指数退避/抖动，无固定 sleep、Float/Double 或真实网络。Task 19 不实现 Push/Pull、冲突解决、业务 UI 或“同步成功”。

## TDD、测试与构建

- 红灯：`OutboxFailureIsolationTest` 因缺少 RetryPolicy/OutboxDispatcher 编译失败；`OutboxCoalescingInstrumentedTest` 因同一正式组件缺失编译失败。
- Task 19 JVM 3/3；完整 JVM 111/111。新 Outbox 合并/冻结/20 并发重复调度 instrumentation 4/4；加强的 Transaction/Budget 与退役哨兵生命周期定向回归 12/12。
- 覆盖 CREATE+UPDATE、CREATE+DELETE、连续 UPDATE、UPDATE+DELETE、attempted CREATE/UPDATE 冻结、DELETE 排序、retry 到期边界、有界抖动、blocked/permanent 同实体隔离、其他实体继续、事务故障回滚、A/B 与 stale dispatcher/repository fail closed。
- Debug、Release、test APK 均构建成功；Release 只构建未安装。实际身份为 Debug `com.example.account_book.cutover`、Release `com.example.account_book`、test `com.example.account_book.cutover.test`，instrumentation target 精确为 Cutover。
- `emulator-5554`（`sdk_gphone64_x86_64`、API 35、x86_64）完整 Cutover instrumentation 连续两轮均 33/33；正常认证入口测试继续证明零自动业务网络和安全日志。

## Schema、哨兵生命周期与冻结

- Room 继续 version 1；`UserDatabase/1.json` SHA-256 保持 `0a8c647da9eeb8bf6453766afebe68cafea94eb3cabbffdb97325d25aea5140b`，schema 与 `SyncOperationEntity` 无 diff。Transaction/Budget 继续共享同一 AUTOINCREMENT sequence。
- Task 18 已完成并删除跨 Task 持久哨兵。Task 19 的正常启动和完整 instrumentation 前后均证明 `account_book_db` 与 sidecar 不存在，不会重新创建持久 marker。
- `LegacyDatabaseDetector` 的单个定向测试只在 Cutover UID 沙箱内通过 `try/finally` 临时建立 marker；测试中 SHA、长度、mtime 与 sidecar 零变化，finally 精确删除。两轮前后 Cutover databases、sidecar、临时 marker、测试包装材料、临时文件和 test alias 均归零，未访问 Stable 数据目录。
- Stable 包 metadata 前后均为 appId 10242、version 1/1.0、firstInstall/lastUpdate `2026-08-02 06:15:06`、dataDir `/data/user/0/com.example.account_book`。Stable Git 分支 `feature/android-auth`，HEAD/ref 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。
- 最终静态门禁：实际修改 16 个批准文件、范围外 0；`git diff --check`、UTF-8 无 BOM、Kotlin-only、秘密扫描、无网络/日志引用、无固定 sleep/Float/Double、无重复 attempt-state 类型及无 build 产物均通过。
- 未连接真实后端/SMTP，未操作 Docker/PostgreSQL/Redis，未安装 Release，未 push/merge/amend。Task 20 尚未开始。
