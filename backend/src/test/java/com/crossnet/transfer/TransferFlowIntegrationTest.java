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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransferFlowIntegrationTest {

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
            return Files.createTempDirectory("crossnet-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void completeCrossNetworkTransferFlow() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String carol = login("carol", "carol123");
        String admin = login("admin", "admin123");
        long adminId = getJson("/api/auth/me", admin).path("id").asLong();

        JsonNode options = getJson("/api/users/options", alice);
        long bobId = -1;
        for (JsonNode option : options) {
            if ("bob".equals(option.path("username").asText())) {
                bobId = option.path("id").asLong();
            }
        }
        assertNotNull(bobId);

        byte[] file = new byte[2_500_000];
        new Random(7).nextBytes(file);
        String sha = sha256Hex(file);
        int chunkSize = 1024 * 1024;

        Map<String, Object> create = new HashMap<>();
        create.put("title", "集成测试-跨网传输");
        create.put("receiverId", bobId);
        create.put("remark", "JUnit MockMvc");
        create.put("fileName", "integration-test.bin");
        create.put("fileSize", file.length);
        create.put("fileSha256", sha);
        create.put("chunkSize", chunkSize);
        JsonNode task = postJson("/api/tasks", alice, create);
        long taskId = task.path("id").asLong();
        assertEquals(3, task.path("totalChunks").asInt());
        assertEquals("DRAFT", task.path("status").asText());

        postJson("/api/tasks/" + taskId + "/upload/init", alice, null);
        uploadChunk(taskId, alice, file, 0, chunkSize);
        uploadChunk(taskId, alice, file, 1, chunkSize);

        JsonNode statusNode = getJson("/api/tasks/" + taskId + "/upload/status", alice);
        assertEquals(2, statusNode.path("uploadedChunkCount").asInt());
        assertEquals(chunkSize * 2L, statusNode.path("uploadedBytes").asLong());

        JsonNode resume = postJson("/api/tasks/" + taskId + "/upload/init", alice, null);
        assertEquals(2, resume.path("uploadedChunks").size());
        assertEquals(0, resume.path("uploadedChunks").get(0).asInt());
        assertEquals(1, resume.path("uploadedChunks").get(1).asInt());

        uploadChunk(taskId, alice, file, 2, chunkSize);
        JsonNode complete = postJson("/api/tasks/" + taskId + "/upload/complete", alice, null);
        assertEquals(sha, complete.path("sha256").asText());

        JsonNode afterUpload = getJson("/api/tasks/" + taskId, alice);
        assertFalse(afterUpload.path("task").path("detectedMimeType").asText().isBlank());
        assertEquals(1, afterUpload.path("task").path("maxDownloads").asInt());

        postJson("/api/tasks/" + taskId + "/submit", alice, null);

        MvcResult forbidden = mvc.perform(post("/api/tasks/{id}/approve", taskId)
                        .header(AUTH, bearer(alice))
                        .header(XFF, tokenIp.get(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn();
        assertEquals(403, forbidden.getResponse().getStatus());

        JsonNode delegated = postJson("/api/tasks/" + taskId + "/delegate-approval", approver,
                Map.of("approverId", adminId, "comment", "转管理员复核"));
        assertEquals("系统管理员", delegated.path("assignedApproverName").asText());

        JsonNode delegatedDetail = getJson("/api/tasks/" + taskId, approver);
        assertEquals("DELEGATED", delegatedDetail.path("events").get(
                delegatedDetail.path("events").size() - 1).path("eventType").asText());

        MvcResult afterDelegate = mvc.perform(post("/api/tasks/{id}/approve", taskId)
                        .header(AUTH, bearer(approver))
                        .header(XFF, tokenIp.get(approver))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn();
        assertEquals(403, afterDelegate.getResponse().getStatus());

        postJson("/api/tasks/" + taskId + "/approve", admin, Map.of("comment", "集成测试通过"));
        JsonNode transferred = getJson("/api/tasks/" + taskId, bob);
        assertEquals("TRANSFERRED", transferred.path("task").path("status").asText());
        assertEquals(2, transferred.path("approvals").size());
        assertEquals("DELEGATE", transferred.path("approvals").get(0).path("action").asText());
        assertEquals("APPROVE", transferred.path("approvals").get(1).path("action").asText());
        assertEquals(true, transferred.path("permissions").path("canDownload").asBoolean());

        JsonNode counts = getJson("/api/tasks/approval-counts", approver);
        assertTrue(counts.path("handled").asLong() >= 1);

        MvcResult carolDownload = mvc.perform(get("/api/tasks/{id}/download", taskId)
                        .header(AUTH, bearer(carol))
                        .header(XFF, tokenIp.get(carol)))
                .andReturn();
        assertEquals(403, carolDownload.getResponse().getStatus());

        postJson("/api/tasks/" + taskId + "/receive", bob, null);
        JsonNode received = getJson("/api/tasks/" + taskId, bob);
        assertEquals("RECEIVED", received.path("task").path("status").asText());

        List<String> eventTypes = new java.util.ArrayList<>();
        received.path("events").forEach(event -> eventTypes.add(event.path("eventType").asText()));
        assertTrue(eventTypes.containsAll(List.of("CREATED", "UPLOAD_COMPLETED", "SUBMITTED",
                "DELEGATED", "APPROVED", "TRANSFERRED", "RECEIVED")));

        MvcResult download = mvc.perform(get("/api/tasks/{id}/download", taskId)
                        .header(AUTH, bearer(bob))
                        .header(XFF, tokenIp.get(bob)))
                .andExpect(status().isOk())
                .andReturn();
        assertArrayEquals(file, download.getResponse().getContentAsByteArray());

        MvcResult exceeded = mvc.perform(get("/api/tasks/{id}/download", taskId)
                        .header(AUTH, bearer(bob))
                        .header(XFF, tokenIp.get(bob)))
                .andReturn();
        assertEquals(403, exceeded.getResponse().getStatus());

        JsonNode templates = getJson("/api/mail/templates", admin);
        assertTrue(templates.size() >= 6);
        JsonNode mailRecords = getJson("/api/mail/records?page=1&size=20", admin);
        assertEquals(0, mailRecords.path("total").asLong());

        JsonNode overview = getJson("/api/stats/overview?days=7", admin);
        assertTrue(overview.path("totalTasks").asLong() >= 1);
        assertTrue(overview.path("daily").size() >= 1);
        assertTrue(overview.path("statusCounts").size() >= 1);

        MvcResult forbiddenStats = mvc.perform(get("/api/stats/overview").header(AUTH, bearer(alice))
                        .header(XFF, tokenIp.get(alice)))
                .andReturn();
        assertEquals(403, forbiddenStats.getResponse().getStatus());
    }

    @Test
    void blocksDangerousExtensionOnCreate() throws Exception {
        String alice = login("alice", "alice123");
        JsonNode options = getJson("/api/users/options", alice);
        long bobId = -1;
        for (JsonNode option : options) {
            if ("bob".equals(option.path("username").asText())) {
                bobId = option.path("id").asLong();
            }
        }

        Map<String, Object> create = new HashMap<>();
        create.put("title", "危险扩展名");
        create.put("receiverId", bobId);
        create.put("fileName", "malware.exe");
        create.put("fileSize", 128);
        create.put("fileSha256", "a".repeat(64));
        create.put("chunkSize", 1024 * 1024);

        MvcResult blocked = mvc.perform(post("/api/tasks")
                        .header(AUTH, bearer(alice))
                        .header(XFF, tokenIp.get(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(create)))
                .andReturn();
        assertEquals(400, blocked.getResponse().getStatus());
    }

    @Test
    void rejectsInvalidCredentialsAndUnreadTasks() throws Exception {
        MvcResult badLogin = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", "alice", "password", "wrong-password"))))
                .andReturn();
        assertEquals(401, badLogin.getResponse().getStatus());

        MvcResult noToken = mvc.perform(get("/api/tasks")).andReturn();
        assertEquals(401, noToken.getResponse().getStatus());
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

    private void uploadChunk(long taskId, String token, byte[] file, int index, int chunkSize) throws Exception {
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

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}