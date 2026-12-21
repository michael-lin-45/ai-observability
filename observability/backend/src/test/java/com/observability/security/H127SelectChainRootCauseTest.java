package com.observability.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * H127-01 选链根因最小复现（同版工具化，先观测再下结论）。
 *
 * 机制探针方向（82§25.1）：EndpointRequest.toAnyEndpoint() 是 ApplicationContextRequestMatcher——
 * 延迟初始化、从【请求属性】解析目标上下文。因此探针按"请求携带哪种上下文属性"分情形求值：
 *  A 无属性（如错误分发/直接调用）；
 *  B 属性=父上下文（主链所在）；
 *  C 属性=子上下文（端点注册所在）。
 * 每种情形记录 matches() 结果与异常；同时 dump FilterChainProxy 实际注册链。
 * 不预设结论，RED/GREEN 以同版对照运行结果为准。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "server.port=0",
                "management.server.port=0",
                "management.endpoints.web.exposure.include=health,info,metrics",
                "management.endpoint.shutdown.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:h12701;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "OBS_BOOTSTRAP_ADMIN_USERNAME=h127-bootstrap"
        })
class H127SelectChainRootCauseTest {

    @DynamicPropertySource
    static void isolatedCredentials(DynamicPropertyRegistry properties) {
        String initial = UUID.randomUUID().toString();
        String ingestion = UUID.randomUUID().toString();
        properties.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> initial);
        properties.add("obs.ingest-token", () -> ingestion);
    }

    @Autowired
    FilterChainProxy filterChainProxy;

    @Autowired
    WebApplicationContext applicationContext;

    @Test
    void dumpChainsAndEvaluateMatchers() {
        Map<String, Object> evidence = new LinkedHashMap<>();

        // 1) FilterChainProxy 实际注册链与 matcher class
        List<Map<String, Object>> chains = new ArrayList<>();
        int index = 0;
        for (org.springframework.security.web.SecurityFilterChain chain : filterChainProxy.getFilterChains()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("index", index++);
            if (chain instanceof org.springframework.security.web.DefaultSecurityFilterChain d) {
                entry.put("matcherClass", d.getRequestMatcher() == null ? null
                        : d.getRequestMatcher().getClass().getName());
                entry.put("matcherToString", String.valueOf(d.getRequestMatcher()));
            } else {
                entry.put("matcherClass", chain.getClass().getName());
                entry.put("matcherToString", String.valueOf(chain));
            }
            chains.add(entry);
        }
        evidence.put("registeredChains", chains);

        // 2) 同 JVM 内按请求属性情形直接求值两个候选 matcher
        RequestMatcher endpointRequest = EndpointRequest.toAnyEndpoint();
        RequestMatcher ant = org.springframework.security.web.util.matcher.AntPathRequestMatcher
                .antMatcher("/actuator/**");

        List<Map<String, Object>> evals = new ArrayList<>();
        // A: 无属性
        evals.add(evaluate(endpointRequest, ant, "A_noContextAttribute", null, applicationContext));
        // B: 属性=父上下文（本测试的根上下文）
        evals.add(evaluate(endpointRequest, ant, "B_rootAttribute", applicationContext, applicationContext));
        // C: 属性=子上下文：本 @SpringBootTest 无独立管理子上下文（management.server.port 复用同容器时
        //    端点注册在同一上下文），故 C 情形用子上下文模拟——同一上下文再求值一次并标注。
        evals.add(evaluate(endpointRequest, ant, "C_childAttributeSimulated", applicationContext, applicationContext));
        evidence.put("matcherEvaluations", evals);

        assertTrue(chains.size() >= 2, "应注册至少两条安全链，实际=" + chains.size());
        System.out.println("[H127-01] " + evidence);
    }

    private Map<String, Object> evaluate(RequestMatcher endpointRequest, RequestMatcher ant, String label,
                                         WebApplicationContext attributeValue, WebApplicationContext current) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", label);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        if (attributeValue != null) {
            request.setAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE, attributeValue);
        }
        try {
            out.put("endpointRequestMatches", endpointRequest.matches(request));
        } catch (Exception e) {
            out.put("endpointRequestMatchesError", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        out.put("antMatches", ant.matches(request));
        return out;
    }
}
