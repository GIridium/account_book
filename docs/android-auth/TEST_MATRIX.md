# Android 认证测试矩阵

“合并门禁”为“是”的行必须在对应实现进入目标分支前通过；仅在环境客观不可用时可记录原因并阻止合并，不得静默跳过。

| ID | 需求或风险 | 测试层级 | 预期结果 | 合并门禁 |
| --- | --- | --- | --- | --- |
| TM-001 | 认证状态转换 | Android 单元测试 | 七个核心状态及事件只产生设计允许的转换 | 是 |
| TM-002 | 认证前导航隔离 | Compose UI | SignedOut/Restoring/LockedOffline 无主 NavHost、底部导航或业务页面 | 是 |
| TM-003 | Activity 重建 | Android 单元 + Compose UI | 不重复 refresh、不重复开库，当前状态稳定恢复 | 是 |
| TM-004 | 深链接和 saved state 绕过 | Compose UI | 未认证目标被认证门拦截，认证后才可导航 | 是 |
| TM-005 | 首次启动无网 | Android 单元 + UI | 保持登录/注册流程，不创建数据库 | 是 |
| TM-006 | 已登录冷启动无网 | Android 单元 + instrumentation | 进入 LockedOffline，不打开或展示用户 Room | 是 |
| TM-007 | 弱网冷启动 | MockWebServer + instrumentation | 超时可取消、无重复刷新、状态和重试入口正确 | 是 |
| TM-008 | 前台断网继续记账 | Room instrumentation + UI | 当前用户个人账本 CRUD 成功并进入 outbox | 是 |
| TM-009 | 离线进程被杀 | instrumentation | 下次启动重新走冷启动规则，不直接打开旧库 | 是 |
| TM-010 | Keystore AES-GCM | Android JVM + instrumentation | `KeystoreAesGcmTest#purposeAliasAadAndCipherTypeCannotBeInterchanged`、`#encryptionUsesFreshIvAndStrictVersionedEnvelope` 与 `KeystoreStorageInstrumentedTest#realKeystoreAtomicCredentialsAndDeviceIdentityFailSafelyAndLeaveNoSecretsInLogcat`：正确解密；篡改、错误 alias、错误 AAD 安全失败 | 是 |
| TM-011 | Keystore 密钥丢失/失效 | Android instrumentation | 不创建替代明文，不覆盖密文，进入安全错误状态 | 是 |
| TM-012 | Refresh Token 原子保存 | Android 单元 + 文件故障注入 | 半写不替换旧文件；保存失败不发布 Access Token | 是 |
| TM-013 | 备份排除 | Android instrumentation + APK/规则检查 | Token、deviceId、数据库、包装密钥和身份状态不可备份/迁移 | 是 |
| TM-014 | 每用户 SQLCipher 文件 | Room/SQLCipher instrumentation | 文件非明文 SQLite；正确密钥可开、错误密钥失败 | 是 |
| TM-015 | 双账号数据库隔离 | Room instrumentation | A/B 文件、密钥、DAO 和数据完全隔离，同一时刻只开一个 | 是 |
| TM-016 | 数据库损坏 | Room/SQLCipher instrumentation | 保留损坏文件并进入 FatalLocalDataError，不自动清库 | 是 |
| TM-017 | Room 迁移 | Room migration instrumentation | 所有支持版本无损升级，未使用 destructive fallback | 是 |
| TM-018 | 精确清除本机数据 | instrumentation | 只删除当前账号 DB/WAL/SHM/outbox/数据库包装密钥 | 是 |
| TM-019 | 旧数据库隔离 | instrumentation | 只检测 `account_book_db` 存在性，无打开、读取、上传或删除 | 是 |
| TM-020 | 金额精度 | Android/后端单元测试 | 分值 Long 与 BigDecimal 双向精确；小数、范围和溢出拒绝 | 是 |
| TM-021 | categoryCode | 后端 PostgreSQL migration/integration + Android JVM/MockWebServer/Room | `CategoryCatalogValidatorTest#validatesOnlyExactBackendFieldsAndStableCodes`、`#rejectsDuplicatesMalformedCodesTypesNamesAndIcons`、`CategoryWireContractMockWebServerTest#categoryWireUsesExactEndpointAndFourFieldContract`、`CategoryCatalogPublisherInstrumentedTest#completePublishMakesMissingRowsInactiveAndFailureKeepsPreviousCatalog`：code 稳定唯一，Android 不依赖数据库 categoryId | 是 |
| TM-022 | V1–V5 迁移 | 后端 PostgreSQL migration | 空库与 V1–V4 历史库升级成功，V1–V4 checksum 不变 | 是 |
| TM-023 | 创建幂等 | 后端 integration | 同 userId/clientTransactionId 重复请求只产生一条账单 | 是 |
| TM-024 | 幂等内容冲突 | 后端 integration | 同幂等标识不同内容返回稳定 409，不覆盖原数据 | 是 |
| TM-025 | create/update 响应丢失后重试 | MockWebServer + 后端 integration | 返回同一资源状态和同一 version，不发生第二次写入 | 是 |
| TM-026 | 更新/删除缺 version | 后端 integration | 所有入口稳定拒绝，无法绕过 | 是 |
| TM-027 | 版本冲突 | 后端 integration + Android UI | 服务端返回稳定冲突；客户端保留 outbox 并提供处理入口 | 是 |
| TM-028 | 本地写/outbox 原子性 | Room instrumentation | 故障前后业务实体与 outbox 同时提交或同时回滚 | 是 |
| TM-029 | outbox 顺序与重启 | Room instrumentation | sequence 稳定；重启后同实体不越过前序失败，独立实体仍可继续 | 是 |
| TM-030 | 错误账号同步防护 | Android instrumentation | userId 不一致立即锁库并停止，零业务上传 | 是 |
| TM-031 | 并发同步触发 | Android 单元 | `PartialEntitySnapshotTest#concurrentTriggersShareOnePushAndPullCycle` 与 `PushEngineMockWebServerTest#concurrentNonLocalTriggersJoinOnePushFlight` 证明普通触发共享一个 flight；`SyncUiStateTest#localWritesAfterPushAreCoveredBySerializedQuietCycleBeforeSuccess` 证明运行中本地写入由串行 quiet-cycle 补跑覆盖 | 是 |
| TM-032 | 并发 401 | MockWebServer | 多请求只调用一次 refresh，等待者最多各重试一次 | 是 |
| TM-033 | refresh 递归/无限 401 | MockWebServer | refresh 401 直接要求登录，无递归和无限循环 | 是 |
| TM-034 | Refresh 响应丢失 | MockWebServer + Android 单元 | 不重放旧 Token，安全退出到重新登录 | 是 |
| TM-035 | 新 Refresh 保存失败 | Android 单元 | Access Token 不发布，凭据进入不可用安全状态 | 是 |
| TM-036 | Authorization origin | MockWebServer | 跨主机和重定向不携带 Authorization | 是 |
| TM-037 | Release/Debug 网络安全 | Android 构建检查 | Release 仅 HTTPS、无 HTTP 日志；Debug 仅指定本地 HTTP | 是 |
| TM-038 | 同设备重登 | 后端 integration | 旧 Session/Refresh 撤销，只保留替换 Session | 是 |
| TM-039 | 第六台设备 | 后端 integration | 最久未使用有效 Session 在同事务被撤销，最终为五个 | 是 |
| TM-040 | 多设备并发登录 | 后端 PostgreSQL 并发 integration | 数据库锁/事务下最终有效 Session 不超过五个 | 是 |
| TM-041 | Session 撤销语义 | 后端 integration | Refresh 立即失效；已签 Access Token 仍最多有效 15 分钟 | 是 |
| TM-042 | 注册初次邮件失败 | 后端 integration + Android 状态机 | `AuthRegistrationApiTest#mail failure returns 503 while pending user and challenge remain` 精确证明后端失败后 pending user/challenge 保留；`AuthCoordinatorTest#sevenStatesAreExplicitAndIllegalTransitionsFailClosed` 证明 AwaitingEmailVerification 合法转换。Android `AuthViewModel` 的 503 分支尚无独立直接测试，证据状态为部分，不能以不存在的测试类宣称关闭 | 是 |
| TM-043 | 验证与重置语义 | Android instrumentation + backend integration + 显式 Device E2E | `AuthErrorDisclosureInstrumentedTest#genericAcceptedFlowsIgnoreServerMessageAndVerificationSuccessUsesExactOwnerGate`、`PasswordFlowApiTest#reset consumes challenge revokes all sessions and does not return tokens`、`EndToEndDeviceTest#realBackendRegistrationRefreshDatabaseGateAndBusinessCrud`：验证响应进入精确 owner 认证门；重置只返回 204，后续必须显式登录 | 是 |
| TM-044 | 离线退出三选项 | Compose UI + instrumentation | 锁定、本机退出、取消各自产生准确后置状态和文案 | 是 |
| TM-045 | 在线当前设备退出 | 端到端 | 服务端当前 Session 撤销，本机凭据清除，数据库关闭保留 | 是 |
| TM-046 | 退出全部设备 | 端到端 | 只在服务端成功时宣称完成，本机安全关闭 | 是 |
| TM-047 | 同步 UI | Compose UI | 离线 N、同步中、成功、部分失败、冲突准确且非仅颜色 | 是 |
| TM-048 | 重复同步提示 | Android 单元 + UI | 合并触发只产生一次进行中和一次最终结果提示 | 是 |
| TM-049 | 日志秘密扫描 | Android/后端测试 + 静态扫描 | 无 Header、body、密码、验证码、Token、账目、密钥或凭据 | 是 |
| TM-050 | 认证回归 | 后端完整测试 | 既有 11 端点、限流、清理、用户隔离继续通过 | 是 |
| TM-051 | 业务成功契约回归 | 后端 integration | Transaction/Budget 既有成功方法、状态码和结构仅按 V5 明确扩展 | 是 |
| TM-052 | Health | 运行验收 | `GET /api/health` 返回 200 | 是 |
| TM-053 | 真机冷启动性能 | 真机基准记录 | 记录 Bootstrapping、refresh、开库与首屏分段耗时，无主线程 I/O | 是 |
| TM-054 | 完整端到端 | Android + 后端 + postgres-test | 注册、验证、CRUD、离线、恢复、冲突、退出和双账号隔离完整通过 | 是 |
| TM-055 | 更新成功响应丢失 | MockWebServer + 后端 integration | 使用相同 mutationId 和旧 expectedVersion 重试时先命中幂等比较，返回当前资源与同一 version，不再次写入 | 是 |
| TM-056 | 相同 mutationId 内容变化 | 后端 integration | 规范化目标状态不同返回 409 `IDEMPOTENCY_CONFLICT`，资源和 version 不变 | 是 |
| TM-057 | Transaction 创建响应丢失 | MockWebServer + 后端 integration | 相同 userId/clientTransactionId 和相同内容重试返回已创建资源，账单总数不增加 | 是 |
| TM-058 | DELETE 响应丢失后的严格 404 | Android 单元 + MockWebServer | 同一 userId 已重新通过服务端认证、同一 Room、曾确认同步且有 remoteId 的 pending DELETE 收到该 DELETE 的 404 后完成 Outbox 并移除本地已删除实体 | 是 |
| TM-059 | 非 DELETE 404 隔离 | Android 单元 + MockWebServer | 普通查询、创建、更新、pull 或来源未知的 404 均不能解释为删除成功，保留本地数据 | 是 |
| TM-060 | 单实体永久失败隔离 | Android 单元 + Room instrumentation | 一个实体永久失败时，不相关实体继续同步且失败实体状态保留 | 是 |
| TM-061 | 同实体前序阻塞 | Android 单元 + Room instrumentation | 前序 operation 冲突或永久失败解除前，同实体后续 sequence 不得发送 | 是 |
| TM-062 | 发送前合并与发送后冻结 | Android 单元 + Room instrumentation | 未尝试 operation 按规则合并；一旦可能发送，payload、operationId、mutationId 和 expectedVersion 均不可变 | 是 |
| TM-063 | 从未发送的 CREATE+DELETE | Room instrumentation + MockWebServer | 在同一 Room transaction 原子移除实体和 Outbox，后端零调用 | 是 |
| TM-064 | 另一设备删除后的全量 pull | 端到端 + Room instrumentation | 通过完整性验收的服务端快照缺失无 pending 的本地 `SYNCED` 资源时删除该本地副本 | 是 |
| TM-065 | 远端删除与本地 pending UPDATE | Android 单元 + Room instrumentation | 标记远端已删除冲突，保留本地草稿与 Outbox | 是 |
| TM-066 | 全量 pull 保留本地工作 | Room instrumentation | 快照不会覆盖或删除 pending CREATE、pending UPDATE 或 CONFLICT 数据，也不清表重插 | 是 |
| TM-067 | 多用户 pull/merge/outbox 隔离 | Android instrumentation | pull、merge 和 Outbox 只作用于当前已认证 userId 的独立 Room，其他用户数据库零读写 | 是 |
| TM-068 | 完整快照完成 pending DELETE | Android 单元 + Room instrumentation + MockWebServer | DELETE 成功响应丢失后，下一次完整认证快照确认 remoteId 不存在；严格满足同一 userId、同一 Room、曾确认同步和 remoteId 证据后完成 pending DELETE，不要求出现 DELETE 404 | 是 |
| TM-069 | 不完整快照禁止缺失删除 | Android 单元 + Room instrumentation + MockWebServer | 超时、截断响应、解析失败或分页不完整时不执行任何基于快照缺失的本地删除，保留 `SYNCED`、pending 和 `CONFLICT` 数据 | 是 |
| TM-070 | 实体类型快照独立验收 | Android 单元 + Room instrumentation + MockWebServer | Transaction 快照成功但 Budget 快照失败时只合并 Transaction；Budget 本地状态完全不因失败请求发生缺失删除 | 是 |

## 最终门禁

| 门禁 | 要求 |
| --- | --- |
| Android unit | `testDebugUnitTest` 通过 |
| Android build | `assembleDebug` 通过 |
| Android device | instrumentation 全部通过 |
| Backend | 完整测试连续两次通过，只使用 `postgres-test` 与 `TEST_DB_*` |
| Health | 受控启动后 `/api/health` 为 200 |
| Diff hygiene | `git diff --check` 通过 |
| Performance | 真机冷启动分段性能记录已归档 |
| Secret safety | 敏感值日志与仓库扫描通过 |
| Protected scope | V1–V4、旧数据库、无关接口和非目标范围无意外改动 |

邮件测试只能使用 Fake/mock，不得连接真实 SMTP。最终发布还必须有两个 LEGACY 门禁的处置证据。

## Task 26 关闭审计

- TM-001～TM-070：70/70 已映射到实际测试。Task 24 完成 Android 分层映射与缺口测试，Task 25 完成剩余真实 PostgreSQL、Fake 邮件、跨端、双设备和真机项目；未通过删除、跳过或弱化断言关闭条目。
- Android：完整 JVM 140/140；Debug、Release、Test APK 构建成功；完整 Cutover instrumentation 为 87 tests、0 failures、0 errors。套件内 6 个真实后端参数门禁跳过项由显式 Device E2E 实际覆盖。
- Backend：完整测试通过 `--rerun-tasks` 连续两轮均为 162 tests、0 failures、0 errors；普通阶段唯一条件跳过的 Device harness 随后以 `TASK25_DEVICE_E2E=true` 显式执行为 1/1、0 skipped。
- Health、真机性能、主线程 I/O、秘密扫描、V1～V5、Budget DELETE 最终收敛、A→B 和资源清理证据见 `evidence/final-acceptance.md`。
- 本节只关闭测试执行状态，不改变 TM-001～TM-070 的需求、层级、预期结果或后续回归义务。
- 测试矩阵已完成不等于允许公开发布：`LEGACY_ANDROID_DATABASE_DISPOSITION` 与 `LEGACY_DEFAULT_USER_REMOVAL` 仍未解决并继续阻断发布。

## Android 产品体验修复 UX-001～UX-044 验收映射

以下映射对应 2026-09-02 最终测试树。类名和方法名均已在源码中核对并实际执行；一个 UX 可以由不同层级的组合证明共同关闭。

| UX | 实际自动化证明 | 最终结果 |
| --- | --- | --- |
| UX-001 | `AuthInputValidationTest#newPasswordUsesUnicodeCodePointsAndExactBoundaries`；`PasswordRecoveryInstrumentedTest#invalidCodeAndPasswordFieldsNeverPublishAResetRequest` | 通过 |
| UX-002 | `AuthInputValidationTest#newPasswordUsesUnicodeCodePointsAndExactBoundaries`；`PasswordRecoveryInstrumentedTest#invalidCodeAndPasswordFieldsNeverPublishAResetRequest` | 通过 |
| UX-003 | `AuthInputValidationTest#newPasswordUsesUnicodeCodePointsAndExactBoundaries` | 通过 |
| UX-004 | `AuthInputValidationTest#confirmationRequiresAValueAndExactPasswordMatch`；`PasswordRecoveryInstrumentedTest#emptyConfirmationHasFieldSemanticsAndNeverPublishesAResetRequest` | 通过 |
| UX-005 | `PasswordRecoveryInstrumentedTest#acceptedForgotPasswordRequestStaysOnOnePageAndStartsTheResendGate`；`AuthNavigationInstrumentedTest#allAuthRoutesRemainInsideTheAuthenticationRootAndBusinessEntriesStayAbsent` | 通过 |
| UX-006 | `PasswordRecoveryPolicyTest#acceptedRequestCreatesExactlySixtySecondMonotonicGate`；`PasswordRecoveryInstrumentedTest#acceptedForgotPasswordRequestStaysOnOnePageAndStartsTheResendGate` | 通过 |
| UX-007 | `PasswordRecoveryInstrumentedTest#validCodeRejectedByServerUsesOnlyTheUnifiedChallengeMessage` | 通过 |
| UX-008 | `AuthExperienceMockWebServerTest#forgotPasswordKeepsServerFailureOpaqueAndDoesNotInferRetryFromTheBody`、`#truncatedAcceptedResponseFailsInsteadOfPublishingAParsedResult`、`#networkFailureIsObservableAndCannotBecomeAnAcceptedResponse`；`PasswordRecoveryInstrumentedTest#serverAndTransportFailuresStayPageLevelAndNeverStartAResendGate` | 通过 |
| UX-009 | `AuthSensitiveStateInstrumentedTest#recoveryEmailMayRestoreButCodeAndPasswordsNeverDo`；`AuthNavigationInstrumentedTest#passwordAndVerificationCodeClearOnStateRestorationWhileOrdinaryEmailSurvives` | 通过 |
| UX-010 | `EndToEndDeviceTest#realBackendRegistrationRefreshDatabaseGateAndBusinessCrud`，由 `Task25DeviceBackendHarnessTest` 显式执行 | 通过 |
| UX-011 | `SyncPresentationPolicyTest#normalAndQueuedStatesStayQuietWhileDeleteAndConflictAreSpecial`；`ProductBusinessFlowsInstrumentedTest#finalTransactionRouteUsesRealStateAndHidesPendingDeletes`、`#budgetRouteShowsExactOverviewAndHidesPendingDeletes` | 通过 |
| UX-012 | `SyncPresentationPolicyTest#normalAndQueuedStatesStayQuietWhileDeleteAndConflictAreSpecial`；`ProductBusinessFlowsInstrumentedTest#finalTransactionRouteUsesRealStateAndHidesPendingDeletes` | 通过 |
| UX-013 | `SyncStatusUiTest#idleHasNoPermanentOnlineMessageAndOfflineHasTextSemantics`；`SyncPresentationPolicyTest#normalAndQueuedStatesStayQuietWhileDeleteAndConflictAreSpecial` | 通过 |
| UX-014 | `SyncStatusUiTest#realStatesUseAccessibleTextAndConflictOffersEntry`、`#persistedFailureRemainsVisibleWhenIssueScreenIsRecreated`；`ProductBusinessFlowsInstrumentedTest#conflictIsDiscoverableWithoutExposingQueuedTechnicalStates` | 通过 |
| UX-015 | `SyncUiStateTest#persistentConflictOverridesSuccessAndRevocationClearsPriorUserState`；`SyncStatusUiTest#persistedFailureRemainsVisibleWhenIssueScreenIsRecreated` | 通过 |
| UX-016 | `SyncUiStateTest#syncingExistsOnlyDuringRealCycleAndSuccessEventIsNotReplayed`、`#unchangedCompleteSnapshotIsQuietAndEmitsNoCompletedEvent`、`#authenticationRecoveryWithoutCompletedBusinessSyncIsNeverSuccess` | 通过 |
| UX-017 | `AuthNavigationInstrumentedTest#allAuthRoutesRemainInsideTheAuthenticationRootAndBusinessEntriesStayAbsent`、`#lockedOfflineIsNotLoginAndKeepsExplicitOfflineActionsReachable` | 通过 |
| UX-018 | `AuthDatabaseGateInstrumentedTest#matchingAuthenticationAloneOpensOneTestDatabaseAndAccountSwitchRevokesStaleHandle`；`ProductNavigationInstrumentedTest#productNavigationHasExactlyFourApprovedDestinations` | 通过 |
| UX-019 | `DualAccountIsolationTest#switchSeparatesDatabaseRepositoryOutboxConflictAndSyncState`；`SyncUiStateTest#revokePreventsDelayedSuccessRestorationFromPublishingPersistentState` | 通过 |
| UX-020 | `TransactionRepositoryInstrumentedTest#createUpdateReadPreserveIdsVersionAndCanonicalOutboxOrder`、`#entityAndOutboxFailuresRollbackBothDirections`；`BudgetRepositoryInstrumentedTest#budgetAndTransactionShareAtomicMonotonicOutboxAndStaleFails`、`#entityAndOutboxFailuresRollbackTogether` | 通过 |
| UX-021 | `ProductExperienceSourcePolicyTest#productEntrypointCannotReachLegacyOrUnapprovedFeatures`；`LegacyPersistenceSourceBanTest#plannedLegacyPersistenceAndNetworkSourcesAreAbsent`；`MoneyTypeBanTest#authoritativeBusinessSourcesContainNoFloatOrDoubleMoney` | 通过 |
| UX-022 | `ProductNavigationInstrumentedTest#productNavigationHasExactlyFourApprovedDestinations`；`ProductBusinessFlowsInstrumentedTest#finalTransactionRouteUsesRealStateAndHidesPendingDeletes`、`#budgetRouteShowsExactOverviewAndHidesPendingDeletes`；`ProductExperienceAccessibilityInstrumentedTest#fourProductDestinationsAreReadableClickableAndMeetMinimumTargetSize` | 通过 |
| UX-023 | `ProductExperienceSourcePolicyTest#userVisibleProductStringsContainNoEngineeringTerms`；`ProductExperienceAccessibilityInstrumentedTest#fieldErrorsAreAttachedToTheirFieldsAndClearAfterValidEditing` | 通过 |
| UX-024 | `LogoutAndDeletionUiTest#ordinaryLogoutHasOnlyTheProductTitleExplanationAndTwoActions` | 通过 |
| UX-025 | `LogoutAndDeletionUiTest#deletionRequiresSecondExplicitConfirmationAndStatesServerIsPreserved`；`LocalDataDeletionInstrumentedTest#deletesOnlyCurrentTestUserDatabaseSidecarsAndWrappedKey` | 通过 |
| UX-026 | `EndToEndDeviceTest#realBackendRegistrationRefreshDatabaseGateAndBusinessCrud`；`LogoutAndDeletionUiTest#offlineDialogOffersExactlyLockLocalOnlyAndCancelWithWarning`；完整认证 instrumentation 回归 | 通过 |
| UX-027 | `SecretLoggingPolicyTest#completeProductionKotlinTreeUsesOnlyTypedSafeDiagnosticLogger`、`#productionApplicationDisablesSqlCipherLoggingBeforeAnyOtherInitialization`；`ManifestSecurityPolicyTest#mergedAndPackagedManifestsAreFailClosed`、`#compiledNetworkConfigurationAllowsOnlyDebugLoopbackCleartext` | 通过 |
| UX-028 | `AuthInputValidationTest#verificationCodeAcceptsExactlySixAsciiDigits`；`PasswordRecoveryInstrumentedTest#invalidCodeAndPasswordFieldsNeverPublishAResetRequest` | 通过 |
| UX-029 | `PasswordRecoveryInstrumentedTest#invalidCodeAndPasswordFieldsNeverPublishAResetRequest`、`#validCodeRejectedByServerUsesOnlyTheUnifiedChallengeMessage` | 通过 |
| UX-030 | `AuthInputValidationTest#newPasswordUsesUnicodeCodePointsAndExactBoundaries`；`AuthFieldValidationInstrumentedTest#registrationUsesCodePointBoundsAndClearsAnExpiredFieldError` | 通过 |
| UX-031 | `AuthInputValidationTest#newPasswordUsesUnicodeCodePointsAndExactBoundaries` | 通过 |
| UX-032 | `AuthInputValidationTest#emptyPasswordsHaveAStableFieldError`、`#newPasswordUsesUnicodeCodePointsAndExactBoundaries`；`AuthFieldValidationInstrumentedTest#registrationUsesCodePointBoundsAndClearsAnExpiredFieldError`；`PasswordRecoveryInstrumentedTest#invalidCodeAndPasswordFieldsNeverPublishAResetRequest` | 通过 |
| UX-033 | `AuthInputValidationTest#confirmationRequiresAValueAndExactPasswordMatch`；`PasswordRecoveryInstrumentedTest#emptyConfirmationHasFieldSemanticsAndNeverPublishesAResetRequest`、`#invalidCodeAndPasswordFieldsNeverPublishAResetRequest` | 通过 |
| UX-034 | `AuthFieldValidationInstrumentedTest#loginShowsFieldErrorsAndAllowsANonEmptyHistoricalShortPassword` | 通过 |
| UX-035 | `AuthViewModelValidationTest#loginAllowsNonEmptyHistoricalShortPasswords`；`AuthFieldValidationInstrumentedTest#loginShowsFieldErrorsAndAllowsANonEmptyHistoricalShortPassword` | 通过 |
| UX-036 | `AuthErrorDisclosureInstrumentedTest#unknownAccountAndWrongPasswordResponsesHaveExactlyTheSameUserPresentation` | 通过 |
| UX-037 | `AuthFieldValidationInstrumentedTest#loginShowsFieldErrorsAndAllowsANonEmptyHistoricalShortPassword`；`PasswordRecoveryInstrumentedTest#emptyConfirmationHasFieldSemanticsAndNeverPublishesAResetRequest`；`ProductExperienceAccessibilityInstrumentedTest#fieldErrorsAreAttachedToTheirFieldsAndClearAfterValidEditing` | 通过 |
| UX-038 | `AuthFieldValidationInstrumentedTest#registrationUsesCodePointBoundsAndClearsAnExpiredFieldError`；`ProductExperienceAccessibilityInstrumentedTest#fieldErrorsAreAttachedToTheirFieldsAndClearAfterValidEditing` | 通过 |
| UX-039 | `AuthErrorDisclosureInstrumentedTest#registrationConflictAndRequestFailuresStayPageLevelAndNeverBecomePasswordErrors` | 通过 |
| UX-040 | `AuthSensitiveStateInstrumentedTest#recoveryEmailMayRestoreButCodeAndPasswordsNeverDo`；`SecretLoggingPolicyTest#completeProductionKotlinTreeUsesOnlyTypedSafeDiagnosticLogger`；最终敏感输出扫描 | 通过 |
| UX-041 | `PasswordRecoveryPolicyTest#strictRetryAfterExtendsButNeverShortensTheClientGate`、`#serverWaitAndSuccessfulClientWaitRemainIndependentAndUseTheLaterDeadline`、`#messageRoundsUpAndUsesMinutesAndSeconds`；`PasswordRecoveryInstrumentedTest#legalRetryAfterUsesServerCountdownAndSuppressesAdditionalRequests` | 通过 |
| UX-042 | `PasswordRecoveryPolicyTest#invalidRetryAfterNeverCrashesOrCreatesAnUnboundedWait`、`#malformedRateLimitDoesNotCreateOrResetTheSuccessfulRequestGate`；`AuthExperienceMockWebServerTest#forgotPasswordKeepsRetryAfterInTheHeaderAndUsesTheExistingEndpoint` | 通过 |
| UX-043 | `PasswordRecoveryInstrumentedTest#acceptedForgotPasswordRequestStaysOnOnePageAndStartsTheResendGate`、`#legalRetryAfterUsesServerCountdownAndSuppressesAdditionalRequests`；`PasswordRecoveryPolicyTest#malformedRateLimitDoesNotCreateOrResetTheSuccessfulRequestGate` | 通过 |
| UX-044 | `AuthErrorDisclosureInstrumentedTest#loginRateLimitAndServerFailureRemainRequestLevelMessages`、`#registrationConflictAndRequestFailuresStayPageLevelAndNeverBecomePasswordErrors`；`PasswordRecoveryInstrumentedTest#serverAndTransportFailuresStayPageLevelAndNeverStartAResendGate` | 通过 |

最终执行：Android JVM 173/173；完整 instrumentation 在模拟器与真机各 109 项，均 0 failures/errors、6 个真实后端条件 skipped；随后 `Task25DeviceBackendHarnessTest` 1/1、0 skipped 显式覆盖这些条件流程。UX 编号连续性和映射数量为 44/44。
