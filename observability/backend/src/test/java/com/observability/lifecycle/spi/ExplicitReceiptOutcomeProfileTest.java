package com.observability.lifecycle.spi;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExplicitReceiptOutcomeProfileTest {
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-29T03:00:00Z");

    private final ExplicitReceiptOutcomeProfile transferProfile = new ExplicitReceiptOutcomeProfile(
            "transfer", "transfer-receipt-v1", "receipt_status", "receipt_ref", "SETTLED", "DECLINED");

    @Test
    void conversationEndAndTransportSuccessWithoutReceiptRemainUnknown() {
        TerminalOutcome outcome = transferProfile.toOutcome(signal("transfer", "transfer-receipt-v1",
                TerminalSource.SSE, Map.of("event", "conversation_end", "success", "true", "http_status", "200")));

        assertThat(outcome.state()).isEqualTo(TerminalState.UNKNOWN_TERMINAL);
        assertThat(outcome.receiptRef()).isNull();
    }

    @Test
    void successStatusWithoutReceiptReferenceRemainsUnknown() {
        TerminalOutcome outcome = transferProfile.toOutcome(signal("transfer", "transfer-receipt-v1",
                TerminalSource.SSE, Map.of("receipt_status", "SETTLED", "success", "true")));

        assertThat(outcome.state()).isEqualTo(TerminalState.UNKNOWN_TERMINAL);
    }

    @Test
    void explicitReceiptSuccessIsStableAcrossDeliveryRetries() {
        TerminalSignal receipt = signal("transfer", "transfer-receipt-v1", TerminalSource.SSE,
                Map.of("receipt_status", "SETTLED", "receipt_ref", "safe-ref-17"));

        TerminalOutcome first = transferProfile.toOutcome(receipt);
        TerminalOutcome retry = transferProfile.toOutcome(receipt);

        assertThat(first.state()).isEqualTo(TerminalState.SUCCEEDED);
        assertThat(first.receiptRef()).isEqualTo("safe-ref-17");
        assertThat(retry.eventId()).isEqualTo(first.eventId());
    }

    @Test
    void explicitDeclineIsFailureEvenWithoutReceiptReference() {
        TerminalOutcome outcome = transferProfile.toOutcome(signal("transfer", "transfer-receipt-v1",
                TerminalSource.SSE, Map.of("receipt_status", "DECLINED")));

        assertThat(outcome.state()).isEqualTo(TerminalState.FAILED);
    }

    @Test
    void unrecognizedStatusIsNeverGuessedFromTransportSuccess() {
        TerminalOutcome outcome = transferProfile.toOutcome(signal("transfer", "transfer-receipt-v1",
                TerminalSource.SSE, Map.of("receipt_status", "APPROVED", "receipt_ref", "safe-ref-17",
                        "success", "true")));

        assertThat(outcome.state()).isEqualTo(TerminalState.UNKNOWN_TERMINAL);
    }

    @Test
    void secondDomainUsesSameProfileContractWithDifferentKeysAndSource() {
        ExplicitReceiptOutcomeProfile loanProfile = new ExplicitReceiptOutcomeProfile(
                "loan-disbursement", "loan-result-v2", "final_state", "confirmation_id", "BOOKED", "REJECTED");

        TerminalOutcome outcome = loanProfile.toOutcome(signal("loan-disbursement", "loan-result-v2",
                TerminalSource.MQ, Map.of("final_state", "BOOKED", "confirmation_id", "safe-confirm-4")));

        assertThat(outcome.state()).isEqualTo(TerminalState.SUCCEEDED);
        assertThat(outcome.terminalSource()).isEqualTo(TerminalSource.MQ);
        assertThat(outcome.receiptRef()).isEqualTo("safe-confirm-4");
    }

    @Test
    void receiptReferenceCannotReuseTheStatusField() {
        assertThatThrownBy(() -> new ExplicitReceiptOutcomeProfile(
                "transfer", "receipt-v1", "state", "state", "SETTLED", "DECLINED"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private TerminalSignal signal(String domain, String schema, TerminalSource source, Map<String, String> fields) {
        return new TerminalSignal(domain, schema, source, "operation-17", "attempt-2", OCCURRED_AT, fields);
    }
}
