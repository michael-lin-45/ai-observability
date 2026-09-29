package com.observability.studio;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StudioReaderConfigurationTest {
    private static final String APPROVED_FINGERPRINT = "studio-trace-v1:" + "a".repeat(64);

    @Test
    void enabledReaderRefusesToStartWithoutReadOnlyCredentialApproval() {
        assertThatThrownBy(() -> create("jdbc:mysql://studio.example/agent", "studio_reader", "secret",
                APPROVED_FINGERPRINT, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_READ_ONLY_APPROVAL_REQUIRED");
    }

    @Test
    void enabledReaderRefusesUnapprovedSchemaAndCredentialsEmbeddedInJdbcUrl() {
        assertThatThrownBy(() -> create("jdbc:mysql://studio.example/agent", "studio_reader", "secret",
                "studio-trace-v1:unapproved", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_FINGERPRINT_NOT_APPROVED");
        assertThatThrownBy(() -> create("jdbc:mysql://studio.example/agent?password=leaked", "studio_reader",
                "secret", APPROVED_FINGERPRINT, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_CREDENTIALS_IN_URL_FORBIDDEN");
    }

    @Test
    void enabledReaderRequiresAnExplicitProducerAndDedicatedConnectionCredentials() {
        assertThatThrownBy(() -> new StudioReaderConfiguration().createIngestService(
                "source-a", "", "jdbc:mysql://studio.example/agent", "studio_reader", "secret",
                APPROVED_FINGERPRINT, true, null, resolver(), MetricRejectionLedger.memoryOnly()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_PRODUCER_REQUIRED");
        assertThatThrownBy(() -> create("jdbc:mysql://studio.example/agent", "", "secret",
                APPROVED_FINGERPRINT, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_CREDENTIALS_REQUIRED");
    }

    private static void create(String jdbcUrl, String username, String password,
                               String fingerprint, boolean readOnlyApproved) {
        new StudioReaderConfiguration().createIngestService(
                "source-a", "studio-producer-a", jdbcUrl, username, password, fingerprint,
                readOnlyApproved, null, resolver(), MetricRejectionLedger.memoryOnly());
    }

    private static SystemResolver resolver() {
        return new SystemResolver(new SystemDirectory() {
            @Override public List<RegisteredSystem> systems() { return List.of(); }
            @Override public Optional<String> systemKeyForProducer(String producer) { return Optional.empty(); }
            @Override public Optional<String> systemKeyForUpstreamCode(String code) { return Optional.empty(); }
        });
    }
}
