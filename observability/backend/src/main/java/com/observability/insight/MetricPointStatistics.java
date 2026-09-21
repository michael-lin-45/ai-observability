package com.observability.insight;

import com.observability.metrics.MetricPoint;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * 受治理点的统计取值 —— 快照（{@link InsightSnapshotService}）与证据层
 * （{@link InsightEvidenceService}）**共用同一实现**。
 *
 * 抽出来的原因：两处若各写一份「取最新点 / 选统计量 / 数样本」，
 * 迟早会出现「快照说 P95=54s、证据卡说 P95=1.25s」这类自相矛盾的同页数据。
 *
 * ★ 样本数的口径（设计 39 §2.3 / I-13）：
 *   `MetricPoint.count` 是该点的样本数；点是**聚合结果**，不能把多个点的 count 相加
 *   后复用一个点的 P95。此处只做「同一最新时刻」的取值与样本统计，不跨时刻聚合。
 */
public final class MetricPointStatistics {

    private MetricPointStatistics() {
    }

    /**
     * 取最新时刻的全部点（同一时刻可能有多个切片，例如带不同 tag 的点）。
     * 不做跨时刻加权/平均 —— 那会把「点级统计量」伪装成「范围统计量」。
     */
    public static List<MetricPoint> latestPoints(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        InstantHolder latest = new InstantHolder();
        for (MetricPoint point : points) {
            if (point == null || point.timestamp() == null) {
                continue;
            }
            if (latest.value == null || point.timestamp().isAfter(latest.value)) {
                latest.value = point.timestamp();
            }
        }
        if (latest.value == null) {
            return List.of();
        }
        return points.stream()
                .filter(Objects::nonNull)
                .filter(point -> latest.value.equals(point.timestamp()))
                .toList();
    }

    /**
     * 每个**切片**（相同 tag 组合）各自的最后一个点。
     *
     * ★ 为什么需要它：{@link #select} 在多切片上取的是 **max**，
     *   而设计 §6 明确「不能把维度 max 当总量」。要让阈值判定不撒谎，
     *   必须能按切片评估、再显式说明「这是最差切片，不是总量」。
     *
     * 排序保证确定性：按 tag 序列化串升序，便于同页/跨页对账。
     */
    public static List<MetricPoint> latestPerSlice(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        Map<String, MetricPoint> bySlice = new LinkedHashMap<>();
        for (MetricPoint point : points) {
            if (point == null || point.timestamp() == null) {
                continue;
            }
            String key = new java.util.TreeMap<>(point.tags() == null ? Map.<String, String>of() : point.tags())
                    .toString();
            MetricPoint current = bySlice.get(key);
            if (current == null || point.timestamp().isAfter(current.timestamp())) {
                bySlice.put(key, point);
            }
        }
        return bySlice.values().stream()
                .sorted(java.util.Comparator.comparing(
                        point -> new java.util.TreeMap<>(point.tags()).toString()))
                .toList();
    }

    /** 按统计量取数：返回 null 表示「该统计量在这批点上没有可用数值」。 */
    public static Double select(List<MetricPoint> points, InsightEvidenceService.Statistic statistic) {
        if (points == null || points.isEmpty() || statistic == null) {
            return null;
        }
        Function<MetricPoint, Double> selector = switch (statistic) {
            case LAST_VALUE -> MetricPoint::value;
            case COUNT -> MetricPoint::count;
            case SUM -> MetricPoint::sum;
            case P50 -> MetricPoint::p50;
            case P95 -> MetricPoint::p95;
            case P99 -> MetricPoint::p99;
        };
        return points.stream()
                .map(selector)
                .filter(value -> value != null && Double.isFinite(value))
                .max(java.util.Comparator.naturalOrder())
                .orElse(null);
    }

    /**
     * 有效样本数：优先用点自带的 `count` 汇总；点不带 count 时退化为「有观测的点数」。
     * 返回 0 表示**没有样本**（不是「样本为 0 个值」）。
     */
    public static long sampleSize(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return 0L;
        }
        long counted = points.stream()
                .map(MetricPoint::count)
                .filter(Objects::nonNull)
                .filter(Double::isFinite)
                .mapToLong(Double::longValue)
                .sum();
        if (counted > 0L) {
            return counted;
        }
        return points.stream().filter(MetricPoint::hasObservation).count();
    }

    /**
     * 该批点**实际出现**的标签（设计 §5.1：允许标签 ≠ 当前有观测）。
     * 用于「维度入口显示暂无切片」，避免把「当前无点」固化成「目录不支持该维度」。
     */
    public static Map<String, String> presentTags(List<MetricPoint> points) {
        LinkedHashMap<String, String> tags = new LinkedHashMap<>();
        if (points == null) {
            return tags;
        }
        for (MetricPoint point : points) {
            if (point == null || point.tags() == null) {
                continue;
            }
            point.tags().forEach(tags::putIfAbsent);
        }
        return tags;
    }

    /** 可变持有者，避免在流里用数组占位。 */
    private static final class InstantHolder {
        private java.time.Instant value;
    }
}
