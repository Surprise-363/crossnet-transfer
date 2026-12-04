package com.crossnet.transfer.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@SuppressWarnings("unchecked")
class NotificationServiceTest {

    private MailService mailService;
    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        mailService = mock(MailService.class);
        notificationService = new NotificationService(mailService);
    }

    @Test
    void approvedNotificationUsesTemplateAndTaskId() {
        notificationService.notifyApproved(9L, "XF9", "季度报表", "alice", "alice@test.com",
                "bob", "bob@test.com", "同意");

        ArgumentCaptor<Map<String, String>> vars = ArgumentCaptor.forClass(Map.class);
        verify(mailService).send(eq("APPROVED"), vars.capture(),
                eq(List.of("alice@test.com", "bob@test.com")), eq(9L));
        assertEquals("XF9", vars.getValue().get("taskNo"));
        assertEquals("bob", vars.getValue().get("receiverName"));
        assertEquals("同意", vars.getValue().get("comment"));
    }

    @Test
    void submittedNotificationTargetsApprovers() {
        notificationService.notifySubmitted(3L, "XF3", "资料", "alice",
                List.of("approver@test.com"));
        verify(mailService).send(eq("SUBMITTED"), anyMap(), eq(List.of("approver@test.com")), eq(3L));
    }

    @Test
    void delegatedNotificationTargetsNewApprover() {
        notificationService.notifyDelegated(4L, "XF4", "资料", "审批员B", "b@test.com", "审批员A", "请复核");
        verify(mailService).send(eq("DELEGATED"), anyMap(), eq(List.of("b@test.com")), eq(4L));
    }

    @Test
    void overdueNotificationUsesReminderTemplate() {
        notificationService.notifyOverdue(5L, "XF5", "资料", "待认领",
                List.of("a@test.com", "b@test.com"), java.time.Instant.now());
        verify(mailService).send(eq("OVERDUE"), anyMap(),
                eq(List.of("a@test.com", "b@test.com")), eq(5L));
    }

    @Test
    void blankEmailsAreFilteredByMailService() {
        notificationService.notifyRejected(6L, "XF6", "资料", "alice", null, "原因");
        verify(mailService).send(eq("REJECTED"), anyMap(), anyList(), eq(6L));
    }
}