# Task 11 新每用户加密 Room Schema 证据

- 日期：2026-08-02
- 分支：`feature/android-auth-cutover`
- Task 11 前置 SHA：`49a8255c7cc69dbd9332a9aa7eb7abfd3d8b3279`
- 本文件所在 Task 11 提交：执行 `git log -1 --format=%H -- docs/android-auth/evidence/task-11-per-user-room-schema.md` 取得
- 范围：只完成 Task 11；Task 12 未开始。

## 开始门禁与受保护范围

开始时 Cutover 分支、HEAD、无 upstream、干净工作区及 Task 11A evidence 提交均与固定前置 SHA 一致。Stable 工作区保持 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净。

`emulator-5554` 为 `device`，型号 `sdk_gphone64_x86_64`，API 35，ABI `x86_64`。逐行完整字符串匹配证明 Stable、Cutover 和 test 三个包均存在；instrumentation 精确目标为 `com.example.account_book.cutover`。所有 ADB 命令均显式使用该 serial。

Task 11 开始与结束的 Stable 只读 metadata 规范化摘要 SHA-256 均为：

```text
f1b0bce08104e7cfea0a55b22d74978cd5313a3f5b6f07a7c70831ba7c17556d
```

没有对 Stable 包执行安装、启动、停止、清除、卸载、instrumentation、run-as、数据目录、数据库或 Keystore 操作。

## 红灯与最小实现

先只新增 `UserDatabaseSchemaContractTest`，未增加生产实现。使用有效 SDK 定位运行定向 JVM 后得到 4 tests、4 failures，失败只指向批准的 `data.user` 数据库、六实体与导出 schema 尚不存在。最初两个命令在进入测试前分别被 Gradle 缓存权限与当前进程缺少 SDK 定位拦截；只通过既有 Gradle 缓存权限和进程级 SDK 环境修正，没有创建 `local.properties` 或修改仓库文件。

最小生产实现只包括：

- `UserDatabase` version 1、`exportSchema=true` 和六个 DAO；
- `UserDatabaseSchema` 的表名、`personal`/未来 shared 前缀、CNY 常量及 UUID/枚举转换；
- 六张新表、稳定主键/唯一键、复合账本归属外键与 `NO ACTION` 历史引用；
- KSP `room.schemaLocation`，用于把 version 1 schema 导出到批准路径。

没有生产 `Room.databaseBuilder`、SQLCipher factory、native load、全局 singleton、`UserDatabaseManager`、旧库 migration 或 destructive fallback。正常维护入口没有引用新数据库。

## 六表 Schema 合同

| 表 | 主键/唯一键 | 关键引用与字段 |
| --- | --- | --- |
| `books` | PK `bookKey` | 当前默认 `personal`；预留 type、remoteBookId、memberRole、currencyCode、syncState；保存最后完整成功 Category 目录时间 |
| `categories` | PK `code`；unique `(code, bookKey)` | bookKey → books；name/type/icon、isActive、lastSeenInCatalogAt |
| `transactions` | PK UUID `localId`；unique clientTransactionId；unique `(bookKey, remoteId)` | bookKey → books；`(categoryCode, bookKey)` → categories；nullable remoteId、Long amountCents、serverVersion、lastMutationId、syncState |
| `budgets` | composite PK `(bookKey, categoryCode)` | bookKey → books；`(categoryCode, bookKey)` → categories；Long limitCents/spentCents、serverVersion、lastMutationId、syncState |
| `sync_operations` | AUTOINCREMENT PK `sequence`；unique operationId；unique `(operationId, bookKey)` | book/category 复合归属；entity/local/remote 标识、operation/mutation/expectedVersion、规范化目标、attempt/status/retry/safe error、DELETE 曾同步与 remoteId 证据 |
| `conflicts` | PK UUID `conflictId` | bookKey → books；`(operationId, bookKey)` → sync_operations；多态实体标识、受控两侧状态、serverVersion、处理状态与时间 |

所有外键删除与更新动作均为 `NO ACTION`。Category 被 Transaction、Budget 或 Outbox 引用时，DAO 删除约束测试失败且原引用保持。每个业务/Outbox/Conflict 行携带 bookKey；跨用户由独立数据库边界隔离，Conflict 到 operation 的复合外键阻止跨账本关联。

Transaction 的本地主键为 UUID，remoteId 为独立 nullable Long。Outbox/Conflict 的多态 entityLocalId 为 String：Transaction 使用 canonical UUID 字符串，Budget 可使用其 categoryCode，不把远端 ID 当本地主键。三个权威金额列在导出 schema 中全部是 SQLite INTEGER，对应 Kotlin Long；新生产包中 Float/Double 命中 0。Schema 列名的认证秘密模式命中 0。

## Room schema 导出

- 路径：`android/app/schemas/com.example.account_book.data.user.UserDatabase/1.json`
- database version：1
- entity 数量：6
- identity hash：`4868a77867917a122c9fced943721210`
- 文件 SHA-256：`cbbf61a1d07f60f8fb34318bd5c9c64f3483272997dfa5df3e2bc02609315ab6`

Debug 与 Release KSP 重复生成前后文件 SHA-256 完全一致。JSON 解析证明表名/数量、主键、唯一索引、复合外键、NO ACTION 和三个 INTEGER 金额列与合同一致。

## SQLCipher 与 instrumentation

Gradle 最终解析版本保持：SQLCipher Android 4.17.0；AndroidX SQLite、sqlite-android、sqlite-framework 2.6.2；Room 2.6.1。

Task 11 instrumentation 只使用 `account_book_test_task11_*.db`、`account_book_test_` 目录和 alias。它在 native load、factory 创建与开库前安装 `NoopTarget`，用 SecureRandom 生成 32-byte 二进制密钥，通过测试 alias 包装；passphrase 始终为 ByteArray。传给 factory 的专用副本只在对应数据库最终关闭后清零。

设备断言覆盖：

- 六表、version 1、主键/唯一索引/NO ACTION 外键与 DAO 插入查询；
- UUID localId 与 nullable remoteId 分离，Budget 复合键及约束失败；
- sequence 使用 AUTOINCREMENT，删除中间 operation 后新 sequence 仍严格增加且不复用；
- operationId、mutationId、expectedVersion、attempt/status、安全错误与 DELETE 证据持久化字段；
- 正确密钥关闭后重开并通过 DAO 读回；文件头不等于明文 SQLite header；
- 错误密钥开库失败，主密文 SHA-256 不变；损坏副本开库失败，损坏密文 SHA-256 不变；
- Logcat 不包含受控业务值、UUID、数据库名、完整路径、alias、密钥材料或原始异常。

定向 instrumentation 第一次运行暴露一个测试断言错误：复合外键在 `PRAGMA foreign_key_list` 中每列一行，测试把 2 个约束误计为 3。导出 schema 始终显示 2 个外键约束；只把测试改为按 PRAGMA constraint id 去重，生产 schema 未因该失败改变。最终 Task 11 定向 1/1，完整 Cutover instrumentation 7/7。

每次 Task 11 测试的 `@Before` 在创建资源前证明此前 DB/sidecar、包装材料、临时文件和 Task 11 alias 为零；`@After` 精确删除并再次断言为零。完整套件在定向测试之后再次通过该前置断言，最终也完成归零。跨 Task 哨兵是唯一保留文件。

## 构建、JVM、身份与安全启动

- 定向 JVM：4/4；完整 Debug JVM：34 tests、0 failures、0 errors、0 skipped。
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest`：成功。
- 实际 Debug APK：`com.example.account_book.cutover`，label `Account Book Cutover`。
- 实际 Release APK：`com.example.account_book`，label `account_book`；只构建与解析，从未安装。
- 实际 test APK：`com.example.account_book.cutover.test`，target `com.example.account_book.cutover`；namespace 保持 `com.example.account_book`。
- Cutover Debug 使用 `install -r`；test APK 使用 `install -r -t`；两者均成功。

最终冷启动结果为 `LaunchState: COLD`，前台 Activity 精确为 `com.example.account_book.cutover/com.example.account_book.MainActivity`。静态入口测试和维护页 instrumentation 继续证明只显示静态维护页，无底部导航、账目、预算、AI、共享或添加账本入口；正常路径不引用或打开旧数据库、新 UserDatabase、DAO/Repository，也不发起认证、refresh、Category 或业务 HTTP。该 Cutover 进程的 23 行 Logcat 中，数据库、网络、秘密与原始异常禁止模式命中 0。

## 跨 Task 哨兵与最终范围

Task 11 开始、定向测试、完整 instrumentation、最终冷启动前后反复运行既有哨兵测试，均通过：

| 属性 | Task 11A 基线 | Task 11 最终 |
| --- | --- | --- |
| SHA-256 | `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355` | 相同 |
| 长度 | 40 bytes | 相同 |
| mtime | `1785651825805` | 相同 |
| WAL/SHM/journal | 0/0/0 | 0/0/0 |

批准范围、秘密扫描、金额类型、schema 列、生产 runtime/legacy 引用、后端/Flyway 零变化与 `git diff --check` 在提交前复核。未修改 MainActivity、MaintenanceScreen、旧 AppDatabase、旧 Entity/DAO/Repository、认证、网络、backend 或 Flyway V1～V5；未启动 Docker、PostgreSQL、Redis、SMTP 或真实网络服务。未安装 Release，未 push、merge、rebase、reset 或 amend。Task 12 尚未开始。
