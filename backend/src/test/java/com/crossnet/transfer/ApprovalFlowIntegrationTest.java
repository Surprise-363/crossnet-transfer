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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * C 期：可配置审批流引擎集成测试。
 * 覆盖两级审批逐节点通过、中途驳回、默认单节点流程与旧行为一致、流程 CRUD 与删除保护、节点审批人鉴权。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApprovalFlowIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
    private static final int CHUNK = 1024 * 1024;
    private static final Map<String, String> IP_BY_USERNAME = Map.of(
            "alice", "192.168.113.50",
            "approver", "192.168.113.51",
            "admin", "192.168.113.52",
            "bob", "192.168.3.50",
            "carol", "192.168.3.51");

    private final Map<String, String> tokenIp = new HashMap<>();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 使用独立的 H2 库，避免与 LegacyUserMigrationTest（@DirtiesContext 关闭时 create-drop 删表）
     * 共享同一命名内存库而相互干扰。
     */
    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_c_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
    }

    @Test
    void twoLevelFlowTransfersOnlyAfterBothNodesApproved() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        String bob = login("bob", "bob123");
        long bobId = userId(alice, "bob");

        postJson("/api/admin/flows", admin, Map.of(
                "code", "FLOW_TWO_A",
                "name", "两级审批A",
                "description", "初审+复核",
                "nodes", List.of(
                        node(1, "初审", "PERMISSION", "task:approve", "ANY"),
                        node(2, "复核", "PERMISSION", "admin:access", "ANY"))));

        long taskId = createUploadedTask(alice, bobId, "FLOW_TWO_A");
        JsonNode submitted = postJson("/api/tasks/" + taskId + "/submit", alice, null);
        assertEquals("PENDING_APPROVAL", submitted.path("status").asText());
        assertEquals("FLOW_TWO_A", submitted.path("flowCode").asText());
        assertEquals("两级审批A", submitted.path("flowName").asText());
        assertEquals(1, submitted.path("currentNodeOrder").asInt());
        assertEquals(2, submitted.path("totalNodes").asInt());
        assertEquals("初审", submitted.path("currentNodeName").asText());

        // 节点 1：审批员（task:approve）通过 → 仍待审批，推进到节点 2
        JsonNode afterNode1 = postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "初审同意"));
        assertEquals("PENDING_APPROVAL", afterNode1.path("status").asText());
        assertEquals(2, afterNode1.path("currentNodeOrder").asInt());
        assertEquals("复核", afterNode1.path("currentNodeName").asText());

        // 节点 2 需要 admin:access，审批员无权 → 403
        assertEquals(403, status(post("/api/tasks/{id}/approve", taskId).header(AUTH, bearer(approver))
                .contentType(MediaType.APPLICATION_JSON).content("{}")));

        // 管理员通过节点 2 → 完成摆渡
        JsonNode afterNode2 = postJson("/api/tasks/" + taskId + "/approve", admin, Map.of("comment", "复核同意"));
        assertEquals("TRANSFERRED", afterNode2.path("status").asText());

        JsonNode detail = getJson("/api/tasks/" + taskId, alice);
        List<String> events = eventTypes(detail);
        assertTrue(events.contains("NODE_APPROVED"), events.toString());
        assertTrue(events.contains("APPROVED"), events.toString());
        assertTrue(events.contains("TRANSFERRED"), events.toString());
        assertEquals(2, detail.path("approvals").size());
        assertEquals(2, detail.path("task").path("totalNodes").asInt());

        postJson("/api/tasks/" + taskId + "/receive", bob, null);
        assertEquals("RECEIVED", getJson("/api/tasks/" + taskId, bob).path("task").path("status").asText());
    }

    @Test
    void midFlowRejectMarksTaskRejectedAndUserNodeEnforced() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        long bobId = userId(alice, "bob");
        long adminId = getJson("/api/auth/me", admin).path("id").asLong();

        postJson("/api/admin/flows", admin, Map.of(
                "code", "FLOW_TWO_B",
                "name", "两级审批B",
                "nodes", List.of(
                        node(1, "初审", "PERMISSION", "task:approve", "ANY"),
                        node(2, "终审", "USER", String.valueOf(adminId), "ANY"))));

        long taskId = createUploadedTask(alice, bobId, "FLOW_TWO_B");
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "初审同意"));

        // 节点 2 为 USER=admin，审批员非该用户 → 403
        assertEquals(403, status(post("/api/tasks/{id}/approve", taskId).header(AUTH, bearer(approver))
                .contentType(MediaType.APPLICATION_JSON).content("{}")));

        JsonNode rejected = postJson("/api/tasks/" + taskId + "/reject", admin, Map.of("comment", "终审驳回"));
        assertEquals("REJECTED", rejected.path("status").asText());
        assertTrue(eventTypes(getJson("/api/tasks/" + taskId, alice)).contains("REJECTED"));
    }

    @Test
    void defaultSingleFlowBehavesLikeLegacy() throws Exception {
        String alice = login("alice", "alice123");
        String approver = login("approver", "approver123");
        long bobId = userId(alice, "bob");

        long taskId = createUploadedTask(alice, bobId, null);
        JsonNode submitted = postJson("/api/tasks/" + taskId + "/submit", alice, null);
        assertEquals("DEFAULT", submitted.path("flowCode").asText());
        assertEquals(1, submitted.path("totalNodes").asInt());
        assertEquals(1, submitted.path("currentNodeOrder").asInt());

        JsonNode approved = postJson("/api/tasks/" + taskId + "/approve", approver, Map.of("comment", "同意"));
        assertEquals("TRANSFERRED", approved.path("status").asText());
        List<String> events = eventTypes(getJson("/api/tasks/" + taskId, alice));
        assertTrue(events.contains("APPROVED"));
        assertTrue(events.contains("TRANSFERRED"));
        assertFalse(events.contains("NODE_APPROVED"), "单节点流程不应产生 NODE_APPROVED 事件");
    }

    @Test
    void flowCatalogCrudAndDeleteProtections() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");
        long bobId = userId(alice, "bob");

        // 已登录用户可读取启用流程；管理端点需 admin:access
        JsonNode options = getJson("/api/flows", alice);
        assertNotNull(findByCode(options, "DEFAULT"));
        assertEquals(403, status(get("/api/admin/flows").header(AUTH, bearer(alice))));

        JsonNode flows = getJson("/api/admin/flows", admin);
        JsonNode defaultFlow = findByCode(flows, "DEFAULT");
        assertNotNull(defaultFlow);
        assertTrue(defaultFlow.path("builtin").asBoolean());
        assertEquals(1, defaultFlow.path("nodes").size());
        assertEquals("task:approve", defaultFlow.path("nodes").get(0).path("approverValue").asText());

        // 创建自定义流程
        JsonNode created = postJson("/api/admin/flows", admin, Map.of(
                "code", "FLOW_CRUD", "name", "自定义流程",
                "nodes", List.of(node(1, "审批", "PERMISSION", "task:approve", "ANY"))));
        long crudId = created.path("id").asLong();
        assertFalse(created.path("builtin").asBoolean());

        // 重复编码 / 非法类型 / 未知权限点
        assertEquals(409, status(post("/api/admin/flows").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", "FLOW_CRUD", "name", "重复",
                        "nodes", List.of(node(1, "审批", "PERMISSION", "task:approve", "ANY")))))));
        assertEquals(400, status(post("/api/admin/flows").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", "FLOW_BAD", "name", "非法",
                        "nodes", List.of(node(1, "审批", "ROLE", "ADMIN", "ANY")))))));
        assertEquals(400, status(post("/api/admin/flows").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", "FLOW_BAD2", "name", "未知权限",
                        "nodes", List.of(node(1, "审批", "PERMISSION", "no:such", "ANY")))))));

        // 更新名称/启用/节点
        JsonNode updated = putJson("/api/admin/flows/" + crudId, admin, Map.of(
                "name", "自定义流程V2", "description", "改", "enabled", true,
                "nodes", List.of(node(1, "审批", "PERMISSION", "task:approve", "ANY"),
                        node(2, "复核", "PERMISSION", "admin:access", "ALL"))));
        assertEquals("自定义流程V2", updated.path("name").asText());
        assertEquals(2, updated.path("nodes").size());
        assertEquals("ALL", updated.path("nodes").get(1).path("signType").asText());

        // 内置流程不可删除
        assertEquals(400, status(delete("/api/admin/flows/{id}", defaultFlow.path("id").asLong())
                .header(AUTH, bearer(admin))));

        // 被任务引用后不可删除
        long taskId = createUploadedTask(alice, bobId, "FLOW_CRUD");
        postJson("/api/tasks/" + taskId + "/submit", alice, null);
        assertEquals(409, status(delete("/api/admin/flows/{id}", crudId).header(AUTH, bearer(admin))));

        // 未引用流程可删除
        JsonNode deletable = postJson("/api/admin/flows", admin, Map.of(
                "code", "FLOW_DEL", "name", "待删除",
                "nodes", List.of(node(1, "审批", "PERMISSION", "task:approve", "ANY"))));
        assertEquals(200, status(delete("/api/admin/flows/{id}", deletable.path("id").asLong())
                .header(AUTH, bearer(admin))));

        JsonNode audits = getJson("/api/audit-logs?keyword=审批流&page=1&size=50", admin);
        assertTrue(audits.path("total").asLong() >= 3);
    }

    private Map<String, Object> node(int order, String name, String type, String value, String sign) {
        Map<String, Object> map = new HashMap<>();
        map.put("nodeOrder", order);
        map.put("name", name);
        map.put("approverType", type);
        map.put("approverValue", value);
        map.put("signType", sign);
        return map;
    }

    private long createUploadedTask(String token, long receiverId, String flowCode) throws Exception {
        byte[] file = new byte[1024];
        for (int i = 0; i < file.length; i++) {
            file[i] = (byte) (i % 251);
        }
        Map<String, Object> create = new HashMap<>();
        create.put("title", "审批流集成测试");
        create.put("receiverId", receiverId);
        create.put("fileName", "flow-test.bin");
        create.put("fileSize", file.length);
        create.put("fileSha256", sha256Hex(file));
        create.put("chunkSize", CHUNK);
        if (flowCode != null) {
            create.put("flowCode", flowCode);
        }
        long taskId = postJson("/api/tasks", token, create).path("id").asLong();
        postJson("/api/tasks/" + taskId + "/upload/init", token, null);
        MockMultipartFile part = new MockMultipartFile("file", "0.part",
                MediaType.APPLICATION_OCTET_STREAM_VALUE, Arrays.copyOfRange(file, 0, file.length));
        mvc.perform(multipart("/api/tasks/{id}/upload/chunks/{index}", taskId, 0)
                .file(part).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))).andReturn();
        postJson("/api/tasks/" + taskId + "/upload/complete", token, null);
        return taskId;
    }

    private List<String> eventTypes(JsonNode detail) {
        List<String> types = new ArrayList<>();
        detail.path("events").forEach(event -> types.add(event.path("eventType").asText()));
        return types;
    }

    private long userId(String token, String username) throws Exception {
        for (JsonNode option : getJson("/api/users/options", token)) {
            if (username.equals(option.path("username").asText())) {
                return option.path("id").asLong();
            }
        }
        throw new IllegalStateException("user not found: " + username);
    }

    private JsonNode findByCode(JsonNode array, String code) {
        for (JsonNode node : array) {
            if (code.equals(node.path("code").asText())) {
                return node;
            }
        }
        return null;
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "login " + username);
        String token = readData(result).path("token").asText();
        tokenIp.put(token, IP_BY_USERNAME.getOrDefault(username, "192.168.113.50"));
        return token;
    }

    private JsonNode getJson(String path, String token) throws Exception {
        MvcResult result = mvc.perform(get(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "GET " + path);
        return readData(result);
    }

    private JsonNode postJson(String path, String token, Object body) throws Exception {
        var request = post(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(request).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "POST " + path);
        return readData(result);
    }

    private JsonNode putJson(String path, String token, Object body) throws Exception {
        MvcResult result = mvc.perform(put(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))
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

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}