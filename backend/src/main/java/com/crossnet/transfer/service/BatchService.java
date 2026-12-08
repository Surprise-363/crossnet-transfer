package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.BatchCreateRequest;
import com.crossnet.transfer.dto.BatchDto;
import com.crossnet.transfer.dto.BatchPermissionsDto;
import com.crossnet.transfer.dto.DownloadFileDto;
import com.crossnet.transfer.dto.TaskDto;
import com.crossnet.transfer.entity.SecurityLevel;
import com.crossnet.transfer.entity.ScanStatus;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferBatch;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.entity.UploadStatus;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.ChunkRecordRepository;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.TransferBatchRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.security.CustomUserDetails;
import com.crossnet.transfer.security.CurrentUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 批量传输：父任务 TransferBatch + 子任务 TransferTask（batch_id 关联）。
 * 批次状态不落库，一律由子任务聚合派生；审批、提交、接收逐个子任务复用 TaskService 的状态机方法。
 */
@Service
public class BatchService {

    private static final int MAX_FILES = 50;

    private final TransferBatchRepository batchRepository;
    private final TransferTaskRepository taskRepository;
    private final ChunkRecordRepository chunkRecordRepository;
    private final SysZoneRepository zoneRepository;
    private final TaskService taskService;
    private final UserService userService;
    private final AuditService auditService;
    private final SecurityLevelService securityLevelService;

    public BatchService(TransferBatchRepository batchRepository,
                        TransferTaskRepository taskRepository,
                        ChunkRecordRepository chunkRecordRepository,
                        SysZoneRepository zoneRepository,
                        TaskService taskService,
                        UserService userService,
                        AuditService auditService,
                        SecurityLevelService securityLevelService) {
        this.batchRepository = batchRepository;
        this.taskRepository = taskRepository;
        this.chunkRecordRepository = chunkRecordRepository;
        this.zoneRepository = zoneRepository;
        this.taskService = taskService;
        this.userService = userService;
        this.auditService = auditService;
        this.securityLevelService = securityLevelService;
    }

    /** ZIP 打包计划：条目为 (物理路径, ZIP 内文件名, 明文大小, 解密元数据)，控制器负责流式输出。 */
    public record ZipEntrySource(Path path, String entryName, long size,
                                 boolean encrypted, String encryptionIv, String wrappedKey) {
    }

    public record BatchZipPlan(String zipFileName, String batchNo, List<ZipEntrySource> entries) {
    }

    @Transactional
    public BatchDto create(BatchCreateRequest request) {
        CustomUserDetails current = CurrentUser.get();
        User sender = userService.require(current.getId());
        User receiver = userService.require(request.receiverId());
        if (sender.getId().equals(receiver.getId())) {
            throw ApiException.badRequest("不能给自己发送文件");
        }
        if (!receiver.isEnabled()) {
            throw ApiException.badRequest("接收人账号已停用");
        }
        List<BatchCreateRequest.BatchFileRequest> files = request.files();
        if (files == null || files.isEmpty()) {
            throw ApiException.badRequest("请至少选择一个文件");
        }
        if (files.size() > MAX_FILES) {
            throw ApiException.badRequest("单批次最多 " + MAX_FILES + " 个文件");
        }
        // 复用单任务的通道与 IP 判定（源区域取当前 IP，目标区域须等于接收人账号区域）
        TaskService.ChannelContext channel = taskService.resolveChannel(receiver,
                request.srcZoneCode(), request.dstZoneCode());
        // 密级在批次级解析一次，子任务继承（含留存天数与审批流默认值）
        SecurityLevel level = securityLevelService.resolveForCreate(request.securityLevelCode());

        TransferBatch batch = new TransferBatch();
        batch.setBatchNo(generateBatchNo());
        batch.setTitle(request.title().trim());
        batch.setRemark(request.remark());
        batch.setSender(sender);
        batch.setReceiver(receiver);
        batch.setSenderZone(channel.src().getCode());
        batch.setReceiverZone(channel.dst().getCode());
        batch.setSecurityLevelCode(level.getCode());
        batchRepository.save(batch);

        int dedupCount = 0;
        for (BatchCreateRequest.BatchFileRequest file : files) {
            TransferTask task = taskService.createSubTask(batch, sender, receiver, channel,
                    batch.getTitle(), request.remark(), file, request.expireDays(), request.maxDownloads(), level);
            if (task.getDedupSourceTaskId() != null) {
                dedupCount++;
            }
        }
        auditService.record("创建批量传输", "BATCH", batch.getId(), batch.getBatchNo() + " 共 " + files.size()
                + " 个文件（通道 " + batch.getSenderZone() + "→" + batch.getReceiverZone()
                + "，密级 " + level.getCode()
                + (dedupCount > 0 ? "，其中 " + dedupCount + " 个秒传" : "") + "）");
        return toDto(batch, loadChildren(batch.getId()), current);
    }

    @Transactional(readOnly = true)
    public PageResult<BatchDto> list(String scope, String keyword, int page, int size) {
        CustomUserDetails current = CurrentUser.get();
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String kw = keyword == null ? "" : keyword.trim();
        PageRequest pageable = PageRequest.of(safePage - 1, safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<TransferBatch> result = switch (scope == null ? "mine" : scope) {
            case "mine" -> batchRepository.searchMine(current.getId(), kw, pageable);
            case "inbox" -> batchRepository.searchInbox(current.getId(), kw, pageable);
            default -> throw ApiException.badRequest("未知的列表类型");
        };
        List<BatchDto> items = result.getContent().stream()
                .map(batch -> toDto(batch, loadChildren(batch.getId()), current))
                .toList();
        return new PageResult<>(items, result.getTotalElements(), safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public BatchDto detail(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferBatch batch = requireBatch(id);
        boolean related = batch.getSender().getId().equals(current.getId())
                || batch.getReceiver().getId().equals(current.getId())
                || current.isApprover()
                || current.isAdmin();
        if (!related) {
            throw ApiException.forbidden("无权查看该批次");
        }
        return toDto(batch, loadChildren(id), current);
    }

    @Transactional
    public BatchDto submit(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferBatch batch = requireBatch(id);
        requireSender(batch, current);
        List<TransferTask> children = loadChildren(id);
        if (children.isEmpty()) {
            throw ApiException.badRequest("批次没有子任务");
        }
        for (TransferTask child : children) {
            if (child.getStatus() != TaskStatus.DRAFT && child.getStatus() != TaskStatus.REJECTED) {
                throw ApiException.badRequest("子任务「" + child.getFileName() + "」当前状态不允许提交");
            }
            if (child.getUploadStatus() != UploadStatus.COMPLETED) {
                throw ApiException.badRequest("请先完成所有文件上传：「" + child.getFileName() + "」未完成");
            }
        }
        for (TransferTask child : children) {
            taskService.submit(child.getId());
        }
        auditService.record("提交批量审批", "BATCH", batch.getId(),
                batch.getBatchNo() + " 共 " + children.size() + " 个子任务提交审批");
        return toDto(batch, loadChildren(id), current);
    }

    @Transactional
    public BatchDto cancel(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferBatch batch = requireBatch(id);
        requireSender(batch, current);
        List<TransferTask> cancellable = loadChildren(id).stream()
                .filter(child -> child.getStatus() == TaskStatus.DRAFT
                        || child.getStatus() == TaskStatus.PENDING_APPROVAL
                        || child.getStatus() == TaskStatus.REJECTED)
                .toList();
        if (cancellable.isEmpty()) {
            throw ApiException.badRequest("当前没有可取消的子任务");
        }
        for (TransferTask child : cancellable) {
            taskService.cancel(child.getId());
        }
        auditService.record("取消批量传输", "BATCH", batch.getId(),
                batch.getBatchNo() + " 取消 " + cancellable.size() + " 个可取消子任务");
        return toDto(batch, loadChildren(id), current);
    }

    /**
     * 批量审批通过：对当前审批人可审的子任务逐个调用 TaskService.approve；
     * 多级流程每次只推进一个节点，因此重复调用可继续推进。
     */
    @Transactional
    public BatchDto approve(Long id, String comment) {
        CustomUserDetails current = CurrentUser.get();
        if (!current.isApprover()) {
            throw ApiException.forbidden("只有审批人员可以执行该操作");
        }
        TransferBatch batch = requireBatch(id);
        List<TransferTask> reviewable = loadChildren(id).stream()
                .filter(child -> taskService.canReview(child, current))
                .toList();
        if (reviewable.isEmpty()) {
            throw ApiException.badRequest("当前没有可审批的子任务");
        }
        for (TransferTask child : reviewable) {
            taskService.approve(child.getId(), comment);
        }
        auditService.record("批量审批通过", "BATCH", batch.getId(),
                batch.getBatchNo() + " 审批通过 " + reviewable.size() + " 个子任务");
        return toDto(batch, loadChildren(id), current);
    }

    @Transactional
    public BatchDto receive(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferBatch batch = requireBatch(id);
        if (!batch.getReceiver().getId().equals(current.getId())) {
            throw ApiException.forbidden("只有接收人可以确认接收");
        }
        List<TransferTask> transferred = loadChildren(id).stream()
                .filter(child -> child.getStatus() == TaskStatus.TRANSFERRED)
                .toList();
        if (transferred.isEmpty()) {
            throw ApiException.badRequest("当前没有可接收的子任务");
        }
        for (TransferTask child : transferred) {
            taskService.receive(child.getId());
        }
        auditService.record("批量接收", "BATCH", batch.getId(),
                batch.getBatchNo() + " 接收确认 " + transferred.size() + " 个子任务");
        return toDto(batch, loadChildren(id), current);
    }

    /**
     * 批量 ZIP 下载准备：仅接收人；所有子任务必须已摆渡或已接收；逐子任务执行目标区域 IP/有效期/次数校验并计数。
     * 审计仅记录一次“批量下载”。ZIP 不支持断点续传（见文档已知限制）。
     */
    @Transactional
    public BatchZipPlan prepareZip(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferBatch batch = requireBatch(id);
        if (!batch.getReceiver().getId().equals(current.getId())) {
            throw ApiException.forbidden("只有接收人可以批量下载");
        }
        List<TransferTask> children = loadChildren(id);
        if (children.isEmpty()) {
            throw ApiException.badRequest("批次没有子任务");
        }
        for (TransferTask child : children) {
            if (child.getStatus() != TaskStatus.TRANSFERRED && child.getStatus() != TaskStatus.RECEIVED) {
                throw ApiException.badRequest("子任务「" + child.getFileName() + "」尚未完成摆渡，无法打包下载");
            }
        }
        Set<String> usedNames = new HashSet<>();
        List<ZipEntrySource> entries = new ArrayList<>();
        for (TransferTask child : children) {
            DownloadFileDto file = taskService.prepareChildDownload(child);
            entries.add(new ZipEntrySource(file.path(), uniqueEntryName(file.fileName(), usedNames), file.size(),
                    file.encrypted(), file.encryptionIv(), file.wrappedKey()));
        }
        auditService.record("批量下载", "BATCH", batch.getId(),
                batch.getBatchNo() + " 打包下载 " + entries.size() + " 个文件");
        return new BatchZipPlan(batch.getBatchNo() + ".zip", batch.getBatchNo(), entries);
    }

    public TransferBatch requireBatch(Long id) {
        return batchRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("批量传输不存在"));
    }

    private void requireSender(TransferBatch batch, CustomUserDetails current) {
        if (!batch.getSender().getId().equals(current.getId())) {
            throw ApiException.forbidden("只有发送人可以执行该操作");
        }
    }

    private List<TransferTask> loadChildren(Long batchId) {
        return taskRepository.findByBatchIdOrderByIdAsc(batchId);
    }

    private BatchDto toDto(TransferBatch batch, List<TransferTask> children, CustomUserDetails current) {
        boolean isSender = batch.getSender().getId().equals(current.getId());
        boolean isReceiver = batch.getReceiver().getId().equals(current.getId());
        TaskStatus derived = deriveStatus(children);
        long totalSize = children.stream().mapToLong(TransferTask::getFileSize).sum();
        int completedUploads = (int) children.stream()
                .filter(child -> child.getUploadStatus() == UploadStatus.COMPLETED)
                .count();
        List<TaskDto> childDtos = children.stream()
                .map(child -> taskService.toDto(child, uploadedChunks(child)))
                .toList();
        boolean hasEditable = children.stream().anyMatch(child -> child.getUploadStatus() != UploadStatus.COMPLETED
                && (child.getStatus() == TaskStatus.DRAFT || child.getStatus() == TaskStatus.REJECTED));
        boolean allEditable = !children.isEmpty() && children.stream().allMatch(child ->
                child.getUploadStatus() == UploadStatus.COMPLETED
                        && (child.getStatus() == TaskStatus.DRAFT || child.getStatus() == TaskStatus.REJECTED));
        boolean anyCancellable = children.stream().anyMatch(child -> child.getStatus() == TaskStatus.DRAFT
                || child.getStatus() == TaskStatus.PENDING_APPROVAL
                || child.getStatus() == TaskStatus.REJECTED);
        boolean canApprove = children.stream().anyMatch(child -> taskService.canReview(child, current));
        boolean anyTransferred = children.stream().anyMatch(child -> child.getStatus() == TaskStatus.TRANSFERRED);
        boolean allDownloadable = !children.isEmpty() && children.stream().allMatch(child ->
                child.getStatus() == TaskStatus.TRANSFERRED || child.getStatus() == TaskStatus.RECEIVED);
        boolean anyPurged = children.stream().anyMatch(child -> child.getPurgedAt() != null);
        boolean canDownload = isReceiver && allDownloadable && !anyPurged
                && taskService.isIpInReceiverZone(children.get(0));
        boolean virusAlert = children.stream()
                .anyMatch(child -> child.getVirusScanStatus() == ScanStatus.INFECTED);
        boolean dlpAlert = children.stream()
                .anyMatch(child -> child.getDlpStatus() == ScanStatus.HIT);
        BatchPermissionsDto permissions = new BatchPermissionsDto(
                isSender && hasEditable,
                isSender && allEditable,
                isSender && anyCancellable,
                canApprove,
                isReceiver && anyTransferred,
                canDownload);
        return new BatchDto(
                batch.getId(),
                batch.getBatchNo(),
                batch.getTitle(),
                batch.getRemark(),
                batch.getSender().getId(),
                batch.getSender().getDisplayName(),
                batch.getSenderZone(),
                zoneName(batch.getSenderZone()),
                batch.getReceiver().getId(),
                batch.getReceiver().getDisplayName(),
                batch.getReceiverZone(),
                zoneName(batch.getReceiverZone()),
                derived,
                children.size(),
                totalSize,
                completedUploads,
                batch.getCreatedAt(),
                childDtos,
                permissions,
                batch.getSecurityLevelCode(),
                securityLevelService.levelName(batch.getSecurityLevelCode()),
                virusAlert,
                dlpAlert);
    }

    private int uploadedChunks(TransferTask child) {
        if (child.getUploadStatus() == UploadStatus.COMPLETED) {
            return child.getTotalChunks();
        }
        return (int) chunkRecordRepository.countByTaskId(child.getId());
    }

    /**
     * 批次派生状态（优先级由上到下）：
     * 全员 RECEIVED → RECEIVED；全员 TRANSFERRED/RECEIVED → TRANSFERRED；存在 PENDING → PENDING_APPROVAL；
     * 存在 REJECTED → REJECTED；存在 CANCELLED → CANCELLED；其余 DRAFT。
     */
    private TaskStatus deriveStatus(List<TransferTask> children) {
        if (children.isEmpty()) {
            return TaskStatus.DRAFT;
        }
        if (children.stream().allMatch(child -> child.getStatus() == TaskStatus.RECEIVED)) {
            return TaskStatus.RECEIVED;
        }
        if (children.stream().allMatch(child -> child.getStatus() == TaskStatus.TRANSFERRED
                || child.getStatus() == TaskStatus.RECEIVED)) {
            return TaskStatus.TRANSFERRED;
        }
        if (children.stream().anyMatch(child -> child.getStatus() == TaskStatus.PENDING_APPROVAL)) {
            return TaskStatus.PENDING_APPROVAL;
        }
        if (children.stream().anyMatch(child -> child.getStatus() == TaskStatus.REJECTED)) {
            return TaskStatus.REJECTED;
        }
        if (children.stream().anyMatch(child -> child.getStatus() == TaskStatus.CANCELLED)) {
            return TaskStatus.CANCELLED;
        }
        return TaskStatus.DRAFT;
    }

    /** ZIP 内文件名去重：同名时追加 (1)/(2)…，保留原扩展名；中文名按 UTF-8 写入。 */
    private String uniqueEntryName(String fileName, Set<String> used) {
        String base = fileName == null || fileName.isBlank() ? "file.bin" : fileName;
        String candidate = base;
        int dot = base.lastIndexOf('.');
        String stem = dot > 0 ? base.substring(0, dot) : base;
        String extension = dot > 0 ? base.substring(dot) : "";
        int index = 1;
        while (!used.add(candidate)) {
            candidate = stem + "(" + index + ")" + extension;
            index++;
        }
        return candidate;
    }

    private String zoneName(String zoneCode) {
        if (zoneCode == null) {
            return null;
        }
        return zoneRepository.findByCode(zoneCode).map(SysZone::getName).orElse(zoneCode);
    }

    private String generateBatchNo() {
        String date = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "PB" + date + "-" + suffix;
    }
}