package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.SysJob;
import com.crossnet.transfer.entity.SysJobLog;
import com.crossnet.transfer.repository.SysJobLogRepository;
import com.crossnet.transfer.repository.SysJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobServiceTest {

    private SysJobRepository jobRepository;
    private SysJobLogRepository logRepository;
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        jobRepository = mock(SysJobRepository.class);
        logRepository = mock(SysJobLogRepository.class);
        auditService = mock(AuditService.class);
    }

    @Test
    void successRunRecordsSuccessLogAndUpdatesJob() {
        JobHandler handler = mock(JobHandler.class);
        when(handler.code()).thenReturn("ok");
        JobService service = new JobService(jobRepository, logRepository, auditService, List.of(handler));
        SysJob job = job("ok");

        SysJobLog entry = service.execute(job, SysJobLog.TRIGGER_SCHEDULED);

        assertEquals("SUCCESS", entry.getStatus());
        assertEquals("SCHEDULED", entry.getTriggerType());
        assertNotNull(entry.getFinishedAt());
        assertEquals("SUCCESS", job.getLastStatus());
        assertNotNull(job.getLastRunAt());
        verify(logRepository).save(any(SysJobLog.class));
        verify(jobRepository).save(job);
    }

    @Test
    void handlerExceptionIsCaughtAndRecordedFailed() {
        JobHandler handler = mock(JobHandler.class);
        when(handler.code()).thenReturn("boom");
        doThrow(new RuntimeException("kaboom")).when(handler).run();
        JobService service = new JobService(jobRepository, logRepository, auditService, List.of(handler));
        SysJob job = job("boom");

        SysJobLog entry = service.execute(job, SysJobLog.TRIGGER_MANUAL);

        assertEquals("FAILED", entry.getStatus());
        assertEquals("kaboom", entry.getMessage());
        assertEquals("FAILED", job.getLastStatus());
        verify(logRepository).save(any(SysJobLog.class));
    }

    @Test
    void unknownHandlerRecordsFailed() {
        JobService service = new JobService(jobRepository, logRepository, auditService, List.of());
        SysJob job = job("ghost");

        SysJobLog entry = service.execute(job, SysJobLog.TRIGGER_MANUAL);

        assertEquals("FAILED", entry.getStatus());
        assertTrue(entry.getMessage().contains("未注册"));
    }

    private SysJob job(String code) {
        SysJob job = new SysJob();
        job.setId(1L);
        job.setCode(code);
        job.setName(code);
        job.setIntervalMs(60000);
        job.setEnabled(true);
        return job;
    }
}