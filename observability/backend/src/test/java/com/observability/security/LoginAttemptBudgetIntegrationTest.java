package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.repository.SecurityAuditEventRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.mockito.Mockito;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AUTH-WEB-014：登录入口的按客户端尝试预算，耗尽分支的真实覆盖。
 *
 * <p>账号锁定（5 次失败锁 15 分钟）保护的是单个账号，本身可被当作拒绝服务用；
 * {@link LoginAttemptGuardFilter} 是另一半——限制单个客户端在窗口内的尝试总量。
 * 这里把阈值压到 1，因此在**同一个进程内**就能打满预算，不需要外部压测环境；
 * 断言的重点是"耗尽之后发生了什么"：请求必须挡在认证链之外，既不消耗口令校验，
 * 也不追加登录失败审计（否则限流本身会变成放大写入的第二攻击面）。
 *
 * <p>最后一条是反向性质：换一个 {@code X-Real-IP} 就是换一个真实客户端，它应当拿到自己的桶。
 * 生产里这个头由 nginx 从 {@code $remote_addr} 覆写，覆盖动作本身在
 * {@code test/observability/nginx_runtime_contract_test.py} 里断言，不靠约定。
 */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:task9-login-budget;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false",
                "app.security.login.rate-limit-per-minute=1"
        })
@AutoConfigureMockMvc
class LoginAttemptBudgetIntegrationTest {

    private static final String TARGET_ACCOUNT = "e2e-budget-target-" + System.nanoTime();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SecurityAuditEventRepository auditEventRepository;

    @SpyBean
    private DatabaseUserDetailsService userDetailsService;

    /** 上下文启动要有合法 bootstrap 管理员；本套件的登录尝试故意打在**别的**用户名上。 */
    @DynamicPropertySource
    static void bootstrapCredentials(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME",
                () -> "e2e-budget-admin-" + System.nanoTime());
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "P" + UUID.randomUUID() + "a9!");
    }

    @Test
    @DisplayName("预算：非登录 POST 不计 → 首次正常 401 → 耗尽后 429 且不进认证链")
    void exhaustedBudgetRejectsBeforeTheAuthenticationProvider() throws Exception {
        // 1) 非登录 POST 先跑：若它被计入登录预算，下面第 2 步就等不到 401
        MockHttpSession anon = new MockHttpSession();
        CsrfContext csrfForPost = csrf(anon);
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(anon)
                        .cookie(csrfForPost.cookie())
                        .header(csrfForPost.headerName(), csrfForPost.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"x\",\"newPassword\":\"y\"}"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(429));

        // 2) 阈值 1 的第一次登录：正常走认证链，口令错就是统一 401，不透露账号是否存在
        long failuresBefore = loginFailures();
        MvcResult first = loginAttempt(null, null);
        assertThat(first.getResponse().getStatus()).isEqualTo(401);
        List<String> loadedOnFirstLogin = loadedUsernames();
        assertThat(loadedOnFirstLogin).as("首次登录到达认证链时读取的用户名")
                .contains(TARGET_ACCOUNT);
        assertThat(loginFailures()).isGreaterThan(failuresBefore);
        long failuresAfterFirst = loginFailures();

        for (MvcResult throttled : List.of(loginAttempt(null, null),
                loginAttempt(null, null),
                // 自填 XFF 换不到新桶：登录预算的身份永不来自转发链
                loginAttempt("203.0.113.77", null))) {
            assertThat(throttled.getResponse().getStatus()).isEqualTo(429);
            JsonNode body = json(throttled);
            assertThat(body.path("code").asInt()).isEqualTo(429001);
            assertThat(body.path("message").asText()).isEqualTo("RATE_LIMITED");
            // 拒绝体里既没有用户名线索，也没有倒计时线索
            assertThat(throttled.getResponse().getContentAsString()).doesNotContain(TARGET_ACCOUNT);
            assertThat(throttled.getResponse().getContentAsString())
                    .doesNotContain("Retry-After", "剩余");
        }

        // 核心断言：被挡下的三次完全没有到达认证提供者，也没有多写一条失败审计
        assertThat(loadedUsernames()).as("限流后不得再读取用户").isEqualTo(loadedOnFirstLogin);
        assertThat(loginFailures()).isEqualTo(failuresAfterFirst);

        // 反向性质（选这条方案的理由）：预算是"每客户端"而不是"每主机"。
        // 生产里 nginx 会把 X-Real-IP 覆盖成真实对端，所以这是另一个真实客户端各自的第一桶；
        // 若按 socket peer 分桶，同机拓扑下全站共用一桶，约 4 个代理 IP 就能锁死登录页。
        MvcResult otherClient = loginAttempt(null, "198.51.100.23");
        assertThat(otherClient.getResponse().getStatus()).isEqualTo(401);
        // 一次打到链上的登录固定花 costPerAttempt 次用户读取（当前是 2，见 42 §14 AUTH-D-066），
        // 这里断言"换了客户端就多付一次正常登录的成本"，而不是断言绝对次数。
        int costPerAttempt = loadedOnFirstLogin.size();
        assertThat(loadedUsernames()).as("另一个客户端应打到认证链")
                .hasSize(loadedOnFirstLogin.size() + costPerAttempt);
    }

    /** 走真实过滤链的一次登录尝试；两个头参数为 null 时不发送。 */
    private MvcResult loginAttempt(String forwardedFor, String realIp) throws Exception {
        MockHttpSession session = new MockHttpSession();
        CsrfContext csrf = csrf(session);
        var request = post(LoginAttemptGuardFilter.LOGIN_PATH)
                .session(session)
                .cookie(csrf.cookie())
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("username", TARGET_ACCOUNT)
                .param("password", "definitely-wrong-password");
        if (forwardedFor != null) {
            request = request.header("X-Forwarded-For", forwardedFor);
        }
        if (realIp != null) {
            request = request.header("X-Real-IP", realIp);
        }
        return mockMvc.perform(request).andReturn();
    }

    private CsrfContext csrf(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn();
        JsonNode data = json(result).path("data");
        String token = data.path("token").asText();
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertThat(token).isNotBlank();
        assertThat(cookie).isNotNull();
        return new CsrfContext(token, data.path("headerName").asText(), cookie);
    }

    private long loginFailures() {
        return auditEventRepository.findAll().stream()
                .filter(event -> "LOGIN_FAILURE".equals(event.getAction()))
                .count();
    }

    /** 从 spy 上读出"认证链实际查过哪些用户名"——限流生效时这个列表不许增长。 */
    private List<String> loadedUsernames() {
        return Mockito.mockingDetails(userDetailsService).getInvocations().stream()
                .filter(call -> "loadUserByUsername".equals(call.getMethod().getName()))
                .map(call -> String.valueOf(call.getArguments()[0]))
                .toList();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private record CsrfContext(String token, String headerName, Cookie cookie) {
    }
}
