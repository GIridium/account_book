# LEGACY_DEFAULT_USER_REMOVAL

## 状态

- 发布状态：**未解决，阻断公开发布**。
- 当前负责人：尚未由后端产品/数据负责人指定；在指定负责人并批准数据处置方案前不得关闭本门禁。
- Task 26 结论：不删除、不迁移、不改写 LEGACY `default_user` 或相关 migration/Flyway history。

## 已验证事实

- 后端普通认证和业务运行时已经使用 JWT canonical userId，不再把 `default_user` 作为运行时身份。
- `default_user` 只作为不可登录的 LEGACY 历史主体保留；跨用户与不存在资源继续使用受控 404。
- V1～V5 migration 在 Task 25 随机临时 schema 中验证通过；V1～V4 Git blob 与规范 LF SHA-256 保持受保护基线不变。
- Task 25 后端完整测试连续两轮通过，显式 Device E2E 真实执行通过；这些结果只证明现有隔离与契约，不代表历史 LEGACY 数据已经处置。

## 发布前独立后端任务

后续独立后端任务必须先完成设计和数据审计，再决定删除、迁移、归档或其他受控处置。至少需要：

1. 识别 `default_user` 及其 Transaction、Budget、Category、共享遗留关系和其他外键影响；
2. 定义业务所有权、用户告知、备份/恢复和不可逆操作授权；
3. 使用新增 migration 或经批准的受控运维流程，不修改 V1～V5 历史文件，不执行 Flyway repair/clean；
4. 在隔离测试数据库验证空库、历史数据、失败回滚、重复执行和引用完整性；
5. 证明正常认证、V5、Session、限流和跨用户隔离没有回归；
6. 由产品与后端数据负责人记录批准和发布验收证据。

Task 26 没有获得上述数据处置决定，因此本门禁继续阻断公开发布，不能由 `LEGACY_ANDROID_DATABASE_DISPOSITION` 或客户端测试结果替代。
