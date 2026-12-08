package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.ApprovalCountsDto;
import com.crossnet.transfer.dto.ApprovalItemDto;
import com.crossnet.transfer.dto.BatchCreateRequest;
import com.crossnet.transfer.dto.DownloadFileDto;
import com.crossnet.transfer.dto.DownloadStartResponse;
import com.crossnet.transfer.dto.PermissionsDto;
import com.crossnet.transfer.dto.StatsDto;
import com.crossnet.transfer.dto.TaskCreateRequest;
import com.crossnet.transfer.dto.TaskDetailDto;
import com.crossnet.transfer.dto.TaskDto;
import com.crossnet.transfer.dto.TaskEventDto;
import com.crossnet.transfer.entity.ApprovalAction;
import com.crossnet.transfer.entity.ApprovalRecord;
import com.crossnet.transfer.entity.FlowNode;
import com.crossnet.transfer.entity.SecurityLevel;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.TaskFlowInstance;
import com.crossnet.transfer.entity.TaskFlowNodeInstance;
import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferBatch;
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
import com.crossnet.transfer.security.JwtService;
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
    private final JwtService jwtService;
    private final SecurityLevelService securityLevelService;

    @Value("${app.upload.default-chunk-size:5242880}")
    private int defaultChunkSize;

    @Value("${app.upload.max-chunk-size:33554432}")
    private int maxChunkSize;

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
                       ClientIpResolver clientIpResolver,
                       JwtService jwtService,
                       SecurityLevelService securityLevelService) {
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
        this.jwtService = jwtService;
        this.securityLevelService = securityLevelService;
    }

    @Autowired
    public void setConfigService(ConfigService configService) {
        this.configService = configService;
    }

    private int defaultChunkSize() {
        return configService != null ? configService.getInt(ConfigService.UPLOAD_DEFAULT_CHUNK_SIZE) : defaultChunkSize;
    }

    private int defaultMaxDownloads() {
        return configService != null ? configService.getInt(ConfigService.TRANSFER_DEFAULT_MAX_DOWNLOADS) : defaultMaxDownloads;
    }

    private int approvalTimeoutHours() {
        return configService != null ? configService.getInt(ConfigService.APPROVAL_TIMEOUT_HOURS) : approvalTimeoutHours;
    }

    /**
     * 通道上下文：源区域来自当前登录 IP 解析，目标区域来自接收人账号区域（或显式指定，须等于接收人区域）。
     */
    public record ChannelContext(SysZone src, SysZone dst) {
    }

    @Transactional
    public TaskDto create(TaskCreateRequest request) {
        CustomUserDetails current = CurrentUser.get();
        User sender = userService.require(current.getId());
        User receiver = userService.require(request.receiverId());
        assertReceiverUsable(sender, receiver);
        SecurityLevel level = securityLevelService.resolveForCreate(request.securityLevelCode());
        ChannelContext channel = resolveChannel(receiver, request.srcZoneCode(), request.dstZoneCode());
        TransferTask task = persistTask(sender, receiver, channel, request.title().trim(), request.remark(),
                request.fileName(), request.fileSize(), request.fileSha256(), request.chunkSize(),
                request.expireDays(), request.maxDownloads(), request.flowCode(), level, null);
        return toDto(task, 0);
    }

    /**
     * 批量子任务创建：复用单任务的通道、扩展名、分片校验；密级由批次继承（不重新解析）。
     * 创建后尝试同安全域秒传（失败回退正常上传）。
     */
    @Transactional
    public TransferTask createSubTask(TransferBatch batch, User sender, User receiver, ChannelContext channel,
                                      String title, String remark,
                                      BatchCreateRequest.BatchFileRequest file,
                                      Integer expireDays, Integer maxDownloads,
                                      SecurityLevel level) {
        TransferTask task = persistTask(sender, receiver, channel, title, remark, file.fileName(),
                file.fileSize(), file.fileSha256(), file.chunkSize(), expireDays, maxDownloads, null, level, batch);
        tryDedup(task, sender, receiver);
        return task;
    }

    private void assertReceiverUsable(User sender, User receiver) {
        if (sender.getId().equals(receiver.getId())) {
            throw ApiException.badRequest("不能给自己发送文件");
        }
        if (!receiver.isEnabled()) {
            throw ApiException.badRequest("接收人账号已停用");
        }
    }

    /**
     * 通道判定：源区域由当前登录 IP 解析（不用发送者账号 zone），目标区域须与接收人账号 zone 一致。
     */
    @Transactional(readOnly = true)
    public ChannelContext resolveChannel(User receiver, String srcZoneCode, String dstZoneCode) {
        String clientIp = clientIpResolver.resolveCurrent();
        List<SysZone> resolvedZones = zoneService.resolveZonesByIp(clientIp);
        if (resolvedZones.isEmpty()) {
            throw ApiException.badRequest("当前 IP 不在任何配置区域，无法发起传输");
        }
        SysZone srcZone;
        if (srcZoneCode != null && !srcZoneCode.isBlank()) {
            String srcCode = srcZoneCode.trim();
            srcZone = resolvedZones.stream()
                    .filter(zone -> zone.getCode().equals(srcCode))
                    .findFirst()
                    .orElseThrow(() -> ApiException.badRequest("所选源区域与当前 IP 不匹配：" + srcCode));
        } else if (resolvedZones.size() == 1) {
            srcZone = resolvedZones.get(0);
        } else {
            throw ApiException.badRequest("请选择传输通道");
        }
        String dstCode = dstZoneCode != null && !dstZoneCode.isBlank()
                ? dstZoneCode.trim()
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
        return new ChannelContext(srcZone, dstZone);
    }

    /**
     * 创建并持久化任务（单任务与批量子任务共用），含扩展名拦截、分片参数校验、审计与 CREATED 事件。
     */
    private TransferTask persistTask(User sender, User receiver, ChannelContext channel,
                                     String title, String remark, String rawFileName,
                                     long fileSize, String fileSha256, Integer requestedChunkSize,
                                     Integer expireDays, Integer maxDownloads, String flowCode,
                                     SecurityLevel level, TransferBatch batch) {
        String senderZoneCode = channel.src().getCode();
        String receiverZoneCode = channel.dst().getCode();
        try {
            fileTypeGuard.assertExtensionAllowed(rawFileName);
        } catch (ApiException ex) {
            auditService.record("文件类型拦截", "TASK", null, rawFileName + " " + ex.getMessage());
            throw ex;
        }
        int chunkSize = requestedChunkSize == null ? defaultChunkSize() : requestedChunkSize;
        if (chunkSize < MIN_CHUNK_SIZE || chunkSize > maxChunkSize) {
            throw ApiException.badRequest("分片大小需在 1MB 到 " + (maxChunkSize / 1024 / 1024) + "MB 之间");
        }
        long totalChunks = (fileSize + chunkSize - 1) / chunkSize;
        if (totalChunks > MAX_TOTAL_CHUNKS) {
            throw ApiException.badRequest("文件过大，请增大分片大小");
        }

        TransferTask task = new TransferTask();
        task.setTaskNo(generateTaskNo());
        task.setTitle(title);
        task.setRemark(remark);
        task.setSender(sender);
        task.setReceiver(receiver);
        task.setSenderZone(senderZoneCode);
        task.setReceiverZone(receiverZoneCode);
        task.setStatus(TaskStatus.DRAFT);
        task.setFileName(storageService.safeFileName(rawFileName));
        task.setFileSize(fileSize);
        task.setFileSha256(fileSha256.toLowerCase());
        task.setChunkSize(chunkSize);
        task.setTotalChunks((int) totalChunks);
        task.setUploadStatus(UploadStatus.NOT_STARTED);
        task.setSecurityLevelCode(level.getCode());
        int effectiveMaxDownloads = maxDownloads == null ? defaultMaxDownloads() : maxDownloads;
        // 有效期：显式 expireDays 优先；否则按密级留存天数；留存为 0 表示无到期（不自动清理）。
        Instant expireAt;
        if (expireDays != null) {
            expireAt = expireDays > 0 ? Instant.now().plus(expireDays, ChronoUnit.DAYS) : null;
        } else {
            expireAt = level.getRetentionDays() > 0
                    ? Instant.now().plus(level.getRetentionDays(), ChronoUnit.DAYS) : null;
        }
        task.setExpireAt(expireAt);
        task.setMaxDownloads(effectiveMaxDownloads);
        task.setDownloadCount(0);
        task.setFlowCode(resolveFlowCode(flowCode, level));
        task.setBatch(batch);
        taskRepository.save(task);
        auditService.record("创建传输", "TASK", task.getId(), task.getTaskNo() + " " + task.getFileName()
                + "（通道 " + senderZoneCode + "→" + receiverZoneCode + "，密级 " + level.getCode() + "）");
        taskEventService.recordCurrent(task, "CREATED",
                task.getFileName() + "（" + task.getFileSize() + " 字节，通道 "
                        + channel.src().getName() + "→" + channel.dst().getName() + "）");
        return task;
    }

    /**
     * 审批流选择顺序：创建请求显式 flowCode → 密级 defaultFlowCode → 系统默认流程
     * （ConfigService `app.approval.default-flow`）。显式或密级指定时必须存在且启用；
     * 系统默认值仅作兜底（FlowService 解析时仍会回退内置 DEFAULT）。
     */
    private String resolveFlowCode(String requestedFlowCode, SecurityLevel level) {
        String requested = requestedFlowCode == null || requestedFlowCode.isBlank()
                ? null : requestedFlowCode.trim();
        if (requested != null) {
            flowService.assertSelectable(requested);
            return requested;
        }
        String levelFlow = level.getDefaultFlowCode() == null || level.getDefaultFlowCode().isBlank()
                ? null : level.getDefaultFlowCode().trim();
        if (levelFlow != null) {
            flowService.assertSelectable(levelFlow);
            return levelFlow;
        }
        String configured = configService == null
                ? null : configService.get(ConfigService.APPROVAL_DEFAULT_FLOW);
        return configured == null || configured.isBlank() ? null : configured.trim();
    }

    /**
     * 同安全域秒传：仅当同一 sender/receiver/源区域/目标区域/文件 SHA-256 存在已摆渡且 released 文件存在的任务时，
     * 复制该文件到新任务隔离区并直接标记上传完成。失败（文件被清理、复制异常）静默回退正常上传，不影响创建。
     */
    private void tryDedup(TransferTask task, User sender, User receiver) {
        List<TransferTask> candidates = taskRepository.findDedupCandidates(sender.getId(), receiver.getId(),
                task.getSenderZone(), task.getReceiverZone(), task.getFileSha256(),
                List.of(TaskStatus.TRANSFERRED, TaskStatus.RECEIVED));
        for (TransferTask source : candidates) {
            if (source.getId().equals(task.getId()) || source.getReleasedPath() == null) {
                continue;
            }
            Path sourcePath;
            try {
                sourcePath = Path.of(source.getReleasedPath());
            } catch (RuntimeException ex) {
                continue;
            }
            if (!Files.isRegularFile(sourcePath) || Files.isDirectory(sourcePath)) {
                continue;
            }
            try {
                Path payload = storageService.copyIntoQuarantine(sourcePath, task.getId());
                task.setUploadStatus(UploadStatus.COMPLETED);
                task.setQuarantinePath(payload.toString());
                task.setDetectedMimeType(source.getDetectedMimeType());
                task.setDedupSourceTaskId(source.getId());
                // 源任务加密时复制密文与密钥元数据（不再重新加密）；明文历史任务保持明文复制。
                task.setEncrypted(source.isEncrypted());
                task.setEncryptionIv(source.isEncrypted() ? source.getEncryptionIv() : null);
                task.setWrappedKey(source.isEncrypted() ? source.getWrappedKey() : null);
                task.setKeyVersion(source.isEncrypted() ? source.getKeyVersion() : 1);
                // 复用源文件的扫描结论（源文件上传时已扫描过，密文内容一致）
                task.setVirusScanStatus(source.getVirusScanStatus());
                task.setVirusScanDetail(source.getVirusScanDetail());
                task.setVirusScannedAt(source.getVirusScannedAt());
                task.setDlpStatus(source.getDlpStatus());
                task.setDlpDetail(source.getDlpDetail());
                task.setDlpScannedAt(source.getDlpScannedAt());
                taskRepository.save(task);
                auditService.record("秒传", "TASK", task.getId(), task.getTaskNo() + " 命中已摆渡文件，复用任务 "
                        + source.getTaskNo() + "（SHA-256=" + task.getFileSha256() + "），跳过上传"
                        + (source.isEncrypted() ? "（复制密文）" : ""));
                taskEventService.recordCurrent(task, "DEDUP",
                        "同安全域秒传：复用任务 " + source.getTaskNo() + " 的已摆渡文件，跳过上传");
                return;
            } catch (RuntimeException ex) {
                storageService.deleteQuarantine(task.getId());
                return;
            }
        }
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

    /**
     * 批量 ZIP 下载：逐子任务执行与单文件下载一致的校验（已摆渡、目标区域 IP、有效期/次数），并计数 +1。
     * 审计由批次统一记录一次，避免每文件一条。
     */
    @Transactional
    public DownloadFileDto prepareChildDownload(TransferTask task) {
        if (task.getStatus() != TaskStatus.TRANSFERRED && task.getStatus() != TaskStatus.RECEIVED) {
            throw ApiException.badRequest("子任务「" + task.getFileName() + "」尚未完成摆渡，无法打包下载");
        }
        assertNotPurged(task);
        if (!ipInReceiverZone(task)) {
            throw ApiException.forbidden("当前 IP 不属于目标区域");
        }
        downloadPolicy.assertDownloadable(task, Instant.now());
        if (task.getReleasedPath() == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件记录异常，请联系管理员");
        }
        Path path = Path.of(task.getReleasedPath());
        if (!Files.isRegularFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件「" + task.getFileName() + "」不存在或已被清理");
        }
        task.setDownloadCount(task.getDownloadCount() + 1);
        taskRepository.save(task);
        return downloadFile(task, path);
    }

    /** 批次审批用：当前用户是否可审该子任务（与 canApprove 判定一致）。 */
    public boolean canReview(TransferTask task, CustomUserDetails current) {
        return current.isApprover()
                && task.getStatus() == TaskStatus.PENDING_APPROVAL
                && !task.getSender().getId().equals(current.getId())
                && (task.getAssignedApprover() == null
                || task.getAssignedApprover().getId().equals(current.getId())
                || current.isAdmin())
                && matchesNodeApprover(task, current);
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

    /**
     * 旧整文件下载入口（保持兼容）：鉴权/区域/有效期/次数校验通过后计数 +1 并写审计。
     */
    @Transactional
    public DownloadFileDto prepareDownload(Long id) {
        TransferTask task = loadDownloadable(id);
        task.setDownloadCount(task.getDownloadCount() + 1);
        taskRepository.save(task);
        auditService.record("下载文件", "TASK", task.getId(),
                task.getTaskNo() + " 下载 " + task.getFileName()
                        + "（第 " + task.getDownloadCount() + " 次）");
        return downloadFile(task, Path.of(task.getReleasedPath()));
    }

    /**
     * 断点续传下载起始：与旧下载相同的鉴权/区域/有效期/次数校验，计数在此 +1，随后签发短时令牌。
     * 之后的 Range 内容请求不再计数，避免同一文件多段传输耗尽下载次数。
     */
    @Transactional
    public DownloadStartResponse startDownload(Long id) {
        TransferTask task = loadDownloadable(id);
        task.setDownloadCount(task.getDownloadCount() + 1);
        taskRepository.save(task);
        CustomUserDetails current = CurrentUser.get();
        String downloadToken = jwtService.generateDownloadToken(task.getId(), current.getId());
        auditService.record("下载文件", "TASK", task.getId(),
                task.getTaskNo() + " 开始下载 " + task.getFileName()
                        + "（第 " + task.getDownloadCount() + " 次，断点续传）");
        taskEventService.recordCurrent(task, "DOWNLOAD_STARTED",
                "接收人开始下载文件（第 " + task.getDownloadCount() + " 次）");
        return new DownloadStartResponse(downloadToken, task.getFileName(),
                task.getFileSize(), task.getFileSha256());
    }

    /**
     * 令牌下载内容：校验令牌绑定的任务与用户，仅确认任务仍可读取（状态/文件存在）。
     * 不再重复计数与目标区域校验——令牌由 start 在通过全部校验后签发。
     */
    @Transactional(readOnly = true)
    public DownloadFileDto authorizeDownloadContent(Long id, String token) {
        CustomUserDetails current = CurrentUser.get();
        JwtService.DownloadToken parsed;
        try {
            parsed = jwtService.parseDownloadToken(token);
        } catch (ApiException ex) {
            throw ApiException.forbidden("下载令牌无效或已过期");
        }
        if (!id.equals(parsed.taskId())) {
            throw ApiException.forbidden("下载令牌与任务不匹配");
        }
        if (!current.getId().equals(parsed.userId())) {
            throw ApiException.forbidden("下载令牌与当前用户不匹配");
        }
        TransferTask task = requireTask(id);
        if (task.getStatus() != TaskStatus.TRANSFERRED && task.getStatus() != TaskStatus.RECEIVED) {
            throw ApiException.badRequest("文件尚未完成摆渡，无法下载");
        }
        assertNotPurged(task);
        if (task.getReleasedPath() == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件记录异常，请联系管理员");
        }
        Path path = Path.of(task.getReleasedPath());
        if (!Files.isRegularFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被清理");
        }
        return downloadFile(task, path);
    }

    /** 下载源：明文任务由调用方直接读文件；加密任务附带 IV 与包裹 DEK，由 CryptoService 解密流读取。 */
    private DownloadFileDto downloadFile(TransferTask task, Path path) {
        return new DownloadFileDto(path, task.getFileName(), task.getFileSize(),
                task.isEncrypted(), task.getEncryptionIv(), task.getWrappedKey());
    }

    /** 下载前置校验（旧下载与 start 共用）：接收人/管理员、已摆渡、目标区域 IP、有效期/次数、文件存在。 */
    private TransferTask loadDownloadable(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = requireTask(id);
        boolean allowed = task.getReceiver().getId().equals(current.getId()) || current.isAdmin();
        if (!allowed) {
            throw ApiException.forbidden("只有接收人可以下载该文件");
        }
        if (task.getStatus() != TaskStatus.TRANSFERRED && task.getStatus() != TaskStatus.RECEIVED) {
            throw ApiException.badRequest("文件尚未完成摆渡，无法下载");
        }
        assertNotPurged(task);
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
        return task;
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
                && task.getPurgedAt() == null
                && downloadPolicy.isDownloadable(task, Instant.now())
                && ipInReceiverZone(task);
        return new PermissionsDto(canUpload, canSubmit, canCancel, canReview, canReview, canReceive, canDownload);
    }

    /** 已按留存策略清理的任务禁止下载（与 permissions.canDownload=false 一致）。 */
    private void assertNotPurged(TransferTask task) {
        if (task.getPurgedAt() != null) {
            throw ApiException.forbidden("文件已按留存策略清理");
        }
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

    /** 供批量页派生 canDownload：当前 IP 是否属于任务目标区域。 */
    public boolean isIpInReceiverZone(TransferTask task) {
        return ipInReceiverZone(task);
    }

    public TaskDto toDto(TransferTask task, int uploadedChunks) {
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
                currentNodeName,
                task.getBatch() == null ? null : task.getBatch().getId(),
                task.getDedupSourceTaskId(),
                task.getDedupSourceTaskId() != null,
                task.getSecurityLevelCode(),
                securityLevelService.levelName(task.getSecurityLevelCode()),
                task.getPurgedAt(),
                task.isEncrypted(),
                task.getVirusScanStatus() == null ? null : task.getVirusScanStatus().name(),
                task.getVirusScanDetail(),
                task.getDlpStatus() == null ? null : task.getDlpStatus().name(),
                task.getDlpDetail());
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