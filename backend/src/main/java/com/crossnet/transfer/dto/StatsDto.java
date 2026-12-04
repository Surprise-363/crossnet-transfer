package com.crossnet.transfer.dto;

public record StatsDto(
        long sentTotal,
        long inboxTotal,
        long pendingApproval) {
}