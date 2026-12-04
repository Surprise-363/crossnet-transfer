package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.SysJobLog;

import java.time.Instant;

public record SysJobLogDto(
        Long id,
        String jobCode,
        Instant startedAt,
        Instant finishedAt,
        String status,
        String triggerType,
        String message) {

    public static SysJobLogDto from(SysJobLog log) {
        return new SysJobLogDto(log.getId(), log.getJobCode(), log.getStartedAt(), log.getFinishedAt(),
                log.getStatus(), log.getTriggerType(), log.getMessage());
    }
}