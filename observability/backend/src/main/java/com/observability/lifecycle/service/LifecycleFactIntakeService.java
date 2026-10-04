package com.observability.lifecycle.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.lifecycle.spi.LifecycleEvent;
import com.observability.lifecycle.spi.LifecycleSourceAdapter;
import com.observability.lifecycle.spi.OutcomeProfile;
import com.observability.lifecycle.spi.OutcomeProfileRegistry;
import com.observability.lifecycle.spi.PublishResult;
import com.observability.lifecycle.spi.ReliableFactPublisher;
import com.observability.lifecycle.spi.TerminalOutcome;
import com.observability.lifecycle.spi.TerminalOutcomeAdapter;
import com.observability.lifecycle.spi.TerminalSignal;

import java.util.Objects;
import java.util.Optional;

/**
 * Framework-neutral application boundary from safe canonical lifecycle/terminal facts to a
 * reliable publisher. Source adapters own allowlisting and masking; this class uses canonical
 * event IDs as durable idempotency keys and refuses unknown terminal profiles.
 */
public final class LifecycleFactIntakeService {
    private final ReliableFactPublisher<String> publisher;
    private final ObjectMapper objectMapper;

    public LifecycleFactIntakeService(ReliableFactPublisher<String> publisher, ObjectMapper objectMapper) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").copy()
                .findAndRegisterModules();
    }

    public <S> PublishResult publishLifecycle(String systemKey, LifecycleSourceAdapter<S> adapter, S sourceEvent) {
        Objects.requireNonNull(adapter, "adapter");
        LifecycleEvent event = Objects.requireNonNull(adapter.adapt(sourceEvent), "canonical lifecycle event");
        return publisher.publish(systemKey, event.eventId(), encode(event));
    }

    public <P> Optional<PublishResult> publishTerminal(String systemKey,
            TerminalOutcomeAdapter<P> adapter, P transportPayload, OutcomeProfileRegistry profiles) {
        Objects.requireNonNull(adapter, "adapter");
        Objects.requireNonNull(profiles, "profiles");
        Optional<TerminalSignal> adapted = Objects.requireNonNull(
                adapter.adapt(transportPayload), "terminal adapter result");
        if (adapted.isEmpty()) {
            return Optional.empty();
        }

        TerminalSignal signal = adapted.get();
        OutcomeProfile profile = profiles.require(signal.businessDomain(), signal.sourceSchemaVersion());
        TerminalOutcome outcome = Objects.requireNonNull(profile.toOutcome(signal), "terminal outcome");
        if (!signal.operationId().equals(outcome.operationId())
                || !signal.attemptId().equals(outcome.attemptId())
                || !signal.sourceSchemaVersion().equals(outcome.sourceSchemaVersion())
                || signal.terminalSource() != outcome.terminalSource()) {
            throw new IllegalStateException("TERMINAL_OUTCOME_IDENTITY_MISMATCH");
        }
        return Optional.of(publisher.publish(systemKey, outcome.eventId(), encode(outcome)));
    }

    private String encode(Object canonicalFact) {
        try {
            return objectMapper.writeValueAsString(canonicalFact);
        } catch (Exception serializationFailure) {
            throw new IllegalArgumentException("CANONICAL_FACT_NOT_SERIALIZABLE");
        }
    }
}
