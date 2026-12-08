package com.crossnet.transfer;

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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 批量传输：父任务 + 子任务创建/上传/提交/审批/接收/ZIP 下载，以及同安全域秒传。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BatchFlowIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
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

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry registry) {
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-batch-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void batchLifecycleAndZipDownloadAndDedup() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String carol = login("carol", "carol123");
        long bobId = receiverId(alice, "bob");

        byte[] fileA = new byte[1_500_000];
        byte[] fileB = new byte[1_000_000];
        new Random(3).nextBytes(fileA);
        new Random(4).nextBytes(fileB);
        String shaA = sha256Hex(fileA);
        String shaB = sha256Hex(fileB);
        int chunkSize = 1024 * 1024;

        // 1. 创建批次：2 个文件 → 2 个子任务
        Map<String, Object> batchRequest = new HashMap<>();
        batchRequest.put("title", "集成测试-批量传输");
        batchRequest.put("receiverId", bobId);
        batchRequest.put("srcZoneCode", "INNER");
        batchRequest.put("dstZoneCode", "OUTER");
        batchRequest.put("files", List.of(
                Map.of("fileName", "batch-a.bin", "fileSize", fileA.length, "fileSha256", shaA, "chunkSize", chunkSize),
                Map.of("fileName", "batch-b.bin", "fileSize", fileB.length, "fileSha256", shaB, "chunkSize", chunkSize)));
        JsonNode batch = postJson("/api/batches", alice, batchRequest);
        long batchId = batch.path("id").asLong();
        assertEquals(2, batch.path("totalFiles").asInt());
        assertEquals(2, batch.path("children").size());
        assertEquals("DRAFT", batch.path("status").asText());
        assertEquals("INNER", batch.path("senderZone").asText());
        assertEquals("OUTER", batch.path("receiverZone").asText());
        assertTrue(batch.path("permissions").path("canUpload").asBoolean());

        long childA = -1;
        long childB = -1;
        for (JsonNode child : batch.path("children")) {
            assertEquals(batchId, child.path("batchId").asLong());
            assertEquals("NOT_STARTED", child.path("uploadStatus").asText());
            assertFalse(child.path("dedup").asBoolean());
            if ("batch-a.bin".equals(child.path("fileName").asText())) {
                childA = child.path("id").asLong();
            } else {
                childB = child.path("id").asLong();
            }
        }
        assertTrue(childA > 0 && childB > 0);

        // 2. 上传两个子任务（复用 /tasks/{id}/upload/*）
        uploadAll(childA, alice, fileA, chunkSize);
        uploadAll(childB, alice, fileB, chunkSize);

        JsonNode uploaded = getJson("/api/batches/" + batchId, alice);
        assertEquals(2, uploaded.path("completedUploads").asInt());
        assertTrue(uploaded.path("permissions").path("canSubmit").asBoolean());

        // 3. 提交：非发送人 / 发送人
        MvcResult bobSubmit = mvc.perform(post("/api/batches/{id}/submit", batchId)
                        .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob)))
                .andReturn();
        assertEquals(403, bobSubmit.getResponse().getStatus());
        JsonNode submitted = postJson("/api/batches/" + batchId + "/submit", alice, null);
        assertEquals("PENDING_APPROVAL", submitted.path("status").asText());

        // 4. 审批：普通用户不可批，审批员逐子任务通过
        MvcResult aliceApprove = mvc.perform(post("/api/batches/{id}/approve", batchId)
                        .header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn();
        assertEquals(403, aliceApprove.getResponse().getStatus());
        JsonNode approved = postJson("/api/batches/" + batchId + "/approve", approver,
                Map.of("comment", "批量同意"));
        assertEquals("TRANSFERRED", approved.path("status").asText());
        for (JsonNode child : approved.path("children")) {
            assertEquals("TRANSFERRED", child.path("status").asText());
        }

        // 5. 接收 + ZIP 下载（仅接收人）
        MvcResult aliceReceive = mvc.perform(post("/api/batches/{id}/receive", batchId)
                        .header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice)))
                .andReturn();
        assertEquals(403, aliceReceive.getResponse().getStatus());
        JsonNode received = postJson("/api/batches/" + batchId + "/receive", bob, null);
        assertEquals("RECEIVED", received.path("status").asText());
        assertTrue(received.path("permissions").path("canDownload").asBoolean());

        MvcResult carolZip = mvc.perform(get("/api/batches/{id}/download", batchId)
                        .header(AUTH, bearer(carol)).header(XFF, tokenIp.get(carol)))
                .andReturn();
        assertEquals(403, carolZip.getResponse().getStatus());

        MvcResult zipResult = downloadZip(batchId, bob);
        assertEquals(200, zipResult.getResponse().getStatus());
        assertEquals("application/zip", zipResult.getResponse().getContentType());
        Map<String, byte[]> entries = readZip(zipResult.getResponse().getContentAsByteArray());
        assertEquals(2, entries.size());
        assertArrayEquals(fileA, entries.get("batch-a.bin"));
        assertArrayEquals(fileB, entries.get("batch-b.bin"));

        // ZIP 下载对每个子任务计数 +1，且审计只记一次“批量下载”
        JsonNode afterZip = getJson("/api/batches/" + batchId, bob);
        for (JsonNode child : afterZip.path("children")) {
            assertEquals(1, child.path("downloadCount").asInt());
        }
        JsonNode audits = getJson("/api/audit-logs?keyword=批量下载&page=1&size=50", login("admin", "admin123"));
        assertTrue(audits.path("total").asLong() >= 1);

        // 6. 秒传：同发送人/接收人/区域/哈希的已摆渡文件，第二批直接 COMPLETED 且无分片
        Map<String, Object> dedupRequest = new HashMap<>();
        dedupRequest.put("title", "集成测试-批量秒传");
        dedupRequest.put("receiverId", bobId);
        dedupRequest.put("srcZoneCode", "INNER");
        dedupRequest.put("dstZoneCode", "OUTER");
        dedupRequest.put("files", List.of(
                Map.of("fileName", "batch-a-copy.bin", "fileSize", fileA.length,
                        "fileSha256", shaA, "chunkSize", chunkSize)));
        JsonNode dedupBatch = postJson("/api/batches", alice, dedupRequest);
        long dedupBatchId = dedupBatch.path("id").asLong();
        JsonNode dedupChild = dedupBatch.path("children").get(0);
        assertEquals("COMPLETED", dedupChild.path("uploadStatus").asText());
        assertTrue(dedupChild.path("dedup").asBoolean());
        assertEquals(childA, dedupChild.path("dedupSourceTaskId").asLong());
        long dedupChildId = dedupChild.path("id").asLong();

        JsonNode dedupStatus = getJson("/api/tasks/" + dedupChildId + "/upload/status", alice);
        assertEquals(0, dedupStatus.path("uploadedChunkCount").asInt());

        // 秒传任务审批后可从隔离区摆渡，下载内容 SHA 一致
        postJson("/api/batches/" + dedupBatchId + "/submit", alice, null);
        postJson("/api/batches/" + dedupBatchId + "/approve", approver, Map.of("comment", "秒传同意"));
        MvcResult dedupZip = downloadZip(dedupBatchId, bob);
        Map<String, byte[]> dedupEntries = readZip(dedupZip.getResponse().getContentAsByteArray());
        assertEquals(1, dedupEntries.size());
        assertArrayEquals(fileA, dedupEntries.get("batch-a-copy.bin"));

        JsonNode dedupAudits = getJson("/api/audit-logs?keyword=秒传&page=1&size=50", login("admin", "admin123"));
        assertTrue(dedupAudits.path("total").asLong() >= 1);

        // 7. 参数校验：空文件列表 400
        Map<String, Object> emptyRequest = new HashMap<>();
        emptyRequest.put("title", "空批次");
        emptyRequest.put("receiverId", bobId);
        emptyRequest.put("files", List.of());
        MvcResult empty = mvc.perform(post("/api/batches")
                        .header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(emptyRequest)))
                .andReturn();
        assertEquals(400, empty.getResponse().getStatus());
    }

    private MvcResult downloadZip(long batchId, String token) throws Exception {
        MvcResult pending = mvc.perform(get("/api/batches/{id}/download", batchId)
                        .header(AUTH, bearer(token)).header(XFF, tokenIp.get(token)))
                .andReturn();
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
                zip.closeEntry();
            }
        }
        return entries;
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

    private long receiverId(String senderToken, String username) throws Exception {
        JsonNode options = getJson("/api/users/options", senderToken);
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

    private void uploadAll(long taskId, String token, byte[] file, int chunkSize) throws Exception {
        postJson("/api/tasks/" + taskId + "/upload/init", token, null);
        int total = (int) Math.ceil((double) file.length / chunkSize);
        List<Integer> indexes = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            indexes.add(index);
            int start = index * chunkSize;
            int end = Math.min(start + chunkSize, file.length);
            byte[] chunk = Arrays.copyOfRange(file, start, end);
            MockMultipartFile part = new MockMultipartFile("file", index + ".part",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE, chunk);
            mvc.perform(multipart("/api/tasks/{id}/upload/chunks/{index}", taskId, index)
                            .file(part)
                            .header(AUTH, bearer(token))
                            .header(XFF, tokenIp.get(token)))
                    .andExpect(status().isOk());
        }
        postJson("/api/tasks/" + taskId + "/upload/complete", token, null);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}