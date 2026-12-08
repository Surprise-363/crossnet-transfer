# AGENTS.md — 跨网文件传输系统开发契约

本文件是 AI 代理与人类开发者进入本仓库的第一入口。任何改动前先读本文件，再读对应规格文档。

## 1. 项目定位

企业内部跨网文件传输系统（单服务双端模拟）：分片断点续传 + 审批摆渡 + 接收下载 + 审计。
- 技术栈：Spring Boot 3.5.3 / Java 21 目标字节码（本机 JDK 25）/ MySQL 8.4 / Vue 3 + Element Plus + Vite。
- 数据：MySQL 位于 VMware 虚拟机 `192.168.113.101:3306`，库名 `crossnet_transfer`，连接参数由 `db-config.cmd` 或环境变量注入。
- 运行形态：后端 `:8080`，前端 `:5173`（Vite 代理 `/api`）。

## 2. 必读顺序

1. `AGENTS.md`（本文件）
2. `docs/AI_NATIVE.md` — AI 开发闭环、人工介入点、产物与边界
3. `docs/spec/P0.md` — 本期范围、场景与验收索引
4. `docs/spec/product.md` — 需求与验收标准（行为权威）
5. `docs/spec/architecture.md` — 模块、时序、存储、安全
6. `docs/spec/data-model.md` — 实体、状态机、不变量
7. `docs/spec/api.md` — 接口契约
8. `docs/spec/testing.md` — 测试金字塔、命令、CI
9. `docs/spec/deployment.md` — 拓扑、发布、运维
10. `docs/tasks/P0.md` 与 `docs/tasks/backlog.md` — 任务与状态
11. `docs/adr/*.md`、`docs/decisions/*.md` — 已定架构决策（不要静默推翻）
12. `docs/verification.md` — 最近验证命令与结果

## 3. 常用命令

```powershell
# 本地 JDK21（项目级，不改系统全局）：复制样例并填路径；start-backend / verify-all / npm 脚本会读取
copy jdk-config.sample.cmd jdk-config.cmd

# 数据库配置（首次）
copy db-config.sample.cmd db-config.cmd   # 填入虚拟机 MySQL 信息

# 后端编译 / 打包
tools\apache-maven-3.9.9\bin\mvn.cmd -f backend\pom.xml -DskipTests package

# 启动（读取 db-config.cmd）
start-backend.cmd
start-frontend.cmd

# 前端构建
cd frontend; npm install; npm run build

# 后端单元 + 集成测试（H2，无需 MySQL）
tools\apache-maven-3.9.9\bin\mvn.cmd -f backend\pom.xml test

# 前端单元测试（Vitest）
cd frontend; npm test

# 全部单元/集成测试
npm test

# 端到端验收（需后端已启动、库中有演示账号）
node scripts/e2e-test.mjs

# 一键构建 + 验收
powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1

# 清理验收数据（在 MySQL 虚拟机内执行）
ssh root@192.168.113.101 'set -a; . /root/mysql-root.env; set +a; docker exec -i mysql84 mysql -uroot -p"$MYSQL_ROOT_PASSWORD" crossnet_transfer' < scripts/cleanup-e2e.sql
```

MySQL 虚拟机启动（无界面）：
`"C:\Program Files (x86)\VMware\VMware Workstation\vmrun.exe" -T ws start "D:\Virtual Machines\CentOS7_MySQL\CentOS7_MySQL.vmx" nogui`

## 4. 仓库地图

```
backend/                 Spring Boot 后端
  src/main/java/com/crossnet/transfer/
    common/              ApiResponse、异常、全局处理
    config/              SecurityConfig、DataSeeder、Rbac/Flow/Job/Mail/安全级初始化
    controller/          auth/tasks/upload/batches/users/audit/security-levels/dlp-rules
    dto/                 请求/响应 record
    entity/              JPA 实体与枚举（含 SecurityLevel / DlpRule / ScanStatus / DlpSeverity / DlpAction）
    repository/          Spring Data JPA
    security/            JWT、CustomUserDetails、CurrentUser、IpUtil（CIDR）、ClientIpResolver（可信代理/XFF）
    service/             Task/Upload/Batch/Storage/User/Audit/FileTypeGuard/DownloadPolicy/Stats/Notification/ApprovalTimeout/Mail/TaskEvent/SecurityLevel/RetentionCleanup/Crypto/ClamAvScanner(VirusScanner)/DlpService/DlpRuleService/ScanPolicy/PreviewService
  src/test/java/         后端单元测试 + MockMvc 集成测试（H2）
  src/test/resources/    application-test.yml（H2 MySQL 模式）
frontend/                Vue 3 前端
  src/api/               axios 封装与 API 集合
  src/components/        UploadDialog、TaskDetailDrawer、TaskStatusTag、DownloadDialog、PreviewDialog
  src/composables/       useWideScreen、useZones、useSecurityLevels
  src/views/             登录、工作台、传输、批量传输、审批工作台、接收箱、统计看板、用户、邮件、审计、密级管理、DLP 规则
  src/utils/             格式化、Chunker（断点续传上传）、downloader（Range 下载/断点记录）、preview（预览 MIME 判断）
deploy/                  发布脚本（backend/frontend/healthcheck）与 nginx 配置
scripts/                 e2e 验收、构建/测试包装、一键验证、数据清理 SQL
sql/init.sql             建库脚本（表由 JPA 自动创建）
storage/                 quarantine（隔离区）/ released（接收区），勿提交
docs/
  AI_NATIVE.md           AI 开发闭环、工具链、人工介入点、边界
  spec/                  产品、P0 范围、架构、数据模型、API、测试、部署
  adr/                   新 ADR（0006+）；decisions/ 为 0001-0005 历史决策
  tasks/                 P0 任务表、backlog、任务模板
  verification.md        最近验证命令、结果、已知边界
Jenkinsfile              Jenkins 流水线（SCM 轮询 → 构建 → 部署 → 健康检查）
.github/workflows/ci.yml CI：后端测试、前端测试+构建、MySQL E2E
```

## 5. 架构不变量（违反即视为缺陷）

1. 任务状态机仅允许：`DRAFT → PENDING_APPROVAL → TRANSFERRED → RECEIVED`，`PENDING_APPROVAL → REJECTED → PENDING_APPROVAL`，`DRAFT/PENDING_APPROVAL/REJECTED → CANCELLED`。
2. 只有发送人可上传/提交/取消；只有接收人可确认接收/下载；审批员或管理员可审批/驳回；管理员可查看全部与审计。
3. 传输通道为有序区域对（src→dst，src!=dst）：`senderZone` 必须由创建时登录 IP 解析得到（不再用发送者账号 zone），IP 不在任何区域禁止发起；`receiverZone` 须启用、!=src 且等于接收人账号 zone。区域 IP 段（CIDR）允许重叠。
4. 提交审批前 `uploadStatus` 必须为 `COMPLETED`；审批通过时必须再次校验。
5. 文件完整性：创建任务即声明 SHA-256；合片后强校验，不一致禁止继续。
6. 分片上传协议：`POST` multipart；分片大小由服务端任务字段决定；写入幂等（唯一键 + `INSERT IGNORE`）。
7. 文件生命周期：上传与合片在 `storage/quarantine/{taskId}`；审批通过复制到 `storage/released/{taskId}/`，随后清理隔离区。
8. 敏感动作必须写审计：登录、创建、上传完成、提交、通过、驳回、摆渡、接收、下载、用户变更。
9. API 统一返回 `{code,message,data}`，`code=0` 成功；异常经 `GlobalExceptionHandler`。
10. 对外只返回 DTO，不直接序列化实体；懒加载字段必须在事务内映射。
11. 高危扩展名在创建时拦截；合片后必须用 Tika 检测真实 MIME，命中可执行类型要清理文件并审计。
12. 下载必须经过 `DownloadPolicy`：过期或次数用尽返回 403，每次成功请求计数 +1；下载者当前 IP 解析区域必须包含 `receiverZone`，否则 403「当前 IP 不属于目标区域」；`prepareDownload` 与 `permissions.canDownload` 必须一致。
13. 审批任务可指定当前审批人：`assignedApprover` 非空时仅该人或管理员可审批/驳回/转审；提交与转审重置 `approvalDueAt`。
14. 所有关键流转必须写 `task_event`；邮件必须经 `MailService` 记录（SENT/FAILED/SKIPPED），禁止绕过模板与发送记录直接发信。
15. 鉴权基于权限点（`PermissionCodes`），不得 reintroduce 硬编码 Role/NetworkZone 枚举；管理端接口用 `hasAuthority('admin:access')`。
16. 审批按流程实例逐节点推进：仅当前节点审批人（或 assignedApprover/admin）可操作；末节点通过才摆渡；新增节点逻辑必须同步 `permissions.canReview` 与 `matchesNodeApprover`。
17. 后台任务统一走 `JobScheduler` + `JobHandler` 注册表，禁止新增分散的业务 `@Scheduled`；运行时配置统一经 `ConfigService`。
18. 客户端 IP 统一经 `ClientIpResolver`：仅当 `remoteAddr` 命中可信代理（`app.security.trusted-proxies`，经 ConfigService 可覆盖）才采信 `X-Forwarded-For` 第一个值，否则用 `remoteAddr`；禁止在业务里直接读 XFF 绕过该判定（防伪造）。
19. 登录不限制 IP 段；区域归属/通道/下载校验统一用 `ZoneService.resolveZonesByIp`（enabled 且 ip∈ipRanges 且 ∉excludeRanges，可返回多个重叠区域）。`GET /api/channels` 与创建/下载判定必须共用同一解析逻辑。
20. 批量传输：`TransferBatch` 仅存批次元数据，批次状态一律由子任务聚合派生（不落库）；提交/审批/接收必须逐个子任务调用既有状态机（`TaskService.submit/approve/receive`），多级流程每次只推进一个节点；`GET /api/batches/{id}/download` 必须逐子任务执行 `DownloadPolicy` + 目标区域 IP 校验后才打包。
21. 秒传仅限同一 sender/receiver/sender_zone/receiver_zone 且 `file_sha256` 相同、源任务 `status∈{TRANSFERRED,RECEIVED}` 且 released 文件存在；禁止跨用户/跨区域命中（防内容探测）；复制失败必须回退正常上传且不影响批次创建。
22. 下载计数只在 `POST /tasks/{id}/download/start` 时 +1（旧 `GET /download` 保持兼容也 +1）；`GET /download/content` 的 Range 分段请求不得重复计数；下载令牌绑定 taskId+userId、10 分钟有效、不可当作登录令牌。
23. 密级：`TransferTask`/`TransferBatch` 只保存 `securityLevelCode` 快照（密级改名/停用不影响历史任务，展示名回退 code）。创建未指定密级时取 `ConfigService app.security.default-level`（默认 B），必须存在且启用；批量子任务一律继承批次密级（不重新解析）。审批流选择顺序：请求 `flowCode` → 密级 `defaultFlowCode` → `app.approval.default-flow`；显式/密级指定必须存在且启用。
24. 有效期与留存清理：请求 `expireDays` 优先（0=无到期），否则按密级 `retentionDays`（0=永久）；只有 `status∈{TRANSFERRED,RECEIVED}`、`expireAt<=now`、`purgedAt` 为空的到期任务可被 `retention-cleanup` 清理。清理须：删除 released 文件 → `releasedPath=null` → `purgedAt=now` → 写 `RETENTION_PURGED` 事件与“留存清理”审计；清理后下载（含 download/start 与令牌内容）返回 403 且 `permissions.canDownload=false`。加密任务删除密文并清空 `encryptionIv/wrappedKey`（crypto-erase）；历史明文任务仅在 `secureDelete` 密级下随机覆写后删除（legacy overwrite），不得宣称物理擦除。
25. 静态加密（B1b）：新上传在 SHA-256/Tika 通过后必须由 `CryptoService` 以 AES-256-GCM 加密（每文件随机 DEK + 文件 IV），明文 `payload.bin` 必须删除；`encrypted=true` 且 `encryptionIv/wrappedKey` 非空。KEK 只经环境变量 `app.crypto.kek` 注入，禁止落库、写日志、进配置目录或任何 DTO；`wrappedKey` 仅存 KEK 包裹后的 DEK。所有下载路径（旧 GET、令牌 Range、批量 ZIP）必须经解密流；Range 从头解密并丢弃 skip 字节，`Content-Length` 用明文 `fileSize`。旧密钥/元数据不得跨文件复用，秒传复制密文时同步复制加密元数据。
26. 安全扫描（B2）：`UploadService.complete` 必须在 Tika 检测后、加密前对明文 payload 依次执行 `VirusScanner`（默认关闭 → SKIPPED）与 `DlpService`，结论写 `virusScanStatus/Detail/ScannedAt`、`dlpStatus/Detail/ScannedAt`（detail ≤500/≤2000，不含文件内容或匹配原文）。处置只在“命中”时阻断：病毒 `INFECTED` 且 `app.scan.action=BLOCK`、DLP `HIT` 且命中规则 `action=BLOCK`；ERROR/SKIPPED 永不阻断。阻断必须清理分片与隔离区、`uploadStatus=NOT_STARTED`、写 `VIRUS_BLOCKED`/`DLP_BLOCKED` 事件与“病毒拦截”/“DLP 拦截”审计，且证据必须在返回 400 前提交（`TransactionTemplate`，禁止事务内抛异常回滚）。批量子任务逐文件扫描；秒传复制源任务结论。DLP 规则只经 `DlpRuleService`/`/api/admin/dlp-rules` 管理（admin:access）并写审计。
27. 在线预览（C）：`GET /tasks/{id}/preview[/meta]` 权限与详情同源（发送人/接收人/审批员、含 admin:access），`purgedAt` 非空一律 403「文件已按留存策略清理」；文件优先 `releasedPath` 否则隔离区，加密任务必须经 `CryptoService` 解密流且**不得落地临时明文**。只允许 PDF、位图（png/jpeg/gif/webp/bmp）与 `text/*`（统一按 `text/plain; charset=UTF-8` 输出，禁止内联 HTML/SVG）；超过 `app.preview.max-bytes`（默认 20MB）返回 413，文本只返回前 200KB 并注明截断；响应固定 `Content-Disposition: inline`、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`。预览不计数，每次成功预览写“预览文件”审计且不含文件内容；水印仅为客户端 DOM 叠加（显示名 + 预览时间 + 禁止外传），禁止宣称服务端防篡改或防截屏。

## 6. 编码规范

- Java：构造器注入；DTO 用 record；不用 Lombok；业务异常用 `ApiException`；事务边界在 service。
- 前端：`<script setup>`；所有请求走 `src/api/http.js`（已统一解包与 401 处理）；权限展示依赖 `permissions` 字段，不自行猜测。
- 命名：任务相关一律 `TransferTask`；上传相关 `UploadService`；禁止新增 `util` 大杂烩类。
- 样式：沿用 `src/styles.css` 变量与 `.panel/.toolbar` 结构；窄屏适配不能回归。
- 数据库：`ddl-auto=update` 仅用于开发；破坏性变更必须先写 ADR 与迁移方案。

## 7. 已知坑（务必避免）

- JDBC URL 的 `characterEncoding` 必须 `UTF-8`，不能写 `utf8mb4`（Connector/J 报 Unsupported character encoding）。
- 分片接口使用 `POST`，不要改 `PUT`（Tomcat multipart 兼容性）。
- 分片幂等不要靠捕获 `DataIntegrityViolationException`（会污染事务导致 rollback-only），使用 `insertIgnore` 原生 SQL。
- 不要在 `@Transactional(readOnly = true)` 中写审计日志（Hibernate 不刷新）；下载审计所在方法必须可写。
- Windows 下移动/删除文件前确保流已关闭；合片先写临时文件再原子移动。
- 文件名清洗不要先调用 `Paths.get`（含 `:`/`?` 会抛 InvalidPathException）；先按分隔符截取再替换非法字符，单测已覆盖。
- `storage/quarantine`、`storage/released` 为运行时目录，不提交、不手工改结构。
- 前端上传对话框的 file input 是隐藏的，测试时不要误判为缺失。
- Tika 检测基于文件内容，不是杀毒；禁止把 `detectedMimeType` 当成安全结论展示。
- 邮件通知默认关闭；只在 `app.notify.enabled=true` 且用户有 email 时发送，发送异常不得影响业务事务。
- 超时扫描依赖 `approvalDueAt`；提交/转审必须重置截止时间与 `lastReminderAt`，否则会重复提醒或永不提醒。
- 转审后原审批人必须被拒绝（管理员除外）；修改权限逻辑时同步更新 `permissions.canApprove/canReject` 与 `requireReviewer`。
- 流式响应（`StreamingResponseBody`：Range 下载、批量 ZIP）会以 ASYNC 派发再次经过过滤器链，`JwtAuthFilter.shouldNotFilterAsyncDispatch()` 必须为 false，否则异步线程没有 SecurityContext 导致 403。
- 批量 ZIP 在服务端一次 `prepareZip` 事务内完成校验与计数，浏览器端整体缓冲（不支持 Range 与续传）；大文件批量下载受前端内存限制。
- 前端断点续传下载只在同一页面会话内保留分块与哈希状态；刷新页面后 localStorage 仅用于提示，实际会从头下载。
- 到期清理（B1b 起）：加密任务销毁密钥（清空 `wrapped_key/encryption_iv`）即 crypto-erase；历史明文任务随机覆写只是 legacy overwrite，不是物理安全擦除。`encrypted=true` 但 `wrapped_key` 为空表示已 crypto-erase，禁止尝试解密。
- 加密实现细节：GCM 单帧解密必须整体缓冲，因此密文容器按 1MiB 分帧（帧 nonce 由文件 IV 与帧序号推导，AAD 绑定 header+帧序号）；Range 需要从文件头逐帧解密并丢弃 skip 字节，不能随机访问密文偏移。
- `app.crypto.kek` 仅环境变量：不要把它注册进 `ConfigService` 已知配置（否则会出现在管理端目录并可能被写入 `sys_config`）；测试 profile 默认关闭加密，加密测试需 `@DynamicPropertySource` 显式开启。
- 旧整文件 `GET /download` 对明文仍返回 `FileSystemResource`（既有测试同步读取）；加密任务改为控制器直接向 `HttpServletResponse` 写出解密流。若改成 `ResponseEntity<StreamingResponseBody>`，明文路径会变成异步派发，破坏既有同步测试断言。
- 加密任务的 `quarantinePath/releasedPath` 均指向密文文件，摆渡使用 `StorageService.quarantineFilePath(task)`（不能假设 `payload.bin`）；秒传时 `copyIntoQuarantine` 复制密文并复制 `encrypted/encryptionIv/wrappedKey/keyVersion`。
- `expire_at` 语义已变更：未传 `expireDays` 时取密级留存天数，`app.transfer.default-expire-days` 仅保留兼容不再参与创建；测试 profile 默认密级 B 留存 90 天。
- 默认密级（`app.security.default-level`，默认 B）不允许停用/删除；修改该配置前先确认存在启用的替代密级，否则创建任务会 400。
- 留存清理必须走 `JobScheduler` 注册表（handler code=`retention-cleanup`），且按任务独立事务，单个失败只记日志不中断其它任务；清理后不要复用 released 路径。
- 密级种子（`SecurityLevelInitializer`，@Order 15）必须先于 DataSeeder；新增内置密级需保持幂等（existsByCode 跳过），不要把 code 写死进业务逻辑（默认值统一读 ConfigService）。
- 安全扫描管线顺序不可调换：SHA-256 → Tika → 病毒扫描 → DLP → 加密。DLP 只抽取文本/文档（无 OCR、不扫压缩包内嵌套），二进制类型返回 SKIPPED 而非 CLEAN；病毒扫描默认关闭，`ClamAV` 连接失败记录 ERROR 并放行。
- 扫描拦截的 400 必须在事务提交之后抛出（`UploadService.complete` 用 `TransactionTemplate`）。若改回 `@Transactional` + 事务内抛 `ApiException`，`uploadStatus`、扫描结论、`VIRUS_BLOCKED/DLP_BLOCKED` 事件与审计全部回滚，只剩文件被删除。
- 不得在任何日志/审计/DTO/前端输出文件内容或 DLP 匹配原文；`dlpDetail` 只写规则名/次数，`/admin/dlp-rules/test` 只返回 `{matched,matchCount}`。规则 `pattern` 必须可编译，规则名唯一，变更写审计。
- 扫描/加密相关的测试用 `@TestConfiguration @Primary` 替换 `VirusScanner`（不要启动真实 clamd）；`ScanDlpIntegrationTest` 使用独立 H2 库与临时存储，避免与既有加密/明文测试互相影响。
- 预览端点直接同步写 `HttpServletResponse`（不返回 `StreamingResponseBody`，避免 ASYNC 派发与额外鉴权差异）；403/413/415 必须在写 header 前抛出，否则状态码已提交。文本统一 `text/plain; charset=UTF-8` 输出，禁止回显 `text/html`/SVG，`X-Content-Type-Options: nosniff` 不得移除。
- 预览审计写日志所在方法必须可写事务（`PreviewService.prepare` 为 `@Transactional`，`meta` 只读）；预览不消耗下载次数，不要复用 `DownloadPolicy` 计数逻辑。
- `TaskDetailDrawer` 现在挂载 `PreviewDialog`（内部 `useAuthStore`）：任何直接 mount 该抽屉/含预览弹窗的组件测试必须安装 `createPinia()`。

## 8. 变更协议（AI 开发流程）

1. 领取/新建任务：在 `docs/tasks/backlog.md` 增加或更新条目（状态、验收、验证方式）。
2. 规格先行：行为变化先改 `docs/spec/*`；不可逆决策新增 `docs/decisions/NNNN-*.md`。
3. 最小实现：只做任务需要的事，不顺手重构无关模块。
4. 验收：行为改动先补单元/集成测试（后端 `mvn test`、前端 `npm test`），再更新 `scripts/e2e-test.mjs` 断言；运行构建 + 验收 + 相关页面 UI 冒烟。
5. 收尾：更新任务状态与文档；提交信息说明“为什么”；不得提交密钥/`db-config.cmd`/`storage`。

## 9. 完成定义（DoD）

- 后端 `mvn test`、前端 `npm test` 全绿；后端 `mvn package`、前端 `npm run build` 通过。
- `node scripts/e2e-test.mjs` 全部通过（开发库）。
- 受影响页面在浏览器可完成主路径（必要时截图留证）。
- 文档、任务板、决策记录已同步；无新增安全/越权风险。

## 10. 演示账号

`alice/alice123`（内网）、`bob/bob123`、`carol/carol123`（外网）、`approver/approver123`、`admin/admin123`。
账号仅在 `sys_user` 为空时由 `DataSeeder` 创建，生产环境必须替换密码。

## 11. 当前交付状态（2026-12-08 核实）

- 版本：本地 `HEAD` 与 `origin/main` 均为 `dddc714`（在线预览与水印）；B1b 加密 `3a0af4a`、B2 扫描 `38099ea` 已提交并已推送。
- 已交付：A 期传输体验（断点续传下载、批量/ZIP、同域秒传）、B1a 密级/留存、B1b 静态加密 + crypto-erase、B2 ClamAV/DLP、C 在线预览 + 客户端水印。
- 验证基线：后端 111 项、前端 49 项、E2E 94 项断言全绿；jar 与 dist 构建通过；FE1/FE2 200、FE/BE `/api/auth/me` 401。详见 `docs/verification.md`。
- 注意：任务背景中“下一步 B1b 加密”已过期——加密主体已实现并有测试覆盖；剩余是 KEK 轮换/备份/KMS 等运维待办（ADR 0009）。
- 待确认（不要在报告中当作已完成）：Jenkins 最近构建是否对应 HEAD、4 节点产物是否同版本、NFS 双活读写、生产 KEK 是否已设置并备份。

## 12. 构建 / 启动 / 验证速查

| 目的 | 命令 | 预期 |
|---|---|---|
| 启动后端 | `start-backend.cmd`（读 `db-config.cmd`/`jdk-config.cmd`） | `:8080`，`/api/auth/me` 401 |
| 启动前端 | `start-frontend.cmd` | `:5173`，`/api` 代理到 8080 |
| 后端测试 | `scripts\test-backend.cmd` | 111 项通过（H2，无需 MySQL） |
| 前端测试 | `npm --prefix frontend test` | 49 项通过 |
| 后端构建 | `scripts\build-backend.cmd` | `backend/target/crossnet-transfer-1.0.0.jar` |
| 前端构建 | `npm --prefix frontend run build` | `frontend/dist` |
| E2E | `node scripts/e2e-test.mjs` | 94 项通过（需后端 + MySQL） |
| 一键门禁 | `powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1` | 构建+单测+E2E |
| 部署健康 | `bash deploy/healthcheck.sh` | FE `/`=200、FE/BE `/api/auth/me`=401 |

端口/地址均可用环境变量覆盖（`SERVER_PORT`、`DB_*`、`STORAGE_ROOT`、`VITE_API_TARGET` 等）；不要把本机口令写进命令示例或文档。

## 13. 部署与发布

拓扑：用户 → nginx FE1 `.103` / FE2 `.104`（静态资源 + `/api` 反代）→ BE1 `.105:8080` / BE2 `.106:8080` → MySQL `.101:3306`；BE1 以 NFS 向 BE2 共享 `/opt/crossnet/storage`；Jenkins `.102` 轮询 GitHub 并发布 4 节点。详见 `docs/spec/deployment.md`。

- 流水线：`Jenkinsfile`（`pollSCM('*/1 * * * *')`）→ 后端 `mvn package` → 前端 `npm ci && build` → `deploy/deploy-backend.sh`（scp jar + `systemctl restart crossnet-backend`）→ `deploy/deploy-frontend.sh`（scp dist + nginx reload）→ `deploy/healthcheck.sh`。
- Jenkins 出站受限时 SCM 使用 ghfast 代理源；本机直连 GitHub 不通时推送走本地 SOCKS 代理（命令由操作者提供，不写入仓库）。
- 后端配置经 systemd `Environment`/`EnvironmentFile` 注入；双活必须同一 `CRYPTO_KEK`，否则跨节点无法解密。
- nginx：边缘 `proxy_set_header X-Forwarded-For $remote_addr;` 覆盖；SELinux 需 `setsebool -P httpd_can_network_connect 1`；大文件可对 `/api/` 关闭 `proxy_buffering`。
- 发布脚本可手工执行；不得跳过 healthcheck。未验证发布结果前不要声称“已上线”。

## 14. 生产注意（必须）

1. **密钥与口令只走环境变量/密钥系统**：`JWT_SECRET`、`CRYPTO_KEK`、数据库口令、SMTP 口令、SSH 私钥。禁止写入仓库、日志、审计、DTO、管理端配置目录。
2. **KEK 单点风险**：当前仅单 KEK，丢失即历史加密文件永久不可解；必须离线备份且与数据库备份分开保管；轮换前先迁移历史文件（ADR 0009）。`app.crypto.key-version` 只是记录，不等于支持多版本解密。
3. **替换默认值**：演示账号、默认 `JWT_SECRET`、开发派生 KEK 均不得进生产；首次部署后确认 `sys_user` 与配置。
4. **反代可信边界**：新增 LB/反代必须同步 `app.security.trusted-proxies`，并保证边缘覆盖 XFF，否则区域与下载限制可被绕过或全部失效。
5. **存储与备份一致性**：双活依赖 NFS（单点）；加密文件、数据库中的 `wrapped_key`、KEK 备份必须成套归档，缺失任一环都不可恢复。crypto-erase 不保证备份/快照中的旧副本消失。
6. **可选能力默认保守**：ClamAV 默认关闭（SKIPPED 不等于无毒），DLP 默认 WARN，可能误报；启用阻断前先评估业务影响。clamd 仅对 BE 本机/内网放行。
7. **审计与隐私**：任何日志/审计/DTO/前端不得输出文件内容或 DLP 匹配原文；预览水印是客户端提示，不宣称防篡改/防截屏。
8. **发布可回滚**：保留上一版本 jar/dist 与数据库迁移说明；破坏性 schema 变更必须先 ADR + 迁移方案（禁止只靠 `ddl-auto=update`）。
9. **监控**：至少监控 `sys_job_log`（留存清理/超时/邮件重试）、磁盘与 NFS、`/api/auth/me` 健康、证书与时钟（下载令牌 10 分钟依赖 NTP）。

## 15. AI-native 协作与文档索引

协作闭环、人工介入点与边界见 `docs/AI_NATIVE.md`；本文件只保留硬约束。

| 文档 | 用途 |
|---|---|
| `docs/AI_NATIVE.md` | 7 步闭环、工具链、人工介入点、产物、边界、交接模板 |
| `docs/spec/P0.md` | 本期范围、10 个主场景、验收索引 |
| `docs/spec/product.md` | 功能需求 FR-1..FR-40 与 AC-1..AC-33 |
| `docs/spec/architecture.md` | 模块职责、时序、存储、安全 |
| `docs/spec/api.md` | 接口契约与错误码 |
| `docs/spec/data-model.md` | 实体、状态机、不变量 |
| `docs/spec/testing.md` | 测试分层、基线、新增测试约定 |
| `docs/spec/deployment.md` | 拓扑、Jenkins、NFS、XFF、KEK、clamd |
| `docs/adr/` | 0006 区域/IP 通道、0007 批量/Range/ZIP/去重、0008 密级/留存、0009 加密待办 |
| `docs/tasks/P0.md` | 任务表（模块/状态/验证）与出口条件 |
| `docs/verification.md` | 最近一次实测命令、结果、未验证项 |

报告纪律：只说“已运行并得到什么结果”，或“仅审阅/待确认”；测试数字必须来自实际输出；不得用“应该/大概”替代验证。