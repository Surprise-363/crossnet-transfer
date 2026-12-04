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
| POST | /tasks | 已登录 | 创建草稿：`{title,receiverId,remark,fileName,fileSize,fileSha256,chunkSize?,expireDays?,maxDownloads?}`；`expireDays=0` 长期有效，`maxDownloads=0` 不限次数 |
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
| GET | /tasks/{id}/download | 接收人/管理员 | 二进制流；过期或次数用尽返回 403；每次成功请求计数 +1 |

`permissions` 字段：`canUpload / canSubmit / canCancel / canApprove / canReject / canReceive / canDownload`，前端不得自行推断（`canDownload` 已包含有效期与次数判断）。

任务字段包含 `detectedMimeType`（合片后真实类型）、`expireAt`、`maxDownloads`、`downloadCount`、`assignedApproverId/Name`、`approvalDueAt`。

## 4. 分片上传

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| POST | /tasks/{id}/upload/init | 发送人 | 返回 `{taskId,chunkSize,totalChunks,fileSize,uploadStatus,uploadedChunks}` |
| GET | /tasks/{id}/upload/status | 发送人/管理员 | 含 `uploadedBytes`、`uploadedChunkCount`、任务状态 |
| POST | /tasks/{id}/upload/chunks/{index} | 发送人 | multipart：`file`，可选 `sha256`；幂等 |
| POST | /tasks/{id}/upload/complete | 发送人 | 合并并校验 SHA-256，清理分片 |

约束：
- 分片大小必须等于服务端计算值（末片除外），否则 400。
- 分片序号 0 ≤ index < totalChunks。
- 已完成（COMPLETED）任务不再接受分片。
- 中断恢复：重新调用 init 获取 `uploadedChunks`，跳过已传分片即可。

## 5. 用户与审计

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| GET | /users/options | 已登录 | 可选接收人（启用账号，排除自己） |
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
| GET/PUT | /admin/config | 配置目录 / 更新 {key,value}（空值=恢复默认） |
| GET | /admin/permissions | 权限点目录 |
| GET/POST/PUT/DELETE | /admin/roles[/{id}] | 角色 CRUD + permissionCodes |
| GET/POST/PUT/DELETE | /admin/zones[/{id}] | 区域 CRUD |
| GET/POST/PUT/DELETE | /admin/flows[/{id}] | 审批流 CRUD + nodes |
| GET/PUT/POST | /admin/jobs[/{id}][/run] | 任务列表/启停周期/立即执行 |
| GET | /admin/jobs/{code}/logs | 执行日志分页 |
| GET | /zones | 已登录：启用区域列表 |
| GET | /flows | 已登录：启用审批流 [{id,code,name}] |

UserDto：`roleCode/roleName/zoneCode/zoneName/permissions`。
TaskDto 增加：`flowCode/flowName/currentNodeOrder/totalNodes/currentNodeName`；创建可选 `flowCode`。
FlowNode：`nodeOrder/name/approverType(PERMISSION|USER)/approverValue/signType(ANY|ALL)`；USER 的 approverValue 为用户 ID 字符串。

## 6. 前端调用映射

- `src/api/index.js` 为唯一 API 出口；禁止组件内直接 `fetch`。
- 上传使用 `src/utils/uploader.js` 的 `ChunkUploader`（3 并发、断点续传、进度回调）。
- 下载使用 `src/api/http.js` 的 `downloadFile`（解析 `Content-Disposition` 文件名）。