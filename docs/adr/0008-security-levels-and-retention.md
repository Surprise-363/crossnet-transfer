# 0008 密级、留存与到期清理

状态：已接受（已实现，T-023 / T-113）
关联：`AGENTS.md` 不变量 23/24；`docs/spec/api.md` 4.2；代码 `SecurityLevelService`、`RetentionCleanupService`、`SecurityLevelInitializer`

## 背景

传输任务需要按数据敏感度分级管理，并满足“到期删除、不可恢复”的合规诉求。早期只有全局 `expireDays`，无法按密级差异化留存，也无法证明删除后不可恢复。B1b 加密落地后，清理语义需要与密钥销毁衔接。

## 决策

1. **密级数据化，任务只存快照**。`security_level` 内置 A 公开 30 天 / B 内部 90 天 / C 秘密 180 天 / D 机密 365 天，可增改；任务与批次只保存 `securityLevelCode`，改名/停用不影响历史任务，展示名缺失时回退 code。
2. **默认密级经配置，不写死**。创建未指定时取 `ConfigService app.security.default-level`（默认 B），必须存在且启用；默认密级不允许停用/删除。批量子任务继承批次密级，不重新解析。
3. **审批流选择顺序固定**：请求 `flowCode` → 密级 `defaultFlowCode` → `app.approval.default-flow`；显式或密级指定的流程必须存在且启用。
4. **有效期优先显式，其次密级留存**。`expireDays` 优先（0=无到期）；否则按密级 `retentionDays`（0=永久）。`app.transfer.default-expire-days` 仅保留兼容，不再参与创建。
5. **清理是独立后台任务，按任务独立事务**。注册在 `JobScheduler`（handler `retention-cleanup`，默认 24 小时）；仅处理 `status∈{TRANSFERRED,RECEIVED}`、`expireAt<=now`、`purgedAt` 为空的任务。顺序：删除 released 文件 → `releasedPath=null` → `purgedAt=now` → 写 `RETENTION_PURGED` 事件与“留存清理”审计。单个失败只记日志，不中断其它任务。
6. **清理后不可下载、不可预览**。下载（旧接口、`download/start`、令牌内容）与预览均 403「文件已按留存策略清理」，`permissions.canDownload=false`。
7. **删除强度分级表述**。加密任务删除密文并清空 `encryptionIv/wrappedKey`（crypto-erase）；历史明文任务仅在 `secureDelete=true` 的密级下随机覆写后删除，审计标注 `legacy overwrite`，不宣称物理擦除。内置密级不可删；被任务/批次引用返回 409；默认密级不可停用/删除。

## 备选方案

- 每个任务复制完整密级配置：改名/改留存会篡改历史语义，否决。
- 到期由前端或人工删除：不可审计、不可保证，否决。
- 清理时只置标记保留文件：不满足留存删除要求，否决。
- 对所有明文文件宣称“安全擦除”：技术上不成立，否决（只承诺 crypto-erase 与 legacy overwrite 两种事实）。

## 后果

- `expire_at` 语义已变更：未传 `expireDays` 时取密级留存，既有调用方若依赖旧的 7 天默认值需显式传参。
- 密级种子初始化（`SecurityLevelInitializer`，@Order 15）必须先于 DataSeeder；新增内置密级需幂等，业务默认值统一读 `ConfigService`。
- 清理依赖后端时钟与调度器；调度器停摆会导致到期文件滞留，需监控 `sys_job_log`。
- 加密任务已 crypto-erase 时 `encrypted=true` 但 `wrapped_key` 为空，任何解密尝试都应拒绝而不是报错重试。
- 密级与 DLP/病毒扫描相互独立：密级不改变扫描处置，扫描结论也不自动提升密级（当前无自动定级，待确认是否需要）。