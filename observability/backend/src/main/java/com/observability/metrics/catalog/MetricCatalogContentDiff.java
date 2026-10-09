package com.observability.metrics.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 设计 75 §4：YAML 内嵌基线与 DB ACTIVE 之间的**内容差异诊断**。
 *
 * <p>这是纯函数、无副作用的一次性比较器，只服务于诊断面。它<b>不</b>参与发布闸门
 * （{@link MetricCatalogReleaseGate}）、<b>不</b>改变 {@code contentSha256} 的算法与
 * {@code contentHashVersion}（见设计 75 §5.1 的关键决策）。
 *
 * <p>差异按 {@code nature} 分类的核心判据：
 * <ul>
 *   <li>{@link #SET_ORDER} / {@link #NULL_SENTINEL}：属于「表示差异」，归一等价 ⇒
 *       <b>不计入</b>残留计数；</li>
 *   <li>{@link #REPRESENTATION} / {@link #KEY_PRESENCE} / {@link #VALUE_CHANGE}：
 *       <b>保留可见</b>并计入残留。尤其 {@code KEY_PRESENCE} 承载「YAML 有而 DB 无」
 *       的契约/溯源缺口（如 {@code semanticMappingVersion}），<b>绝不可</b>归一到相等，
 *       否则该缺口会再次永久不可见。</li>
 * </ul>
 */
public final class MetricCatalogContentDiff {

    public static final String SET_ORDER = "SET_ORDER";
    public static final String NULL_SENTINEL = "NULL_SENTINEL";
    public static final String REPRESENTATION = "REPRESENTATION";
    public static final String KEY_PRESENCE = "KEY_PRESENCE";
    public static final String VALUE_CHANGE = "VALUE_CHANGE";

    /** 输出时的固定 nature 顺序，保证机器可读面键序稳定（含计数为 0 的键）。 */
    private static final List<String> NATURE_KEYS =
            List.of(SET_ORDER, NULL_SENTINEL, REPRESENTATION, KEY_PRESENCE, VALUE_CHANGE);

    /** 归一后仍然保留的三类：只有它们计入 {@code residualCount}。 */
    private static final Set<String> RESIDUAL_NATURES =
            Set.of(KEY_PRESENCE, VALUE_CHANGE, REPRESENTATION);

    /** topN 排序优先级：可行动的残留类在前，噪声类在后。 */
    private static final Map<String, Integer> NATURE_ORDER = Map.of(
            KEY_PRESENCE, 0,
            VALUE_CHANGE, 1,
            REPRESENTATION, 2,
            NULL_SENTINEL, 3,
            SET_ORDER, 4);

    /** 无序集合字段：仅元素顺序不同即视为语义等价。 */
    private static final Set<String> UNORDERED_SET_FIELDS =
            Set.of("allowedTags", "legacyCanonicalNames");

    /** 语义同源但两侧表示约定不同的字段（本轮不归一，保留为可行动告警）。 */
    private static final Set<String> REPRESENTATION_FIELDS = Set.of("dimension");

    public static final int DEFAULT_TOP_N = 20;
    private static final int SUMMARY_LIMIT = 120;

    private MetricCatalogContentDiff() { }

    /** 单条内容差异。{@code before}/{@code after} 为截断后的摘要，不返回无限长原值。 */
    public record ContentChange(
            String metricId,
            String field,
            String nature,
            String before,
            String after) { }

    /**
     * 内容差异报告。
     *
     * @param rawCount      归一前的差异总条数
     * @param residualCount 归一后残留（可行动）的差异条数
     * @param byNature      各 nature 的计数（键序固定，含 0 值）
     * @param topN          最多 {@link #DEFAULT_TOP_N} 条明细，按 nature 优先级 + metricId 排序
     */
    public record ContentDiffReport(
            int rawCount,
            int residualCount,
            Map<String, Integer> byNature,
            List<ContentChange> topN) {

        public ContentDiffReport {
            byNature = byNature == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(byNature));
            topN = topN == null ? List.of() : List.copyOf(topN);
        }

        public boolean residualEmpty() {
            return residualCount == 0;
        }

        public static ContentDiffReport empty() {
            return new ContentDiffReport(0, 0, zeroByNature(), List.of());
        }

        private static Map<String, Integer> zeroByNature() {
            Map<String, Integer> zeros = new LinkedHashMap<>();
            NATURE_KEYS.forEach(nature -> zeros.put(nature, 0));
            return zeros;
        }
    }

    public static ContentDiffReport compare(
            List<MetricCatalogDocument> baseline,
            List<MetricCatalogDocument> active) {
        return compare(baseline, active, DEFAULT_TOP_N);
    }

    public static ContentDiffReport compare(
            List<MetricCatalogDocument> baseline,
            List<MetricCatalogDocument> active,
            int topN) {
        Map<String, MetricCatalogDocument> before = index(baseline);
        Map<String, MetricCatalogDocument> after = index(active);
        Set<String> ids = new TreeSet<>();
        ids.addAll(before.keySet());
        ids.addAll(after.keySet());

        List<ContentChange> changes = new ArrayList<>();
        for (String metricId : ids) {
            MetricCatalogDocument left = before.get(metricId);
            MetricCatalogDocument right = after.get(metricId);
            if (left == null || right == null) {
                // 指标集合本身不一致：属可行动的缺口，不因"只是多/少一行"而静默。
                changes.add(new ContentChange(metricId, "metricId", KEY_PRESENCE,
                        left == null ? "<missing>" : metricId,
                        right == null ? "<missing>" : metricId));
                continue;
            }
            Set<String> fields = new TreeSet<>();
            fields.addAll(left.payload().keySet());
            fields.addAll(right.payload().keySet());
            for (String field : fields) {
                boolean leftHas = left.payload().containsKey(field);
                boolean rightHas = right.payload().containsKey(field);
                if (!leftHas || !rightHas) {
                    Object present = leftHas ? left.payload().get(field) : right.payload().get(field);
                    changes.add(new ContentChange(metricId, field, KEY_PRESENCE,
                            leftHas ? summarize(present) : "<missing>",
                            rightHas ? summarize(present) : "<missing>"));
                    continue;
                }
                String nature = classify(field, left.payload().get(field), right.payload().get(field));
                if (nature == null) {
                    continue;
                }
                changes.add(new ContentChange(metricId, field, nature,
                        summarize(left.payload().get(field)),
                        summarize(right.payload().get(field))));
            }
        }

        Map<String, Integer> counted = new LinkedHashMap<>();
        int residualCount = 0;
        for (ContentChange change : changes) {
            counted.merge(change.nature(), 1, Integer::sum);
            if (RESIDUAL_NATURES.contains(change.nature())) {
                residualCount++;
            }
        }
        Map<String, Integer> byNature = new LinkedHashMap<>();
        NATURE_KEYS.forEach(nature -> byNature.put(nature, counted.getOrDefault(nature, 0)));

        List<ContentChange> ordered = new ArrayList<>(changes);
        ordered.sort(Comparator
                .comparingInt((ContentChange change) -> NATURE_ORDER.getOrDefault(change.nature(), 9))
                .thenComparing(ContentChange::metricId)
                .thenComparing(ContentChange::field));
        List<ContentChange> top = ordered.size() <= topN ? ordered : ordered.subList(0, topN);

        return new ContentDiffReport(changes.size(), residualCount, byNature, top);
    }

    /**
     * 判定单字段差异的 nature。
     *
     * @return {@code null} 表示归一后等价、不计入差异
     */
    private static String classify(String field, Object left, Object right) {
        if (Objects.deepEquals(left, right)) {
            return null;
        }
        if (UNORDERED_SET_FIELDS.contains(field)
                && left instanceof Collection<?> && right instanceof Collection<?>
                && Objects.deepEquals(
                        MetricCatalogSemantics.canonicalizeValue(field, left),
                        MetricCatalogSemantics.canonicalizeValue(field, right))) {
            return SET_ORDER;
        }
        if (MetricCatalogSemantics.isNullSentinel(left) && MetricCatalogSemantics.isNullSentinel(right)) {
            return NULL_SENTINEL;
        }
        if (REPRESENTATION_FIELDS.contains(field)) {
            return REPRESENTATION;
        }
        return VALUE_CHANGE;
    }

    private static Map<String, MetricCatalogDocument> index(List<MetricCatalogDocument> rows) {
        Map<String, MetricCatalogDocument> result = new LinkedHashMap<>();
        if (rows != null) {
            rows.forEach(row -> result.put(row.metricId(), row));
        }
        return result;
    }

    private static String summarize(Object value) {
        if (value == null) {
            return "<missing>";
        }
        String text = String.valueOf(value);
        return text.length() <= SUMMARY_LIMIT
                ? text
                : text.substring(0, SUMMARY_LIMIT) + "...";
    }
}
