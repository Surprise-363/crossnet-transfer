package com.crossnet.transfer.dto;

import java.util.List;

public record TaskDetailDto(
        TaskDto task,
        List<ApprovalItemDto> approvals,
        List<TaskEventDto> events,
        PermissionsDto permissions) {
}