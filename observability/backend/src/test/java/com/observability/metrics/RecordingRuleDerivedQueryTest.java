package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RecordingRuleDerivedQueryTest {

    private static final Instant AT = Instant.parse("2026-09-13T08:00:00Z");
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final RecordingRuleDerivedQuery query = new RecordingRuleDerivedQuery(
            catalog, new DerivedMetricEvaluator());

    @Test
    void agt002UsesCompletedCountOverStartedRuns() {
        MetricQuery target = target("AGT-002");
        MetricQueryResult result = query.evaluate(target, source -> {
            if ("RUN-002".equals(source.metricId()) && "completed".equals(source.tags().get("result"))) {
                return fresh(source, 120.0, 8.0);
            }
            if ("AGT-001".equals(source.metricId())) {
                return fresh(source, 10.0, 10.0);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.8);
        assertThat(result.source()).startsWith("sql-derived:");
    }

    @Test
    void agt002PreservesEachSourceBucketForRangeCharts() {
        Instant earlier = AT.minusSeconds(300);
        MetricQueryResult result = query.evaluate(target("AGT-002"), source -> {
            if ("RUN-002".equals(source.metricId()) && "completed".equals(source.tags().get("result"))) {
                return fresh(source, List.of(
                        point(earlier, 80.0, 4.0),
                        point(AT, 120.0, 8.0)));
            }
            if ("AGT-001".equals(source.metricId())) {
                return fresh(source, List.of(
                        point(earlier, 5.0, 5.0),
                        point(AT, 10.0, 10.0)));
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(MetricPoint::value)
                .containsExactly(0.8, 0.8);
    }

    @Test
    void agt002IsUnknownWhenRunTerminalSourceIsEntirelyMissing() {
        MetricQuery target = target("AGT-002");
        MetricQueryResult result = query.evaluate(target, source -> {
            if ("AGT-001".equals(source.metricId())) {
                return fresh(source, 5.0, 5.0);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void agt002RejectsACompletedToStartedRatioAboveOne() {
        MetricQueryResult result = query.evaluate(target("AGT-002"), source -> {
            if ("AGT-001".equals(source.metricId())) {
                return fresh(source, 3.0, 3.0);
            }
            if ("RUN-002".equals(source.metricId())
                    && "completed".equals(source.tags().get("result"))) {
                return fresh(source, 5.0, 5.0);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void rel005IsUnknownWhenRequestTerminalSourceIsEntirelyMissing() {
        MetricQueryResult result = query.evaluate(target("REL-005"), source -> {
            if ("REL-016".equals(source.metricId())) {
                return fresh(source, 155.0, 155.0);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void rel001BuildsFiveMinutePeakTpsFromOneMinuteRequestBuckets() {
        Instant earlier = AT.minusSeconds(300);
        MetricQueryResult result = query.evaluate(target("REL-001"), source -> {
            if ("REL-016".equals(source.metricId())) {
                assertThat(source.window()).isEqualTo("1m");
                return fresh(source, List.of(
                        point(earlier, 120.0, null),
                        point(AT, 30.0, null)));
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(MetricPoint::value)
                .containsExactly(2.0, 0.5);
    }

    @Test
    void rel001DoesNotFillAnEmptyBucketFromItsLeftBoundary() {
        MetricQuery target = catalog.governQuery("REL-001", null, AT, AT, "5m", Map.of());
        MetricQueryResult result = query.evaluate(target, source ->
                fresh(source, List.of(point(AT.minusSeconds(300), 120.0, null))));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void externalHistogramSecondsBecomeMillisecondsOnceAndRel005StaysARatio() throws Exception {
        assertThat(RecordingRuleDerivedQuery.externalHistogramCatalogId(
                "gen_ai.client.operation.duration")).isEqualTo("RUN-005");
        assertThat(RecordingRuleDerivedQuery.externalHistogramCatalogId(
                "gen_ai_client_operation_time_to_first_chunk_seconds")).isEqualTo("RUN-004");
        assertThat(RecordingRuleDerivedQuery.externalHistogramCatalogId(
                "jiuwenclaw.request.duration")).isNull();
        assertThat(RecordingRuleDerivedQuery.externalHistogramCatalogId(
                "jiuwenclaw.request.error.count")).isNull();

        double millis = RecordingRuleDerivedQuery.toCatalogMillis(1.2, "s");
        assertThat(millis).isEqualTo(1200.0);
        assertThat(millis).isNotEqualTo(1.2);
        assertThat(millis).isNotEqualTo(1_200_000.0);
        assertThat(RecordingRuleDerivedQuery.toCatalogMillis(1200.0, "ms")).isEqualTo(1200.0);

        String rules = java.nio.file.Files.readString(java.nio.file.Path.of(
                "../prometheus/recording-rules.yml"));
        assertThat(rules).contains("gen_ai_client_operation_duration_seconds_sum");
        assertThat(rules).contains("gen_ai_client_operation_duration_seconds_count");
        assertThat(rules).contains("gen_ai_client_operation_duration_seconds_bucket");
        assertThat(rules).contains("workbuddy_gen_ai_client_operation_time_to_first_chunk_milliseconds_bucket");
        assertThat(rules).contains(") * 1000");
        int rel005 = rules.indexOf("metric_id: REL-005");
        assertThat(rel005).isGreaterThan(0);
        String rel005Rule = rules.substring(rules.lastIndexOf("- record:", rel005), rel005).replace("\r\n", "\n");
        assertThat(rel005Rule).contains(
                "metric_id=\"RUN-002\",window=\"5m\",statistic=\"count\",result=\"error\"",
                "\n            /\n",
                "metric_id=\"REL-016\",window=\"5m\",statistic=\"value\"");
    }

    @Test
    void rel018UsesLlmLifecycleSignalsAndEmitsZeroForSuccessfulBuckets() {
        Instant earlier = AT.minusSeconds(300);
        MetricQueryResult result = query.evaluate(target("REL-018"), source -> {
            if (RecordingRuleDerivedQuery.RAW_LLM_CALL_STARTED.equals(source.metricId())) {
                return fresh(source, List.of(
                        point(earlier, 2.0, null),
                        point(AT, 3.0, null)));
            }
            if (RecordingRuleDerivedQuery.RAW_LLM_CALL_FAILED.equals(source.metricId())) {
                return fresh(source, List.of(
                        point(earlier, 1.0, null),
                        point(AT, 0.0, null)));
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(MetricPoint::value)
                .containsExactly(0.5, 0.0);
    }

    @Test
    void run024StaysEmptyWhenOnlyOneTokenSideExists() {
        MetricQueryResult result = query.evaluate(target("RUN-024"), source -> {
            if ("RUN-011".equals(source.metricId())) {
                return fresh(source, 40.0, null);
            }
            if ("REL-016".equals(source.metricId())) {
                return fresh(source, 10.0, 10.0);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void run024DividesPeriodTokensByAcceptedTurns() {
        MetricQueryResult result = query.evaluate(target("RUN-024"), source -> {
            if ("RUN-014".equals(source.metricId())) {
                return fresh(source, 150.0, null);
            }
            if ("REL-016".equals(source.metricId())) {
                return fresh(source, 10.0, 10.0);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(15.0);
    }

    @Test
    void run024PreservesEachSourceBucketForRangeCharts() {
        Instant earlier = AT.minusSeconds(300);
        MetricQueryResult result = query.evaluate(target("RUN-024"), source -> {
            if ("RUN-014".equals(source.metricId())) {
                return fresh(source, List.of(
                        point(earlier, 100.0, null),
                        point(AT, 200.0, null)));
            }
            if ("REL-016".equals(source.metricId())) {
                return fresh(source, List.of(
                        point(earlier, 10.0, 10.0),
                        point(AT, 20.0, 20.0)));
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(MetricPoint::value)
                .containsExactly(10.0, 10.0);
    }

    @Test
    void run014RequiresBothTokenSides() {
        MetricQueryResult missing = query.evaluate(target("RUN-014"), source -> {
            if ("RUN-011".equals(source.metricId())) {
                return fresh(source, 40.0, null);
            }
            return MetricQueryResult.noData(source, "sql");
        });
        MetricQueryResult both = query.evaluate(target("RUN-014"), source -> {
            if ("RUN-011".equals(source.metricId())) {
                return fresh(source, 40.0, null);
            }
            if ("RUN-012".equals(source.metricId())) {
                return fresh(source, 10.0, null);
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(missing.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(both.points()).singleElement().extracting(MetricPoint::value).isEqualTo(50.0);
    }

    @Test
    void agt002UsesLastPositiveDenominatorWhenLatestBucketIsZero() {
        Instant earlier = AT.minusSeconds(300);
        MetricQueryResult result = query.evaluate(target("AGT-002"), source -> {
            if ("AGT-001".equals(source.metricId())) {
                return new MetricQueryResult(
                        source.metricId(), source.canonicalName(), source.window(),
                        List.of(
                                new MetricPoint(earlier, 10.0, 10.0, null, null, null, null, Map.of()),
                                new MetricPoint(AT, 0.0, 0.0, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH, AT, 0, "sql");
            }
            if ("RUN-002".equals(source.metricId()) && "completed".equals(source.tags().get("result"))) {
                return new MetricQueryResult(
                        source.metricId(), source.canonicalName(), source.window(),
                        List.of(new MetricPoint(earlier, 120.0, 8.0, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH, earlier, 0, "sql");
            }
            return MetricQueryResult.noData(source, "sql");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.8);
    }

    @Test
    void knownOtherTerminalOutcomesPermitARealZero() {
        for (String id : List.of("AGT-002", "REL-005")) {
            String denominator = id.equals("AGT-002") ? "AGT-001" : "REL-016";
            String other = id.equals("AGT-002") ? "error" : "completed";
            MetricQueryResult result = query.evaluate(target(id), source -> {
                if (source.metricId().equals(denominator)) return fresh(source, 4, 4.0);
                if (source.metricId().equals("RUN-002") && other.equals(source.tags().get("result")))
                    return fresh(source, 100, 4.0);
                return MetricQueryResult.noData(source, "sql");
            });
            assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
        }
    }

    @Test
    void cancelledTerminalCountCanWitnessZeroButNotCancellationOfOtherRequests() {
        MetricQueryResult result = query.evaluate(target("AGT-002"), source -> {
            if (source.metricId().equals("AGT-001")) return fresh(source, 4, 4.0);
            if (source.metricId().equals("RUN-002") && "cancelled".equals(source.tags().get("result")))
                return fresh(source, 100, 1.0);
            return MetricQueryResult.noData(source, "sql");
        });
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isZero();
            assertThat(point.count()).isEqualTo(4.0); // still the started denominator, not one cancelled run
        });
    }

    @Test
    void terminalWitnessMustHaveAPositiveCountAtTheExactBucket() {
        for (String mode : List.of("shifted", "zero-count", "value-only", "waiting-source")) {
            MetricQueryResult result = query.evaluate(target("REL-005"), source -> {
                if (source.metricId().equals("REL-016")) return fresh(source, 4, 4.0);
                if (source.metricId().equals("RUN-002") && "completed".equals(source.tags().get("result"))) {
                    if (mode.equals("waiting-source")) return MetricQueryResult.waitingExternal(source, "fixture");
                    return fresh(source, List.of(point(mode.equals("shifted") ? AT.minusSeconds(300) : AT,
                            100, mode.equals("value-only") ? null : mode.equals("zero-count") ? 0.0 : 4.0)));
                }
                return MetricQueryResult.noData(source, "sql");
            });
            assertThat(result.status()).as(mode).isEqualTo(MetricDataStatus.NO_DATA);
            assertThat(result.points()).as(mode).isEmpty();
        }
    }

    @Test
    void rangeDoesNotFillAnotherBucketFromOneObservedTerminal() {
        Instant earlier = AT.minusSeconds(300);
        MetricQueryResult result = query.evaluate(target("REL-005"), source -> {
            if (source.metricId().equals("REL-016")) return fresh(source, List.of(point(earlier, 4, 4.0), point(AT, 4, 4.0)));
            if (source.metricId().equals("RUN-002") && "completed".equals(source.tags().get("result")))
                return fresh(source, List.of(point(earlier, 100, 4.0)));
            return MetricQueryResult.noData(source, "sql");
        });
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.timestamp()).isEqualTo(earlier);assertThat(point.value()).isZero();
        });
    }

    @Test
    void zeroUsesTheWitnessFreshnessAndPreservesSystemGrant() {
        MetricQuery scoped = target("REL-005").withSystemKey("owned").withGrantedSystemKeys(List.of("owned"));
        MetricQueryResult result = query.evaluate(scoped, source -> {
            assertThat(source.systemKey()).isEqualTo("owned");
            assertThat(source.readableSystemKeys()).containsExactly("owned");
            if (source.metricId().equals("REL-016")) return fresh(source, 4, 4.0);
            if (source.metricId().equals("RUN-002") && "completed".equals(source.tags().get("result")))
                return new MetricQueryResult(source.metricId(), source.canonicalName(), source.window(),
                        List.of(point(AT, 100, 4.0)), MetricDataStatus.STALE, AT.minusSeconds(90), 90, "sql");
            return MetricQueryResult.noData(source, "sql");
        });
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.freshnessSeconds()).isEqualTo(90);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
    }

    @Test
    void partialSdkQueryTimersCannotAuthorizeEitherWholeRootOrAllInputRatios() {
        for (String metric : List.of("AGT-002", "REL-005"))
            for (String outcome : List.of("completed", "error"))
                for (double requestCount : List.of(1d, 2d)) {
                    MetricQuery target = target(metric).withSystemKey("mobile-bank-jiuwen-java").withGrantedSystemKeys(List.of("mobile-bank-jiuwen-java"));
                    MetricQueryResult result = query.evaluate(target, source -> {
                        assertThat(source.systemKey()).isEqualTo("mobile-bank-jiuwen-java");
                        if (source.metricId().equals("RUN-002")) {
                            if (!source.tags().isEmpty() && !outcome.equals(source.tags().get("result")))
                                return MetricQueryResult.noData(source, "sql");
                            return fresh(source, List.of(new MetricPoint(AT, 50d, 1d, null,
                                    null, null, null, Map.of("endpoint", "/query", "result", outcome, "agent_id", "root"))));
                        }
                        return fresh(source, requestCount, requestCount);
                    });
                    assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
                    assertThat(result.source()).isEqualTo("sql-derived-sdk-query-turn-coverage-unverified");
                }
    }

    @Test
    void queryTurnRefusalDoesNotChangeOtherSystemsOrNonQuerySources() {
        for (String system : List.of("owned", "mobile-bank-jiuwen-java")) {
            String endpoint = system.equals("owned") ? "/query" : "/api/workflow";
            MetricQueryResult result = query.evaluate(target("REL-005").withSystemKey(system).withGrantedSystemKeys(List.of(system)), source -> {
                if (source.metricId().equals("REL-016")) return fresh(source, 2, 2d);
                if (source.metricId().equals("RUN-002") && (source.tags().isEmpty()
                        || "error".equals(source.tags().get("result"))))
                    return fresh(source, List.of(new MetricPoint(AT, 50d, 1d, null,
                            null, null, null, Map.of("endpoint", endpoint, "result", "error"))));
                return MetricQueryResult.noData(source, "sql");
            });
            assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.5);
        }
    }

    private MetricQuery target(String metricId) {
        return catalog.governQuery(
                metricId, null, AT.minusSeconds(300), AT, "5m", Map.of());
    }

    private static MetricQueryResult fresh(MetricQuery query, double value, Double count) {
        return fresh(query, List.of(point(AT, value, count)));
    }

    private static MetricQueryResult fresh(MetricQuery query, List<MetricPoint> points) {
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                points,
                MetricDataStatus.FRESH, AT, 0, "sql");
    }

    private static MetricPoint point(Instant timestamp, double value, Double count) {
        return new MetricPoint(timestamp, value, count, null, null, null, null, Map.of());
    }
}
