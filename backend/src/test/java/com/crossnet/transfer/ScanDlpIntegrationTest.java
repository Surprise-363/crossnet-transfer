package com.crossnet.transfer;

import com.crossnet.transfer.entity.ScanStatus;
import com.crossnet.transfer.entity.TaskEvent;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.entity.UploadStatus;
import com.crossnet.transfer.repository.AuditLogRepository;
import com.crossnet.transfer.repository.ChunkRecordRepository;
import com.crossnet.transfer.repository.TaskEventRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.service.StorageService;
import com.crossnet.transfer.service.VirusScanner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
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
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B2 病毒扫描 + DLP 集成测试：
 * 默认 ClamAV 关闭 → SKIPPED 且上传成功；DLP 命中手机号 → HIT 且默认 WARN 放行；
 * DLP BLOCK 规则 → 400 + 隔离区清理；mock ClamAV INFECTED WARN 放行 / BLOCK 拒绝；
 * 加密仍在扫描之后正常执行。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ScanDlpIntegrationTest.MockScannerConfig.class)
class ScanDlpIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
    private static final int CHUNK = 1024 * 1024;
    private static final String KEK_BASE64 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final Map<String, String> IP_BY_USERNAME = Map.of(
            "alice", "192.168.113.50",
            "approver", "192.168.113.51",
            "admin", "192.168.113.52",
            "bob", "192.168.3.50",
            "carol", "192.168.3.51");

    static final AtomicReference<VirusScanner.ScanResult> VIRUS =
            new AtomicReference<>(VirusScanner.ScanResult.skipped("mock：病毒扫描未启用"));

    static final Path STORAGE_DIR = createTempDir();

    private final Map<String, String> tokenIp = new HashMap<>();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransferTaskRepository taskRepository;

    @Autowired
    private ChunkRecordRepository chunkRecordRepository;

    @Autowired
    private TaskEventRepository taskEventRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private StorageService storageService;

    @TestConfiguration
    static class MockScannerConfig {

        @Bean
        @Primary
        VirusScanner virusScanner() {
            return payload -> VIRUS.get();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_scan_dlp_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
        registry.add("app.crypto.enabled", () -> "true");
        registry.add("app.crypto.kek", () -> KEK_BASE64);
        registry.add("app.dlp.enabled", () -> "true");
        registry.add("app.scan.action", () -> "WARN");
        registry.add("app.scan.clamav.enabled", () -> "false");
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-scan-dlp-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @BeforeEach
    void resetScanner() {
        VIRUS.set(VirusScanner.ScanResult.skipped("mock：病毒扫描未启用"));
    }

    @Test
    void defaultScanSkippedAndDlpHitWarnsWithEncryption() throws Exception {
        String alice = login("alice", "alice123");
        String admin = login("admin", "admin123");
        resetScanAction(admin);
        long bobId = receiverId(alice, "bob");

        String content = "内部通知：联系手机 13800138000，请知悉并妥善处理。\n";
        byte[] file = content.getBytes(StandardCharsets.UTF_8);
        long taskId = createTask(alice, bobId, "dlp-notice.txt", file.length, sha256(file));
        uploadAll(taskId, alice, file);
        postJson("/api/tasks/" + taskId + "/upload/complete", alice, null);

        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        assertEquals(UploadStatus.COMPLETED, stored.getUploadStatus());
        assertEquals(ScanStatus.SKIPPED, stored.getVirusScanStatus(), "默认关闭时病毒扫描应为 SKIPPED");
        assertNotNull(stored.getVirusScanDetail());
        assertNotNull(stored.getVirusScannedAt());
        assertEquals(ScanStatus.HIT, stored.getDlpStatus());
        assertNotNull(stored.getDlpDetail());
        assertTrue(stored.getDlpDetail().contains("手机号"), stored.getDlpDetail());
        assertFalse(stored.getDlpDetail().contains("13800138000"), "DLP 详情不得包含匹配原文");
        // 扫描在加密前完成：落盘仍为密文
        assertTrue(stored.isEncrypted());
        assertTrue(stored.getQuarantinePath().endsWith("payload.enc"), stored.getQuarantinePath());
        byte[] cipher = Files.readAllBytes(Path.of(stored.getQuarantinePath()));
        assertFalse(contains(cipher, "13800138000".getBytes(StandardCharsets.UTF_8)));

        JsonNode detail = getJson("/api/tasks/" + taskId, alice);
        assertEquals("SKIPPED", detail.path("task").path("virusScanStatus").asText());
        assertEquals("HIT", detail.path("task").path("dlpStatus").asText());
        assertTrue(detail.path("task").path("dlpDetail").asText().contains("手机号"));
    }

    @Test
    void dlpBlockingRuleRejectsAndCleansQuarantine() throws Exception {
        String alice = login("alice", "alice123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");

        JsonNode rule = postJson("/api/admin/dlp-rules", admin, Map.of(
                "name", "阻断手机号-" + System.nanoTime(),
                "pattern", "\\b199\\d{8}\\b",
                "severity", "HIGH",
                "action", "BLOCK",
                "enabled", true,
                "description", "集成测试专用阻断规则"));
        long ruleId = rule.path("id").asLong();
        try {
            String content = "紧急：联系 19912345678 处理，请勿外传。\n";
            byte[] file = content.getBytes(StandardCharsets.UTF_8);
            long taskId = createTask(alice, bobId, "dlp-block.txt", file.length, sha256(file));
            uploadAll(taskId, alice, file);

            MvcResult blocked = mvc.perform(post("/api/tasks/{id}/upload/complete", taskId)
                            .header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice)))
                    .andReturn();
            assertEquals(400, blocked.getResponse().getStatus());

            TransferTask stored = taskRepository.findById(taskId).orElseThrow();
            assertEquals(UploadStatus.NOT_STARTED, stored.getUploadStatus());
            assertEquals(ScanStatus.HIT, stored.getDlpStatus());
            assertEquals(0, chunkRecordRepository.countByTaskId(taskId));
            assertNull(stored.getQuarantinePath());
            assertFalse(Files.exists(storageService.quarantineDir(taskId)), "拦截后隔离区应被清理");

            assertTrue(eventTypes(taskId).contains("DLP_BLOCKED"), eventTypes(taskId).toString());
            assertTrue(auditLogRepository.search("DLP 拦截", PageRequest.of(0, 20))
                    .getTotalElements() >= 1);
        } finally {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .delete("/api/admin/dlp-rules/{id}", ruleId)
                            .header(AUTH, bearer(admin)).header(XFF, tokenIp.get(admin)))
                    .andReturn();
        }
    }

    @Test
    void infectedWarnAllowsAndRecordsEvidence() throws Exception {
        String alice = login("alice", "alice123");
        String admin = login("admin", "admin123");
        resetScanAction(admin);
        long bobId = receiverId(alice, "bob");
        VIRUS.set(VirusScanner.ScanResult.infected("命中病毒签名：Eicar-Test-Signature"));

        String content = "病毒告警放行示例文本 13800138000\n";
        byte[] file = content.getBytes(StandardCharsets.UTF_8);
        long taskId = createTask(alice, bobId, "virus-warn.txt", file.length, sha256(file));
        uploadAll(taskId, alice, file);
        postJson("/api/tasks/" + taskId + "/upload/complete", alice, null);

        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        assertEquals(UploadStatus.COMPLETED, stored.getUploadStatus());
        assertEquals(ScanStatus.INFECTED, stored.getVirusScanStatus());
        assertTrue(stored.getVirusScanDetail().contains("Eicar"));
        JsonNode detail = getJson("/api/tasks/" + taskId, alice);
        assertEquals("INFECTED", detail.path("task").path("virusScanStatus").asText());
    }

    @Test
    void infectedBlockRejectsAndCleans() throws Exception {
        String alice = login("alice", "alice123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");
        VIRUS.set(VirusScanner.ScanResult.infected("命中病毒签名：Eicar-Test-Signature"));
        updateConfig(admin, "app.scan.action", "BLOCK");
        try {
            byte[] file = "可疑文件内容\n".getBytes(StandardCharsets.UTF_8);
            long taskId = createTask(alice, bobId, "virus-block.txt", file.length, sha256(file));
            uploadAll(taskId, alice, file);

            MvcResult blocked = mvc.perform(post("/api/tasks/{id}/upload/complete", taskId)
                            .header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice)))
                    .andReturn();
            assertEquals(400, blocked.getResponse().getStatus());

            TransferTask stored = taskRepository.findById(taskId).orElseThrow();
            assertEquals(UploadStatus.NOT_STARTED, stored.getUploadStatus());
            assertEquals(ScanStatus.INFECTED, stored.getVirusScanStatus());
            assertNull(stored.getQuarantinePath());
            assertFalse(Files.exists(storageService.quarantineDir(taskId)));
            assertTrue(eventTypes(taskId).contains("VIRUS_BLOCKED"), eventTypes(taskId).toString());
            assertTrue(auditLogRepository.search("病毒拦截", PageRequest.of(0, 20))
                    .getTotalElements() >= 1);
        } finally {
            resetScanAction(admin);
        }
    }

    @Test
    void regexTestEndpointValidatesAndCountsWithoutEcho() throws Exception {
        String admin = login("admin", "admin123");
        JsonNode hit = postJson("/api/admin/dlp-rules/test", admin, Map.of(
                "pattern", "\\b1[3-9]\\d{9}\\b", "sample", "a 13800138000 b 13900139000"));
        assertTrue(hit.path("matched").asBoolean());
        assertEquals(2, hit.path("matchCount").asInt());
        assertFalse(hit.toString().contains("13800138000"), "测试接口不得回显匹配原文");

        MvcResult invalid = mvc.perform(post("/api/admin/dlp-rules/test")
                        .header(AUTH, bearer(admin)).header(XFF, tokenIp.get(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("pattern", "(", "sample", "x"))))
                .andReturn();
        assertEquals(400, invalid.getResponse().getStatus());
    }

    @Test
    void nonAdminCannotManageDlpRules() throws Exception {
        String alice = login("alice", "alice123");
        MvcResult result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/admin/dlp-rules")
                        .header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice)))
                .andReturn();
        assertEquals(403, result.getResponse().getStatus());
    }

    // ---------------------------------------------------------------- helpers

    private List<String> eventTypes(long taskId) {
        return taskEventRepository.findByTaskIdOrderByCreatedAtAscIdAsc(taskId).stream()
                .map(TaskEvent::getEventType)
                .toList();
    }

    private void resetScanAction(String admin) throws Exception {
        updateConfig(admin, "app.scan.action", "WARN");
    }

    private void updateConfig(String admin, String key, String value) throws Exception {
        postJson("/api/admin/config", admin, Map.of("key", key, "value", value), "PUT");
    }

    private long createTask(String token, long receiverId, String fileName, long size, String sha) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("title", "B2 " + fileName);
        body.put("receiverId", receiverId);
        body.put("srcZoneCode", "INNER");
        body.put("dstZoneCode", "OUTER");
        body.put("fileName", fileName);
        body.put("fileSize", size);
        body.put("fileSha256", sha);
        body.put("chunkSize", CHUNK);
        body.put("maxDownloads", 0);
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
        MvcResult result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token)))
                .andExpect(status().isOk())
                .andReturn();
        return readData(result);
    }

    private JsonNode postJson(String path, String token, Object body) throws Exception {
        return postJson(path, token, body, "POST");
    }

    private JsonNode postJson(String path, String token, Object body, String method) throws Exception {
        var request = "PUT".equals(method)
                ? org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                : post(path);
        request.header(AUTH, bearer(token)).header(XFF, tokenIp.get(token));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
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