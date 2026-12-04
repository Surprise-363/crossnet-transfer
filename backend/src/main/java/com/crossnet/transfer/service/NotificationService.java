package com.crossnet.transfer.service;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class NotificationService {

    private final MailService mailService;

    public NotificationService(MailService mailService) {
        this.mailService = mailService;
    }

    @Async("notificationExecutor")
    public void notifySubmitted(Long taskId, String taskNo, String title, String senderName,
                                List<String> approverEmails) {
        Map<String, String> vars = new HashMap<>();
        vars.put("taskNo", taskNo);
        vars.put("title", title);
        vars.put("senderName", senderName);
        mailService.send("SUBMITTED", vars, approverEmails, taskId);
    }

    @Async("notificationExecutor")
    public void notifyApproved(Long taskId, String taskNo, String title, String senderName, String senderEmail,
                               String receiverName, String receiverEmail, String comment) {
        Map<String, String> vars = new HashMap<>();
        vars.put("taskNo", taskNo);
        vars.put("title", title);
        vars.put("senderName", senderName);
        vars.put("receiverName", receiverName);
        vars.put("comment", blankToEmpty(comment));
        mailService.send("APPROVED", vars, List.of(blankToEmpty(senderEmail), blankToEmpty(receiverEmail)), taskId);
    }

    @Async("notificationExecutor")
    public void notifyRejected(Long taskId, String taskNo, String title, String senderName,
                               String senderEmail, String comment) {
        Map<String, String> vars = new HashMap<>();
        vars.put("taskNo", taskNo);
        vars.put("title", title);
        vars.put("senderName", senderName);
        vars.put("comment", blankToEmpty(comment));
        mailService.send("REJECTED", vars, List.of(blankToEmpty(senderEmail)), taskId);
    }

    @Async("notificationExecutor")
    public void notifyReceived(Long taskId, String taskNo, String title, String senderName,
                               String senderEmail, String receiverName) {
        Map<String, String> vars = new HashMap<>();
        vars.put("taskNo", taskNo);
        vars.put("title", title);
        vars.put("senderName", senderName);
        vars.put("receiverName", receiverName);
        mailService.send("RECEIVED", vars, List.of(blankToEmpty(senderEmail)), taskId);
    }

    @Async("notificationExecutor")
    public void notifyDelegated(Long taskId, String taskNo, String title, String approverName,
                                String approverEmail, String fromName, String comment) {
        Map<String, String> vars = new HashMap<>();
        vars.put("taskNo", taskNo);
        vars.put("title", title);
        vars.put("approverName", approverName);
        vars.put("fromName", fromName);
        vars.put("comment", comment == null || comment.isBlank() ? "" : "\n转审说明：" + comment);
        mailService.send("DELEGATED", vars, List.of(blankToEmpty(approverEmail)), taskId);
    }

    @Async("notificationExecutor")
    public void notifyOverdue(Long taskId, String taskNo, String title, String approverName,
                              List<String> emails, Instant deadline) {
        Map<String, String> vars = new HashMap<>();
        vars.put("taskNo", taskNo);
        vars.put("title", title);
        vars.put("approverName", approverName);
        vars.put("deadline", deadline == null ? "-" : deadline.toString());
        mailService.send("OVERDUE", vars, emails, taskId);
    }

    private String blankToEmpty(String value) {
        return value == null ? "" : value;
    }
}