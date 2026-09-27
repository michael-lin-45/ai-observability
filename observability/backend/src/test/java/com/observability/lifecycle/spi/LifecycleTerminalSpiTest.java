package com.observability.lifecycle.spi;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LifecycleTerminalSpiTest {

    @Test
    void callbackAndMqReceiptFixturesUseTheSameFrameworkNeutralContracts() {
        LifecycleSourceAdapter<CallbackEvent> sourceAdapter = event -> new LifecycleEvent(
                event.eventId(), event.operationId(), event.attemptId(), LifecycleType.TOOL,
                LifecyclePhase.STARTED, "trace-1", null, "session-1", "turn-1",
                event.occurredAt(), "callback-v1", Map.of("tool.name", "transfer"));
        LifecycleEvent event = sourceAdapter.adapt(new CallbackEvent(
                "evt-1", "op-1", "attempt-1", Instant.parse("2026-09-27T06:00:00Z")));

        TerminalOutcomeAdapter<MqReceiptMessage> terminalAdapter = message -> Optional.of(new TerminalSignal(
                "transfer", "transfer-receipt-v1", TerminalSource.MQ,
                message.operationId(), message.attemptId(), message.occurredAt(),
                Map.of("receipt_status", message.receiptStatus(), "duration_ms", message.durationMs())));
        TerminalSignal signal = terminalAdapter.adapt(new MqReceiptMessage(
                "op-1", "attempt-1", "SETTLED", "-7", Instant.parse("2026-09-27T06:00:01Z")))
                .orElseThrow();

        OutcomeProfileRegistry registry = new OutcomeProfileRegistry(List.of(new TransferReceiptProfile()));
        TerminalOutcome outcome = registry.require(signal.businessDomain(), signal.sourceSchemaVersion())
                .toOutcome(signal);

        assertThat(event.eventType()).isEqualTo(LifecycleType.TOOL);
        assertThat(event.phase()).isEqualTo(LifecyclePhase.STARTED);
        assertThat(outcome.state()).isEqualTo(TerminalState.SUCCEEDED);
        assertThat(outcome.terminalSource()).isEqualTo(TerminalSource.MQ);
        assertThat(outcome.receiptRef()).isEqualTo("SETTLED");
        assertThat(outcome.durationMs()).isEqualTo(-7L);
    }

    @Test
    void httpSuccessWithoutAReceiptDoesNotBecomeBusinessSuccess() {
        TerminalSignal signal = new TerminalSignal("transfer", "transfer-receipt-v1", TerminalSource.SSE,
                "op-2", "attempt-1", Instant.parse("2026-09-27T06:00:01Z"), Map.of("http_status", "200"));
        TerminalOutcome outcome = new TransferReceiptProfile().toOutcome(signal);

        assertThat(outcome.state()).isEqualTo(TerminalState.UNKNOWN_TERMINAL);
        assertThat(outcome.receiptRef()).isNull();
    }

    @Test
    void profileResolutionIsExactAndNeverFallsBackToTheLatestVersion() {
        OutcomeProfileRegistry registry = new OutcomeProfileRegistry(List.of(new TransferReceiptProfile()));

        assertThat(registry.find("transfer", "transfer-receipt-v1")).containsInstanceOf(TransferReceiptProfile.class);
        assertThat(registry.find("transfer", "transfer-receipt-v2")).isEmpty();
        assertThatThrownBy(() -> registry.require("transfer", "transfer-receipt-v2"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("UNSUPPORTED_OUTCOME_PROFILE");
    }

    @Test
    void canonicalEventsRejectMissingIdentityAndKeepAttributesImmutable() {
        assertThatThrownBy(() -> new LifecycleEvent("evt", "", "attempt", LifecycleType.RUN,
                LifecyclePhase.STARTED, null, null, null, null, Instant.now(), "v1", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("operationId");

        LifecycleEvent event = new LifecycleEvent("evt", "op", "attempt", LifecycleType.RUN,
                LifecyclePhase.COMPLETED, null, null, null, null, Instant.now(), "v1", Map.of("safe", "yes"));
        assertThatThrownBy(() -> event.attributes().put("other", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void sharedSpiContainsNoApplicationSpecificDependencies() throws Exception {
        var files = java.nio.file.Files.list(java.nio.file.Path.of("src/main/java/com/observability/lifecycle/spi"));
        try (files) {
            assertThat(files).allSatisfy(path -> {
                try {
                    String source = java.nio.file.Files.readString(path).toLowerCase(java.util.Locale.ROOT);
                    assertThat(source).doesNotContain("finance", "icbc_shanghai");
                } catch (java.io.IOException error) {
                    throw new AssertionError(error);
                }
            });
        }
    }

    private record CallbackEvent(String eventId, String operationId, String attemptId, Instant occurredAt) { }

    private record MqReceiptMessage(String operationId, String attemptId, String receiptStatus,
                                    String durationMs, Instant occurredAt) { }

    private static final class TransferReceiptProfile implements OutcomeProfile {
        @Override public String businessDomain() { return "transfer"; }
        @Override public String sourceSchemaVersion() { return "transfer-receipt-v1"; }

        @Override
        public TerminalOutcome toOutcome(TerminalSignal signal) {
            String receipt = signal.safeFields().get("receipt_status");
            TerminalState state = "SETTLED".equals(receipt) ? TerminalState.SUCCEEDED
                    : "DECLINED".equals(receipt) ? TerminalState.FAILED : TerminalState.UNKNOWN_TERMINAL;
            Long duration = parseLong(signal.safeFields().get("duration_ms"));
            return new TerminalOutcome("terminal-" + signal.operationId(), signal.operationId(),
                    signal.attemptId(), state, signal.terminalSource(), null, null, duration,
                    receipt, signal.occurredAt(), signal.sourceSchemaVersion());
        }

        private static Long parseLong(String value) {
            try { return value == null ? null : Long.valueOf(value); }
            catch (NumberFormatException ignored) { return null; }
        }
    }
}
