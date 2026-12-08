# 架构设计 — 跨网文件传输系统

## 1. 上下文

```mermaid
flowchart LR
  S[发送方浏览器] -->|JWT / 分片| API[Spring Boot API]
  R[接收方浏览器] -->|JWT / 下载| API
  A[审批员浏览器] -->|JWT / 审批| API
  API --> DB[(MySQL 8.4)]
  API --> Q[storage/quarantine 隔离区]
  API -->|审批通过复制| P[storage/released 接收区]
```

单服务部署，用“隔离区 → 接收区”的目录迁移模拟网闸摆渡；审批是迁移的唯一触发条件。

## 2. 模块职责

| 模块 | 职责 | 关键类 |
|---|---|---|
| common | 统一响应、异常、分页 | ApiResponse / PageResult / ApiException / GlobalExceptionHandler |
| security | JWT 校验、当前用户、权限载体、客户端 IP 解析 | JwtService / JwtAuthFilter / CustomUserDetails / CurrentUser / IpUtil / ClientIpResolver |
| config | 安全链、演示账号 | SecurityConfig / DataSeeder |
| controller | 薄控制器，参数校验 | Auth/Task/Upload/User/Audit Controller |
| service | 状态机、权限、事务、文件编排 | TaskService / UploadService / StorageService / AuditService / UserService |
| 安全策略 | 高危扩展名与真实类型检测 | FileTypeGuard（Tika） |
| 下载策略 | 有效期/次数判断与计数 | DownloadPolicy |
| 统计 | 看板聚合（管理员） | StatsService / StatsController |
| 通知 | 异步邮件通知（默认关闭） | NotificationService / AsyncConfig |
| 审批门户 | 已办/转审/超时/事件时间轴 | TaskEventService / ApprovalTimeoutService |
| 邮件中心 | 模板、渲染、发送记录、重发 | MailService / MailTemplateInitializer |
| 平台配置 | 运行时配置覆盖、系统信息 | ConfigService / SystemInfoService |
| RBAC | 动态角色/权限点/区域、IP 区域解析与通道 | RoleService / ZoneService / RbacInitializer / PermissionCodes / ChannelController |
| 审批流引擎 | 流程定义、实例化、逐节点推进 | FlowService / FlowInitializer / TaskFlowInstance |
| 任务调度 | 注册表 + 周期调度 + 日志 | JobScheduler / JobService / JobHandler / MailRetryService |
| 批量传输 | 父任务 + 子任务编排、聚合状态、ZIP 打包 | BatchService / BatchController / TransferBatch |
| 断点续传下载 | start 令牌 + Range 分段 + 增量 SHA-256 | TaskService（startDownload/authorizeDownloadContent）/ JwtService.DownloadToken / ResumableDownloader |
| 密级与留存 | 密级配置、创建时密级/审批流/有效期解析、到期物理清理 | SecurityLevelService / RetentionCleanupService / RetentionCleanupJobHandler / SecurityLevelInitializer / SecurityLevel |
| 文件加密 | AES-256-GCM 静态加密、DEK/KEK 包裹、解密流、crypto-erase | CryptoService / TransferTask(encrypted/encryptionIv/wrappedKey/keyVersion) |
| 病毒扫描 | clamd TCP INSTREAM 流式扫描、结果解析、可 mock | VirusScanner / ClamAvScanner |
| DLP 检测 | 规则库 CRUD、Tika 文本抽取、正则匹配与处置 | DlpService / DlpRuleService / DlpRuleInitializer / ScanPolicy |
| 在线预览 | PDF/图片/文本预览、大小上限、文本截断、客户端水印 | PreviewService（后端）/ PreviewDialog、utils/preview.js（前端） |

前端为单应用双门户：用户端 `/`（LayoutView）与管理端 `/admin`（AdminLayoutView），按角色/权限路由守卫。
调度模型：JobScheduler 每 30s 扫描到期 enabled 任务驱动 handler（approval-timeout、mail-retry、retention-cleanup），不再使用分散的 @Scheduled 业务注解。
| repository | 数据访问 | 5 个 JPA Repository |
| entity | 持久化模型 | User / TransferTask / ChunkRecord / ApprovalRecord / AuditLog |
| dto | 对外契约 | TaskDto / TaskDetailDto / Upload* / User* / AuditLogDto |

## 3. 关键时序

### 3.1 分片上传与续传

```mermaid
sequenceDiagram
  participant FE as 前端
  participant API as UploadController
  participant DB as MySQL
  participant FS as 隔离区
  FE->>API: POST /tasks
  API->>DB: 创建 DRAFT 任务（含 SHA-256/分片大小）
  FE->>API: POST /tasks/{id}/upload/init
  API->>DB: 查询已传分片（对文件缺失的做对账）
  API-->>FE: chunkSize/totalChunks/uploadedChunks
  loop 未上传分片，最多 3 并发
    FE->>API: POST /tasks/{id}/upload/chunks/{index}
    API->>FS: 写临时文件 → 原子移动
    API->>DB: INSERT IGNORE chunk_record
  end
  FE->>API: POST /tasks/{id}/upload/complete
  API->>FS: 按序合并 + SHA-256
  API->>DB: upload_status=COMPLETED，清理分片记录/文件
  API-->>FE: sha256
```

### 3.2 批量传输与同安全域秒传

```mermaid
sequenceDiagram
  participant FE as 前端（批量页）
  participant API as BatchService
  participant TS as TaskService
  participant FS as 存储
  participant AP as 审批员
  FE->>API: POST /batches（1..50 文件）
  API->>TS: resolveChannel（IP 源区域 + 接收人目标区域）
  loop 每个文件
    API->>TS: createSubTask
    TS->>FS: 秒传命中？复制 released → quarantine/payload.bin
    TS-->>API: 子任务（dedup=true / NOT_STARTED）
  end
  FE->>FE: 顺序 ChunkUploader 上传（秒传子任务 init 直接 COMPLETED）
  FE->>API: submit（全部 COMPLETED）
  API->>TS: 逐子任务 submit
  AP->>API: approve（逐个可审子任务，多级每次一节点）
  API->>TS: approve → 摆渡
  FE->>API: GET /batches/{id}/download
  API->>TS: 逐子任务校验/计数
  API-->>FE: ZIP 流（中文名去重）
```

### 3.3 断点续传下载

```mermaid
sequenceDiagram
  participant FE as 前端 ResumableDownloader
  participant API as TaskController
  participant TS as TaskService
  FE->>API: POST /tasks/{id}/download/start
  API->>TS: 鉴权/区域/有效期/次数校验 + 计数 +1
  TS-->>FE: downloadToken（10min，绑定 taskId+userId）
  loop 每 8MB
    FE->>API: GET /download/content?token=... + Range
    API-->>FE: 206 + Content-Range（不计数）
  end
  FE->>FE: 合并 Blob + 增量 SHA-256 比对
  FE-->>FE: 校验通过触发保存
```

### 3.4 审批与摆渡

```mermaid
sequenceDiagram
  participant FE as 发送方
  participant AP as 审批员
  participant TS as TaskService
  participant FS as 存储
  FE->>TS: 提交审批（要求 COMPLETED）
  TS->>TS: PENDING_APPROVAL
  AP->>TS: 审批通过（禁止审批自己的任务）
  TS->>FS: 复制 payload → released/{taskId}/文件名
  TS->>FS: 清理隔离区
  TS->>TS: TRANSFERRED，写审批记录/审计
  AP-->>FE: 已摆渡
```

### 3.5 密级与留存到期清理

```mermaid
sequenceDiagram
  participant FE as 前端
  participant API as TaskService
  participant LS as SecurityLevelService
  participant JOB as retention-cleanup 任务
  participant FS as released 存储
  FE->>API: POST /tasks（securityLevelCode?）
  API->>LS: resolveForCreate（缺省 app.security.default-level=B）
  LS-->>API: 密级（留存天数/默认流程）
  API->>API: expireAt=expireDays 优先，否则 now+retentionDays
  API-->>FE: TaskDto（securityLevelCode/Name、expireAt）
  JOB->>API: 扫描 TRANSFERRED/RECEIVED + expireAt<=now + purgedAt 为空
  loop 每个到期任务（独立事务）
    JOB->>FS: 删除 released/{taskId}（普通删除）
    JOB->>API: releasedPath=null、purgedAt=now、事件 RETENTION_PURGED、审计“留存清理”
  end
  FE->>API: 下载已清理任务 → 403「文件已按留存策略清理」
```

### 3.6 静态加密与安全擦除（B1b）

密钥模型：KEK 只来自环境变量 `app.crypto.kek`（Base64 32 字节），不落库、不出现在系统配置目录；
未配置时按 `SHA-256(JWT secret + ":crypto-kek")` 派生开发默认 KEK 并记录警告（仅限开发）。
每个文件生成随机 DEK(32B) 与随机文件 IV(12B)，DEK 用 KEK + AES-GCM 包裹（随机 wrapIv），
`wrapped_key = Base64(wrapIv || wrappedDek)` 存库；`encryption_iv` 存文件 IV；`key_version` 记录加密时的版本。

密文容器（不包含任何明文内容）：`header = magic "CNF1" | frameSize | plainSize`，随后为若干
`ctLen | ciphertext+tag` 帧；帧 nonce = 文件 IV 与帧序号异或，AAD = header + 帧序号。分帧保证流式解密
内存有界并防止重排/截断；GCM 标签校验失败抛错。

```mermaid
sequenceDiagram
  participant FE as 前端
  participant API as UploadService
  participant CR as CryptoService
  participant FS as 隔离区/接收区
  participant JOB as retention-cleanup
  FE->>API: POST /upload/complete
  API->>FS: 合并分片 payload.bin + SHA-256 + Tika
  API->>CR: encryptFile(payload.bin → payload.enc)
  CR-->>API: iv、wrappedKey、keyVersion
  API->>FS: 删除明文 payload.bin
  API->>API: encrypted=true，uploadStatus=COMPLETED
  FE->>API: GET /download | /download/content(Range) | /batches/{id}/download
  API->>CR: openDecryptedStream（Range 从头解密并丢弃 skip 字节）
  API-->>FE: 明文流（Content-Length = 明文大小）
  JOB->>FS: 加密任务：删除密文 + 清空 iv/wrappedKey（crypto-erase）
  JOB->>FS: 历史明文 + secureDelete：随机覆写后删除（legacy overwrite）
  JOB->>API: releasedPath=null、purgedAt=now、事件/审计
```

### 3.7 安全扫描管线：病毒扫描 + DLP（B2）

管线固定在“SHA-256 校验 → Tika 类型检测 → **病毒扫描 → DLP → 加密落盘**”之间，全部对明文 payload 执行；
批量子任务逐文件走同一条管线（父批次不落库聚合，仅在 DTO 派生 `virusAlert/dlpAlert`）。

```mermaid
sequenceDiagram
  participant FE as 前端
  participant API as UploadService
  participant TIKA as FileTypeGuard(Tika)
  participant AV as ClamAvScanner
  participant DLP as DlpService
  participant CR as CryptoService
  participant DB as MySQL
  FE->>API: POST /upload/complete
  API->>API: 合并分片 + SHA-256 强校验
  API->>TIKA: 真实 MIME 检测（高危类型直接拦截）
  API->>AV: scan(payload.bin)
  AV-->>API: CLEAN / INFECTED / ERROR / SKIPPED
  API->>DB: virusScanStatus/Detail/ScannedAt
  alt INFECTED 且 app.scan.action=BLOCK
    API->>DB: 清理分片/隔离区、uploadStatus=NOT_STARTED、VIRUS_BLOCKED 事件 + 病毒拦截审计
    API-->>FE: 400（事务已提交，证据保留）
  end
  API->>DLP: scan(payload.bin, detectedMime)
  DLP->>DLP: Tika 抽取文本（≤extract-limit-bytes，文本/文档类型，无 OCR）
  DLP->>DB: 读取启用规则，逐条正则匹配（非法正则跳过）
  DLP-->>API: CLEAN / HIT(规则名,级别,次数) / ERROR / SKIPPED
  API->>DB: dlpStatus/Detail(≤2000)/ScannedAt（不含匹配原文）
  alt HIT 且存在 action=BLOCK 规则
    API->>DB: 清理分片/隔离区、uploadStatus=NOT_STARTED、DLP_BLOCKED 事件 + DLP 拦截审计
    API-->>FE: 400
  end
  API->>CR: encryptFile(payload.bin → payload.enc)
  API->>DB: uploadStatus=COMPLETED、UPLOAD_COMPLETED 事件（含扫描结论摘要）
```

- **事务边界**：拦截场景需要把 `uploadStatus/扫描结论/事件/审计` 持久化后再返回 400，因此 `UploadService.complete`
  用 `TransactionTemplate` 执行主体、成功提交后再抛 `ApiException`；不要在事务内抛异常，否则证据会被回滚。
- **ClamAV**：`clamd` TCP INSTREAM（`zINSTREAM\0` + 4 字节大端长度分块 + 0 结束），响应 `stream: OK` / `<签名> FOUND` / `ERROR`；
  连接/读取超时统一 `app.scan.clamav.timeout-ms`（默认 30s）。关闭（默认）或引擎不可用时分别返回 SKIPPED / ERROR，均不阻断。
- **DLP**：`DlpService` 只抽取 `text/*` 与 PDF/Office/RTF/JSON/XML/CSV 等文档类型，二进制类型直接 SKIPPED（避免随机字节误报）；
  抽取在单线程守护线程池中执行并设置 15s 超时。命中只保留 `{ruleName, severity, action, matchCount}`，`dlpDetail` 为规则名与次数摘要。
- **处置**：病毒仅对 INFECTED 且 `app.scan.action=BLOCK` 阻断；DLP 仅命中的规则 `action=BLOCK` 时阻断；ERROR/SKIPPED 永不阻断。
- **秒传**：复用源任务的扫描结论（同一份文件内容），不重复扫描。

### 3.8 在线预览与动态水印（C）

预览不做 Office 转换：仅 PDF、常见位图与纯文本（含其余 `text/*`，统一按 `text/plain` 输出）。
权限与详情一致（发送人/接收人/审批员/管理员）；文件优先取接收区，未摆渡取隔离区；加密文件经
`CryptoService.openDecryptedStream` 解密后直接写入 `HttpServletResponse`（同步写，避免异步派发）。
文本只返回前 200KB 并在末尾注明截断；预览不消耗下载次数，成功一次写“预览文件”审计。

```mermaid
sequenceDiagram
  participant FE as 前端 PreviewDialog
  participant API as TaskController
  participant PS as PreviewService
  participant CR as CryptoService
  participant FS as released / quarantine
  FE->>API: GET /tasks/{id}/preview/meta
  API->>PS: 权限/清理/类型/大小/文件存在
  PS-->>FE: {supported,mime,size}（决定按钮显隐）
  FE->>API: GET /tasks/{id}/preview（blob）
  API->>PS: prepare（校验 + 写“预览文件”审计）
  PS->>FS: 选择 released → quarantine
  API->>CR: 加密任务解密流（不落地临时明文）
  API-->>FE: 200 inline + no-store + nosniff（Content-Length=明文大小）
  FE->>FE: 图片 <img> / PDF iframe / 文本 <pre> 转义
  FE->>FE: 覆盖层平铺“显示名 + 预览时间 + 禁止外传”水印
```

- 水印为客户端 DOM 覆盖层（旋转 -25°、opacity≈0.12、pointer-events:none），只作追溯提醒，**不防篡改**，可被开发者工具移除；服务端不生成水印、不改写文件。
- 预览类型/大小不满足时分别返回 415/413；响应头固定 `Content-Disposition: inline`、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`；文本统一按 `text/plain; charset=UTF-8` 输出，避免 HTML/SVG 在同源下执行脚本。
- 加密任务预览只在响应流中出现明文，不写临时文件；双活部署仍需共享存储（NFS）与同一 KEK。

## 4. 存储布局

```
storage/
  quarantine/{taskId}/
    chunks/{index}.part      上传中的分片
    payload.bin              合并后的明文待审批文件（加密开启时仅在加密瞬间存在，随后删除）
    payload.enc              加密任务合片后的密文（header + AES-GCM 分帧密文）
  released/{taskId}/{安全文件名}  审批通过后的接收侧文件（加密任务保持密文，不重新加密）
```

- 文件名经 `safeFileName` 清洗，防路径穿越；DB 保存绝对路径。
- 合片先写 `payload.bin.tmp`，校验大小后原子替换。
- 取消任务删除隔离区；审批通过复制后删除隔离区。
- B1b 起，新上传在 SHA-256/Tika 校验通过后立即加密：明文 `payload.bin` → `payload.enc`（AES-256-GCM），随后删除明文；任务 `quarantinePath` 指向 `payload.enc`。
- 留存到期清理：加密任务删除密文并清空 `encryptionIv/wrappedKey`（销毁密钥即 crypto-erase）；历史明文任务在 `secureDelete` 密级下尽力用随机字节覆写后删除（legacy overwrite），均清空 `releasedPath` 并置 `purgedAt`。
- 秒传复用 released 文件时先复制到 `quarantine/{newTaskId}/payload.bin.tmp`（同目录临时文件 + 原子重命名）；源任务加密时复制的是密文及 `encrypted/encryptionIv/wrappedKey/keyVersion` 元数据，不重新加密。
- 在线预览直接从 `releasedPath`（或隔离区密文）流式输出，**不产生明文临时文件**；文本截断在内存中完成（≤200KB），图片/PDF 按明文大小分块写出。

## 5. 数据与事务

- Hibernate `ddl-auto=update`（开发态）；无破坏性迁移。
- 分片元数据唯一键 `(task_id, chunk_index)`；幂等写入用原生 `INSERT IGNORE`，避免事务污染。
- 审计写入独立于业务成败（异常仅告警）。
- 下载动作需要写审计，因此 `prepareDownload` 是可写事务（不能 readOnly）。

## 6. 安全模型

- 登录 → JWT（HMAC-SHA256，密钥经 SHA-256 派生，默认 12h）。**登录不限制 IP 段**。
- 无状态；过滤器每次从 DB 加载用户，停用立即生效。
- 角色鉴权：方法级 `@PreAuthorize`（管理员接口）+ service 内业务校验（发送人/接收人/审批人/通道）。
- IP 驱动区域与通道：`ClientIpResolver` 解析客户端 IP——仅当 `remoteAddr` 命中可信代理（`app.security.trusted-proxies`）时采信 `X-Forwarded-For` 第一个值，否则用 `remoteAddr`（防伪造）。`ZoneService.resolveZonesByIp` 返回 enabled 且 ip∈ipRanges 且 ∉excludeRanges 的区域（允许重叠，可多个）。`GET /api/channels` 据此列出 src→dst 有序对。
- 创建传输：源区域取自 IP 解析（非发送者账号 zone），目标区域须启用、!= 源且等于接收人账号区域；`task.senderZone/receiverZone` 存通道快照。
- 跨网/下载校验：下载者当前 IP 解析出的区域必须包含 `receiverZone`，否则 403；`permissions.canDownload` 与该判定一致；批量 ZIP 逐子任务执行同一校验。
- 断点续传下载令牌：JWT 携带 `tid/uid/typ=download`，10 分钟有效；`content` 接口仅认该令牌且要求 `uid` 与当前登录用户一致，登录 JWT 不可复用。
- 流式响应（`StreamingResponseBody`）在 ASYNC 派发时会再次经过过滤器链，`JwtAuthFilter` 必须对 async 派发重新认证（否则异步线程无 SecurityContext）。
- 静态加密：KEK 环境变量注入，禁止落库/日志/UI 输出；DEK 仅存在于内存与被 KEK 包裹后的 `wrapped_key`。下载/批量 ZIP 由服务端解密，响应不暴露密钥字段。
- crypto-erase：加密任务到期清理先删除文件再清空 `encryptionIv/wrappedKey`，此后即使密文被找回也无法解密；不得宣称历史明文覆写是物理安全擦除。
- CORS 仅允许配置来源；上传限制单请求 64MB；分片上限 32MB；下载响应暴露 `Content-Disposition/Content-Range/Accept-Ranges`。
- 病毒/DLP 结论只保存状态与摘要（病毒签名名、规则名与次数），**任何日志、审计、DTO、前端都不得出现文件内容或匹配原文**；
  正则测试接口同样只返回是否匹配与次数。DLP 规则本身只对管理员可见。
- 在线预览：权限与详情同源（发送人/接收人/审批员/管理员），已清理任务一律 403；类型白名单与 20MB 上限分别防 XSS/内存放大；文本强制 `text/plain` 输出并 `nosniff`；预览写审计但不计数、不暴露密钥字段。客户端水印不是防泄密控制，需与审计、下载权限配合使用。

## 7. 配置与部署

| 配置 | 默认 | 说明 |
|---|---|---|
| DB_HOST/PORT/NAME/USER/PASSWORD | 127.0.0.1:3306/crossnet_transfer/root/root | 本地 `db-config.cmd` 覆盖 |
| SERVER_PORT | 8080 | 后端端口 |
| STORAGE_ROOT | ./storage | 文件根目录 |
| JWT_SECRET | 内置开发值 | 生产必须替换 |
| app.upload.default-chunk-size | 5MB | 默认分片 |
| app.upload.max-chunk-size | 32MB | 分片上限 |
| app.security.blocked-extensions | exe,bat,jar… | 创建任务时禁止的扩展名 |
| app.security.trusted-proxies | 127.0.0.1/32,192.168.113.103/32,192.168.113.104/32 | 可信反向代理 IP/CIDR，命中才采信 X-Forwarded-For；可经系统配置覆盖 |
| app.security.default-level | B | 默认数据密级编码（创建任务/批次未指定时使用，必须存在且启用） |
| app.crypto.enabled | true | 新上传文件静态加密开关；关闭后新上传走明文兼容路径（历史密文仍可解密下载） |
| app.crypto.key-version | 1 | 加密密钥版本，随文件记录；当前仅支持单 KEK，为未来轮换保留 |
| CRYPTO_KEK（app.crypto.kek） | 空（派生开发默认值） | Base64 32 字节 KEK；**生产必须设置**，不进系统配置目录、不落库；丢失将无法解密历史文件 |
| app.scan.clamav.enabled | false | ClamAV 病毒扫描开关；未部署 clamd 时保持关闭（扫描记录 SKIPPED，不阻断） |
| app.scan.clamav.host / port | 127.0.0.1 / 3310 | clamd TCP 地址与端口 |
| app.scan.clamav.timeout-ms | 30000 | 连接与读取超时 |
| app.scan.action | WARN | 病毒命中处置：WARN 告警放行 / BLOCK 清理并拒绝上传完成（仅对 INFECTED 生效） |
| app.dlp.enabled | true | DLP 检测总开关；关闭时记录 SKIPPED |
| app.dlp.extract-limit-bytes | 5242880 | 文本抽取字节上限，超出部分不检测（详情会注明） |
| app.preview.max-bytes | 20971520 | 在线预览单文件上限（20MB）；文本另截断到前 200KB；超限 413 |
| app.transfer.default-expire-days | 7 | 默认有效期，0 为长期 |
| app.transfer.default-max-downloads | 0 | 默认下载次数，0 为不限 |
| app.notify.enabled | false | 邮件通知总开关 |
| app.approval.timeout-hours | 48 | 提交/转审后的审批截止时长 |
| app.approval.reminder-interval-hours | 24 | 超时提醒最小间隔 |
| app.approval.scan-interval-ms | 600000 | 超时扫描周期 |
| MAIL_HOST/PORT/USERNAME/PASSWORD | localhost:25 | SMTP 配置 |
| CORS_ORIGINS | localhost:5173 | 允许来源，逗号分隔 |

前端 Vite 将 `/api` 代理到 `http://127.0.0.1:8080`（可用 `VITE_API_TARGET` 覆盖）。

## 8. 失败处理

- 分片丢失/大小不符：init 时对账删除脏记录，客户端重传。
- 合片哈希不一致：删除合并产物，任务保持可续传（分片仍在）。
- 摆渡复制失败：审批失败并回滚状态；隔离区保留。
- 下载文件缺失：404 并提示联系管理员。
- 高危文件类型：合片后拦截，清理分片/合并文件，任务回到未上传状态并写审计。
- 邮件发送失败：写入 mail_record（FAILED）并记录告警，不影响提交/审批/接收事务；管理员可重发。
- 转审冲突：任务指定审批人后，其他审批人操作返回 403；管理员保留处理权。
- 超时扫描：同一任务在提醒间隔内只提醒一次；扫描异常只记录日志，不影响业务。
- 下载令牌过期：Range 请求 403，前端用同一 start 重新取令牌（旧行为会重新计数，前端仅在同一会话内复用令牌）。
- 秒传复制失败（源文件被清理、大小不一致）：删除隔离区临时文件并回退为正常上传，批次创建不失败。
- 批量 ZIP 中断：响应已提交后无法回滚，已计入的下载次数不回退；前端整体缓冲，刷新需重新下载（ZIP 不支持续传）。
- 留存清理：逐任务独立事务，单任务失败只记录日志并继续；文件删除与 `purgedAt` 同事务顺序执行，失败时下次扫描重试。清理后下载统一 403，令牌内容接口亦拒绝。
- 解密失败（密文被篡改、KEK 不匹配）：流式响应中断并返回错误，不输出明文；KEK 丢失或轮换未迁移时历史密文不可恢复，只能依赖 KEK 备份。
- 加密失败（写 payload.enc 异常）：清理隔离区并保持未上传状态，允许重新合片；不会留下半加密文件。
- 病毒/DLP 拦截：清理分片与隔离区、`uploadStatus=NOT_STARTED`，保留扫描结论作为证据，写事件与审计后返回 400；重新上传会重新扫描。
- ClamAV 不可用/超时：记录 `virusScanStatus=ERROR` 与原因并放行（默认不阻断）；如合规要求“引擎故障即拒绝”，应另行调整 `ScanPolicy` 并更新本规格。
- DLP 抽取超时/类型不可抽取：记录 SKIPPED 并放行；抽取上限之外的尾部内容不会被检测（详情注明截断）。
- 误报处理：DLP 种子规则全部 WARN；管理员可停用/调整规则或临时关闭 `app.dlp.enabled`，调整写审计。
- 预览失败：类型不支持 415、超过大小上限 413、已清理 403、文件缺失 404，均在写响应体前抛出并由全局异常处理返回 JSON；前端展示后端消息并提供“下载文件”路径。
- 预览解密失败（密文篡改/KEK 不匹配）：响应已开始写出时中断连接，不返回明文；错误信息不含密钥。客户端水印叠加失败不影响预览内容。