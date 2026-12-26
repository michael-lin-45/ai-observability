package com.observability.metrics;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A governed metric query carries the server-resolved system range explicitly. There is no
 * "no system key means every system" reading left: an unresolved grant is a refusal, an empty
 * grant is an empty read, and a request key may only narrow the grant (ruling R-41, I-14).
 */
class MetricQuerySystemScopeTest {

    private static final Instant FROM = Instant.parse("2026-09-30T09:00:00Z");
    private static final Instant TO = Instant.parse("2026-09-30T09:05:00Z");

    private static MetricQuery query() {
        return new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration", FROM, TO, "5m", Map.of());
    }

    @Test
    void aQueryWithoutAServerResolvedGrantIsRefusedInsteadOfReadingEverySystem() {
        assertThat(query().grantedSystemKeys()).isNull();

        assertThatThrownBy(() -> query().readableSystemKeys())
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("system scope");
    }

    @Test
    void anExplicitSystemKeyAloneStillCannotOpenAnUnscopedRead() {
        assertThatThrownBy(() -> query().withSystemKey("mbank-demo").readableSystemKeys())
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("system scope");
    }

    @Test
    void anEmptyGrantResolvesToAnEmptyReadableRangeRatherThanEverySystem() {
        assertThat(query().withGrantedSystemKeys(List.of()).readableSystemKeys()).isEmpty();
    }

    @Test
    void aMultiSystemGrantIsReturnedSortedAndDeduplicated() {
        assertThat(query().withGrantedSystemKeys(
                List.of("openjiuwen", "mbank-demo", "mbank-demo")).readableSystemKeys())
                .containsExactly("mbank-demo", "openjiuwen");
    }

    @Test
    void anExplicitKeyInsideTheGrantNarrowsIt() {
        MetricQuery granted = query().withGrantedSystemKeys(List.of("mbank-demo", "openjiuwen"));

        assertThat(granted.withSystemKey("openjiuwen").readableSystemKeys())
                .containsExactly("openjiuwen");
    }

    @Test
    void anExplicitKeyOutsideTheGrantIsRefusedRatherThanWideningIt() {
        MetricQuery granted = query().withGrantedSystemKeys(List.of("mbank-demo"));

        assertThatThrownBy(() -> granted.withSystemKey("other-tenant").readableSystemKeys())
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("SYSTEM_SCOPE_FORBIDDEN");
    }

    @Test
    void theGrantSurvivesSystemKeyNarrowing() {
        MetricQuery granted = query().withGrantedSystemKeys(List.of("mbank-demo", "openjiuwen"));

        MetricQuery narrowed = granted.withSystemKey("mbank-demo");

        assertThat(narrowed.systemKey()).isEqualTo("mbank-demo");
        assertThat(narrowed.grantedSystemKeys()).containsExactly("mbank-demo", "openjiuwen");
    }

    @Test
    void anUnregisterableGrantedKeyIsRejectedAtConstruction() {
        assertThatThrownBy(() -> query().withGrantedSystemKeys(List.of("bad key")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sixAndSevenArgConstructorsKeepCompilingWithAnUnresolvedGrant() {
        MetricQuery sixArg = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration", FROM, TO, "5m", Map.of());
        MetricQuery sevenArg = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration", FROM, TO, "5m", Map.of(),
                "mbank-demo");

        assertThat(sixArg.grantedSystemKeys()).isNull();
        assertThat(sevenArg.grantedSystemKeys()).isNull();
        assertThat(sevenArg.systemKey()).isEqualTo("mbank-demo");
    }
}
