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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * IP 驱动区域 + 传输通道集成测试。
 * 直连后端 remoteAddr=127.0.0.1 在可信代理内，故 X-Forwarded-For 生效。
 * 使用独立 H2 库，避免与其它集成测试共享区域/任务数据。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChannelIpIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
    private static final String ALICE_IP = "192.168.113.50";
    private static final String APPROVER_IP = "192.168.113.51";
    private static final String ADMIN_IP = "192.168.113.52";
    private static final String BOB_IP = "192.168.3.50";
    private static final String UNKNOWN_IP = "10.0.0.1";
    private static final int CHUNK = 1024 * 1024;

    static final Path STORAGE_DIR = createTempDir();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_ip_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
        registry.add("app.storage.root", () -> STORAGE_DIR.toString());
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("crossnet-ip-test-");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void channelsResolvedByClientIp() throws Exception {
        String alice = login("alice", "alice123");
        String bob = login("bob", "bob123");

        JsonNode aliceChannels = getJson("/api/channels", alice, ALICE_IP);
        assertEquals(List.of("INNER"), codes(aliceChannels.path("zones")));
        assertEquals(1, aliceChannels.path("channels").size());
        assertEquals("INNER", aliceChannels.path("channels").get(0).path("srcCode").asText());
        assertEquals("OUTER", aliceChannels.path("channels").get(0).path("dstCode").asText());
        assertEquals("内网", aliceChannels.path("channels").get(0).path("srcName").asText());
        assertEquals("外网", aliceChannels.path("channels").get(0).path("dstName").asText());

        JsonNode bobChannels = getJson("/api/channels", bob, BOB_IP);
        assertEquals(List.of("OUTER"), codes(bobChannels.path("zones")));
        assertEquals(1, bobChannels.path("channels").size());
        assertEquals("OUTER", bobChannels.path("channels").get(0).path("srcCode").asText());
        assertEquals("INNER", bobChannels.path("channels").get(0).path("dstCode").asText());

        // IP 不在任何区域 → 无源区域、无通道
        JsonNode unknown = getJson("/api/channels", alice, UNKNOWN_IP);
        assertEquals(0, unknown.path("zones").size());
        assertEquals(0, unknown.path("channels").size());
    }

    @Test
    void overlappingZonesExposeMultipleSourcesAndRequireChannelChoice() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");
        long bobId = userId(alice, ALICE_IP, "bob");

        // 新建与 INNER 重叠的区域（启用），IP 192.168.113.50 同时落在 INNER 与 IP_OVERLAP
        JsonNode overlap = postJson("/api/admin/zones", admin, ADMIN_IP, Map.of(
                "code", "IP_OVERLAP", "name", "重叠区", "ipRanges", "192.168.113.0/24"));
        long overlapId = overlap.path("id").asLong();
        try {
            JsonNode channels = getJson("/api/channels", alice, ALICE_IP);
            assertEquals(List.of("INNER", "IP_OVERLAP"), codes(channels.path("zones")));
            // 2 源 × 2 目标（启用区域 INNER/OUTER/IP_OVERLAP 共 3，每源排除自身 → 2）= 4 通道
            assertEquals(4, channels.path("channels").size());
            assertTrue(channelPairs(channels).containsAll(List.of(
                    "INNER->OUTER", "INNER->IP_OVERLAP", "IP_OVERLAP->INNER", "IP_OVERLAP->OUTER")));

            // 多源且未传 srcZoneCode → 400 请选择传输通道
            assertEquals(400, status(post("/api/tasks").header(AUTH, bearer(alice)).header(XFF, ALICE_IP)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(taskBody(bobId, null, "OUTER")))));

            // 显式选定通道后可创建
            JsonNode created = postJson("/api/tasks", alice, ALICE_IP, taskBody(bobId, "IP_OVERLAP", "OUTER"));
            assertEquals("IP_OVERLAP", created.path("senderZone").asText());
            assertEquals("OUTER", created.path("receiverZone").asText());
        } finally {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .delete("/api/admin/zones/{id}", overlapId).header(AUTH, bearer(admin)).header(XFF, ADMIN_IP));
        }
    }

    @Test
    void createEnforcesChannelAgainstIp() throws Exception {
        String alice = login("alice", "alice123");
        long bobId = userId(alice, ALICE_IP, "bob");
        long adminId = userId(alice, ALICE_IP, "admin");

        // 带通道创建成功；senderZone 来自 IP 解析而非账号
        JsonNode created = postJson("/api/tasks", alice, ALICE_IP, taskBody(bobId, "INNER", "OUTER"));
        assertEquals("INNER", created.path("senderZone").asText());
        assertEquals("OUTER", created.path("receiverZone").asText());

        // 未传通道但 IP 恰好命中单区域 → 自动用该区域
        JsonNode auto = postJson("/api/tasks", alice, ALICE_IP, taskBody(bobId, null, null));
        assertEquals("INNER", auto.path("senderZone").asText());
        assertEquals("OUTER", auto.path("receiverZone").asText());

        // src 与 IP 不符 → 400
        assertEquals(400, status(post("/api/tasks").header(AUTH, bearer(alice)).header(XFF, ALICE_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(taskBody(bobId, "OUTER", "INNER")))));

        // IP 不在任何区域 → 400
        MvcResult noZone = mvc.perform(post("/api/tasks").header(AUTH, bearer(alice)).header(XFF, UNKNOWN_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(taskBody(bobId, "INNER", "OUTER")))).andReturn();
        assertEquals(400, noZone.getResponse().getStatus());
        assertTrue(readMessage(noZone).contains("当前 IP 不在任何配置区域"));

        // 接收人不属于目标区域（admin 属 INNER，dst=OUTER）→ 400
        MvcResult wrongReceiver = mvc.perform(post("/api/tasks").header(AUTH, bearer(alice)).header(XFF, ALICE_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(taskBody(adminId, "INNER", "OUTER")))).andReturn();
        assertEquals(400, wrongReceiver.getResponse().getStatus());
        assertTrue(readMessage(wrongReceiver).contains("接收人必须属于目标区域"));

        // 源 == 目标 → 400
        assertEquals(400, status(post("/api/tasks").header(AUTH, bearer(alice)).header(XFF, ALICE_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(taskBody(adminId, "INNER", "INNER")))));
    }

    @Test
    void downloadEnforcedByDownloaderIp() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        long bobId = userId(alice, ALICE_IP, "bob");

        long taskId = createUploadedTask(alice, bobId);
        postJson("/api/tasks/" + taskId + "/submit", alice, ALICE_IP, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, APPROVER_IP, Map.of("comment", "同意"));

        // bob 当前 IP 属 OUTER（目标区域）→ 可下载，permissions.canDownload=true
        JsonNode detailOk = getJson("/api/tasks/" + taskId, bob, BOB_IP);
        assertEquals("TRANSFERRED", detailOk.path("task").path("status").asText());
        assertTrue(detailOk.path("permissions").path("canDownload").asBoolean());
        MvcResult ok = mvc.perform(get("/api/tasks/{id}/download", taskId)
                .header(AUTH, bearer(bob)).header(XFF, BOB_IP)).andReturn();
        assertEquals(200, ok.getResponse().getStatus());

        // bob 改用 INNER IP（不属目标区域 OUTER）→ 403，且 canDownload=false
        JsonNode detailBad = getJson("/api/tasks/" + taskId, bob, ALICE_IP);
        assertEquals(false, detailBad.path("permissions").path("canDownload").asBoolean());
        MvcResult blocked = mvc.perform(get("/api/tasks/{id}/download", taskId)
                .header(AUTH, bearer(bob)).header(XFF, ALICE_IP)).andReturn();
        assertEquals(403, blocked.getResponse().getStatus());
        assertTrue(readMessage(blocked).contains("当前 IP 不属于目标区域"));
    }

    @Test
    void zoneIpRangeValidationAndExclusion() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");

        // 非法 CIDR 创建被拒
        assertEquals(400, status(post("/api/admin/zones").header(AUTH, bearer(admin)).header(XFF, ADMIN_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "code", "IP_BAD", "name", "非法网段", "ipRanges", "999.1.1.1/24")))));
        assertEquals(400, status(post("/api/admin/zones").header(AUTH, bearer(admin)).header(XFF, ADMIN_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "code", "IP_BAD2", "name", "非法前缀", "ipRanges", "10.0.0.0/33")))));

        // 与 INNER 重叠但排除 alice 的 IP → alice 解析源区域不含 IP_EXCL
        JsonNode excl = postJson("/api/admin/zones", admin, ADMIN_IP, Map.of(
                "code", "IP_EXCL", "name", "排除区",
                "ipRanges", "192.168.113.0/24", "excludeRanges", "192.168.113.50/32"));
        long exclId = excl.path("id").asLong();
        assertEquals("192.168.113.0/24", excl.path("ipRanges").asText());
        try {
            JsonNode channels = getJson("/api/channels", alice, ALICE_IP);
            assertEquals(List.of("INNER"), codes(channels.path("zones")));

            // 清空 IP 段（传空串）后不再匹配任何 IP
            JsonNode cleared = putJson("/api/admin/zones/" + exclId, admin, ADMIN_IP, Map.of(
                    "name", "排除区", "enabled", true, "ipRanges", "", "excludeRanges", ""));
            assertTrue(cleared.path("ipRanges").isNull() || cleared.path("ipRanges").asText().isEmpty());
        } finally {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .delete("/api/admin/zones/{id}", exclId).header(AUTH, bearer(admin)).header(XFF, ADMIN_IP));
        }
    }

    private long createUploadedTask(String token, long receiverId) throws Exception {
        byte[] file = new byte[1024];
        for (int i = 0; i < file.length; i++) {
            file[i] = (byte) (i % 251);
        }
        Map<String, Object> create = taskBody(receiverId, "INNER", "OUTER");
        create.put("fileSize", file.length);
        create.put("fileSha256", sha256Hex(file));
        create.put("maxDownloads", 0);
        long taskId = postJson("/api/tasks", token, ALICE_IP, create).path("id").asLong();
        postJson("/api/tasks/" + taskId + "/upload/init", token, ALICE_IP, null);
        MockMultipartFile part = new MockMultipartFile("file", "0.part",
                MediaType.APPLICATION_OCTET_STREAM_VALUE, Arrays.copyOfRange(file, 0, file.length));
        mvc.perform(multipart("/api/tasks/{id}/upload/chunks/{index}", taskId, 0)
                .file(part).header(AUTH, bearer(token)).header(XFF, ALICE_IP)).andReturn();
        postJson("/api/tasks/" + taskId + "/upload/complete", token, ALICE_IP, null);
        return taskId;
    }

    private Map<String, Object> taskBody(long receiverId, String src, String dst) {
        Map<String, Object> create = new HashMap<>();
        create.put("title", "IP 通道集成测试");
        create.put("receiverId", receiverId);
        create.put("fileName", "ip-test.bin");
        create.put("fileSize", 1024);
        create.put("fileSha256", "a".repeat(64));
        create.put("chunkSize", CHUNK);
        if (src != null) {
            create.put("srcZoneCode", src);
        }
        if (dst != null) {
            create.put("dstZoneCode", dst);
        }
        return create;
    }

    private long userId(String token, String ip, String username) throws Exception {
        for (JsonNode option : getJson("/api/users/options", token, ip)) {
            if (username.equals(option.path("username").asText())) {
                return option.path("id").asLong();
            }
        }
        throw new IllegalStateException("user not found: " + username);
    }

    private List<String> codes(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(node -> result.add(node.path("code").asText()));
        return result;
    }

    private List<String> channelPairs(JsonNode channels) {
        List<String> result = new ArrayList<>();
        channels.path("channels").forEach(node ->
                result.add(node.path("srcCode").asText() + "->" + node.path("dstCode").asText()));
        return result;
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "login " + username);
        return readData(result).path("token").asText();
    }

    private JsonNode getJson(String path, String token, String ip) throws Exception {
        MvcResult result = mvc.perform(get(path).header(AUTH, bearer(token)).header(XFF, ip)).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "GET " + path);
        return readData(result);
    }

    private JsonNode postJson(String path, String token, String ip, Object body) throws Exception {
        var request = post(path).header(AUTH, bearer(token)).header(XFF, ip);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(request).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "POST " + path);
        return readData(result);
    }

    private JsonNode putJson(String path, String token, String ip, Object body) throws Exception {
        MvcResult result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put(path).header(AUTH, bearer(token)).header(XFF, ip)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body))).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "PUT " + path);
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

    private String readMessage(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readTree(json).path("message").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}