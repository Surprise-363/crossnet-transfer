# 0004 传输体验包：断点续传下载、批量父子任务、同安全域秒传

状态：已接受（A 期传输体验包）

## 背景

接收侧大文件下载一旦网络中断只能整体重下，且每次重试都会消耗下载次数；发送侧一次只能提交一个文件，多文件需要重复走审批；同一批资料重复传输会浪费带宽与存储。需求要求在不改动 B/C 期（加密/扫描/DLP/密级/预览）的前提下补齐这三项体验能力，并保持旧 `GET /api/tasks/{id}/download` 与既有 e2e 兼容。

## 决策

1. **下载计数只在 start 时 +1**。`POST /api/tasks/{id}/download/start` 完成全部鉴权（接收人/管理员、已摆渡、目标区域 IP、有效期、次数）后计数一次并签发 10 分钟 JWT（`tid/uid/typ=download`）；`GET /download/content?token=` 仅校验令牌与文件可读，支持单段 Range，不重复计数。旧 `GET /download` 语义不变（计数 +1）。原因：分段请求次数与“下载次数”不是同一维度，按段计数会让“限制 1 次”的大文件无法完成下载。代价是令牌泄漏窗口 10 分钟，用 taskId+userId 绑定与短时效缓解。

2. **批量父任务只存元数据，状态派生**。`transfer_batch` 不落状态列，`BatchDto.status` 由子任务聚合：全员 RECEIVED→RECEIVED；全员 TRANSFERRED/RECEIVED→TRANSFERRED；存在 PENDING_APPROVAL→PENDING_APPROVAL；存在 REJECTED→REJECTED；存在 CANCELLED→CANCELLED；其余 DRAFT。`transfer_task.batch_id` 可空、无级联删除。批量提交/审批/接收逐个调用既有 `TaskService` 状态机，多级流程每次只推进一个节点。原因：避免出现“父任务状态”与子任务真实状态不一致的第二套状态机。

3. **秒传只在同安全域启用**。仅当同 sender、receiver、sender_zone、receiver_zone 且 `file_sha256` 相同、源任务 `status∈{TRANSFERRED,RECEIVED}` 且 released 文件存在时，复制该文件到新子任务隔离区并把 `upload_status` 置为 COMPLETED、记录 `dedup_source_task_id`。审批仍走完整流程，通过后从隔离区摆渡。复制失败自动回退正常上传。原因：跨用户/跨区域命中会让攻击者用哈希探测他人文件是否存在；复制到隔离区则保持“审批是唯一摆渡触发条件”的不变量，也兼容 NFS 共享存储（同目录临时文件 + 原子重命名）。

## 后果

- 前端必须使用 `ResumableDownloader` 才能获得续传能力；旧下载入口保留，行为不变。
- ZIP 打包不支持 Range/续传，服务端在开始流式输出前已完成校验与计数，中断不回退计数。
- 批量 ZIP 与单文件下载都在浏览器内存中合并/缓冲，超大文件受前端内存限制（文档已标注）。
- 秒传不节省存储（每个任务仍有独立 released 副本），未来可演进为引用计数或对象存储去重（见 T-107）。