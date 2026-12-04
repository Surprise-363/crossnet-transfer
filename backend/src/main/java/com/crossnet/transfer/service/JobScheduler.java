package com.crossnet.transfer.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时任务调度器：周期扫描到期任务并交由 JobService 执行。
 * 间隔与初始延迟可配置（默认 30s），测试环境调大以避免自动触发干扰断言。
 */
@Component
public class JobScheduler {

    private final JobService jobService;

    public JobScheduler(JobService jobService) {
        this.jobService = jobService;
    }

    @Scheduled(fixedDelayString = "${app.jobs.scan-interval-ms:30000}",
            initialDelayString = "${app.jobs.initial-delay-ms:30000}")
    public void dispatchDueJobs() {
        jobService.runDueJobs();
    }
}