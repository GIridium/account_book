# Android 认证架构决策记录

所有条目状态均为“已确认”。未经新的正式设计审核，不得改变。替代方案只记录已拒绝路线。

## ADR-D001：认证门控制应用入口

- 决策：不提供游客模式。认证状态至少包含 `Bootstrapping`、`SignedOut`、`PendingEmailVerification`、`RestoringSession`、`LockedOffline`、`Authenticated`、`FatalLocalDataError`。只有 `Authenticated` 创建主 NavHost、底部导航和用户组件。
- 理由：认证门必须先于导航和数据访问，才能防止 saved state、深链接或 Activity 恢复绕过身份验证。
- 未选：启动即创建主界面后用遮罩覆盖；遮罩不能阻止后台组件打开数据库或页面恢复。
- 追踪：A。

## ADR-D002：冷启动必须联网恢复身份

- 决策：已有登录记录的真正冷启动必须使用 Refresh Token 联网确认身份；无网进入 `LockedOffline` 且不打开用户 Room。已进入主界面后的断网允许继续操作当前用户个人账本。
- 理由：进程内认证证明在冷启动时已丢失，本地数据不能替代服务端身份确认。
- 未选：使用上次 userId 离线解锁；无法证明 Refresh Token、Session 或账号仍有效。
- 追踪：A、B。

## ADR-D003：离线能力限于当前用户个人账本

- 决策：离线允许个人账本查看和 CRUD，变更进入持久化 outbox；认证、密码、退出全部设备、AI 和共享写入必须联网。恢复时先认证、核对用户，再同步。
- 理由：本地个人数据可安全延迟提交，而身份与共享授权需要服务端事实源。
- 未选：离线执行所有功能；会伪造认证结果或越过共享授权。
- 追踪：B、M。

## ADR-D004：离线退出区分锁定与本机退出

- 决策：离线退出对话框提供“锁定应用”（推荐）、“仅从本机退出”和“取消”。本机退出不宣称服务端 Session 已撤销。
- 理由：离线时无法证明服务端撤销成功，必须准确描述安全语义并保护未同步数据归属。
- 未选：离线直接调用退出并显示成功；会产生错误安全承诺。
- 追踪：C。

## ADR-D005：Access Token 仅内存，Refresh Token 用 Keystore 包装

- 决策：Access Token 只驻留进程内存。Refresh Token 使用不可导出的 Keystore AES-GCM 密钥加密，和 deviceId、待验证邮箱一起保存在 no-backup 私有存储。不使用 `EncryptedSharedPreferences`。
- 理由：缩短 Access Token 暴露窗口，并使用平台密钥保护长期凭据。
- 未选：SharedPreferences 明文、数据库保存 Token、已弃用 EncryptedSharedPreferences；均不满足生命周期或维护要求。
- 追踪：D、L。

## ADR-D006：认证密钥与数据库密钥用途隔离

- 决策：Refresh Token 与数据库密钥使用不同 Keystore alias、密文格式和存储记录；认证状态、密钥、数据库和 Token 禁止备份或迁移。
- 理由：限制单一密钥失效或误用的影响范围，避免备份恢复造成密钥与密文错配。
- 未选：单个主密钥包装所有数据；扩大攻击面并使轮换、删除和恢复边界耦合。
- 追踪：D、E。

## ADR-D007：每用户独立 SQLCipher Room

- 决策：每个 userId 使用独立随机数据库密钥和独立加密文件；文件名由安装盐与 userId 哈希生成，同一时刻只打开一个。禁止 `fallbackToDestructiveMigration()`。
- 理由：从文件、连接、DAO 和生命周期各层建立账号隔离，并在错误时安全失败。
- 未选：单库 userId 列隔离；原型 Repository 和 DAO 更容易漏过滤条件，密钥和清除范围也无法按用户分离。
- 追踪：E、P。

## ADR-D008：旧版明文数据库永久隔离到独立导入阶段

- 决策：`account_book_db` 只检查存在性，不打开、读取、上传、归属或自动删除。增加 `LEGACY_ANDROID_DATABASE_DISPOSITION`，并保留 `LEGACY_DEFAULT_USER_REMOVAL`。
- 理由：旧数据没有可信用户归属，自动处理可能跨账号泄漏或造成不可恢复丢失。
- 未选：首次登录自动导入或删除；用户身份与数据归属证据不足。
- 追踪：F。

## ADR-D009：第一版单个人账本并预留 bookKey

- 决策：第一版只有 `bookKey=personal`；隐藏模拟“添加账本”。新 Room 有 `books` 表，所有业务与 outbox 携带 bookKey，未来共享使用 `shared:{remoteId}`。
- 理由：稳定个人账本的同时保留不会破坏主键和同步边界的扩展点。
- 未选：立即实现共享账本；授权、成员、离线写和冲突复杂度超出本阶段。
- 追踪：G、Q。

## ADR-D010：金额以人民币分值 Long 保存

- 决策：第一版仅 CNY；Room 金额使用分值 `Long`，与后端 `BigDecimal/NUMERIC(12,2)` 精确转换，禁止 Float/Double。
- 理由：消除二进制浮点舍入误差并明确溢出与小数位校验。
- 未选：延续 Double/Float；无法保证账务精度。
- 追踪：H。

## ADR-D011：本地 Schema 使用稳定业务键与事务 outbox

- 决策：表至少包含 `books`、`categories`、`transactions`、`budgets`、`sync_operations`。Transaction 以 Android UUID 为 localId、远端 ID 分列；Budget 以 `bookKey + categoryCode` 为业务唯一键；业务写和 outbox 写同事务提交。
- 理由：解耦本地/远端身份，保证离线变更与待同步记录不分叉。
- 未选：复用服务端自增 ID和实体内单一 syncState；无法安全表达离线创建、顺序和冲突。
- 追踪：I。

## ADR-D012：后端只通过 V5 增加稳定分类、幂等和版本

- 决策：只新增 V5，不修改 V1–V4。Category 增加 code 与认证查询；Transaction/Budget 增加 mutation UUID 和 version；创建有用户级客户端 UUID 唯一约束，更新/删除强制 expectedVersion。
- 理由：响应丢失、重复提交和并发编辑必须由服务端事实源确定，而不是客户端猜测。
- 未选：更新失败后盲目 create、last-write-wins、保留无版本写入口；会重复或静默覆盖数据。
- 追踪：J。

## ADR-D013：每用户最多五个有效设备 Session

- 决策：同 deviceId 登录替换旧 Session；第六台设备登录撤销最久未使用 Session；数据库锁与事务保证并发后不超过五个。被撤销 Refresh Token 立即失效，Access Token 仍最多延迟 15 分钟。
- 理由：限制长期凭据攻击面，并保持后端既有无状态 JWT 语义。
- 未选：无限设备或逐请求查 Session；前者扩大风险，后者违反既定 Access Token 无状态边界。
- 追踪：K。

## ADR-D014：认证与业务网络客户端分离并 single-flight refresh

- 决策：AuthApi、BusinessApi 和 refresh client 分离；并发 401 共享一次刷新，每个请求最多重试一次，Authorization 仅发送到可信 origin。Release 只用 HTTPS并关闭 HTTP 日志。
- 理由：防止递归刷新、重复轮换、跨主机泄露和敏感日志。
- 未选：单一通用 Authenticator、通用 POST 重试、BODY 日志；无法满足 Refresh Token 严格轮换语义。
- 追踪：L。

## ADR-D015：同步触发有限、全局 single-flight

- 决策：只在认证恢复、回前台、前台网络恢复和本地变更防抖后触发；同一时间一个同步任务；锁定或关闭时不打开数据库；不使用 WorkManager。
- 理由：第一版需要可预测的生命周期和数据库所有权，避免后台在身份未知时触碰数据。
- 未选：启动即自动同步、每个写操作独立同步、长期后台同步；会造成竞态和错误账号风险。
- 追踪：M。

## ADR-D016：同步 UI 只报告已证实状态

- 决策：离线、正在同步、真正同步成功、部分失败和版本冲突分别呈现；持续失败提供处理入口；状态不只靠颜色；第一版只用 App 内提示。
- 理由：网络恢复或 Token 刷新不等于业务数据已经提交。
- 未选：统一“同步成功”Toast 或系统通知；会误导且增加后台能力范围。
- 追踪：N。

## ADR-D017：完整认证页面与显式依赖组织

- 决策：覆盖登录、注册、验证、重发、忘记/重置/修改密码、LockedOffline、本地数据错误、当前/全部设备退出和清除本机数据。使用 AppContainer、动态 UserSessionComponent 和显式 ViewModel Factory，不引入 Hilt/Koin。
- 理由：所有后端认证语义必须有可恢复 UI；显式生命周期使数据库和用户归属可审计。
- 未选：只做登录页、继续全局 object Repository、引入新 DI 框架；分别遗漏恢复路径、破坏隔离或扩大无关变更。
- 追踪：O、P、Q。

## ADR-D018：幂等重放先于版本冲突，物理删除不保留回执

- 决策：Transaction 更新及 Budget 创建/更新先验证 userId、bookKey 和资源所有权；相同 mutationId 先比较规范化目标状态，一致则返回当前资源且 version 不变，不一致返回 `IDEMPOTENCY_CONFLICT`；只有 mutationId 不同才检查 expectedVersion。Transaction 创建按当前用户范围内唯一 clientTransactionId 比较规范化内容。物理删除不增加 receipt 或 tombstone，第二次删除可返回 404；直接 DELETE 响应证据仅包括原有 204/200，或在同一重新认证 userId、同一 Room、Outbox 已持久化曾确认同步和 remoteId、且 404 明确来自对应 DELETE 时的 404。D020 的完整快照缺失证据是另一条独立完成路径。
- 理由：相同 mutationId 必须先于版本检查，才能安全处理服务端已提交但响应丢失；物理删除后没有资源状态可永久重放，客户端必须分别验证直接 DELETE 响应或完整快照缺失证据，不能把普通 404 或不完整拉取当成功。
- 未选：先检查 expectedVersion、为删除新增服务器回执表、把所有 404 当成功；分别会误拒安全重放、扩大本阶段数据模型或造成跨账号误删。
- 追踪：J、M。

## ADR-D019：Outbox 按实体有序、失败隔离并冻结已发送请求

- 决策：Outbox 使用稳定单调 sequence；同一实体严格有序，冲突或永久失败只阻塞该实体，不相关实体继续。未发送操作可按确定规则合并；一旦可能已发送，operationId、mutationId、expectedVersion 和规范化请求内容不可变。可重试失败退避时复用原请求。
- 理由：既要防止同一实体因乱序破坏版本，也要避免单条坏操作形成整个用户队列的永久队头阻塞。
- 未选：全队列遇错停止、发送后改写 payload 复用 mutationId、自动提高 expectedVersion；会降低可用性或破坏幂等与冲突证据。
- 追踪：I、M。

## ADR-D020：Pull 是当前用户个人账本的全量快照合并

- 决策：在没有 cursor 和删除 tombstone API 的阶段，pull 表示当前已认证 userId 的 `personal` 全量快照。Transaction 与 Budget 分别验收；只有 HTTP 成功、响应体完整读取、完整解析校验、范围确认，且未来分页时所有页面连续完整并确认结束，才允许在当前用户 Room transaction 中 merge。无 pending 的本地 `SYNCED` 缺失项可删除；pending CREATE 保留；pending UPDATE 缺失转远端删除冲突；pending DELETE 只有在 Outbox 已持久化曾确认同步和 remoteId，且该 remoteId 不在对应实体类型和 bookKey 的完整快照中时，才可由独立的完整快照缺失证据完成；所有 CONFLICT 保留。任一实体类型验收失败时不进入该类型 merge，不影响另一个已完整验收的实体类型。
- 理由：只有经过完整性验收的快照才能证明缺失；按实体类型隔离验收既可识别另一设备物理删除，又能避免截断、解析失败或部分成功被误当空集合，并保护尚未提交或冲突中的本地数据。
- 未选：只 upsert 不处理缺失、按快照清空重建、不完整响应也执行缺失删除、一个实体类型失败时把它当空结果；分别会留下陈旧副本或造成批量、本地工作与跨类型数据丢失。
- 追踪：I、M。

## A–Q 覆盖索引

| 需求组 | ADR |
| --- | --- |
| A | D001、D002 |
| B | D003 |
| C | D004 |
| D | D005、D006 |
| E | D006、D007 |
| F | D008 |
| G | D009 |
| H | D010 |
| I | D011、D019、D020 |
| J | D012、D018 |
| K | D013 |
| L | D014 |
| M | D015、D018、D019、D020 |
| N | D016 |
| O | D017 |
| P | D007、D017 |
| Q | D009、D015、D017 |
