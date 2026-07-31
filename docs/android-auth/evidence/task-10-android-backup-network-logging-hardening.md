# Task 10 Android 备份、网络与日志安全证据

- 日期：2026-07-31
- 分支：`feature/android-auth`
- 开始 HEAD：`9d0455dfecdedb1e78b13cd196171bb47edc259b`
- 范围：只实施 WS-04 / Task 10；Task 11 未开始。

## 开始门禁与红灯

开始时工作区干净，当前 HEAD 与要求一致；Task 08、Task 09 提交均为当前 HEAD 的祖先。`emulator-5554` 为 `device`，型号 `sdk_gphone64_x86_64` / `Pixel_9_Pro_XL(AVD)`，API 35，ABI `x86_64`。适用规则、正式设计、Android 认证文档、实施计划 Task 10 及 Task 08/09 证据均已完整复核。

在修改生产配置前加入策略测试并取得有效红灯：7 tests、7 failures、0 errors、0 skipped。失败分别证明：

- Debug/Release 合并 Manifest 仍为 `allowBackup=true`、`usesCleartextTraffic=true`，且没有 Network Security Config 与生产 Application 安全入口；
- 两套备份 XML 没有实际排除项，最终 APK 也没有可验证的 fail-closed 规则；
- `RetrofitClient` 使用 `HttpLoggingInterceptor.Level.BODY`；
- 完整 production Kotlin 树中存在 18 处把原始异常、动态 ID 或 cause 交给 Logcat 的调用；
- 没有类型受限的安全诊断 logger，也没有生产 `NoopTarget` 初始化顺序门禁；
- SQLCipher 错误密钥、损坏密文与开库失败没有专门 Logcat 契约测试。

红灯输出和本证据均未记录真实 Token、密钥、数据库内容或受控测试值。

## Manifest、备份与数据提取

正式 Manifest 现在同时设置：

- `android:allowBackup="false"`；
- `android:usesCleartextTraffic="false"`；
- `android:networkSecurityConfig="@xml/network_security_config"`；
- 注册 `AccountBookApplication` 作为 Debug/Release 共用生产初始化入口。

防御性规则没有 `include`：

- legacy `backup_rules.xml` 对 root、file、database、sharedpref、external 及四个 device-protected domain 共 9 个 domain 全部排除 `.`；
- Android 12+ `data_extraction_rules.xml` 在 Cloud Backup 与 device-to-device transfer 两个分支分别对同样 9 个 domain 排除 `.`，共 18 个排除项。

因此凭据密文、包装后的数据库密钥、install/device identity、待验证邮箱、每用户数据库及其 WAL/SHM/journal、其他包装材料和可关联用户文件都被整体排除。策略同时依赖 Manifest 禁止位、legacy 规则和 Android 12+ 双分支规则，不只依赖 no-backup 目录默认行为。

`ManifestSecurityPolicyTest` 解析 Debug/Release merged Manifest，并使用 SDK `aapt2` 解析最终 Debug/Release APK 的已编译 XML。Release 资源优化会改变物理文件名，测试先从最终 APK resource table 解析实际路径，再读取编译 XML，未退化为源码字符串检查。最终断言为：两种构建均 `allowBackup=false`、全局 cleartext=false；备份排除数为 9/18；无 include。

## 网络策略

主 Network Security Config 只有 `cleartextTrafficPermitted=false` 的 base config。Debug 资源 overlay 仍保持全局 false，只在一个精确 domain-config 中允许：

- `10.0.2.2`
- `localhost`
- `127.0.0.1`
- `::1`

四项均为 `includeSubdomains=false`。最终 Release APK 没有 domain-config、调试地址、局域网网段、wildcard 或明文回退；Debug 最终 APK 只有上述四项，没有 `192.168.*`、`10.*` 或任意地址放行。

`ApprovedOriginPolicy` 只接受标准 443 端口的 HTTPS origin；Debug 额外只接受四个固定 loopback origin 的 8080 端口。userinfo、路径、query、错误端口、非本机 HTTP、局域网 IP、混淆/整数/后缀 host 均返回固定 `UNAPPROVED_ORIGIN`。当前没有批准的正式 HTTPS origin，因此 Release `RetrofitClient` 固定返回 `APPROVED_HTTPS_ORIGIN_REQUIRED`，不虚构域名且不回退 HTTP。没有提前实现 Task 13 的客户端拆分、Bearer 注入或重定向处理。

## 生产日志与范围扩展日志修复

`AccountBookApplication.onCreate` 的第一项安全动作是 `Logger.setTarget(NoopTarget())`，在 `super.onCreate()` 与网络初始化前执行。完整 production Kotlin 扫描同时证明生产代码尚无 `System.loadLibrary("sqlcipher")` 或 `SupportOpenHelperFactory` 调用，因此不存在更早的 native load、factory 或开库路径。没有启用 `cipher_log`、`cipher_profile`、SQL 参数或数据库内容日志。

生产 HTTP BODY/HEADERS logger 已删除。新增 `SafeDiagnosticLogger` 的调用面只接受固定 `DiagnosticCategory`；内部每次生成新的 UUID，唯一输出形状为 `<FIXED_CATEGORY> diagnosticId=<UUID>`。API 不接受 Throwable、任意 message、entityId、userId、remoteId、localId 或上下文字段，也不保存原异常引用。

按追加授权精确替换 18 处不安全日志：

- `BudgetRepository`：3 处；
- `TransactionRepository`：9 处；
- `MainViewModel`：6 处。

三份业务文件的 diff 除 import 与这 18 个日志表达式外，没有改变 API/DAO 调用、catch 范围、异常吞吐或传播、返回值、UI state、协程调度、重试路径或业务接口。完整 JVM 回归通过，提供行为零变化的执行证据。

`SecretLoggingPolicyTest` 遍历完整 `app/src/main/java` Kotlin 树，不忽略目录或使用宽泛 allowlist；它拒绝直接 Log 调用、Throwable 参数形状、`exception.message`/`e.message` 插值、`printStackTrace`、动态 ID、Authorization/Token/验证码/密码/密钥/路径/账目内容以及 BODY/HEADERS HTTP logging。合成恶意样例证明扫描器能发现每一种形状。确定性失败测试把随机 canary、实体 ID 和完整测试路径放入异常后，只观察到固定分类与合法 UUID，不包含任何 canary。

## SQLCipher Logcat instrumentation

Task 10 定向 instrumentation 1/1 通过。用例先验证生产 Application 的日志策略已安装，随后才加载 `libsqlcipher.so`。它在专属测试 no-backup 目录中使用 `account_book_test_` alias 包装随机数据库密钥，并覆盖：

- 正确密钥创建加密 Room 数据库与 DAO 写入；
- 错误密钥开库失败，原数据库 SHA-256 不变；
- 独立损坏密文开库失败，损坏文件 SHA-256 不变；
- 一般开库失败，原数据库 SHA-256 不变；
- 三次失败只输出 `SQLCIPHER_WRONG_KEY`、`SQLCIPHER_CORRUPT_CIPHERTEXT`、`SQLCIPHER_OPEN_FAILED` 加各自随机 UUID；
- 全量 Logcat 不含随机 passphrase、错误密钥、测试业务值、可关联文件名、完整数据库/测试目录路径、测试 alias 或其他密钥材料；
- 每轮结束精确删除 DB、WAL、SHM、journal、包装密文、临时文件和测试 alias。

完整 instrumentation 连续运行两轮，每轮 4 tests、0 failures、0 errors、0 skipped。第二轮每个安全测试在新建任何资源前断言：上一轮专属目录不存在且 `account_book_test_` alias 集合为空；每轮 `@After` 再次断言清理完成。Task 08 SQLCipher smoke 2 tests、Task 09 Keystore test 1 test 与 Task 10 Logcat test 1 test 均保持通过。

## 命令与最终结果

从 `android/` 执行：

```powershell
.\gradlew.bat processDebugMainManifest processReleaseMainManifest assembleDebug assembleRelease
.\gradlew.bat testDebugUnitTest --rerun-tasks
.\gradlew.bat connectedDebugAndroidTest
.\gradlew.bat connectedDebugAndroidTest
.\gradlew.bat :app:dependencyInsight --dependency sqlcipher-android --configuration debugRuntimeClasspath
.\gradlew.bat :app:dependencyInsight --dependency androidx.sqlite --configuration debugRuntimeClasspath
.\gradlew.bat :app:dependencyInsight --dependency room-runtime --configuration debugRuntimeClasspath
```

- Task 10 定向 JVM 最终：13 tests、0 failures、0 errors、0 skipped。
- 完整 JVM：28 tests、0 failures、0 errors、0 skipped。
- Debug/Release Manifest processing：成功。
- `assembleDebug`、`assembleRelease`：成功；Debug APK 18,979,680 字节，Release unsigned APK 15,136,060 字节。
- 完整 instrumentation 第一轮：4/4；第二轮：4/4；两轮均 0 failures、0 errors、0 skipped。
- 解析版本：SQLCipher Android 4.17.0；AndroidX SQLite、sqlite-android、sqlite-framework 2.6.2；Room 2.6.1。

## 保护范围结论

- Task 09 的 alias、AAD、purpose、`ABES` 密文格式、原子发布、`PUBLISH_UNCERTAIN` 与 Access Token 不持久化语义均未修改。
- 未读取、打开、删除或迁移旧 `account_book_db`；未实现每用户 Room Schema、Keystore 数据库装配或 Task 11。
- backend、V1～V5 migration、Docker、数据库、Redis、AI、共享账本、后端文档和后端 TLS 均零修改；未调用真实 SMTP。
- 本地 `.gradle`、`build`、APK、测试报告和 `local.properties` 不进入提交。
- `git diff --check` 通过；不 push、不 merge、不 amend 既有提交。
