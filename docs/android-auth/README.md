# Android 认证项目记忆

## 当前状态

- 分支：`feature/android-auth-cutover`
- 设计基线：`01ea4563f146d9a2b9b517bfd1a4903910efc0a7`
- 目标：设计 Android 认证接入、每用户加密 Room、个人账本离线同步，以及所需的后端 V5 最小契约和设备 Session 上限。
- 当前阶段：Cutover Task 11A～18 已按独立提交实施并完成本地验收。
- 当前事实：Android 认证、安全存储、每用户加密数据库、受控 V5 client、personal Transaction/Budget 本地原子 Outbox、Category 原子缓存及个人账本 UI 已实现；Push/Pull、冲突解决、AI、共享与发布尚未实现。
- 范围边界：本目录记录设计记忆，不是代码实施完成证明。

## 文档索引

| 文档 | 职责 |
| --- | --- |
| [正式设计](../superpowers/specs/2026-07-20-android-authentication-and-user-data-design.md) | “做什么、为什么”的最高权威 |
| [DECISIONS.md](DECISIONS.md) | 已确认且不得擅自改变的架构决策 |
| [INVARIANTS.md](INVARIANTS.md) | 安全、数据隔离、同步与兼容性不变量 |
| [WORKSTREAMS.md](WORKSTREAMS.md) | 工作流、目标、依赖、风险和验收方向 |
| [TEST_MATRIX.md](TEST_MATRIX.md) | 需求与风险对应的测试覆盖门禁 |
| [RISK_REGISTER.md](RISK_REGISTER.md) | 风险、触发条件、影响、缓解和安全失败行为 |
| [PROGRESS.md](PROGRESS.md) | 只追加、不覆盖历史的执行日志 |

## 权威顺序

1. 正式设计文档是“做什么、为什么”的最高权威。
2. `DECISIONS.md` 记录已经确认且不得擅自改变的决策。
3. `INVARIANTS.md` 记录安全、数据隔离和兼容性不变量。
4. 后续经单独审核的正式 implementation plan 负责“按文件和步骤怎么实施”。
5. `WORKSTREAMS.md` 只记录工作流、目标、依赖、注意事项和验收方向，不替代后续逐任务实施计划。
6. `TEST_MATRIX.md` 是测试覆盖门禁。
7. `RISK_REGISTER.md` 记录风险、触发条件、影响和缓解措施。
8. `PROGRESS.md` 是追加式执行日志。
9. 如果文档之间出现矛盾，Codex 必须停止实施并请求确认，不能自行选择。
10. 每个后续 Codex 对话开始前必须先按下述顺序读取相关文档。

## 每次开工前必读顺序

1. 根 `AGENTS.md`、`README.md` 和 `docs/architecture.md`。
2. 本文件。
3. 正式设计文档。
4. `DECISIONS.md` 与 `INVARIANTS.md`。
5. 与任务相关的 `WORKSTREAMS.md`、`TEST_MATRIX.md` 和 `RISK_REGISTER.md` 条目。
6. `PROGRESS.md` 最新记录。
7. 经审核的正式 implementation plan；没有计划时不得直接实施。
8. 涉及后端时额外读取 `backend/AGENTS.md`、`docs/backend-architecture.md`、后端认证 v2.1 设计及其审计修复设计。

## 工作规则

- 不提供游客模式，不允许认证前进入主界面或打开用户数据库。
- 每次实施只能执行已审核计划中的一个清晰任务，并在完成后追加 `PROGRESS.md`。
- API 路径、请求、响应或状态码变化必须同时检查 Android 与后端。
- 文档、代码和运行结果不一致时，先报告差异；当前事实以可验证代码和运行结果为准。
- 不得把尚未实现的 Push/Pull、冲突解决、共享账本、AI 或生产部署写成已经实现。
- 不得复制、记录或提交真实密码、Token、私钥、Pepper、数据库凭据、SMTP 凭据、验证码或真实 `.env` 内容。
- 环境核查只能记录变量是否存在，不得读取或输出真实值。
- 发布准备必须同时检查 `LEGACY_ANDROID_DATABASE_DISPOSITION` 与 `LEGACY_DEFAULT_USER_REMOVAL`。

## 当前范围

包括认证入口和状态机、安全凭据、每用户加密 Room、个人账本离线 outbox、实体级顺序与失败隔离、物理删除的直接响应证据与完整快照缺失证据、逐实体类型验收后的全量快照合并、同步和冲突 UI、V5 最小业务契约、每用户最多五个设备 Session，以及端到端验收。

明确不包括 Redis、正式 AI 服务、共享账本业务实现、WorkManager 后台同步、快速账号切换、生物识别离线解锁、多币种、旧数据库自动导入和生产部署。
