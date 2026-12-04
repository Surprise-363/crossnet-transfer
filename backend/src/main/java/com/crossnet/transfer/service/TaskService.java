package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.ApprovalCountsDto;
import com.crossnet.transfer.dto.ApprovalItemDto;
import com.crossnet.transfer.dto.DownloadFileDto;
import com.crossnet.transfer.dto.PermissionsDto;
import com.crossnet.transfer.dto.StatsDto;
import com.crossnet.transfer.dto.TaskCreateRequest;
import com.crossnet.transfer.dto.TaskDetailDto;
import com.crossnet.transfer.dto.TaskDto;
import com.crossnet.transfer.dto.TaskEventDto;
import com.crossnet.transfer.entity.ApprovalAction;
import com.crossnet.transfer.entity.ApprovalRecord;
import com.crossnet.transfer.entity.FlowNode;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.TaskFlowInstance;
import com.crossnet.transfer.entity.TaskFlowNodeInstance;
import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.entity.UploadStatus;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.ApprovalRecordRepository;
import com.crossnet.transfer.repository.ChunkRecordRepository;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.TaskEventRepository;
import com.crossnet.transfer.repository.TaskFlowInstanceRepository;
import com.crossnet.transfer.repository.TaskFlowNodeInstanceRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.repository.UserRepository;
import com.crossnet.transfer.security.CustomUserDetails;
import com.crossnet.transfer.security.CurrentUser;
import com.crossnet.transfer.security.ClientIpResolver;
import com.crossnet.transfer.security.PermissionCodes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class TaskService {

    private static final int MIN_CHUNK_SIZE = 1024 * 1024;
    private static final long MAX_TOTAL_CHUNKS = 20000;

    private final TransferTaskRepository taskRepository;
    private final ChunkRecordRepository chunkRecordRepository;
    private final ApprovalRecordRepository approvalRecordRepository;
    private final UserService userService;
    private final StorageService storageService;
    private final AuditService auditService;
    private final UserRepository userRepository;
    private final SysZoneRepository zoneRepository;
    private final FileTypeGuard fileTypeGuard;
    private final DownloadPolicy downloadPolicy;
    private final NotificationService notificationService;
    private final TaskEventService taskEventService;
    private final TaskEventRepository taskEventRepository;
    private final FlowService flowService;
    private final TaskFlowInstanceRepository flowInstanceRepository;
    private final TaskFlowNodeInstanceRepository flowNodeInstanceRepository;
    private final ZoneService zoneService;
    private final ClientIpResolver clientIpResolver;

    @Value("${app.upload.default-chunk-size:5242880}")
    private int defaultChunkSize;

    @Value("${app.upload.max-chunk-size:33554432}")
    private int maxChunkSize;

    @Value("${app.transfer.default-expire-days:7}")
    private int defaultExpireDays;

    @Value("${app.transfer.default-max-downloads:0}")
    private int defaultMaxDownloads;

    @Value("${app.approval.timeout-hours:48}")
    private int approvalTimeoutHours;

    private ConfigService configService;

    public TaskService(TransferTaskRepository taskRepository,
                       ChunkRecordRepository chunkRecordRepository,
                       ApprovalRecordRepository approvalRecordRepository,
                       UserService userService,
                       StorageService storageService,
                       AuditService auditService,
                       UserRepository userRepository,
                       SysZoneRepository zoneRepository,
                       FileTypeGuard fileTypeGuard,
                       DownloadPolicy downloadPolicy,
                       NotificationService notificationService,
                       TaskEventService taskEventService,
                       TaskEventRepository taskEventRepository,
                       FlowService flowService,
                       TaskFlowInstanceRepository flowInstanceRepository,
                       TaskFlowNodeInstanceRepository flowNodeInstanceRepository,
                       ZoneService zoneService,
                       ClientIpResolver clientIpResolver) {
        this.taskRepository = taskRepository;
        this.chunkRecordRepository = chunkRecordRepository;
        this.approvalRecordRepository = approvalRecordRepository;
        this.userService = userService;
        this.storageService = storageService;
        this.auditService = auditService;
        this.userRepository = userRepository;
        this.zoneRepository = zoneRepository;
        this.fileTypeGuard = fileTypeGuard;
        this.downloadPolicy = downloadPolicy;
        this.notificationService = notificationService;
        this.taskEventService = taskEventService;
        this.taskEventRepository = taskEventRepository;
        this.flowService = flowService;
        this.flowInstanceRepository = flowInstanceRepository;
        this.flowNodeInstanceRepository = flowNodeInstanceRepository;
        this.zoneService = zoneService;
        this.clientIpResolver = clientIpResolver;
    }

    @Autowired
    public void setConfigService(ConfigService configService) {
        this.configService = configService;
    }

    private int defaultChunkSize() {
        return configService != null ? configService.getInt(ConfigService.UPLOAD_DEFAULT_CHUNK_SIZE) : defaultChunkSize;
    }

    private int defaultExpireDays() {
        return configService != null ? configService.getInt(ConfigService.TRANSFER_DEFAULT_EXPIRE_DAYS) : defaultExpireDays;
    }

    private int defaultMaxDownloads() {
        return configService != null ? configService.getInt(ConfigService.TRANSFER_DEFAULT_MAX_DOWNLOADS) : defaultMaxDownloads;
    }

    private int approvalTimeoutHours() {
        return configService != null ? configService.getInt(ConfigService.APPROVAL_TIMEOUT_HOURS) : approvalTimeoutHours;
    }

    @Transactional
    public TaskDto create(TaskCreateRequest request) {
        CustomUserDetails current = CurrentUser.get();
        User sender = userService.require(current.getId());
        User receiver = userService.require(request.receiverId());
        if (sender.getId().equals(receiver.getId())) {
            throw ApiException.badRequest("不能给自己发送文件");
        }
        if (!receiver.isEnabled()) {
            throw ApiException.badRequest("接收人账号已停用");
        }
        // 通道判定：源区域由当前登录 IP 解析（不再用发送者账号 zone），目标区域须与接收人账号 zone 一致。
        String clientIp = clientIpResolver.resolveCurrent();
        List<SysZone> resolvedZones = zoneService.resolveZonesByIp(clientIp);
        if (resolvedZones.isEmpty()) {
            throw ApiException.badRequest("当前 IP 不在任何配置区域，无法发起传输");
        }
        SysZone srcZone;
        if (request.srcZoneCode() != null && !request.srcZoneCode().isBlank()) {
            String srcCode = request.srcZoneCode().trim();
            srcZone = resolvedZones.stream()
                    .filter(zone -> zone.getCode().equals(srcCode))
                    .findFirst()
                    .orElseThrow(() -> ApiException.badRequest("所选源区域与当前 IP 不匹配：" + srcCode));
        } else if (resolvedZones.size() == 1) {
            srcZone = resolvedZones.get(0);
        } else {
            throw ApiException.badRequest("请选择传输通道");
        }
        String dstCode = request.dstZoneCode() != null && !request.dstZoneCode().isBlank()
                ? request.dstZoneCode().trim()
                : (receiver.getZone() == null ? null : receiver.getZone().getCode());
        if (dstCode == null) {
            throw ApiException.badRequest("接收方未配置网络区域");
        }
        SysZone dstZone = zoneService.requireEnabledByCode(dstCode);
        if (dstZone.getCode().equals(srcZone.getCode())) {
            throw ApiException.badRequest("传输通道的源区域与目标区域不能相同");
        }
        if (receiver.getZone() == null || !receiver.getZone().getCode().equals(dstZone.getCode())) {
            throw ApiException.badRequest("接收人必须属于目标区域：" + dstZone.getName());
        }
        String senderZoneCode = srcZone.getCode();
        String receiverZoneCode = dstZone.getCode();
        try {
            fileTypeGuard.assertExtensionAllowed(request.fileName());
        } catch (ApiException ex) {
            auditService.record("文件类型拦截", "TASK", null, request.fileName() + " " + ex.getMessage());
            throw ex;
        }
        int chunkSize = request.chunkSize() == null ? defaultChunkSize() : request.chunkSize();
        if (chunkSize < MIN_CHUNK_SIZE || chunkSize > maxChunkSize) {
            throw ApiException.badRequest("分片大小需在 1MB 到 " + (maxChunkSize / 1024 / 1024) + "MB 之间");
        }
        long totalChunks = (request.fileSize() + chunkSize - 1) / chunkSize;
        if (totalChunks > MAX_TOTAL_CHUNKS) {
            throw ApiException.badRequest("文件过大，请增大分片大小");
        }

        TransferTask task = new TransferTask();
        task.setTaskNo(generateTaskNo());
        task.setTitle(request.title().trim());
        task.setRemark(request.remark());
        task.setSender(sender);
        task.setReceiver(receiver);
        task.setSenderZone(senderZoneCode);
        task.setReceiverZone(receiverZoneCode);
        task.setStatus(TaskStatus.DRAFT);
        task.setFileName(storageService.safeFileName(request.fileName()));
        task.setFileSize(request.fileSize());
        task.setFileSha256(request.fileSha256().toLowerCase());
        task.setChunkSize(chunkSize);
        task.setTotalChunks((int) totalChunks);
        task.setUploadStatus(UploadStatus.NOT_STARTED);
        int expireDays = request.expireDays() == null ? defaultExpireDays() : request.expireDays();
        int maxDownloads = request.maxDownloads() == null ? defaultMaxDownloads() : request.maxDownloads();
        task.setExpireAt(expireDays > 0 ? Instant.now().plus(expireDays, ChronoUnit.DAYS) : null);
        task.setMaxDownloads(maxDownloads);
        task.setDownloadCount(0);
        String flowCode = request.flowCode() == null || request.flowCode().isBlank()
                ? null : request.flowCode().trim();
        if (flowCode != null) {
            flowService.assertSelectable(flowCode);
        }
        task.setFlowCode(flowCode);
        taskRepository.save(task);
        auditService.record("创建传输", "TASK", task.getId(), task.getTaskNo() + " " + task.getFileName()
                + "（通道 " + senderZoneCode + "→" + receiverZoneCode + "）");
        taskEventService.recordCurrent(task, "CREATED",
                task.getFileName() + "（" + task.getFileSize() + " 字节，通道 "
                        + srcZone.getName() + "→" + dstZone.getName() + "）");
        return toDto(task, 0);
    }

    @Transactional(readOnly = true)
    public PageResult<TaskDto> list(String scope, String keyword, int page, int size) {
        CustomUserDetails current = CurrentUser.get();
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String kw = keyword == null ? "" : keyword.trim();
        PageRequest pageable = PageRequest.of(safePage - 1, safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt"));

        Page<TransferTask> result;
        switch (scope == null ? "mine" : scope) {
            case "mine" -> result = taskRepository.searchMine(current.getId(), kw, pageable);
            case "pending" -> {
                requireApprover(current);
                result = current.isAdmin()
                        ? taskRepository.searchByStatus(TaskStatus.PENDING_APPROVAL, kw, pageable)
                        : taskRepository.searchPendingForApprover(TaskStatus.PENDING_APPROVAL,
                                current.getId(), kw, pageable);
            }
            case "handled" -> {
                requireApprover(current);
                result = taskRepository.searchHandled(current.getId(), kw, pageable);
            }
            case "inbox" -> result = taskRepository.searchInbox(current.getId(),
                    List.of(TaskStatus.TRANSFERRED, TaskStatus.RECEIVED), kw, pageable);
            case "all" -> {
                if (!current.isAdmin()) {
                    throw ApiException.forbidden("仅管理员可查看全部传输记录");
                }
                result = taskRepository.searchAll(kw, pageable);
            }
            default -> throw ApiException.badRequest("未知的列表类型");
        }
        List<TaskDto> items = result.getContent().stream()
                .map(task -> toDto(task, (int) chunkRecordRepository.countByTaskId(task.getId())))
                .toList();
        return new PageResult<>(items, result.getTotalElements(), safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public TaskDetailDto detail(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        boolean isSender = task.getSender().getId().equals(current.getId());
        boolean isReceiver = task.getReceiver().getId().equals(current.getId());
        if (!isSender && !isReceiver && !current.isApprover()) {
            throw ApiException.forbidden("无权查看该传输任务");
        }
        List<ApprovalItemDto> approvals = approvalRecordRepository.findByTaskIdOrderByCreatedAtAsc(id).stream()
                .map(record -> new ApprovalItemDto(
                        record.getId(),
                        record.getApprover().getDisplayName(),
                        record.getAction(),
                        record.getComment(),
                        record.getCreatedAt()))
                .toList();
        List<TaskEventDto> events = taskEventRepository.findByTaskIdOrderByCreatedAtAscIdAsc(id).stream()
                .map(event -> new TaskEventDto(event.getId(), event.getEventType(),
                        event.getActorName(), event.getDetail(), event.getCreatedAt()))
                .toList();
        int uploaded = (int) chunkRecordRepository.countByTaskId(id);
        return new TaskDetailDto(toDto(task, uploaded), approvals, events, permissions(task, current));
    }

    @Transactional
    public TaskDto submit(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        requireSender(task, current);
        if (task.getStatus() != TaskStatus.DRAFT && task.getStatus() != TaskStatus.REJECTED) {
            throw ApiException.badRequest("当前状态不允许提交审批");
        }
        if (task.getUploadStatus() != UploadStatus.COMPLETED) {
            throw ApiException.badRequest("请先完成文件上传");
        }
        Instant now = Instant.now();
        task.setStatus(TaskStatus.PENDING_APPROVAL);
        task.setSubmittedAt(now);
        task.setAssignedApprover(null);
        task.setApprovalDueAt(now.plus(approvalTimeoutHours(), ChronoUnit.HOURS));
        task.setLastReminderAt(null);
        taskRepository.save(task);
        flowService.startFlow(task);
        auditService.record("提交审批", "TASK", task.getId(), task.getTaskNo() + " 提交审批");
        String dueText = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(ZoneId.systemDefault()).format(task.getApprovalDueAt());
        taskEventService.recordCurrent(task, "SUBMITTED", "审批截止时间：" + dueText);
        List<String> approverEmails = userRepository
                .findByRolePermissionsCodeAndEnabledTrue(PermissionCodes.TASK_APPROVE).stream()
                .map(User::getEmail)
                .filter(Objects::nonNull)
                .filter(email -> !email.isBlank())
                .distinct()
                .toList();
        notificationService.notifySubmitted(task.getId(), task.getTaskNo(), task.getTitle(),
                task.getSender().getDisplayName(), approverEmails);
        return toDto(task, 0);
    }

    @Transactional
    public TaskDto cancel(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        requireSender(task, current);
        if (task.getStatus() != TaskStatus.DRAFT
                && task.getStatus() != TaskStatus.PENDING_APPROVAL
                && task.getStatus() != TaskStatus.REJECTED) {
            throw ApiException.badRequest("当前状态不允许取消");
        }
        task.setStatus(TaskStatus.CANCELLED);
        task.setUploadStatus(UploadStatus.NOT_STARTED);
        task.setQuarantinePath(null);
        taskRepository.save(task);
        chunkRecordRepository.deleteByTaskId(id);
        storageService.deleteQuarantine(id);
        auditService.record("取消传输", "TASK", task.getId(), task.getTaskNo() + " 已取消");
        taskEventService.recordCurrent(task, "CANCELLED", "任务已取消，上传数据已清理");
        return toDto(task, 0);
    }

    @Transactional
    public TaskDto approve(Long id, String comment) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        requireReviewer(task, current);
        if (task.getStatus() != TaskStatus.PENDING_APPROVAL) {
            throw ApiException.badRequest("该任务当前不在待审批状态");
        }
        if (task.getSender().getId().equals(current.getId())) {
            throw ApiException.badRequest("不能审批自己提交的传输任务");
        }
        if (task.getUploadStatus() != UploadStatus.COMPLETED) {
            throw ApiException.badRequest("文件尚未完成上传，无法审批通过");
        }
        if (task.getExpireAt() != null && task.getExpireAt().isBefore(Instant.now())) {
            throw ApiException.badRequest("任务已过有效期，不能审批通过");
        }
        if (!matchesNodeApprover(task, current)) {
            throw ApiException.forbidden("当前审批节点不由您处理");
        }
        User approver = userService.require(current.getId());
        Instant now = Instant.now();

        ApprovalRecord record = new ApprovalRecord();
        record.setTask(task);
        record.setApprover(approver);
        record.setAction(ApprovalAction.APPROVE);
        record.setComment(comment);
        approvalRecordRepository.save(record);

        // 推进审批流：当前节点通过；若仍有后续节点则任务保持待审批，否则完成摆渡。
        TaskFlowInstance instance = flowInstanceRepository.findFirstByTaskIdOrderByIdDesc(id).orElse(null);
        if (instance != null && TaskFlowInstance.STATUS_ACTIVE.equals(instance.getStatus())) {
            int approvedOrder = instance.getCurrentNodeOrder();
            TaskFlowNodeInstance node = flowNodeInstanceRepository
                    .findByInstanceIdAndNodeOrder(instance.getId(), approvedOrder).orElse(null);
            String approvedName = node == null ? "" : node.getName();
            if (node != null) {
                node.setStatus(TaskFlowNodeInstance.STATUS_APPROVED);
                node.setApprovedBy(current.getId());
                node.setApprovedAt(now);
                node.setComment(comment);
                flowNodeInstanceRepository.save(node);
            }
            int totalNodes = flowNodeInstanceRepository.findByInstanceIdOrderByNodeOrderAsc(instance.getId()).size();
            // 会签（signType=ALL）C 期暂按 ANY 处理：当前节点一人通过即完成并推进。
            if (approvedOrder < totalNodes) {
                instance.setCurrentNodeOrder(approvedOrder + 1);
                flowInstanceRepository.save(instance);
                task.setApprovalDueAt(now.plus(approvalTimeoutHours(), ChronoUnit.HOURS));
                task.setLastReminderAt(null);
                taskRepository.save(task);
                auditService.record("节点审批通过", "TASK", task.getId(),
                        task.getTaskNo() + " 第 " + approvedOrder + " 节点「" + approvedName + "」通过");
                taskEventService.recordCurrent(task, "NODE_APPROVED",
                        "第 " + approvedOrder + " 节点「" + approvedName + "」审批通过");
                return toDto(task, (int) chunkRecordRepository.countByTaskId(id));
            }
            instance.setStatus(TaskFlowInstance.STATUS_COMPLETED);
            flowInstanceRepository.save(instance);
        }

        Path released = storageService.releaseTask(task);
        task.setStatus(TaskStatus.TRANSFERRED);
        task.setReviewer(approver);
        task.setReviewComment(comment);
        task.setReviewedAt(now);
        task.setTransferredAt(now);
        task.setReleasedPath(released.toString());
        task.setQuarantinePath(null);
        taskRepository.save(task);

        chunkRecordRepository.deleteByTaskId(id);
        storageService.deleteQuarantine(id);
        auditService.record("审批通过", "TASK", task.getId(),
                task.getTaskNo() + " 审批通过并完成摆渡");
        taskEventService.recordCurrent(task, "APPROVED", comment == null || comment.isBlank() ? "审批通过" : comment);
        taskEventService.recordCurrent(task, "TRANSFERRED", "文件已摆渡至接收区");
        notificationService.notifyApproved(task.getId(), task.getTaskNo(), task.getTitle(),
                task.getSender().getDisplayName(), task.getSender().getEmail(),
                task.getReceiver().getDisplayName(), task.getReceiver().getEmail(), comment);
        return toDto(task, 0);
    }

    @Transactional
    public TaskDto reject(Long id, String comment) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        requireReviewer(task, current);
        if (task.getStatus() != TaskStatus.PENDING_APPROVAL) {
            throw ApiException.badRequest("该任务当前不在待审批状态");
        }
        if (comment == null || comment.isBlank()) {
            throw ApiException.badRequest("请填写驳回原因");
        }
        User approver = userService.require(current.getId());

        Instant now = Instant.now();
        TaskFlowInstance instance = flowInstanceRepository.findFirstByTaskIdOrderByIdDesc(id).orElse(null);
        if (instance != null && TaskFlowInstance.STATUS_ACTIVE.equals(instance.getStatus())) {
            TaskFlowNodeInstance node = flowNodeInstanceRepository
                    .findByInstanceIdAndNodeOrder(instance.getId(), instance.getCurrentNodeOrder()).orElse(null);
            if (node != null) {
                node.setStatus(TaskFlowNodeInstance.STATUS_REJECTED);
                node.setApprovedBy(current.getId());
                node.setApprovedAt(now);
                node.setComment(comment);
                flowNodeInstanceRepository.save(node);
            }
            instance.setStatus(TaskFlowInstance.STATUS_REJECTED);
            flowInstanceRepository.save(instance);
        }

        ApprovalRecord record = new ApprovalRecord();
        record.setTask(task);
        record.setApprover(approver);
        record.setAction(ApprovalAction.REJECT);
        record.setComment(comment);
        approvalRecordRepository.save(record);

        task.setStatus(TaskStatus.REJECTED);
        task.setReviewer(approver);
        task.setReviewComment(comment);
        task.setReviewedAt(now);
        taskRepository.save(task);
        auditService.record("审批驳回", "TASK", task.getId(),
                task.getTaskNo() + " 被驳回：" + comment);
        taskEventService.recordCurrent(task, "REJECTED", comment);
        notificationService.notifyRejected(task.getId(), task.getTaskNo(), task.getTitle(),
                task.getSender().getDisplayName(), task.getSender().getEmail(), comment);
        return toDto(task, (int) chunkRecordRepository.countByTaskId(id));
    }

    @Transactional
    public TaskDto delegateApproval(Long id, Long approverId, String comment) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        requireReviewer(task, current);
        if (task.getStatus() != TaskStatus.PENDING_APPROVAL) {
            throw ApiException.badRequest("该任务当前不在待审批状态");
        }
        User target = userService.require(approverId);
        if (!target.isEnabled()) {
            throw ApiException.badRequest("转审对象账号已停用");
        }
        boolean targetCanApprove = target.getRole() != null
                && target.getRole().getPermissions().stream()
                        .anyMatch(permission -> PermissionCodes.TASK_APPROVE.equals(permission.getCode()));
        if (!targetCanApprove) {
            throw ApiException.badRequest("只能转交给审批员或管理员");
        }
        if (target.getId().equals(current.getId())) {
            throw ApiException.badRequest("不能转交给自己");
        }
        if (target.getId().equals(task.getSender().getId())) {
            throw ApiException.badRequest("不能转交给申请人");
        }
        Instant now = Instant.now();
        task.setAssignedApprover(target);
        task.setApprovalDueAt(now.plus(approvalTimeoutHours(), ChronoUnit.HOURS));
        task.setLastReminderAt(null);
        taskRepository.save(task);

        String delegateComment = "转交给 " + target.getDisplayName()
                + (comment == null || comment.isBlank() ? "" : "：" + comment);
        ApprovalRecord record = new ApprovalRecord();
        record.setTask(task);
        record.setApprover(userService.require(current.getId()));
        record.setAction(ApprovalAction.DELEGATE);
        record.setComment(delegateComment);
        approvalRecordRepository.save(record);

        auditService.record("转审", "TASK", task.getId(), task.getTaskNo() + " " + delegateComment);
        taskEventService.recordCurrent(task, "DELEGATED", delegateComment);
        notificationService.notifyDelegated(task.getId(), task.getTaskNo(), task.getTitle(),
                target.getDisplayName(), target.getEmail(), current.getDisplayName(), comment);
        return toDto(task, (int) chunkRecordRepository.countByTaskId(id));
    }

    @Transactional(readOnly = true)
    public ApprovalCountsDto approvalCounts() {
        CustomUserDetails current = CurrentUser.get();
        long pending = 0;
        long handled = 0;
        if (current.isApprover()) {
            pending = current.isAdmin()
                    ? taskRepository.countByStatus(TaskStatus.PENDING_APPROVAL)
                    : taskRepository.countPendingForApprover(TaskStatus.PENDING_APPROVAL, current.getId());
            handled = taskRepository.countHandled(current.getId());
        }
        return new ApprovalCountsDto(pending, handled, taskRepository.countBySenderId(current.getId()));
    }

    @Transactional
    public TaskDto receive(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        if (!task.getReceiver().getId().equals(current.getId())) {
            throw ApiException.forbidden("只有接收人可以确认接收");
        }
        if (task.getStatus() != TaskStatus.TRANSFERRED) {
            throw ApiException.badRequest("该任务当前不可接收");
        }
        task.setStatus(TaskStatus.RECEIVED);
        task.setReceivedAt(Instant.now());
        taskRepository.save(task);
        auditService.record("接收文件", "TASK", task.getId(), task.getTaskNo() + " 接收确认");
        taskEventService.recordCurrent(task, "RECEIVED", "接收人已确认接收");
        notificationService.notifyReceived(task.getId(), task.getTaskNo(), task.getTitle(),
                task.getSender().getDisplayName(), task.getSender().getEmail(),
                task.getReceiver().getDisplayName());
        return toDto(task, 0);
    }

    @Transactional
    public DownloadFileDto prepareDownload(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        boolean allowed = task.getReceiver().getId().equals(current.getId()) || current.isAdmin();
        if (!allowed) {
            throw ApiException.forbidden("只有接收人可以下载该文件");
        }
        if (task.getStatus() != TaskStatus.TRANSFERRED && task.getStatus() != TaskStatus.RECEIVED) {
            throw ApiException.badRequest("文件尚未完成摆渡，无法下载");
        }
        if (!ipInReceiverZone(task)) {
            throw ApiException.forbidden("当前 IP 不属于目标区域");
        }
        downloadPolicy.assertDownloadable(task, Instant.now());
        if (task.getReleasedPath() == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件记录异常，请联系管理员");
        }
        Path path = Path.of(task.getReleasedPath());
        if (!Files.isRegularFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被清理");
        }
        task.setDownloadCount(task.getDownloadCount() + 1);
        taskRepository.save(task);
        auditService.record("下载文件", "TASK", task.getId(),
                task.getTaskNo() + " 下载 " + task.getFileName()
                        + "（第 " + task.getDownloadCount() + " 次）");
        return new DownloadFileDto(path, task.getFileName(), task.getFileSize());
    }

    @Transactional(readOnly = true)
    public StatsDto stats() {
        CustomUserDetails current = CurrentUser.get();
        long inbox = taskRepository.countByReceiverIdAndStatusIn(current.getId(),
                List.of(TaskStatus.TRANSFERRED, TaskStatus.RECEIVED));
        long pending = current.isApprover() ? taskRepository.countByStatus(TaskStatus.PENDING_APPROVAL) : 0;
        return new StatsDto(taskRepository.countBySenderId(current.getId()), inbox, pending);
    }

    @Transactional(readOnly = true)
    public TransferTask requireTask(Long id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("传输任务不存在"));
    }

    private void requireSender(TransferTask task, CustomUserDetails current) {
        if (!task.getSender().getId().equals(current.getId())) {
            throw ApiException.forbidden("只有发送人可以执行该操作");
        }
    }

    private void requireApprover(CustomUserDetails current) {
        if (!current.isApprover()) {
            throw ApiException.forbidden("只有审批人员可以执行该操作");
        }
    }

    private void requireReviewer(TransferTask task, CustomUserDetails current) {
        requireApprover(current);
        if (task.getAssignedApprover() != null
                && !task.getAssignedApprover().getId().equals(current.getId())
                && !current.isAdmin()) {
            throw ApiException.forbidden("该任务已转交给其他审批人处理");
        }
    }

    /**
     * 校验当前用户是否匹配当前审批节点的审批人。
     * 转审（assignedApprover 非空）时沿用 requireReviewer 的“仅该人或管理员”规则，覆盖节点审批人；
     * 否则按节点快照：PERMISSION→hasPermission(approverValue)，USER→当前用户 id==approverValue。
     * 无流程实例（历史任务）时仅依赖基础审批鉴权。
     */
    private boolean matchesNodeApprover(TransferTask task, CustomUserDetails current) {
        if (task.getAssignedApprover() != null) {
            return task.getAssignedApprover().getId().equals(current.getId()) || current.isAdmin();
        }
        TaskFlowInstance instance = flowInstanceRepository.findFirstByTaskIdOrderByIdDesc(task.getId()).orElse(null);
        if (instance == null || !TaskFlowInstance.STATUS_ACTIVE.equals(instance.getStatus())) {
            return true;
        }
        TaskFlowNodeInstance node = flowNodeInstanceRepository
                .findByInstanceIdAndNodeOrder(instance.getId(), instance.getCurrentNodeOrder()).orElse(null);
        if (node == null) {
            return true;
        }
        if (FlowNode.APPROVER_TYPE_USER.equals(node.getApproverType())) {
            return String.valueOf(current.getId()).equals(node.getApproverValue());
        }
        return current.hasPermission(node.getApproverValue());
    }

    private PermissionsDto permissions(TransferTask task, CustomUserDetails current) {
        boolean isSender = task.getSender().getId().equals(current.getId());
        boolean isReceiver = task.getReceiver().getId().equals(current.getId());
        TaskStatus status = task.getStatus();
        boolean editable = status == TaskStatus.DRAFT || status == TaskStatus.REJECTED;
        boolean canUpload = isSender && editable && task.getUploadStatus() != UploadStatus.COMPLETED;
        boolean canSubmit = isSender && editable && task.getUploadStatus() == UploadStatus.COMPLETED;
        boolean canCancel = isSender && (editable || status == TaskStatus.PENDING_APPROVAL);
        boolean canReview = current.isApprover() && status == TaskStatus.PENDING_APPROVAL && !isSender
                && (task.getAssignedApprover() == null
                || task.getAssignedApprover().getId().equals(current.getId())
                || current.isAdmin())
                && matchesNodeApprover(task, current);
        boolean canReceive = isReceiver && status == TaskStatus.TRANSFERRED;
        boolean canDownload = (isReceiver || current.isAdmin())
                && (status == TaskStatus.TRANSFERRED || status == TaskStatus.RECEIVED)
                && downloadPolicy.isDownloadable(task, Instant.now())
                && ipInReceiverZone(task);
        return new PermissionsDto(canUpload, canSubmit, canCancel, canReview, canReview, canReceive, canDownload);
    }

    /**
     * 下载者当前 IP 解析出的区域必须包含任务的 receiverZone（目标区域），否则不允许下载。
     * 与 prepareDownload 的 403 校验保持一致；无请求上下文（IP 为 null）时视为不满足。
     */
    private boolean ipInReceiverZone(TransferTask task) {
        String ip = clientIpResolver.resolveCurrent();
        return zoneService.resolveZonesByIp(ip).stream()
                .anyMatch(zone -> zone.getCode().equals(task.getReceiverZone()));
    }

    private TaskDto toDto(TransferTask task, int uploadedChunks) {
        TaskFlowInstance instance = flowInstanceRepository.findFirstByTaskIdOrderByIdDesc(task.getId()).orElse(null);
        String flowCode;
        String flowName = null;
        Integer currentNodeOrder = null;
        int totalNodes = 0;
        String currentNodeName = null;
        if (instance != null) {
            flowCode = instance.getFlow().getCode();
            flowName = instance.getFlow().getName();
            currentNodeOrder = instance.getCurrentNodeOrder();
            List<TaskFlowNodeInstance> nodes =
                    flowNodeInstanceRepository.findByInstanceIdOrderByNodeOrderAsc(instance.getId());
            totalNodes = nodes.size();
            currentNodeName = nodes.stream()
                    .filter(node -> node.getNodeOrder() == instance.getCurrentNodeOrder())
                    .findFirst().map(TaskFlowNodeInstance::getName).orElse(null);
        } else {
            flowCode = task.getFlowCode();
        }
        return new TaskDto(
                task.getId(),
                task.getTaskNo(),
                task.getTitle(),
                task.getRemark(),
                task.getSender().getId(),
                task.getSender().getDisplayName(),
                task.getSenderZone(),
                zoneName(task.getSenderZone()),
                task.getReceiver().getId(),
                task.getReceiver().getDisplayName(),
                task.getReceiverZone(),
                zoneName(task.getReceiverZone()),
                task.getStatus(),
                task.getFileName(),
                task.getFileSize(),
                task.getFileSha256(),
                task.getDetectedMimeType(),
                task.getChunkSize(),
                task.getTotalChunks(),
                uploadedChunks,
                task.getUploadStatus(),
                task.getReviewer() == null ? null : task.getReviewer().getDisplayName(),
                task.getAssignedApprover() == null ? null : task.getAssignedApprover().getId(),
                task.getAssignedApprover() == null ? null : task.getAssignedApprover().getDisplayName(),
                task.getApprovalDueAt(),
                task.getReviewComment(),
                task.getExpireAt(),
                task.getMaxDownloads(),
                task.getDownloadCount(),
                task.getSubmittedAt(),
                task.getReviewedAt(),
                task.getTransferredAt(),
                task.getReceivedAt(),
                task.getCreatedAt(),
                task.getUpdatedAt(),
                flowCode,
                flowName,
                currentNodeOrder,
                totalNodes,
                currentNodeName);
    }

    /** 任务存的是区域 code 快照，展示名按当前区域配置解析；区域已删除时回退为 code。 */
    private String zoneName(String zoneCode) {
        if (zoneCode == null) {
            return null;
        }
        return zoneRepository.findByCode(zoneCode).map(SysZone::getName).orElse(zoneCode);
    }

    private String generateTaskNo() {
        String date = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "XF" + date + "-" + suffix;
    }
}