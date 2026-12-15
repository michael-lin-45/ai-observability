package com.observability.insight;

import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQueryResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Display-only observations from the metrics already fetched for this exact snapshot. */
final class InsightObservations {
    private InsightObservations() {}

    static Map<String, Object> from(Map<String, MetricQueryResult> results,
                                    InsightWindow window, List<String> systems) {
        Map<String, Object> token = new LinkedHashMap<>(totals(results, window, systems, List.of("RUN-011", "RUN-012", "RUN-014")));
        token.put("trend", tokenTrend(results, window, systems));
        token.put("byIntent", tokenByIntent(results, window, systems));
        Map<String, Object> satisfaction = new LinkedHashMap<>(
                totals(results, window, systems, List.of("QLT-021", "QLT-022", "BUS-001")));
        addAnswerCoverage(satisfaction, results.get("QLT-023"), window, systems);
        addLikeShare(satisfaction, results.get("QLT-031"), window, systems);
        return Map.of(
                "token", token,
                "satisfaction", satisfaction,
                "accuracy", accuracy(satisfaction, results, window, systems),
                "perf", Map.of("latency", latestBySeries(results, window, systems, List.of("RUN-004"))),
                "external", Map.of(
                        "rag", latestBySeries(results, window, systems, List.of("RUN-006", "RUN-007", "RUN-008", "QLT-011")),
                        "trend", series(results, window, systems, List.of("RUN-006", "RUN-007", "RUN-008", "QLT-011"))));
    }

    private static Map<String, Object> accuracy(Map<String, Object> feedback,
            Map<String, MetricQueryResult> results, InsightWindow window, List<String> systems) {
        Map<String, Object> observations = new LinkedHashMap<>(feedback);
        observations.remove("BUS-001");
        observations.put("trend", series(results, window, systems, List.of("QLT-011", "QLT-023")));
        return observations;
    }

    private static List<Series> tokenTrend(Map<String, MetricQueryResult> results, InsightWindow window, List<String> systems) {
        Map<SeriesKey, Map<String, Double>> groups = new LinkedHashMap<>();
        Map<SeriesKey, Map<String, Double>> totalGroups = new LinkedHashMap<>();
        for (String id : List.of("RUN-011", "RUN-012")) {
            MetricQueryResult result = results.get(id);
            if (result == null) continue;
            for (MetricPoint point : result.points()) {
                String system = systemOf(point, systems);
                if (system == null || !systems.contains(system) || !inWindow(point, window) || !safeCount(point.value())) continue;
                String model = label(point, "model", "gen_ai.request.model", "gen_ai.response.model",
                        "gen_ai_request_model", "gen_ai_response_model");
                SeriesKey key = new SeriesKey(id, system, model, Map.of());
                groups.computeIfAbsent(key, ignored -> new TreeMap<>()).merge(point.timestamp().toString(), point.value(), Double::sum);
                SeriesKey totalKey = new SeriesKey("RUN-014", system, model, Map.of());
                totalGroups.computeIfAbsent(totalKey, ignored -> new TreeMap<>()).merge(point.timestamp().toString(), point.value(), Double::sum);
            }
        }
        Map<SeriesKey, Map<String, Double>> all = new LinkedHashMap<>();
        all.putAll(totalGroups);
        all.putAll(groups);
        // 过滤同一 (metricId, system) 下「无 model 标签且整条序列全为 0」的噪声线，避免多出莫名其妙的 0 值图例。
        all.entrySet().removeIf(entry -> {
            SeriesKey k = entry.getKey();
            if (k.model() != null) return false;
            boolean allZero = entry.getValue().values().stream().allMatch(v -> v == 0.0);
            if (!allZero) return false;
            return all.keySet().stream().anyMatch(other ->
                    other.metricId().equals(k.metricId()) && other.system().equals(k.system()) && other.model() != null);
        });
        return toSeries(all);
    }

    private static List<UsageSlice> tokenByIntent(Map<String, MetricQueryResult> results, InsightWindow window, List<String> systems) {
        Map<List<String>, Map<String, Double>> groups = new LinkedHashMap<>();
        for (String id : List.of("RUN-011", "RUN-012")) {
            MetricQueryResult result = results.get(id);
            if (result == null) continue;
            for (MetricPoint point : result.points()) {
                String system = systemOf(point, systems);
                String intent = label(point, "intent", "intent_id", "business.intent", "ai.intent");
                String model = label(point, "model", "gen_ai.request.model", "gen_ai.response.model",
                        "gen_ai_request_model", "gen_ai_response_model");
                if (system == null || !systems.contains(system) || !inWindow(point, window) || !safeCount(point.value())
                        || intent == null || model == null) continue;
                groups.computeIfAbsent(List.of(system, intent, model), ignored -> new LinkedHashMap<>())
                        .merge(id, point.value(), Double::sum);
            }
        }
        return groups.entrySet().stream().map(entry -> new UsageSlice(entry.getKey().get(0), entry.getKey().get(1),
                entry.getKey().get(2), entry.getValue().get("RUN-011"), entry.getValue().get("RUN-012"))).toList();
    }

    private static List<Series> series(Map<String, MetricQueryResult> results, InsightWindow window,
            List<String> systems, List<String> ids) {
        Map<SeriesKey, Map<String, Double>> groups = new LinkedHashMap<>();
        for (String id : ids) {
            MetricQueryResult result = results.get(id);
            if (result == null) continue;
            for (MetricPoint point : result.points()) {
                String system = systemOf(point, systems);
                Double value = id.startsWith("RUN-") ? point.p95() : point.value();
                if (system == null || !systems.contains(system) || !inWindow(point, window) || value == null
                        || !Double.isFinite(value)) continue;
                SeriesKey key = new SeriesKey(id, system, null, point.tags());
                groups.computeIfAbsent(key, ignored -> new TreeMap<>()).put(point.timestamp().toString(), value);
            }
        }
        return toSeries(groups);
    }

    private static List<Series> toSeries(Map<SeriesKey, Map<String, Double>> input) {
        return input.entrySet().stream().map(entry -> new Series(entry.getKey().metricId(), entry.getKey().system(),
                entry.getKey().model(), entry.getKey().scope(), entry.getValue().entrySet().stream()
                .map(point -> new Sample(point.getKey(), point.getValue())).toList())).toList();
    }

    private static String label(MetricPoint point, String... keys) {
        for (String key : keys) {
            String value = point.tags().get(key);
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    record UsageSlice(String system, String intent, String model, Double inputTokens, Double outputTokens) {}
    record Sample(String at, double value) {}
    record Series(String metricId, String system, String model, Map<String, String> scope, List<Sample> points) {}
    private record SeriesKey(String metricId, String system, String model, Map<String, String> scope) {}

    private static List<Map<String, Object>> latestBySeries(Map<String, MetricQueryResult> results,
            InsightWindow window, List<String> systems, List<String> ids) {
        List<Map<String, Object>> latency = new ArrayList<>();
        for (String id : ids) {
            MetricQueryResult result = results.get(id);
            if (result == null) continue;
            Map<List<Object>, MetricPoint> latest = new LinkedHashMap<>();
            for (MetricPoint point : result.points()) {
                String system = systemOf(point, systems);
                if (!inWindow(point, window) || system == null || !systems.contains(system)
                        || (point.p50() == null && point.p95() == null && point.p99() == null && point.value() == null)) continue;
                latest.merge(List.of(system, point.tags()), point,
                        (left, right) -> left.timestamp().isAfter(right.timestamp()) ? left : right);
            }
            latest.forEach((key, point) -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("metricId", id);
                row.put("system", key.get(0));
                row.put("scope", point.tags());
                row.put("at", point.timestamp().toString());
                row.put("historical", isStale(result, systemOf(point, systems)));
                row.put("p50", point.p50());
                row.put("p95", point.p95());
                row.put("p99", point.p99());
                row.put("value", point.value());
                row.put("count", point.count());
                latency.add(row);
            });
        }
        return latency;
    }

    private static Map<String, Count> totals(Map<String, MetricQueryResult> results, InsightWindow window,
                                               List<String> systems, List<String> ids) {
        Map<String, Count> totals = new LinkedHashMap<>();
        for (String id : ids) {
            MetricQueryResult result = results.get(id);
            if (result == null) continue;
            Map<String, Double> bySystem = new LinkedHashMap<>();
            for (MetricPoint point : result.points()) {
                String system = systemOf(point, systems);
                if (inWindow(point, window) && system != null && systems.contains(system) && safeCount(point.value())) {
                    bySystem.merge(system, point.value(), Double::sum);
                }
            }
            double total = bySystem.values().stream().mapToDouble(Double::doubleValue).sum();
            if (!bySystem.isEmpty() && safeCount(total)) {
                totals.put(id, new Count(total, bySystem.keySet().stream().sorted().toList()));
            }
        }
        return totals;
    }

    private static void addAnswerCoverage(Map<String, Object> output, MetricQueryResult result,
                                          InsightWindow window, List<String> systems) {
        if (result == null) return;
        double eligible = 0;
        double rated = 0;
        List<String> observed = new ArrayList<>();
        for (MetricPoint point : result.points()) {
            String system = systemOf(point, systems);
            if (!point.timestamp().equals(window.to()) || system == null || !systems.contains(system)
                    || point.value() == null || !Double.isFinite(point.value())
                    || point.value() < 0 || point.value() > 1) continue;
            Double count = point.count();
            if (!safeCount(count) || count == 0 || observed.contains(system)) continue;
            eligible += count;
            rated += Math.round(point.value() * count);
            observed.add(system);
        }
        if (eligible > 0) output.put("QLT-023", Map.of("value", rated / eligible,
                "rated", (long) rated, "eligible", (long) eligible, "systems", observed.stream().sorted().toList()));
    }

    /**
     * QLT-031 是「最终点赞数 / 最终赞踩总数」的比值；多系统合并必须按投票数加权，
     * 不能把各系统的比率直接相加或平均。零点赞但确有投票时 value=0 仍是合法观测。
     */
    private static void addLikeShare(Map<String, Object> output, MetricQueryResult result,
                                     InsightWindow window, List<String> systems) {
        if (result == null) return;
        double votes = 0;
        double likes = 0;
        List<String> observed = new ArrayList<>();
        for (MetricPoint point : result.points()) {
            String system = systemOf(point, systems);
            if (!point.timestamp().equals(window.to()) || system == null || !systems.contains(system)
                    || observed.contains(system) || point.value() == null || !Double.isFinite(point.value())
                    || point.value() < 0 || point.value() > 1) continue;
            Double count = point.count();
            Double sum = point.sum();
            if (count == null || !Double.isFinite(count) || count <= 0
                    || sum == null || !Double.isFinite(sum)) continue;
            votes += count;
            likes += sum;
            observed.add(system);
        }
        if (votes > 0) output.put("QLT-031", Map.of("value", likes / votes,
                "systems", observed.stream().sorted().toList()));
    }

    private static String systemOf(MetricPoint point, List<String> systems) {
        if (point.systemKey() != null) return point.systemKey();
        String tagged = point.tags().get("system_key");
        return tagged == null && systems.size() == 1 ? systems.get(0) : tagged;
    }

    private static boolean isStale(MetricQueryResult result, String system) {
        return result.sourceStates().getOrDefault(system, result.status()) == MetricDataStatus.STALE;
    }

    private static boolean inWindow(MetricPoint point, InsightWindow window) {
        return point.timestamp().isAfter(window.from()) && !point.timestamp().isAfter(window.to());
    }

    record Count(double value, List<String> systems) {}

    private static boolean safeCount(Double value) {
        return value != null && value >= 0 && value <= 9007199254740991d && value == Math.rint(value);
    }
}
