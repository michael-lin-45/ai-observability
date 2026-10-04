package com.observability.lifecycle.spi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.observability.lifecycle.persistence.JdbcReliableFactPublisher;
import com.observability.lifecycle.service.LifecycleFactIntakeService;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcReliableFactPublisherTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void transientFailureSurvivesPublisherRestartAndReusesTerminalReceiptEnvelope() throws Exception {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-09-27T06:00:00Z"));
        TerminalOutcome outcome = new TerminalOutcome("terminal-event-7", "operation-42", "attempt-3",
                TerminalState.SUCCEEDED, TerminalSource.MQ, "BUSINESS_OK", null, 125L,
                "receipt-991", Instant.parse("2026-09-27T06:00:01Z"), "receipt-v1");
        AtomicReference<String> firstPayload = new AtomicReference<>();

        PublishResult first = publisher(dataSource, (key, payload) -> {
            firstPayload.set(payload);
            return PublishResult.RETRYABLE_REJECTION;
        }, clock).publish("mbank-demo", outcome.eventId(), outcome);

        assertThat(first).isEqualTo(PublishResult.RETRYABLE_REJECTION);
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT status FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                outcome.eventId())).isEqualTo("PENDING");
        JsonNode persisted = mapper.readTree(new JdbcTemplate(dataSource).queryForObject(
                "SELECT safe_payload_json FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                outcome.eventId()));
        assertThat(persisted.path("eventId").asText()).isEqualTo("terminal-event-7");
        assertThat(persisted.path("operationId").asText()).isEqualTo("operation-42");
        assertThat(persisted.path("attemptId").asText()).isEqualTo("attempt-3");
        assertThat(persisted.path("receiptRef").asText()).isEqualTo("receipt-991");

        clock.advance(Duration.ofSeconds(1));
        AtomicReference<String> retryKey = new AtomicReference<>();
        AtomicReference<String> retryPayload = new AtomicReference<>();
        int retried = publisher(dataSource, (key, payload) -> {
            retryKey.set(key);
            retryPayload.set(payload);
            return PublishResult.ACCEPTED;
        }, clock).retryDue(20);

        assertThat(retried).isEqualTo(1);
        assertThat(retryKey.get()).isEqualTo(outcome.eventId());
        assertThat(retryPayload.get()).isEqualTo(firstPayload.get());
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT status FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                outcome.eventId())).isEqualTo("DELIVERED");
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT attempt_count FROM reliable_fact_outbox WHERE idempotency_key = ?", Integer.class,
                outcome.eventId())).isEqualTo(2);
    }

    @Test
    void permanentRejectionIsTerminalAndSameKeyWithDifferentPayloadIsRejected() {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-09-27T06:00:00Z"));
        AtomicInteger sends = new AtomicInteger();
        var publisher = publisher(dataSource, (key, payload) -> {
            sends.incrementAndGet();
            return PublishResult.PERMANENT_REJECTION;
        }, clock);

        assertThat(publisher.publish("mbank-demo", "event-1", "{\"safe\":\"original\"}"))
                .isEqualTo(PublishResult.PERMANENT_REJECTION);
        assertThat(publisher.publish("mbank-demo", "event-1", "{\"safe\":\"changed\"}"))
                .isEqualTo(PublishResult.PERMANENT_REJECTION);
        assertThat(publisher.retryDue(20)).isZero();
        assertThat(sends).hasValue(1);
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT safe_payload_json FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                "event-1")).isEqualTo("{\"safe\":\"original\"}");
    }

    @Test
    void acceptedDuplicateDoesNotRedeliverLocally() {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-09-27T06:00:00Z"));
        AtomicInteger sends = new AtomicInteger();
        var publisher = publisher(dataSource, (key, payload) -> {
            sends.incrementAndGet();
            return PublishResult.ACCEPTED;
        }, clock);

        assertThat(publisher.publish("mbank-demo", "event-2", "{\"safe\":true}")).isEqualTo(PublishResult.ACCEPTED);
        assertThat(publisher.publish("mbank-demo", "event-2", "{\"safe\":true}")).isEqualTo(PublishResult.DUPLICATE);
        assertThat(sends).hasValue(1);
    }

    @Test
    void nonDemoSystemKeyIsPersistedExplicitlyAndSurvivesRestartAndRetry() throws Exception {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-10-03T06:00:00Z"));

        PublishResult first = publisher(dataSource, (key, payload) -> PublishResult.RETRYABLE_REJECTION,
                clock).publish("credit-mall-lc", "event-sys-1", "{\"safe\":true}");
        assertThat(first).isEqualTo(PublishResult.RETRYABLE_REJECTION);
        // trusted attribution is persisted at enqueue time, not derived from the demo default
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT system_key FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                "event-sys-1")).isEqualTo("credit-mall-lc");

        // restart: a brand-new publisher instance (fresh registration state) retries the row
        clock.advance(Duration.ofSeconds(1));
        int retried = publisher(dataSource, (key, payload) -> PublishResult.ACCEPTED, clock).retryDue(10);

        assertThat(retried).isEqualTo(1);
        // retry/replay never re-guesses identity from changed registration config (design R09)
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT system_key FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                "event-sys-1")).isEqualTo("credit-mall-lc");
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT status FROM reliable_fact_outbox WHERE idempotency_key = ?", String.class,
                "event-sys-1")).isEqualTo("DELIVERED");
    }

    @Test
    void blankSystemKeyIsRejectedInsteadOfDefaultingToTheDemoSystem() {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-10-03T06:00:00Z"));
        var publisher = publisher(dataSource, (key, payload) -> PublishResult.ACCEPTED, clock);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> publisher.publish(null, "event-sys-2", "{\"safe\":true}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("systemKey");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> publisher.publish("   ", "event-sys-3", "{\"safe\":true}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("systemKey");
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT COUNT(*) FROM reliable_fact_outbox", Long.class)).isZero();
    }

    @Test
    void transportCompletionCannotBecomeASettledReceiptAndDuplicateReceiptDeliversOnce() throws Exception {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-09-29T03:00:00Z"));
        AtomicInteger sends = new AtomicInteger();
        JdbcReliableFactPublisher<String> outbox = this.<String>publisher(dataSource, (key, payload) -> {
            sends.incrementAndGet();
            return PublishResult.ACCEPTED;
        }, clock);
        LifecycleFactIntakeService intake = new LifecycleFactIntakeService(outbox, mapper);
        ExplicitReceiptOutcomeProfile profile = new ExplicitReceiptOutcomeProfile(
                "demo-transfer", "receipt-v1", "receipt_status", "receipt_ref", "SETTLED", "DECLINED");
        OutcomeProfileRegistry registry = new OutcomeProfileRegistry(List.of(profile));
        TerminalOutcomeAdapter<TerminalSignal> adapter = java.util.Optional::of;
        TerminalSignal conversationEnd = new TerminalSignal("demo-transfer", "receipt-v1", TerminalSource.SSE,
                "operation-9", "attempt-1", Instant.parse("2026-09-29T03:00:01Z"),
                Map.of("event", "conversation_end", "success", "true", "http_status", "200"));
        TerminalSignal settledReceipt = new TerminalSignal("demo-transfer", "receipt-v1", TerminalSource.SSE,
                "operation-9", "attempt-1", Instant.parse("2026-09-29T03:00:02Z"),
                Map.of("receipt_status", "SETTLED", "receipt_ref", "safe-ref-9"));

        assertThat(intake.publishTerminal("mbank-demo", adapter, conversationEnd, registry)).contains(PublishResult.ACCEPTED);
        assertThat(intake.publishTerminal("mbank-demo", adapter, settledReceipt, registry)).contains(PublishResult.ACCEPTED);
        assertThat(intake.publishTerminal("mbank-demo", adapter, settledReceipt, registry)).contains(PublishResult.DUPLICATE);

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        List<String> payloads = jdbc.queryForList("SELECT safe_payload_json FROM reliable_fact_outbox", String.class);
        assertThat(payloads).hasSize(2);
        int unknown = 0;
        int succeeded = 0;
        for (String payload : payloads) {
            JsonNode fact = mapper.readTree(payload);
            if ("UNKNOWN_TERMINAL".equals(fact.path("state").asText())) unknown++;
            if ("SUCCEEDED".equals(fact.path("state").asText())) {
                succeeded++;
                assertThat(fact.path("receiptRef").asText()).isEqualTo("safe-ref-9");
            }
        }
        assertThat(unknown).isEqualTo(1);
        assertThat(succeeded).isEqualTo(1);
        assertThat(sends).hasValue(2);
    }

    @Test
    void adaptedLifecycleBusinessEventSurvivesOutboxRestartAndRetriesWithStableIdentity() throws Exception {
        DataSource dataSource = newDatabase();
        MutableClock clock = new MutableClock(Instant.parse("2026-09-28T06:00:00Z"));
        AtomicReference<String> firstPayload = new AtomicReference<>();
        JdbcReliableFactPublisher<String> firstPublisher = this.<String>publisher(dataSource, (key, payload) -> {
            assertThat(key).isEqualTo("business-event-1");
            firstPayload.set(payload);
            return PublishResult.RETRYABLE_REJECTION;
        }, clock);
        LifecycleFactIntakeService intake = new LifecycleFactIntakeService(firstPublisher, mapper);
        var adapter = (com.observability.lifecycle.spi.LifecycleSourceAdapter<Callback>) callback ->
                new LifecycleEvent("business-event-1", callback.operationId(), "attempt-1",
                        com.observability.lifecycle.spi.LifecycleType.RUN,
                        com.observability.lifecycle.spi.LifecyclePhase.COMPLETED,
                        "trace-business-1", "span-business-1", "session-business-1", "turn-1",
                        Instant.parse("2026-09-28T06:00:00Z"), "callback-v1", Map.of("outcome", "safe"));

        assertThat(intake.publishLifecycle("mbank-demo", adapter, new Callback("operation-business-1")))
                .isEqualTo(PublishResult.RETRYABLE_REJECTION);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject("SELECT status FROM reliable_fact_outbox WHERE idempotency_key = ?",
                String.class, "business-event-1")).isEqualTo("PENDING");
        assertThat(mapper.readTree(jdbc.queryForObject(
                "SELECT safe_payload_json FROM reliable_fact_outbox WHERE idempotency_key = ?",
                String.class, "business-event-1")).path("operationId").asText())
                .isEqualTo("operation-business-1");

        clock.advance(Duration.ofSeconds(1));
        AtomicReference<String> retryKey = new AtomicReference<>();
        AtomicReference<String> retryPayload = new AtomicReference<>();
        int retried = publisher(dataSource, (key, payload) -> {
            retryKey.set(key);
            retryPayload.set(payload);
            return PublishResult.ACCEPTED;
        }, clock).retryDue(10);

        assertThat(retried).isEqualTo(1);
        assertThat(retryKey.get()).isEqualTo("business-event-1");
        assertThat(retryPayload.get()).isEqualTo(firstPayload.get());
        assertThat(jdbc.queryForObject("SELECT status FROM reliable_fact_outbox WHERE idempotency_key = ?",
                String.class, "business-event-1")).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM reliable_fact_outbox WHERE idempotency_key = ?",
                Integer.class, "business-event-1")).isEqualTo(2);
    }

    private <T> JdbcReliableFactPublisher<T> publisher(DataSource dataSource,
                                                        ReliableFactTransport transport,
                                                        Clock clock) {
        return new JdbcReliableFactPublisher<>(dataSource, transport, this::encode,
                clock, Duration.ofSeconds(30), Duration.ofSeconds(1), Duration.ofSeconds(8));
    }

    private String encode(Object fact) {
        if (fact instanceof String serialized) {
            return serialized;
        }
        try {
            return mapper.writeValueAsString(fact);
        } catch (Exception error) {
            throw new IllegalArgumentException("Fact serialization failed", error);
        }
    }

    private DataSource newDatabase() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:outbox_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        // system_key has NO default here on purpose: the INSERT must name it explicitly, so a
        // silent "DEFAULT 'mbank-demo'" fallback can never masquerade as trusted attribution.
        new JdbcTemplate(source).execute("""
                CREATE TABLE reliable_fact_outbox (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
                    system_key VARCHAR(64) NOT NULL,
                    payload_sha256 CHAR(64) NOT NULL,
                    safe_payload_json CLOB NOT NULL,
                    status VARCHAR(24) NOT NULL,
                    attempt_count INT NOT NULL,
                    next_attempt_at TIMESTAMP NOT NULL,
                    lease_until TIMESTAMP NULL,
                    claim_token VARCHAR(64) NULL,
                    last_result VARCHAR(32) NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """);
        return source;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) { this.now = now; }
        private void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private record Callback(String operationId) { }
}
