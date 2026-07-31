# Task 08 Android 依赖与 SQLCipher 设备基线

- 日期：2026-07-31
- 分支：`feature/android-auth`
- 开始 HEAD：`d43831d48c351cfe16fb070a555c579ad916e4eb`
- Android 工程：`D:\project\AndroidProject\account_book_migration\android`
- 范围：只建立 Task 08 依赖、测试和设备基线；Task 09 未开始。

## 官方 Release、Tag 签名与 Maven artifact

- 官方 Release/Tag：<https://github.com/sqlcipher/sqlcipher-android/releases/tag/v4.17.0>
- 发布页记录 v4.17.0 于 2026-07-08 发布，对应提交 `ae57a61`。
- GitHub 显示该 Tag 使用提交者的 verified signature，签名者为 Nick Parker，GPG key ID 为 `2F87304808D40CEC`。
- Maven 坐标固定为 `net.zetetic:sqlcipher-android:4.17.0`，Gradle 解析 variant 的 `libraryelements` 为 `aar`。
- Gradle 从 Maven Central 实际解析的 `sqlcipher-android-4.17.0.aar` 大小为 4,007,507 字节，SHA-256 为 `44fc40c33d1de597c8339072a71fa0ff20e12d01ab352d6abe4ad5df668ead94`。
- 上述 SHA-256 与 Maven Central 的 `sqlcipher-android-4.17.0.aar.sha256` 完全一致。
- AAR 包含 `armeabi-v7a`、`arm64-v8a`、`x86`、`x86_64` 四个 ABI 的 `libsqlcipher.so`；当前模拟器使用 `x86_64`。
- 未加入或解析旧 `net.zetetic:android-database-sqlcipher`。

## 4.17.0 passphrase 持有与开库语义

核验的官方 v4.17.0 源码：

- `SupportOpenHelperFactory.java`：<https://github.com/sqlcipher/sqlcipher-android/blob/v4.17.0/sqlcipher/src/main/java/net/zetetic/database/sqlcipher/SupportOpenHelperFactory.java>
- `SupportHelper.java`：<https://github.com/sqlcipher/sqlcipher-android/blob/v4.17.0/sqlcipher/src/main/java/net/zetetic/database/sqlcipher/SupportHelper.java>
- `SQLiteOpenHelper.java`：<https://github.com/sqlcipher/sqlcipher-android/blob/v4.17.0/sqlcipher/src/main/java/net/zetetic/database/sqlcipher/SQLiteOpenHelper.java>

可验证结论：

1. `SupportOpenHelperFactory` 以 `this.password = password` 保存调用方传入的原始 `byte[]` 引用，不创建副本。
2. `create()` 把同一引用传给 `SupportHelper`；`SupportHelper` 再把同一引用传给 `SQLiteOpenHelper`，后者以 `mPassword = password` 持有。
3. 构造 factory/helper 不会立即开库。实际开库延迟到首次 `getWritableDatabase()` 或 `getReadableDatabase()`。
4. `close()` 关闭并清空数据库句柄，但保留 `mPassword`。同一个 helper 后续重开连接仍使用该数组。
5. 因此，传给 factory 的数组在首次开库前以及任何可能的关闭后重开期间都不能清零。Task 11 应向 factory 交付一个新分配的专用副本；其他应用临时数组可在交付后清零，但 factory 持有的副本只能在最终关闭且确认不再重开后清零。
6. 该结论只描述应用可控制的引用生命周期，不声称 JVM/ART 绝对不存在历史内存副本。

## 依赖解析

在 `android/` 运行：

```powershell
.\gradlew.bat :app:dependencyInsight --dependency sqlcipher-android --configuration debugRuntimeClasspath
.\gradlew.bat :app:dependencyInsight --dependency androidx.sqlite --configuration debugRuntimeClasspath
```

计划中的根项目命令没有 root `debugRuntimeClasspath`，因此使用等价的 `:app:dependencyInsight`。

- SQLCipher 最终且唯一解析为 `net.zetetic:sqlcipher-android:4.17.0` AAR。
- AndroidX SQLite 最终解析为 `androidx.sqlite:sqlite:2.6.2`，其 `sqlite-android` 与 `sqlite-framework` 同样统一为 2.6.2。
- Room 2.6.1 原本请求的 SQLite 2.4.0 由明确固定的 2.6.2 进行冲突解析，没有传递依赖把批准版本替换为其他版本。
- Room 仍为 2.6.1，Kotlin 2.0.21、AGP 8.12.2、Gradle 8.13、Retrofit 2.9.0 和 OkHttp 4.12.0 均未升级。

## 红灯与转绿

依赖加入前：

- `testDebugUnitTest --rerun-tasks` 因 `kotlinx.coroutines.test` 和 MockWebServer 缺少符号而失败。
- `compileDebugAndroidTestKotlin --rerun-tasks` 因 SQLCipher、Room testing 和 navigation testing 缺少符号而失败。

依赖加入后：

- `testDebugUnitTest --rerun-tasks`：1 test，0 failures，0 errors，0 skipped。
- `assembleDebug`：成功。
- Debug APK：`android/app/build/outputs/apk/debug/app-debug.apk`，18,524,425 字节。
- JDK：Oracle JDK 21.0.9。
- Gradle：8.13。
- Android：compileSdk 36、targetSdk 36、minSdk 24。

## 模拟器与 instrumentation

- adb serial：`emulator-5554`
- adb 状态：`device`
- AVD/型号：`Pixel_9_Pro_XL(AVD)` / `sdk_gphone64_x86_64`
- API：35
- ABI：`x86_64`

`connectedDebugAndroidTest --rerun-tasks` 最终结果：2 tests，0 failures，0 errors，0 skipped。

第一次 instrumentation 构建在测试执行前因 Maven Central 下载 `opencensus-proto` 时 TLS handshake 中断；没有产生设备测试结果。保持仓库和版本不变重试后成功，未降级或更换依赖。

`SqlCipherFactorySmokeTest` 的已通过断言：

- 在 `System.loadLibrary("sqlcipher")`、factory 创建和开库前执行 `Logger.setTarget(NoopTarget())`。
- `libsqlcipher.so` 在 API 35/x86_64 成功加载。
- Room 2.6.1、AndroidX SQLite 2.6.2 和 SQLCipher Android 4.17.0 能组合运行。
- 测试专用加密数据库成功创建，文件头不等于明文 SQLite header。
- 正确密钥关闭后可以重新打开，并通过测试 DAO 写入、按 ID 查询和重开后查询。
- 错误密钥无法打开；失败前后主密文 SHA-256 不变，没有覆盖或创建明文替代数据库。
- 截断后的密文副本无法打开；失败后损坏文件仍保留且 SHA-256 不变。
- Logcat 扫描未发现测试 passphrase marker、测试业务值或两个完整测试数据库路径。
- 测试未设置 `cipher_log`、`cipher_profile`、SQL 参数日志或数据库内容日志。
- 测试数据库名只允许 `task08_*.db`；`@After` 精确删除对应 DB、WAL、SHM 和 journal。测试通过说明清理没有失败。Gradle 随后卸载测试目标包，外部 `run-as` 返回 unknown package，因此没有把卸载后的目录枚举误记为独立清理证据。
- 未打开、读取或删除旧 `account_book_db`。

## 范围结论

- Android 业务 UI、认证状态机、现有 Repository 和生产数据库代码未改变。
- 未实现 Keystore、CredentialStore、每用户 Room、登录页面或 Task 09 内容。
- backend、V1～V5、`compose.yaml` 和后端文档未改变。
- 本地 Gradle/build 产物不进入提交。
