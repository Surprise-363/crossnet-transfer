package com.crossnet.transfer.service;

import com.crossnet.transfer.dto.SystemInfoDto;
import com.crossnet.transfer.repository.MailTemplateRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.management.RuntimeMXBean;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Instant;

@Service
public class SystemInfoService {

    private static final Logger log = LoggerFactory.getLogger(SystemInfoService.class);

    private final DataSource dataSource;
    private final UserRepository userRepository;
    private final TransferTaskRepository taskRepository;
    private final MailTemplateRepository templateRepository;
    private final ConfigService configService;
    private final StorageService storageService;
    private final ObjectProvider<BuildProperties> buildProperties;

    @Value("${spring.application.name:crossnet-transfer}")
    private String appName;

    public SystemInfoService(DataSource dataSource,
                             UserRepository userRepository,
                             TransferTaskRepository taskRepository,
                             MailTemplateRepository templateRepository,
                             ConfigService configService,
                             StorageService storageService,
                             ObjectProvider<BuildProperties> buildProperties) {
        this.dataSource = dataSource;
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
        this.templateRepository = templateRepository;
        this.configService = configService;
        this.storageService = storageService;
        this.buildProperties = buildProperties;
    }

    public SystemInfoDto collect() {
        RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
        Instant startTime = Instant.ofEpochMilli(runtime.getStartTime());
        long uptimeSeconds = runtime.getUptime() / 1000;
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long heapMax = heap.getMax() >= 0 ? heap.getMax() : heap.getCommitted();

        String dbProduct = "unknown";
        String dbVersion = "";
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            dbProduct = metadata.getDatabaseProductName();
            dbVersion = metadata.getDatabaseProductVersion();
        } catch (SQLException ex) {
            log.warn("读取数据库元数据失败: {}", ex.getMessage());
        }

        BuildProperties build = buildProperties.getIfAvailable();
        String version = build != null ? build.getVersion() : "dev";
        String os = System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")";

        return new SystemInfoDto(
                appName,
                version,
                startTime,
                uptimeSeconds,
                System.getProperty("java.version"),
                heap.getUsed(),
                heapMax,
                os,
                dbProduct,
                dbVersion,
                storageService.root().toString(),
                userRepository.count(),
                taskRepository.count(),
                templateRepository.count(),
                configService.getBoolean(ConfigService.NOTIFY_ENABLED),
                configService.overrideCount());
    }
}