package com.observability.service;

import com.observability.controller.LogQueryController;
import com.observability.controller.TraceQueryController;
import com.observability.dto.ApiResponse;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemProducer;
import com.observability.ingest.ObsSystemProducerRepository;
import com.observability.ingest.ObsSystemRepository;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.SpanRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthorizedSystemRollupScopeTest {

    @Test
    void startupDefaultsMatchConfiguredBaselineAndExposeReadOnlyProducers() {
        JdbcTemplate jdbc = inMemoryJdbc();
        SettingsService settingsService = newSettingsService(jdbc);

        Map<String, ObsSystem> storedSystems = new LinkedHashMap<>();
        storedSystems.put("credit-mall-lc", obsSystem("credit-mall-lc", "积分商城 LangGraph"));
        storedSystems.put("jiuwenclaw", obsSystem("jiuwenclaw", "openJiuwen 高码"));
        storedSystems.put("mbank-demo", obsSystem("mbank-demo", "手机银行助手 Demo"));
        storedSystems.put("mobile-bank-jiuwen-java", obsSystem("mobile-bank-jiuwen-java", "Jiuwen Java 高码银行载体"));
        storedSystems.put("test.collector.delta-5905bf868e", obsSystem("test.collector.delta-5905bf868e", "test.collector.delta-5905bf868e"));
        storedSystems.put("test.orders_api-87c7a6d4", obsSystem("test.orders_api-87c7a6d4", "test.orders_api-87c7a6d4"));

        ObsSystemRepository systemRepo = mock(ObsSystemRepository.class);
        when(systemRepo.findAll()).thenAnswer(inv -> new ArrayList<>(storedSystems.values()));
        when(systemRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(storedSystems.get(inv.getArgument(0))));

        ObsSystemProducerRepository producerRepo = mock(ObsSystemProducerRepository.class);
        when(producerRepo.findAll()).thenReturn(List.of(
                producer("credit-mall-lc-agent", "credit-mall-lc"),
                producer("jiuwenclaw", "jiuwenclaw"),
                producer("jiuwenswarm-mobile-bank-agent", "jiuwenclaw"),
                producer("mobile-ai-bank-agent", "mbank-demo"),
                producer("mobile-bank-jiuwen-java-workflow", "mobile-bank-jiuwen-java"),
                producer("mobile-bank-jiuwen-java-e2e", "mobile-bank-jiuwen-java"),
                producer("test.collector.delta.producer-5905bf868e", "test.collector.delta-5905bf868e"),
                producer("test.inventory.api_worker-87c7a6d4", "test.orders_api-87c7a6d4")));

        SystemScopeService scopeService = scopeServiceFor(storedSystems.keySet(), jdbc, settingsService);
        CurrentUserPrincipal admin = adminPrincipal();
        AuthorizedSystemSettings authorized = new AuthorizedSystemSettings(
                systemRepo, producerRepo, scopeService, settingsService);

        List<Map<String, Object>> rows = authorized.list(admin);
        assertThat(rows).hasSize(6);

        assertThat(rowOf(rows, "credit-mall-lc"))
                .containsEntry("displayName", "积分商城 LangGraph")
                .containsEntry("includedInAll", false)
                .containsEntry("producers", List.of("credit-mall-lc-agent"));
        assertThat(rowOf(rows, "jiuwenclaw"))
                .containsEntry("displayName", "openJiuwen 高码")
                .containsEntry("includedInAll", true)
                .containsEntry("producers", List.of("jiuwenclaw", "jiuwenswarm-mobile-bank-agent"));
        assertThat(rowOf(rows, "mbank-demo"))
                .containsEntry("displayName", "手机银行助手 Demo")
                .containsEntry("includedInAll", true)
                .containsEntry("producers", List.of("mobile-ai-bank-agent"));
        assertThat(rowOf(rows, "mobile-bank-jiuwen-java"))
                .containsEntry("displayName", "Jiuwen Java 高码银行载体")
                .containsEntry("includedInAll", true)
                .containsEntry("producers", List.of("mobile-bank-jiuwen-java-e2e", "mobile-bank-jiuwen-java-workflow"));
        assertThat(rowOf(rows, "test.collector.delta-5905bf868e"))
                .containsEntry("includedInAll", false)
                .containsEntry("producers", List.of("test.collector.delta.producer-5905bf868e"));
        assertThat(rowOf(rows, "test.orders_api-87c7a6d4"))
                .containsEntry("includedInAll", false)
                .containsEntry("producers", List.of("test.inventory.api_worker-87c7a6d4"));

        assertThat(scopeService.rollupSystemKeys(admin))
                .containsExactly("jiuwenclaw", "mbank-demo", "mobile-bank-jiuwen-java");

        // Persist explicit override (enable credit-mall-lc, disable jiuwenclaw) and survive restart;
        // forged producer values in request payload must be ignored.
        authorized.update(admin, List.of(
                Map.of("systemKey", "credit-mall-lc", "displayName", "积分商城-自定义", "includedInAll", true,
                        "producers", List.of("forged-producer")),
                Map.of("systemKey", "jiuwenclaw", "displayName", "WorkSwarm助手", "includedInAll", false)));

        SettingsService restartedSettings = newSettingsService(jdbc);
        SystemScopeService restartedScope = scopeServiceFor(storedSystems.keySet(), jdbc, restartedSettings);
        AuthorizedSystemSettings restartedAuthorized = new AuthorizedSystemSettings(
                systemRepo, producerRepo, restartedScope, restartedSettings);

        assertThat(restartedScope.rollupSystemKeys(admin))
                .containsExactly("credit-mall-lc", "mbank-demo", "mobile-bank-jiuwen-java");
        assertThat(rowOf(restartedAuthorized.list(admin), "credit-mall-lc"))
                .containsEntry("displayName", "积分商城-自定义")
                .containsEntry("includedInAll", true)
                .containsEntry("producers", List.of("credit-mall-lc-agent"));

        Map<String, Object> collection = restartedSettings.getCollectionConfig();
        Map<String, Object> storage = restartedSettings.getStorageConfig();
        assertThat(collection).containsEntry("promptStorage", "enabled").containsEntry("promptStorageEnabled", true);
        assertThat(storage)
                .containsEntry("databaseType", "H2")
                .containsEntry("trace", "H2 (spans)")
                .containsEntry("logs", "H2 (logs)")
                .containsEntry("profile", "H2 (sessions / business_events)");
        assertThat(String.valueOf(storage.get("metrics"))).contains("H2 (metric_fact)");
    }

    @Test
    void traceAndLogListControllersApplyRollupScopeInAllModeWithoutMismatch() {
        JdbcTemplate jdbc = inMemoryJdbc();
        SettingsService settingsService = newSettingsService(jdbc);
        Set<String> allSystems = Set.of(
                "credit-mall-lc", "jiuwenclaw", "mbank-demo", "mobile-bank-jiuwen-java", "test.orders_api-87c7a6d4");
        SystemScopeService scopeService = scopeServiceFor(allSystems, jdbc, settingsService);
        CurrentUserPrincipal admin = adminPrincipal();

        TraceQueryService traceService = mock(TraceQueryService.class);
        when(traceService.listTracesPaginated(any(), any(), any(), any(), any(), any(), any(),
                anyInt(), anyInt(), anyInt(), any())).thenAnswer(inv -> {
            SystemQueryScope scope = inv.getArgument(10);
            return Map.of("content", List.of(), "totalElements", 0, "applied_systems", scope.readableSystemKeys());
        });
        TraceQueryController traceController = new TraceQueryController(
                traceService, mock(SpanRepository.class), scopeService, null, null, Clock.systemUTC());

        ApiResponse<Map<String, Object>> traceResp = traceController.listTraces(
                null, null, null, null, null, null, null, 50, "0", "10", null, admin);
        assertThat(traceResp.getCode()).isZero();
        assertThat(traceResp.getData().get("applied_systems"))
                .isEqualTo(scopeService.rollupSystemKeys(admin));

        // Single-system explicit query for an authorized but rollup-excluded system still succeeds.
        ApiResponse<Map<String, Object>> singleTraceResp = traceController.listTraces(
                null, null, null, null, null, null, null, 50, "0", "10", "credit-mall-lc", admin);
        assertThat(singleTraceResp.getData().get("applied_systems"))
                .isEqualTo(List.of("credit-mall-lc"));

        LogQueryService logService = mock(LogQueryService.class);
        ArgumentCaptor<SystemQueryScope> logScopeCaptor = ArgumentCaptor.forClass(SystemQueryScope.class);
        when(logService.queryLogs(any(), any(), any(), any(), any(), any(), any(), any(),
                anyInt(), anyInt(), logScopeCaptor.capture())).thenAnswer(inv -> {
            SystemQueryScope scope = inv.getArgument(10);
            return Map.of("content", List.of(), "totalElements", 0L, "applied_systems", scope.readableSystemKeys());
        });
        LogQueryController logController = new LogQueryController(logService, scopeService);

        ApiResponse<Map<String, Object>> logResp = logController.queryLogs(
                null, null, null, null, null, null, null, null, 0, 50, null, admin);
        assertThat(logResp.getCode()).isZero();
        verify(logService).queryLogs(any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt(), any());
        assertThat(logResp.getData().get("applied_systems"))
                .isEqualTo(scopeService.rollupSystemKeys(admin));
    }

    private static Map<String, Object> rowOf(List<Map<String, Object>> rows, String key) {
        return rows.stream()
                .filter(row -> key.equals(row.get("systemKey")))
                .findFirst()
                .orElseThrow();
    }

    private static ObsSystem obsSystem(String key, String displayName) {
        ObsSystem system = new ObsSystem();
        system.setSystemKey(key);
        system.setDisplayName(displayName);
        system.setStatus("ACTIVE");
        system.setMappingProfile("legacy-default-v1");
        system.setResourceServiceNames("[]");
        system.setCreatedAt(Instant.now());
        system.setUpdatedAt(Instant.now());
        return system;
    }

    private static ObsSystemProducer producer(String producerId, String systemKey) {
        ObsSystemProducer p = new ObsSystemProducer();
        p.setProducer(producerId);
        p.setSystemKey(systemKey);
        p.setCreatedAt(Instant.now());
        return p;
    }

    private static CurrentUserPrincipal adminPrincipal() {
        return CurrentUserPrincipal.from(AuthUser.builder()
                .id(1L)
                .username("demo-obs-admin")
                .displayName("demo-obs-admin")
                .enabled(true)
                .roles(Set.of(AuthRole.builder()
                        .code(SystemScopeService.ADMIN_ROLE)
                        .name(SystemScopeService.ADMIN_ROLE)
                        .build()))
                .build());
    }

    private static JdbcTemplate inMemoryJdbc() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:rollup-test-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "sa", "");
        org.springframework.jdbc.datasource.init.ResourceDatabasePopulator populator =
                new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                        new org.springframework.core.io.ClassPathResource("schema.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(ds);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.update("INSERT INTO obs_migration_state (migration_key, batch_id, state, started_at, completed_at) "
                + "VALUES ('session-identity-v1', 'test', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        return jdbc;
    }

    private static SettingsService newSettingsService(JdbcTemplate jdbc) {
        SettingsService service = new SettingsService(new MockEnvironment());
        service.setJdbcTemplate(jdbc);
        service.loadExcludedFromAll();
        return service;
    }

    private static SystemScopeService scopeServiceFor(Set<String> keys, JdbcTemplate jdbc, SettingsService settingsService) {
        SystemDirectory directory = new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return keys.stream()
                        .map(k -> new RegisteredSystem(k, "legacy-default-v1", Set.of(), "demo", "ACTIVE"))
                        .toList();
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
        SystemScopeService service = new SystemScopeService(mock(UserSystemScopeRepository.class), directory, jdbc);
        try {
            var setter = SystemScopeService.class.getDeclaredMethod("setSettingsService", SettingsService.class);
            setter.setAccessible(true);
            setter.invoke(service, settingsService);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return service;
    }
}
