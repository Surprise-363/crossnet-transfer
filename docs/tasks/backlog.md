# 任务板

规则：
- 状态：`todo` / `doing` / `done` / `blocked`。
- 每个任务必须有可执行验收方式；完成时同步规格与 ADR。
- AI 代理开始工作前先把任务置为 `doing`，完成后置 `done` 并补完成记录。

## 基线（已完成）

| ID | 任务 | 状态 | 验收/验证 |
|---|---|---|---|
| T-001 | 用户/角色/网络域 + JWT 登录 | done | e2e：四类账号登录、越权 403 |
| T-002 | 传输任务模型与状态机 | done | e2e：提交/通过/驳回/重提/取消 |
| T-003 | 分片上传 + 断点续传 + SHA-256 | done | e2e：中断 2/3 片后 init 续传、哈希一致 |
| T-004 | 隔离区/接收区摆渡与接收下载 | done | e2e：下载内容哈希一致 |
| T-005 | 审计日志与用户管理 | done | e2e：关键动作审计覆盖 |
| T-006 | Vue3 全页面与断点续传上传器 | done | 浏览器实测：登录→上传→提交→审批→接收箱 |
| T-007 | 窄屏响应式修复 | done | 768px 视口截图无页面级横向溢出 |
| T-008 | 后端自动化测试（单元 + MockMvc 集成） | done | `mvn test`：11 项全绿（H2 MySQL 模式） |
| T-009 | 前端 Vitest 单测（格式/续传/组件） | done | `npm test`：12 项全绿 |
| T-010 | CI 流水线（后端/前端/MySQL E2E） | done | `.github/workflows/ci.yml` 三作业 |
| T-011 | 管理端审计统计看板 | done | `/api/stats/overview` + ECharts 页面；集成与 E2E 断言通过 |
| T-012 | 真实文件类型识别与高危拦截 | done | Tika 检测 + 扩展名黑名单；单测/集成/E2E 覆盖 |
| T-013 | 下载有效期与次数限制 | done | DownloadPolicy + 下载计数；单测/集成/E2E 覆盖 |
| T-014 | 邮件通知与用户邮箱 | done | 异步通知、默认关闭；用户管理支持邮箱；Mockito 单测 |
| T-015 | 审批工作台与转审 | done | 待办/已办/我发起 + 计数、指定审批人、转审、超时提醒；单测/集成/E2E 覆盖 |
| T-016 | 任务时间轴与安全证据 | done | task_event 全链路事件 + 详情安全证据卡 |
| T-017 | 邮件模板、记录与重发 | done | 6 类模板初始化、渲染发送、SENT/FAILED/SKIPPED、失败重发、管理页 |
| T-018 | A 期：双门户 + 系统信息 + 系统配置 | done | /admin 布局与路由、运行时配置覆盖、系统信息接口；浏览器验证 |
| T-019 | B 期：角色/区域动态化 + 权限点鉴权 | done | SysRole/SysZone/权限点、旧库迁移、角色/区域管理页；权限回收即时生效 |
| T-020 | C 期：审批流引擎 + 定时任务 + 邮件自动重发 | done | 多级流程逐节点推进、任务启停/周期/日志、FAILED 退避重试；会签 ALL 暂按 ANY（见 T-104） |
| T-101 | AI 原生开发流程改造（本任务） | done | AGENTS/spec/ADR/tasks/verify 脚本就绪 |
| T-021 | IP 驱动区域 + 传输通道 | done | SysZone ipRanges/excludeRanges、IpUtil/ClientIpResolver（可信代理 XFF）、/api/channels、创建源区域取自 IP、下载 IP 属目标区域校验；IpUtilTest + ChannelIpIntegrationTest + 既有集成/E2E 更新（per-user XFF、srcZoneCode/dstZoneCode） |
| T-022 | A 期传输体验包：断点续传下载 + 批量父子任务 + ZIP 打包 + 同安全域秒传 | done | `POST /tasks/{id}/download/start` + Range `download/content`（206、令牌、计数只在 start）；`/api/batches` 父子任务全流程与 ZIP（中文名去重）；秒传 dedup。验证：`DownloadResumeIntegrationTest`、`BatchFlowIntegrationTest`、`downloader.test.js`、`BatchesView.test.js`；`mvn test` 70、`npm test` 32、`node scripts/e2e-test.mjs` 67 全绿 |
| T-023 | B1a 密级体系 + 留存策略 + 到期物理清理 | done | 密级表与 A/B/C/D 种子、创建时密级/审批流/有效期解析、`retention-cleanup` 任务（普通删除）、清理后下载 403、管理端密级页与用户端密级下拉/标签。验证：`SecurityLevelRetentionIntegrationTest`、`useSecurityLevels.test.js`、`AdminSecurityLevelsView.test.js`；`mvn test` 74、`npm test` 37、`node scripts/e2e-test.mjs` 80 全绿 |
| T-113 | B1b 文件静态加密（AES-256-GCM）+ 安全擦除 | done | `CryptoService`（每文件随机 DEK + KEK 包裹、分帧 GCM 流式解密、crypto-erase）；上传完成加密落盘并删除明文；摆渡保持密文；下载（旧接口/令牌 Range/批量 ZIP）透明解密且 Content-Length/SHA 按明文；秒传复制密文与密钥元数据；留存清理销毁 `wrapped_key/encryptionIv`，历史明文 `secureDelete` 走 legacy overwrite；管理端仅暴露 `app.crypto.enabled/key-version`，KEK 仅环境变量。验证：`CryptoServiceTest`、`CryptoStorageIntegrationTest`、`PlaintextLegacyIntegrationTest`；`mvn test` 85、`npm test` 37、`node scripts/e2e-test.mjs` 83 全绿 |
| T-114 | B2 ClamAV 病毒扫描 + DLP 规则库（默认告警放行，可配置阻断） | done | `VirusScanner`/`ClamAvScanner`（clamd TCP INSTREAM，默认关闭）+ `DlpService`（Tika 文本抽取 ≤5MB、启用规则正则匹配、详情只含规则名/次数）+ `ScanPolicy`（病毒 INFECTED 按 `app.scan.action`，DLP 命中规则 BLOCK 才阻断）；管线固定在 SHA-256/Tika 与加密之间，拦截时清理 quarantine/chunks、回 `NOT_STARTED`、提交 `VIRUS_BLOCKED`/`DLP_BLOCKED` 事件与审计后返回 400；`DlpRule` 实体与种子（身份证/银行卡/手机号，全 WARN）、`/api/admin/dlp-rules` CRUD + `/test`；TaskDto 增加 virusScan*/dlp*，BatchDto 增加 virusAlert/dlpAlert；前端 `/admin/dlp`（CRUD + 正则在线测试）与证据卡/列表徽标。验证：`DlpServiceTest`、`ClamAvScannerTest`、`ScanPolicyTest`、`ScanDlpIntegrationTest`、`AdminDlpRulesView.test.js`；`mvn test` 106、`npm test` 41、`node scripts/e2e-test.mjs` 89 全绿 |
| T-115 | C 在线预览（PDF/图片/文本）+ 动态水印 | done | `PreviewService`（权限同详情、released→quarantine 文件选择、加密经 `CryptoService` 解密流、类型白名单含 text/*、`app.preview.max-bytes` 默认 20MB→413、文本前 200KB 截断并注明、inline/no-store/nosniff、写“预览文件”审计、不计数）+ `GET /tasks/{id}/preview` 同步写响应与 `GET /tasks/{id}/preview/meta`；前端 `previewApi.meta/preview`、`PreviewDialog`（blob→objectURL、图片 `<img>`、PDF iframe、文本 `<pre>` 转义、水印覆盖层）、TaskDetailDrawer 与接收箱“预览”按钮。验证：`PreviewServiceTest`、`PreviewIntegrationTest`、`PreviewDialog.test.js`、`preview.test.js`；`mvn test` 111、`npm test` 49、`node scripts/e2e-test.mjs` 94 全绿 |

## 后续候选（todo）

| ID | 任务 | 状态 | 优先级 | 验收/验证 |
|---|---|---|---|---|
| T-102 | 真实双节点中继与摆渡投递 | todo | P1 | 源/目标两实例通过中继完成一次传输；协议兼容现有任务模型 |
| T-103 | 文件/分片生命周期 GC | todo | P1 | 定时清理超期隔离区、孤儿分片、已取消任务；指标可查 |
| T-104 | 会签(ALL)与条件路由 | todo | P2 | 多级顺序审批已完成(T-020)；剩真正会签(需节点多人明细)与按密级/大小条件路由 |
| T-105 | 秒传与内容指纹去重 | done | P2 | 同发送人/接收人/通道 + 相同 SHA-256 且已摆渡时跳过上传（T-022）；跨用户/跨区域不启用 |
| T-106 | 病毒扫描/敏感内容检测钩子 | done | B2（T-114）：ClamAV 默认关闭、DLP 默认告警放行，可配阻断；命中写证据/事件/审计 |
| T-113 | B1b 文件加密存储 + 安全擦除 | done | AES-256-GCM 落盘、KEK/DEK 密钥托管；到期清理销毁密钥（crypto-erase），历史明文按 `secure_delete` 覆写并审计 legacy overwrite（见 T-023 行） |
| T-107 | 对象存储适配（S3/MinIO） | todo | P2 | StorageService 抽象出 SPI；本地实现保持默认 |
| T-108 | 可观测性（指标/健康检查） | todo | P2 | `/actuator/health`、上传速率/失败率指标 |
| T-109 | 自动生成 OpenAPI 契约 | todo | P2 | `/v3/api-docs` 可用且与 controller 同步 |
| T-110 | 测试数据库隔离与自动清理 | todo | P1 | verify 使用独立库，跑完自动清理，不污染演示数据 |
| T-111 | 浏览器自动化 E2E（Playwright） | todo | P2 | 一条命令覆盖登录、上传、审批、下载 |
| T-112 | 审计日志导出与检索增强 | todo | P3 | 按时间/动作/用户导出 CSV |

## 当前状态摘要

- 产品功能：v1.0 基线可用并已端到端验证；A 期“传输体验包”（断点续传下载、批量父子任务、ZIP 打包、同安全域秒传）、B1a（密级体系、留存策略、到期清理）、B1b（文件静态加密、crypto-erase）、B2（ClamAV 病毒扫描 + DLP 规则库，默认告警放行）与 C（在线预览 PDF/图片/文本 + 动态水印）已交付。
- 工程形态：AI 可维护；规格、决策、任务、可执行验收齐备。
- 已知限制：单服务模拟；大文件下载与批量 ZIP 受浏览器内存限制且 ZIP 不支持续传；秒传仅同安全域复制副本；在线预览仅 PDF/图片/文本（Office 不做转换、需下载查看），单文件上限 20MB（可配）、文本只显示前 200KB，水印为客户端叠加（可被开发者工具移除，非防篡改）；GCM 单帧解密需缓冲，Range 解密需从文件头开始；仅支持单 KEK，丢失 KEK 将无法解密历史文件（无轮换/恢复机制）；病毒扫描默认关闭（未安装 clamd 时为 SKIPPED），clamd `StreamMaxLength` 限制大文件；DLP 仅文本/文档抽取（≤5MB，无 OCR、不扫压缩包内嵌套文件），种子规则可能误报（默认 WARN 放行）。