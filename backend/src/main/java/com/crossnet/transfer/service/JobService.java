package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.SysJobDto;
import com.crossnet.transfer.dto.SysJobLogDto;
import com.crossnet.transfer.dto.UpdateJobRequest;
import com.crossnet.transfer.entity.SysJob;
import com.crossnet.transfer.entity.SysJobLog;
import com.crossnet.transfer.repository.SysJobLogRepository;
import com.crossnet.transfer.repository.SysJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时任务管理：注册表驱动执行、运行日志、启停与间隔调整、立即执行。
 *
 * 事务边界说明：execute() 本身不开启事务，处理器（如 scanOverdue/retryDue）在各自 bean 的
 * 事务中运行；执行结束后再分别持久化日志与任务状态。这样处理器内部异常回滚不会污染
 * 日志写入，单个任务失败也不影响其它任务。
 */
@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final SysJobRepository jobRepository;
    private final SysJobLogRepository logRepository;
    private final AuditService auditService;
    private final Map<String, JobHandler> handlers = new LinkedHashMap<>();

    public JobService(SysJobRepository jobRepository,
                      SysJobLogRepository logRepository,
                      AuditService auditService,
                      List<JobHandler> jobHandlers) {
        this.jobRepository = jobRepository;
        this.logRepository = logRepository;
        this.auditService = auditService;
        for (JobHandler handler : jobHandlers) {
            handlers.put(handler.code(), handler);
        }
    }

    @Transactional(readOnly = true)
    public List<SysJobDto> list() {
        return jobRepository.findAllByOrderByIdAsc().stream().map(SysJobDto::from).toList();
    }

    @Transactional
    public SysJobDto update(Long id, UpdateJobRequest request) {
        SysJob job = require(id);
        if (request.enabled() != null) {
            job.setEnabled(request.enabled());
        }
        if (request.intervalMs() != null) {
            job.setIntervalMs(request.intervalMs());
        }
        jobRepository.save(job);
        auditService.record("修改定时任务", "SYS_JOB", job.getId(),
                "更新任务 " + job.getCode() + "，间隔 " + job.getIntervalMs() + "ms，启用：" + job.isEnabled());
        return SysJobDto.from(job);
    }

    /** 管理端立即执行，triggerType=MANUAL。 */
    public SysJobLogDto runNow(Long id) {
        SysJob job = require(id);
        SysJobLog entry = execute(job, SysJobLog.TRIGGER_MANUAL);
        auditService.record("手动执行定时任务", "SYS_JOB", job.getId(),
                "手动执行 " + job.getCode() + "：" + entry.getStatus());
        return SysJobLogDto.from(entry);
    }

    /** 调度器入口：执行所有 enabled 且到期的任务。 */
    public void runDueJobs() {
        Instant now = Instant.now();
        for (SysJob job : jobRepository.findAll()) {
            if (!job.isEnabled()) {
                continue;
            }
            if (job.getLastRunAt() != null
                    && now.isBefore(job.getLastRunAt().plusMillis(job.getIntervalMs()))) {
                continue;
            }
            execute(job, SysJobLog.TRIGGER_SCHEDULED);
        }
    }

    /**
     * 执行单个任务并记录日志。处理器异常被捕获记为 FAILED，不向上抛出，以免中断其它任务。
     */
    public SysJobLog execute(SysJob job, String triggerType) {
        Instant startedAt = Instant.now();
        String status;
        String message = null;
        JobHandler handler = handlers.get(job.getCode());
        try {
            if (handler == null) {
                throw new IllegalStateException("未注册的任务处理器：" + job.getCode());
            }
            handler.run();
            status = SysJobLog.STATUS_SUCCESS;
        } catch (Exception ex) {
            status = SysJobLog.STATUS_FAILED;
            message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            if (message.length() > 1000) {
                message = message.substring(0, 1000);
            }
            log.warn("Job {} failed: {}", job.getCode(), message);
        }
        Instant finishedAt = Instant.now();

        SysJobLog entry = new SysJobLog();
        entry.setJobCode(job.getCode());
        entry.setStartedAt(startedAt);
        entry.setFinishedAt(finishedAt);
        entry.setStatus(status);
        entry.setTriggerType(triggerType);
        entry.setMessage(message);
        logRepository.save(entry);

        job.setLastRunAt(finishedAt);
        job.setLastStatus(status);
        jobRepository.save(job);
        return entry;
    }

    @Transactional(readOnly = true)
    public PageResult<SysJobLogDto> logs(String code, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Page<SysJobLog> result = logRepository.findByJobCodeOrderByStartedAtDescIdDesc(code,
                PageRequest.of(safePage - 1, safeSize));
        return new PageResult<>(result.getContent().stream().map(SysJobLogDto::from).toList(),
                result.getTotalElements(), safePage, safeSize);
    }

    private SysJob require(Long id) {
        return jobRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("定时任务不存在"));
    }
}