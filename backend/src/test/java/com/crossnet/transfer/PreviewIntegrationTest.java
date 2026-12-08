package com.crossnet.transfer;

import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.repository.TransferTaskRepository;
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
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * C 在线预览集成测试（显式开启加密，独立 H2 库与临时存储）：
 * 文本任务发送人/接收人预览内容一致（经解密）、无关用户 403、清理后 403、不支持类型 415、meta supported、审计“预览文件”。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PreviewIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
    private static final int CHUNK = 1024 * 1024;
    private static final String TEXT_CONTENT =
            "跨网预览验收文本 PREVIEW-CHECK\n第二行：在线预览仅用于查看，禁止外传。\n";
    private static final String KEK_BASE64 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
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

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_preview_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
        registry.add("app.crypto.enabled", () -> "true");
        registry.add("app.crypto.kek", () -> KEK_BASE64);
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-preview-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void previewTextTaskForSenderAndReceiverWithGuardsAndAudit() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String carol = login("carol", "carol123");
        String admin = login("admin", "admin123");
        long bobId = receiverId(alice, "bob");

        byte[] text = TEXT_CONTENT.getBytes(StandardCharsets.UTF_8);
        long taskId = createTask(alice, bobId, "预览文本任务", "preview-note.txt", text.length, sha256(text));
        uploadAll(taskId, alice, text);

        // 加密任务：隔离区只有密文，预览必须经解密流返回明文
        TransferTask stored = taskRepository.findById(taskId).orElseThrow();
        assertTrue(stored.isEncrypted());
        assertTrue(stored.getQuarantinePath().endsWith("payload.enc"));

        // 发送人预览：200、text/plain、inline/no-store/nosniff、内容与原文一致
        MvcResult senderPreview = preview(taskId, alice);
        assertEquals(200, senderPreview.getResponse().getStatus());
        assertTrue(senderPreview.getResponse().getContentType().startsWith("text/plain"),
                senderPreview.getResponse().getContentType());
        assertEquals(TEXT_CONTENT,
                new String(senderPreview.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
        assertEquals(text.length, senderPreview.getResponse().getContentLengthLong());
        String disposition = senderPreview.getResponse().getHeader("Content-Disposition");
        assertNotNull(disposition);
        assertTrue(disposition.startsWith("inline"), disposition);
        assertEquals("no-store", senderPreview.getResponse().getHeader("Cache-Control"));
        assertEquals("nosniff", senderPreview.getResponse().getHeader("X-Content-Type-Options"));

        // meta：supported=true、类型与大小正确
        JsonNode meta = getJson("/api/tasks/" + taskId + "/preview/meta", alice);
        assertTrue(meta.path("supported").asBoolean(), meta.toString());
        assertEquals("text/plain", meta.path("mime").asText());
        assertEquals(text.length, meta.path("size").asLong());

        // 无关用户（非发送人/接收人/审批员）预览 403
        MvcResult carolPreview = preview(taskId, carol);
        assertEquals(403, carolPreview.getResponse().getStatus());
        MvcResult carolMeta = mvc.perform(get("/api/tasks/{id}/preview/meta", taskId)
                .header(AUTH, bearer(carol)).header(XFF, tokenIp.get(carol))).andReturn();
        assertEquals(403, carolMeta.getResponse().getStatus());

        // 摆渡后接收人预览 released 文件，内容仍一致
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));
        MvcResult receiverPreview = preview(taskId, bob);
        assertEquals(200, receiverPreview.getResponse().getStatus());
        assertEquals(TEXT_CONTENT,
                new String(receiverPreview.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));

        // 不支持类型（随机二进制 → application/octet-stream）：预览 415，meta supported=false
        byte[] binary = new byte[512];
        new Random(9).nextBytes(binary);
        long binaryTaskId = createTask(alice, bobId, "预览不支持类型", "preview-binary.bin",
                binary.length, sha256(binary));
        uploadAll(binaryTaskId, alice, binary);
        assertEquals(415, preview(binaryTaskId, alice).getResponse().getStatus());
        JsonNode binaryMeta = getJson("/api/tasks/" + binaryTaskId + "/preview/meta", alice);
        assertFalse(binaryMeta.path("supported").asBoolean(), binaryMeta.toString());

        // 审计“预览文件”：包含任务与文件名，且不含文件内容
        JsonNode audits = auditLogs(admin, "预览文件");
        JsonNode matched = null;
        for (JsonNode item : audits) {
            if ("预览文件".equals(item.path("action").asText())
                    && item.path("targetId").asLong() == taskId) {
                matched = item;
                break;
            }
        }
        assertNotNull(matched, audits.toString());
        assertTrue(matched.path("detail").asText().contains("preview-note.txt"), matched.toString());
        assertFalse(matched.path("detail").asText().contains("PREVIEW-CHECK"), matched.toString());
    }

    @Test
    void previewRejectsPurgedTask() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        long bobId = receiverId(alice, "bob");

        byte[] text = TEXT_CONTENT.getBytes(StandardCharsets.UTF_8);
        long taskId = createTask(alice, bobId, "预览清理任务", "purged-preview.txt", text.length, sha256(text));
        uploadAll(taskId, alice, text);
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));
        assertEquals(200, preview(taskId, bob).getResponse().getStatus());

        TransferTask task = taskRepository.findById(taskId).orElseThrow();
        task.setPurgedAt(Instant.now());
        taskRepository.save(task);

        MvcResult purged = preview(taskId, bob);
        assertEquals(403, purged.getResponse().getStatus());
        assertTrue(new String(purged.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)
                .contains("留存策略清理"));
        MvcResult purgedMeta = mvc.perform(get("/api/tasks/{id}/preview/meta", taskId)
                .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob))).andReturn();
        assertEquals(403, purgedMeta.getResponse().getStatus());
    }

    // ---------------------------------------------------------------- helpers

    private long createTask(String token, long receiverId, String title, String fileName, long size, String sha)
            throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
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
        postJson("/api/tasks/" + taskId + "/upload/complete", token, null);
    }

    private MvcResult preview(long taskId, String token) throws Exception {
        return mvc.perform(get("/api/tasks/{id}/preview", taskId)
                .header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))).andReturn();
    }

    private JsonNode auditLogs(String token, String keyword) throws Exception {
        MvcResult result = mvc.perform(get("/api/audit-logs")
                        .param("keyword", keyword)
                        .param("page", "1")
                        .param("size", "100")
                        .header(AUTH, bearer(token))
                        .header(XFF, tokenIp.get(token)))
                .andExpect(status().isOk())
                .andReturn();
        return readData(result).path("items");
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

    private String bearer(String token) {
        return "Bearer " + token;
    }

    static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(data));
    }
}