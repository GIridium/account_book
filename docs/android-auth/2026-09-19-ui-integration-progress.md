# Android UI 接入阶段进度（2026-09-19）

本文件记录用户授权的阶段交付，区分当前代码实现、已有验证记录和仍未知的结果。此次交付不是 Release、生产发布或全部功能验收关闭。原历史报告保留，不以本文倒改历史结论。

## 当前实现

Android 手写源码使用 Kotlin，界面使用 Jetpack Compose；后端为 Kotlin + Spring Boot，持久化使用 PostgreSQL/Flyway。Android 继续使用每用户 SQLCipher Room、受控 Retrofit/OkHttp client、原子 Outbox 与前台 Push/Pull，没有改回匿名全局数据库。

| 范围 | 当前实际行为 | 边界 |
| --- | --- | --- |
| 认证 | 登录、注册、邮箱验证、找回/重置密码、安全凭据和账户生命周期已有正式调用链；本阶段调整认证页视觉与品牌素材 | UI fixture 的按钮和页面切换不能证明真实认证成功 |
| 首页 | 个人收支概览、最近账目、记一笔入口及必要的同步状态提示；可滚动 | 读取当前活动用户数据，不展示共享账本汇总 |
| 账本 | 唯一真实账本为 `personal`，显示名“日常账本”；可进入明细并新增、编辑、删除、筛选 | 共享筛选显示“暂未开放”；不能创建真实第二账本 |
| 日期与表单 | 新增默认业务日期按 `Asia/Shanghai` 计算；可选日期，编辑保留原日期；提交通过正式 Repository 保存，成功后进入个人账目列表 | 本地保存成功不等于服务端确认；日期是业务日期，不是上传时间 |
| 预算 | “我的”进入个人分类预算，支持新增、编辑、删除，展示当前月支出和预算进度；前台检查月份切换 | 非共享预算；统计入口不是预算管理入口 |
| 统计 | 基于当前用户本地账目，支持日期区间，展示收入、支出、结余、日均支出、每日趋势、分类汇总和明细 | 本地汇总不等于新建服务端统计 API；未同步数据也可能进入本机统计 |
| 我的 | 账户摘要及重试、预算、当前账本、数据更新问题、账户安全与退出操作 | 账户摘要网络状态和本地数据状态分别处理 |
| 刷新与同步 | 下拉刷新复用已有同步入口，结束后重新读取当前用户 Room；“我的”同时刷新账户摘要；本地写入、恢复前台及前台网络恢复请求同一同步协调器 | 不承诺后台、进程被杀后自动同步，不提供实时推送 |
| 离线与冲突 | 本地业务写入与 Outbox 原子提交，离线状态、持久失败与冲突有对应 UI；问题列表及冲突详情继续走正式处理链路 | 离线提示和刷新动画不是服务端落库证据 |
| AI | 五导航之一，显示“AI 财务助手 / 暂未开放” | 没有正式 AI 提供商、后端 AI 服务或自动记账能力 |

五导航顺序为 **首页、账本、AI、统计、我的**。代码中的 `ProductDestination.BUDGETS` 当前标签和页面为“统计”，预算从“我的”进入。

## 正式 Cutover、Preview 与 fixture

- 正式业务入口由 `MainActivity` 进入 `PersonalBookRoot`，绑定当前认证用户组件；Debug applicationId 为 `com.example.account_book.cutover`。本文中的“正式”指业务调用链，不表示正式发布。
- `BookManagementPreviewHost` 的日常、家庭、情侣账本，以及新建/编辑账本、成员编辑和示例账目，只使用 Compose 内存状态。关闭或重建 Preview 后不承诺保留，不调用真实共享 API，不写当前用户 Room/Outbox，也没有成员授权语义。
- `android/ui-fixture` 是独立应用模块，applicationId 为 `com.example.account_book.uifixture`，复用认证页、主题与素材用于视觉检查。它不是已登录的 Cutover，也不能作为账户、同步或后端验收证据。
- 共享模型或名称在代码中存在，不代表多账本生命周期、邀请、成员权限或同步已实现。正式入口不接入多账本 Preview 操作。

## 验证记录与结论

| 来源/事项 | 当前可写入的结论 | 不可外推的结论 |
| --- | --- | --- |
| 本轮文档核对 | 已只读核对导航、业务根入口、日期表单、ViewModel、预算/统计、Preview、fixture 构建配置和清理实现；执行文档差异与链接检查 | 未重新运行 Android/后端完整测试、设备 E2E 或服务端数据查询 |
| 用户真机最终验收 | 用户最终确认本阶段真机实际人工覆盖范围验收通过，并授权阶段交付；此前“基本符合预期”为较早反馈 | 当前交接没有逐项人工操作清单，不补造交易新增、编辑、删除或服务端核对步骤；不代表全部页面、异常、离线、多设备和服务端状态逐项验收完成 |
| 新增/编辑自动化尝试 | 按阶段交接，自动化新增/编辑及服务端核对因设备空间/崩溃被打断，之后用户人工基本确认 | 未完成的自动服务端核对不能记为通过；人工基本确认不补齐逐笔服务端证据 |
| 滚动问题 | 按阶段交接，滚动问题已修复并有设备覆盖；当前代码可见首页、表单及列表的滚动处理 | 设备 UI 覆盖不能证明服务端数据正确，也不是所有设备布局全覆盖 |
| BUG-02 | 清理实现已存在；据阶段交接，清理资格定向测试通过；验证与清理的并发验收尚未正式完成 | 既不能继续描述为“尚无清理实现”，也不能将全部 BUG-02 关闭 |
| Task 25 及后续历史体验报告 | 保留当时基线、测试数和结论，可查原文 | 历史绿灯不是当前未提交 UI 工作树的全量测试结果 |

BUG-02 当前 `AuthenticationStateCleanupBatch` 使用一小时截止时间，选择待验证候选后再次检查清理资格，再删除关联 challenge 和用户；`Bug02PendingVerificationCleanupIntegrationTest` 提供资格及业务归属保护场景。本轮只核对源码，未运行该测试；“通过”来自阶段交接，不能改写为本轮独立验证。正式并发验收仍需覆盖验证与清理竞争的结果及归属保护。

另保留一项独立历史数据边界：据历史交接，曾在 `postgres-test` 报告清理 100 个待验证用户，其中仅 1 个可归属于当轮，另外 99 个归属未知，未见恢复结果报告。本轮未独立核验数量、归属或恢复状态；该历史事件不是此次用户人工操作造成的结论，也不能被此次“基本符合预期”反馈消除。不得据此推断生产数据损失或恢复完成。

前述文档核对未运行全量测试，也未启动后端、数据库、邮件或设备操作；未读取秘密配置或清理数据。其后授权的交付前修复和定向验证如下，不替代历史记录或设备验收。

### 交付前四项修复与定向验证（2026-09-19）

- `Bug05AccountSummaryInstrumentedTest` 补齐预算、账本管理回调，以实际按钮点击和计数断言验证本地操作；保留原账户加载、失败、重试及请求计数断言。生产 `ProfileScreen` 恢复精确错误文案“账户信息暂时无法加载。”，没有为回调添加空默认值。
- 趋势选择保存日期标识；区间变化后仅定位同一日期，日期不存在时不显示选择。Canvas 对空点集、无效宽度和无效选择索引安全处理，单点绘制在有效绘图区中间。
- 点击和绘图共用左右边界，按最近实际点取整，超出边界的点击钳制到首末点；单点、空列表及非有限/无效宽度有定向覆盖。
- 每日趋势改为先按日期一次聚合，再生成包含首尾的完整日期序列；逐日聚合成本由 O(days × transactions) 降为 O(transactions + days)，既有筛选和明细排序成本另计。继续使用 Long 分值与 checked addition，保留 pending-delete 排除、总额、结余和按完整天数计算的日均；没有缩小日期范围或加入后台缓存。

实际验证证据保存在本机 `android/app/build/pre-delivery-fixes/20260919-115018/`（忽略的构建产物，不作为仓库长期证据依赖）：

| 验证 | 实际结果 |
| --- | --- |
| 起始状态 | HEAD `74bb7b1c7028641c80e2c7ffe765a0e15afe1469`；保存起始源码 SHA-256、Git 状态及本轮文件差异 |
| 红灯 `red.log` / `red-results` | 将原选择状态和点击公式抽为生产调用的纯 helper 后运行 `StatsChartSelectionTest`：6 tests，5 failures；明确暴露旧索引、日期错配、末端命中及单点无效宽度问题 |
| 中间编译 `green.log` | 新增测试错误地对普通 Transaction 类调用 `copy`，编译失败；已改成通过测试工厂传入 syncState，保留失败日志 |
| 绿灯 `green-final.log` / `green-results` | 定向 `StatisticsPresentationTest` 7/7、`StatsChartSelectionTest` 6/6，共 13 tests，0 failures、0 errors、0 skipped |
| 生产与测试编译 | `:app:compileDebugKotlin` 通过；`:app:compileDebugAndroidTestKotlin` 编译所有 instrumentation Kotlin 源码通过，未发现额外旧签名编译阻断；存在其他测试文件的既有弃用/可空性警告 |

运行命令为 `:app:testDebugUnitTest --tests com.example.account_book.ui.business.StatsChartSelectionTest --tests com.example.account_book.ui.business.StatisticsPresentationTest :app:compileDebugAndroidTestKotlin`。未执行全量 JVM、instrumentation、真机人工操作、后端或联调环境操作；编译 instrumentation 不等于执行其 UI 断言。

残余风险：完整日期序列和 Canvas 点绘制仍为 O(days)，超长日期范围仍可能造成内存占用和主线程卡顿；此次没有限制日期范围、降采样或引入后台缓存。图表交互已有纯逻辑回归，尚未补充本轮设备触摸/视觉验收。

### 恢复交付准备边界

用户最终授权基于其真机实际人工覆盖范围的验收通过；本次恢复交付仅整理文档、素材来源、明确候选文件及有限隐私/秘密扫描，不运行构建、测试、设备、数据库或邮件操作。上述 13/13 定向测试及 instrumentation 源码编译通过为既有修复阶段结果，不能写成恢复阶段重新执行。

远程同仓库 HTTPS 只读核验已由主 agent 完成：`feature/android-auth` 不存在，远程 `master` 为 `01ea4563f146d9a2b9b517bfd1a4903910efc0a7`；该基线已 fetch 到本地 `FETCH_HEAD`，当前 HEAD 相对基线包含 53 个提交，已对这 53 个提交涉及的全部历史 blob 做有限秘密/隐私扫描。扫描未发现私钥、常见访问令牌、JWT 或凭据 URL；敏感字段命中均归入测试/文档占位或测试账号上下文，具体值不写入记录。候选工作树也完成有限扫描，二进制为用户品牌素材、Lottie、图标及既有构建资产。SSH 22/443 推送仍被阻断，HTTPS 推送尚未执行；本机交付清单和扫描结果只保存在忽略的构建目录，不构成仓库文档的外部证据依赖。

## 本机固定联调环境说明

以下仅记录该开发机已有日期录入验收环境，不是通用部署步骤或生产要求。文档核对只读取其 `Environment.ps1` 和本地 README，没有执行脚本，也没有读取 `config.xml`、凭据或运行日志。

| 项目 | 本地说明记录值 |
| --- | --- |
| 环境目录名 | `date-entry-20260916`（位于当前 Windows 用户 LocalAppData 下的 `AccountBookAcceptance`） |
| 管理脚本 | `Environment.ps1` |
| 数据库 | `postgres-test`，`127.0.0.1:15433/account_book_test` |
| Schema | `acceptance_date_20260916_01` |
| 后端 | 本机 `8080`，使用该环境保存的固定 jar；重启脚本不重新构建 |
| 本地邮件 | Mailpit，SMTP `127.0.0.1:1025`，Web `localhost:8025` |
| 定时清理 | 该环境说明中 `AUTH_CLEANUP_CRON` 与 `AUTH_RATE_LIMIT_CLEANUP_CRON` 均为 `-` |

本地说明不是当前运行状态证明。本轮未核实服务是否在线、固定 jar 是否匹配当前源码、数据库内容或实际环境变量值。该环境禁用清理，因此不能用它证明 BUG-02 定时任务已验收。邮件仅限 Fake/mock 或本地 Mailpit；不连接真实 SMTP。仓库文档不依赖个人绝对路径、未纳入版本管理的运行产物或设备截图作为可复核证据。

## 历史文档差异

- 根 `AGENTS.md` 仍写有“Android 认证接入和 AI 功能不得写成已经实现”。当前代码和既有 Cutover 记录已支持 Android 认证实现；AI 仍未实现。本轮按用户明确要求记录这一差异，不修改 AGENTS。
- `docs/architecture.md` 对旧 AI 示例及 Cutover 不暴露 AI 入口的描述已落后于本阶段五导航代码；当前 AI 入口仅显示未开放。`docs/backend-architecture.md` 的旧模拟回复描述也不应当作当前 Cutover 行为。
- 历史验收报告中的四页导航、旧分支/基线及测试结论保留其历史含义，不代表当前五导航界面。本文与根 README 提供当前阶段说明，不修改历史报告。

## 素材来源

现有素材来源记录见 [brand_asset_sources.txt](../../android/app/src/main/res/raw/brand_asset_sources.txt)：用户提供的品牌 PNG 与 Lottie、Google Material outlined 图标及相应许可说明。此记录不推断用户素材的作者或公开再分发许可。

Launcher 沿用用户提供的 1254×1254 品牌 PNG；按本次交接提供的转换说明，前景缩放为 350×350 并居中放置在 432×432 画布中，另有各密度 launcher PNG。来源说明已记录该派生关系；本轮不重新设计或生成图标，也不扩大用户素材的许可声明。

## 后续顺序与发布边界

1. 真实多账本：明确数据模型、账本生命周期、API、用户归属及同步契约，再将 Preview 交互接入真实业务。
2. 共享成员与权限：明确邀请、角色、访问控制、移除成员后的数据处理及跨设备一致性，不能直接将 Preview 的成员文本框当作实现。
3. AI：确认提供商、后端边界、密钥管理、限流、超时、费用、脱敏以及记账前确认，再开放 AI 导航能力。

BUG-02 并发验收及未完成服务端核对仍保留为待补证据，不因进入后续设计而自动关闭。公开发布前还须完成 `LEGACY_ANDROID_DATABASE_DISPOSITION`、`LEGACY_DEFAULT_USER_REMOVAL` 和生产配置/部署等既有门禁。本阶段不代表 Release 安装验证或发布就绪。

## 可复核源码与历史记录

- [正式业务根入口](../../android/app/src/main/java/com/example/account_book/ui/business/PersonalBookRoot.kt)、[五导航](../../android/app/src/main/java/com/example/account_book/ui/business/ProductDestination.kt)、[ViewModel](../../android/app/src/main/java/com/example/account_book/ui/MainViewModel.kt)
- [日期表单](../../android/app/src/main/java/com/example/account_book/AddTransactionScreen.kt)、[统计计算](../../android/app/src/main/java/com/example/account_book/ui/business/StatisticsPresentation.kt)、[预算界面](../../android/app/src/main/java/com/example/account_book/ui/business/BudgetScreen.kt)
- [真实账本列表](../../android/app/src/main/java/com/example/account_book/ui/business/BookScreen.kt)、[多账本 Preview](../../android/app/src/main/java/com/example/account_book/ui/business/BookManagementPreview.kt)、[独立 fixture 配置](../../android/ui-fixture/build.gradle.kts)
- [清理实现](../../backend/src/main/kotlin/com/example/app/service/AuthenticationStateCleanupBatch.kt)、[清理资格测试](../../backend/src/test/kotlin/com/example/app/auth/Bug02PendingVerificationCleanupIntegrationTest.kt)
- [Task 25 历史验收](evidence/final-acceptance.md)、[历史体验整改记录](evidence/android-product-experience-remediation.md)、[原 BUG 交接](2026-09-02-android-bug-remediation-handoff.md)
