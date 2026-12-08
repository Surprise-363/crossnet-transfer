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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * B1a：密级体系 + 留存策略 + 到期物理清理。
 * 覆盖密级 CRUD 与删除保护、默认密级与按密级选审批流、显式 expireDays 覆盖留存天数、
 * 留存清理任务删除过期任务文件、清理后下载 403、事件/审计生成、批量子任务密级与到期继承。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityLevelRetentionIntegrationTest {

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

    /** 独立 H2 库，避免与其它集成测试的命名内存库互相干扰。 */
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_level_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-level-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void securityLevelCrudAndDeletionProtection() throws Exception {
        String alice = login("alice", "alice123");
        String admin = login("admin", "admin123");

        // 已登录用户可读启用的内置密级 A-B-C-D（含留存天数）
        JsonNode levels = getJson("/api/security-levels", alice);
        assertEquals(4, levels.size(), levels.toString());
        assertEquals("A", levels.get(0).path("code").asText());
        assertEquals("B", levels.get(1).path("code").asText());
        assertEquals(90, levels.get(1).path("retentionDays").asInt());
        assertEquals("内部", levels.get(1).path("name").asText());
        assertEquals(365, levels.get(3).path("retentionDays").asInt());

        // 非管理员不可管理密级
        assertEquals(403, status(post("/api/admin/security-levels").header(AUTH, bearer(alice))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", "X", "name", "越权")))));

        JsonNode created = postJson("/api/admin/security-levels", admin, Map.of(
                "code", "E2E_CUSTOM", "name", "自定义密级", "sortOrder", 90,
                "description", "集成测试密级", "retentionDays", 10,
                "secureDelete", true, "enabled", true));
        long customId = created.path("id").asLong();
        assertTrue(customId > 0);
        assertEquals(10, created.path("retentionDays").asInt());
        assertTrue(created.path("secureDelete").asBoolean());
        assertFalse(created.path("builtin").asBoolean());

        // 编码唯一
        assertEquals(409, status(post("/api/admin/security-levels").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", "E2E_CUSTOM", "name", "重复")))));

        JsonNode updated = putJson("/api/admin/security-levels/" + customId, admin, Map.of(
                "name", "自定义密级-改", "sortOrder", 95, "retentionDays", 12, "secureDelete", false,
                "enabled", true));
        assertEquals("自定义密级-改", updated.path("name").asText());
        assertEquals(12, updated.path("retentionDays").asInt());

        // 内置密级不可删除
        JsonNode adminLevels = getJson("/api/admin/security-levels", admin);
        long builtinId = findByCode(adminLevels, "A").path("id").asLong();
        assertEquals(400, status(delete("/api/admin/security-levels/" + builtinId)
                .header(AUTH, bearer(admin))));

        // 默认密级 B 不可停用/删除
        long defaultId = findByCode(adminLevels, "B").path("id").asLong();
        assertEquals(400, status(put("/api/admin/security-levels/" + defaultId).header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("name", "内部", "enabled", false)))));

        // 被任务引用后不可删除
        long bobId = receiverId(alice, "bob");
        createTask(alice, bobId, "密级引用任务", "E2E_CUSTOM", null, 4096);
        assertEquals(409, status(delete("/api/admin/security-levels/" + customId)
                .header(AUTH, bearer(admin))));

        // 未被引用的自定义密级可删除
        JsonNode tmp = postJson("/api/admin/security-levels", admin,
                Map.of("code", "E2E_TMP", "name", "临时密级"));
        assertEquals(200, status(delete("/api/admin/security-levels/" + tmp.path("id").asLong())
                .header(AUTH, bearer(admin))));
        JsonNode afterDelete = getJson("/api/admin/security-levels", admin);
        assertNull(findByCode(afterDelete, "E2E_TMP"));
    }

    @Test
    void defaultLevelFlowSelectionAndExplicitExpireOverride() throws Exception {
        String alice = login("alice", "alice123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");

        // 自定义审批流供密级默认引用
        postJson("/api/admin/flows", admin, Map.of(
                "code", "LEVEL_FLOW_1",
                "name", "密级专用审批",
                "nodes", List.of(Map.of("nodeOrder", 1, "name", "密级审批",
                        "approverType", "PERMISSION", "approverValue", "task:approve", "signType", "ANY"))));

        postJson("/api/admin/security-levels", admin, Map.of(
                "code", "LVL_FLOW", "name", "密级选流程", "retentionDays", 5,
                "defaultFlowCode", "LEVEL_FLOW_1", "enabled", true));
        postJson("/api/admin/security-levels", admin, Map.of(
                "code", "LVL_ZERO", "name", "永久留存", "retentionDays", 0, "enabled", true));
        postJson("/api/admin/security-levels", admin, Map.of(
                "code", "LVL_OFF", "name", "已停用密级", "retentionDays", 1, "enabled", false));

        // 未传密级 → 默认 B（内部），有效期 = 留存 90 天，审批流取系统默认 DEFAULT
        JsonNode defaultTask = createTask(alice, bobId, "默认密级任务", null, null, 2048);
        assertEquals("B", defaultTask.path("securityLevelCode").asText());
        assertEquals("内部", defaultTask.path("securityLevelName").asText());
        assertTrue(withinDays(defaultTask.path("expireAt").asText(), 90));
        assertEquals("DEFAULT", defaultTask.path("flowCode").asText());

        // 按密级选流程 + 留存 5 天
        JsonNode levelTask = createTask(alice, bobId, "密级流程任务", "LVL_FLOW", null, 2048);
        assertEquals("LVL_FLOW", levelTask.path("securityLevelCode").asText());
        assertEquals("LEVEL_FLOW_1", levelTask.path("flowCode").asText());
        assertTrue(withinDays(levelTask.path("expireAt").asText(), 5));

        // 显式 flowCode 优先于密级默认；显式 expireDays 覆盖留存天数
        JsonNode explicit = createTask(alice, bobId, "显式覆盖任务", "LVL_FLOW", 3, 2048,
                "b".repeat(64), "DEFAULT");
        assertEquals("DEFAULT", explicit.path("flowCode").asText());
        assertTrue(withinDays(explicit.path("expireAt").asText(), 3));

        // retentionDays=0 且未传 expireDays → 无到期时间
        JsonNode permanent = createTask(alice, bobId, "永久留存款", "LVL_ZERO", null, 2048);
        assertTrue(permanent.path("expireAt").isNull(), permanent.toString());

        // expireDays=0 显式表示长期有效
        JsonNode explicitZero = createTask(alice, bobId, "显式永久", "LVL_FLOW", 0, 2048);
        assertTrue(explicitZero.path("expireAt").isNull(), explicitZero.toString());

        // 停用/不存在的密级拒绝创建
        assertEquals(400, status(post("/api/tasks").header(AUTH, bearer(alice))
                .header(XFF, tokenIp.get(alice)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "title", "停用密级", "receiverId", bobId, "fileName", "x.bin",
                        "fileSize", 1024, "fileSha256", "a".repeat(64),
                        "srcZoneCode", "INNER", "dstZoneCode", "OUTER",
                        "securityLevelCode", "LVL_OFF")))));
        assertEquals(400, status(post("/api/tasks").header(AUTH, bearer(alice))
                .header(XFF, tokenIp.get(alice)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "title", "未知密级", "receiverId", bobId, "fileName", "x.bin",
                        "fileSize", 1024, "fileSha256", "a".repeat(64),
                        "srcZoneCode", "INNER", "dstZoneCode", "OUTER",
                        "securityLevelCode", "NOT_EXIST")))));
    }

    @Test
    void retentionCleanupPurgesExpiredTaskAndBlocksDownload() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");

        // 完整流程产生接收区文件（密级 A：留存 30 天）
        byte[] content = "retention-cleanup-payload".getBytes(StandardCharsets.UTF_8);
        JsonNode task = createTask(alice, bobId, "留存清理任务", "A", null, content.length,
                sha256(content), null);
        long taskId = task.path("id").asLong();
        assertEquals("A", task.path("securityLevelCode").asText());
        assertEquals("公开", task.path("securityLevelName").asText());
        uploadTask(taskId, alice, content);
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));
        postJson("/api/tasks/" + taskId + "/receive", bob, null);

        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        String releasedPath = stored.getReleasedPath();
        assertNotNull(releasedPath);
        Path releasedFile = Path.of(releasedPath);
        assertTrue(Files.isRegularFile(releasedFile));

        // 另建一个未到期任务，验证不会被误清理
        JsonNode keepTask = createTask(alice, bobId, "未到期任务", "A", null, 512);
        long keepId = keepTask.path("id").asLong();

        // 模拟到期：直接把 expireAt 置为过去
        stored.setExpireAt(Instant.now().minus(1, ChronoUnit.DAYS));
        taskRepository.save(stored);

        RetentionCleanupService.CleanupResult result = retentionCleanupService.purgeDue();
        assertTrue(result.purged() >= 1, result.toString());
        assertEquals(0, result.failed());

        // 清理结果：文件删除、releasedPath 清空、purgedAt 置位
        TransferTask purged = taskRepository.findById(taskId).orElseThrow();
        assertNotNull(purged.getPurgedAt());
        assertNull(purged.getReleasedPath());
        assertFalse(Files.exists(releasedFile));
        assertNull(taskRepository.findById(keepId).orElseThrow().getPurgedAt());

        // 清理后下载 403（消息说明按留存策略清理）
        MvcResult download = mvc.perform(get("/api/tasks/{id}/download", taskId)
                        .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob)))
                .andReturn();
        assertEquals(403, download.getResponse().getStatus());
        String message = objectMapper.readTree(download.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("message").asText();
        assertTrue(message.contains("留存策略"), message);

        // 下载起始与 token 内容接口同样 403
        assertEquals(403, status(post("/api/tasks/{id}/download/start", taskId)
                .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob))));

        // permissions.canDownload 同步为 false，详情返回 purgedAt
        JsonNode detail = getJson("/api/tasks/" + taskId, bob);
        assertFalse(detail.path("permissions").path("canDownload").asBoolean());
        assertFalse(detail.path("task").path("purgedAt").isNull());
        assertTrue(eventTypes(detail).contains("RETENTION_PURGED"), detail.path("events").toString());

        // 审计记录“留存清理”
        JsonNode audits = getJson("/api/audit-logs?keyword=留存清理&page=1&size=50", admin);
        assertTrue(audits.path("total").asLong() >= 1, audits.toString());

        // 定时任务已种子化并可执行（注册表驱动）
        JsonNode jobs = getJson("/api/admin/jobs", admin);
        JsonNode cleanupJob = findByCode(jobs, "retention-cleanup");
        assertNotNull(cleanupJob);
        assertTrue(cleanupJob.path("enabled").asBoolean());
        assertEquals(86_400_000L, cleanupJob.path("intervalMs").asLong());
        JsonNode run = postJson("/api/admin/jobs/" + cleanupJob.path("id").asLong() + "/run", admin, null);
        assertEquals("SUCCESS", run.path("status").asText());

        // 重复清理不产生副作用
        assertFalse(retentionCleanupService.purgeOne(taskId));
    }

    @Test
    void batchSubTasksInheritSecurityLevelAndRetention() throws Exception {
        String alice = login("alice", "alice123");
        long bobId = receiverId(alice, "bob");

        JsonNode batch = createBatch(alice, bobId, "C", null);
        assertEquals("C", batch.path("securityLevelCode").asText());
        assertEquals("秘密", batch.path("securityLevelName").asText());
        for (JsonNode child : batch.path("children")) {
            assertEquals("C", child.path("securityLevelCode").asText());
            assertEquals("秘密", child.path("securityLevelName").asText());
            assertTrue(withinDays(child.path("expireAt").asText(), 180), child.toString());
        }

        JsonNode explicit = createBatch(alice, bobId, "C", 2);
        for (JsonNode child : explicit.path("children")) {
            assertTrue(withinDays(child.path("expireAt").asText(), 2), child.toString());
        }

        JsonNode defaulted = createBatch(alice, bobId, null, null);
        assertEquals("B", defaulted.path("securityLevelCode").asText());
        assertEquals("内部", defaulted.path("securityLevelName").asText());
        for (JsonNode child : defaulted.path("children")) {
            assertEquals("B", child.path("securityLevelCode").asText());
        }
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode createTask(String token, long receiverId, String title, String levelCode,
                                Integer expireDays, long size) throws Exception {
        return createTask(token, receiverId, title, levelCode, expireDays, size, "b".repeat(64), null);
    }

    private JsonNode createTask(String token, long receiverId, String title, String levelCode,
                                Integer expireDays, long size, String fileSha256,
                                String flowCode) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
        body.put("receiverId", receiverId);
        body.put("srcZoneCode", "INNER");
        body.put("dstZoneCode", "OUTER");
        body.put("fileName", title + ".bin");
        body.put("fileSize", size);
        body.put("fileSha256", fileSha256);
        body.put("chunkSize", CHUNK);
        if (levelCode != null) {
            body.put("securityLevelCode", levelCode);
        }
        if (expireDays != null) {
            body.put("expireDays", expireDays);
        }
        if (flowCode != null) {
            body.put("flowCode", flowCode);
        }
        return postJson("/api/tasks", token, body);
    }

    private JsonNode createBatch(String token, long receiverId, String levelCode, Integer expireDays)
            throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("title", "密级批量-" + System.nanoTime());
        body.put("receiverId", receiverId);
        body.put("srcZoneCode", "INNER");
        body.put("dstZoneCode", "OUTER");
        body.put("files", List.of(Map.of("fileName", "level-batch.bin", "fileSize", 512,
                "fileSha256", "c".repeat(64), "chunkSize", CHUNK)));
        if (levelCode != null) {
            body.put("securityLevelCode", levelCode);
        }
        if (expireDays != null) {
            body.put("expireDays", expireDays);
        }
        return postJson("/api/batches", token, body);
    }

    private void uploadTask(long taskId, String token, byte[] content) throws Exception {
        postJson("/api/tasks/" + taskId + "/upload/init", token, null);
        int total = (int) Math.ceil((double) content.length / CHUNK);
        for (int index = 0; index < total; index++) {
            int start = index * CHUNK;
            int end = Math.min(start + CHUNK, content.length);
            byte[] chunk = Arrays.copyOfRange(content, start, end);
            MockMultipartFile part = new MockMultipartFile("file", index + ".part",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE, chunk);
            mvc.perform(multipart("/api/tasks/{id}/upload/chunks/{index}", taskId, index)
                            .file(part)
                            .header(AUTH, bearer(token))
                            .header(XFF, tokenIp.get(token)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        }
        postJson("/api/tasks/" + taskId + "/upload/complete", token, null);
    }

    private boolean withinDays(String isoTime, long days) {
        if (isoTime == null || isoTime.isBlank() || "null".equals(isoTime)) {
            return false;
        }
        Instant expected = Instant.now().plus(days, ChronoUnit.DAYS);
        Instant actual = Instant.parse(isoTime);
        return Math.abs(ChronoUnit.MINUTES.between(expected, actual)) <= 30;
    }

    private JsonNode findByCode(JsonNode array, String code) {
        for (JsonNode node : array) {
            if (code.equals(node.path("code").asText())) {
                return node;
            }
        }
        return null;
    }

    private List<String> eventTypes(JsonNode detail) {
        List<String> types = new ArrayList<>();
        for (JsonNode event : detail.path("events")) {
            types.add(event.path("eventType").asText());
        }
        return types;
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", password))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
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
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn();
        return readData(result);
    }

    private JsonNode postJson(String path, String token, Object body) throws Exception {
        var request = post(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(request)
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn();
        return readData(result);
    }

    private JsonNode putJson(String path, String token, Object body) throws Exception {
        MvcResult result = mvc.perform(put(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn();
        return readData(result);
    }

    private int status(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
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