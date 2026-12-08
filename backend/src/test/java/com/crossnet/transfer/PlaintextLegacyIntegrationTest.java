package com.crossnet.transfer;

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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B1b 兼容路径（测试 profile 默认 app.crypto.enabled=false）：
 * 关闭加密时新上传按明文落盘/同步下载；历史明文任务在 secureDelete 密级下留存清理执行尽力覆写（legacy overwrite）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlaintextLegacyIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
    private static final int CHUNK = 1024 * 1024;
    private static final Map<String, String> IP_BY_USERNAME = Map.of(
            "alice", "192.168.113.50",
            "approver", "192.168.113.51",
            "admin", "192.168.113.52",
            "bob", "192.168.3.50");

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
                () -> "jdbc:h2:mem:crossnet_plaintext_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
        registry.add("app.crypto.enabled", () -> "false");
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-plaintext-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void cryptoDisabledKeepsPlaintextCompatibility() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        long bobId = receiverId(alice, "bob");

        byte[] content = ("plaintext-compat-" + System.nanoTime()).getBytes(StandardCharsets.UTF_8);
        long taskId = createTask(alice, bobId, "明文兼容任务", content.length, sha256(content), null);
        uploadAll(taskId, alice, content);
        postJson("/api/tasks/" + taskId + "/upload/complete", alice, null);

        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        assertFalse(stored.isEncrypted());
        assertNull(stored.getEncryptionIv());
        assertNull(stored.getWrappedKey());
        assertTrue(stored.getQuarantinePath().endsWith("payload.bin"), stored.getQuarantinePath());
        assertArrayEquals(content, Files.readAllBytes(Path.of(stored.getQuarantinePath())));

        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));

        TransferTask released = taskRepository.findById(taskId).orElseThrow();
        assertArrayEquals(content, Files.readAllBytes(Path.of(released.getReleasedPath())));

        // 明文任务仍走同步资源下载（非异步流），内容与上传一致
        MvcResult download = mvc.perform(get("/api/tasks/{id}/download", taskId)
                        .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob)))
                .andReturn();
        assertEquals(200, download.getResponse().getStatus());
        assertFalse(download.getRequest().isAsyncStarted());
        assertArrayEquals(content, download.getResponse().getContentAsByteArray());

        JsonNode detail = getJson("/api/tasks/" + taskId, bob);
        assertFalse(detail.path("task").path("encrypted").asBoolean());
    }

    @Test
    void legacyPlaintextSecureDeleteOverwritesBeforePurge() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");

        postJson("/api/admin/security-levels", admin, Map.of(
                "code", "E2E_LEGACY_SEC", "name", "历史明文安全擦除", "retentionDays", 10,
                "secureDelete", true, "enabled", true));

        byte[] content = ("legacy-overwrite-payload-" + System.nanoTime()).getBytes(StandardCharsets.UTF_8);
        long taskId = createTask(alice, bobId, "历史明文擦除任务", content.length, sha256(content),
                "E2E_LEGACY_SEC");
        uploadAll(taskId, alice, content);
        postJson("/api/tasks/" + taskId + "/upload/complete", alice, null);
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));
        postJson("/api/tasks/" + taskId + "/receive", bob, null);

        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        Path releasedFile = Path.of(stored.getReleasedPath());
        assertTrue(Files.isRegularFile(releasedFile));
        stored.setExpireAt(Instant.now().minus(1, ChronoUnit.DAYS));
        taskRepository.save(stored);

        assertTrue(retentionCleanupService.purgeOne(taskId));
        TransferTask purged = taskRepository.findById(taskId).orElseThrow();
        assertNotNull(purged.getPurgedAt());
        assertNull(purged.getReleasedPath());
        assertFalse(Files.exists(releasedFile));

        // 审计明确标注 legacy overwrite（不使用“安全擦除”表述）
        JsonNode audits = getJson("/api/audit-logs?keyword=legacy overwrite&page=1&size=50", admin);
        assertTrue(audits.path("total").asLong() >= 1, audits.toString());

        assertEquals(403, mvc.perform(get("/api/tasks/{id}/download", taskId)
                .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob))).andReturn().getResponse().getStatus());
    }

    // ---------------------------------------------------------------- helpers

    private long createTask(String token, long receiverId, String title, long size, String sha,
                            String levelCode) throws Exception {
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
        if (levelCode != null) {
            body.put("securityLevelCode", levelCode);
        }
        return postJson("/api/tasks", token, body).path("id").asLong();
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
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}