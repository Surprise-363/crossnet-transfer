package com.crossnet.transfer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * B 期：数据库可配置角色/区域 + 权限点鉴权集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RbacIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String XFF = "X-Forwarded-For";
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

    @Test
    void roleCrudAndPermissionEnforcement() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");

        // 非 admin 访问管理端点 → 403
        assertEquals(403, status(get("/api/admin/roles").header(AUTH, bearer(alice))));
        assertEquals(403, status(get("/api/admin/permissions").header(AUTH, bearer(alice))));
        assertEquals(403, status(get("/api/admin/zones").header(AUTH, bearer(alice))));
        assertEquals(403, status(get("/api/users").header(AUTH, bearer(alice))));

        // 权限点目录
        JsonNode permissions = getJson("/api/admin/permissions", admin);
        List<String> permissionCodes = new ArrayList<>();
        permissions.forEach(node -> {
            permissionCodes.add(node.path("code").asText());
            assertFalse(node.path("name").asText().isBlank());
            assertFalse(node.path("groupName").asText().isBlank());
        });
        assertTrue(permissionCodes.size() >= 12);
        assertTrue(permissionCodes.containsAll(List.of("admin:access", "admin:users", "admin:roles",
                "admin:zones", "admin:config", "admin:mail", "admin:audit", "task:create", "task:approve")));

        // 内置角色与权限
        JsonNode roles = getJson("/api/admin/roles", admin);
        JsonNode adminRole = findByCode(roles, "ADMIN");
        JsonNode approverRole = findByCode(roles, "APPROVER");
        JsonNode userRole = findByCode(roles, "USER");
        assertNotNull(adminRole);
        assertNotNull(approverRole);
        assertNotNull(userRole);
        assertTrue(adminRole.path("builtin").asBoolean());
        assertTrue(codes(adminRole.path("permissions")).contains("admin:access"));
        assertTrue(codes(adminRole.path("permissions")).contains("task:approve"));
        assertEquals(List.of("task:create"), codes(userRole.path("permissions")));
        assertTrue(codes(approverRole.path("permissions")).containsAll(List.of("task:create", "task:approve")));

        // 创建自定义角色并分配权限
        JsonNode created = postJson("/api/admin/roles", admin, Map.of(
                "code", "RBAC_REVIEWER",
                "name", "复核专员",
                "description", "集成测试角色",
                "permissionCodes", List.of("task:create", "task:approve")));
        long roleId = created.path("id").asLong();
        assertFalse(created.path("builtin").asBoolean());
        assertTrue(created.path("enabled").asBoolean());
        assertTrue(codes(created.path("permissions")).contains("task:approve"));

        // 重复编码 / 未知权限点
        assertEquals(409, status(post("/api/admin/roles").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "code", "ADMIN", "name", "重复角色")))));
        assertEquals(400, status(post("/api/admin/roles").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "code", "RBAC_BAD", "name", "非法权限", "permissionCodes", List.of("no:such"))))));

        // 创建用户绑定自定义角色，契约字段齐全
        JsonNode reviewerUser = postJson("/api/users", admin, Map.of(
                "username", "rbac_reviewer",
                "password", "reviewer123",
                "displayName", "复核专员",
                "roleCode", "RBAC_REVIEWER",
                "zoneCode", "INNER",
                "enabled", true));
        long reviewerUserId = reviewerUser.path("id").asLong();
        assertEquals("RBAC_REVIEWER", reviewerUser.path("roleCode").asText());
        assertEquals("复核专员", reviewerUser.path("roleName").asText());
        assertEquals("INNER", reviewerUser.path("zoneCode").asText());
        assertEquals("内网", reviewerUser.path("zoneName").asText());
        assertTrue(codes(reviewerUser.path("permissions")).contains("task:approve"));

        // 登录返回与 /me 均携带权限
        String reviewer = login("rbac_reviewer", "reviewer123");
        JsonNode me = getJson("/api/auth/me", reviewer);
        assertEquals("RBAC_REVIEWER", me.path("roleCode").asText());
        assertTrue(codes(me.path("permissions")).contains("task:approve"));
        assertFalse(codes(me.path("permissions")).contains("admin:access"));

        // 拥有 task:approve → 可访问审批列表、出现在审批人选项
        getJson("/api/tasks?scope=pending", reviewer);
        JsonNode approvers = getJson("/api/users/approvers", alice);
        boolean listed = false;
        for (JsonNode option : approvers) {
            if ("rbac_reviewer".equals(option.path("username").asText())) {
                listed = true;
            }
        }
        assertTrue(listed);
        assertEquals(403, status(get("/api/admin/roles").header(AUTH, bearer(reviewer))));

        // 回收 task:approve 后鉴权即时生效（无需重新登录）
        JsonNode updated = putJson("/api/admin/roles/" + roleId, admin, Map.of(
                "name", "复核专员V2",
                "description", "已更新",
                "enabled", true,
                "permissionCodes", List.of("task:create")));
        assertEquals(List.of("task:create"), codes(updated.path("permissions")));
        assertEquals(403, status(get("/api/tasks?scope=pending").header(AUTH, bearer(reviewer))));

        // 停用角色后不允许再分配给新用户
        putJson("/api/admin/roles/" + roleId, admin, Map.of("name", "复核专员V2", "enabled", false));
        assertEquals(400, status(post("/api/users").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "username", "rbac_reviewer2",
                        "password", "reviewer123",
                        "displayName", "复核专员2",
                        "roleCode", "RBAC_REVIEWER",
                        "zoneCode", "INNER")))));

        // 删除保护：内置角色 / 被引用角色
        assertEquals(400, status(delete("/api/admin/roles/{id}", userRole.path("id").asLong())
                .header(AUTH, bearer(admin))));
        assertEquals(409, status(delete("/api/admin/roles/{id}", roleId).header(AUTH, bearer(admin))));

        // 解除引用后可删除
        JsonNode reassigned = putJson("/api/users/" + reviewerUserId, admin, Map.of(
                "displayName", "复核专员",
                "roleCode", "USER",
                "zoneCode", "INNER"));
        assertEquals("USER", reassigned.path("roleCode").asText());
        assertEquals(200, status(delete("/api/admin/roles/{id}", roleId).header(AUTH, bearer(admin))));
        assertNotNull(findByCode(getJson("/api/admin/roles", admin), "USER"));
        assertNull(findByCode(getJson("/api/admin/roles", admin), "RBAC_REVIEWER"));

        // 角色变更写入审计
        JsonNode audits = getJsonWithKeyword("/api/audit-logs", admin, "角色");
        assertTrue(audits.path("total").asLong() >= 3);
    }

    @Test
    void zoneCrudAndDynamicCrossZoneRule() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");

        // 已登录用户可读取区域列表
        JsonNode zones = getJson("/api/zones", alice);
        JsonNode inner = findByCode(zones, "INNER");
        JsonNode outer = findByCode(zones, "OUTER");
        assertNotNull(inner);
        assertNotNull(outer);
        assertEquals("内网", inner.path("name").asText());
        assertEquals("外网", outer.path("name").asText());
        assertTrue(inner.path("builtin").asBoolean());
        assertTrue(inner.path("enabled").asBoolean());

        // 创建自定义区域
        JsonNode dmz = postJson("/api/admin/zones", admin, Map.of(
                "code", "RBAC_DMZ", "name", "隔离区", "description", "集成测试区域"));
        long dmzId = dmz.path("id").asLong();
        assertFalse(dmz.path("builtin").asBoolean());
        assertEquals(409, status(post("/api/admin/zones").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", "INNER", "name", "重复区域")))));

        // 新用户绑定动态区域
        JsonNode dmzUser = postJson("/api/users", admin, Map.of(
                "username", "rbac_dmz",
                "password", "dmz12345",
                "displayName", "隔离区用户",
                "roleCode", "USER",
                "zoneCode", "RBAC_DMZ"));
        long dmzUserId = dmzUser.path("id").asLong();
        assertEquals("RBAC_DMZ", dmzUser.path("zoneCode").asText());
        assertEquals("隔离区", dmzUser.path("zoneName").asText());

        // 未知区域拒绝
        assertEquals(400, status(post("/api/users").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "username", "rbac_ghost",
                        "password", "ghost12345",
                        "displayName", "幽灵用户",
                        "roleCode", "USER",
                        "zoneCode", "NO_SUCH")))));

        // 跨网规则使用动态区域 code：INNER → RBAC_DMZ 允许
        JsonNode task = postJson("/api/tasks", alice, taskRequest(dmzUserId));
        long taskId = task.path("id").asLong();
        assertEquals("INNER", task.path("senderZone").asText());
        assertEquals("内网", task.path("senderZoneName").asText());
        assertEquals("RBAC_DMZ", task.path("receiverZone").asText());
        assertEquals("隔离区", task.path("receiverZoneName").asText());

        // 同区域（INNER → INNER）拒绝
        JsonNode inner2 = postJson("/api/users", admin, Map.of(
                "username", "rbac_inner2",
                "password", "inner12345",
                "displayName", "内网用户2",
                "roleCode", "USER",
                "zoneCode", "INNER"));
        assertEquals(400, status(post("/api/tasks").header(AUTH, bearer(alice)).header(XFF, tokenIp.get(alice))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(taskRequest(inner2.path("id").asLong())))));

        // 区域改名后任务 DTO 展示新名称（code 快照不变）
        putJson("/api/admin/zones/" + dmzId, admin, Map.of(
                "name", "隔离区V2", "description", "改名", "enabled", true));
        JsonNode detail = getJson("/api/tasks/" + taskId, alice);
        assertEquals("RBAC_DMZ", detail.path("task").path("receiverZone").asText());
        assertEquals("隔离区V2", detail.path("task").path("receiverZoneName").asText());

        // 删除保护：内置区域 / 被引用区域
        assertEquals(400, status(delete("/api/admin/zones/{id}", inner.path("id").asLong())
                .header(AUTH, bearer(admin))));
        assertEquals(409, status(delete("/api/admin/zones/{id}", dmzId).header(AUTH, bearer(admin))));

        // 停用区域后不允许再分配给新用户
        putJson("/api/admin/zones/" + dmzId, admin, Map.of("name", "隔离区V2", "enabled", false));
        assertEquals(400, status(post("/api/users").header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "username", "rbac_dmz2",
                        "password", "dmz12345",
                        "displayName", "隔离区用户2",
                        "roleCode", "USER",
                        "zoneCode", "RBAC_DMZ")))));

        // 解除引用后可删除
        putJson("/api/users/" + dmzUserId, admin, Map.of(
                "displayName", "隔离区用户", "roleCode", "USER", "zoneCode", "OUTER"));
        assertEquals(200, status(delete("/api/admin/zones/{id}", dmzId).header(AUTH, bearer(admin))));
        assertNull(findByCode(getJson("/api/admin/zones", admin), "RBAC_DMZ"));

        // 区域变更写入审计
        JsonNode audits = getJsonWithKeyword("/api/audit-logs", admin, "区域");
        assertTrue(audits.path("total").asLong() >= 3);
    }

    @Test
    void loginResponseCarriesRbacContractFields() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", "admin", "password", "admin123"))))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus());
        JsonNode user = readData(result).path("user");
        assertEquals("ADMIN", user.path("roleCode").asText());
        assertEquals("系统管理员", user.path("roleName").asText());
        assertEquals("INNER", user.path("zoneCode").asText());
        assertEquals("内网", user.path("zoneName").asText());
        assertTrue(codes(user.path("permissions")).contains("admin:access"));
        assertFalse(user.path("username").asText().isBlank());
        assertTrue(user.has("createdAt"));
    }

    private Map<String, Object> taskRequest(long receiverId) {
        Map<String, Object> create = new HashMap<>();
        create.put("title", "区域集成测试");
        create.put("receiverId", receiverId);
        create.put("fileName", "zone-test.bin");
        create.put("fileSize", 1024);
        create.put("fileSha256", "a".repeat(64));
        create.put("chunkSize", 1024 * 1024);
        return create;
    }

    private JsonNode findByCode(JsonNode array, String code) {
        for (JsonNode node : array) {
            if (code.equals(node.path("code").asText())) {
                return node;
            }
        }
        return null;
    }

    private List<String> codes(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(node -> result.add(node.asText()));
        return result;
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", password))))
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

    private JsonNode getJsonWithKeyword(String path, String token, String keyword) throws Exception {
        MvcResult result = mvc.perform(get(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))
                .param("keyword", keyword).param("page", "1").param("size", "50")).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "GET " + path);
        return readData(result);
    }

    private JsonNode postJson(String path, String token, Object body) throws Exception {
        MvcResult result = mvc.perform(post(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "POST " + path);
        return readData(result);
    }

    private JsonNode putJson(String path, String token, Object body) throws Exception {
        MvcResult result = mvc.perform(put(path).header(AUTH, bearer(token)).header(XFF, tokenIp.get(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))).andReturn();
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
}