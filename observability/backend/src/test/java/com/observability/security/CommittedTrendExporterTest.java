package com.observability.security;

import com.observability.metrics.MetricPoint;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class CommittedTrendExporterTest {
    private MetricPoint point(String system, Map<String,String> tags, double value) {
        return new MetricPoint(Instant.EPOCH, value, null, null, null, null, null, tags, system);
    }

    @Test void explicitZeroIsVisibleAndLabelsCannotInjectSamples() {
        var lines = new HashMap<String,Double>();
        var point = point("s", Map.of("gen_ai.token.type","output","model","a\"b\\c\nd"), 0);
        CommittedTrendExporter.append(lines,"s","RUN-012",point.tags().keySet(),point);
        assertThat(lines).hasSize(1).containsValue(0.0);
        assertThat(lines.keySet().iterator().next()).contains("model=\"a\\\"b\\\\c\\nd\"", "gen_ai_token_type=\"output\"",
                "statistic=\"value\"", "system_key=\"s\"").doesNotContain("\n");
    }

    @Test void rejectsCrossSystemReservedUnknownAndCollidingLabels() {
        for (var p : java.util.List.of(point("b",Map.of(),1),
                point("s",Map.of("system_key","b"),1), point("s",Map.of("unknown","bad"),1),
                point("s",Map.of("tag.one","a","tag_one","b"),1), point("s",Map.of(),Double.NaN))) {
            assertThatThrownBy(() -> CommittedTrendExporter.append(new HashMap<>(),"s","REL-016",
                    Set.of("system_key","tag.one","tag_one"),p)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void noDoubleCountingOrFabricatedQuantile() {
        var lines = new HashMap<String,Double>();
        var p = new MetricPoint(Instant.EPOCH,2500.0/3,3.0,2500.0,null,null,null,Map.of(),"s");
        CommittedTrendExporter.append(lines,"s","RUN-005",Set.of(),p);
        assertThat(lines).hasSize(3).containsValues(2500.0/3,3.0,2500.0);
        assertThatThrownBy(() -> CommittedTrendExporter.append(lines,"s","RUN-005",Set.of(),p))
                .isInstanceOf(IllegalStateException.class);
    }
}
