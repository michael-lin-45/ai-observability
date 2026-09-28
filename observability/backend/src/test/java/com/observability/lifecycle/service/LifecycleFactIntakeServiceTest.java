package com.observability.lifecycle.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.lifecycle.spi.LifecycleEvent;
import com.observability.lifecycle.spi.LifecyclePhase;
import com.observability.lifecycle.spi.LifecycleSourceAdapter;
import com.observability.lifecycle.spi.LifecycleType;
import com.observability.lifecycle.spi.OutcomeProfile;
import com.observability.lifecycle.spi.OutcomeProfileRegistry;
import com.observability.lifecycle.spi.PublishResult;
import com.observability.lifecycle.spi.ReliableFactPublisher;
import com.observability.lifecycle.spi.TerminalOutcome;
import com.observability.lifecycle.spi.TerminalOutcomeAdapter;
import com.observability.lifecycle.spi.TerminalSignal;
import com.observability.lifecycle.spi.TerminalSource;
import com.observability.lifecycle.spi.TerminalState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LifecycleFactIntakeServiceTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void sourceAdapterPublishesCanonicalLifecycleUsingItsStableEventId() throws Exception {
        AtomicReference<String> publishedKey = new AtomicReference<>();
        AtomicReference<String> publishedJson = new AtomicReference<>();
        LifecycleFactIntakeService service = new LifecycleFactIntakeService(
                publisher(publishedKey, publishedJson), mapper);
        LifecycleSourceAdapter<Callback> adapter = callback -> new LifecycleEvent(
                "event-42", callback.operationId(), "attempt-3", LifecycleType.TOOL,
                LifecyclePhase.RECOVERED, "trace-8", "span-9", "session-7", "turn-6",
                Instant.parse("2026-09-28T08:00:00Z"), "callback-v1", Map.of("tool", "balance"));

        PublishResult result = service.publishLifecycle(adapter, new Callback("operation-1"));

        JsonNode payload = mapper.readTree(publishedJson.get());
        assertThat(result).isEqualTo(PublishResult.ACCEPTED);
        assertThat(publishedKey.get()).isEqualTo("event-42");
        assertThat(payload.path("eventType").asText()).isEqualTo("TOOL");
        assertThat(payload.path("phase").asText()).isEqualTo("RECOVERED");
        assertThat(payload.path("operationId").asText()).isEqualTo("operation-1");
    }

    @Test
    void terminalAdapterAndExactProfilePublishProfileClassifiedOutcome() throws Exception {
        AtomicReference<String> publishedKey = new AtomicReference<>();
        AtomicReference<String> publishedJson = new AtomicReference<>();
        LifecycleFactIntakeService service = new LifecycleFactIntakeService(
                publisher(publishedKey, publishedJson), mapper);
        TerminalOutcomeAdapter<Map<String, String>> adapter = payload -> Optional.of(new TerminalSignal(
                "demo-transfer", payload.get("schema"), TerminalSource.SSE,
                payload.get("operation"), payload.get("attempt"), Instant.parse("2026-09-28T08:01:00Z"),
                Map.of("http_status", payload.get("http_status"), "receipt_state", payload.get("receipt_state"))));

        Optional<PublishResult> result = service.publishTerminal(adapter,
                Map.of("schema", "receipt-v1", "operation", "op-9", "attempt", "a-2",
                        "http_status", "200", "receipt_state", "PENDING"),
                new OutcomeProfileRegistry(List.of(new ReceiptProfile())));

        JsonNode payload = mapper.readTree(publishedJson.get());
        assertThat(result).contains(PublishResult.ACCEPTED);
        assertThat(publishedKey.get()).isEqualTo("receipt-op-9-a-2");
        assertThat(payload.path("state").asText()).isEqualTo("FAILED");
        assertThat(payload.path("businessCode").asText()).isEqualTo("RECEIPT_PENDING");
    }

    @Test
    void noTerminalSignalDoesNotEnqueueAnEvent() {
        AtomicReference<String> publishedKey = new AtomicReference<>();
        LifecycleFactIntakeService service = new LifecycleFactIntakeService(
                publisher(publishedKey, new AtomicReference<>()), mapper);

        Optional<PublishResult> result = service.publishTerminal(payload -> Optional.empty(), "still-running",
                new OutcomeProfileRegistry(List.of(new ReceiptProfile())));

        assertThat(result).isEmpty();
        assertThat(publishedKey).hasValue(null);
    }

    @Test
    void unknownTerminalSchemaFailsClosedBeforeOutbox() {
        AtomicReference<String> publishedKey = new AtomicReference<>();
        LifecycleFactIntakeService service = new LifecycleFactIntakeService(
                publisher(publishedKey, new AtomicReference<>()), mapper);
        TerminalOutcomeAdapter<String> adapter = ignored -> Optional.of(new TerminalSignal(
                "demo-transfer", "unknown-v9", TerminalSource.RECEIPT, "op-10", "a-1",
                Instant.parse("2026-09-28T08:02:00Z"), Map.of("receipt_state", "SETTLED")));

        assertThatThrownBy(() -> service.publishTerminal(adapter, "receipt",
                new OutcomeProfileRegistry(List.of(new ReceiptProfile()))))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("UNSUPPORTED_OUTCOME_PROFILE");
        assertThat(publishedKey).hasValue(null);
    }

    private static ReliableFactPublisher<String> publisher(AtomicReference<String> key,
                                                           AtomicReference<String> payload) {
        return (idempotencyKey, serializedFact) -> {
            key.set(idempotencyKey);
            payload.set(serializedFact);
            return PublishResult.ACCEPTED;
        };
    }

    private record Callback(String operationId) { }

    private static final class ReceiptProfile implements OutcomeProfile {
        @Override public String businessDomain() { return "demo-transfer"; }
        @Override public String sourceSchemaVersion() { return "receipt-v1"; }

        @Override
        public TerminalOutcome toOutcome(TerminalSignal signal) {
            String state = signal.safeFields().get("receipt_state");
            boolean settled = "SETTLED".equals(state);
            return new TerminalOutcome("receipt-" + signal.operationId() + "-" + signal.attemptId(),
                    signal.operationId(), signal.attemptId(),
                    settled ? TerminalState.SUCCEEDED : TerminalState.FAILED,
                    signal.terminalSource(), settled ? "BUSINESS_OK" : "RECEIPT_PENDING",
                    null, 120L, "receipt-ref-safe", signal.occurredAt(), signal.sourceSchemaVersion());
        }
    }
}
