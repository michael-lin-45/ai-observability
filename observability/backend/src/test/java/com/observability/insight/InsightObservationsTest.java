package com.observability.insight;

import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQueryResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InsightObservationsTest {
    private static final Instant START = Instant.parse("2026-12-02T00:00:00Z");
    private static final InsightWindow WINDOW = InsightWindow.of("30m", START.plusSeconds(1800));

    @Test
    void addsObservedNonOverlappingBucketsAndKeepsMissingSystemsOutOfCounts() {
        var rows = InsightObservations.from(Map.of(
                "RUN-011", result("RUN-011", point(0, 75, "spring"), point(300, 100, "spring"),
                        point(600, 0, "spring"), point(900, 35, "jiuwen"), point(1200, 50, "outside")),
                "QLT-021", result("QLT-021", point(300, 2, "spring"), point(600, 0, "spring")),
                "QLT-022", result("QLT-022", point(300, 0, "spring")),
                "BUS-001", result("BUS-001", point(300, 3, "jiuwen"))
        ), WINDOW, List.of("spring", "jiuwen"));

        assertThat(((Map<?, ?>) rows.get("token")).get("RUN-011"))
                .isEqualTo(new InsightObservations.Count(135, List.of("jiuwen", "spring")));
        assertThat(((Map<?, ?>) rows.get("token")).get("trend").toString()).contains("value=100.0", "value=35.0");
        assertThat(rows.get("satisfaction")).isEqualTo(Map.of(
                "QLT-021", new InsightObservations.Count(2, List.of("spring")),
                "QLT-022", new InsightObservations.Count(0, List.of("spring")),
                "BUS-001", new InsightObservations.Count(3, List.of("jiuwen"))));
    }

    @Test
    void combinesCoverageUsingClosingCountsAsWeightsAndKeepsLatencyPercentilesPerSeries() {
        var rows = InsightObservations.from(Map.of(
                "QLT-023", result("QLT-023", coverage("spring", 1d, 10d), coverage("jiuwen", 0d, 90d)),
                "RUN-004", result("RUN-004",
                        percentileAt(600, "jiuwen", 800d), percentileAt(900, "jiuwen", 900d),
                        percentileAt(900, "outside", 1000d)),
                "RUN-007", result("RUN-007", percentileAt(1200, "spring", 12d))
        ), WINDOW, List.of("spring", "jiuwen"));

        assertThat(rows.get("satisfaction")).isEqualTo(Map.of("QLT-023", Map.of(
                "value", 0.1d, "rated", 10L, "eligible", 100L, "systems", List.of("jiuwen", "spring"))));
        assertThat(rows.get("perf").toString()).contains("p95=900.0").doesNotContain("p95=800.0", "outside");
        assertThat(rows.get("external").toString()).contains("RUN-007", "p95=12.0");
    }

    @Test
    void combinesLikeShareFromClosingVotesAndKeepsZeroLikesAsObserved() {
        var rows = InsightObservations.from(Map.of(
                "QLT-031", result("QLT-031",
                        likeShare("spring", 0.75d, 4d, 3d),
                        likeShare("jiuwen", 0d, 4d, 0d),
                        likeShare("outside", 1d, 9d, 9d))
        ), WINDOW, List.of("spring", "jiuwen"));

        assertThat(rows.get("satisfaction")).isEqualTo(Map.of("QLT-031", Map.of(
                "value", 0.375d, "systems", List.of("jiuwen", "spring"))));
    }

    private static MetricQueryResult result(String id, MetricPoint... points) {
        return new MetricQueryResult(id, id, "5m", List.of(points), MetricDataStatus.FRESH,
                WINDOW.to(), 0, "test");
    }

    private static MetricPoint point(int seconds, double value, String system) {
        return new MetricPoint(START.plusSeconds(seconds), value, null, null, null, null, null, Map.of(), system);
    }

    private static MetricPoint coverage(String system, double ratio, double count) {
        return new MetricPoint(WINDOW.to(), ratio, count, null, null, null, null, Map.of(), system);
    }

    private static MetricPoint likeShare(String system, double ratio, double votes, double likes) {
        return new MetricPoint(WINDOW.to(), ratio, votes, likes, null, null, null, Map.of(), system);
    }

    private static MetricPoint percentileAt(int seconds, String system, double p95) {
        return new MetricPoint(START.plusSeconds(seconds), null, 4d, null, null, p95, null,
                Map.of("model", "qwen"), system);
    }
}
