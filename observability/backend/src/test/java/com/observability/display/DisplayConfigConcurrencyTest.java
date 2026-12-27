package com.observability.display;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.controller.DisplayConfigController;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.repository.DisplayConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@DataJpaTest(showSql = false, properties = {
        "spring.datasource.url=jdbc:h2:mem:display-config-concurrency;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DisplayConfigService.class, DisplayConfigConcurrencyTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DisplayConfigConcurrencyTest {
    @Autowired DisplayConfigService service;
    @Autowired DisplayConfigRepository repository;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void emptyStore() {
        repository.deleteAll();
    }

    @Test
    void firstConcurrentReadsInitializeExactlyOneDocument() throws Exception {
        var results = concurrently(service::getOrCreate, service::getOrCreate);
        assertThat(results.get(0)).isEqualTo(results.get(1));
        assertThat(repository.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sameVersionWritesYieldOneSuccessOneConflictAndPreserveWinner(boolean initialized) throws Exception {
        var defaults = service.getOrCreate();
        if (!initialized) repository.deleteAll();
        var current = initialized ? service.getOrCreate() : new DisplayConfigDocument(
                defaults.schemaVersion(), 0, defaults.dashboard(), defaults.monitor());
        var left = withHidden(current, "USG-001");
        var right = withHidden(current, "BUS-020");
        var mvc = MockMvcBuilders.standaloneSetup(new DisplayConfigController(service)).build();
        var responses = concurrently(() -> write(mvc, left), () -> write(mvc, right));
        assertThat(responses).extracting(WriteResult::code).containsExactlyInAnyOrder(0, 409);
        int winnerIndex = responses.get(0).code() == 0 ? 0 : 1;
        assertThat(mapper.readTree(responses.get(1 - winnerIndex).body()).path("message").asText())
                .contains("version conflict");
        var stored = service.getOrCreate();
        assertThat(stored.version()).isEqualTo(current.version() + 1);
        assertThat(stored.dashboard()).isEqualTo(current.dashboard());
        assertThat(stored.monitor()).isEqualTo((winnerIndex == 0 ? left : right).monitor());
    }

    private WriteResult write(MockMvc mvc, DisplayConfigDocument document) throws Exception {
        var response = mvc.perform(put("/api/v1/display-config")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(document)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return new WriteResult(mapper.readTree(response.getContentAsByteArray()).path("code").asInt(-1),
                response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static DisplayConfigDocument withHidden(DisplayConfigDocument current, String id) {
        return new DisplayConfigDocument(current.schemaVersion(), current.version(), current.dashboard(),
                new DisplayConfigDocument.MonitorSpec(List.of(id)));
    }

    private static <T> List<T> concurrently(Callable<T> first, Callable<T> second) throws Exception {
        var start = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var left = pool.submit(() -> afterBarrier(start, first));
            var right = pool.submit(() -> afterBarrier(start, second));
            return List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private static <T> T afterBarrier(CountDownLatch start, Callable<T> operation) throws Exception {
        start.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("concurrent writer did not start");
        return operation.call();
    }

    private record WriteResult(int code, String body) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean BackendMetricCatalog backendMetricCatalog() { return new BackendMetricCatalog(); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper().findAndRegisterModules(); }
    }
}
