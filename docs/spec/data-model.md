# 数据模型与状态机

## 1. 实体关系

```mermaid
erDiagram
  SYS_USER ||--o{ TRANSFER_TASK : "sender/receiver"
  SYS_USER ||--o{ APPROVAL_RECORD : approver
  TRANSFER_TASK ||--o{ APPROVAL_RECORD : "审批历史"
  TRANSFER_TASK ||--o{ CHUNK_RECORD : "分片"
  TRANSFER_TASK }o--|| SYS_USER : reviewer
  TRANSFER_BATCH |o--o{ TRANSFER_TASK : "批量子任务（batch_id 可空）"

  SYS_USER {
    bigint id PK
    varchar username UK
    varchar password
    varchar display_name
    varchar email
    varchar role
    varchar zone
    boolean enabled
  }
  TRANSFER_TASK {
    bigint id PK
    varchar task_no UK
    varchar title
    varchar remark
    bigint sender_id FK
    bigint receiver_id FK
    varchar sender_zone
    varchar receiver_zone
    varchar status
    varchar file_name
    bigint file_size
    varchar file_sha256
    int chunk_size
    int total_chunks
    varchar upload_status
    varchar quarantine_path
    varchar released_path
    bigint reviewer_id FK
    varchar review_comment
    bigint assigned_approver_id FK
    datetime approval_due_at
    datetime last_reminder_at
    varchar detected_mime_type
    datetime expire_at
    int max_downloads
    int download_count
    datetime submitted_at
    datetime reviewed_at
    datetime transferred_at
    datetime received_at
    bigint batch_id FK "可空，批量子任务"
    bigint dedup_source_task_id "可空，秒传来源"
    varchar security_level_code "密级 code 快照，可空"
    datetime purged_at "留存清理时间，可空"
    boolean encrypted "是否 AES-256-GCM 密文存储，默认 false"
    varchar encryption_iv "文件 IV（Base64 12 字节），加密任务必填"
    varchar wrapped_key "Base64(wrapIv||wrappedDek)，清空即 crypto-erase"
    int key_version "加密密钥版本，默认 1"
    varchar virus_scan_status "CLEAN/INFECTED/ERROR/SKIPPED，可空（历史任务未扫描）"
    varchar virus_scan_detail "病毒签名等摘要，≤500，不含文件内容"
    datetime virus_scanned_at
    varchar dlp_status "CLEAN/HIT/ERROR/SKIPPED，可空"
    varchar dlp_detail "规则名与次数摘要，≤2000，不含匹配原文"
    datetime dlp_scanned_at
  }
  DLP_RULE {
    bigint id PK
    varchar name UK "规则名，命中摘要/审计使用"
    varchar pattern "Java 正则，必须可编译"
    varchar severity "LOW/MEDIUM/HIGH"
    varchar action "WARN/BLOCK"
    boolean enabled
    varchar description
    datetime created_at
    datetime updated_at
  }
  SECURITY_LEVEL {
    bigint id PK
    varchar code UK
    varchar name
    int sort_order
    varchar description
    int retention_days "0=永久"
    boolean secure_delete
    varchar default_flow_code "可空"
    boolean enabled
    boolean builtin
  }
  TRANSFER_BATCH {
    bigint id PK
    varchar batch_no UK
    varchar title
    varchar remark
    bigint sender_id FK
    bigint receiver_id FK
    varchar sender_zone
    varchar receiver_zone
    varchar security_level_code "批次密级，子任务继承"
    datetime created_at
  }
  CHUNK_RECORD {
    bigint id PK
    bigint task_id FK
    int chunk_index
    bigint size
  }
  APPROVAL_RECORD {
    bigint id PK
    bigint task_id FK
    bigint approver_id FK
    varchar action
    varchar comment
  }
  AUDIT_LOG {
    bigint id PK
    bigint user_id
    varchar username
    varchar action
    varchar target_type
    bigint target_id
    varchar detail
    varchar ip
  }
  TASK_EVENT {
    bigint id PK
    bigint task_id FK
    varchar event_type
    varchar actor_name
    varchar detail
  }
  MAIL_TEMPLATE {
    bigint id PK
    varchar code UK
    varchar name
    varchar subject
    varchar content
    boolean enabled
  }
  MAIL_RECORD {
    bigint id PK
    varchar template_code
    bigint task_id
    varchar recipients
    varchar subject
    varchar body
    varchar status
    varchar error
  }
```

`task_event` 与 `approval_record` 的关系：审批记录是决策证据，任务事件是完整流转时间轴（含上传、转审、提醒、节点通过）。

## 6. 平台化扩展（A/B/C 期）

- `sys_config(config_key UK, config_value, description, group_name)`：运行时配置覆盖。
- `sys_role(code UK, name, builtin, enabled)` + `sys_permission(code UK, name, group_name)` + `sys_role_permission`：动态角色/权限点。
- `sys_zone(code UK, name, builtin, enabled, ip_ranges, exclude_ranges)`：动态区域；`ip_ranges`/`exclude_ranges` 为 CIDR 列表（逗号分隔，允许区域间重叠），用于按登录 IP 解析归属区域。内置种子 INNER=`192.168.113.0/24`、OUTER=`192.168.3.0/24`，启动时对 ip_ranges 为空的内置区域补齐。
- `sys_user.role_id / zone_id` 外键替代旧 role/zone 枚举列（启动时 RbacInitializer 迁移旧列）。
- `flow_definition(code UK, enabled, builtin)` + `flow_node(node_order, approver_type, approver_value, sign_type)`。
- `task_flow_instance(task_id, flow_id, current_node_order, status)` + `task_flow_node_instance(instance_id, node_order, status, approved_by, ...)`。
- `transfer_task.flow_code` 可空；`sender_zone` 为创建时登录 IP 解析出的源区域 code 快照（不再取发送者账号 zone），`receiver_zone` 为目标区域 code 快照（须等于接收人账号 zone）。
- `sys_job(code UK, interval_ms, enabled, last_run_at, last_status)` + `sys_job_log(job_code, status, trigger_type, ...)`。
- `mail_record.retry_count / next_retry_at`：自动重发退避。
- `transfer_batch(batch_no UK, title, remark, sender_id, receiver_id, sender_zone, receiver_zone, created_at)`：批量父任务，状态派生不落库；`transfer_task.batch_id` 可空弱关联（无级联删除）。
- `transfer_task.dedup_source_task_id`：秒传来源任务（可空）；秒传时复制 released 文件到新任务隔离区并置 `upload_status=COMPLETED`。
- `security_level(code UK, name, sort_order, description, retention_days, secure_delete, default_flow_code, enabled, builtin)`：数据密级；内置种子 A 公开(30)/B 内部(90)/C 秘密(180)/D 机密(365)，builtin=true、enabled=true、default_flow_code 为空。默认密级由 `app.security.default-level`（默认 B）决定。
- `transfer_task.security_level_code`：创建时密级 code 快照（无外键，密级改名/停用不影响历史任务，展示名回退 code）；`transfer_batch.security_level_code` 为批次密级，子任务继承。
- `transfer_task.purged_at`：留存到期物理清理时间；非空表示 released 文件已删除且禁止下载。
- `transfer_task.encrypted / encryption_iv / wrapped_key / key_version`：B1b 静态加密元数据。`encrypted=true` 表示磁盘上为 AES-256-GCM 密文；`wrapped_key=Base64(wrapIv(12)||wrappedDek(48))` 由 KEK 包裹，**落库的是包裹后的 DEK，不是 KEK/明文 DEK**；清理时先删文件再清空 `encryption_iv/wrapped_key` 实现 crypto-erase。
- 枚举 Role/NetworkZone 已删除，鉴权改权限点（PermissionCodes）。

- `chunk_record` 唯一键 `(task_id, chunk_index)`。
- `audit_log` 无外键，保留历史账号快照（username 冗余）。
- 时间统一 `datetime(6)`，JVM 使用 `Instant`，JDBC 时区 Asia/Shanghai。

## 2. 枚举

| 枚举 | 值 |
|---|---|
| Role | ADMIN / APPROVER / USER |
| NetworkZone | INNER / OUTER |
| TaskStatus | DRAFT / PENDING_APPROVAL / REJECTED / TRANSFERRED / RECEIVED / CANCELLED |
| UploadStatus | NOT_STARTED / UPLOADING / COMPLETED |
| ApprovalAction | APPROVE / REJECT / DELEGATE |
| ScanStatus | CLEAN / INFECTED / HIT / ERROR / SKIPPED（病毒用 CLEAN/INFECTED，DLP 用 CLEAN/HIT，共用 ERROR/SKIPPED） |
| DlpSeverity | LOW / MEDIUM / HIGH |
| DlpAction | WARN / BLOCK |

## 3. 任务状态机

```mermaid
stateDiagram-v2
  [*] --> DRAFT: 创建任务
  DRAFT --> PENDING_APPROVAL: 提交（需上传完成）
  DRAFT --> CANCELLED: 取消
  PENDING_APPROVAL --> TRANSFERRED: 审批通过（自动摆渡）
  PENDING_APPROVAL --> REJECTED: 审批驳回
  PENDING_APPROVAL --> CANCELLED: 取消
  REJECTED --> PENDING_APPROVAL: 重新提交
  REJECTED --> CANCELLED: 取消
  TRANSFERRED --> RECEIVED: 接收人确认
  CANCELLED --> [*]
  RECEIVED --> [*]
```

说明：
- `TRANSFERRED` 即审批通过且文件已复制到接收区；没有独立 APPROVED 持久状态。
- 驳回不删除分片/文件，支持直接重提；取消会清理隔离区与分片记录。

## 4. 不变量

1. `status=PENDING_APPROVAL/TRANSFERRED/RECEIVED` 时，`upload_status` 必为 `COMPLETED`。
2. `TRANSFERRED/RECEIVED` 时 `released_path` 非空且文件存在。
3. `REJECTED` 时 `review_comment` 非空。
4. 每次通过/驳回都追加一条 `approval_record`；任务表的 reviewer/comment 仅保留最近一次。
5. 分片大小：非末片 = chunk_size；末片 = file_size - chunk_size*(total-1)。
6. 传输通道为有序区域对：`sender_zone != receiver_zone`；`sender_id != receiver_id`。`sender_zone` 必须由创建时登录 IP 解析得到（IP 不在任何区域禁止创建）；`receiver_zone` 必须等于接收人账号区域且区域启用。
7. 下载者当前 IP 解析出的区域必须包含 `receiver_zone`，否则禁止下载（403）；`permissions.canDownload` 与该判定一致。
8. `file_sha256` 为 64 位小写十六进制；合片哈希必须与之相等。
9. 高危扩展名不得创建任务；合片后真实 MIME 命中可执行类型必须拦截并清理文件。
10. `max_downloads=0` 表示不限；否则 `download_count < max_downloads` 才允许下载；`expire_at` 为空表示长期有效。
11. `assigned_approver_id` 为空表示待认领；非空时仅该审批人或管理员可审批/驳回/再次转审。
12. 提交与转审都会重置 `approval_due_at` 并清空 `last_reminder_at`；同一提醒间隔内不重复提醒。
13. 每次转审追加 `approval_record(action=DELEGATE)`；最终决策仍追加 APPROVE/REJECT。
14. 邮件发送记录只记录实际尝试（启用且有收件人）；模板停用记为 SKIPPED，SMTP 失败记为 FAILED。
15. 批次状态不落库：`TransferBatch` 只有元数据，状态由子任务聚合派生——全员 RECEIVED→RECEIVED；全员 TRANSFERRED/RECEIVED→TRANSFERRED；存在 PENDING_APPROVAL→PENDING_APPROVAL；存在 REJECTED→REJECTED；存在 CANCELLED→CANCELLED；其余 DRAFT。
16. `transfer_task.batch_id` 可空，父子不级联删除；批次内子任务状态独立流转，批量操作逐个推进。
17. 秒传：`dedup_source_task_id` 非空时表示复用已摆渡文件（`upload_status=COMPLETED`、隔离区 payload 已复制），仅当同 sender/receiver/区域 + 相同 SHA-256 且源任务已摆渡时成立。
18. 下载计数：`POST /tasks/{id}/download/start` 与旧 `GET /download` 各 +1；Range `download/content` 不计数。
19. 密级：任务/批次只保存 `security_level_code` 快照；创建时未指定则取系统默认密级且必须存在并启用；批量子任务密级一律继承批次（不重新解析）。
20. 有效期：显式 `expireDays` 优先（0=无到期）；未传时取密级 `retention_days`（>0 才设置 `expire_at`，0 表示永久不自动清理）。
21. 清理：`purged_at` 非空的任务 `released_path` 必须为空且文件已删除；`TRANSFERRED/RECEIVED` 且 `expire_at<=now` 且未清理才进入清理候选；清理后下载 403、`permissions.canDownload=false`。
22. 加密：新上传在 SHA-256/Tika 通过后必须落盘为密文（`encrypted=true` 且 `encryption_iv/wrapped_key` 非空），明文 `payload.bin` 必须删除；`encrypted=true` 的任务下载/批量 ZIP 必须经 `CryptoService` 解密流。
23. 清理语义：加密任务删除密文并清空 `encryption_iv/wrapped_key`（crypto-erase，`encrypted` 保留为历史标记）；历史明文任务仅当密级 `secure_delete=true` 时随机覆写后删除（legacy overwrite，非物理擦除）。清理后不得再解密或下载。
24. 安全扫描：合片后、加密前的明文 payload 必须完成病毒扫描与 DLP（关闭时记为 SKIPPED）；`virus_scan_detail ≤500`、`dlp_detail ≤2000`，两者均不得包含文件内容或匹配原文；秒传任务复制源任务的扫描结论。
25. 扫描阻断：仅当病毒 `INFECTED` 且 `app.scan.action=BLOCK`，或 DLP `HIT` 且命中规则 `action=BLOCK` 时阻断。阻断必须清理分片与隔离区、`upload_status=NOT_STARTED`、`quarantine_path` 置空、写 `VIRUS_BLOCKED`/`DLP_BLOCKED` 事件与审计；扫描结论保留作为证据。ERROR/SKIPPED 永不阻断。
26. DLP 规则：`pattern` 必须可编译（创建/修改时校验），`name` 唯一；非法正则的运行期规则在匹配时跳过并计入详情；规则变更必须写审计。

## 5. 索引与容量

- `transfer_task(task_no)` 唯一；常用查询：sender/receiver + created_at、status。
- `transfer_batch(batch_no)` 唯一；`transfer_task(batch_id)` 用于批次子任务聚合。
- `security_level(code)` 唯一；常用查询 `enabled + sort_order`。
- 留存清理扫描：`transfer_task(status, expire_at, purged_at)` 组合过滤（TRANSFERRED/RECEIVED + expire_at<=now + purged_at is null）。
- `chunk_record(task_id, chunk_index)` 唯一。
- `total_chunks` 上限 20000；5MB 分片约支持 100GB 单文件。
- 单次 HTTP 上传限制 64MB；分片上限 32MB。