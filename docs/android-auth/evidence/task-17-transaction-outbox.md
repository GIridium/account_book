# Task 17 — Transaction 本地 CRUD 与原子 Outbox 证据

日期：2026-08-25
分支：`feature/android-auth-cutover`
任务基线：`6871e5fc33da7916cebdc110899e016ac66d84c7`

## 开始门禁与范围

- Cutover 分支、HEAD、干净状态和无 upstream 均符合门禁。Stable 分支保持 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净。
- 修改只覆盖 Task 17 计划中的 Transaction domain、MoneyCents、本地数据源、实例 Repository、OutboxWriter、规范化目标、两个 DAO、`UserSessionComponent`、定向测试、本证据与 `PROGRESS.md`。
- 未修改设计、实施计划、Gradle、Manifest、资源、Room schema、认证 UI、网络客户端、后端或旧 Transaction Repository；未新增手写 `.java`。

## 本地领域与金额边界

- `MoneyCents` 以 `Long` 保存最小货币单位，只接受严格普通十进制字符串；不经过 `Float`、`Double`、科学计数法或舍入。范围固定为 `0.01`～`9999999999.99`，拒绝零、负数、空白、符号、前导零、非法字符、超过两位小数及溢出。
- Transaction 的 localId 与 clientTransactionId 为独立 UUID，nullable remoteId 只作为远端身份，绝不作为本地主键。更新保留 localId/clientTransactionId/remoteId/serverVersion，找不到实体、版本不符、跨 book 或 pending-delete 更新均 fail closed。
- 生产 Repository 是 `UserSessionComponent` 持有的单用户实例；每次操作前后都验证当前组件与 handle。A→B 后旧 component、Repository、handle 和 DAO 均不可读取 B 数据。

## 原子 CRUD 与 Outbox

- CREATE、UPDATE、DELETE 均在同一 Room `withTransaction` 中完成实体与 Outbox。故障注入分别证明实体写后 Outbox 失败、Outbox 写后实体失败都整体回滚。
- 只接受 `bookKey=personal`；synthetic shared book 在访问数据库前 fail closed。Category 只在同一用户数据库内校验 code、active 与 type，不触发 Category 或其他业务网络请求。
- CREATE 使用职责分离的 localId、clientTransactionId、operationId 与 mutationId。未尝试的 pending CREATE/UPDATE 原地更新规范化目标并保留 operation/mutation/sequence；新 operation 使用 SQLite AUTOINCREMENT sequence，删除旧 operation 后也不复用。
- 规范化 target 使用固定版本、固定字段顺序和长度前缀，金额为严格两位普通十进制，日期为 ISO local date，不包含 Float/Double 或不稳定字段顺序。
- 从未尝试同步的本地 CREATE 随后 DELETE，在同一事务中删除实体和唯一未尝试 CREATE operation。已尝试 CREATE 保留 CREATE 与 DELETE；已确认同步的实体 DELETE 固化精确 remoteId、serverVersion 和 confirmed-synced 证据，不猜测 remoteId，也不修改 Category、Book 或其他数据。

## 测试与构建

- TDD 红灯：MoneyCents JVM 测试因严格金额类型缺失而编译失败；Repository instrumentation 因 Task 17 API 缺失而编译失败。两组失败均只指向本任务生产能力。
- MoneyCents 定向 JVM：3/3。Task 17 Repository instrumentation：5/5，覆盖 CRUD、ID/version、sequence、规范化内容、双向回滚、CREATE→DELETE 合并、已尝试/已同步删除证据、A/B 隔离、stale 引用、shared-book 拒绝和零自动网络。
- 完整 Debug JVM：103 tests，0 failures，0 errors，0 skipped。完整 Cutover instrumentation：24/24；既有认证、数据库门禁、包隔离、日志和安全入口回归全部通过。
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest` 全部成功。只安装 Cutover Debug 与 `-r -t` test APK；Release 只构建、未安装。

## 入口、清理与冻结证明

- 设备仅为 `emulator-5554`，型号 `sdk_gphone64_x86_64`，API 35，ABI `x86_64`。Stable 与 Cutover 完整包名精确共存，instrumentation 只目标 `com.example.account_book.cutover`。
- 正常 SignedOut 冷启动零用户数据库、零认证/Category/业务 HTTP；Authenticated 回归仍只显示“账本组件准备中”，不开放账目、预算、AI、共享、添加账本、CRUD、Outbox、Push/Pull 或“同步成功”。
- 跨 Task 旧库哨兵结束值仍为 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime seconds `1785651825`，WAL/SHM/journal 为 0；数据库目录除哨兵外无文件。Task 17 测试数据库、sidecar、包装目录、临时文件和测试 alias 已归零。
- Stable 安装路径及 versionCode/versionName/firstInstallTime/lastUpdateTime/dataDir metadata 与任务前完全一致；Stable Git HEAD/ref/status 未变化。未启动、覆盖、清除、卸载、instrument 或访问 Stable 数据。
- 未连接真实后端、SMTP 或业务服务，未操作 Docker、PostgreSQL、Redis；未 push、merge、rebase、reset 或 amend。

## 停止边界

Task 17 只交付个人账本 Transaction 本地 CRUD 与原子 Outbox。业务 UI、网络 Push/Pull、同步状态、冲突处理和 Task 18 均未开始。
