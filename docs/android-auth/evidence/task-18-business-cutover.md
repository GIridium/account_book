# Task 18 — personal 业务 Cutover 证据

日期：2026-08-25
基线：`877fe439f20b650d2a1595935a0f2ae09c3b90e4`
分支：`feature/android-auth-cutover`

## 实现与边界

- Budget 的 limit/spent、domain、Room、Repository 和 Outbox 均使用 Long cents；CREATE/UPDATE/DELETE 与 Outbox 在同一 Room transaction 原子提交，Transaction 与 Budget 共用 AUTOINCREMENT sequence。
- Category 只消费 `code/name/type/icon`，完整校验 code/type/name/icon 和重复项后才整批发布；失败保留旧缓存，消失项转 inactive。无有效缓存时可读历史数据但 Transaction/Budget 新增与编辑 fail closed。
- personal UI 只从 Authenticated 的当前 UserSessionComponent 取得实例 Repository 与既有 authorized BusinessApi；身份、组件 owner 和 active DB owner 必须一致。UI 只显示账目、预算、待同步/仅本机状态与退出，不显示 AI、共享、添加账本、Push/Pull 或同步成功。
- 删除计划列出的 15 个旧 Entity/DAO/Mapper/global Repository/model/Retrofit 源；无桥接、双写、反射或 destructive fallback。Room schema 保持 version 1。
- 用户明确授权的五文件扩展仅用于共享 Outbox、Authenticated 窄接线和旧网络入口删除后的安全测试迁移；没有新 client、全局 Repository 或新持久化。

## 测试与构建

- 红灯：Category validator/wire 类型缺失导致定向 JVM 编译失败；旧源码存在性测试在删除前失败。
- Task 18 定向 JVM 5/5；完整 JVM 108/108。Budget/Category/personal UI 定向 instrumentation 5/5。
- Debug、Release、test APK 构建成功；Release 只构建未安装。完整 Cutover instrumentation 连续两轮均 29/29。
- 故障注入证明 Budget 实体/Outbox 双向回滚和 Category 整批发布回滚；覆盖 sequence、CREATE→DELETE、inactive、失败保留、A/B/stale 引用、无缓存禁写及未实现入口隐藏。
- 旧网络安全测试改为验证 ApiClientFactory/受控 client，Release fail closed、redirect、cleartext、包身份、备份与日志断言未弱化。

## 设备、资源与冻结

- 设备 `emulator-5554`，Debug/Test 只目标 `com.example.account_book.cutover`；Stable 与 Cutover 完整包名精确共存。
- 第一轮后测试 DB、sidecar、包装目录、临时文件与 test alias 为零。第二轮前后同样归零。
- 两轮完整 instrumentation 前后，跨 Task 哨兵均为 SHA-256 `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355`、40 bytes、mtime `1785651825805` ms、sidecar 0/0/0；两轮测试数据库、包装材料、临时文件和 test alias 均归零。记录该终局不变样本后，按 Task 18 计划只删除 Cutover 沙箱受控测试哨兵。
- 终局删除后曾误执行一次额外的完整 instrumentation。哨兵测试按自身初始化逻辑在 Cutover Debug 沙箱重新创建相同 SHA-256、相同 40-byte 内容，但 mtime 变为 `1787639312431`；该额外运行共 29 项，其中 23 项通过，6 个失败全部是预期 `1785651825805` 的硬编码跨 Task mtime 门禁。没有发现生产路径读取、打开或改写旧数据库，也未修改测试基线或伪造 mtime。
- 在再次确认包名为 `com.example.account_book.cutover`、Cutover dataDir 为 `/data/user/0/com.example.account_book.cutover`，并确认 Stable dataDir 为独立的 `/data/user/0/com.example.account_book` 后，按 Task 18 已批准的终局流程再次只删除 Cutover 沙箱中的 `account_book_db` 及显式 `-wal`/`-shm`/`-journal` 名称。删除后 Cutover `databases` 文件为零；测试数据库、sidecar、包装材料、临时文件和 test alias 继续为零。正常安装材料 `no_backup/security/device_identity.enc` 与 `files/profileInstalled` 不属于测试资源，保持不动。
- Stable 包 metadata 未变化；Stable Git HEAD/ref 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711` 且工作区干净。未访问或写入 Stable 数据。
- 未连接真实后端/SMTP，未操作 Docker/PostgreSQL/Redis，未安装 Release，未 push/merge/amend。

Task 18 完成不表示已经发布或完成远端同步；Task 19 尚未开始。Task 19 开始时必须先处理“跨 Task 哨兵测试已在 Task 18 终局退役”的测试生命周期，不得再次依赖已删除哨兵。
