package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Service
public class StorageService {

    private final Path root;

    public StorageService(@Value("${app.storage.root}") String root) {
        this.root = Paths.get(root).toAbsolutePath().normalize();
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(root.resolve("quarantine"));
            Files.createDirectories(root.resolve("released"));
        } catch (IOException ex) {
            throw new IllegalStateException("无法创建文件存储目录: " + root, ex);
        }
    }

    public Path quarantineDir(Long taskId) {
        return root.resolve("quarantine").resolve(String.valueOf(taskId));
    }

    public Path chunksDir(Long taskId) {
        return quarantineDir(taskId).resolve("chunks");
    }

    public Path chunkPath(Long taskId, int index) {
        return chunksDir(taskId).resolve(index + ".part");
    }

    public Path payloadPath(Long taskId) {
        return quarantineDir(taskId).resolve("payload.bin");
    }

    public Path releasedPath(Long taskId, String fileName) {
        return root.resolve("released").resolve(String.valueOf(taskId)).resolve(safeFileName(fileName));
    }

    public String safeFileName(String fileName) {
        String raw = (fileName == null ? "" : fileName).replace('\\', '/');
        int slash = raw.lastIndexOf('/');
        String name = slash >= 0 ? raw.substring(slash + 1) : raw;
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (name.isBlank() || name.equals(".") || name.equals("..")) {
            return "file.bin";
        }
        if (name.length() > 180) {
            String extension = "";
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 20) {
                extension = name.substring(dot);
            }
            name = name.substring(0, 180 - extension.length()) + extension;
        }
        return name;
    }

    public long expectedChunkSize(TransferTask task, int index) {
        if (index < task.getTotalChunks() - 1) {
            return task.getChunkSize();
        }
        return task.getFileSize() - (long) task.getChunkSize() * (task.getTotalChunks() - 1);
    }

    public String mergeChunks(TransferTask task) {
        Path output = payloadPath(task.getId());
        Path temp = quarantineDir(task.getId()).resolve("payload.bin.tmp");
        try {
            Files.createDirectories(quarantineDir(task.getId()));
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (OutputStream fileOut = Files.newOutputStream(temp);
                 DigestOutputStream digestOut = new DigestOutputStream(fileOut, digest)) {
                for (int i = 0; i < task.getTotalChunks(); i++) {
                    Path chunk = chunkPath(task.getId(), i);
                    if (!Files.isRegularFile(chunk)) {
                        throw ApiException.badRequest("分片 " + i + " 缺失，无法合并");
                    }
                    long expected = expectedChunkSize(task, i);
                    long actual = Files.size(chunk);
                    if (actual != expected) {
                        throw ApiException.badRequest("分片 " + i + " 大小不正确，期望 " + expected + " 实际 " + actual);
                    }
                    try (InputStream in = Files.newInputStream(chunk)) {
                        in.transferTo(digestOut);
                    }
                }
            }
            if (Files.size(temp) != task.getFileSize()) {
                Files.deleteIfExists(temp);
                throw ApiException.badRequest("合并后文件大小与声明不一致");
            }
            Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING);
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException ex) {
            deleteQuietly(temp);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "合并分片失败: " + ex.getMessage());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    public Path releaseTask(TransferTask task) {
        Path source = payloadPath(task.getId());
        if (!Files.isRegularFile(source)) {
            throw ApiException.badRequest("文件尚未完成上传，无法摆渡");
        }
        Path target = releasedPath(task.getId(), task.getFileName());
        try {
            Files.createDirectories(target.getParent());
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "摆渡文件失败: " + ex.getMessage());
        }
    }

    public void deleteChunks(Long taskId) {
        deleteRecursively(chunksDir(taskId));
    }

    /**
     * 秒传：把已有 released 文件复制到目标任务隔离区 payload.bin。
     * 先写同目录临时文件再原子重命名，保证 NFS 上目标端可见完整文件；大小不一致直接失败（调用方回退正常上传）。
     */
    public Path copyIntoQuarantine(Path source, Long taskId) {
        if (source == null || !Files.isRegularFile(source)) {
            throw ApiException.badRequest("秒传源文件不存在");
        }
        Path target = payloadPath(taskId);
        Path temp = quarantineDir(taskId).resolve("payload.bin.tmp");
        try {
            Files.createDirectories(quarantineDir(taskId));
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            if (Files.size(temp) != Files.size(source)) {
                Files.deleteIfExists(temp);
                throw ApiException.badRequest("秒传复制文件大小不一致");
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException ex) {
            deleteQuietly(temp);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "秒传复制文件失败: " + ex.getMessage());
        }
    }

    public void deletePayload(Long taskId) {
        deleteQuietly(payloadPath(taskId));
        deleteQuietly(quarantineDir(taskId).resolve("payload.bin.tmp"));
    }

    public void deleteQuarantine(Long taskId) {
        deleteRecursively(quarantineDir(taskId));
    }

    public void deleteReleased(Long taskId) {
        deleteRecursively(root.resolve("released").resolve(String.valueOf(taskId)));
    }

    public Path root() {
        return root;
    }

    private void deleteRecursively(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try {
            Files.walkFileTree(path, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }
}