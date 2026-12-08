package com.crossnet.transfer.dto;

/**
 * 已登录用户可选的密级（新建任务/批量时使用）。
 */
public record SecurityLevelOptionDto(
        String code,
        String name,
        int sortOrder,
        int retentionDays) {
}