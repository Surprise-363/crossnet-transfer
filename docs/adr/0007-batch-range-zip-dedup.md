# 0007 批量传输、范围下载、ZIP 打包与同域去重

状态：已接受（已实现，T-022 / T-105）
关联：`AGENTS.md` 不变量 20/21/22；`docs/decisions/0004`；`docs/spec/api.md` 3.1/4.1

## 背景

A 期传输体验存在三个缺口：大文件下载中断只能整体重下；一次只能提交一个文件，多文件重复走审批；同批资料重复传输浪费带宽与存储。约束是不能破坏既有单任务状态机、Range 下载语义、ZIP 兼容与 B/C 期安全能力。

## 决策

1. **批量父任务只存元数据，状态派生**。`transfer_batch` 不落状态列；批次状态由子任务聚合（全员 RECEIVED→RECEIVED；全员 TRANSFERRED/RECEIVED→TRANSFERRED；存在 PENDING_APPROVAL→PENDING_APPROVAL；存在 REJECTED→REJECTED；存在 CANCELLED→CANCELLED；其余 DRAFT）。批量提交/审批/接收逐个子任务调用既有 `TaskService` 状态机，多级流程每次只推进一个节点。单批 1..50 个文件。
2. **下载计数只在 start 时 +1**。`POST /api/tasks/{id}/download/start` 完成接收人/管理员、已摆渡、目标区域 IP、有效期、次数校验后计数并签发 10 分钟 JWT（绑定 taskId+userId，`typ=download`）；`GET /download/content?token=` 仅校验令牌与文件可读，支持单段 Range，不重复计数。旧 `GET /download` 保留兼容，计数 +1。
3. **范围下载是“分段拉取”，不是服务端多段**。只支持 `bytes=start-end` / `bytes=start-`；越界或多段返回 416 + `Content-Range: bytes */size`。前端按 8MB 分块、增量计算 SHA-256，并在同一页面会话内保留续传状态；刷新后只提示、实际重下。
4. **批量 ZIP 在服务端一次校验与计数**。`GET /api/batches/{id}/download` 要求全部子任务 TRANSFERRED/RECEIVED，逐子任务执行 `DownloadPolicy` 与目标区域 IP 校验并计数后流式打包；UTF-8 中文名，重名追加 `(1)`；审计只记一次“批量下载”。浏览器整体缓冲，不支持 Range/续传。
5. **秒传仅限同安全域**。同 sender/receiver/sender_zone/receiver_zone + 相同 `file_sha256` + 源任务 `status∈{TRANSFERRED,RECEIVED}` + released 文件存在时才命中；复制到新任务隔离区并置 `uploadStatus=COMPLETED`、记录 `dedupSourceTaskId`，审批仍完整走。跨用户/跨区域禁用（防哈希探测）；复制失败回退正常上传，不影响批次创建。加密源任务同步复制 `encrypted/encryptionIv/wrappedKey/keyVersion`。

## 备选方案

- 为批次建独立状态机：会与子任务真实状态漂移，否决。
- 每次 Range 请求都计数：限制 1 次的大文件永远下不完，否决。
- 浏览器端打包 ZIP：大文件内存不可控且无法统一审计，否决。
- 跨用户哈希去重：可被用于探测他人文件是否存在，否决。
- 秒传直接引用 released 文件（不复制）：与“审批后才摆渡”不变量冲突，且跨节点/NFS 生命周期难控，否决。

## 后果

- 批次状态不是数据库事实，排查必须以子任务为准；新增批次操作必须复用单任务状态机。
- ZIP 与大文件下载受浏览器内存限制；ZIP 中断不回退计数（已计数）。
- 秒传不节省存储（每个任务仍有独立 released 副本），未来可演进为引用计数或对象存储去重（T-107）。
- 加密开启后 ZIP/Range 都要经解密流，CPU 开销随分段数增长（见 ADR 0009）。