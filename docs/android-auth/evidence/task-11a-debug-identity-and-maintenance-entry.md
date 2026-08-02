# Task 11A Debug 身份隔离与安全维护入口证据

- 日期：2026-08-02
- 分支：`feature/android-auth-cutover`
- `TASK_BASE_SHA`：`d058e82c0244b8383b4761b156631d6796ce47ba`
- `EXECUTION_DESIGN_SHA`：`08c4cb891cab202a9c82251858aaf028f6b9fdcf`
- 本文件所在 Task 11A 提交：执行 `git log -1 --format=%H -- docs/android-auth/evidence/task-11a-debug-identity-and-maintenance-entry.md` 取得
- 范围：只完成 Task 11A；Task 11 未开始。

## 恢复门禁与受保护范围

暂停恢复时确认：Cutover HEAD 仍等于 `TASK_BASE_SHA`，分支为 `feature/android-auth-cutover`，无 upstream、staged 为 0，工作区只有 Task 11A 批准的 8 个未暂存路径。Stable 工作区保持 `feature/android-auth`，HEAD 与 `refs/heads/feature/android-auth` 均为 `d84fcb673aad75e2dee31aeda13bf140eb653711`，工作区干净。

设备写操作前只读确认 `emulator-5554` 为唯一明确目标且状态为 `device`。所有后续设备命令均显式使用该 serial；没有使用默认设备。

## Debug、Release 与 test 身份

首个 Android 修改只包含 Debug `applicationIdSuffix = ".cutover"` 和 Debug `app_name` overlay。主 namespace、Release applicationId 与正式名称均未改变。

merged Manifest、实际 APK 与 `ManifestSecurityPolicyTest` 共同证明：

| 产物 | applicationId / package | label / target |
| --- | --- | --- |
| Debug APK | `com.example.account_book.cutover` | `Account Book Cutover` |
| Release APK | `com.example.account_book` | `account_book` |
| test APK | `com.example.account_book.cutover.test` | target `com.example.account_book.cutover` |
| namespace | `com.example.account_book` | `AccountBookApplication` 与 `MainActivity` 仍使用该代码命名空间 |

Release APK 只构建和解析，从未安装。首次 Cutover 安装前，逐行完整字符串匹配证明 `package:com.example.account_book` 存在、`package:com.example.account_book.cutover` 不存在。Stable 安装由任务外受控流程预先完成；Task 11A 没有安装、覆盖、启动、停止、清除、卸载、instrumentation、run-as 或访问 Stable 沙箱。

Cutover Debug APK 使用 `install -r` 安装，test APK 使用 `install -r -t` 安装，两条命令分别取得退出码 0 与 `Success`。安装后逐行完整字符串匹配证明 Stable、Cutover 和 test 三个完整包名均存在；instrumentation 精确为：

```text
instrumentation:com.example.account_book.cutover.test/androidx.test.runner.AndroidJUnitRunner (target=com.example.account_book.cutover)
```

## 旧入口红灯与维护页

生产修改前的 `CutoverEntrypointIsolationTest` 为 1 test、1 failure，失败信息同时列出：

- `AppDatabase.getDatabase`
- `TransactionRepository.init`
- `BudgetRepository.init`
- `AccountBookApp(`

最小实现只从 `MainActivity.onCreate` 删除上述旧数据库、Repository 与业务导航运行入口，并改为渲染静态 `MaintenanceScreen`。旧业务 composable 仅作为不可达编译遗留保留。转绿后的静态测试证明 `onCreate` 只进入维护页，维护页不包含旧数据库、Repository、Retrofit、NavHost、导航控制器、Compose effect 或点击入口。

设备上的维护页定向测试最初发现测试断言把导航文案“账本”作为子串，从而误匹配合法维护文案“账本组件正在升级”。只在批准的测试文件中把单字导航项改为完整文本匹配，业务短语继续采用子串匹配；重建并重新以 `-r -t` 安装身份不变的 test APK 后，定向测试 1/1 通过。

维护页显示“安全升级进行中”和账本组件升级说明；无首页、账本、AI、我的、记账、添加账本、共享账本、交易记录、本月预算或可点击隐藏入口。

## 构建、JVM 与 instrumentation

恢复后的最终无安装门禁结果：

- `CutoverEntrypointIsolationTest`：1/1；
- `ManifestSecurityPolicyTest`：6/6，并继续覆盖 Task 10 的 Manifest、备份、网络与 APK 编译资源安全断言；
- 完整 Debug JVM：30 tests、0 failures、0 errors、0 skipped；
- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest`：成功；
- `git diff --check`、批准范围与秘密扫描：通过。

设备结果：

- serial：`emulator-5554`；AVD：`Pixel_9_Pro_XL`；型号：`sdk_gphone64_x86_64`；API 35；ABI `x86_64`；
- 首次冷启动只显式启动 `com.example.account_book.cutover/com.example.account_book.MainActivity`，前台 Activity 精确属于 Cutover；
- 对同次冷启动的实际 Cutover 进程读取 22 行 Logcat，Token、密钥、验证码、旧数据库名、SQLite、SQLCipher、HTTP client/API、原始异常等禁止模式命中 0；
- `CutoverMaintenanceEntryInstrumentedTest`：1/1；
- `LegacyDatabaseSentinelInstrumentedTest`：初始 1/1、完整套件后复核 1/1；
- 完整 Cutover instrumentation：6 tests、0 failures、0 errors、0 skipped。

Task 11A 的 Activity 启动测试使用 Cutover UID 的 `TrafficStats` 在维护页启动前后比较 UID 收发字节，结果零变化；同时哨兵内容、长度、mtime 与 sidecar 零变化。结合静态入口测试，正常维护路径没有打开 Room、SQLite、SQLCipher、旧数据库或新用户数据库，没有初始化旧 DAO/Repository，也没有发起 refresh、认证、Category 或业务 HTTP。

## 跨 Task 旧库哨兵

`LegacyDatabaseSentinelInstrumentedTest` 只在 Cutover Debug UID 沙箱创建受控 `account_book_db` 字节哨兵；若文件已存在则只接受固定测试内容，不覆盖、不重建、不 touch。未记录或暴露完整数据库路径。

| 属性 | 初始采样 | 完整 instrumentation 后采样 |
| --- | --- | --- |
| SHA-256 | `be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355` | 相同 |
| 长度 | 40 bytes | 相同 |
| mtime | `1785651825805` | 相同 |
| `-wal` | 0 | 0 |
| `-shm` | 0 | 0 |
| `-journal` | 0 | 0 |

该主文件保留给 Task 11～18，未清理。除此之外，Task 08～10 instrumentation 的精确 `@Before`/`@After` 门禁继续通过：测试数据库及 WAL/SHM/journal、包装密文、临时文件、专属测试目录和 `account_book_test_` alias 均按各自批准前缀清理并断言为零；完整套件 6/6 证明清理断言未失败。

## Stable 前后对比与范围结论

安装前后只使用 `pm list packages`、`pm path` 和批准的 `dumpsys package` 字段读取 Stable metadata。规范化摘要的 SHA-256 前后均为：

```text
f1b0bce08104e7cfea0a55b22d74978cd5313a3f5b6f07a7c70831ba7c17556d
```

Stable metadata 零变化；Stable Git HEAD、分支引用与工作区也零变化。

本 Task 未定义新 Room schema、未创建 UserDatabaseManager、未接认证/业务 API、未读取或迁移任何旧数据。未安装 Release，未操作 Stable 包或 Stable 沙箱，未修改 backend、V1～V5、Docker、PostgreSQL、Redis、SMTP、AI 或共享账本；未 push、merge 或 amend。Task 11 尚未开始。
