package com.crossnet.transfer.dto;

import java.time.LocalDate;
import java.util.List;

public record StatsOverviewDto(
        int days,
        long totalTasks,
        long totalBytes,
        long pendingApproval,
        long transferred,
        long received,
        long rejected,
        long cancelled,
        List<DailyPoint> daily,
        List<StatusCount> statusCounts,
        List<DirectionStat> directions,
        List<FileTypeStat> fileTypes,
        List<UserStat> topSenders,
        List<UserStat> topReceivers) {

    public record DailyPoint(LocalDate date, long created, long transferred, long received, long bytes) {
    }

    public record StatusCount(String status, long count) {
    }

    public record DirectionStat(String direction, long count, long bytes) {
    }

    public record FileTypeStat(String type, long count, long bytes) {
    }

    public record UserStat(String name, long count, long bytes) {
    }
}