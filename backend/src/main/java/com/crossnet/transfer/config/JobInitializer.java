package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.SysJob;
import com.crossnet.transfer.repository.SysJobRepository;
import com.crossnet.transfer.service.ApprovalTimeoutJobHandler;
import com.crossnet.transfer.service.ConfigService;
import com.crossnet.transfer.service.MailRetryJobHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 幂等种子内置定时任务：approval-timeout 与 mail-retry，默认启用。
 * 间隔取运行时配置（app.approval.scan-interval-ms / app.notify.retry.interval-ms）。
 */
@Component
@Order(25)
public class JobInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(JobInitializer.class);

    private final SysJobRepository jobRepository;
    private final ConfigService configService;

    public JobInitializer(SysJobRepository jobRepository, ConfigService configService) {
        this.jobRepository = jobRepository;
        this.configService = configService;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seed(ApprovalTimeoutJobHandler.CODE, "审批超时扫描", "扫描超时待审批任务并发送提醒",
                configService.getInt(ConfigService.APPROVAL_SCAN_INTERVAL_MS));
        seed(MailRetryJobHandler.CODE, "邮件失败重发", "自动重发发送失败且到期的邮件",
                configService.getInt(ConfigService.NOTIFY_RETRY_INTERVAL_MS));
    }

    private void seed(String code, String name, String description, long intervalMs) {
        if (jobRepository.existsByCode(code)) {
            return;
        }
        SysJob job = new SysJob();
        job.setCode(code);
        job.setName(name);
        job.setDescription(description);
        job.setIntervalMs(intervalMs > 0 ? intervalMs : 60000);
        job.setEnabled(true);
        jobRepository.save(job);
        log.info("已初始化定时任务 {}（间隔 {}ms）", code, job.getIntervalMs());
    }
}