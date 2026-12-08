# API 契约

Base URL：`/api`。除登录外均需 `Authorization: Bearer <JWT>`。

## 1. 通用约定

成功：

```json
{ "code": 0, "message": "ok", "data": ... }
```

失败：HTTP 状态码非 2xx，body 为 `{ "code": <status>, "message": "<原因>", "data": null }`。

分页：`{ items: [], total, page, size }`，参数 `page` 从 1 开始，`size` 1-100。

主要错误码：400 参数/状态不允许；401 未登录或凭证错误；403 越权；404 资源不存在；409 数据冲突；413 上传超限；500 服务内部错误。

## 2. 认证

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| POST | /auth/login | 公开 | `{username,password}` → `{token,user}` |
| GET | /auth/me | 已登录 | 当前用户 |

## 3. 传输任务

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| POST | /tasks | 已登录 | 创建草稿：`{title,receiverId,remark,fileName,fileSize,fileSha256,chunkSize?,expireDays?,maxDownloads?,flowCode?,srcZoneCode?,dstZoneCode?,securityLevelCode?}`；`expireDays=0` 长期有效，`maxDownloads=0` 不限次数。`securityLevelCode` 未传取系统默认密级（`app.security.default-level`，默认 B），必须存在且启用。审批流选择：显式 `flowCode` 优先，其次密级 `defaultFlowCode`，否则系统默认流程。源区域由当前登录 IP 解析：`srcZoneCode` 若传必须属于 IP 解析结果，未传且 IP 恰好命中单区域则自动采用，IP 不在任何区域→400，命中多区域且未传→400「请选择传输通道」；`dstZoneCode` 未传时取接收人账号区域，须启用且 != 源，接收人账号区域必须等于目标区域 |
| GET | /tasks?scope=&keyword=&page=&size= | 已登录 | scope：`mine` / `pending`（审批员）/ `handled`（本人已审批）/ `inbox` / `all`（管理员） |
| GET | /tasks/stats | 已登录 | `{sentTotal,inboxTotal,pendingApproval}` |
| GET | /tasks/{id} | 相关人/审批员/管理员 | `{task,approvals,events,permissions}`；events 为状态时间轴 |
| GET | /tasks/approval-counts | 已登录 | 审批工作台计数 `{pending,handled,initiated}` |
| POST | /tasks/{id}/delegate-approval | 当前审批人/管理员 | `{approverId,comment?}` 转审；重新计算截止时间 |
| POST | /tasks/{id}/submit | 发送人 | 需上传完成 |
| POST | /tasks/{id}/cancel | 发送人 | DRAFT/PENDING/REJECTED |
| POST | /tasks/{id}/approve | 审批员/管理员 | `{comment?}`；自动摆渡 |
| POST | /tasks/{id}/reject | 审批员/管理员 | `{comment}` 必填 |
| POST | /tasks/{id}/receive | 接收人 | TRANSFERRED → RECEIVED |
| GET | /tasks/{id}/download | 接收人/管理员 | 二进制流（兼容旧调用）；下载者当前 IP 解析区域须包含任务目标区域，否则 403「当前 IP 不属于目标区域」；过期或次数用尽返回 403；已按留存策略清理（`purgedAt` 非空）返回 403「文件已按留存策略清理」；每次成功请求计数 +1；加密任务由服务端解密输出明文流，`Content-Length` 为明文大小 |
| POST | /tasks/{id}/download/start | 接收人/管理员 | 断点续传起始：与旧下载同样的鉴权/目标区域/有效期/次数校验，**计数在此 +1**，返回 `{downloadToken,fileName,fileSize,fileSha256}`；令牌 JWT 绑定 taskId+userId，10 分钟有效 |
| GET | /tasks/{id}/download/content?token= | 接收人/管理员 | 令牌下载内容：校验令牌 taskId/userId 与当前用户一致，支持单段 `Range`；有 Range 返回 206 + `Content-Range/Content-Length/Accept-Ranges: bytes`，无 Range 返回 200 整文件；**不重复计数**；加密任务 Range 从文件头逐帧解密并丢弃前 skip 字节；令牌无效/过期/与任务或用户不匹配返回 403 |
| GET | /tasks/{id}/preview/meta | 发送人/接收人/审批员/管理员 | 预览能力探测：`{supported,mime,size}`；`supported=false` 表示类型不在预览白名单、超过大小上限或文件不存在；`purgedAt` 非空返回 403 |
| GET | /tasks/{id}/preview | 发送人/接收人/审批员/管理员 | 在线预览二进制响应（`Content-Disposition: inline`）：支持 PDF/位图/文本；未摆渡读隔离区、已摆渡读接收区，加密任务服务端解密；类型不支持 415、超过 `app.preview.max-bytes` 413、已清理 403；每次成功预览写审计“预览文件”（不计数） |

`permissions` 字段：`canUpload / canSubmit / canCancel / canApprove / canReject / canReceive / canDownload`，前端不得自行推断（`canDownload` 已包含有效期、次数与下载者 IP 属目标区域判断）。

任务字段包含 `detectedMimeType`（合片后真实类型）、`expireAt`、`maxDownloads`、`downloadCount`、`assignedApproverId/Name`、`approvalDueAt`、`batchId`（所属批次，可空）、`dedupSourceTaskId` / `dedup`（秒传来源与标记）、`securityLevelCode/securityLevelName`（密级快照与展示名）、`purgedAt`（留存清理时间，非空表示文件已删除）、`encrypted`（是否以 AES-256-GCM 密文存储；不返回 IV/DEK 等密钥元数据）、`virusScanStatus/virusScanDetail`、`dlpStatus/dlpDetail`（安全扫描结论与摘要，见 4.3；不含文件内容与匹配原文）。

### 3.1 断点续传下载细节

- `start` 与旧 `GET /download` 共用校验（接收人/管理员、已摆渡、目标区域 IP、有效期、次数、文件存在）。
- `content` 仅校验令牌（taskId+userId 匹配当前登录用户）与任务仍可读（TRANSFERRED/RECEIVED、released 文件存在），不再重复做有效期/次数/区域判定。
- Range 只支持单段：`bytes=start-end` / `bytes=start-`；多段或越界返回 416 + `Content-Range: bytes */size`。
- 令牌类型声明为 `download`，登录 JWT 不能用于该接口（403）。
- 前端 `src/utils/downloader.js` 按 8MB 分块，`localStorage` 以 `crossnet_download_{taskId}` 记录已下载字节；同一会话内中断可从断点继续且复用令牌（不重复计数）。

### 3.2 在线预览（C）

- 权限与任务详情一致：发送人/接收人/审批员（含 `admin:access`）可预览，其他用户 403；`purgedAt` 非空 403「文件已按留存策略清理」。预览不消耗下载次数。
- 文件选择：优先 `releasedPath`，否则隔离区 `quarantinePath`（加密任务为密文）。加密文件用解密流读取，**不落地临时明文**。
- 允许类型：`application/pdf`、`image/png`、`image/jpeg`、`image/gif`、`image/webp`、`image/bmp`、`text/plain`，以及其余 `text/*`（统一按 `text/plain; charset=UTF-8` 输出，避免 HTML/SVG 在同源渲染执行脚本）；其他类型 415「暂不支持在线预览，请下载后查看」。Office 文档不做转换。
- 大小上限：`app.preview.max-bytes`（默认 20971520 = 20MB，管理端可改）；超过返回 413。
- 响应头：`Content-Type`（文本带 `charset=UTF-8`）、`Content-Length`（明文大小；文本截断后为截断后的长度）、`Content-Disposition: inline`（UTF-8 文件名）、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`。
- 文本超过 200KB 时只返回前 200KB，并在末尾附加「[预览已截断：仅显示前 200KB，请下载后查看完整内容]」。
- 每次成功预览写审计“预览文件”（任务号、文件名、类型），不记录文件内容。
- 前端 `previewApi.meta` 决定按钮显隐；`PreviewDialog` 用 `previewApi.preview`（`responseType: 'blob'`）拉取并生成 objectURL，关闭时 revoke。水印为客户端叠加（当前用户显示名 + 预览时间 + 禁止外传），仅作追溯提醒。

## 4. 分片上传

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| POST | /tasks/{id}/upload/init | 发送人 | 返回 `{taskId,chunkSize,totalChunks,fileSize,uploadStatus,uploadedChunks}` |
| GET | /tasks/{id}/upload/status | 发送人/管理员 | 含 `uploadedBytes`、`uploadedChunkCount`、任务状态 |
| POST | /tasks/{id}/upload/chunks/{index} | 发送人 | multipart：`file`，可选 `sha256`；幂等 |
| POST | /tasks/{id}/upload/complete | 发送人 | 合并并校验 SHA-256 → Tika 类型检测 → 病毒扫描 → DLP → 加密落盘。病毒/DLP 命中阻断策略时返回 400（隔离区与分片已清理、任务回 `NOT_STARTED`、扫描结论保留作为证据） |

约束：
- 分片大小必须等于服务端计算值（末片除外），否则 400。
- 分片序号 0 ≤ index < totalChunks。
- 已完成（COMPLETED）任务不再接受分片。
- 中断恢复：重新调用 init 获取 `uploadedChunks`，跳过已传分片即可。

### 4.1 批量传输

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| POST | /batches | 已登录 | `{title,remark,receiverId,srcZoneCode,dstZoneCode,expireDays?,maxDownloads?,securityLevelCode?,files:[{fileName,fileSize,fileSha256,chunkSize}]}`；1..50 个文件；复用单任务通道/IP/扩展名校验；密级在批次级解析一次并由子任务继承（含留存天数与默认审批流）；每个文件生成一个子任务（`batchId` 关联），返回 `BatchDto`（含 children 与 permissions） |
| GET | /batches?scope=&keyword=&page=&size= | 已登录 | `scope=mine`（发送人）/ `inbox`（接收人）；分页返回批次 + 子任务简要信息与派生状态 |
| GET | /batches/{id} | 发送人/接收人/审批员/管理员 | 批次详情（含 children 与权限） |
| POST | /batches/{id}/submit | 发送人 | 要求所有子任务 `uploadStatus=COMPLETED` 且状态为 DRAFT/REJECTED；逐个调用单任务提交，任一失败整体回滚 |
| POST | /batches/{id}/cancel | 发送人 | 取消所有可取消子任务（DRAFT/PENDING_APPROVAL/REJECTED） |
| POST | /batches/{id}/approve | 审批员/管理员 | `{comment?}`；对当前可审子任务逐个调用单任务审批（多级流程每次推进一个节点）；无可审子任务返回 400 |
| POST | /batches/{id}/receive | 接收人 | 对所有 TRANSFERRED 子任务确认接收 |
| GET | /batches/{id}/download | 接收人 | 所有子任务必须 TRANSFERRED/RECEIVED；逐子任务执行目标区域 IP/有效期/次数校验并计数；ZIP 流式返回（UTF-8 中文名、同名追加 `(1)`）；加密子任务在服务端解密后写入 ZIP；审计仅记录一次“批量下载” |

`BatchDto`：`id/batchNo/title/remark/sender*/receiver*/status/totalFiles/totalSize/completedUploads/createdAt/children/permissions/securityLevelCode/securityLevelName/virusAlert/dlpAlert`。
`virusAlert`：任一子任务 `virusScanStatus=INFECTED`；`dlpAlert`：任一子任务 `dlpStatus=HIT`（仅用于列表红色徽标，批次不落库聚合）。
`status` 为聚合派生值（不落库）：全员 RECEIVED→RECEIVED；全员 TRANSFERRED/RECEIVED→TRANSFERRED；存在 PENDING_APPROVAL→PENDING_APPROVAL；存在 REJECTED→REJECTED；存在 CANCELLED→CANCELLED；其余 DRAFT。
`BatchPermissionsDto`：`canUpload/canSubmit/canCancel/canApprove/canReceive/canDownload`（批次级，前端不得自行推断）。
子任务上传复用 `POST /tasks/{id}/upload/*`，前端顺序上传。

秒传：批量创建子任务时若命中同 sender/receiver/源区域/目标区域 + 相同 SHA-256 且已摆渡（released 文件存在）的任务，子任务直接 `uploadStatus=COMPLETED`、`dedup=true`、`dedupSourceTaskId=<源任务>`，审计“秒传”；仅此场景启用，失败回退正常上传。源任务加密时复制密文及 `encrypted/encryptionIv/wrappedKey/keyVersion`，新任务同样 `encrypted=true`。

### 4.2 密级与留存

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| GET | /security-levels | 已登录 | 启用密级 `[{code,name,sortOrder,retentionDays}]`（按 sortOrder 升序） |
| GET | /admin/security-levels | 管理员 | 全部密级（含 builtin/enabled/secureDelete/defaultFlowCode） |
| POST | /admin/security-levels | 管理员 | `{code,name,sortOrder?,description?,retentionDays?,secureDelete?,defaultFlowCode?,enabled?}`；code 唯一，defaultFlowCode 须存在且启用 |
| PUT | /admin/security-levels/{id} | 管理员 | 更新（code 不可变）；默认密级不允许停用 |
| DELETE | /admin/security-levels/{id} | 管理员 | 内置密级 400；被任务/批次引用 409；默认密级不允许删除 |

有效期规则：请求显式 `expireDays` 优先（0=无到期）；否则按密级 `retentionDays`（0=永久，无到期）。到期后由定时任务 `retention-cleanup` 清理（见 `/admin/jobs` 任务列表，code=`retention-cleanup`，默认 24 小时间隔）。
清理语义（B1b）：加密任务删除密文并清空 `encryptionIv/wrappedKey`（crypto-erase）；历史明文任务在 `secureDelete=true` 的密级下随机覆写后删除（legacy overwrite，非物理擦除）。清理后下载与 download/start 均 403。
`SecurityLevelDto`：`id/code/name/sortOrder/description/retentionDays/secureDelete/defaultFlowCode/enabled/builtin`。
加密配置：`app.crypto.enabled`（默认 true，管理端可改）与 `app.crypto.key-version`（默认 1）经 `/admin/config` 管理；KEK 仅环境变量 `app.crypto.kek`（Base64 32 字节），不落库、不可经 API 读取。

## 5. 用户与审计

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| GET | /users/options | 已登录 | 可选接收人（启用账号，排除自己）；可选 query `zone=CODE` 仅返回该区域用户 |
| GET | /users/approvers | 已登录 | 可选转审对象（启用审批员/管理员，排除自己） |
| GET | /users | 管理员 | 全部用户 |
| POST | /users | 管理员 | 创建：`{username,password,displayName,email?,role,zone,enabled}` |
| PUT | /users/{id} | 管理员 | 更新：`{displayName,email?,role,zone,enabled,password?}` |
| GET | /audit-logs?keyword=&page=&size= | 管理员 | 审计分页 |
| GET | /stats/overview?days=14 | 管理员 | 统计看板聚合：总量、按日趋势、状态、方向、文件类型、Top 用户 |
| GET | /mail/templates | 管理员 | 邮件模板列表 |
| PUT | /mail/templates/{id} | 管理员 | 修改主题/内容/启停 |
| GET | /mail/records?status=&keyword=&page=&size= | 管理员 | 发送记录分页 |
| POST | /mail/records/{id}/retry | 管理员 | 重发失败记录 |

邮件模板变量：`${taskNo}` `${title}` `${senderName}` `${receiverName}` `${comment}` `${fromName}` `${approverName}` `${deadline}`。
默认模板编码：`SUBMITTED / APPROVED / REJECTED / RECEIVED / DELEGATED / OVERDUE`。
MailRecordDto 含 `retryCount`。

## 7. 平台管理（A/B/C 期，均 admin:access）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /admin/system-info | 运行指标概览 |
| GET/PUT | /admin/config | 配置目录 / 更新 {key,value}（空值=恢复默认）；目录含 `app.crypto.enabled`、`app.crypto.key-version`，**不含 KEK** |
| GET | /admin/permissions | 权限点目录 |
| GET/POST/PUT/DELETE | /admin/roles[/{id}] | 角色 CRUD + permissionCodes |
| GET/POST/PUT/DELETE | /admin/zones[/{id}] | 区域 CRUD（含 `ipRanges`/`excludeRanges`，CIDR 逗号或换行分隔） |
| GET/POST/PUT/DELETE | /admin/security-levels[/{id}] | 密级 CRUD（见 4.2；内置或被任务/批次引用不可删除） |
| GET/POST/PUT/DELETE | /admin/dlp-rules[/{id}] | DLP 规则 CRUD + `/test` 正则在线测试（见 4.3） |
| GET/POST/PUT/DELETE | /admin/flows[/{id}] | 审批流 CRUD + nodes |
| GET/PUT/POST | /admin/jobs[/{id}][/run] | 任务列表/启停周期/立即执行 |
| GET | /admin/jobs/{code}/logs | 执行日志分页 |
| GET | /zones | 已登录：启用区域列表 |
| GET | /channels | 已登录：按当前 IP 解析 `{zones:[{code,name}],channels:[{srcCode,srcName,dstCode,dstName}]}`；zones 为 IP 归属源区域，channels 为 src→dst（dst 启用且 !=src）有序对；IP 不在任何区域时均为空 |
| GET | /flows | 已登录：启用审批流 [{id,code,name}] |

UserDto：`roleCode/roleName/zoneCode/zoneName/permissions`。
ZoneDto：`id/code/name/description/builtin/enabled/ipRanges/excludeRanges`（IP 段为归一化逗号分隔 CIDR）。
TaskDto 增加：`flowCode/flowName/currentNodeOrder/totalNodes/currentNodeName`；创建可选 `flowCode/srcZoneCode/dstZoneCode`。`senderZone` 为创建时登录 IP 解析出的源区域 code 快照，`receiverZone` 为目标区域 code 快照。
FlowNode：`nodeOrder/name/approverType(PERMISSION|USER)/approverValue/signType(ANY|ALL)`；USER 的 approverValue 为用户 ID 字符串。

客户端 IP：仅当 `remoteAddr` 命中可信代理（`app.security.trusted-proxies`，默认 `127.0.0.1/32,192.168.113.103/32,192.168.113.104/32`，可经 `/admin/config` 覆盖）时采信 `X-Forwarded-For` 第一个值，否则用 `remoteAddr`。通道解析、创建源区域判定与下载 IP 校验均基于此 IP。

## 6. 前端调用映射

- `src/api/index.js` 为唯一 API 出口；禁止组件内直接 `fetch`。
- 上传使用 `src/utils/uploader.js` 的 `ChunkUploader`（3 并发、断点续传、进度回调）；批量页对每个子任务顺序复用该上传器。
- 单文件下载使用 `src/utils/downloader.js` 的 `ResumableDownloader`（start 令牌 + 8MB Range 分块 + 进度/续传 + SHA-256 校验），页面组件为 `DownloadDialog`；`src/api/http.js` 的 `downloadFile` 仍保留（旧整文件接口）。
- 批量 ZIP 下载使用 `src/api/http.js` 的 `downloadBatchZip`（整体缓冲，不支持续传）。
- 密级选项使用 `src/composables/useSecurityLevels.js`（会话内缓存 `/security-levels`，管理端变更后 refresh）；新建任务/批量下拉默认 B，任务/批次列表与详情展示密级标签；管理端页面 `/admin/levels`（`AdminSecurityLevelsView`）为密级 CRUD。
- 病毒/DLP：管理端 `/admin/dlp`（`AdminDlpRulesView`）为规则 CRUD + 正则在线测试（`dlpApi`）；任务详情安全证据卡与传输/批量列表徽标展示 `virusScanStatus`/`dlpStatus`，不再显示“未接入”。
- 在线预览：`src/api/index.js` 的 `previewApi.meta/preview`；`src/components/PreviewDialog.vue` 负责 blob 渲染、PDF iframe、文本 `<pre>` 与客户端水印；`TaskDetailDrawer` 与接收箱按 `preview/meta`（或 `utils/preview.js` 的 `isPreviewableMime`）显示“预览”。不引入 PDF.js。