package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.ConfigItemDto;
import com.crossnet.transfer.entity.SysConfig;
import com.crossnet.transfer.repository.SysConfigRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行时系统配置：数据库覆盖优先于环境默认值。
 * 启动时加载 sys_config 到内存缓存，set 后即时刷新，业务服务经此读取，无需重启。
 */
@Service
public class ConfigService {

    private static final Logger log = LoggerFactory.getLogger(ConfigService.class);

    public static final String NOTIFY_ENABLED = "app.notify.enabled";
    public static final String NOTIFY_FROM = "app.notify.from";
    public static final String APPROVAL_TIMEOUT_HOURS = "app.approval.timeout-hours";
    public static final String APPROVAL_REMINDER_INTERVAL_HOURS = "app.approval.reminder-interval-hours";
    public static final String APPROVAL_DEFAULT_FLOW = "app.approval.default-flow";
    public static final String APPROVAL_SCAN_INTERVAL_MS = "app.approval.scan-interval-ms";
    public static final String TRANSFER_DEFAULT_EXPIRE_DAYS = "app.transfer.default-expire-days";
    public static final String TRANSFER_DEFAULT_MAX_DOWNLOADS = "app.transfer.default-max-downloads";
    public static final String UPLOAD_DEFAULT_CHUNK_SIZE = "app.upload.default-chunk-size";
    public static final String SECURITY_BLOCKED_EXTENSIONS = "app.security.blocked-extensions";
    public static final String SECURITY_TRUSTED_PROXIES = "app.security.trusted-proxies";
    public static final String SECURITY_DEFAULT_LEVEL = "app.security.default-level";
    public static final String NOTIFY_RETRY_MAX_ATTEMPTS = "app.notify.retry.max-attempts";
    public static final String NOTIFY_RETRY_INTERVAL_MS = "app.notify.retry.interval-ms";
    public static final String CRYPTO_ENABLED = "app.crypto.enabled";
    public static final String CRYPTO_KEY_VERSION = "app.crypto.key-version";
    public static final String SCAN_CLAMAV_ENABLED = "app.scan.clamav.enabled";
    public static final String SCAN_CLAMAV_HOST = "app.scan.clamav.host";
    public static final String SCAN_CLAMAV_PORT = "app.scan.clamav.port";
    public static final String SCAN_CLAMAV_TIMEOUT_MS = "app.scan.clamav.timeout-ms";
    public static final String SCAN_ACTION = "app.scan.action";
    public static final String DLP_ENABLED = "app.dlp.enabled";
    public static final String DLP_EXTRACT_LIMIT_BYTES = "app.dlp.extract-limit-bytes";
    public static final String PREVIEW_MAX_BYTES = "app.preview.max-bytes";
    /**
     * KEK 只从环境变量读取，不注册进管理端目录、不落库；此常量仅作文档与测试引用。
     * 生产必须显式设置；未设置时 CryptoService 使用由 JWT secret 派生的开发默认 KEK。
     */
    public static final String CRYPTO_KEK = "app.crypto.kek";

    private enum ValueType { STRING, INT, BOOLEAN }

    private record KnownConfig(String key, String group, String description,
                               ValueType type, String defaultValue) {
    }

    private final SysConfigRepository configRepository;
    private final AuditService auditService;

    private final Map<String, KnownConfig> known = new LinkedHashMap<>();
    private final Map<String, String> overrides = new ConcurrentHashMap<>();

    @Value("${app.notify.enabled:false}")
    private boolean notifyEnabled;

    @Value("${app.notify.from:no-reply@crossnet.local}")
    private String notifyFrom;

    @Value("${app.approval.timeout-hours:48}")
    private int approvalTimeoutHours;

    @Value("${app.approval.reminder-interval-hours:24}")
    private int approvalReminderIntervalHours;

    @Value("${app.approval.default-flow:DEFAULT}")
    private String approvalDefaultFlow;

    @Value("${app.approval.scan-interval-ms:600000}")
    private int approvalScanIntervalMs;

    @Value("${app.transfer.default-expire-days:7}")
    private int transferDefaultExpireDays;

    @Value("${app.transfer.default-max-downloads:0}")
    private int transferDefaultMaxDownloads;

    @Value("${app.upload.default-chunk-size:5242880}")
    private int uploadDefaultChunkSize;

    @Value("${app.security.blocked-extensions:}")
    private String securityBlockedExtensions;

    @Value("${app.security.trusted-proxies:127.0.0.1/32,192.168.113.103/32,192.168.113.104/32}")
    private String securityTrustedProxies;

    @Value("${app.security.default-level:B}")
    private String securityDefaultLevel;

    @Value("${app.notify.retry.max-attempts:3}")
    private int notifyRetryMaxAttempts;

    @Value("${app.notify.retry.interval-ms:60000}")
    private int notifyRetryIntervalMs;

    @Value("${app.crypto.enabled:true}")
    private boolean cryptoEnabled;

    @Value("${app.crypto.key-version:1}")
    private int cryptoKeyVersion;

    @Value("${app.scan.clamav.enabled:false}")
    private boolean scanClamavEnabled;

    @Value("${app.scan.clamav.host:127.0.0.1}")
    private String scanClamavHost;

    @Value("${app.scan.clamav.port:3310}")
    private int scanClamavPort;

    @Value("${app.scan.clamav.timeout-ms:30000}")
    private int scanClamavTimeoutMs;

    @Value("${app.scan.action:WARN}")
    private String scanAction;

    @Value("${app.dlp.enabled:true}")
    private boolean dlpEnabled;

    @Value("${app.dlp.extract-limit-bytes:5242880}")
    private int dlpExtractLimitBytes;

    @Value("${app.preview.max-bytes:20971520}")
    private int previewMaxBytes;

    public ConfigService(SysConfigRepository configRepository, AuditService auditService) {
        this.configRepository = configRepository;
        this.auditService = auditService;
    }

    @PostConstruct
    void init() {
        register(NOTIFY_ENABLED, "notify", "是否启用邮件通知", ValueType.BOOLEAN, String.valueOf(notifyEnabled));
        register(NOTIFY_FROM, "notify", "邮件发件人地址", ValueType.STRING, notifyFrom);
        register(APPROVAL_TIMEOUT_HOURS, "approval", "审批超时时间（小时）", ValueType.INT, String.valueOf(approvalTimeoutHours));
        register(APPROVAL_REMINDER_INTERVAL_HOURS, "approval", "审批超时提醒间隔（小时）", ValueType.INT, String.valueOf(approvalReminderIntervalHours));
        register(APPROVAL_DEFAULT_FLOW, "approval", "默认审批流程编码（任务未指定流程时使用）", ValueType.STRING, approvalDefaultFlow);
        register(APPROVAL_SCAN_INTERVAL_MS, "approval", "审批超时扫描间隔（毫秒）", ValueType.INT, String.valueOf(approvalScanIntervalMs));
        register(TRANSFER_DEFAULT_EXPIRE_DAYS, "transfer", "传输默认有效期（天，0 表示不限；已由密级留存天数取代，仅保留兼容）", ValueType.INT, String.valueOf(transferDefaultExpireDays));
        register(TRANSFER_DEFAULT_MAX_DOWNLOADS, "transfer", "传输默认最大下载次数（0 表示不限）", ValueType.INT, String.valueOf(transferDefaultMaxDownloads));
        register(UPLOAD_DEFAULT_CHUNK_SIZE, "upload", "默认分片大小（字节）", ValueType.INT, String.valueOf(uploadDefaultChunkSize));
        register(SECURITY_BLOCKED_EXTENSIONS, "security", "禁止传输的扩展名（逗号分隔）", ValueType.STRING, securityBlockedExtensions);
        register(SECURITY_TRUSTED_PROXIES, "security", "可信反向代理 IP/CIDR（逗号分隔），命中才采信 X-Forwarded-For", ValueType.STRING, securityTrustedProxies);
        register(SECURITY_DEFAULT_LEVEL, "security", "默认数据密级编码（创建任务未指定时使用）", ValueType.STRING, securityDefaultLevel);
        register(NOTIFY_RETRY_MAX_ATTEMPTS, "notify", "邮件发送失败重试次数", ValueType.INT, String.valueOf(notifyRetryMaxAttempts));
        register(NOTIFY_RETRY_INTERVAL_MS, "notify", "邮件发送失败重试间隔（毫秒）", ValueType.INT, String.valueOf(notifyRetryIntervalMs));
        register(CRYPTO_ENABLED, "crypto", "是否对新上传文件启用静态加密（AES-256-GCM）", ValueType.BOOLEAN, String.valueOf(cryptoEnabled));
        register(CRYPTO_KEY_VERSION, "crypto", "文件加密密钥版本（随文件记录，KEK 通过环境变量 app.crypto.kek 配置）", ValueType.INT, String.valueOf(cryptoKeyVersion));
        register(SCAN_CLAMAV_ENABLED, "scan", "是否启用 ClamAV 病毒扫描（clamd TCP INSTREAM）", ValueType.BOOLEAN, String.valueOf(scanClamavEnabled));
        register(SCAN_CLAMAV_HOST, "scan", "clamd 主机地址", ValueType.STRING, scanClamavHost);
        register(SCAN_CLAMAV_PORT, "scan", "clamd TCP 端口（默认 3310）", ValueType.INT, String.valueOf(scanClamavPort));
        register(SCAN_CLAMAV_TIMEOUT_MS, "scan", "ClamAV 连接与读取超时（毫秒）", ValueType.INT, String.valueOf(scanClamavTimeoutMs));
        register(SCAN_ACTION, "scan", "病毒命中处置：WARN 告警放行（默认）| BLOCK 清理并拒绝", ValueType.STRING, scanAction);
        register(DLP_ENABLED, "dlp", "是否启用 DLP 敏感内容检测", ValueType.BOOLEAN, String.valueOf(dlpEnabled));
        register(DLP_EXTRACT_LIMIT_BYTES, "dlp", "DLP 文本抽取字节上限（超出部分不检测）", ValueType.INT, String.valueOf(dlpExtractLimitBytes));
        register(PREVIEW_MAX_BYTES, "preview", "在线预览单文件大小上限（字节，默认 20MB）", ValueType.INT, String.valueOf(previewMaxBytes));
        reload();
    }

    /** 重新从数据库加载覆盖值到缓存。 */
    public void reload() {
        overrides.clear();
        for (SysConfig config : configRepository.findAll()) {
            overrides.put(config.getConfigKey(), config.getConfigValue());
        }
        log.info("系统配置缓存已加载，覆盖 {} 项", overrides.size());
    }

    /** 当前生效值：数据库覆盖优先，否则环境默认；未知 key 返回 null。 */
    public String get(String key) {
        KnownConfig config = known.get(key);
        if (config == null) {
            return null;
        }
        return overrides.getOrDefault(key, config.defaultValue());
    }

    public int getInt(String key) {
        String value = get(key);
        return value == null || value.isBlank() ? 0 : Integer.parseInt(value.trim());
    }

    public boolean getBoolean(String key) {
        String value = get(key);
        return value != null && Boolean.parseBoolean(value.trim());
    }

    /** 已知配置项目录：key、分组、说明、当前生效值、默认值、是否被覆盖。 */
    public List<ConfigItemDto> catalog() {
        return known.values().stream().map(this::toItem).toList();
    }

    /** 当前被数据库覆盖的已知配置项数量。 */
    public long overrideCount() {
        return known.keySet().stream().filter(overrides::containsKey).count();
    }

    /**
     * 校验已知 key 后 upsert 并刷新缓存；value 为空表示删除覆盖、恢复环境默认。
     */
    @Transactional
    public ConfigItemDto set(String key, String value) {
        KnownConfig config = known.get(key);
        if (config == null) {
            throw ApiException.badRequest("未知配置项：" + key);
        }
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) {
            configRepository.findByConfigKey(key).ifPresent(existing -> {
                configRepository.delete(existing);
                auditService.record("重置系统配置", "SYS_CONFIG", existing.getId(), key + " 恢复默认值");
            });
            overrides.remove(key);
            return toItem(config);
        }
        validate(config, normalized);
        SysConfig entity = configRepository.findByConfigKey(key).orElseGet(SysConfig::new);
        entity.setConfigKey(key);
        entity.setConfigValue(normalized);
        entity.setDescription(config.description());
        entity.setGroupName(config.group());
        entity.setUpdatedAt(Instant.now());
        configRepository.save(entity);
        overrides.put(key, normalized);
        auditService.record("修改系统配置", "SYS_CONFIG", entity.getId(), key + " = " + normalized);
        return toItem(config);
    }

    private void validate(KnownConfig config, String value) {
        switch (config.type()) {
            case INT -> {
                try {
                    Integer.parseInt(value);
                } catch (NumberFormatException ex) {
                    throw ApiException.badRequest("配置项 " + config.key() + " 需要整数值");
                }
            }
            case BOOLEAN -> {
                String lower = value.toLowerCase(Locale.ROOT);
                if (!"true".equals(lower) && !"false".equals(lower)) {
                    throw ApiException.badRequest("配置项 " + config.key() + " 需要 true 或 false");
                }
            }
            case STRING -> {
                // 字符串无需额外校验
            }
        }
    }

    private void register(String key, String group, String description, ValueType type, String defaultValue) {
        known.put(key, new KnownConfig(key, group, description, type, defaultValue == null ? "" : defaultValue));
    }

    private ConfigItemDto toItem(KnownConfig config) {
        return new ConfigItemDto(config.key(), config.group(), config.description(),
                overrides.getOrDefault(config.key(), config.defaultValue()),
                config.defaultValue(), overrides.containsKey(config.key()));
    }
}