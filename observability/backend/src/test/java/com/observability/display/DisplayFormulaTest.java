package com.observability.display;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class DisplayFormulaTest {

    @Test
    void directMetricIdUsesValue() {
        DisplayFormula.Result result = DisplayFormula.evaluate(
                "USG-001",
                Map.of("USG-001", DisplayFormula.Sample.value(128.0)),
                3600);
        assertThat(result.value()).isCloseTo(128.0, within(1e-9));
        assertThat(result.metricIds()).containsExactly("USG-001");
    }

    @Test
    void sumAndWindowSeconds() {
        DisplayFormula.Result result = DisplayFormula.evaluate(
                "RUN-011 + RUN-012",
                Map.of(
                        "RUN-011", DisplayFormula.Sample.value(10.0),
                        "RUN-012", DisplayFormula.Sample.value(5.0)),
                10);
        assertThat(result.value()).isCloseTo(15.0, within(1e-9));

        DisplayFormula.Result qps = DisplayFormula.evaluate(
                "REL-016 / WINDOW_SECONDS",
                Map.of("REL-016", DisplayFormula.Sample.value(21600.0)),
                21600);
        assertThat(qps.value()).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void percentileFunctionReadsP95() {
        DisplayFormula.Result result = DisplayFormula.evaluate(
                "P95(RUN-003)",
                Map.of("RUN-003", DisplayFormula.Sample.percentiles(100, 200, 400)),
                60);
        assertThat(result.value()).isCloseTo(200.0, within(1e-9));
    }

    @Test
    void cockpitAliasIsCollectedAsMetricId() {
        Set<String> ids = DisplayFormula.metricIds("COCKPIT.BUSINESS_COMPLETION");
        assertThat(ids).containsExactly("COCKPIT.BUSINESS_COMPLETION");
    }

    @Test
    void unknownIdentifierRejected() {
        assertThatThrownBy(() -> DisplayFormula.metricIds("DROP TABLE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DisplayFormula.evaluate(
                "USG-999", Map.of(), 60))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownFunctionCannotPassSaveTimeValidation() {
        assertThatThrownBy(() -> DisplayFormula.metricIds("UNKNOWN(RUN-003)"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("function");
    }
}
