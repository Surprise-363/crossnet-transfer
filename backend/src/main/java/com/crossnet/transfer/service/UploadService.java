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
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class UploadService {

    private final TransferTaskRepository taskRepository;
    private final ChunkRecordRepository chunkRecordRepository;
    private final StorageService storageService;
    private final TaskService taskService;
    private final AuditService auditService;
    private final FileTypeGuard fileTypeGuard;
    private final TaskEventService taskEventService;
    private final CryptoService cryptoService;

    public UploadService(TransferTaskRepository taskRepository,
                         ChunkRecordRepository chunkRecordRepository,
                         StorageService storageService,
                         TaskService taskService,
                         AuditService auditService,
                         FileTypeGuard fileTypeGuard,
                         TaskEventService taskEventService,
                         CryptoService cryptoService) {
        this.taskRepository = taskRepository;
        this.chunkRecordRepository = chunkRecordRepository;
        this.storageService = storageService;
        this.taskService = taskService;
        this.auditService = auditService;
        this.fileTypeGuard = fileTypeGuard;
        this.taskEventService = taskEventService;
        this.cryptoService = cryptoService;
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

    @Transactional
    public CompleteUploadResponse complete(Long taskId) {
        TransferTask task = requireEditable(taskId);
        if (task.getUploadStatus() == UploadStatus.COMPLETED) {
            return new CompleteUploadResponse(task.getFileSha256(), task.getFileSize());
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
            chunkRecordRepository.deleteByTaskId(taskId);
            storageService.deleteQuarantine(taskId);
            task.setUploadStatus(UploadStatus.NOT_STARTED);
            task.setQuarantinePath(null);
            task.setDetectedMimeType(null);
            clearEncryption(task);
            taskRepository.save(task);
            auditService.record("文件类型拦截", "TASK", task.getId(),
                    task.getTaskNo() + " 检测到高危类型 " + detectedMime + "，文件已清理");
            taskEventService.recordCurrent(task, "TYPE_BLOCKED",
                    "检测到高危类型 " + detectedMime + "，文件已清理");
            throw ApiException.badRequest("检测到高危文件类型（" + detectedMime + "），已拦截并清理，请更换文件");
        }

        Path payload = storageService.payloadPath(taskId);
        boolean encrypted = cryptoService.enabled();
        if (encrypted) {
            // 明文校验通过后立即加密：密文写 payload.enc，随后删除明文 payload。
            Path encTarget = storageService.encryptedPayloadPath(taskId);
            CryptoService.EncryptedFile info = cryptoService.encryptFile(payload, encTarget);
            try {
                Files.deleteIfExists(payload);
            } catch (IOException ex) {
                storageService.deleteQuarantine(taskId);
                clearEncryption(task);
                task.setUploadStatus(UploadStatus.NOT_STARTED);
                task.setQuarantinePath(null);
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
        auditService.record("上传完成", "TASK", task.getId(),
                task.getTaskNo() + " " + task.getFileName() + " SHA-256=" + actualSha + " 类型=" + detectedMime
                        + (encrypted ? " 已加密存储（AES-256-GCM）" : ""));
        taskEventService.recordCurrent(task, "UPLOAD_COMPLETED",
                "SHA-256 校验通过，真实类型 " + detectedMime + (encrypted ? "，已加密存储" : ""));
        return new CompleteUploadResponse(actualSha, task.getFileSize());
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
}