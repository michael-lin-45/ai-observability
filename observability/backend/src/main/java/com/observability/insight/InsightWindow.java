package com.observability.insight;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 快照统一时间窗（双模式：实时诊断 5m + 周期复盘 1h/1d）。
 *
 * <ul>
 *   <li>实时诊断：`30m / 1h / 6h / 24h`，步长 `5m`，严格执行新鲜度 SLA；</li>
 *   <li>周期复盘：`7d`（步长 `1h`，168 点）、`30d`（步长 `1d`，30 点）、`90d`（步长 `1d`，90 点），
 *       走持久化指标分桶聚合，不复用 5 分钟密点。</li>
 * </ul>
 */
public record InsightWindow(String range, Instant from, Instant to, String step) {

    /** 实时诊断受治理查询步长。 */
    public static final String STEP = "5m";
    public static final String STEP_1H = "1h";
    public static final String STEP_1D = "1d";

    public static final String MODE_REALTIME = "realtime";
    public static final String MODE_REVIEW = "review";

    public static final String RANGE_30M = "30m";
    public static final String RANGE_1H = "1h";
    public static final String RANGE_6H = "6h";
    public static final String RANGE_24H = "24h";
    public static final String RANGE_7D = "7d";
    public static final String RANGE_30D = "30d";
    public static final String RANGE_90D = "90d";

    /** 受支持范围与时长（顺序即顶栏顺序）。 */
    private static final Map<String, Duration> RANGES = buildRanges();
    private static final Map<String, String> STEP_BY_RANGE = buildStepByRange();

    private static Map<String, Duration> buildRanges() {
        LinkedHashMap<String, Duration> map = new LinkedHashMap<>();
        map.put(RANGE_30M, Duration.ofMinutes(30));
        map.put(RANGE_1H, Duration.ofHours(1));
        map.put(RANGE_6H, Duration.ofHours(6));
        map.put(RANGE_24H, Duration.ofHours(24));
        map.put(RANGE_7D, Duration.ofDays(7));
        map.put(RANGE_30D, Duration.ofDays(30));
        map.put(RANGE_90D, Duration.ofDays(90));
        // ★ 不能用 Map.copyOf：它不保证迭代顺序，会把顶栏顺序打乱
        return java.util.Collections.unmodifiableMap(map);
    }

    private static Map<String, String> buildStepByRange() {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        map.put(RANGE_30M, STEP);
        map.put(RANGE_1H, STEP);
        map.put(RANGE_6H, STEP);
        map.put(RANGE_24H, STEP);
        map.put(RANGE_7D, STEP_1H);
        map.put(RANGE_30D, STEP_1D);
        map.put(RANGE_90D, STEP_1D);
        return java.util.Collections.unmodifiableMap(map);
    }

    public InsightWindow {
        if (range == null || range.isBlank()) {
            throw new IllegalArgumentException("洞察时间窗不能为空");
        }
        if (!RANGES.containsKey(range)) {
            throw new IllegalArgumentException(unsupportedMessage(range));
        }
        if (from == null || to == null || from.isAfter(to)) {
            throw new IllegalArgumentException("洞察时间窗起点不得晚于终点");
        }
        String expectedStep = STEP_BY_RANGE.get(range);
        if (!expectedStep.equals(step)) {
            throw new IllegalArgumentException("洞察时间窗 " + range + " 的查询步长只支持 " + expectedStep + "，收到：" + step);
        }
    }

    public static Set<String> supportedRanges() {
        return RANGES.keySet();
    }

    public static Map<String, String> stepByRange() {
        return STEP_BY_RANGE;
    }

    public static String stepForRange(String range) {
        String resolved = range == null ? null : STEP_BY_RANGE.get(range);
        if (resolved == null) {
            throw new IllegalArgumentException(unsupportedMessage(range));
        }
        return resolved;
    }

    public static Duration rangeDuration(String range) {
        Duration duration = RANGES.get(range);
        if (duration == null) {
            throw new IllegalArgumentException(unsupportedMessage(range));
        }
        return duration;
    }

    private static String unsupportedMessage(String range) {
        return "不支持的洞察时间窗：" + range + "；仅支持 " + RANGES.keySet() + "。";
    }

    public boolean isReviewWindow() {
        return !STEP.equals(step);
    }

    public String mode() {
        return isReviewWindow() ? MODE_REVIEW : MODE_REALTIME;
    }

    /** 按步长自适应缓存 TTL：5m -> 5m，1h -> 15m，1d -> 60m。 */
    public Duration cacheTtl() {
        return switch (step) {
            case STEP_1H -> Duration.ofMinutes(15);
            case STEP_1D -> Duration.ofMinutes(60);
            default -> Duration.ofMinutes(5);
        };
    }

    /**
     * 构建窗口：终点按对应步长边界向下取整，起点 = 终点 − 范围。
     *
     * @param range 30m / 1h / 6h / 24h / 7d / 30d / 90d
     * @param now   当前时刻（测试可注入固定时钟）
     */
    public static InsightWindow of(String range, Instant now) {
        Duration duration = rangeDuration(range);
        String resolvedStep = stepForRange(range);
        Instant to = floorToStep(now, resolvedStep);
        return new InsightWindow(range, to.minus(duration), to, resolvedStep);
    }

    /** 向下对齐到 5 分钟边界（兼容既有调用方）。 */
    static Instant floorToStep(Instant at) {
        return floorToStep(at, STEP);
    }

    /** 向下对齐到指定步长边界（避免把「未落定的当前桶」当成完整窗口）。 */
    static Instant floorToStep(Instant at, String step) {
        if (at == null) {
            throw new IllegalArgumentException("当前时刻不能为空");
        }
        return switch (step) {
            case STEP_1H -> at.truncatedTo(ChronoUnit.HOURS);
            case STEP_1D -> at.truncatedTo(ChronoUnit.DAYS);
            default -> {
                long epochMinutes = Math.floorDiv(at.getEpochSecond(), 60L);
                long floored = Math.floorDiv(epochMinutes, 5L) * 5L;
                yield Instant.ofEpochSecond(floored * 60L);
            }
        };
    }

    public Map<String, Object> toMap() {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        map.put("range", range);
        map.put("step", step);
        map.put("mode", mode());
        map.put("from", from.toString());
        map.put("to", to.toString());
        map.put("supportedRanges", RANGES.keySet());
        map.put("stepByRange", STEP_BY_RANGE);
        // ★ 明确告知消费方：这是「一次查询的点步长」，不是展示周期
        map.put("stepNote", isReviewWindow()
                ? "周期复盘模式：按 " + step + " 步长汇总持久化指标，展示范围为 " + range + "。"
                : "step 是受治理点的聚合步长；展示范围为 range，两者不要混用。");
        return map;
    }
}
