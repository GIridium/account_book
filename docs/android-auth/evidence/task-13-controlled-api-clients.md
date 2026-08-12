# Task 13 — 受控认证与业务 API 客户端证据

日期：2026-08-12
任务基线：`50606d6eb5969e3f7770ea4a591a31dbe4de049f`
分支：`feature/android-auth-cutover`

## 交付范围

本任务新增三个彼此独立的 OkHttp 客户端和固定 Retrofit API：

- public-auth client 只承载 `PublicAuthApi` 的 6 个公开认证端点，绝不添加 Bearer；
- authorized client 同时承载 `ProtectedAuthApi` 的 4 个受保护认证端点和 9 个 `BusinessApi` 端点，只从注入的进程内 provider 读取 Access Token；
- refresh client 只承载 `POST /api/auth/refresh`，不添加 Bearer、不安装 Authenticator、不进入自动重试或自动 refresh 链。

三个客户端均关闭 HTTP/HTTPS redirect 和连接失败重试，设置有限 connect/read/write/call timeout，且不安装 HTTP 日志拦截器。API 不暴露任意 `@Url`、手工 Authorization 参数或原始 Request 入口。旧 `ApiService`、`RetrofitClient` 与 `NetworkTransaction` 未删除、未改动、未接到新客户端；新客户端也未接入维护页或旧网络链路。

## 红灯与 Release 策略冲突

生产类型尚不存在时，计划中的 20 个 Task 13 网络测试连同 6 个 `ManifestSecurityPolicyTest` 在 `compileDebugUnitTestKotlin` 前置失败，代表输出包括：

- `Unresolved reference 'api'`、`Unresolved reference 'client'`、`Unresolved reference 'v5'`；
- `No parameter with name 'releaseHttpsOrigins' found`；
- 旧 `ManifestSecurityPolicyTest` 仍断言 Release 默认接受任意 HTTPS，与新安全要求冲突。

用户明确授权 `ManifestSecurityPolicyTest.kt` 作为 Task 13 唯一范围扩展。更新后该文件证明：默认 Release allowlist 为空时任意 HTTPS 均 fail closed；只在测试参数中传入的 `.invalid` HTTPS allowlist 可接受精确 scheme、host 与 effective port；未批准 HTTPS、端口变化、相似域和子域均拒绝。既有 Manifest fail-closed、备份/数据提取排除、Stable/Cutover 包身份、Debug-only loopback cleartext、Release 无 Debug host 等断言均保留且继续通过，没有放宽其他安全语义。

## 认证契约与 Authorization 边界

`ApiSeparationTest` 固定并验证 11 个真实后端认证契约：

- 公开：register `201 + UserResponse`；verify-email/login `200 + AuthTokenResponse`；resend-verification/forgot-password `202 + GenericAcceptedResponse`；reset-password `204` 无 body；
- 受保护：me `200 + UserResponse`；logout/logout-all `204` 无 body；change-password `200 + AuthTokenResponse`；
- 独立 refresh：`200 + AuthTokenResponse`。

测试同时逐项核对固定方法、路径、请求 JSON 字段集、响应 DTO 字段集和状态码。public-auth 与 refresh 的请求均无 Authorization；受保护请求只在 token 合法且实际 URL 与批准 origin 精确一致时得到 `Bearer`。缺失、空白、含空白/控制字符或已带 `Bearer ` 前缀的 token 均在发网前固定分类失败。任一客户端发现调用方预置 Authorization 时都会拒绝，而不是透传、覆盖或静默删除后继续发送。

`ApprovedOriginPolicy` 的 Release 默认 allowlist 为空。调用方必须显式提供并通过验证的 HTTPS origin；生产默认值、BuildConfig、Manifest 和资源中均没有 `.invalid` 或占位生产域名。Debug HTTP 仍只允许：

- `http://10.0.2.2:8080/`
- `http://localhost:8080/`
- `http://127.0.0.1:8080/`
- `http://[::1]:8080/`

origin 比较覆盖 scheme、host 和 effective port；LAN、其他端口、相似域、未批准子域、userinfo、path、query、fragment 均拒绝。301/302/307/308 作为普通非成功响应返回，测试证明 Location 未收到第二个请求，且保护不依赖 OkHttp 的跨主机 Header 行为。

## Business V5、金额 wire 与错误响应

`BusinessApi` 覆盖当前后端 5 个 Transaction、3 个 Budget 和 1 个 Category 端点。Transaction/Budget request、response、DELETE query、UUID、Long version、nullable 字段与日期时间字段均按后端真实字段定义；Category 严格只有 `code/name/type/icon`，没有伪造 `id/userId/owner/isSystem`。

金额在 Android DTO 中只暴露 `Long` cents：`amountCents`、`limitCents`、`spentCents`。`MoneyWireAdapter` 仅在短生命周期 wire 转换中使用 `BigDecimal`，输出确定性的普通十进制且不使用科学计数法；输入精确转为 cents，不舍入。测试覆盖 1 分、尾零、0、最大 `9,999,999,999.99`，并拒绝超过两位小数、指数、负数、溢出、字符串、NaN 和 Infinity。Task 13 Kotlin 文件静态扫描没有金额 `Float`/`Double`。

`ApiErrorParser` 对 body 最多读取 16 KiB，区分 400/401/403/404/409/429/5xx；HTTP status 与 body.status 不一致、缺失/类型错误/重复/未知字段、重复 field error、空 body、截断 JSON 和超限 body 均返回受控拒绝。204 不解析 body；5xx 只暴露固定 `SERVER_ERROR`；429 只接受受控非负十进制整数 Retry-After。解析器不记录原始 body、Throwable、Token 或敏感值。

## 测试、构建与设备验收

- Task 13 网络测试：20/20；`ManifestSecurityPolicyTest`：6/6；定向合计：26/26。
- 完整 Debug JVM：66 tests、0 failures、0 errors、0 skipped。
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest`：全部成功。
- 实际 Debug APK：`com.example.account_book.cutover`，label `Account Book Cutover`。
- 实际 Release APK：`com.example.account_book`，label `account_book`；只构建，未安装。
- 实际 test APK：`com.example.account_book.cutover.test`，target `com.example.account_book.cutover`；namespace 保持 `com.example.account_book`。
- 设备：`emulator-5554`，`sdk_gphone64_x86_64`，API 35，ABI `x86_64`。
- 只以 `install -r` 安装 Cutover Debug，以 `install -r -t` 安装 test APK；两条命令退出码均为 0。完整 Cutover instrumentation 连续两轮均 11/11。

冷启动只启动 `com.example.account_book.cutover/com.example.account_book.MainActivity`，前台组件精确匹配。UI hierarchy 显示“安全升级进行中”和维护说明，clickable 节点为 0，账目、预算、AI、共享账本、添加账本和底部导航入口命中为 0。现有 instrumentation 以 UID TrafficStats、数据库目录快照、哨兵快照和进程 Logcat 证明正常维护启动零网络、零数据库打开、零旧 DAO/Repository 初始化、零业务入口；最终目标进程 22 行 Logcat 对 Token、认证 Header、验证码/密码、数据库名称/完整路径、Room/SQLite/SQLCipher、认证/Category API、业务值和原始异常的禁止模式命中均为 0。新客户端未接入应用入口，因此没有真实服务调用。

## 冻结、哨兵与静态门禁

Task 12 跨任务旧库哨兵在构建、安装、两轮 instrumentation 和冷启动前后保持：

| 属性 | 最终值 | 变化 |
| --- | --- | --- |
| SHA-256 | `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355` | 0 |
| 长度 | 40 bytes | 0 |
| mtime | `1785651825805`（`2026-08-02 06:23:45.805044776 +0000`） | 0 |
| WAL/SHM/journal | 0/0/0 | 0 |

除哨兵主文件外，测试数据库、sidecar、包装密文、临时文件、测试目录和 test alias 均归零；两轮完整 instrumentation 的 setup/teardown 均再次证明 alias 零残留。Room schema 仍为 version 1、identity hash `916fdd90fdf6306ed4e1581514c15919`、JSON SHA-256 `0a8c647da9eeb8bf6453766afebe68cafea94eb3cabbffdb97325d25aea5140b`；SQLCipher 4.17.0、AndroidX SQLite 2.6.2、Room 2.6.1 均未变化。

Stable 包只执行批准的 `pm list packages`、`pm path` 和 `dumpsys package` 只读 metadata 查询；规范化 metadata 前后 SHA-256 均为 `d95cdb1bc50f98a8258b3952d55d95eb2021245cd44ded08a9048e905a0ef939`。Stable Git 分支 `feature/android-auth`、HEAD/ref `d84fcb673aad75e2dee31aeda13bf140eb653711` 与干净状态均未变化，未启动、覆盖、force-stop、instrument、清除、卸载或读取 Stable 数据。

最终精确范围、Kotlin-only、金额类型、production origin、API 逃逸入口、秘密扫描、构建产物未入 Git 与 `git diff --check` 均通过。未修改 Gradle、Manifest、资源、Application、MainActivity、旧网络文件、后端、Flyway、V1～V5 或 Room schema；未操作 Docker、PostgreSQL、Redis、SMTP 或真实 API；未安装 Release，未 push、merge、rebase、reset 或 amend。Task 14 未开始。
