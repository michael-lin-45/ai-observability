package com.observability.config;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real {@code schema.sql} (the same file every startup executes) against H2 and proves the
 * two defects of 1022 §5 in RED form:
 *
 * <ul>
 *   <li>a restart re-runs the {@code mbank-demo} seed as an overwriting {@code MERGE}, so a
 *       manager's custom service names / display name / profile are silently reset;</li>
 *   <li>the default service-name list does not contain the Micrometer exporter identity
 *       {@code mobile-ai-demo}, so a legal Micrometer service name resolves to UNKNOWN.</li>
 * </ul>
 *
 * <p>The contract asserted here is the target contract of 1022 §5.1: the default seed only creates
 * missing records; an upgrade is an explicit, auditable, versioned migration.
 */
class MbankSystemSeedPreservationTest {

    private static final String MIGRATION_KEY = "mbank-resource-alias-20261022-v1";

    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;

    @BeforeEach
    void boot() {
        database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        jdbc = new JdbcTemplate(database);
        runSchema();
    }

    @AfterEach
    void shutdown() {
        if (database != null) {
            database.shutdown();
        }
    }

    private void runSchema() {
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(database);
    }

    /** RED-1: a second startup (the same seed script) must not overwrite manager-owned columns. */
    @Test
    void restartDoesNotOverwriteManagerOwnedSystemConfiguration() {
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, display_name = ?, "
                        + "mapping_profile = ?, deployment_environment = ?, status = ? "
                        + "WHERE system_key = 'mbank-demo'",
                "[\"mobile-ai-bank-agent\",\"custom-alias\"]", "manager-owned-name",
                "custom-profile-v2", "staging", "DISABLED");
        jdbc.update("INSERT INTO obs_system_producer (producer, system_key, created_at) "
                + "SELECT 'manager-producer', 'mbank-demo', CURRENT_TIMESTAMP "
                + "WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'manager-producer')");

        runSchema();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT display_name, mapping_profile, deployment_environment, status, "
                        + "resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'");
        assertThat(row.get("DISPLAY_NAME")).isEqualTo("manager-owned-name");
        assertThat(row.get("MAPPING_PROFILE")).isEqualTo("custom-profile-v2");
        assertThat(row.get("DEPLOYMENT_ENVIRONMENT")).isEqualTo("staging");
        assertThat(row.get("STATUS")).isEqualTo("DISABLED");
        assertThat(namesOf(String.valueOf(row.get("RESOURCE_SERVICE_NAMES"))))
                .containsExactly("mobile-ai-bank-agent", "custom-alias");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system_producer "
                + "WHERE producer = 'manager-producer' AND system_key = 'mbank-demo'", Integer.class))
                .isEqualTo(1);
    }

    /** RED-2: the seeded default must let a legal Micrometer service name resolve to the demo system. */
    @Test
    void legalMicrometerServiceNameResolvesToTheDemoSystemAfterInit() {
        SystemResolution resolution = new SystemResolver(directoryFromDatabase())
                .resolveResource("mobile-ai-demo", Map.of());

        assertThat(resolution.systemKey()).isEqualTo("mbank-demo");
        assertThat(resolution.reasonCode()).isEqualTo(SystemResolution.MATCHED);
    }

    /** GREEN guard: the fresh-database default set is the two legacy names plus the verified Micrometer name. */
    @Test
    void freshSeedCarriesTheThreeVerifiedDefaultServiceNames() {
        Set<String> names = namesOf(jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'", String.class));

        assertThat(names).containsExactlyInAnyOrder(
                "mobile-ai-bank-agent", "mobile-bank-demo", "mobile-ai-demo");
        assertThat(names).hasSize(3);
    }

    /** GREEN guard: protecting the demo row must not disturb the other seeded systems or producers. */
    @Test
    void protectingTheDemoRowLeavesOtherSeededSystemsAndProducersIntact() {
        jdbc.update("UPDATE obs_system SET resource_service_names = '[\"custom-alias\"]' "
                + "WHERE system_key = 'mbank-demo'");

        runSchema();

        assertThat(jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'jiuwenclaw'", String.class))
                .isEqualTo("[\"jiuwenclaw\"]");
        assertThat(jdbc.queryForObject(
                "SELECT system_key FROM obs_system_producer WHERE producer = 'jiuwenswarm-mobile-bank-agent'",
                String.class)).isEqualTo("jiuwenclaw");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_system WHERE system_key = 'mbank-demo'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_migration_state WHERE migration_key = ?", Integer.class, MIGRATION_KEY))
                .isZero();
    }

    private Set<String> namesOf(String json) {
        try {
            List<String> parsed = new ObjectMapper().readValue(json, new TypeReference<List<String>>() { });
            return new LinkedHashSet<>(parsed);
        } catch (Exception failure) {
            throw new AssertionError("resource_service_names is not a legal string array: " + json, failure);
        }
    }

    /** Directory adapter over the real seeded rows: same parsing contract as {@code JpaSystemDirectory}. */
    private SystemDirectory directoryFromDatabase() {
        List<RegisteredSystem> systems = jdbc.query(
                "SELECT system_key, mapping_profile, resource_service_names, deployment_environment, "
                        + "status, upstream_system_code FROM obs_system",
                (rs, rowNum) -> new RegisteredSystem(
                        rs.getString(1), rs.getString(2), namesOf(rs.getString(3)),
                        rs.getString(4), rs.getString(5), rs.getString(6)));
        return new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return systems;
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
    }
}
