package com.observability.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real {@code schema.sql} (the same file every startup executes) against H2 and verifies
 * that the separate Jiuwen Java system entry is idempotent and does not create account grants:
 *
 * <ul>
 *   <li>a restart preserves manager-owned {@code mbank-demo} values;</li>
 *   <li>the Java carrier has its own directory row and resolves both service and producer identities;</li>
 *   <li>the default and dedicated carrier seeds do not create account grants.</li>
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

    private void runFixture(String relativeFixturePath) throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path fixture = null;
        while (root != null) {
            Path candidate = root.resolve(relativeFixturePath);
            if (Files.isRegularFile(candidate)) {
                fixture = candidate;
                break;
            }
            root = root.getParent();
        }
        if (fixture == null) throw new IllegalStateException("SYSTEM_FIXTURE_NOT_FOUND: " + relativeFixturePath);
        try (var connection = database.getConnection()) {
            ScriptUtils.executeSqlScript(connection,
                    new EncodedResource(new FileSystemResource(fixture), StandardCharsets.UTF_8));
        }
    }

    /** Restart guard: a second startup must not overwrite manager-owned columns. */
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

    /** Resource resolution guard: a legal Micrometer service name resolves to the demo system. */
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

    @Test
    void jiuwenCarrierHasASeparateDirectoryRowAndBothIdentityMappings() {
        runSchema();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system "
                + "WHERE system_key = 'mobile-bank-jiuwen-java'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_user_system_scope "
                + "WHERE system_key = 'mobile-bank-jiuwen-java'", Integer.class)).isZero();

        Set<String> names = namesOf(jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java'",
                String.class));
        assertThat(names).containsExactlyInAnyOrder(
                "balance-agent", "intent-bank-router", "transfer-agent", "mobile-bank-jiuwen-java-workflow");
        assertThat(jdbc.queryForList("SELECT producer || '=' || system_key FROM obs_system_producer "
                        + "WHERE producer IN ('mobile-bank-jiuwen-java-e2e', 'mobile-bank-jiuwen-java-workflow') "
                        + "ORDER BY producer", String.class))
                .containsExactly("mobile-bank-jiuwen-java-e2e=mobile-bank-jiuwen-java",
                        "mobile-bank-jiuwen-java-workflow=mobile-bank-jiuwen-java");

        SystemResolver resolver = new SystemResolver(directoryFromDatabase());
        assertThat(resolver.resolveProducer("mobile-bank-jiuwen-java-workflow"))
                .isEqualTo(SystemResolution.matched("mobile-bank-jiuwen-java"));
        assertThat(resolver.resolveResource("mobile-bank-jiuwen-java-workflow", Map.of()))
                .isEqualTo(SystemResolution.matched("mobile-bank-jiuwen-java"));
    }

    @Test
    void dedicatedFixturesCreateTheSameDirectoryEntryAndProducerMappings() throws Exception {
        for (String fixture : List.of(
                "test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql",
                "test/observability/fixtures/p05-window-system-registration.sql")) {
            jdbc.update("DELETE FROM obs_system_producer WHERE system_key = 'mobile-bank-jiuwen-java'");
            jdbc.update("DELETE FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java'");

            runFixture(fixture);
            runFixture(fixture);

            Map<String, Object> row = jdbc.queryForMap("SELECT display_name, status, mapping_profile, "
                    + "deployment_environment, resource_service_names FROM obs_system "
                    + "WHERE system_key = 'mobile-bank-jiuwen-java'");
            assertThat(row.get("DISPLAY_NAME")).isEqualTo("Jiuwen Java 高码银行载体");
            assertThat(row.get("STATUS")).isEqualTo("ACTIVE");
            assertThat(row.get("MAPPING_PROFILE")).isEqualTo("openjiuwen-v1");
            assertThat(row.get("DEPLOYMENT_ENVIRONMENT")).isEqualTo("local-acceptance");
            assertThat(namesOf(String.valueOf(row.get("RESOURCE_SERVICE_NAMES"))))
                    .containsExactlyInAnyOrder("balance-agent", "intent-bank-router", "transfer-agent",
                            "mobile-bank-jiuwen-java-workflow");
            assertThat(jdbc.queryForList("SELECT producer || '=' || system_key FROM obs_system_producer "
                            + "WHERE producer IN ('mobile-bank-jiuwen-java-e2e', 'mobile-bank-jiuwen-java-workflow') "
                            + "ORDER BY producer", String.class))
                    .containsExactly("mobile-bank-jiuwen-java-e2e=mobile-bank-jiuwen-java",
                            "mobile-bank-jiuwen-java-workflow=mobile-bank-jiuwen-java");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_user_system_scope "
                    + "WHERE system_key = 'mobile-bank-jiuwen-java'", Integer.class)).isZero();
        }
    }

    @Test
    void jiuwenSeedUpgradesOnlyTheExactLegacyServiceBaseline() {
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, display_name = ?, "
                        + "mapping_profile = ?, deployment_environment = ?, status = ? "
                        + "WHERE system_key = 'mobile-bank-jiuwen-java'",
                "[\"balance-agent\",\"intent-bank-router\",\"transfer-agent\"]", "operator-owned-name",
                "operator-profile", "staging", "DISABLED");

        runSchema();

        Map<String, Object> row = jdbc.queryForMap("SELECT display_name, mapping_profile, deployment_environment, "
                + "status, resource_service_names FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java'");
        assertThat(row.get("DISPLAY_NAME")).isEqualTo("operator-owned-name");
        assertThat(row.get("MAPPING_PROFILE")).isEqualTo("operator-profile");
        assertThat(row.get("DEPLOYMENT_ENVIRONMENT")).isEqualTo("staging");
        assertThat(row.get("STATUS")).isEqualTo("DISABLED");
        assertThat(namesOf(String.valueOf(row.get("RESOURCE_SERVICE_NAMES"))))
                .containsExactlyInAnyOrder(
                        "balance-agent", "intent-bank-router", "transfer-agent", "mobile-bank-jiuwen-java-workflow");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_user_system_scope "
                + "WHERE system_key = 'mobile-bank-jiuwen-java'", Integer.class)).isZero();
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
                return jdbc.query("SELECT system_key FROM obs_system_producer WHERE producer = ?",
                        rs -> rs.next() ? Optional.of(rs.getString(1)) : Optional.empty(), producer);
            }
        };
    }
}
