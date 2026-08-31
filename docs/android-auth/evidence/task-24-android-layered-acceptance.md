# Task 24 Android 分层验收证据

基线：`a8727ae9b7210b8b76edd9a17612fba476cf1e2f`。本任务只补 Android 分层验收缺口，不连接真实后端、SMTP、Docker、PostgreSQL 或 Redis，不改变生产行为。

## TM-001～TM-070 覆盖索引

“Task 25”列为“部分”表示 Android 侧已有证明，但仍需跨端、postgres-test、Fake SMTP 或真实设备性能验收；“是”表示该条主要依赖 Task 25 环境。

| TM编号 | 行为 | 测试层级 | 现有/新增测试类 | 测试方法 | 本轮结果 | Task 25 |
| --- | --- | --- | --- | --- | --- | --- |
| TM-001 | 七状态与合法转换 | JVM | `AuthCoordinatorTest` | `sevenStatesAreExplicitAndIllegalTransitionsFailClosed` | 通过 | 否 |
| TM-002 | 认证前导航隔离 | Compose/instrumentation | `AuthNavigationInstrumentedTest` | `authRoutesNeverExposeBusinessNavigation` | 通过 | 否 |
| TM-003 | Activity/组件重建不重复动作 | JVM + instrumentation | `ColdStartAndNetworkRecoveryTest`（新增）、`AuthNavigationInstrumentedTest` | `offlineCredentialStaysLockedUntilMatchingRecoveryThenOpensExactlyOneOwnerDatabase` | 通过 | 否 |
| TM-004 | 深链接和 saved state 认证门 | Compose | `AuthNavigationInstrumentedTest` | `authRoutesNeverExposeBusinessNavigation` | 通过 | 否 |
| TM-005 | 无凭据/首次启动无网不开库 | JVM + instrumentation | `BootstrapCoordinatorTest`、`ColdStartAndNetworkRecoveryTest`（新增） | `noCredentialColdStartHasNoRefreshAndNoUserDatabase` | 通过 | 否 |
| TM-006 | 有凭据冷启动无网 LockedOffline | JVM + instrumentation | `BootstrapCoordinatorTest`、`ColdStartAndNetworkRecoveryTest`（新增） | `offlineCredentialStaysLockedUntilMatchingRecoveryThenOpensExactlyOneOwnerDatabase` | 通过 | 否 |
| TM-007 | 弱网恢复失败无重复 refresh | JVM/MockWebServer | `BootstrapCoordinatorTest`、`BusinessAuthenticatorMockWebServerTest` | `temporaryRefreshFailureLocksOfflineAndDoesNotOpenDatabase`; `refresh401AndLostResponseRequireReauthenticationWithoutRecursiveRefresh` | 通过 | 否 |
| TM-008 | 断网本地 CRUD 写 Outbox | Room instrumentation | `TransactionRepositoryInstrumentedTest`、`BudgetRepositoryInstrumentedTest` | `sharedBookAndAutomaticNetworkRemainUnavailable`; CRUD/outbox 用例 | 通过 | 否 |
| TM-009 | 离线进程重建重新走门禁 | instrumentation | `ColdStartAndNetworkRecoveryTest`（新增） | `offlineCredentialStaysLockedUntilMatchingRecoveryThenOpensExactlyOneOwnerDatabase` | 通过 | 否 |
| TM-010 | AES-GCM 篡改/alias/AAD | JVM/instrumentation | `KeystoreAesGcmTest`、`KeystoreStorageInstrumentedTest` | `purposeAliasAadAndCipherTypeCannotBeInterchanged`；`encryptionUsesFreshIvAndStrictVersionedEnvelope`；`realKeystoreAtomicCredentialsAndDeviceIdentityFailSafelyAndLeaveNoSecretsInLogcat` | 通过 | 否 |
| TM-011 | Keystore 丢失/失效 fail closed | JVM/instrumentation | `UserDatabaseLifecycleInstrumentedTest`、`BootstrapCoordinatorTest` | `missingCorruptMismatchedAndWrongMaterialsFailClosedWithoutChangingInputs`; `nonCanonicalOwnerAndWrongKeyFailWithoutModifyingStoredCiphertext` | 通过 | 否 |
| TM-012 | Refresh 凭据原子保存 | JVM 故障注入 | `AtomicEncryptedFileStoreTest`、`RefreshAtomicPublicationTest` | 发布前/替换/同步故障与原子轮换用例 | 通过 | 否 |
| TM-013 | 备份与迁移排除 | JVM/Manifest | `ManifestSecurityPolicyTest` | 备份、data extraction 与包身份断言 | 通过 | 否 |
| TM-014 | 每用户 SQLCipher 文件与错误密钥 | Room instrumentation | `UserDatabaseLifecycleInstrumentedTest` | `realManagerPersistsOnePersonalBookAndSwitchesOneEncryptedHandleAtATime`; `missingCorruptMismatchedAndWrongMaterialsFailClosedWithoutChangingInputs` | 通过 | 否 |
| TM-015 | A/B 数据库、DAO、数据隔离 | Room instrumentation | `DualAccountIsolationTest`（新增）、`TransactionRepositoryInstrumentedTest` | `switchSeparatesDatabaseRepositoryOutboxConflictAndSyncState`; `userSwitchRevokesOldRepositoryAndDaoWithoutCrossUserReads` | 通过 | 否 |
| TM-016 | 数据库损坏保留输入 | Room instrumentation | `UserDatabaseLifecycleInstrumentedTest` | `missingCorruptMismatchedAndWrongMaterialsFailClosedWithoutChangingInputs` | 通过 | 否 |
| TM-017 | Schema 与 destructive fallback 门禁 | JVM/instrumentation | `UserDatabaseSchemaInstrumentedTest`、`LegacyPersistenceSourceBanTest` | schema/源码静态断言 | 通过 | 否 |
| TM-018 | 精确清除当前账号本机数据 | instrumentation | `LocalDataDeletionInstrumentedTest` | `deletesOnlyCurrentTestUserDatabaseSidecarsAndWrappedKey` | 通过 | 否 |
| TM-019 | 旧 account_book_db 零触碰 | instrumentation | `LegacyDatabaseIsolationInstrumentedTest`、`LegacyDatabaseSentinelInstrumentedTest` | 临时 marker 与正常启动不存在性用例 | 通过 | 否 |
| TM-020 | Long cents/BigDecimal 精度 | JVM | `MoneyCentsTest`、`BusinessContractMockWebServerTest` | 金额边界与严格 wire 转换用例 | 通过 | 部分 |
| TM-021 | categoryCode 稳定身份 | JVM/MockWebServer/instrumentation | `CategoryCatalogValidatorTest`、`CategoryWireContractMockWebServerTest`、`CategoryCatalogPublisherInstrumentedTest` | `validatesOnlyExactBackendFieldsAndStableCodes`；`rejectsDuplicatesMalformedCodesTypesNamesAndIcons`；`categoryWireUsesExactEndpointAndFourFieldContract`；`completePublishMakesMissingRowsInactiveAndFailureKeepsPreviousCatalog` | 通过 | 部分 |
| TM-022 | 后端 V1～V5 migration | postgres-test | Task 25 | 后端 migration suite | 留待 Task 25 | 是 |
| TM-023 | 后端创建幂等 | 后端 integration | Task 25 | 后端幂等 suite | 留待 Task 25 | 是 |
| TM-024 | 后端幂等内容冲突 | 后端 integration | Task 25 | 后端幂等冲突 suite | 留待 Task 25 | 是 |
| TM-025 | CREATE/UPDATE 丢响应同标识重放 | MockWebServer + backend | `PushEngineMockWebServerTest`、`PushConflictInstrumentedTest` | `lostCreateResponseReplaysTheSameAuthorizedMutationWithoutClientRetry`; lost response 用例 | 通过 | 部分 |
| TM-026 | 后端缺 version 拒绝 | 后端 integration | Task 25 | 后端 version 契约 suite | 留待 Task 25 | 是 |
| TM-027 | 409 冲突持久化与 UI | Room/Compose + backend | `PushConflictInstrumentedTest`、`ConflictResolutionInstrumentedTest` | 冲突隔离、列表与三动作 | 通过 | 部分 |
| TM-028 | 业务实体与 Outbox 原子性 | Room instrumentation | `TransactionRepositoryInstrumentedTest`、`BudgetRepositoryInstrumentedTest` | `entityAndOutboxFailuresRollbackBothDirections` 等 | 通过 | 否 |
| TM-029 | sequence、重启与前序阻塞 | Room instrumentation | `OutboxCoalescingInstrumentedTest`、`OutboxFailureIsolationTest` | 合并、冻结、顺序与隔离用例 | 通过 | 否 |
| TM-030 | 错误账号同步 fail closed | instrumentation | `DualAccountIsolationTest`（新增）、`SnapshotMergeInstrumentedTest` | `switchSeparatesDatabaseRepositoryOutboxConflictAndSyncState`; late A response 用例 | 通过 | 否 |
| TM-031 | 并发触发 single-flight 与运行中 LOCAL_WRITE 补跑 | JVM/MockWebServer | `PartialEntitySnapshotTest`、`PushEngineMockWebServerTest`、`SyncUiStateTest` | `concurrentTriggersShareOnePushAndPullCycle`；`concurrentNonLocalTriggersJoinOnePushFlight`；`localWritesAfterPushAreCoveredBySerializedQuietCycleBeforeSuccess` | 通过 | 否 |
| TM-032 | 50 并发 401 单次 refresh | MockWebServer | `BusinessAuthenticatorMockWebServerTest` | `fiftyConcurrent401sShareOneRefreshAndEveryBusinessRequestSendsAtMostTwice` | 通过 | 否 |
| TM-033 | 第二次 401 停止 | MockWebServer | `BusinessAuthenticatorMockWebServerTest` | `replayed401StopsWithoutRecursiveRefreshOrThirdBusinessSend` | 通过 | 否 |
| TM-034 | Refresh 响应丢失安全重认证 | MockWebServer/JVM | `BusinessAuthenticatorMockWebServerTest` | `refresh401AndLostResponseRequireReauthenticationWithoutRecursiveRefresh` | 通过 | 否 |
| TM-035 | 新 Refresh 发布失败不发布 Access | JVM | `RefreshAtomicPublicationTest` | compare-and-rotate 与 AccessSession 发布失败用例 | 通过 | 否 |
| TM-036 | Authorization 精确 origin/redirect | JVM/MockWebServer | `ApprovedOriginInterceptorTest`、`ApiSeparationTest` | 精确 origin、拒绝 header 与禁 redirect 用例 | 通过 | 否 |
| TM-037 | Release/Debug 网络策略 | JVM/build | `ManifestSecurityPolicyTest`、`ApiSeparationTest` | Release fail-closed 与四个 debug loopback 用例 | 通过 | 否 |
| TM-038 | 同设备重登 Session 替换 | backend integration | Task 25 | 后端 Session suite | 留待 Task 25 | 是 |
| TM-039 | 第六设备淘汰 | backend integration | Task 25 | 后端设备上限 suite | 留待 Task 25 | 是 |
| TM-040 | 多设备并发上限 | postgres-test | Task 25 | 后端并发 suite | 留待 Task 25 | 是 |
| TM-041 | Session 撤销语义 | backend integration | Task 25 | 后端撤销 suite | 留待 Task 25 | 是 |
| TM-042 | 注册邮件失败仍待验证 | backend integration + Android 状态机 | `AuthRegistrationApiTest`、`AuthCoordinatorTest` | `mail failure returns 503 while pending user and challenge remain`；`sevenStatesAreExplicitAndIllegalTransitionsFailClosed` | 部分：后端持久状态与待验证状态合法性有直接证明；Android `503 -> awaitEmailVerification` 分支没有独立直接测试，不再误报为已覆盖 | 否（追踪缺口） |
| TM-043 | 验证自动登录/重置不自动登录 | instrumentation + backend integration + Device E2E | `AuthErrorDisclosureInstrumentedTest`、`PasswordFlowApiTest`、`EndToEndDeviceTest` | `genericAcceptedFlowsIgnoreServerMessageAndVerificationSuccessUsesExactOwnerGate`；`reset consumes challenge revokes all sessions and does not return tokens`；`realBackendRegistrationRefreshDatabaseGateAndBusinessCrud` | 通过；显式 Device E2E 已执行 | 已完成 |
| TM-044 | 离线退出三选项 | JVM/Compose | `LogoutCoordinatorTest`、`LogoutAndDeletionUiTest` | lock/local-only/cancel 用例 | 通过 | 否 |
| TM-045 | 当前设备退出成功/未知 | JVM + E2E | `LogoutCoordinatorTest` | 当前设备成功与响应未知用例 | 通过 | 部分 |
| TM-046 | 全部设备退出成功门禁 | JVM + E2E | `LogoutCoordinatorTest` | 全部设备成功/失败/离线用例 | 通过 | 部分 |
| TM-047 | 同步 UI 七状态与可访问语义 | JVM/Compose | `SyncUiStateTest`、`SyncStatusUiTest` | 状态分类、横幅与非仅颜色用例 | 通过 | 否 |
| TM-048 | 重组/重复订阅提示去重 | JVM/Compose | `SyncUiStateTest`、`SyncStatusUiTest` | success sequence 与重组用例 | 通过 | 否 |
| TM-049 | 源码/报告/Logcat 秘密扫描 | JVM/PowerShell | `SecretLoggingPolicyTest`、`SecretLeakRegressionTest`（新增）、`check-sensitive-output.ps1`（新增） | 扫描器契约、负向 fixture 与真实扫描 | 通过 | 部分 |
| TM-050 | 后端 11 端点完整回归 | backend tests | Task 25 | 后端完整 suite | 留待 Task 25 | 是 |
| TM-051 | 后端业务成功契约 | backend integration | Task 25 | Transaction/Budget 契约 suite | 留待 Task 25 | 是 |
| TM-052 | `/api/health` | 运行验收 | Task 25 | 受控后端 health | 留待 Task 25 | 是 |
| TM-053 | 真机冷启动分段性能 | 真机基准 | Task 25 | 性能基准 | 留待 Task 25 | 是 |
| TM-054 | 跨端完整 E2E | Android+backend+postgres-test | Task 25 | 完整 E2E | 留待 Task 25 | 是 |
| TM-055 | UPDATE 丢响应 mutation 重放 | MockWebServer + backend | `PushConflictInstrumentedTest` | UPDATE 丢响应冻结 mutation 用例 | 通过 | 部分 |
| TM-056 | 同 mutation 内容变化后端冲突 | backend integration | Task 25 | 后端规范化幂等 suite | 留待 Task 25 | 是 |
| TM-057 | Transaction CREATE 丢响应幂等 | MockWebServer + backend | `PushEngineMockWebServerTest` | `lostCreateResponseReplaysTheSameAuthorizedMutationWithoutClientRetry` | 通过 | 部分 |
| TM-058 | DELETE 对应 404 严格完成 | JVM/MockWebServer/instrumentation | `PushConflictInstrumentedTest` | 直接 DELETE 404 全条件用例 | 通过 | 否 |
| TM-059 | 非 DELETE/未知 404 隔离 | JVM/MockWebServer | `PushConflictInstrumentedTest` | CREATE/UPDATE/普通查询 404 保留用例 | 通过 | 否 |
| TM-060 | 坏实体不阻塞其他实体 | Room instrumentation | `OutboxFailureIsolationTest`、`PushConflictInstrumentedTest` | 不同实体失败隔离用例 | 通过 | 否 |
| TM-061 | 同实体前序失败阻塞 | Room instrumentation | `OutboxFailureIsolationTest` | sequence 前序阻塞用例 | 通过 | 否 |
| TM-062 | 未发送合并/可能发送后冻结 | Room instrumentation | `OutboxCoalescingInstrumentedTest` | CREATE/UPDATE/DELETE 合并与冻结用例 | 通过 | 否 |
| TM-063 | 未发送 CREATE+DELETE 原子消除 | Room instrumentation | `TransactionRepositoryInstrumentedTest`、`BudgetRepositoryInstrumentedTest` | CREATE→DELETE 合并用例 | 通过 | 否 |
| TM-064 | 远端缺失删除本地 SYNCED | Room + E2E | `SnapshotMergeInstrumentedTest` | 完整快照缺失处理用例 | 通过 | 部分 |
| TM-065 | 远端删除与 pending UPDATE 冲突 | Room instrumentation | `SnapshotMergeInstrumentedTest` | pending/conflict 保留用例 | 通过 | 否 |
| TM-066 | Pull 保留 pending/conflict | Room instrumentation | `SnapshotMergeInstrumentedTest` | `completeSnapshotsPreservePendingAndConflictRowsWithoutCreatingOutbox` | 通过 | 否 |
| TM-067 | 多用户 Pull/merge/Outbox 隔离 | instrumentation | `DualAccountIsolationTest`（新增）、`SnapshotMergeInstrumentedTest` | `switchSeparatesDatabaseRepositoryOutboxConflictAndSyncState`; late A response 用例 | 通过 | 否 |
| TM-068 | 完整快照缺失完成 pending DELETE | JVM/Room/MockWebServer | `SnapshotMergeInstrumentedTest`、`CompleteSnapshotValidatorTest` | 快照 evidence 全条件用例 | 通过 | 否 |
| TM-069 | 不完整快照零缺失删除 | JVM/Room/MockWebServer | `CompleteSnapshotValidatorTest`、`SnapshotMergeInstrumentedTest` | timeout/截断/非法/迟到零写入用例 | 通过 | 否 |
| TM-070 | Transaction/Budget 独立提交 | JVM/Room | `PartialEntitySnapshotTest`、`SnapshotMergeInstrumentedTest` | Transaction 成功 Budget 失败用例 | 通过 | 否 |

覆盖统计：70 条全部完成归类；47 条由既有 Android 测试完整覆盖，8 条由本轮新增组合测试强化，15 条主要留给 Task 25。共有 26 条仍含 Task 25 跨端/后端余项（15 条 Task 25 主项 + 11 条 Android 已通过但仍需跨端证明的部分项）。带 Task 25 余项的条目只包括真实跨端、Fake SMTP、postgres-test、正式 E2E 和真机性能。

## Task 25 保留项

验证Budget DELETE响应丢失后的最终收敛，不允许Outbox永久滞留。

Task 25 还需执行上述索引明确标注的后端、跨端、Fake SMTP、postgres-test、真机性能与正式 E2E 项目。本任务不启动这些环境。

## 验收结果

- 新增缺口：补齐无凭据冷启动、离线凭据锁定后网络恢复、错误 Refresh owner、组件重建、A/B 数据库/Repository/Outbox/冲突/同步状态联合隔离，以及统一秘密扫描负向自证。没有为已有单项行为复制测试。
- 定向测试：新增 JVM 4/4；新增 instrumentation 5/5。冷启动只有 matching owner 的 Refresh 成功后才打开一个对应用户数据库；错误 owner 为 SignedOut、零 handle、零数据库且原凭据 owner/Token 不变。A→B 后 A Repository fail closed，B 看不到 A 的实体、Outbox、冲突或 SyncUiState，重新打开 A 仍只见 A 的持久状态。
- 故障注入：完整回归覆盖连接/超时/截断、401/429/409/5xx、Refresh/Push 响应丢失、Pull 部分成功、Room transaction 双向回滚、CredentialStore 原子发布/损坏、SQLCipher 错误密钥/数据库损坏、用户切换迟到响应和组件重建；全部通过，无固定 sleep 新增。
- 完整验收：`testDebugUnitTest` 137/137；`assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest` 全部成功；`connectedDebugAndroidTest` 69/69，无跳过、无失败。Release APK 仅构建、未安装。
- 秘密扫描：受控 fixture 存在时扫描进程非零退出，且只报告类别、规则和脱敏位置；精确删除 fixture 后源码与 JUnit/Android 报告扫描退出 0。重新安装的 Cutover Debug 冷启动为 COLD，采集当前 Cutover PID 的 4,686-byte Logcat 后最终扫描退出 0。未读取真实 `.env`，未扫描 Gradle 缓存或系统目录。
- 清理：完整 instrumentation 前后及冷启动后，Cutover 沙箱中 `account_book_db`、测试数据库、WAL/SHM/journal、测试包装目录和临时 fixture 均为 0；完整 instrumentation 的测试清理断言同时证明 test alias 为 0。正常冷启动未创建生产用户数据库。
- Stable 冻结：只用完整包名精确匹配、`pm path` 与批准的 `dumpsys package` 字段做只读核对；metadata SHA-256 为 `fda6070dfa6b4104607dad666ca5ce8d3edf94d0aa04e3660fb587a5633db862`，与既有冻结证据一致。Stable Git 分支 `feature/android-auth`、HEAD/ref `d84fcb673aad75e2dee31aeda13bf140eb653711`、工作区干净。
- 边界：只新增批准的五个 Kotlin 测试文件、一个 PowerShell 扫描脚本和本 evidence，并更新 `PROGRESS.md`；没有修改生产源码、产品行为、Room schema、同步协议、后端或设计/计划。未连接真实后端/SMTP，未操作 Docker/PostgreSQL/Redis，Task 25 未开始。
