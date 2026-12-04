package com.crossnet.transfer;

import com.crossnet.transfer.entity.SysJob;
import com.crossnet.transfer.repository.SysJobRepository;
import com.crossnet.transfer.service.JobService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * C 期：定时任务管理集成测试。run-now 产生 MANUAL 日志；调度器到期执行产生 SCHEDULED 日志。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JobAdminIntegrationTest {

    private static final String AUTH = "Authorization";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JobService jobService;

    @Autowired
    private SysJobRepository jobRepository;

    /** 与 ApprovalFlowIntegrationTest 共用独立 H2 库，隔离默认库的 @DirtiesContext 删表影响。 */
    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:crossnet_c_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD");
    }

    @Test
    void jobAdministrationRunNowAndLogs() throws Exception {
        String admin = login("admin", "admin123");
        String alice = login("alice", "alice123");

        assertEquals(403, status(get("/api/admin/jobs").header(AUTH, bearer(alice))));

        JsonNode jobs = getJson("/api/admin/jobs", admin);
        JsonNode timeoutJob = findByCode(jobs, "approval-timeout");
        JsonNode mailJob = findByCode(jobs, "mail-retry");
        assertNotNull(timeoutJob);
        assertNotNull(mailJob);
        assertTrue(timeoutJob.path("enabled").asBoolean());
        long timeoutId = timeoutJob.path("id").asLong();

        // 调整间隔与启停
        JsonNode updated = putJson("/api/admin/jobs/" + timeoutId, admin,
                Map.of("enabled", true, "intervalMs", 600000));
        assertEquals(600000, updated.path("intervalMs").asLong());
        // 非法间隔（<1000ms）拒绝
        assertEquals(400, status(put("/api/admin/jobs/{id}", timeoutId).header(AUTH, bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("enabled", true, "intervalMs", 500)))));

        // 立即执行 → MANUAL 日志
        assertEquals(403, status(post("/api/admin/jobs/{id}/run", timeoutId).header(AUTH, bearer(alice))));
        JsonNode manual = postJson("/api/admin/jobs/" + timeoutId + "/run", admin, null);
        assertEquals("MANUAL", manual.path("triggerType").asText());
        assertEquals("SUCCESS", manual.path("status").asText());
        assertEquals("approval-timeout", manual.path("jobCode").asText());

        JsonNode mailManual = postJson("/api/admin/jobs/" + mailJob.path("id").asLong() + "/run", admin, null);
        assertEquals("MANUAL", mailManual.path("triggerType").asText());
        assertEquals("SUCCESS", mailManual.path("status").asText());

        // 分页日志：最新一条为 MANUAL
        JsonNode logs = getJson("/api/admin/jobs/approval-timeout/logs?page=1&size=10", admin);
        assertTrue(logs.path("total").asLong() >= 1);
        assertEquals("MANUAL", logs.path("items").get(0).path("triggerType").asText());
    }

    @Test
    void schedulerDispatchProducesScheduledLog() throws Exception {
        String admin = login("admin", "admin123");

        // 置 mail-retry 为到期（lastRunAt 为空），直接调用调度入口
        SysJob mailJob = jobRepository.findByCode("mail-retry").orElseThrow();
        mailJob.setEnabled(true);
        mailJob.setIntervalMs(60000);
        mailJob.setLastRunAt(null);
        jobRepository.save(mailJob);

        jobService.runDueJobs();

        JsonNode logs = getJson("/api/admin/jobs/mail-retry/logs?page=1&size=50", admin);
        boolean hasScheduled = false;
        for (JsonNode item : logs.path("items")) {
            if ("SCHEDULED".equals(item.path("triggerType").asText())
                    && "SUCCESS".equals(item.path("status").asText())) {
                hasScheduled = true;
            }
        }
        assertTrue(hasScheduled, "调度器到期执行应产生 SCHEDULED 日志");

        // 执行后 lastRunAt/lastStatus 已更新
        SysJob refreshed = jobRepository.findByCode("mail-retry").orElseThrow();
        assertNotNull(refreshed.getLastRunAt());
        assertEquals("SUCCESS", refreshed.getLastStatus());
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
        return readData(result).path("token").asText();
    }

    private JsonNode getJson(String path, String token) throws Exception {
        MvcResult result = mvc.perform(get(path).header(AUTH, bearer(token))).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "GET " + path);
        return readData(result);
    }

    private JsonNode postJson(String path, String token, Object body) throws Exception {
        var request = post(path).header(AUTH, bearer(token));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(request).andReturn();
        assertEquals(200, result.getResponse().getStatus(), "POST " + path);
        return readData(result);
    }

    private JsonNode putJson(String path, String token, Object body) throws Exception {
        MvcResult result = mvc.perform(put(path).header(AUTH, bearer(token))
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
}