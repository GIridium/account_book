# Android 认证切换阶段执行设计

## 1. 文档状态与目的

- 状态：已批准的实施阶段切换设计。
- 适用范围：Android authentication/user-data 实施的 Task 11A～18。
- 基线提交：`d84fcb673aad75e2dee31aeda13bf140eb653711`。
- 目的：在保持每个中间提交可编译、可测试、可安全启动的前提下，先切断旧明文数据库入口，再逐层建立每用户 SQLCipher Room、认证网络与状态门，最后一次性完成业务持久化切换。
- 非目标：本文不改变产品、安全、后端或跨端契约，不授权代码实施，不是 implementation plan，也不表示 Task 11A～18 已经完成。

当前 Android 入口在 `MainActivity` 中立即调用 `AppDatabase.getDatabase`，取得旧 DAO，初始化全局 `TransactionRepository` 与 `BudgetRepository`，随后直接进入含底部导航的 `AccountBookApp`。旧链路使用固定名称 `account_book_db`、Room singleton、Android 旧 migration、`fallbackToDestructiveMigration()`、自增 Long 业务 ID，以及 Float/Double 金额。直接按旧计划原地重构 Task 11 会让入口、旧 UI 和新 Schema 在单个提交内形成不可安全运行的过渡状态。因此本设计增加 Task 11A，并把 Task 11～18 重排为严格的切换序列。

## 2. 权威关系

权威顺序固定如下：

1. `docs/superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md` 继续是产品、安全和跨端契约的最高权威。
2. `docs/android-auth/DECISIONS.md`、`INVARIANTS.md`、`TEST_MATRIX.md`、`RISK_REGISTER.md` 与 `WORKSTREAMS.md` 继续约束实施，不因本文而放宽。
3. 本文只修订 Task 11～18 的开发顺序和中间提交可运行策略，不重新选择认证、冷启动、Keystore、SQLCipher、Room、网络、Outbox、金额、共享预留或 Session 方案。
4. 后续单独审核的新 cutover implementation plan 将成为 Task 11A～18 的唯一执行权威。没有该计划时不得开始 Task 11A。
5. 原计划 `docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md` 的 Task 11～18 被本设计及未来 cutover plan 替代，但原文作为历史记录保留，不 amend、不删除。
6. 原计划 Task 19～26 继续有效。未来实施 Task 19 时，必须以新 Task 18 的最终验收提交 SHA 为实施基线，不得以旧 Task 18 假定的历史形态继续。
7. 本文与正式设计发生真实冲突时，以正式设计为准并停止实施；不得用实现便利修改正式设计或降低不变量与测试断言。

## 3. Git 与工作区隔离

### 3.1 固定工作区

| 角色 | 绝对路径 | 分支 | 固定起点 |
| --- | --- | --- | --- |
| stable | `D:\project\AndroidProject\account_book_migration` | `feature/android-auth` | `d84fcb673aad75e2dee31aeda13bf140eb653711` |
| cutover | `D:\project\AndroidProject\account_book_android_cutover` | `feature/android-auth-cutover` | `d84fcb673aad75e2dee31aeda13bf140eb653711` |

### 3.2 隔离规则

- Task 11A～18 的设计、计划、实现、测试与提交只能发生在 cutover worktree 和 `feature/android-auth-cutover`。
- Task 11A～18 完整验收前，禁止移动、快进、合并、reset 或修改 stable 分支及 stable worktree。
- cutover 完成前不 push，不把 cutover 分支合入 stable 分支。
- 每个 Task 开始前和提交后都必须只读证明 stable worktree 仍在 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为固定 SHA，且工作区干净。
- stable 状态与固定值不符时，当前 Task 不得开始；实施者不得通过修改 stable 状态来修复门禁。
- Task 18 完整验收后，只能考虑把 cutover 结果合回 `feature/android-auth`。Task 19～26 与最终发布门禁完成前，不得合入 `master`，也不得把该结果作为发布版本。
- 每个 Task 使用独立普通提交。不得 amend 既有 Task，不得把两个 Task 的实现混入同一提交。

### 3.3 Git 隔离不等于 Android 设备沙箱隔离

- stable 与 cutover 当前 Android 源码的 `applicationId` 均为 `com.example.account_book`，`namespace` 也均为 `com.example.account_book`。
- 如果直接把当前 cutover Debug APK 安装到模拟器，它会替换 stable App 代码，并继续使用同一个应用数据目录、Linux UID 和 Android Keystore namespace。Git 分支与 worktree 的隔离不会自动建立第二个 Android 应用沙箱。
- 当前生产入口仍会打开 `account_book_db`，旧 `AppDatabase` 仍包含 Android Room 旧 migration 和 `fallbackToDestructiveMigration()`。在共用包名下安装或启动 cutover APK，存在访问或破坏 stable App 旧数据的风险。
- 因此，在独立 cutover Debug `applicationId` 配置完成并通过实际构建产物身份检查前，禁止安装、启动或 instrumentation cutover APK。不得为了制造 Task 11A 红灯而先安装仍使用 stable `applicationId` 的 cutover 构建。

### 3.4 固定 Cutover Debug 应用身份

Task 11A 必须首先在 Android debug build type 配置：

```kotlin
applicationIdSuffix = ".cutover"
```

应用身份固定为：

| 变体 | applicationId | namespace | 可见名称 |
| --- | --- | --- | --- |
| Release | `com.example.account_book` | `com.example.account_book` | 保持正式应用名称 |
| Cutover Debug | `com.example.account_book.cutover` | `com.example.account_book` | 与 stable 明显不同，例如 `Account Book Cutover` |

可见名称可以通过 debug resource overlay、Manifest placeholder 或其他标准 Android 机制提供，具体文件与机制由后续 cutover implementation plan 固定。禁止通过修改 Kotlin package、复制整个源码树、引入 `sharedUserId` 或修改 Release `applicationId` 实现隔离。stable 与 cutover App 必须能够同时安装。

### 3.5 设备与包保护规则

Task 11A～18 期间：

- 只允许安装、启动和 instrumentation Debug cutover 包 `com.example.account_book.cutover`。
- 禁止安装 cutover Release APK。`assembleRelease` 可以用于编译与安全检查，但产物不得安装。
- 所有 ADB 命令必须显式核对目标包为 `com.example.account_book.cutover`，禁止依赖当前前台 App、默认目标或模糊包名。目标包无法确定时立即停止。
- 禁止对 stable 包 `com.example.account_book` 执行 `adb install` 覆盖、`adb uninstall`、`pm clear`、`run-as`、instrumentation、数据目录访问、数据库操作、Keystore 操作或其他可能改变 stable App 数据的命令。
- 除非以后获得单独明确授权，不得 force-stop stable 包。

## 4. 切换序列与可运行中间态

Task 顺序固定为：

`11A → 11 → 12 → 13 → 14 → 15 → 16 → 17 → 18`

每个 Task 只能在前一 Task 的提交与验收全部通过后开始。中间运行态固定如下：

| 阶段 | 正常启动页面 | 用户数据库 | 业务网络 | 业务入口 |
| --- | --- | --- | --- | --- |
| Task 11A～14 | 静态安全维护页 | 不打开 | 不发起 | 不可达 |
| Task 15 | 按认证状态渲染；Authenticated 显示“账本组件准备中” | 仅认证成功且 userId 一致时打开 | 仅认证流程 | 不可达 |
| Task 16～17 | 完整认证 UI；Authenticated 仍显示“账本组件准备中” | 仅正确认证用户打开 | 认证流程；Task 17 不 Push/Pull | 不可达 |
| Task 18 最终门禁前 | 与上一阶段相同 | 仅正确认证用户打开 | 认证与受控 Category 获取 | 不可达 |
| Task 18 全部门禁后 | 当前用户 personal 账本主界面 | 单一正确用户数据库 | 认证与 Category；无 Push/Pull | 仅批准的个人账本功能 |

上表中的安装、启动、instrumentation 和安全运行结论只针对 `com.example.account_book.cutover`。不得把 stable 包启动成功误记为 cutover 验收结果。

“正常启动不发起业务网络请求”指进程启动与维护页本身没有业务调用。Task 18 的 Category 获取只能发生在服务端认证成功、userId 与活动数据库一致之后，不能成为进程启动副作用。Task 13/14 在业务 UI 接入前只允许通过隔离 MockWebServer 或 loopback 测试网络契约。

## 5. 每个 Task 的共同门禁

### 5.1 开始门禁

- cutover 分支、HEAD、前序提交和工作区状态与经审核的 cutover plan 完全一致。
- stable 分支指针、HEAD 和工作区状态满足第 3 节固定值。
- Cutover Debug merged Manifest 或 APK 的实际 `applicationId` 已证明为 `com.example.account_book.cutover`，且与 stable 包 `com.example.account_book` 不同。Task 11A 的开始门禁按第 7.3 节步骤 1～3 分阶段闭合：步骤 1 后只允许配置 Debug 身份与执行不安装 APK 的身份检查；步骤 3 通过前不得开始步骤 4 或任何后续实现、安装、启动或 instrumentation，也不得把门禁记为通过。
- 完整复核正式设计、适用不变量、风险、测试矩阵、前序 Task 证据和当前代码事实。
- 上一 Task 的构建、测试、安全启动、资源清理与单文件/代码范围门禁均已完成。
- Task 11 起旧数据库哨兵基线必须可验证，且没有遗留测试数据库、WAL、SHM、journal、包装材料或测试 Keystore alias。Task 11A 的首次哨兵基线只能在第 7.3 节允许首次安装后，于 cutover 沙箱内建立。

### 5.2 提交门禁

- 每个 Task 独立提交，提交只包含该 Task 经 plan 批准的文件。
- 每个提交必须可编译、可测试，并能在批准的模拟器上安全启动。
- 正常 App 启动路径只能显示第 4 节为该阶段批准的页面。
- 正常启动不得打开、读取或改变旧数据库。
- Task 11～14 正常启动不得打开任何用户数据库；Task 11/12 的隔离 instrumentation 可以创建并精确清理测试加密数据库。
- 正常启动不得发起业务网络请求。Task 13/14 的网络验证只使用隔离 MockWebServer 或批准 loopback。
- 不得用临时明文数据库、匿名用户、固定数据库密钥、抛异常占位、恢复旧入口或降低测试断言使提交“看起来能运行”。
- SQLCipher、Keystore、日志、备份与网络策略必须保持 Task 08～10 已验证的安全语义。
- `git diff --check`、批准范围检查、秘密扫描和构建产物排除全部通过。
- 提交后再次证明 stable SHA、分支引用与工作区状态未改变。

### 5.3 设备身份与沙箱共同门禁

Task 11A～18 每次开始和提交时都必须验证：

1. Cutover Debug merged Manifest 或 APK 的实际 `applicationId` 是 `com.example.account_book.cutover`。
2. stable 包 `com.example.account_book` 与 cutover 包不同。
3. 本次安装、启动和 instrumentation 的目标严格为 cutover 包。
4. stable 包没有被覆盖、卸载、清除或执行其他 ADB 写操作。
5. stable worktree、HEAD 和分支引用保持第 3.1 节固定值。
6. cutover 测试资源只存在于 cutover Debug UID 和应用沙箱。
7. Task 完成后 cutover 测试数据库、sidecar、包装材料、临时文件和测试 alias 零残留。
8. 资源归零不得通过清理、卸载或修改 stable 包实现。
9. 安全启动测试必须同时核对 Cutover Activity 的目标 package 和 Cutover 可见名称，不能把 stable App 启动成功误认为 cutover 验收成功。
10. stable App 与 Cutover App 可以同时存在。

上述应用身份测试不能只扫描 `build.gradle.kts` 字符串；必须解析 merged Debug Manifest 或 APK 的实际 `applicationId`。所有设备命令和 instrumentation 结果还必须报告明确的目标包。

### 5.4 失败规则

任一门禁失败都立即停止当前 Task。失败不授权进入下一 Task，也不授权扩大范围、改变产品语义或使用旧持久化链作为降级路径。

## 6. 旧 `account_book_db` 永久隔离边界

- `account_book_db` 始终只允许通过专用边界做存在性检测。
- 禁止 open、read、query、migrate、upload、overwrite 或 delete；不得让 Room、SQLite、SQLCipher、DAO、Repository 或业务代码获得它的句柄。
- Cutover instrumentation 的测试数据库、`account_book_db` 哨兵、WAL、SHM、journal、`CredentialStore`、包装密文和临时文件必须全部位于 `com.example.account_book.cutover` 的 Debug UID 和应用沙箱。
- Cutover 沙箱中的 `account_book_db` 只用于验证旧入口永久不可达，是由测试明确拥有的哨兵，不是真实 stable 用户旧数据库。不得把 stable 包中的真实旧数据库复制、导入或映射到 cutover 沙箱。
- Task 11A 第一次安装 cutover Debug 包后，才允许在 cutover 沙箱建立旧库哨兵基线；至少记录内容 SHA-256、文件长度、mtime 和同目录 WAL/SHM/journal 不存在状态。
- 每个 Task 的目标测试和安全启动后，都必须复核内容 SHA-256、长度与 mtime 不变，且未产生 `-wal`、`-shm` 或 `-journal`。
- 测试 Keystore alias 继续只使用 `account_book_test_` 前缀。Android Keystore 按应用 UID 隔离，但 UID 隔离不能替代明确测试前缀、归属验证和测试后清理。
- 哨兵与其他 instrumentation 测试只能操作 cutover 包自己的测试目录和测试前缀资源；不得读取、迁移、复制、删除或以 `run-as`、数据库工具、Keystore API 访问 stable 包的数据或 alias。
- 测试结束只能清理由明确路径、测试前缀和 cutover UID 共同证明归属的 cutover 测试数据库、sidecar、包装材料、临时文件与 alias。不得通过卸载、清除或修改 stable 包取得资源归零结果。
- Task 12 删除“旧 migration”仅指 Android 旧 Room migration、旧 `AppDatabase` 构建器和 destructive fallback。后端 Flyway V1～V5 完全不在 Task 11A～18 范围内，文件和 checksum 必须零变化。
- 旧库路径、身份归属或文件类型无法证明时，唯一允许的行为是停止；不得猜测、搬移或删除。

## 7. Task 11A：切断旧 Android 数据库入口

### 7.1 目标

先建立不会覆盖 stable App 的独立 Debug 应用身份，再把 cutover 应用切换到不接触任何业务持久化或业务网络的安全运行态，使后续基础设施可以逐层加入而不依赖旧库。

### 7.2 Debug 身份边界

- Task 11A 的第一个 Android 变更是在 debug build type 设置 `applicationIdSuffix = ".cutover"`，使实际 Debug `applicationId` 为 `com.example.account_book.cutover`。
- Release `applicationId` 必须保持 `com.example.account_book`，Android `namespace` 必须保持 `com.example.account_book`。
- Cutover Debug 可见名称必须与 stable App 明显不同，例如 `Account Book Cutover`；具体标准 Android 配置机制由后续 cutover implementation plan 固定。
- 必须通过构建模型或 merged Debug Manifest 验证 Debug 身份，并在允许首次安装前再次通过 merged Manifest 或 APK 实际解析确认，不能只扫描 Gradle 源码字符串。
- 不修改 Kotlin package，不复制源码树，不引入 `sharedUserId`，不修改 Release 身份，也不提供两个包共享数据或密钥的兼容通道。

### 7.3 首次构建、入口切断与安装顺序

Task 11A 的顺序固定为：

1. 检查 cutover 与 stable 的 Git 分支、SHA、引用和工作区门禁。
2. 配置 Debug `applicationIdSuffix` 和 Cutover 可见名称。
3. 使用构建模型或 merged Debug Manifest 证明 Debug `applicationId` 为 `com.example.account_book.cutover`。
4. 切断 `MainActivity` 中的旧数据库、旧 Repository 和旧业务入口。
5. 使用不安装 APK 的静态、JVM 或 Manifest 检查证明旧入口不可达。
6. 再次解析 merged Debug Manifest 或 APK，确认实际 `applicationId` 为 `com.example.account_book.cutover`。
7. 只有以上步骤全部通过，才允许第一次安装 cutover Debug APK；禁止安装 cutover Release APK。
8. 安装完成并核对目标 package 与可见名称后，才能运行安全维护页验证和 cutover 沙箱内的旧库哨兵 instrumentation。

不得为了建立红灯证据而安装仍使用 `com.example.account_book` 的 cutover APK。任何身份、入口静态检查或产物解析失败都必须在安装前停止。

### 7.4 旧入口切断边界

- `MainActivity` 切断 `AppDatabase.getDatabase`、DAO 获取、`TransactionRepository.init`、`BudgetRepository.init` 和 `AccountBookApp` 入口。
- 正常启动只显示静态安全维护页。页面不得创建 NavController、主 NavHost、底部导航、业务 ViewModel 或业务 Repository。
- 旧业务 UI 源码、旧 Entity/DAO/Mapper/Repository 暂时保留以维持编译，但运行时不可达。
- 正常启动为零 Room、零旧 Repository 初始化、零业务网络和零底部导航。
- 不在本 Task 引入用户身份、临时用户、固定密钥、新数据库或抛异常占位。

### 7.5 验收重点

- merged Debug Manifest 与 APK 实际解析均证明 `applicationId` 为 `com.example.account_book.cutover`；Release `applicationId` 和 namespace 保持不变。
- stable 与 cutover App 可同时存在，安装 cutover 没有替换、卸载、清除或 force-stop stable App。
- Activity 启动和 instrumentation 目标明确为 `com.example.account_book.cutover`，Cutover 可见名称与 stable 明显不同。
- 启动路径静态与运行验证均找不到 `AppDatabase.getDatabase` 和两个旧 Repository 初始化。
- `com.example.account_book.cutover` 冷启动只出现安全维护页，且没有 Room/SQLite/SQLCipher 开库或业务 HTTP 请求。
- Activity 重建仍只显示同一维护页。
- cutover 沙箱内旧库哨兵所有字段不变且零 sidecar 文件；stable 包数据和 Keystore 零访问、零写入。
- 建议独立提交消息固定为 `refactor: disconnect legacy android database entrypoint`。

## 8. Task 11：建立独立的新每用户 SQLCipher Room Schema

### 8.1 目标

在与旧持久化类型静态隔离的正式包中建立 version 1 的新每用户加密 Schema。该 Schema 是新数据库，不迁移旧 `account_book_db`。

### 8.2 Schema 边界

新 Schema 固定包含六张表：

- `books`：以 `bookKey` 为稳定主键；当前只创建 `personal`，保留未来 `shared:{remoteId}` 所需字段但不实现共享业务。
- `categories`：以稳定 `code` 为业务标识，包含 name、type、icon、active/inactive 状态与必要目录元数据；业务不依赖后端数据库 categoryId。
- `transactions`：Android UUID `localId` 与 nullable `remoteId` 分离；携带 `bookKey`、`clientTransactionId`、`amountCents: Long`、`categoryCode`、serverVersion、lastMutationId、syncState 和正式设计要求的业务字段、索引与外键。
- `budgets`：以 `bookKey + categoryCode` 为业务唯一键；`limitCents` 与 `spentCents` 均为 Long；包含 serverVersion、lastMutationId、syncState 和必要外键。
- `sync_operations`：包含唯一单调 sequence、实体标识、`bookKey`、操作类型、mutationId、expectedVersion、规范化目标状态、尝试状态、重试状态、安全错误分类，以及 DELETE 创建时的曾确认同步与 remoteId 证据。
- `conflicts`：保存实体、`bookKey`、冲突类型、受控本地/远端状态、serverVersion、处理状态和时间；冲突记录不得覆盖正常实体。

所有业务表和 Outbox 表必须携带 `bookKey`。金额列只允许 SQLite INTEGER 对应 Kotlin Long。Schema 不得包含密码、Token、验证码、数据库密钥或其他认证秘密。

### 8.3 Category 缓存与历史引用 Schema 语义

- Category Schema 必须表达 active/inactive 状态。active 分类可以用于新建或编辑业务数据；inactive 分类只保留历史解释能力。
- 每次成功目录发布必须持久化最后一次完整目录校验时间或等价的目录级元数据；每个分类必须持久化最后一次见于完整目录的时间或等价行级元数据。
- 具体字段名、索引和 DAO 形状由后续 cutover implementation plan 固定，但 active/inactive、最后成功目录校验和最后见于目录三项语义不得遗漏。
- `categoryCode` 在当前用户数据库内唯一。Transaction、Budget、Outbox 与历史记录对 Category 的引用必须保留完整性约束，不得通过级联物理删除使历史引用失效。
- 从后续完整目录消失的分类仍保留原 code、name、type、icon 和历史引用，只转为 inactive。Task 11 不设计自动物理清理路径。
- Category 目录发布必须能在单一 Room transaction 中同时更新分类行、active 集合和成功目录元数据，避免部分写入成为有效缓存。

### 8.4 SQLCipher 与生命周期边界

- 保持 Room 2.6.1、AndroidX SQLite 2.6.2、SQLCipher Android 4.17.0。
- `Logger.setTarget(NoopTarget())` 必须先于 SQLCipher 类初始化、native load、factory 创建和开库。
- 使用 `SupportOpenHelperFactory`，不启用 `cipher_log`、`cipher_profile` 或数据库内容日志。
- 数据库密钥始终为 ByteArray，不转换为 String。传给 factory 的专用副本在延迟开库和可能重开期间保持有效，只在最终关闭且不再重开后清零。
- 不创建全局数据库 singleton，不使用 `fallbackToDestructiveMigration()`，错误密钥或损坏密文不覆盖原文件，也不创建替代数据库。
- 正常启动仍停留在维护页且不开库；只有隔离 instrumentation 可以在测试临时目录创建 `account_book_test_` 前缀数据库与 alias。

### 8.5 过渡态

旧 Entity/DAO 继续只为未启用的旧 UI 编译而存在。新 Schema 不适配旧全局 Repository，不提供生产构建器入口，也不从维护页可达。

## 9. Task 12：每用户数据库管理与旧构建器退役

### 9.1 目标

建立用户数据库文件定位、包装密钥管理、单活句柄、关闭顺序、精确测试清理和旧库存在性检测，同时彻底删除旧数据库的生产创建能力。

### 9.2 固定行为

- `UserDatabaseManager` 同一时刻最多持有一个活动 userId 与一个数据库句柄。
- 文件名由安装盐和 userId 的安全派生值形成，不暴露原始 userId、邮箱或用户名。
- 打开前核对目标 userId、包装密钥用途、alias、文件归属和当前 active handle。
- 切换、锁定或销毁时，先停止对旧组件的访问，再关闭数据库，最终清零应用控制的 factory passphrase 副本并销毁可访问引用。
- 测试资源删除只允许精确的测试数据库、WAL、SHM、journal、包装密文、临时文件和 `account_book_test_` alias；归属不明时禁止删除。
- `LegacyDatabaseDetector` 只返回 `account_book_db` 是否存在，不取得内容或数据库句柄。

### 9.3 旧链路退役边界

- 删除旧 `AppDatabase` 生产构建器、Android Room `MIGRATION_1_2` 和 `fallbackToDestructiveMigration()`。
- 旧 Entity/DAO/Mapper/全局 Repository 暂时保留，只用于仍不可达的旧 UI 编译；它们没有生产数据库构建器、初始化入口或运行时实例。
- 不提供快速账号切换，不创建账号历史列表，也不同时保留两个用户数据库句柄。
- 正常启动仍为维护页、零用户数据库、零业务网络。

## 10. Task 13：拆分认证、业务与 Refresh 网络客户端

### 10.1 目标

建立 `AuthApi`、`BusinessApi`、`RefreshApi` 及严格 origin 客户端边界，但不接入业务 UI 或维护页。

### 10.2 固定行为

- 三类 API 使用职责分离的 client；Refresh 路径没有递归 authenticator。
- Authorization 只可发往精确批准的 scheme、host 和 effective port，不随跨 host、跨 scheme downgrade 或不受信重定向传播。
- Release 只允许批准的 HTTPS origin；没有批准 origin 时安全失败。
- Debug 明文只允许 Task 10 已批准的本机 origin，不放宽到局域网、wildcard 或任意 HTTP。
- 金额 wire 边界使用 BigDecimal、规范化十进制字符串或严格 JSON Adapter，不把 Float/Double 引入业务模型。
- 正常维护页不构造业务请求，也不因 client 初始化自动请求网络。
- 自动测试只使用隔离 MockWebServer/loopback，不连接真实业务服务。

## 11. Task 14：严格 single-flight Refresh 与原子 Token 发布

### 11.1 目标

在不接入业务 UI 的前提下，完成并发 401 合并、Refresh 严格轮换和本地凭据原子发布。

### 11.2 固定行为

- 并发等待者共享一次 refresh 结果；每个业务请求最多重放一次。
- Refresh 请求不递归 refresh，不自动重放状态未知的请求，也不复用旧 Refresh Token。
- 新 Refresh Token 由 `CredentialStore` 原子保存成功后，才能发布新的内存 Access Token。
- Access Token 永不持久化。
- 保存失败、响应丢失或服务端是否已轮换无法证明时，清除可用 Access 状态并进入需要重新登录的安全结果；不得回退旧 Token。
- userId 不一致时不打开数据库、不发布 Token，并销毁不匹配状态。
- 正常维护页不触发 refresh 或业务网络；只在隔离 MockWebServer/loopback 测试中驱动本 Task 的网络状态机。

## 12. Task 15：认证状态机、AppContainer 与数据库绑定

### 12.1 目标

用正式认证状态机替换维护页根控制逻辑，并第一次允许在严格认证条件下创建用户组件和打开加密数据库。

### 12.2 开库条件

以下条件必须全部满足，才能创建 `UserSessionComponent`：

1. 服务端认证或 refresh 已成功。
2. 响应 userId 与凭据归属完全一致。
3. 当前状态准备进入 `Authenticated`。
4. 没有其他用户数据库或旧组件仍处于活动状态。
5. 数据库文件、包装密钥、alias 和 userId 归属验证成功。

未认证、`RestoringSession`、`LockedOffline`、userId 不匹配和 `FatalLocalDataError` 均为零数据库打开。数据库或密钥失败保留原文件并进入安全错误状态。

### 12.3 中间 UI

- `Authenticated` 暂时只显示“账本组件准备中”。
- 不创建业务 NavHost、底部导航、Transaction/Budget 页面、AI 或共享入口。
- 不执行 CRUD、Outbox、Push、Pull 或 Category 业务获取。
- Activity 重建复用权威状态，不重复 refresh、不重复创建组件或开库。
- 离开 `Authenticated` 时按顺序停止用户工作、销毁组件并关闭数据库，不遗留可访问 DAO 或明文密钥引用。

## 13. Task 16：完整认证 UI，继续关闭业务入口

### 13.1 目标

实现登录、注册、邮箱验证、重发、忘记密码、重置密码、`LockedOffline` 和 `FatalLocalDataError` 的完整 Compose 路径。

### 13.2 固定行为

- 认证输入只按正式设计存在于必要的短生命周期 UI state；密码、验证码和 Token 不进入日志、SavedState、Bundle 或业务数据库。
- 邮箱验证成功遵守自动登录语义；密码重置成功不自动登录。
- 冷启动无网且存在登录记录时进入 `LockedOffline`，不打开用户数据库。
- 认证成功后可以保持正确用户的数据库与 `UserSessionComponent` 已打开，但仍只显示“账本组件准备中”。
- 不显示底部导航、账目列表、预算、AI、共享账本或未实现同步入口。
- 深链接、saved state 和 Activity 重建不能绕过认证门或恢复旧业务页面。

## 14. Task 17：Transaction 本地切换，业务入口仍关闭

### 14.1 目标

建立绑定当前 `UserSessionComponent` 的新 Transaction Repository，实现 UUID、Long 分值及本地业务写与 Outbox 原子事务。

### 14.2 固定行为

- Transaction 使用 Android UUID `localId`；nullable `remoteId` 独立保存，不把远端 ID 用作本地主键。
- 所有记录携带 `bookKey=personal` 和稳定 `categoryCode`。
- 金额以 `amountCents: Long` 持久化、计算和传入 Repository。
- CREATE、UPDATE、DELETE 的实体变更与对应 `sync_operations` 写入在同一个 Room transaction 中同时提交或同时回滚。
- Outbox 保存稳定 sequence、operationId、mutationId、expectedVersion、规范化目标状态、尝试状态及 DELETE 归属证据。
- 新 Repository 是用户组件实例，不是全局 object，不自动访问网络，也不实现 Push/Pull。
- 测试完整覆盖本地 CRUD、事务故障、sequence 和组件失效引用。
- 可以离线改造 Transaction UI 源码以适配 UUID 和 Long 接口，但该 UI 不得从生产根组件导航到达。
- 旧 Transaction Entity/DAO/Mapper/全局 Repository 继续只作不可达旧 UI 的编译遗留，Task 18 才统一删除；新旧链路之间不得建立运行时桥接或双写。

## 15. Task 18：Budget、Category 与业务持久化最终切换

### 15.1 Budget 与 Category 响应实际契约

- 新 Budget Repository 绑定当前用户组件，以 `bookKey + categoryCode` 为业务唯一键。
- `limitCents`、`spentCents` 与所有预算计算均为 Long。
- Budget CREATE、UPDATE、DELETE 与 Outbox 在同一个 Room transaction 中提交或回滚。
- 当前后端 `CategoryResponse` 的实际字段严格只有 `code`、`name`、`type`、`icon`；没有 `userId`、`owner` 或 `isSystem`。Android 不得声称通过不存在的 DTO 字段逐行验证 owner 或系统归属。
- 目录范围证明必须由以下条件共同建立：请求发往严格批准 origin；请求使用当前有效认证身份；请求完成期间认证 userId 未变化；当前 active database 明确属于同一 userId；HTTP 响应已完整读取、完整解析并通过全量结构校验。
- 系统分类 code 只能位于批准的稳定 namespace：`income.` 前缀必须对应 `INCOME`，`expense.` 前缀必须对应 `EXPENSE`；前缀后必须有一个或多个小写 ASCII 字母、数字或下划线，总 code 长度不得超过后端约束的 64 个字符。
- 用户分类 code 必须严格符合规范小写 `user.<UUID>`；UUID 使用标准连字符形式并可由 UUID parser 完整往返，不能接受前后空白、附加后缀或非规范变体。
- 同一响应内 `code`（进入 Android 后的 categoryCode）必须唯一；任何重复都使整批响应无效。
- `name` 必须非空、无控制字符且不超过 50 个字符；`type` 只能是稳定枚举 `INCOME` 或 `EXPENSE`；`icon` 可以为 null，非 null 时必须是无首尾空白、无控制字符且长度为 1～50 的结构化标识。
- Android 不硬编码后端数据库 categoryId、中文名称或完整固定 Category 列表。namespace 与 type 关系用于结构验证，不把当前系统分类全集复制为客户端事实源。
- 如果未来需要逐行 owner 或 `isSystem` 证明，必须先正式扩展后端响应契约；在此之前 Android 不得从 code、name、显示顺序或其他字段猜测 owner。
- 不实现 Push/Pull；本地 Outbox 只持久化待处理事实。

### 15.2 有效 Category 缓存

Category 缓存只有同时满足以下条件才有效：

- 来自此前一次 HTTP body 完整读取、完整解析、字段结构校验和请求级范围校验全部成功的目录响应。
- 存储在该认证用户的独立 SQLCipher 数据库内，且只在 active database userId 与当前认证 userId 一致时读取。
- 缓存内 categoryCode 唯一，所有行继续满足第 15.1 节的 code、name、type 与 icon 规则。
- 持久化了最后一次成功目录校验时间或等价元数据，以及判断行是否 active/最后见于目录所需的元数据。
- 目录行、active 集合和成功元数据来自同一次完整 Room transaction，未被部分写入、失败事务或未完成发布污染。

时间较旧但结构、来源、事务完整性和用户绑定仍然有效的缓存可以继续使用。时间旧只触发“分类暂时无法更新”提示和刷新入口，不自动清空缓存，也不禁止读取。

### 15.3 Category 目录原子发布

Category 网络响应必须先完整读取到内存并完成整批解析、字段校验、duplicate code 检查和请求级范围复核，随后才允许进入当前用户数据库的单一 Room transaction。该 transaction 必须：

1. upsert 本次完整响应中的分类并标记为 active；
2. 更新最后一次成功目录校验时间及每个本次分类的最后见于目录元数据；
3. 把本次完整目录中不存在的旧缓存分类统一标记为 inactive；
4. 保留仍被 Transaction、Budget、Outbox 或历史数据引用的分类，不做物理删除；
5. 在全部结果准备完成前不发布任何单行或部分 active 集合；
6. 任一写入、约束或提交失败时整体回滚。

以下任一情况都必须保留原缓存、原 active 集合和原成功目录时间，不得解释为空目录：网络失败、非成功 HTTP、body 截断、JSON 解析失败、字段校验失败、duplicate code、请求期间认证 userId 变化、active database userId 变化、Room transaction 失败，以及提交前发生应用取消或进程状态不再允许发布。

目录消失项统一保留为 inactive，以消除物理删除与历史引用判断之间的竞态。后续如需清理 inactive Category，必须另行完成设计与数据引用证明，不属于 Task 18。

### 15.4 缓存使用与 UI 安全状态

存在有效缓存时：

- 新增或编辑 Transaction/Budget 只能选择 active 且业务 type 匹配的 categoryCode。
- 目录刷新失败时继续使用有效缓存，显示“分类暂时无法更新”并提供明确重试入口。
- inactive 分类只用于历史展示，不得用于新增或编辑。

不存在有效缓存时：

- 可以进入个人账本外壳，并查看已有且引用完整的安全本地数据。
- 无法取得分类显示名称时只显示“分类暂不可用”，不创建替代 Category，也不把中文名称或猜测 code 写回数据库。
- 禁止新增或编辑 Transaction，禁止新增或编辑 Budget，并提供明确的 Category 重试入口。
- 不显示或暗示“同步成功”。

如果数据库出现违反既定外键或完整性约束的 Category 引用，不得通过创建替代分类、猜测 code 或改写历史记录修复；必须进入受控本地数据错误或对应安全失败状态。

### 15.5 删除既有资源的受限例外

删除既有 Transaction/Budget 不要求其 Category 当前仍为 active，但必须同时满足：

- 当前服务端认证 userId 与 active database userId 一致。
- 目标本地资源真实存在，删除使用资源自身已持久化的 categoryCode，不重新解析名称或猜测 code。
- expectedVersion、remoteId 和曾确认同步证据按正式设计及资源实际状态处理。
- 本地删除占位与 DELETE Outbox 在同一个 Room transaction 中提交或回滚。
- 普通查询、Category 请求失败、非对应 DELETE 或来源未知的 404 均不得被解释为删除成功。

该例外只允许用户删除其已有资源，不允许用 inactive 或缺失 Category 新建、编辑或改挂资源。

### 15.6 UI 与旧生产链删除

- 完成 Transaction/Budget UI 对 UUID、Long 分值、稳定 categoryCode 和实例 Repository 的适配。
- 删除 production source 中全部旧 `AppDatabase`、旧 Entity、旧 DAO、旧 Mapper、旧全局 Repository，以及旧 Long 自增业务 ID和 Float/Double 金额路径。
- Transaction 路由、参数、选择和删除标识统一使用 UUID。
- 只有第 18 节全部最终门禁通过后，才允许从认证根组件开放 personal 账本主界面。
- 主界面只显示已实现的个人账本能力；隐藏 AI、共享账本、添加账本和未实现同步入口。
- 本地写只能显示“待同步”或“仅本机”等已证实状态；在 Push/Pull 尚未实现时不得显示或暗示“同步成功”。
- Task 18 完成不表示远端同步完成、不表示可以发布，也不表示可以合入 `master`。

### 15.7 Cutover Debug 身份保留与 Release 边界

- `.cutover` Debug 后缀至少保留到 Task 18 完整验收以及结果合回 `feature/android-auth` 之后。Task 18 不得删除后缀，也不得在当前模拟器上用 cutover Release APK 或恢复后的 stable 包名覆盖 stable App。
- Task 19～26 可以继续使用隔离的 `com.example.account_book.cutover` Debug 身份，不因 Task 18 完成而失去设备沙箱隔离。
- 正式 Release `applicationId`、签名、升级安装和真实包迁移验证属于原计划 Task 25/26 的干净设备或受控发布验收。在该验收前，禁止把 cutover Release APK 安装到保存有 stable 数据的设备。
- 是否把 Debug 后缀从 `.cutover` 改为长期 `.debug`，留给 Task 25/26 基于发布流程决定；本设计不提前选择，也不授权在 Task 11A～18 改名。

## 16. 账户顺序切换

第一版不提供历史账号列表或快速切换。A 用户退出或锁定后重新认证 B 的唯一允许顺序是：

1. 停止 A 的用户作用域工作，并阻止取得新的 A Repository/DAO 引用。
2. 关闭 A 数据库，等待句柄完全关闭。
3. 销毁 A 的 `UserSessionComponent`、Repository、DAO 和应用可访问的明文密钥引用。
4. 完成 B 的服务端认证并核对凭据归属与 userId。
5. 解包并打开 B 的数据库。
6. 创建仅绑定 B 的 `UserSessionComponent`。

任意步骤失败都不得继续到后一步，不得重新打开 A 作为降级，不得让 A/B 两个数据库同时打开。B 认证失败时保持无活动用户数据库的安全状态。

## 17. 金额表示与转换

- Room Entity、Domain Model、Repository、业务计算、汇总和预算比较统一使用 CNY 分值 Long。
- 用户输入先保留为 String，经严格十进制语法、小数位、范围与溢出验证后转换为 Long；不先转 Float/Double。
- Outbox 的权威业务状态使用 Long 分值。
- 已冻结 wire payload 可以使用规范化十进制字符串，但必须由 Long 分值确定性生成，不能反向依赖二进制浮点。
- 网络 DTO 边界只使用 BigDecimal、规范化十进制字符串或严格 JSON Adapter 与后端 decimal JSON 交互。
- 所有金额语义禁止 Float/Double，包括 Entity、Domain、Repository、Mapper、ViewModel state、输入解析、汇总和格式化前的权威值。
- Compose 布局、动画和非金额图表比例可以使用 Float；这些值不得持久化为金额，不得写入 Domain/Outbox，也不得反向计算权威金额。
- Task 18 的静态检查必须区分非金额 UI Float 与金额 Float，不得用宽泛 allowlist 掩盖金额路径。

## 18. Task 18 最终门禁

Task 18 只有同时满足以下条件才算完成：

1. 新 Schema、`UserDatabaseManager`、认证绑定、Transaction、Budget、Category 和 Outbox 的定向与回归测试全部通过。
2. 正常生产路径无旧持久化类引用；不可通过反射、全局对象、旧 ViewModel 或旧 UI 恢复旧链路。
3. production source 中无 `AppDatabase.getDatabase`。
4. 无任何以 `account_book_db` 创建 Room/SQLite/SQLCipher 的代码；该名称只可出现在专用存在性检测与安全测试中。
5. 无 `fallbackToDestructiveMigration()` 或等价破坏性回退。
6. production 金额路径无 Float/Double；允许的 Float 仅为不可反写金额的 Compose 布局、动画和非金额比例。
7. Transaction 的路由、标识、选择、编辑和删除全部使用 UUID localId，remoteId 保持独立 nullable 字段。
8. Transaction/Budget 本地写与 Outbox 写通过同一 Room transaction 的成功与故障注入证明。
9. 双用户顺序切换通过，证明 A 关闭与密钥引用销毁先于 B 开库，且任何时刻最多一个数据库句柄。
10. 从 Task 11A 到 Task 18 的每个提交均证明旧数据库哨兵内容、长度、mtime 与 SHA-256 零变化，且从未产生 WAL/SHM/journal。
11. JVM、instrumentation、assemble 和模拟器安全启动连续两轮通过；第二轮开始前证明上轮测试数据库、sidecar、包装材料、临时文件和测试 alias 零残留。
12. 未实现 Push/Pull 时，源码、UI、测试和运行结果均不出现“同步成功”或等价承诺；本地变更只表达待同步或仅本机。
13. SQLCipher 4.17.0、AndroidX SQLite 2.6.2、Room 2.6.1 及 Task 08～10 的 NoopTarget、日志、备份、网络与密钥生命周期语义保持不变。
14. backend、Flyway V1～V5、Docker、Redis、AI 与共享账本业务零修改；共享仅保留 Schema 扩展字段且运行入口隐藏。
15. `git diff --check`、秘密扫描、批准范围检查和 cutover 提交历史检查全部通过。
16. stable worktree 仍干净，`feature/android-auth` 的 HEAD 与分支引用仍严格等于固定 SHA。
17. wire-level 契约测试证明 Android 只消费后端实际 `CategoryResponse` 的 `code`、`name`、`type`、`icon`，不依赖或伪造 `userId`、`owner`、`isSystem`。
18. 完整 Category 响应只在整批校验后通过单一 Room transaction 原子发布，任一行或提交失败均无部分可见结果。
19. duplicate code、错误 namespace/type、非法 `user.<UUID>`、空或超长 name、非法 type 和非法 icon 会使整批响应被拒绝。
20. 网络、读取、解析、校验、身份变化、数据库切换、取消或发布中断均保持原缓存、原 active 集合和原成功目录时间。
21. 时间较旧但结构、来源、用户绑定和事务完整性有效的缓存仍可安全使用，同时显示刷新提示与重试入口。
22. 完整目录缺失项只转为 inactive；Transaction、Budget、Outbox 和历史记录对该 categoryCode 的引用全部保持完整。
23. inactive 分类无法用于新增或编辑 Transaction/Budget，但仍能支持历史展示。
24. 无有效缓存时新增和编辑 Transaction/Budget 被阻止，已有且引用完整的安全本地数据仍可查看，且不创建替代 Category。
25. 删除既有 Transaction/Budget 自动测试覆盖第 15.5 节受限例外，并证明本地删除与 DELETE Outbox 原子提交。
26. A 用户的 Category 缓存无法被 B 用户读取、发布覆盖或通过 stale Repository/DAO 访问。
27. Category 获取或发布失败不会产生“同步成功”或等价 UI 事件。
28. merged Debug Manifest 与 APK 实际解析均证明 `applicationId` 为 `com.example.account_book.cutover`，不是只检查 Gradle 源码字符串。
29. Release `applicationId` 与 namespace 仍为 `com.example.account_book`；Debug `namespace` 仍为 `com.example.account_book`。
30. stable 包与 cutover 包可同时存在，安装、启动和 instrumentation cutover 包没有替换、卸载、清除或 force-stop stable 包。
31. 所有 Activity 启动、instrumentation 和 ADB 操作都显式证明目标为 `com.example.account_book.cutover`，安全启动同时核对 Cutover 可见名称。
32. stable 包在 Task 11A～18 中没有任何 ADB 写操作、数据目录访问、数据库操作或 Keystore 操作。
33. cutover 测试资源只存在于 cutover Debug UID 与应用沙箱；每轮结束零残留，且资源归零没有依赖清理 stable 包。
34. `.cutover` Debug 后缀仍保留，cutover Release APK 没有安装到当前保存 stable 数据的模拟器或设备。

Task 18 最终提交 SHA 是继续原计划 Task 19～26 的新实施基线。Task 19 开始前必须在后续执行记录中固定该完整 SHA。Task 18 完成不代表正式发布；后续仍按第 15.7 节保持 Debug 沙箱隔离和 Release 安装禁令。

## 19. 错误处理与回滚边界

- 任一 Task 失败时，只处理或回退该 Task 在 cutover worktree 中尚未验收的增量；不得改变已验收前序提交。
- 禁止修改 stable worktree、移动 stable 分支或恢复旧数据库入口作为修复手段。
- 回滚后仍必须保持可编译、可测试、可安全启动的前一阶段页面。
- 数据库路径、文件前缀、alias、userId 或所有权无法证明时禁止删除任何文件或密钥。
- 错误密钥、损坏密文、Keystore key 缺失或失效时保留原数据库与包装密文，不创建同名明文或替代数据库。
- SQLCipher/Room、认证状态或网络客户端失败时，不得构造匿名用户、固定密钥、内存假数据库或会在正常启动抛异常的占位实现。
- 不通过恢复 `AppDatabase.getDatabase` 或旧全局 Repository 让应用“看起来能运行”。
- 不得通过恢复 stable 包名、安装 cutover Release、覆盖 stable App、清除 stable 数据或访问 stable Keystore 使设备验收“看起来通过”。
- Task 11A～14 的静态安全维护页，以及 Task 15～17 的认证根页面与“账本组件准备中”，是唯一允许的中间运行状态。
- 失败证据只能包含固定错误分类、随机诊断 ID、命令结果和非敏感聚合信息；不得包含 Token、密钥、完整用户数据库路径或账目内容。

## 20. 后续 cutover implementation plan 的约束

后续 plan 必须：

- 以本设计为 Task 11A～18 的阶段边界，不合并、跳过或重排上述任务。
- 为每个 Task 固定开始 SHA、批准文件范围、红灯、最小实现、定向测试、完整回归、安全启动、旧库哨兵、测试资源清理、stable 复核、提交消息和安全停止条件。
- 明确区分正常生产启动、隔离 JVM 测试和隔离 instrumentation，不允许测试能力泄漏到生产入口。
- 固定 Task 11A 第 7.3 节的首次安装顺序，且任何红灯都不得通过安装仍使用 stable `applicationId` 的 cutover APK 建立。
- 包含 merged Debug Manifest `applicationId` 断言和 APK 实际 `applicationId` 解析，不能只扫描 `build.gradle.kts`。
- 包含 stable/cutover package 不同断言、Cutover Activity 启动目标包断言和 instrumentation target package 断言。
- 包含 stable 包零 ADB 写操作检查、stable 与 cutover App 可同时安装证明，以及 stable App 未被 Cutover 安装替换的证明。
- 包含 cutover 测试资源只位于 cutover UID/沙箱且测试后零残留的证明，禁止用清理 stable 包满足该门禁。
- 固定 cutover Release 禁止安装边界，并把正式 Release 身份、签名、升级安装与真实包迁移留给 Task 25/26 的干净设备或受控发布验收。
- 在 Task 18 固定最终 SHA，并把它声明为原计划 Task 19～26 的唯一新实施起点。
- 不把本文或未来 plan 的规划写成已经实现的事实。

在该 plan 通过独立审核前，本设计只提供阶段切换约束，不授权开始 Task 11A。
