package com.observability.config;

import com.observability.repository.AlertRuleRepository;
import com.observability.repository.BusinessEventRepository;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** D14: executing the actual startup schema must not overwrite governed registrations. */
class SchemaSeedPreservationTest {
    @TempDir Path temp;

    @Test void existingSystemConfigurationAndTimestampsSurviveStartup() {
        DataSource source = memory();
        schema(source);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.update("UPDATE obs_system SET display_name='operator name',status='DISABLED',"
                + "mapping_profile='operator-profile',resource_service_names='[\"operator-service\"]',"
                + "deployment_environment='operator-env',default_catalog_version='operator-v2',"
                + "created_at=TIMESTAMP '2020-01-02 03:04:05',updated_at=TIMESTAMP '2021-02-03 04:05:06'");
        var before = systems(jdbc);
        initialize(source);
        assertThat(systems(jdbc)).isEqualTo(before);
    }

    @Test void existingProducerOwnershipAndCreationTimeAreNeverReassignedBySeeds() {
        DataSource source = memory();
        schema(source);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.update("UPDATE obs_system_producer SET system_key='mbank-demo',"
                + "created_at=TIMESTAMP '2020-01-02 03:04:05'");
        var before = producers(jdbc);
        initialize(source);
        assertThat(producers(jdbc)).isEqualTo(before);
    }

    @Test void freshSchemaSeedsOnlyMissingRowsAndSecondInitializationChangesNothing() {
        DataSource source = memory();
        initialize(source);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        assertThat(systems(jdbc)).hasSize(4);
        assertThat(producers(jdbc)).hasSize(5);
        assertThat(systems(jdbc)).extracting(row -> row.get("system_key"))
                .containsExactlyInAnyOrder("mbank-demo", "jiuwenclaw", "credit-mall-lc", "mobile-bank-jiuwen-java");
        assertThat(producers(jdbc)).extracting(row -> row.get("producer"))
                .containsExactlyInAnyOrder("jiuwenclaw", "jiuwenswarm-mobile-bank-agent", "credit-mall-lc-agent",
                        "mobile-bank-jiuwen-java-workflow", "mobile-bank-jiuwen-java-e2e");
        var systemBefore = systems(jdbc);
        var producerBefore = producers(jdbc);
        initialize(source);
        assertThat(systems(jdbc)).isEqualTo(systemBefore);
        assertThat(producers(jdbc)).isEqualTo(producerBefore);
    }

    @Test void missingSeedIsRestoredWithoutTouchingOtherRows() {
        DataSource source = memory();
        schema(source);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.update("DELETE FROM obs_system_producer WHERE producer='credit-mall-lc-agent'");
        jdbc.update("DELETE FROM obs_system WHERE system_key='credit-mall-lc'");
        var systemBefore = systems(jdbc);
        var producerBefore = producers(jdbc);
        initialize(source);
        assertThat(systems(jdbc)).hasSize(4).containsAll(systemBefore);
        assertThat(producers(jdbc)).hasSize(5).containsAll(producerBefore);
        assertThat(jdbc.queryForObject("SELECT system_key FROM obs_system_producer WHERE producer='credit-mall-lc-agent'", String.class))
                .isEqualTo("credit-mall-lc");
    }

    @Test void wideningAnExistingRejectionReasonPreservesRowsAndAcceptsTheFullReasonCode() {
        DataSource source = memory();
        schema(source);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("ALTER TABLE obs_metric_rejection ALTER COLUMN reason SET DATA TYPE VARCHAR(32)");
        String insert = "INSERT INTO obs_metric_rejection (system_key, source_metric_name, reason, first_seen_at, last_seen_at) "
                + "VALUES ('mbank-demo', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)";
        jdbc.update(insert, "existing", "UNMAPPED");

        initialize(source);
        jdbc.update(insert, "identity.trace", "FRAMEWORK_CONVERSION_UNRECOGNIZED");
        initialize(source);

        assertThat(jdbc.queryForList("SELECT reason FROM obs_metric_rejection ORDER BY id", String.class))
                .containsExactly("UNMAPPED", "FRAMEWORK_CONVERSION_UNRECOGNIZED");
    }

    @Test void fileDatabaseReopenPreservesRegistrationRowsExactly() {
        String url = "jdbc:h2:file:" + temp.resolve("owned").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        DataSource first = new DriverManagerDataSource(url, "sa", "");
        initialize(first);
        var systemBefore = systems(new JdbcTemplate(first));
        var producerBefore = producers(new JdbcTemplate(first));
        DataSource reopened = new DriverManagerDataSource(url, "sa", "");
        initialize(reopened);
        assertThat(systems(new JdbcTemplate(reopened))).isEqualTo(systemBefore);
        assertThat(producers(new JdbcTemplate(reopened))).isEqualTo(producerBefore);
    }

    private static List<Map<String, Object>> systems(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT * FROM obs_system ORDER BY system_key");
    }
    private static List<Map<String, Object>> producers(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT * FROM obs_system_producer ORDER BY producer");
    }
    private static DataSource memory() {
        return new DriverManagerDataSource("jdbc:h2:mem:seed-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    }
    private static void schema(DataSource source) {
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(source);
    }
    @Test void unseededStartupHasNoOwnersAndDoesNotEraseExistingOnes() {
        DataSource source = memory();
        initialize(source, false);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        assertThat(systems(jdbc)).isEmpty();
        assertThat(producers(jdbc)).isEmpty();
        assertThat(jdbc.queryForList("select table_name from information_schema.columns "
                + "where column_name='system_key' and column_default is not null")).isEmpty();
        initialize(source, true);
        var before = systems(jdbc);
        var bindings = producers(jdbc);
        initialize(source, false);
        assertThat(systems(jdbc)).hasSize(4).isEqualTo(before);
        assertThat(producers(jdbc)).hasSize(5).isEqualTo(bindings);
    }

    private static void initialize(DataSource source) {
        initialize(source, true);
    }
    private static void initialize(DataSource source, boolean demo) {
        SchemaInitializer initializer = new SchemaInitializer();
        ReflectionTestUtils.setField(initializer, "dataSource", source);
        ReflectionTestUtils.setField(initializer, "seedSystemsEnabled", demo);
        AlertRuleRepository alerts = mock(AlertRuleRepository.class);
        when(alerts.count()).thenReturn(1L);
        ReflectionTestUtils.setField(initializer, "alertRuleRepository", alerts);
        ReflectionTestUtils.setField(initializer, "businessEventRepository", mock(BusinessEventRepository.class));
        initializer.initializeSchema();
    }
}
