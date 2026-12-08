package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.ChunkUploadResponse;
import com.crossnet.transfer.dto.CompleteUploadResponse;
import com.crossnet.transfer.dto.UploadInitResponse;
import com.crossnet.transfer.dto.UploadStatusResponse;
import com.crossnet.transfer.entity.ChunkRecord;
import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.entity.UploadStatus;
import com.crossnet.transfer.repository.ChunkRecordRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.security.CustomUserDetails;
import com.crossnet.transfer.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class UploadService {

    private static final int MAX_VIRUS_DETAIL = 500;
    private static final int MAX_DLP_DETAIL = 2000;

    private final TransferTaskRepository taskRepository;
    private final ChunkRecordRepository chunkRecordRepository;
    private final StorageService storageService;
    private final TaskService taskService;
    private final AuditService auditService;
    private final FileTypeGuard fileTypeGuard;
    private final TaskEventService taskEventService;
    private final CryptoService cryptoService;
    private final VirusScanner virusScanner;
    private final DlpService dlpService;
    private final ScanPolicy scanPolicy;
    private final TransactionTemplate transactionTemplate;

    public UploadService(TransferTaskRepository taskRepository,
                         ChunkRecordRepository chunkRecordRepository,
                         StorageService storageService,
                         TaskService taskService,
                         AuditService auditService,
                         FileTypeGuard fileTypeGuard,
                         TaskEventService taskEventService,
                         CryptoService cryptoService,
                         VirusScanner virusScanner,
                         DlpService dlpService,
                         ScanPolicy scanPolicy,
                         TransactionTemplate transactionTemplate) {
        this.taskRepository = taskRepository;
        this.chunkRecordRepository = chunkRecordRepository;
        this.storageService = storageService;
        this.taskService = taskService;
        this.auditService = auditService;
        this.fileTypeGuard = fileTypeGuard;
        this.taskEventService = taskEventService;
        this.cryptoService = cryptoService;
        this.virusScanner = virusScanner;
        this.dlpService = dlpService;
        this.scanPolicy = scanPolicy;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional
    public UploadInitResponse init(Long taskId) {
        TransferTask task = requireEditable(taskId);
        List<Integer> uploaded = reconcile(task);
        return new UploadInitResponse(task.getId(), task.getChunkSize(), task.getTotalChunks(),
                task.getFileSize(), task.getUploadStatus(), uploaded);
    }

    @Transactional(readOnly = true)
    public UploadStatusResponse status(Long taskId) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = taskService.requireTask(taskId);
        if (!task.getSender().getId().equals(current.getId()) && !current.isAdmin()) {
            throw ApiException.forbidden("无权查看该上传任务");
        }
        List<Integer> uploaded = chunkRecordRepository.findChunkIndexes(taskId);
        long uploadedBytes = chunkRecordRepository.sumSizeByTaskId(taskId);
        return new UploadStatusResponse(task.getId(), task.getChunkSize(), task.getTotalChunks(),
                uploaded.size(), uploadedBytes, task.getFileSize(), task.getUploadStatus(),
                task.getStatus(), uploaded);
    }

    @Transactional
    public ChunkUploadResponse uploadChunk(Long taskId, int index, MultipartFile file, String declaredSha256) {
        TransferTask task = requireEditable(taskId);
        if (task.getUploadStatus() == UploadStatus.COMPLETED) {
            throw ApiException.conflict("文件已完成上传，无需重复上传分片");
        }
        if (index < 0 || index >= task.getTotalChunks()) {
            throw ApiException.badRequest("分片序号超出范围");
        }
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("分片内容为空");
        }
        long expectedSize = storageService.expectedChunkSize(task, index);
        if (file.getSize() != expectedSize) {
            throw ApiException.badRequest("分片 " + index + " 大小不正确，期望 " + expectedSize + " 字节，实际 " + file.getSize());
        }

        Path target = storageService.chunkPath(taskId, index);
        ChunkRecord existing = chunkRecordRepository.findByTaskIdAndChunkIndex(taskId, index).orElse(null);
        if (existing != null && Files.isRegularFile(target) && sizeOf(target) == expectedSize) {
            return currentProgress(task);
        }

        try {
            Files.createDirectories(target.getParent());
            Path temp = target.resolveSibling(index + ".part.tmp-" + UUID.randomUUID());
            MessageDigest digest = declaredSha256 != null && !declaredSha256.isBlank()
                    ? MessageDigest.getInstance("SHA-256") : null;
            try (InputStream in = file.getInputStream();
                 OutputStream out = Files.newOutputStream(temp)) {
                if (digest != null) {
                    try (DigestOutputStream digestOut = new DigestOutputStream(out, digest)) {
                        in.transferTo(digestOut);
                    }
                } else {
                    in.transferTo(out);
                }
            }
            if (digest != null) {
                String actual = HexFormat.of().formatHex(digest.digest());
                if (!actual.equalsIgnoreCase(declaredSha256.trim())) {
                    Files.deleteIfExists(temp);
                    throw ApiException.badRequest("分片 " + index + " 校验失败");
                }
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "保存分片失败: " + ex.getMessage());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }

        chunkRecordRepository.insertIgnore(taskId, index, expectedSize);

        if (task.getUploadStatus() == UploadStatus.NOT_STARTED) {
            task.setUploadStatus(UploadStatus.UPLOADING);
            taskRepository.save(task);
        }
        return currentProgress(task);
    }

    /**
     * 合片完成：合并 → SHA-256 → Tika 类型 → 病毒扫描 → DLP → 加密落盘。
     *
     * 处置拦截（高危类型/病毒/DLP）需要把 uploadStatus、扫描结论、事件与审计持久化后再返回 400，
     * 因此业务主体在 TransactionTemplate 内提交，异常在任何写入之后抛出，不会被回滚。
     */
    public CompleteUploadResponse complete(Long taskId) {
        CompleteOutcome outcome = transactionTemplate.execute(status -> attemptComplete(taskId));
        if (outcome == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "合并上传失败，请重试");
        }
        if (outcome.blockMessage() != null) {
            throw ApiException.badRequest(outcome.blockMessage());
        }
        return outcome.response();
    }

    private record CompleteOutcome(CompleteUploadResponse response, String blockMessage) {

        static CompleteOutcome completed(CompleteUploadResponse response) {
            return new CompleteOutcome(response, null);
        }

        static CompleteOutcome blocked(String message) {
            return new CompleteOutcome(null, message);
        }
    }

    private CompleteOutcome attemptComplete(Long taskId) {
        TransferTask task = requireEditable(taskId);
        if (task.getUploadStatus() == UploadStatus.COMPLETED) {
            return CompleteOutcome.completed(new CompleteUploadResponse(task.getFileSha256(), task.getFileSize()));
        }
        List<Integer> uploaded = reconcile(task);
        if (uploaded.size() != task.getTotalChunks()) {
            throw ApiException.badRequest("还有 " + (task.getTotalChunks() - uploaded.size())
                    + " 个分片未上传，请继续上传后再提交合并");
        }

        String actualSha = storageService.mergeChunks(task);
        if (!actualSha.equalsIgnoreCase(task.getFileSha256())) {
            storageService.deletePayload(taskId);
            throw ApiException.badRequest("文件 SHA-256 校验失败，期望 " + task.getFileSha256() + "，实际 " + actualSha);
        }

        String detectedMime = fileTypeGuard.detect(storageService.payloadPath(taskId));
        if (fileTypeGuard.isDangerous(detectedMime)) {
            cleanupQuarantine(task);
            task.setDetectedMimeType(null);
            taskRepository.save(task);
            auditService.record("文件类型拦截", "TASK", task.getId(),
                    task.getTaskNo() + " 检测到高危类型 " + detectedMime + "，文件已清理");
            taskEventService.recordCurrent(task, "TYPE_BLOCKED",
                    "检测到高危类型 " + detectedMime + "，文件已清理");
            return CompleteOutcome.blocked("检测到高危文件类型（" + detectedMime + "），已拦截并清理，请更换文件");
        }

        Path payload = storageService.payloadPath(taskId);

        // 1) 病毒扫描（明文、加密前）；默认关闭 → SKIPPED，不阻断。
        VirusScanner.ScanResult virus = virusScanner.scan(payload);
        Instant scannedAt = Instant.now();
        task.setVirusScanStatus(virus.status());
        task.setVirusScanDetail(truncate(virus.detail(), MAX_VIRUS_DETAIL));
        task.setVirusScannedAt(scannedAt);
        if (scanPolicy.virusBlocking(virus)) {
            cleanupQuarantine(task);
            task.setDetectedMimeType(detectedMime);
            taskRepository.save(task);
            String detail = truncate(virus.detail(), 200);
            auditService.record("病毒拦截", "TASK", task.getId(),
                    task.getTaskNo() + " 病毒扫描命中（" + detail + "），文件已清理，处置 BLOCK");
            taskEventService.recordCurrent(task, "VIRUS_BLOCKED",
                    "病毒扫描命中：" + detail + "，已按 app.scan.action=BLOCK 清理文件");
            return CompleteOutcome.blocked("文件病毒扫描命中（" + detail + "），已拦截并清理，请更换文件或联系管理员");
        }

        // 2) DLP 敏感内容检测（同一明文 payload）；命中 BLOCK 规则才阻断。
        DlpScanResult dlp = dlpService.scan(payload, detectedMime);
        task.setDlpStatus(dlp.status());
        task.setDlpDetail(truncate(dlp.detail(), MAX_DLP_DETAIL));
        task.setDlpScannedAt(scannedAt);
        if (scanPolicy.dlpBlocking(dlp)) {
            cleanupQuarantine(task);
            task.setDetectedMimeType(detectedMime);
            taskRepository.save(task);
            String summary = truncate(dlp.summary(), 300);
            auditService.record("DLP 拦截", "TASK", task.getId(),
                    task.getTaskNo() + " DLP 命中（" + summary + "），文件已清理");
            taskEventService.recordCurrent(task, "DLP_BLOCKED",
                    "DLP 命中：" + summary + "，已按规则动作 BLOCK 清理文件");
            return CompleteOutcome.blocked("文件命中 DLP 敏感规则（" + summary + "），已拦截并清理，请脱敏后重新上传");
        }

        // 3) 加密落盘（扫描全部在加密前完成）。
        boolean encrypted = cryptoService.enabled();
        if (encrypted) {
            Path encTarget = storageService.encryptedPayloadPath(taskId);
            CryptoService.EncryptedFile info = cryptoService.encryptFile(payload, encTarget);
            try {
                Files.deleteIfExists(payload);
            } catch (IOException ex) {
                cleanupQuarantine(task);
                taskRepository.save(task);
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "清理明文文件失败，请重试上传");
            }
            task.setQuarantinePath(encTarget.toString());
            task.setEncrypted(true);
            task.setEncryptionIv(info.ivBase64());
            task.setWrappedKey(info.wrappedKeyBase64());
            task.setKeyVersion(info.keyVersion());
        } else {
            task.setQuarantinePath(payload.toString());
            clearEncryption(task);
        }
        task.setUploadStatus(UploadStatus.COMPLETED);
        task.setDetectedMimeType(detectedMime);
        taskRepository.save(task);

        chunkRecordRepository.deleteByTaskId(taskId);
        storageService.deleteChunks(taskId);
        String scanText = " 病毒扫描=" + virus.status() + " DLP=" + dlp.status();
        auditService.record("上传完成", "TASK", task.getId(),
                task.getTaskNo() + " " + task.getFileName() + " SHA-256=" + actualSha + " 类型=" + detectedMime
                        + scanText + (encrypted ? " 已加密存储（AES-256-GCM）" : ""));
        taskEventService.recordCurrent(task, "UPLOAD_COMPLETED",
                "SHA-256 校验通过，真实类型 " + detectedMime + "，病毒扫描 " + virus.status()
                        + "，DLP " + dlp.status() + (encrypted ? "，已加密存储" : ""));
        return CompleteOutcome.completed(new CompleteUploadResponse(actualSha, task.getFileSize()));
    }

    /** 拦截后清理：分片记录、隔离区（含明文/密文）与加密元数据，任务回到未上传状态。 */
    private void cleanupQuarantine(TransferTask task) {
        chunkRecordRepository.deleteByTaskId(task.getId());
        storageService.deleteQuarantine(task.getId());
        task.setUploadStatus(UploadStatus.NOT_STARTED);
        task.setQuarantinePath(null);
        clearEncryption(task);
    }

    /** 清除加密元数据（切回明文/拦截/重新上传时调用），确保不会把旧密钥带到新文件。 */
    private void clearEncryption(TransferTask task) {
        task.setEncrypted(false);
        task.setEncryptionIv(null);
        task.setWrappedKey(null);
        task.setKeyVersion(1);
    }

    private TransferTask requireEditable(Long taskId) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = taskService.requireTask(taskId);
        if (!task.getSender().getId().equals(current.getId())) {
            throw ApiException.forbidden("只有发送人可以上传文件");
        }
        if (task.getStatus() != TaskStatus.DRAFT && task.getStatus() != TaskStatus.REJECTED) {
            throw ApiException.badRequest("当前任务状态不允许上传");
        }
        return task;
    }

    private List<Integer> reconcile(TransferTask task) {
        List<ChunkRecord> records = chunkRecordRepository.findByTaskIdOrderByChunkIndexAsc(task.getId());
        for (ChunkRecord record : records) {
            Path path = storageService.chunkPath(task.getId(), record.getChunkIndex());
            boolean valid = Files.isRegularFile(path) && sizeOf(path) == record.getSize();
            if (!valid) {
                chunkRecordRepository.delete(record);
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            }
        }
        List<Integer> indexes = chunkRecordRepository.findChunkIndexes(task.getId());
        if (indexes.isEmpty() && task.getUploadStatus() == UploadStatus.UPLOADING) {
            task.setUploadStatus(UploadStatus.NOT_STARTED);
            taskRepository.save(task);
        }
        return indexes;
    }

    private ChunkUploadResponse currentProgress(TransferTask task) {
        int count = (int) chunkRecordRepository.countByTaskId(task.getId());
        long bytes = chunkRecordRepository.sumSizeByTaskId(task.getId());
        return new ChunkUploadResponse(count, task.getTotalChunks(), bytes);
    }

    private long sizeOf(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, Math.max(0, max - 1)) + "…";
    }
}