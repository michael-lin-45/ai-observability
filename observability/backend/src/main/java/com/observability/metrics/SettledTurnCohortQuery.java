package com.observability.metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * RUN-016 / AGT-002 from persisted settled-turn facts (WP-6 方案 B).
 *
 * <p>代替反向拉取各业务进程内存的 {@code GET /internal/v1/native-turn-roster}：那时平台必须同时
 * 维护 {@code BANK_NATIVE_TURN_READ_TOKEN} 与反向 {@code base-url}（未配即长期 {@code WAITING_SOURCE}），
 * 且业务进程重启即丢历史、不支持多实例、只认 {@code 5m}、一个慢请求阻塞整窗。现在双栈对话后端在轮次
 * 终态时已经通过 {@code POST /api/v1/business-events} 一次性闭合推送
 * {@code mbank_turn_outcome(admittedAt, technicalOutcome, inferenceStatus)}，本端口直接按
 * {@code admitted_at} 归桶查询平台数据库。</p>
 *
 * <ul>
 *   <li><b>RUN-016</b>：分母 = {@code inference_status IN (ENTERED, CONTEXT_LIMIT_FAILURE)}；
 *       分子 = {@code CONTEXT_LIMIT_FAILURE AND technical_outcome = FAILURE}。
 *       {@code NOT_ENTERED} 前置短路/闲聊不进推理，严格排除在分母外。</li>
 *   <li><b>AGT-002</b>：分母 = 全部已闭合受理轮次；分子 = {@code technical_outcome = SUCCESS}。</li>
 * </ul>
 *
 * <p>窗口内没有已闭合事实时返回 {@code NO_DATA}（不是 {@code WAITING_SOURCE}：来源本身就在平台库里）。</p>
 */
public final class SettledTurnCohortQuery implements MetricQueryPort {
    private static final String SOURCE = "settled-turn-push-v1";
    private static final String CONTEXT_LIMIT = "RUN-016";
    private static final String AGENT_SUCCESS = "AGT-002";
    private static final Duration DEFAULT_BUCKET = Duration.ofMinutes(5);
    private static final Set<String> INFERENCE_ENTERED = Set.of("ENTERED", "CONTEXT_LIMIT_FAILURE");
    private static final Set<String> CLOSED_OUTCOMES = Set.of("SUCCESS", "FAILURE", "CANCELLED");

    private final Source source;

    public SettledTurnCohortQuery(Source source) {
        this.source = source;
    }

    /** A persisted closed turn exactly as the bank pushed it. */
    public record ClosedTurn(String system, String producer, Instant admittedAt, String technicalOutcome,
                             String inferenceStatus, Instant settledAt) {
        public ClosedTurn {
            technicalOutcome = normalize(technicalOutcome);
            inferenceStatus = normalize(inferenceStatus);
        }

        private static String normalize(String value) {
            return value == null || value.isBlank() ? null : value.trim().toUpperCase(java.util.Locale.ROOT);
        }
    }

    public interface Source {
        List<ClosedTurn> read(List<String> systems, Instant from, Instant to);
    }

    public static boolean supports(String metricId) {
        return CONTEXT_LIMIT.equals(metricId) || AGENT_SUCCESS.equals(metricId);
    }

    /** Always available: the facts live in the platform database, not in a bank process. */
    public boolean covers(MetricQuery query) {
        return query != null && supports(query.metricId()) && query.hasResolvedSystemScope();
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        if (!covers(query) || source == null) {
            return MetricQueryResult.noData(query, SOURCE);
        }
        boolean contextLimit = CONTEXT_LIMIT.equals(query.metricId());
        String producerFilter = query.tags().get("producer_id");
        List<String> systems = query.readableSystemKeys();
        List<ClosedTurn> turns = source.read(systems, query.from(), query.to());
        Duration bucket = bucketSize(query.window());
        Map<PointKey, Counts> buckets = new LinkedHashMap<>();
        Instant latestSettle = null;
        for (ClosedTurn turn : turns) {
            if (turn == null || turn.admittedAt() == null || turn.producer() == null
                    || !CLOSED_OUTCOMES.contains(turn.technicalOutcome())) {
                continue;
            }
            if (producerFilter != null && !producerFilter.isBlank()
                    && !producerFilter.equals(turn.producer())) {
                continue;
            }
            if (turn.settledAt() != null && (latestSettle == null || turn.settledAt().isAfter(latestSettle))) {
                latestSettle = turn.settledAt();
            }
            boolean counted;
            if (contextLimit) {
                if (!INFERENCE_ENTERED.contains(turn.inferenceStatus())) {
                    // Pre-inference short circuit / chit-chat never entered the model.
                    continue;
                }
                counted = "CONTEXT_LIMIT_FAILURE".equals(turn.inferenceStatus())
                        && "FAILURE".equals(turn.technicalOutcome());
            } else {
                counted = "SUCCESS".equals(turn.technicalOutcome());
            }
            buckets.computeIfAbsent(new PointKey(turn.system(), turn.producer(), bucketEnd(query, bucket, turn.admittedAt())),
                    ignored -> new Counts()).add(counted);
        }
        if (buckets.isEmpty()) {
            return MetricQueryResult.noData(query, SOURCE);
        }
        List<MetricPoint> points = new ArrayList<>();
        var ordered = new TreeMap<PointKey, Counts>(java.util.Comparator
                .comparing(PointKey::at)
                .thenComparing(PointKey::system)
                .thenComparing(PointKey::producer));
        ordered.putAll(buckets);
        ordered.entrySet().stream()
                .forEachOrdered(entry -> points.add(entry.getValue().point(
                        entry.getKey().at(), entry.getKey().producer(), entry.getKey().system(), contextLimit)));
        Instant now = Instant.now();
        return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(), points,
                MetricDataStatus.FRESH, latestSettle,
                latestSettle == null ? 0 : Math.max(0, Duration.between(latestSettle, now).toSeconds()), SOURCE);
    }

    private static Instant bucketEnd(MetricQuery query, Duration bucket, Instant admittedAt) {
        Duration elapsed = Duration.between(query.from(), admittedAt);
        long whole = elapsed.dividedBy(bucket);
        if (!elapsed.equals(bucket.multipliedBy(whole))) {
            whole++;
        }
        if (whole < 1) {
            whole = 1;
        }
        Instant end = query.from().plus(bucket.multipliedBy(whole));
        return end.isAfter(query.to()) ? query.to() : end;
    }

    /** Governed window labels; an unknown label keeps the documented 5-minute resolution. */
    static Duration bucketSize(String window) {
        if (window == null || window.isBlank()) {
            return DEFAULT_BUCKET;
        }
        String normalized = window.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            if (normalized.endsWith("m")) {
                return Duration.ofMinutes(Long.parseLong(normalized.substring(0, normalized.length() - 1)));
            }
            if (normalized.endsWith("h")) {
                return Duration.ofHours(Long.parseLong(normalized.substring(0, normalized.length() - 1)));
            }
            if (normalized.endsWith("d")) {
                return Duration.ofDays(Long.parseLong(normalized.substring(0, normalized.length() - 1)));
            }
        } catch (NumberFormatException invalid) {
            return DEFAULT_BUCKET;
        }
        return DEFAULT_BUCKET;
    }

    private record PointKey(String system, String producer, Instant at) { }

    private static final class Counts {
        private int denominator;
        private int numerator;

        private void add(boolean counted) {
            denominator++;
            if (counted) numerator++;
        }

        private MetricPoint point(Instant at, String producer, String system, boolean contextLimit) {
            return new MetricPoint(at, denominator == 0 ? null : (double) numerator / denominator,
                    (double) denominator, (double) numerator, null, null, null,
                    Map.of("producer_id", producer), system, SOURCE);
        }
    }
}
