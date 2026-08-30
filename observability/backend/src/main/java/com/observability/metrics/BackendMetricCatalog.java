package com.observability.metrics;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Fail-closed backend view of the generated 84-item metric catalog. */
@Component
public class BackendMetricCatalog {

    private static final String RESOURCE = "observability/metric-catalog-v1.yaml";
    private static final Duration MAX_QUERY_RANGE = Duration.ofHours(24);
    private static final int MAX_QUERY_TAGS = 8;
    private static final int MAX_TAG_VALUE_LENGTH = 128;
    private static final Set<String> QUERY_WINDOWS = Set.of("5m");
    private static final Set<String> NON_REALTIME_STATUSES = Set.of(
            "WAITING_EXTERNAL", "WAITING_EVALUATION");
    private static final Map<String, String> STANDARD_TAG_ALIASES = Map.ofEntries(
            Map.entry("gen_ai.provider.name", "provider"),
            Map.entry("gen_ai.system", "provider"),
            Map.entry("gen_ai.request.model", "model"),
            Map.entry("gen_ai.response.model", "model"));

    private final Map<String, Definition> byId;
    private final List<Definition> definitions;

    public BackendMetricCatalog() {
        this.definitions = load();
        LinkedHashMap<String, Definition> index = new LinkedHashMap<>();
        for (Definition definition : definitions) {
            if (index.put(definition.id(), definition) != null) {
                throw new IllegalStateException("Duplicate metric ID in generated catalog");
            }
        }
        this.byId = Map.copyOf(index);
        for (Definition definition : definitions) {
            if (!byId.containsKey(definition.canonicalMetricId())) {
                throw new IllegalStateException("Unknown canonical metric ID in generated catalog");
            }
        }
    }

    public ResolvedMetric resolveForIngest(
            String metricName,
            String explicitMetricId,
            MetricInstrument instrument,
            String sourceUnit,
            Map<String, String> sourceAttributes) {
        Map<String, String> attributes = normalizeAttributes(sourceAttributes);
        Definition definition = explicitMetricId == null || explicitMetricId.isBlank()
                ? resolveByNameAndFixedTags(metricName, attributes)
                : requireDefinition(explicitMetricId);
        Definition canonical = requireDefinition(definition.canonicalMetricId());
        if (NON_REALTIME_STATUSES.contains(canonical.status())) {
            throw new IllegalArgumentException(
                    "Metric requires an external or evaluation source and cannot be ingested as realtime OTLP");
        }
        if (!canonical.canonicalName().equals(metricName)) {
            throw new IllegalArgumentException("Metric canonical name does not match catalog");
        }
        if (canonical.instrument() != instrument) {
            throw new IllegalArgumentException("Metric instrument does not match catalog");
        }
        LinkedHashMap<String, String> projected = new LinkedHashMap<>();
        for (String allowed : canonical.allowedTags()) {
            String value = attributes.get(allowed);
            if (value != null) {
                validateTagValue(value);
                projected.put(allowed, value);
            }
        }
        canonical.fixedTags().forEach((key, fixedValue) -> {
            String supplied = attributes.get(key);
            if (supplied != null && !fixedValue.equals(supplied)) {
                throw new IllegalArgumentException("Metric fixed tag does not match catalog");
            }
            projected.put(key, fixedValue);
        });
        return new ResolvedMetric(
                canonical.id(), canonical.canonicalName(), canonical.instrument(),
                unitScale(metricName, sourceUnit, canonical.unit()), Map.copyOf(projected));
    }

    /** True when the physical metric name is governed by the generated catalog. */
    public boolean governsCanonicalName(String metricName) {
        if (metricName == null || metricName.isBlank()) {
            return false;
        }
        return definitions.stream()
                .filter(definition -> definition.id().equals(definition.canonicalMetricId()))
                .anyMatch(definition -> definition.canonicalName().equals(metricName));
    }

    /** Public read-only catalog projection used by alerts and insight evidence. */
    public MetricDescriptor describe(String metricId) {
        Definition requested = requireDefinition(metricId);
        Definition canonical = requireDefinition(requested.canonicalMetricId());
        return new MetricDescriptor(
                requested.id(), canonical.id(), canonical.canonicalName(),
                canonical.instrument(), canonical.unit(), canonical.status(),
                canonical.allowedTags(), canonical.fixedTags());
    }

    /**
     * 展示层一级维度分组（D1-D7），依据指标工作簿一级维度映射（与 DEMO METRICS 的 d1 标注一致）。
     * USG→D1 用户交互、RUN→D2 运行性能、AGT→D3 工具链、REL→D4 可靠性、
     * QLT→D5 模型知识质量、BUS→D6 业务价值、GOV→D7 安全观测。
     */
    public static String dimensionGroup(String metricId) {
        String prefix = metricId;
        int dash = metricId.indexOf('-');
        if (dash > 0) {
            prefix = metricId.substring(0, dash);
        }
        return switch (prefix) {
            case "USG" -> "D1";
            case "RUN" -> "D2";
            case "AGT" -> "D3";
            case "REL" -> "D4";
            case "QLT" -> "D5";
            case "BUS" -> "D6";
            case "GOV" -> "D7";
            default -> "D1";
        };
    }

    /** 指标字典全量投影（支撑 GET /api/v1/metrics/catalog）。 */
    public List<MetricCatalogEntry> listCatalog() {
        List<MetricCatalogEntry> entries = new ArrayList<>(definitions.size());
        for (Definition definition : definitions) {
            entries.add(new MetricCatalogEntry(
                    definition.id(), definition.canonicalMetricId(), definition.displayName(),
                    definition.canonicalName(), dimensionGroup(definition.id()),
                    definition.subDimension(), definition.semanticType(), definition.instrument().name(),
                    definition.unit(), definition.displayUnit(), definition.status(),
                    definition.implementationPriority(), definition.businessPriority(),
                    definition.definition(), definition.numerator(), definition.denominator(),
                    definition.aggregation(), definition.dataSource(), definition.collection(),
                    definition.securityLevel()));
        }
        return List.copyOf(entries);
    }

    /** 指标字典条目（catalog 接口返回结构）。 */
    public record MetricCatalogEntry(
            String metricId,
            String canonicalMetricId,
            String displayName,
            String canonicalName,
            String dimension,
            String subDimension,
            String semanticType,
            String instrument,
            String unit,
            String displayUnit,
            String status,
            String implementationPriority,
            String businessPriority,
            String definition,
            String numerator,
            String denominator,
            String aggregation,
            String dataSource,
            String collection,
            String securityLevel) { }

    public MetricQuery governQuery(
            String metricId,
            String callerCanonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> requestedTags) {
        Definition requested = requireDefinition(metricId);
        Definition canonical = requireDefinition(requested.canonicalMetricId());
        if (callerCanonicalName != null && !callerCanonicalName.isBlank()
                && !canonical.canonicalName().equals(callerCanonicalName)) {
            throw new IllegalArgumentException("Metric canonical name does not match catalog");
        }
        if (from == null || to == null || from.isAfter(to)
                || Duration.between(from, to).compareTo(MAX_QUERY_RANGE) > 0) {
            throw new IllegalArgumentException("Metric query range is invalid or too large");
        }
        if (!QUERY_WINDOWS.contains(window)) {
            throw new IllegalArgumentException("Metric query window is not available");
        }
        Map<String, String> tags = requestedTags == null ? Map.of() : requestedTags;
        if (tags.size() > MAX_QUERY_TAGS || !canonical.allowedTags().containsAll(tags.keySet())) {
            throw new IllegalArgumentException("Metric query contains unsupported tags");
        }
        LinkedHashMap<String, String> governedTags = new LinkedHashMap<>();
        tags.forEach((key, value) -> {
            validateTagValue(value);
            governedTags.put(key, value);
        });
        canonical.fixedTags().forEach((key, fixedValue) -> {
            String supplied = governedTags.get(key);
            if (supplied != null && !fixedValue.equals(supplied)) {
                throw new IllegalArgumentException("Metric query fixed tag does not match catalog");
            }
            governedTags.put(key, fixedValue);
        });
        return new MetricQuery(
                canonical.id(), canonical.canonicalName(), from, to, window, governedTags);
    }

    private Definition resolveByNameAndFixedTags(String metricName, Map<String, String> attributes) {
        List<Definition> candidates = definitions.stream()
                .filter(definition -> definition.id().equals(definition.canonicalMetricId()))
                .filter(definition -> definition.canonicalName().equals(metricName))
                .filter(definition -> definition.fixedTags().entrySet().stream()
                        .allMatch(entry -> entry.getValue().equals(attributes.get(entry.getKey()))))
                .toList();
        if (candidates.size() != 1) {
            throw new IllegalArgumentException("Metric identity is absent or ambiguous in catalog");
        }
        return candidates.get(0);
    }

    private Definition requireDefinition(String metricId) {
        Definition definition = byId.get(metricId);
        if (definition == null) {
            throw new IllegalArgumentException("Unknown metric ID");
        }
        return definition;
    }

    private static Map<String, String> normalizeAttributes(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, String> normalized = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            if (key == null || value == null || key.startsWith("ai.metric.")) {
                return;
            }
            String catalogKey = STANDARD_TAG_ALIASES.getOrDefault(key, key);
            String existing = normalized.putIfAbsent(catalogKey, value);
            if (existing != null && !existing.equals(value)) {
                throw new IllegalArgumentException("Conflicting metric tag aliases");
            }
        });
        return Map.copyOf(normalized);
    }

    private static double unitScale(String metricName, String sourceUnit, String catalogUnit) {
        String source = sourceUnit == null ? "" : sourceUnit.trim().toLowerCase(Locale.ROOT);
        String target = catalogUnit.trim().toLowerCase(Locale.ROOT);
        // 20260828 Timer 单位 1000x 修复: 治理通道(ai.agent.*)的 Timer 经 Micrometer
        // OtlpMeterRegistry 导出，payload unit 标 "ms" 但实测数值是**微秒**
        // （23.1s 轮次 → 20043181，=20.04s×10^6µs）。按 µs→ms（÷1000）归一。
        if ("ms".equals(source) && "ms".equals(target)
                && metricName != null && metricName.startsWith("ai.agent.")
                && (metricName.endsWith(".duration") || metricName.endsWith(".latency"))) {
            return 0.001;
        }
        if (source.equals(target) || source.isBlank()) {
            if (source.isBlank() && "ms".equals(target)) {
                throw new IllegalArgumentException("Duration metric source unit is required");
            }
            return 1.0;
        }
        if ("s".equals(source) && "ms".equals(target)) {
            return 1_000.0;
        }
        throw new IllegalArgumentException("Metric source unit cannot be normalized to catalog unit");
    }

    private static void validateTagValue(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_TAG_VALUE_LENGTH
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Metric tag value is invalid");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Definition> load() {
        try (InputStream input = new ClassPathResource(RESOURCE).getInputStream()) {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            Object raw = new Yaml(new SafeConstructor(options)).load(input);
            Map<String, Object> root = map(raw);
            if (!"READY".equals(String.valueOf(root.get("generation_status")))) {
                throw new IllegalStateException("Generated metric catalog is not ready");
            }
            List<Object> rows = (List<Object>) root.get("metrics");
            List<Definition> result = new ArrayList<>(rows.size());
            for (Object rowValue : rows) {
                Map<String, Object> row = map(rowValue);
                Set<String> allowed = new LinkedHashSet<>();
                ((List<Object>) row.get("allowed_tags")).forEach(value -> allowed.add(String.valueOf(value)));
                Map<String, String> fixed = new LinkedHashMap<>();
                map(row.get("fixed_tags")).forEach((key, value) -> fixed.put(key, String.valueOf(value)));
                result.add(new Definition(
                        text(row, "id"), text(row, "canonical_metric_id"),
                        text(row, "canonical_name"), text(row, "display_name"),
                        MetricInstrument.valueOf(text(row, "instrument")),
                        text(row, "unit"), text(row, "display_unit"), text(row, "status"),
                        text(row, "dimension"), text(row, "sub_dimension"), text(row, "semantic_type"),
                        text(row, "implementation_priority"), text(row, "business_priority"),
                        text(row, "definition"),
                        textOrEmpty(row, "numerator"), textOrEmpty(row, "denominator"),
                        text(row, "aggregation"), text(row, "data_source"), text(row, "collection"),
                        text(row, "security_level"),
                        Set.copyOf(allowed), Map.copyOf(fixed)));
            }
            Number declared = (Number) root.get("metric_count");
            if (declared.intValue() != result.size()) {
                throw new IllegalStateException("Generated metric catalog count mismatch");
            }
            return List.copyOf(result);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load generated metric catalog", e);
        }
    }

    private static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> raw)) {
            throw new IllegalStateException("Generated metric catalog object is invalid");
        }
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        raw.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    private static String text(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new IllegalStateException("Generated metric catalog field is missing");
        }
        return String.valueOf(value);
    }

    /** 宽松解析：字段可空（如 numerator/denominator），缺失返回空串。 */
    private static String textOrEmpty(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return "";
        }
        return String.valueOf(value);
    }

    private record Definition(
            String id,
            String canonicalMetricId,
            String canonicalName,
            String displayName,
            MetricInstrument instrument,
            String unit,
            String displayUnit,
            String status,
            String dimension,
            String subDimension,
            String semanticType,
            String implementationPriority,
            String businessPriority,
            String definition,
            String numerator,
            String denominator,
            String aggregation,
            String dataSource,
            String collection,
            String securityLevel,
            Set<String> allowedTags,
            Map<String, String> fixedTags) { }

    public record ResolvedMetric(
            String metricId,
            String canonicalName,
            MetricInstrument instrument,
            double unitScale,
            Map<String, String> tags) { }

    public record MetricDescriptor(
            String requestedMetricId,
            String canonicalMetricId,
            String canonicalName,
            MetricInstrument instrument,
            String unit,
            String status,
            Set<String> allowedTags,
            Map<String, String> fixedTags) {

        public boolean requiresExternalSource() {
            return NON_REALTIME_STATUSES.contains(status);
        }
    }
}
