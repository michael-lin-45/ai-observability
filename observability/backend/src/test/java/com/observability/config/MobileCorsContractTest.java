package com.observability.config;

import com.observability.ObservabilityBackendApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:task2-cors;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false"
        })
@AutoConfigureMockMvc
class MobileCorsContractTest {

    private static final String MOBILE_ORIGIN = "http://127.0.0.1:5173";
    private static final String MONITOR_ORIGIN = "http://127.0.0.1:8765";

    @Autowired
    private MockMvc mockMvc;

    private static final String BOOTSTRAP_USERNAME = "e2e-auth-cors-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();

    @DynamicPropertySource
    static void dynamicSecurityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
    }

    @Test
    void defaultApiCorsPolicyAcceptsBothLocalUserInterfaces() throws IOException {
        CorsConfiguration cors = apiCorsConfigurationFromApplicationYaml();

        assertThat(cors.checkOrigin(MOBILE_ORIGIN)).isEqualTo(MOBILE_ORIGIN);
        assertThat(cors.checkOrigin(MONITOR_ORIGIN)).isEqualTo(MONITOR_ORIGIN);
        assertThat(cors.getAllowCredentials()).isTrue();
        assertThat(cors.getAllowedOrigins()).containsExactlyInAnyOrder(
                "http://localhost:3000", "http://127.0.0.1:3000",
                "http://localhost:5173", "http://127.0.0.1:5173",
                "http://localhost:8765", "http://127.0.0.1:8765");
    }

    @Test
    void defaultApiCorsPolicyStillRejectsUnknownOrigins() throws IOException {
        CorsConfiguration cors = apiCorsConfigurationFromApplicationYaml();

        assertThat(cors.checkOrigin("https://untrusted.example")).isNull();
    }

    @Test
    void realPreflightAndCredentialedRequestUseExactOrigins() throws Exception {
        mockMvc.perform(options("/api/v1/auth/csrf")
                        .header("Origin", MOBILE_ORIGIN)
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", MOBILE_ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        mockMvc.perform(get("/health").header("Origin", MOBILE_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", MOBILE_ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        mockMvc.perform(options("/api/v1/auth/csrf")
                        .header("Origin", "https://untrusted.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    private CorsConfiguration apiCorsConfigurationFromApplicationYaml() throws IOException {
        PropertySource<?> propertySource = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .get(0);
        String configuredOrigins = (String) propertySource.getProperty("app.cors.allowed-origins");
        String allowedOrigins = new MockEnvironment().resolveRequiredPlaceholders(configuredOrigins);

        WebConfig webConfig = new WebConfig();
        ReflectionTestUtils.setField(webConfig, "allowedOrigins", allowedOrigins);
        CorsRegistry registry = new CorsRegistry();
        webConfig.addCorsMappings(registry);

        @SuppressWarnings("unchecked")
        Map<String, CorsConfiguration> configurations =
                (Map<String, CorsConfiguration>) ReflectionTestUtils.invokeMethod(
                        registry, "getCorsConfigurations");
        assertThat(configurations).containsKey("/api/**");
        return configurations.get("/api/**");
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }
}
