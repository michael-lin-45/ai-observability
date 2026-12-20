package com.observability.config;

import com.observability.model.BusinessEvent;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SchemaInitializerBusinessEventTest {

    @Test
    void defaultModeNeverWritesDemoBusinessFacts() throws Exception {
        BusinessEventRepository repository = mock(BusinessEventRepository.class);
        SchemaInitializer initializer = initializer(repository, false);

        initializer.initializeSchema();

        verify(repository, never()).saveAll(any());
        verify(repository, never()).count();
    }

    @Test
    void explicitDemoModeWritesDeterministicAndMarkedFixtures() throws Exception {
        BusinessEventRepository repository = mock(BusinessEventRepository.class);
        when(repository.count()).thenReturn(0L);
        List<BusinessEvent> captured = new ArrayList<>();
        when(repository.saveAll(any())).thenAnswer(invocation -> {
            Iterable<BusinessEvent> rows = invocation.getArgument(0);
            rows.forEach(captured::add);
            return captured;
        });
        SchemaInitializer initializer = initializer(repository, true);

        initializer.initializeSchema();

        assertThat(captured).hasSize(1_380);
        assertThat(captured)
                .allMatch(event -> "demo".equals(event.getChannel()))
                .allMatch(event -> "mbank-demo".equals(event.getSystemKey()))
                .allMatch(event -> event.getEventId() != null
                        && event.getEventId().startsWith("demo-"));
    }

    private static SchemaInitializer initializer(BusinessEventRepository repository,
                                                 boolean seedEnabled) throws Exception {
        DataSource dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        AlertRuleRepository alertRules = mock(AlertRuleRepository.class);
        when(alertRules.count()).thenReturn(1L);

        SchemaInitializer initializer = new SchemaInitializer();
        ReflectionTestUtils.setField(initializer, "dataSource", dataSource);
        ReflectionTestUtils.setField(initializer, "alertRuleRepository", alertRules);
        ReflectionTestUtils.setField(initializer, "businessEventRepository", repository);
        ReflectionTestUtils.setField(initializer, "seedBusinessEventsEnabled", seedEnabled);
        ReflectionTestUtils.setField(initializer, "seedSystemsEnabled", seedEnabled);
        // This fixture tests explicit demo seeding, not a usable projection schema.
        ReflectionTestUtils.setField(initializer, "traceCandidateProjectionEnabled", false);
        return initializer;
    }
}
