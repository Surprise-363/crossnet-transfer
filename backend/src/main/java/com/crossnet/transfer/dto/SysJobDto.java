package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.SysJob;

import java.time.Instant;

public record SysJobDto(
        Long id,
        String code,
        String name,
        String description,
        long intervalMs,
        boolean enabled,
        Instant lastRunAt,
        String lastStatus) {

    public static SysJobDto from(SysJob job) {
        return new SysJobDto(job.getId(), job.getCode(), job.getName(), job.getDescription(),
                job.getIntervalMs(), job.isEnabled(), job.getLastRunAt(), job.getLastStatus());
    }
}