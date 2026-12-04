package com.crossnet.transfer.dto;

import java.time.Instant;

public record SystemInfoDto(
        String appName,
        String version,
        Instant startTime,
        long uptimeSeconds,
        String javaVersion,
        long heapUsed,
        long heapMax,
        String os,
        String dbProduct,
        String dbVersion,
        String storageRoot,
        long userCount,
        long taskCount,
        long templateCount,
        boolean mailEnabled,
        long configOverrideCount) {
}