package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import org.apache.tika.Tika;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class FileTypeGuard {

    private static final Set<String> DANGEROUS_MIMES = Set.of(
            "application/x-dosexec",
            "application/x-msdownload",
            "application/x-msdos-program",
            "application/vnd.microsoft.portable-executable",
            "application/x-executable",
            "application/x-elf",
            "application/x-sharedlib",
            "application/x-mach-binary",
            "application/java-archive",
            "application/x-java-applet",
            "text/x-shellscript",
            "application/x-sh",
            "application/x-bat"
    );

    private final Set<String> blockedExtensions;
    private final Tika tika = new Tika();

    private ConfigService configService;

    public FileTypeGuard(@Value("${app.security.blocked-extensions:}") String extensions) {
        this.blockedExtensions = parseExtensions(extensions);
    }

    @Autowired
    public void setConfigService(ConfigService configService) {
        this.configService = configService;
    }

    private Set<String> currentBlockedExtensions() {
        if (configService == null) {
            return blockedExtensions;
        }
        return parseExtensions(configService.get(ConfigService.SECURITY_BLOCKED_EXTENSIONS));
    }

    private static Set<String> parseExtensions(String extensions) {
        return Arrays.stream((extensions == null ? "" : extensions).split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> value.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    public void assertExtensionAllowed(String fileName) {
        String extension = extensionOf(fileName);
        if (extension != null && currentBlockedExtensions().contains(extension)) {
            throw ApiException.badRequest("禁止传输 ." + extension + " 类型的文件");
        }
    }

    public String detect(Path path) {
        try {
            String mime = tika.detect(path);
            return mime == null || mime.isBlank() ? "application/octet-stream" : mime;
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件类型检测失败: " + ex.getMessage());
        }
    }

    public boolean isDangerous(String mimeType) {
        return mimeType != null && DANGEROUS_MIMES.contains(mimeType.toLowerCase(Locale.ROOT));
    }

    public Set<String> blockedExtensions() {
        return currentBlockedExtensions();
    }

    public static String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return null;
        }
        String extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT).trim();
        return extension.length() > 16 ? null : extension;
    }
}