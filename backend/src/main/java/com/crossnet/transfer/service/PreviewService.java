package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.security.CustomUserDetails;
import com.crossnet.transfer.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * 在线预览（C）：仅支持 PDF / 常见位图 / 纯文本，不做 Office 转换。
 *
 * <p>权限与详情一致：发送人、接收人、审批员（含 admin:access）可预览；已按留存策略清理
 * （{@code purgedAt} 非空）返回 403。文件优先取 {@code releasedPath}，未摆渡时取隔离区文件
 * （加密任务为密文，由调用方经 {@link CryptoService} 解密为内存/响应流）。预览不计数、
 * 不影响下载次数；每次成功预览写“预览文件”审计，审计内容只含任务号/文件名/类型，不含文件内容。
 */
@Service
public class PreviewService {

    private static final Logger log = LoggerFactory.getLogger(PreviewService.class);

    /** 文本预览最多返回的明文字节数（超出部分截断并注明）。 */
    public static final int TEXT_PREVIEW_LIMIT = 200 * 1024;

    /** 显式白名单：浏览器可安全内联渲染的类型（SVG/HTML 不在其中，文本统一按 text/plain 输出）。 */
    private static final Set<String> SUPPORTED_MIME_TYPES = Set.of(
            "application/pdf",
            "image/png",
            "image/jpeg",
            "image/gif",
            "image/webp",
            "image/bmp",
            "text/plain");

    private final TaskService taskService;
    private final ConfigService configService;
    private final AuditService auditService;

    public PreviewService(TaskService taskService, ConfigService configService, AuditService auditService) {
        this.taskService = taskService;
        this.configService = configService;
        this.auditService = auditService;
    }

    /** 预览内容描述：由控制器直接写入 HttpServletResponse（同步写，避免异步派发导致测试与鉴权差异）。 */
    public record PreviewContent(Path path, String fileName, boolean encrypted, String wrappedKey,
                                 String encryptionIv, String mimeType, long plainSize, boolean text) {

        /** 文本统一以 text/plain + UTF-8 输出，避免 HTML/SVG 等在同源下执行脚本。 */
        public String contentType() {
            return text ? "text/plain; charset=UTF-8" : mimeType;
        }
    }

    /** 预览能力探测：{supported, mime, size}，供前端显示/隐藏预览按钮（避免点击后 415）。 */
    public record PreviewMeta(boolean supported, String mime, long size) {
    }

    /**
     * 校验并准备预览内容（可写事务：需写“预览文件”审计）。
     * 顺序：权限 → 留存清理 → 文件存在 → 类型 → 大小；任一失败在写响应前抛出，由全局异常处理返回 JSON。
     */
    @Transactional
    public PreviewContent prepare(Long id) {
        TransferTask task = requireReadable(id);
        Path path = resolvePreviewFile(task);
        if (path == null) {
            throw ApiException.notFound("文件不存在或已被清理");
        }
        String mime = normalizeMime(task.getDetectedMimeType());
        if (!isSupportedMime(mime)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "暂不支持在线预览，请下载后查看");
        }
        long maxBytes = maxBytes();
        if (task.getFileSize() > maxBytes) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "文件大小超过在线预览上限（" + toMegabytes(maxBytes) + "MB），请下载后查看");
        }
        boolean text = isText(mime);
        auditService.record("预览文件", "TASK", task.getId(),
                task.getTaskNo() + " 预览 " + task.getFileName() + "（" + mime + "）");
        return new PreviewContent(path, task.getFileName(), task.isEncrypted(), task.getWrappedKey(),
                task.getEncryptionIv(), mime, task.getFileSize(), text);
    }

    /** 预览能力探测（只读）：与 prepare 共用权限/清理校验，但类型不支持时返回 supported=false 而非 415。 */
    @Transactional(readOnly = true)
    public PreviewMeta meta(Long id) {
        TransferTask task = requireReadable(id);
        String mime = normalizeMime(task.getDetectedMimeType());
        boolean supported = isSupportedMime(mime) && task.getFileSize() <= maxBytes()
                && resolvePreviewFile(task) != null;
        return new PreviewMeta(supported, mime, task.getFileSize());
    }

    private TransferTask requireReadable(Long id) {
        CustomUserDetails current = CurrentUser.get();
        TransferTask task = taskService.requireTask(id);
        boolean isSender = task.getSender().getId().equals(current.getId());
        boolean isReceiver = task.getReceiver().getId().equals(current.getId());
        if (!isSender && !isReceiver && !current.isApprover() && !current.isAdmin()) {
            throw ApiException.forbidden("无权预览该文件");
        }
        if (task.getPurgedAt() != null) {
            throw ApiException.forbidden("文件已按留存策略清理");
        }
        return task;
    }

    /** 优先已摆渡文件（released），否则隔离区（未审批也可由发送人/审批员预览）。 */
    private Path resolvePreviewFile(TransferTask task) {
        Path released = regularFile(task.getReleasedPath());
        if (released != null) {
            return released;
        }
        Path quarantine = regularFile(task.getQuarantinePath());
        if (quarantine != null) {
            return quarantine;
        }
        log.debug("预览文件不存在：task={} released={} quarantine={}",
                task.getId(), task.getReleasedPath(), task.getQuarantinePath());
        return null;
    }

    private Path regularFile(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return null;
        }
        try {
            Path path = Path.of(candidate);
            return Files.isRegularFile(path) ? path : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private long maxBytes() {
        long configured = configService == null ? 0 : configService.getInt(ConfigService.PREVIEW_MAX_BYTES);
        return configured > 0 ? configured : 20L * 1024 * 1024;
    }

    private static long toMegabytes(long bytes) {
        long mb = bytes / (1024 * 1024);
        return mb > 0 ? mb : 1;
    }

    static String normalizeMime(String mime) {
        if (mime == null) {
            return "";
        }
        int semicolon = mime.indexOf(';');
        String value = semicolon >= 0 ? mime.substring(0, semicolon) : mime;
        return value.trim().toLowerCase(Locale.ROOT);
    }

    static boolean isSupportedMime(String mime) {
        String normalized = normalizeMime(mime);
        if (normalized.isEmpty()) {
            return false;
        }
        return SUPPORTED_MIME_TYPES.contains(normalized) || normalized.startsWith("text/");
    }

    private static boolean isText(String mime) {
        return normalizeMime(mime).startsWith("text/");
    }
}