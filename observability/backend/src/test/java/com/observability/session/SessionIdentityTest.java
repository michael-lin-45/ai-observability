package com.observability.session;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Composite session identity: one business session is keyed by system, producer and session id
 * together, so two systems that mint the same session id never collapse into one row.
 */
class SessionIdentityTest {

    @Test
    void theSameTripleResolvesToTheSameIdentity() {
        SessionIdentity first = SessionIdentity.of("mbank-demo", "jiuwenswarm", "s-42");
        SessionIdentity second = SessionIdentity.of("mbank-demo", "jiuwenswarm", "s-42");

        assertThat(first).isEqualTo(second);
        assertThat(first).hasSameHashCodeAs(second);
    }

    @Test
    void anotherSystemKeyIsADifferentSessionEvenWhenTheIdMatches() {
        assertThat(SessionIdentity.of("mbank-demo", "jiuwenswarm", "s-42"))
                .isNotEqualTo(SessionIdentity.of("openjiuwen", "jiuwenswarm", "s-42"));
    }

    @Test
    void anotherProducerIsADifferentSessionEvenWhenTheIdMatches() {
        assertThat(SessionIdentity.of("mbank-demo", "jiuwenswarm", "s-42"))
                .isNotEqualTo(SessionIdentity.of("mbank-demo", "agent-runtime", "s-42"));
    }

    @Test
    void aBlankSessionIdIsRejected() {
        assertThatThrownBy(() -> SessionIdentity.of("mbank-demo", "jiuwenswarm", "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sessionId");
    }

    @Test
    void anUnresolvedSystemKeyIsCarriedAsUnknownAndNeverGuessed() {
        SessionIdentity unresolved = SessionIdentity.of(null, "jiuwenswarm", "s-42");

        assertThat(unresolved.systemKey()).isEqualTo(SessionIdentity.UNKNOWN_SYSTEM_KEY);
        assertThat(SessionIdentity.of("mbank-demo", "jiuwenswarm", "s-42")).isNotEqualTo(unresolved);
    }
}
