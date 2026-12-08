package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.repository.TransferTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * 留存清理：把已过有效期（到期时间由密级留存天数或显式有效期决定）的已摆渡/已接收任务
 * 的接收区文件物理删除，并标记 purgedAt。
 *
 * B1a 仅做普通删除：secureDelete 标志已落库但不改变删除方式，待 B1b 加密存储后升级为安全擦除。
 * 单个任务失败只记录日志，不中断其余任务。
 */
@Service
public class RetentionCleanupService {

    private static final Logger log = LoggerFactory.getLogger(RetentionCleanupService.class);

    public static final String EVENT_PURGED = "RETENTION_PURGED";
    public static final String AUDIT_ACTION = "留存清理";

    private static final List<TaskStatus> PURGEABLE_STATUSES =
            List.of(TaskStatus.TRANSFERRED, TaskStatus.RECEIVED);

    private final TransferTaskRepository taskRepository;
    private final StorageService storageService;
    private final TaskEventService taskEventService;
    private final AuditService auditService;

    public RetentionCleanupService(TransferTaskRepository taskRepository,
                                   StorageService storageService,
                                   TaskEventService taskEventService,
                                   AuditService auditService) {
        this.taskRepository = taskRepository;
        this.storageService = storageService;
        this.taskEventService = taskEventService;
        this.auditService = auditService;
    }

    /** 一次扫描结果：候选数、成功清理数、失败数。 */
    public record CleanupResult(int scanned, int purged, int failed) {
    }

    /**
     * 扫描并清理到期任务。不加整体事务：每个任务独立事务，避免单个失败污染其它任务。
     */
    public CleanupResult purgeDue() {
        List<Long> candidates = taskRepository.findRetentionCandidates(PURGEABLE_STATUSES, Instant.now())
                .stream()
                .map(TransferTask::getId)
                .toList();
        int purged = 0;
        int failed = 0;
        for (Long taskId : candidates) {
            try {
                if (purgeOne(taskId)) {
                    purged++;
                }
            } catch (RuntimeException ex) {
                failed++;
                log.warn("留存清理任务 {} 失败: {}", taskId, ex.getMessage());
            }
        }
        log.info("留存清理完成：候选 {}，清理 {}，失败 {}", candidates.size(), purged, failed);
        return new CleanupResult(candidates.size(), purged, failed);
    }

    /**
     * 清理单个任务（独立事务）：删除 released 文件、清空 releasedPath、置 purgedAt，写事件与审计。
     * 返回 true 表示本次确实完成清理。
     */
    @Transactional
    public boolean purgeOne(Long taskId) {
        TransferTask task = taskRepository.findById(taskId).orElse(null);
        if (task == null || task.getPurgedAt() != null) {
            return false;
        }
        if (task.getStatus() != TaskStatus.TRANSFERRED && task.getStatus() != TaskStatus.RECEIVED) {
            return false;
        }
        if (task.getExpireAt() == null || task.getExpireAt().isAfter(Instant.now())) {
            return false;
        }
        storageService.deleteReleased(taskId);
        task.setReleasedPath(null);
        task.setPurgedAt(Instant.now());
        taskRepository.save(task);
        taskEventService.record(task, EVENT_PURGED, "system",
                "有效期届满，已按留存策略清理接收区文件（普通删除）");
        auditService.recordAnonymous("system", AUDIT_ACTION,
                "清理任务 " + task.getTaskNo() + "「" + task.getFileName() + "」，密级 "
                        + task.getSecurityLevelCode() + "，到期时间 " + task.getExpireAt());
        return true;
    }
}