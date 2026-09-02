# Android 产品界面与认证体验修复验收证据

- 日期：2026-09-02
- 分支：`feature/android-auth`
- `DESIGN_SHA`：`46fed692f0e3311c5cfd8eb3f5e0a6d5026f143a`
- `IMPLEMENTATION_BASE_SHA`：`099130d205101e558ec04bcee28687d95009880b`
- Task 09 开始 HEAD：`325e5726e925abde91ec5e95bf3403ff6afc8540`

## 完成范围

Task 02～08 已分别提交字段校验、单页找回密码、四页产品导航、首页与账目、预算、同步展示和体验安全测试。Task 09 不修改生产行为，只补齐五个用户授权的既有认证测试文件、修正用户授权的真实 E2E 首页标题断言，并同步最终证据。

最终产品入口为“首页、账目、预算、我的”。AI、共享账本和添加账本不可达。业务 UI 只连接匹配认证 owner 的 `UserSessionComponent`、每用户 SQLCipher Room、新 Repository、Long cents 和现有 Outbox；没有恢复旧 `account_book_db`、旧全局 Repository、旧 Entity/DAO/Mapper、Float/Double 权威金额或过渡 UI。

## Task 09 测试补强

用户授权的五个既有测试文件新增 14 个测试方法：

- JVM 7 项：严格 6 位 ASCII 验证码、确认密码、202/429 独立门禁、非法 `Retry-After`、5xx 正文隔离、截断响应和网络失败。
- instrumentation 7 项：空确认密码错误语义、合法验证码的统一 challenge 失败文案、合法 429 倒计时与零新增请求、5xx/传输失败安全提示、两类 401 完全一致、注册冲突/5xx 错误分层，以及登录请求级错误分层。

首次 JVM 编译红灯为新增测试方法推断出 nullable `Unit`，将测试签名明确为 `Unit` 后修复。Compose 中间红灯分别来自滚动页面元素的“当前可见”断言和对既有注册 5xx 防枚举文案的错误预期；改为直接验证字段 `Error` 语义及实际批准的安全文案后，两台设备一致通过。没有修改生产代码，也没有发现需要扩大范围的生产缺陷。

## 执行结果

| 验收 | 结果 |
| --- | --- |
| 三类定向 JVM | 14 tests，0 failures/errors/skipped |
| 两类定向 instrumentation | 模拟器 14/14；真机 14/14；均 0 skipped |
| 完整 Android JVM | 173 tests，0 failures/errors/skipped |
| 完整 Android instrumentation | 模拟器 109 tests、真机 109 tests；每台 0 failures/errors、6 skipped |
| 显式双设备 harness | 1 test，0 failures/errors/skipped，38.003 秒 |
| 既有后端契约定向套件 | 48 tests，0 failures/errors/skipped |
| 构建 | Debug、Release unsigned、Debug AndroidTest APK 均已成功生成；Release 未安装 |

完整 instrumentation 的 6 个 skipped 都是显式真实后端参数门禁，并由随后相同 `EndToEndDeviceTest` 方法的显式 harness 真正执行覆盖。harness 使用随机测试身份、Fake 邮件与随机临时 schema，覆盖注册、验证、登录、Refresh、forgot/reset、旧密码失效、新密码登录、CRUD、离线保存、网络恢复、冲突、当前设备退出、退出所有设备和当前用户本地数据删除。物理设备冷启动正式“首页”成功，`TotalTime 584 ms`、`WaitTime 586 ms`。

## 设备、数据库与清理

- 模拟器：Pixel_9_Pro_XL，API 35，x86_64。
- 物理设备：TGR-W10，API 31，arm64-v8a。
- 两台设备均为 `device`，test 包精确 target Cutover Debug；只安装 Debug/Test，Release 未安装。
- PostgreSQL 仅使用 Compose project `account_book_migration` 的 `postgres-test`，loopback `15433`，容器最终 healthy；`TEST_DB_*` 只核对存在性，没有输出值、读取 `.env` 或使用 `DB_*`。
- 临时 schema 最终为 0；V1～V5 各一条成功记录，失败记录 0；没有 Flyway clean/repair、volume 操作或 `postgres-dev` 连接。
- 两台设备 ADB reverse、测试数据库、sidecar 和 no-backup 测试文件均为 0；8080 无监听。没有读取或清除正常 install device identity。
- 敏感输出扫描为 clean；没有把 Token、密码、验证码、用户身份、数据库凭据、完整路径或响应正文写入本文。

## UX 映射与范围结论

`TEST_MATRIX.md` 已追加连续且无遗漏的 UX-001～UX-044 共 44 行，每行指向最终源码树中实际存在并执行通过的方法；映射完整性为 44/44。正常同步保持安静、离线仅显示统一横幅，真实失败和冲突仍可处理，`SYNCED` 无条目状态，`PENDING_DELETE` 不进入正常可编辑列表。

相对实施基线复核：Room schema、V1～V5 migration、后端生产代码、Gradle、Manifest、依赖、资源和 `compose.yaml` 零变化；merge commit 为 0。授权的后端测试范围扩展只有 `AndroidSyncEndToEndTest.kt` 中一行标题更新。`LEGACY_ANDROID_DATABASE_DISPOSITION` 与 `LEGACY_DEFAULT_USER_REMOVAL` 仍未解决并继续阻断公开发布。
