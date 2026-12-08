package com.crossnet.transfer;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.service.RetentionCleanupService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B1b 加密存储集成测试（启用 app.crypto.enabled=true）：
 * 落盘密文、下载/解密、Range 解密跳过、批量 ZIP 解密、秒传复制密文、留存清理 crypto-erase、KEK 不出现在配置目录。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CryptoStorageIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
    private static final int CHUNK = 1024 * 1024;
    private static final String KEK_BASE64 = Base64.getEncoder()
            .encodeToString("abcdef0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8));
    private static final Map<String, String> IP_BY_USERNAME = Map.of(
            "alice", "192.168.113.50",
            "approver", "192.168.113.51",
            "admin", "192.168.113.52",
            "bob", "192.168.3.50",
            "carol", "192.168.3.51");

    private final Map<String, String> tokenIp = new HashMap<>();

    static final Path STORAGE_DIR = createTempDir();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransferTaskRepository taskRepository;

    @Autowired
    private RetentionCleanupService retentionCleanupService;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_crypto_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
        registry.add("app.crypto.enabled", () -> "true");
        registry.add("app.crypto.kek", () -> KEK_BASE64);
        registry.add("app.crypto.key-version", () -> "1");
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-crypto-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void encryptedUploadDownloadRangeAndPurge() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");

        byte[] file = new byte[3 * 1024 * 1024 + 17];
        new Random(21).nextBytes(file);
        long taskId = createTask(alice, bobId, "加密存储任务", file.length, sha256(file));
        uploadAll(taskId, alice, file);

        // 上传完成：详情 encrypted=true；隔离区仅保留密文 payload.enc，明文 payload.bin 已删除
        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        assertTrue(stored.isEncrypted());
        assertNotNull(stored.getEncryptionIv());
        assertNotNull(stored.getWrappedKey());
        assertEquals(1, stored.getKeyVersion());
        assertTrue(stored.getQuarantinePath().endsWith("payload.enc"), stored.getQuarantinePath());
        Path quarantineFile = Path.of(stored.getQuarantinePath());
        assertTrue(Files.isRegularFile(quarantineFile));
        assertFalse(Files.exists(quarantineFile.resolveSibling("payload.bin")));
        byte[] marker = Arrays.copyOfRange(file, 900_000, 900_064);
        assertFalse(contains(Files.readAllBytes(quarantineFile), marker), "隔离区密文不应包含明文片段");
        JsonNode detail = getJson("/api/tasks/" + taskId, alice);
        assertTrue(detail.path("task").path("encrypted").asBoolean());

        // 管理端配置目录只暴露 enabled/key-version，不暴露 KEK
        JsonNode configs = getJson("/api/admin/config", admin);
        boolean hasEnabled = false;
        for (JsonNode item : configs) {
            String key = item.path("key").asText();
            assertFalse(key.toLowerCase().contains("kek"), "配置目录不得暴露 KEK：" + key);
            if ("app.crypto.enabled".equals(key)) {
                hasEnabled = true;
            }
        }
        assertTrue(hasEnabled, configs.toString());

        // 摆渡后 released 文件仍为密文
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));
        TransferTask released = taskRepository.findById(taskId).orElseThrow();
        assertEquals(TaskStatus.TRANSFERRED, released.getStatus());
        Path releasedFile = Path.of(released.getReleasedPath());
        assertTrue(Files.isRegularFile(releasedFile));
        assertFalse(contains(Files.readAllBytes(releasedFile), marker), "接收区文件应为密文");

        // 旧整文件下载：解密流，内容 SHA 与原明文一致
        MvcResult legacy = downloadTask(taskId, bob);
        assertEquals(200, legacy.getResponse().getStatus());
        assertArrayEquals(file, legacy.getResponse().getContentAsByteArray());

        // 令牌 + Range：Content-Length 为明文大小，前 1MB 与整文件对应区间一致
        JsonNode start = postJson("/api/tasks/" + taskId + "/download/start", bob, null);
        String token = start.path("downloadToken").asText();
        assertEquals(file.length, start.path("fileSize").asLong());
        MvcResult ranged = downloadContent(taskId, bob, token, "bytes=0-1048575");
        assertEquals(206, ranged.getResponse().getStatus());
        assertEquals(1048576L, ranged.getResponse().getContentLengthLong());
        assertArrayEquals(Arrays.copyOfRange(file, 0, 1024 * 1024), ranged.getResponse().getContentAsByteArray());
        MvcResult middle = downloadContent(taskId, bob, token, "bytes=1048576-2097151");
        assertArrayEquals(Arrays.copyOfRange(file, 1024 * 1024, 2 * 1024 * 1024),
                middle.getResponse().getContentAsByteArray());
        MvcResult full = downloadContent(taskId, bob, token, null);
        assertEquals(200, full.getResponse().getStatus());
        assertEquals(file.length, full.getResponse().getContentAsByteArray().length);
        assertEquals(sha256(file), sha256(full.getResponse().getContentAsByteArray()));

        // 留存清理：销毁密钥（crypto-erase）→ 密文删除、iv/wrappedKey 清空、下载 403
        TransferTask forPurge = taskRepository.findById(taskId).orElseThrow();
        forPurge.setExpireAt(Instant.now().minus(1, ChronoUnit.DAYS));
        taskRepository.save(forPurge);
        assertTrue(retentionCleanupService.purgeOne(taskId));
        TransferTask purged = taskRepository.findById(taskId).orElseThrow();
        assertNotNull(purged.getPurgedAt());
        assertNull(purged.getReleasedPath());
        assertNull(purged.getEncryptionIv());
        assertNull(purged.getWrappedKey());
        assertTrue(purged.isEncrypted());
        assertFalse(Files.exists(releasedFile));
        assertEquals(403, mvc.perform(get("/api/tasks/{id}/download", taskId)
                .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob))).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(post("/api/tasks/{id}/download/start", taskId)
                .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob))).andReturn().getResponse().getStatus());
    }

    @Test
    void batchZipDecryptsAndDedupCopiesCiphertext() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        long bobId = receiverId(alice, "bob");

        byte[] fileA = new byte[1024 * 1024 + 123];
        byte[] fileB = new byte[300 * 1024 + 7];
        new Random(31).nextBytes(fileA);
        new Random(32).nextBytes(fileB);

        JsonNode batch = createBatch(alice, bobId, fileA, fileB);
        long batchId = batch.path("id").asLong();
        List<Long> childIds = new ArrayList<>();
        for (JsonNode child : batch.path("children")) {
            childIds.add(child.path("id").asLong());
        }
        assertEquals(2, childIds.size());
        uploadAll(childIds.get(0), alice, fileA);
        uploadAll(childIds.get(1), alice, fileB);
        postJson("/api/batches/" + batchId + "/submit", alice, null);
        postJson("/api/batches/" + batchId + "/approve", approver, Map.of("comment", "同意"));

        for (Long childId : childIds) {
            TransferTask child = taskRepository.findById(childId).orElseThrow();
            assertTrue(child.isEncrypted(), "批量子任务应加密存储");
            assertNotNull(child.getWrappedKey());
        }

        MvcResult zip = downloadZip(batchId, bob);
        assertEquals(200, zip.getResponse().getStatus());
        Map<String, byte[]> entries = readZip(zip.getResponse().getContentAsByteArray());
        assertEquals(2, entries.size(), entries.keySet().toString());
        assertEquals(sha256(fileA), sha256(entries.get("encrypted-a.bin")));
        assertEquals(sha256(fileB), sha256(entries.get("encrypted-b.bin")));

        // 秒传：同安全域 + 相同 SHA 的第二批 → 复制源密文与密钥元数据，不再重新加密
        byte[] marker = Arrays.copyOfRange(fileA, 500_000, 500_064);
        Map<String, Object> dedupRequest = new HashMap<>();
        dedupRequest.put("title", "加密批量秒传-" + System.nanoTime());
        dedupRequest.put("receiverId", bobId);
        dedupRequest.put("srcZoneCode", "INNER");
        dedupRequest.put("dstZoneCode", "OUTER");
        dedupRequest.put("files", List.of(
                Map.of("fileName", "encrypted-a-copy.bin", "fileSize", fileA.length,
                        "fileSha256", sha256(fileA), "chunkSize", CHUNK)));
        JsonNode dedupBatch = postJson("/api/batches", alice, dedupRequest);
        long dedupBatchId = dedupBatch.path("id").asLong();
        JsonNode dedupChild = dedupBatch.path("children").get(0);
        long dedupId = dedupChild.path("id").asLong();
        assertEquals("COMPLETED", dedupChild.path("uploadStatus").asText());
        assertTrue(dedupChild.path("dedup").asBoolean());
        assertTrue(dedupChild.path("encrypted").asBoolean());
        assertEquals(childIds.get(0).longValue(), dedupChild.path("dedupSourceTaskId").asLong());

        TransferTask dedupTask = taskRepository.findById(dedupId).orElseThrow();
        assertTrue(dedupTask.isEncrypted());
        assertNotNull(dedupTask.getEncryptionIv());
        assertNotNull(dedupTask.getWrappedKey());
        TransferTask dedupSource = taskRepository.findById(dedupTask.getDedupSourceTaskId()).orElseThrow();
        assertTrue(dedupSource.isEncrypted());
        assertEquals(dedupSource.getWrappedKey(), dedupTask.getWrappedKey());
        assertEquals(dedupSource.getEncryptionIv(), dedupTask.getEncryptionIv());
        Path dedupPayload = Path.of(dedupTask.getQuarantinePath());
        assertFalse(contains(Files.readAllBytes(dedupPayload), marker), "秒传复制的文件应为密文");
        assertEquals(0, getJson("/api/tasks/" + dedupId + "/upload/status", alice)
                .path("uploadedChunkCount").asInt());

        // 秒传任务审批后可从隔离区摆渡并解密下载，SHA 与原明文一致
        postJson("/api/batches/" + dedupBatchId + "/submit", alice, null);
        postJson("/api/batches/" + dedupBatchId + "/approve", approver, Map.of("comment", "秒传同意"));
        MvcResult dedupDownload = downloadTask(dedupId, bob);
        assertEquals(200, dedupDownload.getResponse().getStatus());
        assertEquals(sha256(fileA), sha256(dedupDownload.getResponse().getContentAsByteArray()));
    }

    // ---------------------------------------------------------------- helpers

    private long createTask(String token, long receiverId, String title, long size, String sha) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
        body.put("receiverId", receiverId);
        body.put("srcZoneCode", "INNER");
        body.put("dstZoneCode", "OUTER");
        body.put("fileName", title + ".bin");
        body.put("fileSize", size);
        body.put("fileSha256", sha);
        body.put("chunkSize", CHUNK);
        body.put("maxDownloads", 0);
        return postJson("/api/tasks", token, body).path("id").asLong();
    }

    private JsonNode createBatch(String token, long receiverId, byte[] fileA, byte[] fileB) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("title", "加密批量-" + System.nanoTime());
        body.put("receiverId", receiverId);
        body.put("srcZoneCode", "INNER");
        body.put("dstZoneCode", "OUTER");
        body.put("files", List.of(
                Map.of("fileName", "encrypted-a.bin", "fileSize", fileA.length,
                        "fileSha256", sha256(fileA), "chunkSize", CHUNK),
                Map.of("fileName", "encrypted-b.bin", "fileSize", fileB.length,
                        "fileSha256", sha256(fileB), "chunkSize", CHUNK)));
        return postJson("/api/batches", token, body);
    }

    private void uploadAll(long taskId, String token, byte[] file) throws Exception {
        postJson("/api/tasks/" + taskId + "/upload/init", token, null);
        int total = (int) Math.ceil((double) file.length / CHUNK);
        for (int index = 0; index < total; index++) {
            int start = index * CHUNK;
            int end = Math.min(start + CHUNK, file.length);
            MockMultipartFile part = new MockMultipartFile("file", index + ".part",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE, Arrays.copyOfRange(file, start, end));
            mvc.perform(multipart("/api/tasks/{id}/upload/chunks/{index}", taskId, index)
                            .file(part)
                            .header(AUTH, bearer(token))
                            .header(XFF, tokenIp.get(token)))
                    .andExpect(status().isOk());
        }
        postJson("/api/tasks/" + taskId + "/upload/complete", token, null);
    }

    private MvcResult downloadTask(long taskId, String token) throws Exception {
        return dispatch(mvc.perform(get("/api/tasks/{id}/download", taskId)
                .header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))).andReturn());
    }

    private MvcResult downloadContent(long taskId, String token, String downloadToken, String range)
            throws Exception {
        var request = get("/api/tasks/{id}/download/content", taskId)
                .header(AUTH, bearer(token))
                .header(XFF, tokenIp.get(token))
                .param("token", downloadToken);
        if (range != null) {
            request.header("Range", range);
        }
        return dispatch(mvc.perform(request).andReturn());
    }

    private MvcResult downloadZip(long batchId, String token) throws Exception {
        return dispatch(mvc.perform(get("/api/batches/{id}/download", batchId)
                .header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))).andReturn());
    }

    private MvcResult dispatch(MvcResult pending) throws Exception {
        if (pending.getRequest().isAsyncStarted()) {
            return mvc.perform(asyncDispatch(pending)).andReturn();
        }
        return pending;
    }

    private Map<String, byte[]> readZip(byte[] zipBytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    private boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        String token = readData(result).path("token").asText();
        tokenIp.put(token, IP_BY_USERNAME.getOrDefault(username, "192.168.113.50"));
        return token;
    }

    private long receiverId(String token, String username) throws Exception {
        JsonNode options = getJson("/api/users/options", token);
        for (JsonNode option : options) {
            if (username.equals(option.path("username").asText())) {
                return option.path("id").asLong();
            }
        }
        throw new IllegalStateException("未找到接收人 " + username);
    }

    private JsonNode getJson(String path, String token) throws Exception {
        MvcResult result = mvc.perform(get(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token)))
                .andExpect(status().isOk())
                .andReturn();
        return readData(result);
    }

    private JsonNode postJson(String path, String token, Object body) throws Exception {
        var request = post(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        return readData(result);
    }

    private JsonNode readData(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode root = objectMapper.readTree(json);
        assertEquals(0, root.path("code").asInt(), json);
        return root.path("data");
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    static String sha256(byte[] data) throws Exception {
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(data));
    }
}