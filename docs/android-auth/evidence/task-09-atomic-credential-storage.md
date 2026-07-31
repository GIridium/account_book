# Task 09 用途隔离 Keystore 与原子凭据存储证据

- 日期：2026-07-31
- 分支：`feature/android-auth`
- 开始 HEAD：`1147fbf1a01625d25be25148601899d1c4c2861a`
- Android 工程：`D:\project\AndroidProject\account_book_migration\android`
- 范围：只实现 Task 09 安全存储原语与测试；Task 10 未开始。

## 用途隔离与密文格式

生产 Keystore 使用不可导出的 256-bit AES 密钥、`AES/GCM/NoPadding`、随机化加密和每次由 Android Keystore/Cipher 生成的新 IV；不要求锁屏、生物识别或用户认证。用途固定隔离如下：

| 用途 | alias 范围 | cipher type | AAD |
| --- | --- | --- | --- |
| Refresh 凭据 | Refresh 专属 v1 alias | `0x11` | Refresh 专属固定 v1 域 |
| 数据库密钥包装 | database-key 专属 v1 alias | `0x21` | database-key 专属固定 v1 域 |
| install/device identity | install-identity 专属 v1 alias | `0x31` | install-identity 专属固定 v1 域 |
| 待验证邮箱预留 | pending-email 专属 v1 alias | `0x41` | pending-email 专属固定 v1 域 |

测试 alias 只能通过 `SecurityAliases.testSpec` 创建并统一以 `account_book_test_` 开头。Instrumentation 只使用测试 spec；未创建、读取或删除生产 alias。用途之间不共享 alias、AAD 或 cipher type，解密没有回退路径。

`ABES` 密文封装为严格大端二进制格式：magic、cipher type、format version、purpose、保留字节、IV 长度、ciphertext/tag 长度、IV、ciphertext/tag。解析在分配变长缓冲区前先验证总长度、版本、用途、type、IV 长度、ciphertext/tag 长度和剩余字节数；未知版本、错误用途/type、超长、截断、尾随垃圾和篡改均安全失败。

公开给调用方的异常消息只有固定分类：`INVALID_FORMAT`、`PURPOSE_MISMATCH`、`KEY_UNAVAILABLE`、`CRYPTO_FAILURE`、`IO_FAILURE`、`PUBLISH_UNCERTAIN`、`OWNER_MISMATCH`。异常消息不包含 Token、密钥、明文、alias 或完整路径，也不附带可能泄露路径的底层 cause。

## 原子文件发布

`AtomicEncryptedFileStore` 的生产路径由 `Context.noBackupFilesDir/security` 工厂固定，并校验 canonical parent。发布过程在同一 no-backup 文件系统中完成：

1. 创建唯一临时文件；
2. 分块完整写入；
3. `flush()`；
4. 文件描述符 `sync()`；
5. 关闭临时文件；
6. 使用 API 21 已支持的 `android.system.Os.rename` 原子替换；
7. 对父目录执行 `Os.fsync`；
8. `finally` 清理仍存在的临时文件。

实现从不先删除旧正式文件，也未无条件调用 API 26+ 文件 API。发布前失败固定返回 `IO_FAILURE` 并保留旧密文；原子替换已经完成但结果无法证明时返回 `PUBLISH_UNCERTAIN`，文件只可能是完整新值，不会是半写值。

JVM 故障注入覆盖：临时文件创建失败、部分写入后失败、`flush()` 本身失败、文件 `fsync()` 本身失败、rename 前失败、replace 本身失败、replace 后结果丢失、父目录 `fsync()` 失败，以及旧文件存在时新写失败。所有发布前失败均保留旧值可读并清除临时文件；replace 后两种不确定失败均只观察到完整新值。精确清除 Refresh 文件不会删除 device identity 文件。

## CredentialStore 与 deviceId

- `CredentialStore` 只持久化 Refresh Token 与规范 UUID userId 的归属记录；Access Token 没有持久化 API 或文件。
- Refresh 明文记录与外层密文都严格解析；读取时必须匹配 expected userId。返回对象只提供 defensive copy，不暴露内部可变明文字节。
- 保存与轮换只有在加密密文完成原子替换后才返回成功。本任务不发布 Access Token；Task 14 必须在该成功返回后才能发布新 Access Token。`IO_FAILURE` 或 `PUBLISH_UNCERTAIN` 均不会被报告为保存成功，也没有旧 Token 回退结果；服务端已可能轮换时调用方必须进入重新登录状态。
- 应用拥有的临时 Token/凭据明文数组在加密或解码复制完成后清零；不声称 JVM/ART 中绝对不存在历史副本。
- `DeviceIdentityStore` 使用 `SecureRandom` 生成 RFC 4122 version 4/variant 2 的安装级 UUID，使用 install-identity 专属密钥包装并原子保存在 no-backup 文件。新组件实例读取相同值；精确删除测试存储后生成新值。不读取 Android ID、硬件 ID、广告 ID或其他可迁移标识。
- 未使用 `EncryptedSharedPreferences`、明文 `SharedPreferences`、`BuildConfig` secret；未保存密码、验证码、完整认证请求或响应。

## 红灯、JVM 与构建

先加入计划内四组 JVM 测试。生产实现尚不存在时，定向 `testDebugUnitTest` 在 `compileDebugUnitTestKotlin` 因 `SecurityAliases`、`KeystoreAesGcm`、`AtomicEncryptedFileStore`、`CredentialStore` 和 `DeviceIdentityStore` 缺少符号而失败，确认测试确实依赖新实现。

实现完成后从 `android/` 运行：

```powershell
.\gradlew.bat testDebugUnitTest --rerun-tasks
.\gradlew.bat assembleDebug
```

- JVM：15 tests，0 failures，0 errors，0 skipped；其中 Task 09 为 14 tests，Task 08 dependency smoke 为 1 test。
- `assembleDebug`：成功。
- APK：`android/app/build/outputs/apk/debug/app-debug.apk`，18,557,193 字节。
- Task 08 固定依赖复核：SQLCipher Android 4.17.0；AndroidX SQLite、sqlite-android、sqlite-framework 2.6.2；Room 2.6.1。未修改版本 catalog 或 Gradle 依赖。

## 真实 Keystore 与连续两轮 instrumentation

- adb serial：`emulator-5554`
- adb 状态：`device`
- 型号：`sdk_gphone64_x86_64` / `Pixel_9_Pro_XL(AVD)`
- API：35
- ABI：`x86_64`

首次定向设备测试在真实 Keystore 加密初始化处返回 `CRYPTO_FAILURE`。复核发现启用 `randomizedEncryptionRequired` 的 Android Keystore 会拒绝调用方指定加密 IV；实现改为由 Keystore/Cipher 生成随机 IV，再把实际 IV 写入密文头。JVM 测试继续证明同一明文连续加密产生不同封装。

最终先通过定向 Task 09 instrumentation 1/1，再连续两次运行：

```powershell
.\gradlew.bat connectedDebugAndroidTest --rerun-tasks
```

两轮各为 3 tests，0 failures，0 errors，0 skipped；每轮包含 Task 08 SQLCipher smoke 2 tests 和 Task 09 Keystore 测试 1 test。第二轮 Task 09 `@Before` 在执行任何新建动作前断言：上轮测试目录不存在、`account_book_test_` alias 集合为空，因此不是“先清理再推定无残留”。每轮 `@After` 删除测试 alias 和专属 no-backup 测试目录并再次断言为空；任一清理失败都会使测试失败。

真实设备断言包括：

- Android Keystore 创建、AES-GCM 加解密、组件重建后读取；
- Refresh、database-key 与 install-identity 用途隔离；
- 错误 alias 不会隐式创建新 key，错误 AAD、用途和篡改密文安全失败；
- 删除测试 Refresh key 后原密文保持逐字节不变且不可解，不创建替代 key、明文文件或替代凭据；
- deviceId 在组件重建后稳定；
- 临时文件为零，测试目录只曾出现两个预期 `.enc` 文件；
- Logcat 未出现受控 Refresh marker、数据库密钥 marker、待验证邮箱 marker、deviceId 或完整测试目录路径；Refresh 与 deviceId 密文也不包含对应明文，源码没有安全存储日志调用。

## 范围结论

- 未修改业务 UI、认证状态机、网络认证、Room Schema、旧 `account_book_db`、Task 08 证据或 Task 10 备份/网络策略。
- backend、V1～V5、Docker、`compose.yaml`、SQLCipher/SQLite/Room 版本均未改变。
- 本地 Gradle/build 产物不进入提交；没有读取或打开旧数据库。
