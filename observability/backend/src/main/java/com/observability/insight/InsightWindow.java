package com.observability.insight;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 快照统一时间窗（设计 39 §4.1）。
 *
 * ★ 顶栏 `30m/1h/6h/24h` 是唯一入口（`AppContext.timeRange`，默认 24h）；
 *   受治理查询本身只允许 `5m` 步长（{@code BackendMetricCatalog.QUERY_WINDOWS}），
 *   因此本 record 用 `step` 承载**点步长**、用 `from/to` 承载**展示范围**——
 *   二者不是一回事，页面不得把「点步长」当成「展示周期」。
 *
 * ★ 7d 不在支持范围内：必须**显式拒绝**，不得悄然退化为 24h（设计 §4.1 明文禁止）。
 *   任何 7 天视图需要另行设计日聚合，不能复用本窗口。
 */
public record InsightWindow(String range, Instant from, Instant to, String step) {

    /** 受治理查询唯一可用步长。 */
    public static final String STEP = "5m";

    public static final String RANGE_30M = "30m";
    public static final String RANGE_1H = "1h";
    public static final String RANGE_6H = "6h";
    public static final String RANGE_24H = "24h";

    /** 受支持范围与时长（顺序即顶栏顺序）。 */
    private static final Map<String, Duration> RANGES = buildRanges();

    private static Map<String, Duration> buildRanges() {
        LinkedHashMap<String, Duration> map = new LinkedHashMap<>();
        map.put(RANGE_30M, Duration.ofMinutes(30));
        map.put(RANGE_1H, Duration.ofHours(1));
        map.put(RANGE_6H, Duration.ofHours(6));
        map.put(RANGE_24H, Duration.ofHours(24));
        // ★ 不能用 Map.copyOf：它不保证迭代顺序，会把顶栏顺序打乱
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
        if (!STEP.equals(step)) {
            throw new IllegalArgumentException("洞察查询步长只支持 " + STEP + "，收到：" + step);
        }
    }

    public static Set<String> supportedRanges() {
        return RANGES.keySet();
    }

    public static Duration rangeDuration(String range) {
        Duration duration = RANGES.get(range);
        if (duration == null) {
            throw new IllegalArgumentException(unsupportedMessage(range));
        }
        return duration;
    }

    private static String unsupportedMessage(String range) {
        return "不支持的洞察时间窗：" + range + "；仅支持 " + RANGES.keySet()
                + "。7d 需单独设计日聚合，不得复用 24h。";
    }

    /**
     * 构建窗口：终点向 5 分钟边界**向下取整**（对齐受治理点的落点），起点 = 终点 − 范围。
     *
     * @param range 30m / 1h / 6h / 24h
     * @param now   当前时刻（测试可注入固定时钟）
     */
    public static InsightWindow of(String range, Instant now) {
        Duration duration = rangeDuration(range);
        Instant to = floorToStep(now);
        return new InsightWindow(range, to.minus(duration), to, STEP);
    }

    /** 向下对齐到 5 分钟边界（避免把「未落定的当前桶」当成完整窗口）。 */
    static Instant floorToStep(Instant at) {
        if (at == null) {
            throw new IllegalArgumentException("当前时刻不能为空");
        }
        long epochMinutes = Math.floorDiv(at.getEpochSecond(), 60L);
        long floored = Math.floorDiv(epochMinutes, 5L) * 5L;
        return Instant.ofEpochSecond(floored * 60L);
    }

    public Map<String, Object> toMap() {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        map.put("range", range);
        map.put("step", step);
        map.put("from", from.toString());
        map.put("to", to.toString());
        map.put("supportedRanges", RANGES.keySet());
        // ★ 明确告知消费方：这是「一次查询的点步长」，不是展示周期
        map.put("stepNote", "step 是受治理点的聚合步长；展示范围为 range，两者不要混用。");
        return map;
    }
}
