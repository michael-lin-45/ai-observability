package com.observability.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MobileCorsContractTest {

    private static final String MOBILE_ORIGIN = "http://127.0.0.1:5173";
    private static final String MONITOR_ORIGIN = "http://127.0.0.1:8765";

    @Test
    void defaultApiCorsPolicyAcceptsBothLocalUserInterfaces() throws IOException {
        CorsConfiguration cors = apiCorsConfigurationFromApplicationYaml();

        assertThat(cors.checkOrigin(MOBILE_ORIGIN)).isEqualTo(MOBILE_ORIGIN);
        assertThat(cors.checkOrigin(MONITOR_ORIGIN)).isEqualTo(MONITOR_ORIGIN);
    }

    @Test
    void defaultApiCorsPolicyStillRejectsUnknownOrigins() throws IOException {
        CorsConfiguration cors = apiCorsConfigurationFromApplicationYaml();

        assertThat(cors.checkOrigin("https://untrusted.example")).isNull();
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
}
