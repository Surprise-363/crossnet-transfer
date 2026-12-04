package com.crossnet.transfer.service;

import com.crossnet.transfer.dto.StatsOverviewDto;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

@Service
public class StatsService {

    private final TransferTaskRepository taskRepository;
    private final SysZoneRepository zoneRepository;

    public StatsService(TransferTaskRepository taskRepository, SysZoneRepository zoneRepository) {
        this.taskRepository = taskRepository;
        this.zoneRepository = zoneRepository;
    }

    @Transactional(readOnly = true)
    public StatsOverviewDto overview(int days) {
        int safeDays = Math.min(Math.max(days, 1), 90);
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(safeDays - 1L);
        Instant from = start.atStartOfDay(ZoneId.systemDefault()).toInstant();

        Map<LocalDate, long[]> daily = new TreeMap<>();
        for (LocalDate date = start; !date.isAfter(today); date = date.plusDays(1)) {
            daily.put(date, new long[4]);
        }
        mergeDaily(daily, taskRepository.dailyCreated(from), 0, true);
        mergeDaily(daily, taskRepository.dailyTransferred(from), 1, false);
        mergeDaily(daily, taskRepository.dailyReceived(from), 2, false);

        List<StatsOverviewDto.DailyPoint> dailyPoints = daily.entrySet().stream()
                .map(entry -> new StatsOverviewDto.DailyPoint(entry.getKey(),
                        entry.getValue()[0], entry.getValue()[1], entry.getValue()[2], entry.getValue()[3]))
                .toList();

        List<StatsOverviewDto.StatusCount> statusCounts = new ArrayList<>();
        for (TaskStatus status : TaskStatus.values()) {
            statusCounts.add(new StatsOverviewDto.StatusCount(status.name(), taskRepository.countByStatus(status)));
        }

        Map<String, String> zoneNames = new HashMap<>();
        for (SysZone zone : zoneRepository.findAll()) {
            zoneNames.put(zone.getCode(), zone.getName());
        }
        List<StatsOverviewDto.DirectionStat> directions = taskRepository.directionStats().stream()
                .map(row -> new StatsOverviewDto.DirectionStat(
                        zoneLabel(zoneNames, String.valueOf(row[0])) + " → " + zoneLabel(zoneNames, String.valueOf(row[1])),
                        number(row[2]), number(row[3])))
                .sorted((a, b) -> Long.compare(b.count(), a.count()))
                .toList();

        List<StatsOverviewDto.FileTypeStat> fileTypes = fileTypeStats(from);
        List<StatsOverviewDto.UserStat> topSenders = userStats(taskRepository.senderStats());
        List<StatsOverviewDto.UserStat> topReceivers = userStats(taskRepository.receiverStats());

        return new StatsOverviewDto(
                safeDays,
                taskRepository.count(),
                taskRepository.sumAllFileSize(),
                taskRepository.countByStatus(TaskStatus.PENDING_APPROVAL),
                taskRepository.countByStatus(TaskStatus.TRANSFERRED),
                taskRepository.countByStatus(TaskStatus.RECEIVED),
                taskRepository.countByStatus(TaskStatus.REJECTED),
                taskRepository.countByStatus(TaskStatus.CANCELLED),
                dailyPoints,
                statusCounts,
                directions,
                fileTypes,
                topSenders,
                topReceivers);
    }

    private void mergeDaily(Map<LocalDate, long[]> daily, List<Object[]> rows, int index, boolean withBytes) {
        for (Object[] row : rows) {
            LocalDate date = toLocalDate(row[0]);
            if (!daily.containsKey(date)) {
                continue;
            }
            long[] values = daily.get(date);
            values[index] = number(row[1]);
            if (withBytes) {
                values[3] = number(row[2]);
            }
        }
    }

    private List<StatsOverviewDto.FileTypeStat> fileTypeStats(Instant from) {
        Map<String, long[]> aggregates = new LinkedHashMap<>();
        for (Object[] row : taskRepository.fileNamesSince(from)) {
            String fileName = String.valueOf(row[0]);
            String extension = extensionOf(fileName);
            long size = number(row[1]);
            long[] values = aggregates.computeIfAbsent(extension, key -> new long[2]);
            values[0] += 1;
            values[1] += size;
        }
        return aggregates.entrySet().stream()
                .map(entry -> new StatsOverviewDto.FileTypeStat(entry.getKey(), entry.getValue()[0], entry.getValue()[1]))
                .sorted((a, b) -> Long.compare(b.bytes(), a.bytes()))
                .limit(8)
                .toList();
    }

    private List<StatsOverviewDto.UserStat> userStats(List<Object[]> rows) {
        return rows.stream()
                .map(row -> new StatsOverviewDto.UserStat(String.valueOf(row[0]), number(row[1]), number(row[2])))
                .sorted((a, b) -> {
                    int byCount = Long.compare(b.count(), a.count());
                    return byCount != 0 ? byCount : Long.compare(b.bytes(), a.bytes());
                })
                .limit(5)
                .toList();
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "未知";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "无扩展名";
        }
        String extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT).trim();
        return extension.length() > 12 ? "其他" : extension;
    }

    private static String zoneLabel(Map<String, String> zoneNames, String zone) {
        return zoneNames.getOrDefault(zone, zone);
    }

    private static long number(Object value) {
        if (value == null) {
            return 0;
        }
        return value instanceof Number number ? number.longValue() : Long.parseLong(value.toString());
    }

    private static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate();
        }
        if (value instanceof java.util.Date date) {
            return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        }
        return LocalDate.parse(value.toString());
    }
}