# Android 认证实施基线证据

## 1. 执行身份与范围

- 执行日期：2026-07-24
- 分支：`feature/android-auth`
- Task 01 开始 HEAD / `IMPLEMENTATION_BASE_SHA`：`8d21a92a8d7bfaeb1d2e0588e70bd955b350972d`
- `DESIGN_SHA`：`91a722836d2b25feac7620f3d6054939f0fe8fc5`
- `git merge-base --is-ancestor DESIGN_SHA IMPLEMENTATION_BASE_SHA`：退出码 0
- 开始工作区：干净
- 本文件所在 Task 01 提交：执行 `git log -1 --format=%H -- docs/android-auth/evidence/implementation-baseline.md` 取得
- 执行边界：只完成实施计划 Task 01；未开始 Task 02

已按当前 HEAD 复核根目录与后端 `AGENTS.md`、`README.md`、`docs/architecture.md`、Android 认证正式设计、`docs/android-auth/` 全部项目记忆文档和实施计划。正式设计、`DECISIONS.md`、`INVARIANTS.md`、`TEST_MATRIX.md` 与实施计划均未修改。

## 2. Git 与受保护范围

### 2.1 DESIGN 到 IMPLEMENTATION 的差异

命令：

```powershell
git diff --name-status 91a722836d2b25feac7620f3d6054939f0fe8fc5 8d21a92a8d7bfaeb1d2e0588e70bd955b350972d
```

观察结果只有：

```text
A  docs/superpowers/plans/2026-07-21-android-authentication-and-user-data-implementation-plan.md
```

### 2.2 V1～V4 checksum

| 文件 | Git blob | SHA-256 |
| --- | --- | --- |
| `backend/src/main/resources/db/migration/V1__Init_Schema.sql` | `2241764b03909892ff77ba29a24aa97e008293bf` | `e17f2ae69051320f89d320f557a207182ea21caea9aec43b75d92879d8108dc3` |
| `backend/src/main/resources/db/migration/V2__Add_Income_Categories.sql` | `a8f969d244a23b35aa0e7e76bf09283165d35575` | `4f04f0d1712dd91f12e111bded324bdf8f1791a052cd7394553035fb38500456` |
| `backend/src/main/resources/db/migration/V3__Add_Budget_Table.sql` | `3e95c62524b1c1c30697949df5687204e8bb2a80` | `37351a160e49abc196e1b47b72214858ec8a271cddb4f327d5e619e073c4c4de` |
| `backend/src/main/resources/db/migration/V4__Add_Authentication_Schema.sql` | `4650d23c7c5b9c83e182ebc085f7f92aa35979fc` | `c8bab8856c660f2bea65502a97c257a69e9528451ff5a048d32130ace609d9fc` |

### 2.3 受保护文件状态

| 文件 | Git blob | DESIGN→IMPLEMENTATION 是否变化 |
| --- | --- | --- |
| `compose.yaml` | `649ef5d04057af3416397a97cf70372f08c492e9` | 否 |
| Android 认证正式设计 | `f3b6de05f2d3b7ebafff68136c1bde83d58dd2d7` | 否 |
| `docs/android-auth/DECISIONS.md` | `51bc440ddd1465ced895f2a7dda34706e9350912` | 否 |
| `docs/android-auth/INVARIANTS.md` | `032cc1cb86098526593bcb4f72e33050ecfb19d3` | 否 |
| `docs/android-auth/TEST_MATRIX.md` | `7cd488cd047bbf21d27442b1b2a320b940901d43` | 否 |
| 实施计划 | `ec1141c611a5d81c915560ca3bc959f3f4cfad44` | 是；它是 DESIGN 后唯一新增文件 |

### 2.4 错误门禁自测

- 把 `DESIGN_SHA` 最后一位改成错误值后执行祖先检查：退出码 128，门禁按预期失败。
- 在系统临时文件中复制 V1，向副本加入仅供自测的注释后比较 Git blob：不匹配，门禁按预期失败。
- 自测前后真实 V1 Git blob 均为 `2241764b03909892ff77ba29a24aa97e008293bf`。
- 自测结束后临时副本已删除，工作区保持干净；未修改任何真实 migration。

## 3. 当前 Android 原型事实

只读源码检查观察到：

- `android/app/src/main/java/com/example/account_book/data/local/AppDatabase.kt:41` 仍使用旧明文数据库名 `account_book_db`。
- `MainActivity.kt:92-94` 在 Activity 启动时打开 `AppDatabase` 并初始化 Transaction/Budget Repository。
- `TransactionRepository.kt:17`、`BudgetRepository.kt:14` 和 `RetrofitClient.kt:8` 仍为全局 `object`。
- `RetrofitClient.kt:11` 仍硬编码 `http://10.0.2.2:8080/`。
- `AndroidManifest.xml:8` 仍设置 `usesCleartextTraffic=true`。
- `MainActivity.kt:120` 仍直接构造主 `NavHost`。

本轮没有连接 Android 设备，因此没有检查设备上是否实际存在旧数据库文件；这里只记录源码可验证事实，未打开、读取、上传或删除任何 `account_book_db`。

## 4. Android 基线

### 4.1 工具链与设备环境

- Java：Oracle Java 21.0.9 LTS
- Gradle：8.13
- Gradle Launcher JVM：21.0.9
- Kotlin：2.0.21
- 操作系统：Windows 11 amd64
- SDK 路径来自 `local.properties` 的 `sdk.dir` 键；只读取该键，未读取其他本地配置
- Android SDK platform 36：存在
- Android build-tools：存在
- platform-tools / `adb`：存在
- emulator：存在
- cmdline-tools：未配置
- AVD：`Pixel_9_Pro_XL`
- `adb devices -l`：无已连接 emulator/device
- 本轮未运行 `connectedDebugAndroidTest`；Task 08/24 执行前必须启动兼容 AVD 或连接设备

### 4.2 JVM 单元测试

从 `android/` 执行：

```powershell
.\gradlew.bat testDebugUnitTest
```

- 退出码：0
- 首次结果：`UP-TO-DATE`

为确保结果来自本轮实际执行，补充执行：

```powershell
.\gradlew.bat testDebugUnitTest --rerun-tasks
```

- 退出码：0
- Gradle 结果：`BUILD SUCCESSFUL`
- 实际执行任务：25
- tests：1
- failures：0
- errors：0
- skipped：0
- 非阻断编译警告：`Theme.kt` 的 `statusBarColor` API 和 `BudgetProgressBar.kt` 的旧 `LinearProgressIndicator` overload 已弃用

### 4.3 Debug APK

从 `android/` 执行：

```powershell
.\gradlew.bat assembleDebug
```

- 退出码：0
- Gradle 结果：`BUILD SUCCESSFUL`
- APK：`android/app/build/outputs/apk/debug/app-debug.apk`
- APK 存在：是
- 大小：10,777,484 bytes
- SHA-256：`49e3bdfdf857afe5b161dc29506c096830cebfaf3f9fba083742a319c43e8cba`

## 5. 后端数据库安全门禁

### 5.1 环境变量与目标

只检查存在性，未记录或输出值：

- `TEST_DB_URL`：存在
- `TEST_DB_USERNAME`：存在
- `TEST_DB_PASSWORD`：存在

在内存中完成的目标断言均通过：

- JDBC scheme 为 PostgreSQL
- host 为 loopback
- 端口为 15433
- 数据库为 `account_book_test`
- 用户为 `account_book_test`

后端 Gradle 子进程显式清除 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`，没有使用 `DB_*`。

### 5.2 空 Compose env-file 与服务归属

- 在系统临时目录创建显式空文件，长度为 0，不位于仓库，不含秘密。
- 首次 Compose config 被安全阻止：`compose.yaml` 即使只选择测试服务，也要求插值 `POSTGRES_DEV_PASSWORD`。
- 临时文件在该次尝试的 `finally` 中删除；该次尝试没有启动容器。
- 安全重试仅在当前进程内把 `POSTGRES_TEST_PASSWORD` 映射为已存在但不回显的测试密码，并给 `POSTGRES_DEV_PASSWORD` 设置随机、不可回显、不会用于启动开发服务的占位值。
- 显式 project：`account_book_migration`
- 只执行 `up -d postgres-test`
- Docker label filter 证明 project 与 service 分别为 `account_book_migration`、`postgres-test`
- 端口绑定：`127.0.0.1:15433`
- `postgres-test`：healthy
- 使用测试密码对 `account_book_test` 执行只读 `SELECT 1`：成功
- `postgres-dev` 在检查时已处于运行状态，但不是本 Task 启动；本 Task 没有连接、重启或读取该服务
- 两次显式空临时 env-file 均已删除，无残留
- 没有读取仓库 `.env`，没有删除或重建 volume，没有执行 Flyway clean/repair

### 5.3 Flyway 前安全顺序

源码核验结果：

1. `@PostgresIntegrationTest` 激活 test profile，并导入 `TestDatabaseSafetyConfig`。
2. test profile 的 datasource 只引用 `TEST_DB_URL`、`TEST_DB_USERNAME`、`TEST_DB_PASSWORD`。
3. `TestDatabaseSafetyConfig` 提供 `FlywayMigrationStrategy`。
4. 该 strategy 先调用 `TestDatabaseTargetValidator`，验证 loopback、15433、`account_book_test` 和测试用户名。
5. 随后通过当前 datasource 查询并验证实际 `current_database()`。
6. 只有上述检查通过后才调用 `flyway.migrate()`。

## 6. 后端完整基线

从 `backend/` 执行：

```powershell
.\gradlew.bat test
```

- 退出码：0
- 首次结果：`:test UP-TO-DATE`

为确保结果来自本轮实际执行，在相同安全边界内补充执行：

```powershell
.\gradlew.bat test --rerun-tasks
```

- 退出码：0
- Gradle 结果：`BUILD SUCCESSFUL`
- 实际执行任务：6
- JUnit XML suites：30
- tests：137
- failures：0
- errors：0
- skipped：0
- `postgres-test` 最终状态：healthy
- 残留 `auth_migration_%` / `android_sync_%` 临时 schema：0
- 邮件测试通过 `TestAuthConfiguration` 注入 `FakeEmailSender`，未连接真实 SMTP
- 未使用 `postgres-dev`、`DB_*`、真实 `.env`、Flyway clean/repair 或 volume 删除/重建
- 非阻断警告：当前构建使用了 Gradle 9.0 将不再兼容的 deprecated Gradle features；本基线仍固定 Gradle 8.13

## 7. Task 01 结论

- Android unit：通过
- Android assembleDebug：通过
- 后端完整测试：通过
- 数据库安全门禁：通过
- 受保护 migration/design/compose：未修改
- 临时测试资源：无残留
- Task 01：满足完成条件
- Task 02：未开始；是否进入由后续独立任务决定
