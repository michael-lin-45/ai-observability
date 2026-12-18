package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.catalog.MetricCatalogDocument;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/** Fail-closed backend view of the generated 96-item V10 metric catalog. */
@Component
public class BackendMetricCatalog {

    private static final String RESOURCE = "observability/metric-catalog-v1.yaml";
    public enum QueryWindow {
        STANDARD(Duration.ofDays(90)),
        DEMO_7D(Duration.ofDays(7));

        private final Duration maximumRange;

        QueryWindow(Duration maximumRange) {
            this.maximumRange = maximumRange;
        }
    }

    private static final int MAX_QUERY_TAGS = 8;
    private static final int MAX_TAG_VALUE_LENGTH = 128;
    private static final Set<String> QUERY_WINDOWS = Set.of("5m", "1h", "1d");
    private static final Set<ImplementationStatus> NON_REALTIME_STATUSES = Set.of(
            ImplementationStatus.WAITING_SOURCE,
            ImplementationStatus.WAITING_EXTERNAL,
            ImplementationStatus.WAITING_EVALUATION);
    private static final Map<String, String> STANDARD_TAG_ALIASES = Map.ofEntries(
            Map.entry("gen_ai.provider.name", "provider"),
            Map.entry("gen_ai.system", "provider"),
            Map.entry("gen_ai.request.model", "model"),
            Map.entry("gen_ai.response.model", "model"),
            Map.entry("outcome", "result"));

    private final AtomicReference<RuntimeSnapshot> snapshotRef;
    private final ReentrantReadWriteLock publicationLock = new ReentrantReadWriteLock(true);

    public BackendMetricCatalog() {
        CatalogData loaded = load();
        this.snapshotRef = new AtomicReference<>(runtimeSnapshot(
                loaded.catalogVersion(), loaded.sourceSha256(),
                contentSha256(loaded.definitions()), loaded.definitions()));
    }

    private static RuntimeSnapshot runtimeSnapshot(
            String catalogVersion,
            String sourceSha256,
            String contentSha256,
            List<Definition> definitions) {
        LinkedHashMap<String, Definition> index = new LinkedHashMap<>();
        for (Definition definition : definitions) {
            if (index.put(definition.id(), definition) != null) {
                throw new IllegalStateException("Duplicate metric ID in generated catalog");
            }
        }
        Map<String, Definition> byId = Map.copyOf(index);
        for (Definition definition : definitions) {
            if (!byId.containsKey(definition.canonicalMetricId())) {
                throw new IllegalStateException("Unknown canonical metric ID in generated catalog");
            }
        }
        Map<String, Set<String>> currentNameOwners = definitions.stream().collect(
                java.util.stream.Collectors.groupingBy(
                        Definition::canonicalName,
                        java.util.stream.Collectors.mapping(Definition::id, java.util.stream.Collectors.toSet())));
        for (Definition definition : definitions) {
            for (String legacyName : definition.legacyCanonicalNames()) {
                if (legacyName.isBlank()) {
                    throw new IllegalStateException("Blank legacy canonical name in generated catalog");
                }
                Set<String> owners = currentNameOwners.getOrDefault(legacyName, Set.of());
                if (!owners.isEmpty() && !owners.equals(Set.of(definition.id()))) {
                    throw new IllegalStateException("Legacy canonical name collides with current metric identity");
                }
            }
        }
        return new RuntimeSnapshot(
                catalogVersion, sourceSha256, contentSha256,
                List.copyOf(definitions), byId);
    }

    public ResolvedMetric resolveForIngest(
            String metricName,
            String explicitMetricId,
            MetricInstrument instrument,
            String sourceUnit,
            Map<String, String> sourceAttributes) {
        RuntimeSnapshot snapshot = snapshotRef.get();
        Map<String, String> attributes = normalizeAttributes(sourceAttributes);
        Definition definition = explicitMetricId == null || explicitMetricId.isBlank()
                ? resolveByNameAndFixedTags(snapshot, metricName, attributes)
                : requireDefinition(snapshot, explicitMetricId);
        Definition canonical = requireDefinition(snapshot, definition.canonicalMetricId());
        if (NON_REALTIME_STATUSES.contains(canonical.status())) {
            throw new IllegalArgumentException(
                    "Metric requires an external or evaluation source and cannot be ingested as realtime OTLP");
        }
        if (!physicalCanonicalNames(snapshot, canonical.id()).contains(metricName)) {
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
                unitScale(instrument, sourceUnit, canonical.unit()), Map.copyOf(projected));
    }

    /** True when the physical metric name is governed by the generated catalog. */
    public boolean governsCanonicalName(String metricName) {
        if (metricName == null || metricName.isBlank()) {
            return false;
        }
        RuntimeSnapshot snapshot = snapshotRef.get();
        return snapshot.definitions().stream()
                .filter(definition -> definition.id().equals(definition.canonicalMetricId()))
                .anyMatch(definition -> physicalCanonicalNames(snapshot, definition.id()).contains(metricName));
    }

    /** Public read-only catalog projection used by alerts and insight evidence. */
    public MetricDescriptor describe(String metricId) {
        RuntimeSnapshot snapshot = snapshotRef.get();
        Definition requested = requireDefinition(snapshot, metricId);
        Definition canonical = requireDefinition(snapshot, requested.canonicalMetricId());
        return new MetricDescriptor(
                requested.id(), canonical.id(), canonical.canonicalName(),
                canonical.instrument(), canonical.unit(), canonical.displayUnit(), requested.status(),
                canonical.allowedTags(), canonical.fixedTags(),
                requested.targetStatus(), requested.thresholdOperator(),
                requested.warningThreshold(), requested.riskThreshold(), requested.direction(),
                requested.freshnessSla(),
                requested.derivedSourceIds(), requested.derivedFormula(),
                requested.minimumSampleCount());
    }

    public Set<String> physicalCanonicalNames(String metricId) {
        return physicalCanonicalNames(snapshotRef.get(), metricId);
    }

    private static Set<String> physicalCanonicalNames(RuntimeSnapshot snapshot, String metricId) {
        Definition requested = requireDefinition(snapshot, metricId);
        Definition canonical = requireDefinition(snapshot, requested.canonicalMetricId());
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.add(canonical.canonicalName());
        names.addAll(canonical.legacyCanonicalNames());
        if (requested != canonical) {
            names.addAll(requested.legacyCanonicalNames());
        }
        return java.util.Collections.unmodifiableSet(names);
    }

    /** Convert the catalog cadence into a conservative staleness budget. */
    public Duration freshnessThreshold(String metricId, Duration realtimeDefault) {
        if (realtimeDefault == null || realtimeDefault.isZero() || realtimeDefault.isNegative()) {
            throw new IllegalArgumentException("Realtime freshness default must be positive");
        }
        RuntimeSnapshot snapshot = snapshotRef.get();
        String raw = requireDefinition(snapshot, metricId).freshnessSla().trim();
        if (raw.startsWith("P")) {
            try {
                Duration parsed = Duration.parse(raw);
                if (!parsed.isZero() && !parsed.isNegative()) {
                    return parsed;
                }
            } catch (java.time.format.DateTimeParseException ignored) {
                // Descriptive workbook values are handled below.
            }
        }
        if (raw.contains("实时")) {
            return realtimeDefault;
        }
        if (raw.contains("日批")) {
            return Duration.ofHours(36);
        }
        if (raw.contains("周批") || raw.contains("评估批次")) {
            return Duration.ofDays(8);
        }
        if (raw.contains("月报")) {
            return Duration.ofDays(32);
        }
        return realtimeDefault;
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
        return listCatalog(snapshotRef.get());
    }

    private static List<MetricCatalogEntry> listCatalog(RuntimeSnapshot snapshot) {
        List<MetricCatalogEntry> entries = new ArrayList<>(snapshot.definitions().size());
        for (Definition definition : snapshot.definitions()) {
            entries.add(new MetricCatalogEntry(
                    definition.id(), definition.canonicalMetricId(), definition.displayName(),
                    definition.canonicalName(), definition.instrumentDescription(), dimensionGroup(definition.id()),
                    definition.dimension(), definition.subDimension(), definition.sourceSheet(),
                    definition.semanticType(), definition.instrument().name(),
                    definition.unit(), definition.displayUnit(), definition.bucketsMs(),
                    definition.percentiles(), definition.allowedTags(), definition.fixedTags(), definition.status(),
                    definition.implementationPriority(), definition.businessPriority(),
                    definition.definition(), definition.numerator(), definition.denominator(),
                    definition.aggregation(), definition.dataPlane(), definition.dataSource(),
                    definition.implementationMethod(), definition.collection(),
                    definition.nativeSupport(), definition.securityLevel(),
                    definition.classification(), definition.governanceTier(), definition.displayTier(),
                    definition.target(), definition.targetStatus(), definition.thresholdOperator(),
                    definition.warningThreshold(), definition.riskThreshold(), definition.direction(),
                    definition.evidenceMode(), definition.freshnessSla(),
                    definition.labelCoverageRequirement(), definition.responsibilityDomain(),
                    definition.derivedSourceIds(), definition.derivedFormula(),
                    definition.minimumSampleCount(), definition.legacyCanonicalNames(),
                    definition.evidenceType(), definition.producerRef(), definition.sourceSignal(),
                    definition.queryRef(), definition.testRef(), definition.dependencyOwner(),
                    definition.missingContract()));
        }
        return List.copyOf(entries);
    }

    /** 指标字典条目（catalog 接口返回结构）。 */
    public record MetricCatalogEntry(
            String metricId,
            String canonicalMetricId,
            String displayName,
            String canonicalName,
            String instrumentDescription,
            String dimension,
            String dimensionName,
            String subDimension,
            String sourceSheet,
            String semanticType,
            String instrument,
            String unit,
            String displayUnit,
            List<Double> bucketsMs,
            List<Double> percentiles,
            Set<String> allowedTags,
            Map<String, String> fixedTags,
            ImplementationStatus status,
            ImplementationPriority implementationPriority,
            BusinessPriority businessPriority,
            String definition,
            String numerator,
            String denominator,
            String aggregation,
            String dataPlane,
            String dataSource,
            String implementationMethod,
            String collection,
            String nativeSupport,
            String securityLevel,
            MetricClassification classification,
            GovernanceTier governanceTier,
            DisplayTier displayTier,
            String target,
            TargetStatus targetStatus,
            ThresholdOperator thresholdOperator,
            String warningThreshold,
            String riskThreshold,
            String direction,
            String evidenceMode,
            String freshnessSla,
            String labelCoverageRequirement,
            String responsibilityDomain,
            List<String> derivedSourceIds,
            String derivedFormula,
            Integer minimumSampleCount,
            List<String> legacyCanonicalNames,
            String evidenceType,
            String producerRef,
            String sourceSignal,
            String queryRef,
            String testRef,
            String dependencyOwner,
            String missingContract) { }

    public String catalogVersion() {
        return snapshotRef.get().catalogVersion();
    }

    public String sourceSha256() {
        return snapshotRef.get().sourceSha256();
    }

    public String contentSha256() {
        return snapshotRef.get().contentSha256();
    }

    public MetricCatalogEnvelope catalogEnvelope() {
        return envelope(snapshotRef.get());
    }

    private static MetricCatalogEnvelope envelope(RuntimeSnapshot snapshot) {
        return new MetricCatalogEnvelope(
                snapshot.catalogVersion(), snapshot.sourceSha256(), snapshot.contentSha256(),
                listCatalog(snapshot));
    }

    public <T> T withStablePublication(Supplier<T> action) {
        return withLock(publicationLock.readLock(), action);
    }

    public <T> T withExclusivePublication(Supplier<T> action) {
        return withLock(publicationLock.writeLock(), action);
    }

    private static <T> T withLock(Lock lock, Supplier<T> action) {
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    public record MetricCatalogEnvelope(
            String catalogVersion,
            String sourceSha256,
            String contentSha256,
            List<MetricCatalogEntry> metrics) { }

    private static String contentSha256(List<Definition> definitions) {
        try {
            byte[] canonical = definitions.toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to hash generated metric catalog", exception);
        }
    }

    public PreparedSnapshot prepareSnapshot(
            String catalogVersion,
            String sourceSha256,
            String contentSha256,
            List<MetricCatalogDocument> documents) {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        List<Definition> definitions = documents.stream()
                .map(MetricCatalogDocument::payload)
                .map(BackendMetricCatalog::bindableEntryPayload)
                .map(payload -> objectMapper.convertValue(payload, MetricCatalogEntry.class))
                .map(BackendMetricCatalog::definitionFromEntry)
                .toList();
        return new PreparedSnapshot(runtimeSnapshot(
                catalogVersion, sourceSha256, contentSha256, definitions));
    }

    /**
     * 管理侧（整表导入 / 字典编辑）会以 JSON 往返 payload，空串是"未设置"的合法写法——与 YAML 加载器
     * 对空枚举列的兜底（{@link #optionalEnumValue}）语义一致。Jackson 无法把 "" 强转成枚举，若不做归一
     * 会让整次发布 500；这里把空白枚举字段换成与 YAML 相同的缺省值，再交给 Jackson 绑定。
     */
    private static Map<String, Object> bindableEntryPayload(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return payload;
        }
        Map<String, Object> sanitized = new LinkedHashMap<>(payload);
        sanitized.put("status", enumFieldOr(payload.get("status"), "WAITING_SOURCE"));
        sanitized.put("implementationPriority",
                enumFieldOr(payload.get("implementationPriority"), "STANDARD"));
        sanitized.put("businessPriority", enumFieldOr(payload.get("businessPriority"), "MEDIUM"));
        sanitized.put("classification", enumFieldOr(payload.get("classification"), "NONE"));
        sanitized.put("governanceTier", enumFieldOr(payload.get("governanceTier"), "NONE"));
        sanitized.put("displayTier", enumFieldOr(payload.get("displayTier"), "NONE"));
        sanitized.put("targetStatus", enumFieldOr(payload.get("targetStatus"), "UNSET"));
        sanitized.put("thresholdOperator", enumFieldOr(payload.get("thresholdOperator"), "NONE"));
        return sanitized;
    }

    private static Object enumFieldOr(Object raw, String fallback) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return fallback;
        }
        return raw;
    }

    public void replaceSnapshot(PreparedSnapshot prepared) {
        if (prepared == null || prepared.snapshot == null) {
            throw new IllegalArgumentException("prepared metric catalog snapshot is required");
        }
        snapshotRef.set(prepared.snapshot);
    }

    private static Definition definitionFromEntry(MetricCatalogEntry entry) {
        return new Definition(
                entry.metricId(), entry.canonicalMetricId(), entry.canonicalName(), entry.displayName(),
                entry.instrumentDescription(),
                entry.dimensionName(), entry.subDimension(), entry.sourceSheet(), entry.semanticType(),
                MetricInstrument.valueOf(entry.instrument()), entry.unit(), entry.displayUnit(),
                entry.bucketsMs(), entry.percentiles(), entry.allowedTags(), entry.fixedTags(),
                entry.status(), entry.implementationPriority(), entry.businessPriority(),
                entry.definition(), entry.numerator(), entry.denominator(), entry.aggregation(),
                entry.dataPlane(), entry.dataSource(), entry.implementationMethod(), entry.collection(),
                entry.nativeSupport(), entry.securityLevel(), entry.classification(),
                entry.governanceTier(), entry.displayTier(), entry.target(), entry.targetStatus(),
                entry.thresholdOperator(), entry.warningThreshold(), entry.riskThreshold(),
                entry.direction(), entry.evidenceMode(), entry.freshnessSla(),
                entry.labelCoverageRequirement(), entry.responsibilityDomain(),
                entry.derivedSourceIds(), entry.derivedFormula(), entry.minimumSampleCount(),
                entry.legacyCanonicalNames(), entry.evidenceType(), entry.producerRef(),
                entry.sourceSignal(), entry.queryRef(), entry.testRef(), entry.dependencyOwner(),
                entry.missingContract());
    }

    public static final class PreparedSnapshot {
        private final RuntimeSnapshot snapshot;

        private PreparedSnapshot(RuntimeSnapshot snapshot) {
            this.snapshot = snapshot;
        }

        public MetricCatalogEnvelope envelope() {
            return BackendMetricCatalog.envelope(snapshot);
        }
    }

    /** Shared admission check; callers can reject client windows before touching source stores. */
    public void validateQueryWindow(Instant from, Instant to, String window) {
        validateQueryWindow(from, to, window, QueryWindow.STANDARD);
    }

    public void validateQueryWindow(Instant from, Instant to, String window, QueryWindow queryWindow) {
        if (from == null || to == null || from.isAfter(to)
                || Duration.between(from, to).compareTo(queryWindow.maximumRange) > 0) {
            throw new IllegalArgumentException("Metric query range is invalid or too large");
        }
        if (!QUERY_WINDOWS.contains(window) || (queryWindow == QueryWindow.DEMO_7D && !"5m".equals(window))) {
            throw new IllegalArgumentException("Metric query window is not available");
        }
    }

    public MetricQuery governQuery(
            String metricId,
            String callerCanonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> requestedTags) {
        return governQuery(metricId, callerCanonicalName, from, to, window, requestedTags, QueryWindow.STANDARD);
    }

    public MetricQuery governQuery(
            String metricId,
            String callerCanonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> requestedTags,
            QueryWindow queryWindow) {
        RuntimeSnapshot snapshot = snapshotRef.get();
        Definition requested = requireDefinition(snapshot, metricId);
        Definition canonical = requireDefinition(snapshot, requested.canonicalMetricId());
        if (callerCanonicalName != null && !callerCanonicalName.isBlank()
                && !physicalCanonicalNames(snapshot, canonical.id()).contains(callerCanonicalName)) {
            throw new IllegalArgumentException("Metric canonical name does not match catalog");
        }
        validateQueryWindow(from, to, window, queryWindow);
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

    private static Definition resolveByNameAndFixedTags(
            RuntimeSnapshot snapshot,
            String metricName,
            Map<String, String> attributes) {
        List<Definition> candidates = snapshot.definitions().stream()
                .filter(definition -> definition.id().equals(definition.canonicalMetricId()))
                .filter(definition -> physicalCanonicalNames(snapshot, definition.id()).contains(metricName))
                .filter(definition -> definition.fixedTags().entrySet().stream()
                        .allMatch(entry -> entry.getValue().equals(attributes.get(entry.getKey()))))
                .toList();
        if (candidates.size() != 1) {
            throw new IllegalArgumentException("Metric identity is absent or ambiguous in catalog");
        }
        return candidates.get(0);
    }

    private static Definition requireDefinition(RuntimeSnapshot snapshot, String metricId) {
        Definition definition = snapshot.byId().get(metricId);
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

    private static double unitScale(MetricInstrument instrument, String sourceUnit, String catalogUnit) {
        String source = normalizeUnit(sourceUnit);
        String target = normalizeUnit(catalogUnit);
        if (source.equals(target) || source.isBlank()) {
            if (source.isBlank() && "ms".equals(target)) {
                throw new IllegalArgumentException("Duration metric source unit is required");
            }
            return 1.0;
        }
        if ("s".equals(source) && "ms".equals(target)) {
            return 1_000.0;
        }
        // UCUM pure annotations count dimensionless entities. This is NOT a
        // token/unit alias and never authorizes names or instruments by itself.
        if (instrument == MetricInstrument.COUNTER
                && (("1".equals(target) && source.matches("\\{[a-z][a-z0-9_]*}"))
                        || ("1".equals(source) && target.matches("\\{[a-z][a-z0-9_]*}")))) {
            return 1.0;
        }
        throw new IllegalArgumentException("Metric source unit cannot be normalized to catalog unit");
    }

    private static String normalizeUnit(String unit) {
        String normalized = unit == null ? "" : unit.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "millisecond", "milliseconds" -> "ms";
            case "second", "seconds" -> "s";
            default -> normalized;
        };
    }

    private static void validateTagValue(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_TAG_VALUE_LENGTH
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Metric tag value is invalid");
        }
    }

    @SuppressWarnings("unchecked")
    private static CatalogData load() {
        try (InputStream input = new ClassPathResource(RESOURCE).getInputStream()) {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            Object raw = new Yaml(new SafeConstructor(options)).load(input);
            Map<String, Object> root = map(raw);
            if (!"READY".equals(String.valueOf(root.get("generation_status")))) {
                throw new IllegalStateException("Generated metric catalog is not ready");
            }
            if (!"2.0".equals(text(root, "schema_version"))) {
                throw new IllegalStateException("Generated metric catalog schema is unsupported");
            }
            List<Object> rows = (List<Object>) root.get("metrics");
            List<Definition> result = new ArrayList<>(rows.size());
            for (Object rowValue : rows) {
                Map<String, Object> row = map(rowValue);
                Set<String> allowed = new LinkedHashSet<>(stringList(row, "allowed_tags"));
                Map<String, String> fixed = new LinkedHashMap<>();
                map(row.get("fixed_tags")).forEach((key, value) -> fixed.put(key, String.valueOf(value)));
                result.add(new Definition(
                        text(row, "id"), text(row, "canonical_metric_id"),
                        text(row, "canonical_name"), text(row, "display_name"),
                        text(row, "instrument_description"),
                        text(row, "dimension"), textOrEmpty(row, "sub_dimension"),
                        text(row, "source_sheet"), text(row, "semantic_type"),
                        MetricInstrument.valueOf(text(row, "instrument")),
                        text(row, "unit"), textOrEmpty(row, "display_unit"),
                        doubleList(row, "buckets_ms"), doubleList(row, "percentiles"),
                        Set.copyOf(allowed), Map.copyOf(fixed),
                        enumValue(ImplementationStatus.class, text(row, "status")),
                        enumValue(ImplementationPriority.class, text(row, "implementation_priority")),
                        enumValue(BusinessPriority.class, text(row, "business_priority")),
                        text(row, "definition"),
                        textOrEmpty(row, "numerator"), textOrEmpty(row, "denominator"),
                        text(row, "aggregation"), text(row, "data_plane"), text(row, "data_source"),
                        textOrEmpty(row, "implementation_method"), textOrEmpty(row, "collection"),
                        textOrEmpty(row, "native_support"),
                        textOrEmpty(row, "security_level"),
                        metricClassification(presentText(row, "classification")),
                        optionalEnumValue(
                                GovernanceTier.class,
                                presentText(row, "governance_tier"),
                                GovernanceTier.NONE),
                        optionalEnumValue(
                                DisplayTier.class,
                                presentText(row, "display_tier"),
                                DisplayTier.NONE),
                        textOrEmpty(row, "target"),
                        enumValue(TargetStatus.class, text(row, "target_status")),
                        optionalEnumValue(
                                ThresholdOperator.class,
                                presentText(row, "threshold_operator"),
                                ThresholdOperator.NONE),
                        textOrEmpty(row, "warning_threshold"), textOrEmpty(row, "risk_threshold"),
                        textOrEmpty(row, "direction"), textOrEmpty(row, "evidence_mode"),
                        textOrEmpty(row, "freshness_sla"),
                        textOrEmpty(row, "label_coverage_requirement"),
                        textOrEmpty(row, "responsibility_domain"),
                        stringList(row, "derived_source_ids"), textOrEmpty(row, "derived_formula"),
                        integerOrNull(row, "minimum_sample_count"),
                        stringList(row, "legacy_canonical_names"),
                        textOrEmpty(row, "evidence_type"), textOrEmpty(row, "producer_ref"),
                        textOrEmpty(row, "source_signal"), textOrEmpty(row, "query_ref"),
                        textOrEmpty(row, "test_ref"), textOrEmpty(row, "dependency_owner"),
                        textOrEmpty(row, "missing_contract")));
            }
            Number declared = (Number) root.get("metric_count");
            if (declared.intValue() != result.size()) {
                throw new IllegalStateException("Generated metric catalog count mismatch");
            }
            return new CatalogData(
                    text(root, "catalog_version"),
                    text(root, "source_sha256"),
                    List.copyOf(result));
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

    private static String presentText(Map<String, Object> values, String key) {
        if (!values.containsKey(key)) {
            throw new IllegalStateException("Generated metric catalog field is missing: " + key);
        }
        return textOrEmpty(values, key).trim();
    }

    /** 宽松解析：字段可空（如 numerator/denominator），缺失返回空串。 */
    private static String textOrEmpty(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return "";
        }
        return String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalStateException("Generated metric catalog list is invalid: " + key);
        }
        return list.stream().map(String::valueOf).toList();
    }

    private static List<Double> doubleList(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalStateException("Generated metric catalog number list is invalid: " + key);
        }
        return list.stream()
                .map(item -> item instanceof Number number
                        ? number.doubleValue()
                        : Double.valueOf(String.valueOf(item)))
                .toList();
    }

    private static Integer integerOrNull(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return value instanceof Number number ? number.intValue() : Integer.valueOf(String.valueOf(value));
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Generated metric catalog enum is invalid: " + value, exception);
        }
    }

    private static <E extends Enum<E>> E optionalEnumValue(Class<E> type, String value, E fallback) {
        return value.isBlank() ? fallback : enumValue(type, value);
    }

    private static MetricClassification metricClassification(String value) {
        if (value.isBlank()) {
            return MetricClassification.NONE;
        }
        return switch (value) {
            case "通用安全围栏" -> MetricClassification.GENERAL_GUARDRAIL;
            case "共享安全治理" -> MetricClassification.SHARED_SECURITY_GOVERNANCE;
            case "业务合规判定器" -> MetricClassification.BUSINESS_COMPLIANCE_JUDGE;
            case "运行时授权控制" -> MetricClassification.RUNTIME_AUTHORIZATION_CONTROL;
            default -> throw new IllegalStateException("Generated metric classification is invalid: " + value);
        };
    }

    private record Definition(
            String id,
            String canonicalMetricId,
            String canonicalName,
            String displayName,
            String instrumentDescription,
            String dimension,
            String subDimension,
            String sourceSheet,
            String semanticType,
            MetricInstrument instrument,
            String unit,
            String displayUnit,
            List<Double> bucketsMs,
            List<Double> percentiles,
            Set<String> allowedTags,
            Map<String, String> fixedTags,
            ImplementationStatus status,
            ImplementationPriority implementationPriority,
            BusinessPriority businessPriority,
            String definition,
            String numerator,
            String denominator,
            String aggregation,
            String dataPlane,
            String dataSource,
            String implementationMethod,
            String collection,
            String nativeSupport,
            String securityLevel,
            MetricClassification classification,
            GovernanceTier governanceTier,
            DisplayTier displayTier,
            String target,
            TargetStatus targetStatus,
            ThresholdOperator thresholdOperator,
            String warningThreshold,
            String riskThreshold,
            String direction,
            String evidenceMode,
            String freshnessSla,
            String labelCoverageRequirement,
            String responsibilityDomain,
            List<String> derivedSourceIds,
            String derivedFormula,
            Integer minimumSampleCount,
            List<String> legacyCanonicalNames,
            String evidenceType,
            String producerRef,
            String sourceSignal,
            String queryRef,
            String testRef,
            String dependencyOwner,
            String missingContract) {

        private Definition {
            bucketsMs = List.copyOf(bucketsMs);
            percentiles = List.copyOf(percentiles);
            allowedTags = Set.copyOf(allowedTags);
            fixedTags = Map.copyOf(fixedTags);
            derivedSourceIds = List.copyOf(derivedSourceIds);
            legacyCanonicalNames = List.copyOf(legacyCanonicalNames);
        }
    }

    private record CatalogData(
            String catalogVersion,
            String sourceSha256,
            List<Definition> definitions) { }

    private record RuntimeSnapshot(
            String catalogVersion,
            String sourceSha256,
            String contentSha256,
            List<Definition> definitions,
            Map<String, Definition> byId) { }

    public enum ImplementationStatus {
        AVAILABLE,
        PROXY,
        ALIAS,
        WAITING_SOURCE,
        WAITING_EVALUATION,
        WAITING_EXTERNAL
    }

    public enum ImplementationPriority {
        STANDARD,
        LOW
    }

    public enum BusinessPriority {
        HIGH,
        MEDIUM,
        LOW
    }

    public enum MetricClassification {
        NONE,
        GENERAL_GUARDRAIL,
        SHARED_SECURITY_GOVERNANCE,
        BUSINESS_COMPLIANCE_JUDGE,
        RUNTIME_AUTHORIZATION_CONTROL
    }

    public enum GovernanceTier {
        NONE,
        CORE,
        DIAG,
        DERIVED
    }

    public enum DisplayTier {
        NONE,
        TOP_KPI,
        RISK_CHILD,
        GOVERNANCE_DRAWER,
        DERIVED_HIDDEN
    }

    public enum TargetStatus {
        ACTIVE,
        WAITING_SOURCE,
        DIRECTIONAL,
        UNSET
    }

    public enum ThresholdOperator {
        NONE,
        GTE,
        LTE,
        GT,
        LT
    }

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
            String displayUnit,
            ImplementationStatus status,
            Set<String> allowedTags,
            Map<String, String> fixedTags,
            TargetStatus targetStatus,
            ThresholdOperator thresholdOperator,
            String warningThreshold,
            String riskThreshold,
            String direction,
            String freshnessSla,
            List<String> derivedSourceIds,
            String derivedFormula,
            Integer minimumSampleCount) {

        public MetricDescriptor {
            allowedTags = Set.copyOf(allowedTags);
            fixedTags = Map.copyOf(fixedTags);
            derivedSourceIds = List.copyOf(derivedSourceIds);
        }

        public boolean requiresExternalSource() {
            return NON_REALTIME_STATUSES.contains(status);
        }

        public MetricDataStatus directoryDataStatus() {
            return switch (status) {
                case WAITING_SOURCE -> MetricDataStatus.WAITING_SOURCE;
                case WAITING_EVALUATION -> MetricDataStatus.WAITING_EVALUATION;
                case WAITING_EXTERNAL -> MetricDataStatus.WAITING_EXTERNAL;
                case AVAILABLE, PROXY, ALIAS -> null;
            };
        }
    }
}
