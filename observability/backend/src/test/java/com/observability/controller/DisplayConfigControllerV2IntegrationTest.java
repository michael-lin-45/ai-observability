package com.observability.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "observability.retention.days=0",
                "spring.task.scheduling.enabled=false"
        })
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(com.observability.support.MockMvcWithoutNonBlockingTransport.class)
class DisplayConfigControllerV2IntegrationTest {

    private static final String DB = "jdbc:h2:mem:display-config-v2-http-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String ADMIN = "display-test-admin-" + UUID.randomUUID();
    private static final String PASSWORD = "A-" + UUID.randomUUID() + "!9";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> ADMIN);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> PASSWORD);
    }

    @Autowired
    private MockMvc http;

    @Autowired
    private ObjectMapper mapper;

    private static Path resolveExportedV84Config() {
        for (String candidate : List.of(
                "test/observability/fixtures/display-config/display-config-v84-1795883242993.json",
                "../../test/observability/fixtures/display-config/display-config-v84-1795883242993.json")) {
            Path path = Path.of(candidate);
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        throw new IllegalStateException("Missing test/observability/fixtures/display-config/display-config-v84-1795883242993.json");
    }

    @Test
    void capabilitiesRespectsAuthAndAdvertisesV2Support() throws Exception {
        http.perform(get("/api/v1/display-config/capabilities"))
                .andExpect(status().isUnauthorized());

        http.perform(get("/api/v1/display-config/capabilities")
                        .with(user("log-reader").authorities(() -> "OBS_LOG_READ")))
                .andExpect(status().isForbidden());

        http.perform(get("/api/v1/display-config/capabilities")
                        .with(user("display-reader").authorities(() -> "OBS_DISPLAY_CONFIG_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.schemaVersions[0]").value(1))
                .andExpect(jsonPath("$.data.schemaVersions[1]").value(2))
                .andExpect(jsonPath("$.data.bilingualAliases").value(true))
                .andExpect(jsonPath("$.data.versionCheckedSave").value(true));
    }

    @Test
    void restoreV84ExportViaHttpApiRequiresWriteAuthorityChecksVersionAndRoundTripsLosslessly() throws Exception {
        String exportedRaw = Files.readString(resolveExportedV84Config(), StandardCharsets.UTF_8);

        String initialBody = http.perform(get("/api/v1/display-config")
                        .with(user("display-editor").authorities(
                                () -> "OBS_DISPLAY_CONFIG_READ", () -> "OBS_DISPLAY_CONFIG_WRITE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        JsonNode initial = mapper.readTree(initialBody).path("data");
        assertThat(initial.path("schemaVersion").asInt()).isEqualTo(2);
        assertThat(initial.path("dashboard")).isEqualTo(mapper.readTree(exportedRaw).path("dashboard"));
        int currentVersion = initial.path("version").asInt();

        // Read-only user cannot write even with valid CSRF.
        http.perform(put("/api/v1/display-config")
                        .with(csrf())
                        .with(user("display-reader").authorities(() -> "OBS_DISPLAY_CONFIG_READ"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportedRaw))
                .andExpect(status().isForbidden());

        // Sending raw version=84 directly when server is at currentVersion yields 409 conflict envelope.
        http.perform(put("/api/v1/display-config")
                        .with(csrf())
                        .with(user("display-editor").authorities(
                                () -> "OBS_DISPLAY_CONFIG_READ", () -> "OBS_DISPLAY_CONFIG_WRITE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportedRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409));

        // Re-binding version to server currentVersion succeeds and persists V2 losslessly.
        ObjectNode rebound = (ObjectNode) mapper.readTree(exportedRaw);
        rebound.put("version", currentVersion);

        http.perform(put("/api/v1/display-config")
                        .with(csrf())
                        .with(user("display-editor").authorities(
                                () -> "OBS_DISPLAY_CONFIG_READ", () -> "OBS_DISPLAY_CONFIG_WRITE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(rebound)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.schemaVersion").value(2))
                .andExpect(jsonPath("$.data.version").value(currentVersion + 1));

        String reloadedBody = http.perform(get("/api/v1/display-config")
                        .with(user("display-reader").authorities(() -> "OBS_DISPLAY_CONFIG_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.schemaVersion").value(2))
                .andExpect(jsonPath("$.data.version").value(currentVersion + 1))
                .andExpect(jsonPath("$.data.dashboard.zones[1].nameI18n.en-US").value("System health"))
                .andExpect(jsonPath("$.data.dashboard.zones[1].cards[0].primary.alias.en-US").value("Questions submitted"))
                .andReturn().getResponse().getContentAsString();

        JsonNode reloadedData = mapper.readTree(reloadedBody).path("data");
        rebound.put("version", currentVersion + 1);
        assertThat(reloadedData.path("dashboard")).isEqualTo(rebound.path("dashboard"));
        assertThat(reloadedData.path("monitor")).isEqualTo(rebound.path("monitor"));
    }
}
