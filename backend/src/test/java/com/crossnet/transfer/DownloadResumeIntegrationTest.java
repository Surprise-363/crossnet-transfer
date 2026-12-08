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
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 断点续传下载：start 签发令牌并计数，Range 内容请求 206 且不重复计数，令牌校验失败 403。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DownloadResumeIntegrationTest {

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
            return Files.createTempDirectory("crossnet-download-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void resumeDownloadWithRangeAndTokenChecks() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        String carol = login("carol", "carol123");
        long bobId = receiverId(alice, "bob");

        byte[] file = new byte[3 * 1024 * 1024 + 17];
        new Random(11).nextBytes(file);
        String sha = sha256Hex(file);
        int chunkSize = 1024 * 1024;

        Map<String, Object> create = new HashMap<>();
        create.put("title", "集成测试-断点续传下载");
        create.put("receiverId", bobId);
        create.put("fileName", "resume-download.bin");
        create.put("fileSize", file.length);
        create.put("fileSha256", sha);
        create.put("chunkSize", chunkSize);
        create.put("maxDownloads", 1);
        long taskId = postJson("/api/tasks", alice, create).path("id").asLong();
        uploadAll(taskId, alice, file, chunkSize);
        postJson("/api/tasks/" + taskId + "/upload/complete", alice, null);
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));

        // 非接收人 start 被拒
        MvcResult carolStart = mvc.perform(post("/api/tasks/{id}/download/start", taskId)
                        .header(AUTH, bearer(carol)).header(XFF, tokenIp.get(carol)))
                .andReturn();
        assertEquals(403, carolStart.getResponse().getStatus());

        JsonNode start = postJson("/api/tasks/" + taskId + "/download/start", bob, null);
        String downloadToken = start.path("downloadToken").asText();
        assertFalse(downloadToken.isBlank());
        assertEquals(file.length, start.path("fileSize").asLong());
        assertEquals(sha, start.path("fileSha256").asText());

        // 前 1MB Range 请求：206 + Content-Range + 不重复计数
        MvcResult ranged = downloadContent(taskId, bob, downloadToken, "bytes=0-1048575");
        assertEquals(206, ranged.getResponse().getStatus());
        assertEquals("bytes 0-1048575/" + file.length,
                ranged.getResponse().getHeader("Content-Range"));
        assertEquals("bytes", ranged.getResponse().getHeader("Accept-Ranges"));
        assertEquals(1048576L, ranged.getResponse().getContentLengthLong());
        assertArrayEquals(Arrays.copyOfRange(file, 0, 1024 * 1024), ranged.getResponse().getContentAsByteArray());

        // 中段 Range
        MvcResult middle = downloadContent(taskId, bob, downloadToken, "bytes=1048576-2097151");
        assertEquals(206, middle.getResponse().getStatus());
        assertArrayEquals(Arrays.copyOfRange(file, 1024 * 1024, 2 * 1024 * 1024),
                middle.getResponse().getContentAsByteArray());

        // 无 Range：200 整文件
        MvcResult full = downloadContent(taskId, bob, downloadToken, null);
        assertEquals(200, full.getResponse().getStatus());
        assertEquals(file.length, full.getResponse().getContentAsByteArray().length);
        assertEquals(sha, sha256Hex(full.getResponse().getContentAsByteArray()));

        // 计数只在 start 时 +1
        JsonNode detail = getJson("/api/tasks/" + taskId, bob);
        assertEquals(1, detail.path("task").path("downloadCount").asInt());

        // 令牌被篡改 / 与任务不匹配 → 403
        MvcResult tampered = downloadContent(taskId, bob, downloadToken + "x", null);
        assertEquals(403, tampered.getResponse().getStatus());
        MvcResult authTokenAsDownload = downloadContent(taskId, bob, bob, null);
        assertEquals(403, authTokenAsDownload.getResponse().getStatus());

        // 次数已用尽：再次 start 被拒
        MvcResult exhausted = mvc.perform(post("/api/tasks/{id}/download/start", taskId)
                        .header(AUTH, bearer(bob)).header(XFF, tokenIp.get(bob)))
                .andReturn();
        assertEquals(403, exhausted.getResponse().getStatus());
    }

    private MvcResult downloadContent(long taskId, String token, String downloadToken, String range) throws Exception {
        var request = get("/api/tasks/{id}/download/content", taskId)
                .header(AUTH, bearer(token))
                .header(XFF, tokenIp.get(token))
                .param("token", downloadToken);
        if (range != null) {
            request.header("Range", range);
        }
        MvcResult pending = mvc.perform(request).andReturn();
        if (pending.getRequest().isAsyncStarted()) {
            return mvc.perform(asyncDispatch(pending)).andReturn();
        }
        return pending;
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
        for (int index = 0; index < total; index++) {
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
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}