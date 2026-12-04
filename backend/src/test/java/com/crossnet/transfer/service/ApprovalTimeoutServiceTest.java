package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApprovalTimeoutServiceTest {

    private TransferTaskRepository taskRepository;
    private UserRepository userRepository;
    private NotificationService notificationService;
    private TaskEventService taskEventService;
    private ApprovalTimeoutService service;

    @BeforeEach
    void setUp() {
        taskRepository = mock(TransferTaskRepository.class);
        userRepository = mock(UserRepository.class);
        notificationService = mock(NotificationService.class);
        taskEventService = mock(TaskEventService.class);
        AuditService auditService = mock(AuditService.class);
        service = new ApprovalTimeoutService(taskRepository, userRepository,
                notificationService, taskEventService, auditService);
        ReflectionTestUtils.setField(service, "reminderIntervalHours", 24);
    }

    @Test
    void remindsAssignedApproverForOverdueTask() {
        User approver = new User();
        approver.setDisplayName("审批员A");
        approver.setEmail("a@test.com");
        TransferTask task = new TransferTask();
        task.setId(1L);
        task.setTaskNo("XF1");
        task.setTitle("报表");
        task.setStatus(TaskStatus.PENDING_APPROVAL);
        task.setApprovalDueAt(Instant.now().minus(1, ChronoUnit.HOURS));
        task.setAssignedApprover(approver);
        when(taskRepository.findOverduePending(any())).thenReturn(List.of(task));

        service.scanOverdue();

        verify(notificationService).notifyOverdue(eq(1L), eq("XF1"), eq("报表"),
                eq("审批员A"), eq(List.of("a@test.com")), any());
        verify(taskRepository).save(task);
        verify(taskEventService).record(eq(task), eq("REMINDER"), eq("system"), anyString());
    }

    @Test
    void skipsWhenReminderSentRecently() {
        User approver = new User();
        approver.setDisplayName("审批员A");
        approver.setEmail("a@test.com");
        TransferTask task = new TransferTask();
        task.setId(1L);
        task.setTaskNo("XF1");
        task.setTitle("报表");
        task.setStatus(TaskStatus.PENDING_APPROVAL);
        task.setApprovalDueAt(Instant.now().minus(2, ChronoUnit.HOURS));
        task.setLastReminderAt(Instant.now().minus(1, ChronoUnit.HOURS));
        task.setAssignedApprover(approver);
        when(taskRepository.findOverduePending(any())).thenReturn(List.of(task));

        service.scanOverdue();

        verify(notificationService, never()).notifyOverdue(any(), anyString(), anyString(),
                anyString(), anyList(), any());
    }
}