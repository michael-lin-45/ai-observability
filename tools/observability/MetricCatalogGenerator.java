import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Build-time generator for the governed AI Agent metric catalog.
 *
 * <p>The application never parses Excel at runtime. This source-file-mode tool uses only the
 * Java 17 standard library, reads literal source sheets from the approved workbook, validates the
 * 97 stable metric IDs (96 preserved plus the approved GM01 tool count) and writes deterministic YAML. D1-D7 are authoritative for metric
 * definitions; 指标主数据 supplies catalog metadata, while 指标字典 is used as an ID/projection
 * reconciliation view. Run from the repository root. Set {@code BANK_UI_REPO} when the
 * mobile bank UI is outside the default sibling directory:</p>
 *
 * <pre>
 * java "-Dfile.encoding=UTF-8" tools/observability/MetricCatalogGenerator.java \
 *   docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx \
 *   observability/backend/src/main/resources/observability/metric-catalog-v1.yaml
 * </pre>
 */
public final class MetricCatalogGenerator {

    private static final int EXPECTED_METRIC_COUNT = 101;
    /** Bump together with the workbook whenever a new SLO round seeds more threshold pairs. */
    private static final int SLO_SEEDED_METRIC_COUNT = 15;
    private static final String SCHEMA_VERSION = "2.0";
    private static final String CATALOG_VERSION = "2026-12-28.1";
    private static final String INSTRUMENT_DESCRIPTION_HEADER = "物理Instrument描述";

    private static final List<String> DIMENSION_SHEETS = List.of(
            "D1_用户交互",
            "D2_运行性能",
            "D3_Agent工具链",
            "D4_服务可靠性",
            "D5_模型知识质量",
            "D6_业务价值",
            "D7_安全观测治理");

    private static final Map<String, String> DIMENSION_NAMES = Map.of(
            "D1_用户交互", "用户使用与交互漏斗",
            "D2_运行性能", "Agent运行性能与资源效率",
            "D3_Agent工具链", "Agent执行与工具链",
            "D4_服务可靠性", "服务可靠性与外部依赖",
            "D5_模型知识质量", "模型、知识检索与回答质量",
            "D6_业务价值", "业务价值与转化",
            "D7_安全观测治理", "安全合规与观测治理");

    private static final String SEMANTIC_MAPPING_VERSION = "workbuddy-otel-genai-v2-2026-08-30";
    private static final Set<String> LOW_IMPLEMENTATION_PRIORITY_IDS = Set.of(
            "USG-014", "USG-015", "RUN-015", "RUN-016", "QLT-013", "QLT-016");
    private static final Path DEFAULT_EVIDENCE_PATH = Path.of(
            "tools", "observability", "metric-implementation-evidence.tsv");
    private static final String BANK_UI_REFERENCE_PREFIX = "../mobile-ai-bank-ui/";
    private static final List<String> EVIDENCE_HEADER = List.of(
            "metric_id",
            "implementation_status",
            "evidence_type",
            "producer_ref",
            "source_signal",
            "query_ref",
            "test_ref",
            "dependency_owner",
            "missing_contract");
    private static final Set<String> IMPLEMENTED_STATUSES = Set.of(
            "AVAILABLE", "PROXY", "ALIAS");
    private static final Set<String> WAITING_STATUSES = Set.of(
            "WAITING_SOURCE", "WAITING_EVALUATION", "WAITING_EXTERNAL");
    private static final Set<String> FORBIDDEN_TAG_KEYS = Set.of(
            "user_id", "user.id", "customer_id", "customer.id",
            "session_id", "session.id", "trace_id", "trace.id",
            "run_id", "run.id", "thread_id", "thread.id",
            "prompt", "response", "graph_state", "account_no", "card_no");
    private static final Map<String, List<String>> LEGACY_CANONICAL_NAMES = Map.ofEntries(
            Map.entry("QLT-021", List.of("ai.agent.feedback.thumb.up.rate")),
            Map.entry("QLT-022", List.of("ai.agent.feedback.thumb.down.rate")),
            Map.entry("BUS-002", List.of("ai.agent.handoff.total.count")),
            Map.entry("BUS-003", List.of("ai.agent.handoff.rate")),
            Map.entry("BUS-007", List.of("ai.agent.business.button.click.count")),
            Map.entry("BUS-008", List.of("ai.agent.business.button.click.rate")),
            Map.entry("GOV-001", List.of("ai.agent.security.intercept.count")),
            Map.entry("GOV-002", List.of("ai.agent.security.intercept.correct.rate")),
            Map.entry("GOV-003", List.of("ai.agent.security.intercept.false_positive.rate")),
            Map.entry("GOV-004", List.of("ai.agent.security.intercept.false_negative.rate")),
            Map.entry("GOV-005", List.of("ai.agent.security.pii.leakage.rate")),
            Map.entry("GOV-006", List.of("ai.agent.security.masking.success.rate")));
    private static final Pattern METRIC_ID_REFERENCE = Pattern.compile(
            "(?<![A-Z0-9])([A-Z]{3}-\\d{3})(?![A-Z0-9])");
    private static final Pattern MINIMUM_SAMPLE_COUNT = Pattern.compile(
            "(?:N|n|样本(?:数|量)?)\\s*(?:≥|>=|>|不少于)\\s*(\\d+)");
    private static final List<Double> DEFAULT_TIMER_BUCKETS_MS = List.of(
            5d, 10d, 25d, 50d, 100d, 200d, 500d, 1_000d, 2_000d,
            5_000d, 10_000d, 30_000d, 60_000d);
    private static final List<Double> DEFAULT_PERCENTILES = List.of(0.5d, 0.9d, 0.95d, 0.99d);

    private MetricCatalogGenerator() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 3) {
            throw new IllegalArgumentException(
                    "Usage: MetricCatalogGenerator <source.xlsx> [output.yaml] [implementation-evidence.tsv]");
        }
        Path workbookPath = Path.of(args[0]);
        Path outputPath = Path.of(args.length >= 2 ? args[1]
                : "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml");
        Path evidencePath = args.length == 3 ? Path.of(args[2]) : DEFAULT_EVIDENCE_PATH;
        Workbook workbook = Workbook.read(workbookPath);

        List<Map<String, String>> dictionaryRows = table(workbook.sheet("指标字典"));
        Map<String, Map<String, String>> dictionaryById = indexById(dictionaryRows);
        List<String> dictionaryIds = dictionaryRows.stream()
                .map(row -> value(row, "指标ID"))
                .filter(id -> !id.isBlank())
                .toList();
        require(dictionaryIds.size() == EXPECTED_METRIC_COUNT,
                "Expected " + EXPECTED_METRIC_COUNT + " dictionary rows, got " + dictionaryIds.size());
        require(new LinkedHashSet<>(dictionaryIds).size() == EXPECTED_METRIC_COUNT,
                "Dictionary metric IDs must be unique");
        Map<String, EvidenceRow> evidenceById = readEvidence(evidencePath, dictionaryIds);

        List<String> sourceIds = new ArrayList<>();
        Map<String, MetricSource> dimensionMetrics = new LinkedHashMap<>();
        for (String sheetName : DIMENSION_SHEETS) {
            for (Map<String, String> row : table(workbook.sheet(sheetName))) {
                String id = value(row, "指标ID");
                if (id.isBlank() || !dictionaryById.containsKey(id)) {
                    continue;
                }
                MetricSource prior = dimensionMetrics.put(id, new MetricSource(sheetName, row));
                require(prior == null, "Metric appears in multiple dimension sheets: " + id);
                sourceIds.add(id);
            }
        }
        require(dimensionMetrics.size() == EXPECTED_METRIC_COUNT,
                "D1-D7 must resolve all " + EXPECTED_METRIC_COUNT
                        + " dictionary IDs, got " + dimensionMetrics.size());
        require(new LinkedHashSet<>(sourceIds).equals(new LinkedHashSet<>(dictionaryIds)),
                "D1-D7 IDs must exactly match 指标字典 IDs");

        Map<String, Map<String, String>> masterById = indexById(table(workbook.sheet("指标主数据")));
        List<String> missingMasterIds = sourceIds.stream()
                .filter(id -> !masterById.containsKey(id))
                .toList();
        require(missingMasterIds.size() == 16
                        && missingMasterIds.stream().allMatch(id -> id.startsWith("GOV-")),
                "指标主数据 may omit only the 16 static GOV rows: " + missingMasterIds);

        List<Metric> metrics = new ArrayList<>();
        for (String id : sourceIds) {
            MetricSource source = dimensionMetrics.get(id);
            Map<String, String> dimension = source.row();
            Map<String, String> master = masterById.getOrDefault(id, Map.of());
            Map<String, String> dictionary = dictionaryById.get(id);
            EvidenceRow evidence = evidenceById.get(id);
            String implementationStatus = evidence.implementationStatus();
            boolean sessionCsat = "BUS-015".equals(id) && "AVAILABLE".equals(implementationStatus);
            // The workbook permits mean score or top-box rate. Stored session feedback uses top-box rate.
            String semanticType = sessionCsat ? "RATIO" : normalizeSemanticType(firstValue(dimension, dictionary, "指标类型"));
            String instrument = instrumentFor(semanticType);
            LinkedHashSet<String> allowedTags = parseTags(firstValue(dimension, dictionary, "关键切片"));
            LinkedHashMap<String, String> fixedTags = new LinkedHashMap<>();
            if (id.equals("RUN-011")) {
                allowedTags.add("gen_ai.token.type");
                fixedTags.put("gen_ai.token.type", "input");
            } else if (id.equals("RUN-012")) {
                allowedTags.add("gen_ai.token.type");
                fixedTags.put("gen_ai.token.type", "output");
            }

            String implementationPriority = LOW_IMPLEMENTATION_PRIORITY_IDS.contains(id) ? "LOW" : "STANDARD";
            List<Double> buckets = instrument.equals("TIMER") ? DEFAULT_TIMER_BUCKETS_MS : List.of();
            List<Double> percentiles = instrument.equals("TIMER") || instrument.equals("DISTRIBUTION_SUMMARY")
                    ? DEFAULT_PERCENTILES : List.of();
            String displayName = firstValue(dimension, dictionary, "指标名称");
            String canonicalName = firstValue(master, dictionary, "指标命名");
            String instrumentDescription = sessionCsat ? "已评价终态会话中满意会话的比例。"
                    : firstValue(master, dictionary, INSTRUMENT_DESCRIPTION_HEADER);
            require(!instrumentDescription.isBlank(),
                    "Missing physical Instrument description for " + id);
            String definition = firstValue(dimension, dictionary, "定义/口径");
            String numerator = sessionCsat ? "满意评价数" : firstValue(dimension, dictionary, "分子");
            String denominator = firstValue(dimension, dictionary, "分母");
            String aggregation = sessionCsat ? "Top-box Rate" : firstValue(dimension, dictionary, "聚合方式");
            String notes = firstValue(dimension, dictionary, "备注");
            String target = firstValue(dimension, dictionary, "目标/阈值");
            String warningThreshold = firstValue(dimension, dictionary, "预警阈值");
            String riskThreshold = firstValue(dimension, dictionary, "危险阈值");
            String direction = firstValue(dimension, dictionary, "指标方向");
            String dataPlane = firstValue(dimension, dictionary, "数据平面");
            String implementation = firstValue(master, dictionary, "实现方式");
            String nativeSupport = firstValue(master, dictionary, "原生支持判定");
            if (nativeSupport.isBlank()) {
                nativeSupport = "未核验";
            }
            String securityLevel = firstValue(master, dictionary, "脱敏/安全级别");
            if (securityLevel.isBlank()) {
                securityLevel = "内部";
            }
            String targetStatus = targetStatus(target, warningThreshold, riskThreshold);
            String thresholdOperator = thresholdOperator(
                    target, targetStatus, direction, warningThreshold, riskThreshold);
            String unit = normalizeUnit(firstValue(dimension, dictionary, "单位"));
            String displayUnit = sessionCsat ? "%" : firstValue(dimension, dictionary, "单位");

            String derivedFormula = derivedFormula(id, instrument, numerator, denominator, aggregation, notes);
            List<String> derivedSourceIds = derivedSourceIds(
                    id, definition, numerator, denominator, aggregation);

            metrics.add(new Metric(
                     id,
                     id,
                     displayName,
                     canonicalName,
                     instrumentDescription,
                     DIMENSION_NAMES.get(source.sheetName()),
                    firstValue(dimension, dictionary, "二级维度"),
                    source.sheetName(),
                    definition,
                    semanticType,
                    instrument,
                    unit,
                    displayUnit,
                    buckets,
                    percentiles,
                    List.copyOf(allowedTags),
                    Map.copyOf(fixedTags),
                    implementationStatus,
                    implementationPriority,
                    normalizeBusinessPriority(firstValue(dimension, dictionary, "优先级")),
                    numerator,
                    denominator,
                    aggregation,
                    dataPlane,
                    firstValue(master, dictionary, "数据来源"),
                    implementation,
                    collectionFor(id, source.sheetName(), implementation, dataPlane, derivedSourceIds),
                    nativeSupport,
                    securityLevel,
                    firstValue(dimension, dictionary, "指标分类"),
                    firstValue(dimension, dictionary, "治理层级"),
                    firstValue(dimension, dictionary, "展示层级"),
                    target,
                    targetStatus,
                    thresholdOperator,
                    warningThreshold,
                    riskThreshold,
                    direction,
                    evidenceMode(dataPlane, notes),
                    firstValue(dimension, dictionary, "实时性"),
                    firstValue(dimension, dictionary, "评估/标注要求"),
                    firstValue(dimension, master, dictionary, "责任域"),
                    derivedSourceIds,
                    derivedFormula,
                    minimumSampleCount(definition + " " + notes),
                    LEGACY_CANONICAL_NAMES.getOrDefault(id, List.of()),
                    evidence.evidenceType(),
                    evidence.producerRef(),
                    evidence.sourceSignal(),
                    evidence.queryRef(),
                    evidence.testRef(),
                    evidence.dependencyOwner(),
                    evidence.missingContract(),
                    SEMANTIC_MAPPING_VERSION));
        }

        validate(metrics);
        String checksum = sha256(workbookPath);
        String yaml = renderYaml(workbookPath.getFileName().toString(), checksum, metrics);
        Path parent = outputPath.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(outputPath, yaml, StandardCharsets.UTF_8);
        System.out.printf(Locale.ROOT, "Generated %d metrics, source SHA-256 %s%n", metrics.size(), checksum);
    }

    private static void validate(List<Metric> metrics) {
        require(metrics.size() == EXPECTED_METRIC_COUNT,
                "Generated metric count must be " + EXPECTED_METRIC_COUNT);
        require(metrics.stream().map(Metric::id).collect(Collectors.toSet()).size() == EXPECTED_METRIC_COUNT,
                "Generated IDs must be unique");
        Set<String> ids = metrics.stream().map(Metric::id).collect(Collectors.toSet());
        require(metrics.stream().allMatch(metric -> IMPLEMENTED_STATUSES.contains(metric.status())
                        || WAITING_STATUSES.contains(metric.status())),
                "Every metric must use a reviewed implementation status");
        require(metrics.stream().allMatch(metric -> metric.canonicalMetricId().equals(metric.id())),
                "Every V10 metric must be independently addressable by its stable ID");
        Map<String, Set<String>> currentNameOwners = metrics.stream().collect(Collectors.groupingBy(
                Metric::canonicalName,
                Collectors.mapping(Metric::id, Collectors.toSet())));
        Map<PhysicalInstrumentKey, String> descriptionsByInstrument = new LinkedHashMap<>();
        for (Metric metric : metrics) {
            require(!metric.instrumentDescription().isBlank(),
                    "Physical Instrument description must not be blank: " + metric.id());
            PhysicalInstrumentKey key = new PhysicalInstrumentKey(
                    metric.canonicalName(), metric.instrument(), metric.unit());
            String priorDescription = descriptionsByInstrument.putIfAbsent(key, metric.instrumentDescription());
            require(priorDescription == null || priorDescription.equals(metric.instrumentDescription()),
                    "Physical Instrument description conflict for " + key
                            + ": " + priorDescription + " vs " + metric.instrumentDescription());
            for (String legacyName : metric.legacyCanonicalNames()) {
                require(!legacyName.isBlank(), "Legacy canonical name must not be blank for " + metric.id());
                Set<String> owners = currentNameOwners.getOrDefault(legacyName, Set.of());
                require(owners.isEmpty() || owners.equals(Set.of(metric.id())),
                        "Legacy canonical name collides with current metric identity: "
                                + legacyName + " owners=" + owners + " legacyOwner=" + metric.id());
            }
        }
        Set<String> lowIds = metrics.stream()
                .filter(metric -> metric.implementationPriority().equals("LOW"))
                .map(Metric::id)
                .collect(Collectors.toSet());
        require(lowIds.equals(LOW_IMPLEMENTATION_PRIORITY_IDS),
                "Unexpected low implementation priority IDs: " + lowIds);
        Metric bus019 = metrics.stream().filter(metric -> metric.id().equals("BUS-019")).findFirst().orElseThrow();
        require(bus019.canonicalMetricId().equals("BUS-019"), "BUS-019 must not alias QLT-011");
        require(metric(metrics, "RUN-001").status().equals("AVAILABLE"),
                "RUN-001 must be available after real client timing events are integrated");
        require(metric(metrics, "QLT-003").status().equals("WAITING_EXTERNAL"),
                "QLT-003 must wait for the external labeled evaluation system");

        for (Metric metric : metrics) {
            for (String tag : metric.allowedTags()) {
                require(!FORBIDDEN_TAG_KEYS.contains(tag.toLowerCase(Locale.ROOT)),
                        "Forbidden high-cardinality tag " + tag + " for " + metric.id());
            }
            if (metric.instrument().equals("DERIVED") && metric.status().equals("AVAILABLE")) {
                require(!metric.derivedFormula().isBlank(),
                        "AVAILABLE derived metric lacks a governed formula: " + metric.id());
            }
        }

        List<Metric> security = metrics.stream().filter(metric -> metric.id().startsWith("GOV-")).toList();
        require(countBy(security, Metric::classification).equals(Map.of(
                        "通用安全围栏", 11L,
                        "共享安全治理", 3L,
                        "业务合规判定器", 1L,
                        "运行时授权控制", 1L)),
                "Unexpected D7 classification distribution");
        require(countBy(security, Metric::governanceTier).equals(Map.of(
                        "core", 10L, "diag", 5L, "derived", 1L)),
                "Unexpected D7 governance tier distribution");
        require(countBy(security, Metric::displayTier).equals(Map.of(
                        "top_kpi", 8L,
                        "risk_child", 3L,
                        "governance_drawer", 4L,
                        "derived_hidden", 1L)),
                "Unexpected D7 display tier distribution");
        List<String> gov002Sources = metric(metrics, "GOV-002").derivedSourceIds();
        require(gov002Sources.equals(List.of("GOV-004")),
                "GOV-002 must be derived only from GOV-004, got " + gov002Sources);

        validateSloThresholds(metrics);
    }

    /**
     * Guards the machine-readable SLO contract: pairs only, numeric only, directional only, and
     * never inverted (a HIGH_BAD metric whose risk bar sits below its warning bar can never fire).
     */
    private static void validateSloThresholds(List<Metric> metrics) {
        List<Metric> seeded = metrics.stream()
                .filter(metric -> !metric.warningThreshold().isBlank() || !metric.riskThreshold().isBlank())
                .toList();
        require(seeded.size() == SLO_SEEDED_METRIC_COUNT,
                "Expected " + SLO_SEEDED_METRIC_COUNT + " metrics with seeded SLO thresholds, got "
                        + seeded.size() + " -> " + seeded.stream().map(Metric::id).toList());
        for (Metric metric : seeded) {
            require(!metric.warningThreshold().isBlank() && !metric.riskThreshold().isBlank(),
                    "SLO thresholds must be filled as a pair: " + metric.id());
            Double warning = parseThresholdNumber(metric.warningThreshold());
            Double risk = parseThresholdNumber(metric.riskThreshold());
            require(warning != null && risk != null,
                    "SLO thresholds must be numeric for " + metric.id());
            require(metric.targetStatus().equals("ACTIVE"),
                    "SLO thresholds require target_status=ACTIVE for " + metric.id());
            require(!metric.thresholdOperator().isBlank(),
                    "SLO thresholds require a derived operator for " + metric.id());
            String normalized = nullToEmpty(metric.direction()).trim().toUpperCase(Locale.ROOT);
            boolean higherIsBetter = normalized.contains("越高越好") || normalized.startsWith("↑");
            boolean lowerIsBetter = normalized.contains("越低越好") || normalized.startsWith("↓");
            require(higherIsBetter || lowerIsBetter,
                    "SLO thresholds require a directional metric: " + metric.id()
                            + " direction=" + metric.direction());
            if (higherIsBetter) {
                require(risk <= warning,
                        "LOW_BAD metric must satisfy risk <= warning: " + metric.id()
                                + " warning=" + metric.warningThreshold()
                                + " risk=" + metric.riskThreshold());
            } else {
                require(risk >= warning,
                        "HIGH_BAD metric must satisfy risk >= warning: " + metric.id()
                                + " warning=" + metric.warningThreshold()
                                + " risk=" + metric.riskThreshold());
            }
        }
    }

    private static Metric metric(List<Metric> metrics, String id) {
        return metrics.stream().filter(metric -> metric.id().equals(id)).findFirst().orElseThrow();
    }

    private static Map<String, Long> countBy(
            List<Metric> metrics,
            Function<Metric, String> classifier) {
        return metrics.stream().collect(Collectors.groupingBy(classifier, TreeMap::new, Collectors.counting()));
    }

    private static String renderYaml(String sourceWorkbook, String checksum, List<Metric> metrics) {
        StringBuilder yaml = new StringBuilder(96_000);
        yaml.append("# Generated by tools/observability/MetricCatalogGenerator.java; do not edit by hand.\n");
        yaml.append("schema_version: ").append(quote(SCHEMA_VERSION)).append('\n');
        yaml.append("catalog_version: ").append(quote(CATALOG_VERSION)).append('\n');
        yaml.append("source_workbook: ").append(quote(sourceWorkbook)).append('\n');
        yaml.append("source_sha256: ").append(quote(checksum)).append('\n');
        yaml.append("semantic_mapping_version: ").append(quote(SEMANTIC_MAPPING_VERSION)).append('\n');
        yaml.append("generation_status: \"READY\"\n");
        yaml.append("fail_if_loaded: false\n");
        yaml.append("metric_count: ").append(EXPECTED_METRIC_COUNT).append('\n');
        yaml.append("metrics:\n");
        for (Metric metric : metrics) {
            yaml.append("  - id: ").append(quote(metric.id())).append('\n');
            yaml.append("    canonical_metric_id: ").append(quote(metric.canonicalMetricId())).append('\n');
            yaml.append("    display_name: ").append(quote(metric.displayName())).append('\n');
            yaml.append("    canonical_name: ").append(quote(metric.canonicalName())).append('\n');
            yaml.append("    instrument_description: ")
                    .append(quote(metric.instrumentDescription())).append('\n');
            yaml.append("    dimension: ").append(quote(metric.dimension())).append('\n');
            yaml.append("    sub_dimension: ").append(quote(metric.subDimension())).append('\n');
            yaml.append("    source_sheet: ").append(quote(metric.sourceSheet())).append('\n');
            yaml.append("    semantic_type: ").append(quote(metric.semanticType())).append('\n');
            yaml.append("    instrument: ").append(quote(metric.instrument())).append('\n');
            yaml.append("    unit: ").append(quote(metric.unit())).append('\n');
            yaml.append("    display_unit: ").append(quote(metric.displayUnit())).append('\n');
            yaml.append("    buckets_ms: ").append(numberList(metric.bucketsMs())).append('\n');
            yaml.append("    percentiles: ").append(numberList(metric.percentiles())).append('\n');
            yaml.append("    allowed_tags: ").append(stringList(metric.allowedTags())).append('\n');
            yaml.append("    fixed_tags:");
            if (metric.fixedTags().isEmpty()) {
                yaml.append(" {}\n");
            } else {
                yaml.append('\n');
                for (Map.Entry<String, String> entry : metric.fixedTags().entrySet()) {
                    yaml.append("      ").append(quote(entry.getKey())).append(": ")
                            .append(quote(entry.getValue())).append('\n');
                }
            }
            yaml.append("    status: ").append(quote(metric.status())).append('\n');
            yaml.append("    implementation_priority: ").append(quote(metric.implementationPriority())).append('\n');
            yaml.append("    business_priority: ").append(quote(metric.businessPriority())).append('\n');
            yaml.append("    definition: ").append(quote(metric.definition())).append('\n');
            yaml.append("    numerator: ").append(quote(metric.numerator())).append('\n');
            yaml.append("    denominator: ").append(quote(metric.denominator())).append('\n');
            yaml.append("    aggregation: ").append(quote(metric.aggregation())).append('\n');
            yaml.append("    data_plane: ").append(quote(metric.dataPlane())).append('\n');
            yaml.append("    data_source: ").append(quote(metric.dataSource())).append('\n');
            yaml.append("    implementation_method: ").append(quote(metric.implementationMethod())).append('\n');
            yaml.append("    collection: ").append(quote(metric.collection())).append('\n');
            yaml.append("    native_support: ").append(quote(metric.nativeSupport())).append('\n');
            yaml.append("    security_level: ").append(quote(metric.securityLevel())).append('\n');
            yaml.append("    classification: ").append(quote(metric.classification())).append('\n');
            yaml.append("    governance_tier: ").append(quote(metric.governanceTier())).append('\n');
            yaml.append("    display_tier: ").append(quote(metric.displayTier())).append('\n');
            yaml.append("    target: ").append(quote(metric.target())).append('\n');
            yaml.append("    target_status: ").append(quote(metric.targetStatus())).append('\n');
            yaml.append("    threshold_operator: ").append(quote(metric.thresholdOperator())).append('\n');
            yaml.append("    warning_threshold: ").append(quote(metric.warningThreshold())).append('\n');
            yaml.append("    risk_threshold: ").append(quote(metric.riskThreshold())).append('\n');
            yaml.append("    direction: ").append(quote(metric.direction())).append('\n');
            yaml.append("    evidence_mode: ").append(quote(metric.evidenceMode())).append('\n');
            yaml.append("    freshness_sla: ").append(quote(metric.freshnessSla())).append('\n');
            yaml.append("    label_coverage_requirement: ")
                    .append(quote(metric.labelCoverageRequirement())).append('\n');
            yaml.append("    responsibility_domain: ").append(quote(metric.responsibilityDomain())).append('\n');
            yaml.append("    derived_source_ids: ").append(stringList(metric.derivedSourceIds())).append('\n');
            yaml.append("    derived_formula: ").append(quote(metric.derivedFormula())).append('\n');
            yaml.append("    minimum_sample_count: ")
                    .append(metric.minimumSampleCount() == null ? "null" : metric.minimumSampleCount())
                    .append('\n');
            yaml.append("    legacy_canonical_names: ")
                    .append(stringList(metric.legacyCanonicalNames())).append('\n');
            yaml.append("    evidence_type: ").append(quote(metric.evidenceType())).append('\n');
            yaml.append("    producer_ref: ").append(quote(metric.producerRef())).append('\n');
            yaml.append("    source_signal: ").append(quote(metric.sourceSignal())).append('\n');
            yaml.append("    query_ref: ").append(quote(metric.queryRef())).append('\n');
            yaml.append("    test_ref: ").append(quote(metric.testRef())).append('\n');
            yaml.append("    dependency_owner: ").append(quote(metric.dependencyOwner())).append('\n');
            yaml.append("    missing_contract: ").append(quote(metric.missingContract())).append('\n');
            yaml.append("    semantic_mapping_version: ").append(quote(metric.semanticMappingVersion())).append('\n');
        }
        return yaml.toString();
    }

    private static Map<String, Map<String, String>> indexById(List<Map<String, String>> rows) {
        return rows.stream()
                .filter(row -> !value(row, "指标ID").isBlank())
                .collect(Collectors.toMap(
                        row -> value(row, "指标ID"),
                        Function.identity(),
                        (left, right) -> {
                            throw new IllegalStateException("Duplicate metric ID: " + value(left, "指标ID"));
                        },
                        LinkedHashMap::new));
    }

    private static List<Map<String, String>> table(List<List<String>> rows) {
        int headerIndex = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).contains("指标ID")) {
                headerIndex = i;
                break;
            }
        }
        require(headerIndex >= 0, "Sheet has no 指标ID header");
        List<String> headers = rows.get(headerIndex);
        List<Map<String, String>> result = new ArrayList<>();
        for (List<String> row : rows.subList(headerIndex + 1, rows.size())) {
            LinkedHashMap<String, String> mapped = new LinkedHashMap<>();
            for (int column = 0; column < headers.size(); column++) {
                String header = headers.get(column);
                if (header == null || header.isBlank()) {
                    continue;
                }
                mapped.put(header, column < row.size() ? nullToEmpty(row.get(column)).trim() : "");
            }
            if (mapped.values().stream().anyMatch(value -> !value.isBlank())) {
                result.add(mapped);
            }
        }
        return result;
    }

    private static LinkedHashSet<String> parseTags(String raw) {
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        if (raw == null || raw.isBlank() || raw.equals("-")) {
            return tags;
        }
        Arrays.stream(raw.split("[,，]"))
                .map(String::trim)
                .filter(value -> !value.isBlank() && !value.equals("-"))
                .forEach(tags::add);
        return tags;
    }

    private static String firstValue(Map<String, String> row, String... headers) {
        for (String header : headers) {
            String candidate = value(row, header);
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        return "";
    }

    private static String firstValue(
            Map<String, String> first,
            Map<String, String> second,
            String... headers) {
        String candidate = firstValue(first, headers);
        return candidate.isBlank() ? firstValue(second, headers) : candidate;
    }

    private static String firstValue(
            Map<String, String> first,
            Map<String, String> second,
            Map<String, String> third,
            String... headers) {
        String candidate = firstValue(first, headers);
        if (!candidate.isBlank()) {
            return candidate;
        }
        candidate = firstValue(second, headers);
        return candidate.isBlank() ? firstValue(third, headers) : candidate;
    }

    private static Map<String, EvidenceRow> readEvidence(
            Path evidencePath,
            List<String> expectedIds) throws IOException {
        require(Files.isRegularFile(evidencePath),
                "Implementation evidence manifest not found: " + evidencePath);
        List<String> lines = Files.readAllLines(evidencePath, StandardCharsets.UTF_8);
        require(!lines.isEmpty(), "Implementation evidence manifest is empty: " + evidencePath);
        require(Arrays.asList(lines.get(0).split("\\t", -1)).equals(EVIDENCE_HEADER),
                "Implementation evidence header must be: " + EVIDENCE_HEADER);

        Map<String, EvidenceRow> rows = new LinkedHashMap<>();
        for (int index = 1; index < lines.size(); index++) {
            if (lines.get(index).isBlank()) {
                continue;
            }
            String[] columns = lines.get(index).split("\\t", -1);
            require(columns.length == EVIDENCE_HEADER.size(),
                    "Evidence line " + (index + 1) + " has " + columns.length + " columns");
            EvidenceRow row = new EvidenceRow(
                    columns[0].strip(),
                    columns[1].strip(),
                    columns[2].strip(),
                    columns[3].strip(),
                    columns[4].strip(),
                    columns[5].strip(),
                    columns[6].strip(),
                    columns[7].strip(),
                    columns[8].strip());
            require(!row.metricId().isBlank(), "Evidence metric_id is blank at line " + (index + 1));
            require(rows.put(row.metricId(), row) == null,
                    "Duplicate evidence row for metric ID: " + row.metricId());
        }

        Set<String> expected = new LinkedHashSet<>(expectedIds);
        Set<String> actual = new LinkedHashSet<>(rows.keySet());
        Set<String> missing = new LinkedHashSet<>(expected);
        missing.removeAll(actual);
        Set<String> unknown = new LinkedHashSet<>(actual);
        unknown.removeAll(expected);
        require(missing.isEmpty() && unknown.isEmpty(),
                "Implementation evidence IDs must exactly match the catalog; missing="
                        + missing + " unknown=" + unknown);

        for (EvidenceRow row : rows.values()) {
            require(IMPLEMENTED_STATUSES.contains(row.implementationStatus())
                            || WAITING_STATUSES.contains(row.implementationStatus()),
                    "Unknown implementation status for " + row.metricId()
                            + ": " + row.implementationStatus());
            if (IMPLEMENTED_STATUSES.contains(row.implementationStatus())) {
                require(!row.evidenceType().isBlank(),
                        "Implemented metric lacks evidence_type: " + row.metricId());
                require(!row.producerRef().isBlank(),
                        "Implemented metric lacks producer_ref: " + row.metricId());
                require(!row.sourceSignal().isBlank(),
                        "Implemented metric lacks source_signal: " + row.metricId());
                require(!row.queryRef().isBlank(),
                        "Implemented metric lacks query_ref: " + row.metricId());
                require(!row.testRef().isBlank(),
                        "Implemented metric lacks test_ref: " + row.metricId());
                validateReferences(row.metricId(), "producer_ref", row.producerRef());
                validateReferences(row.metricId(), "query_ref", row.queryRef());
                validateReferences(row.metricId(), "test_ref", row.testRef());
                Matcher sourceMatcher = METRIC_ID_REFERENCE.matcher(row.sourceSignal());
                while (sourceMatcher.find()) {
                    String sourceId = sourceMatcher.group(1);
                    if (sourceId.equals(row.metricId())) {
                        continue;
                    }
                    EvidenceRow source = rows.get(sourceId);
                    require(source != null,
                            "Implemented metric " + row.metricId()
                                    + " references unknown source metric " + sourceId);
                    require(IMPLEMENTED_STATUSES.contains(source.implementationStatus()),
                            "Implemented metric " + row.metricId()
                                    + " depends on non-implemented source " + sourceId
                                    + " status=" + source.implementationStatus());
                }
            } else {
                require(!row.dependencyOwner().isBlank(),
                        "Waiting metric lacks dependency_owner: " + row.metricId());
                require(!row.missingContract().isBlank(),
                        "Waiting metric lacks missing_contract: " + row.metricId());
            }
        }
        return Map.copyOf(rows);
    }

    private static void validateReferences(String metricId, String kind, String references) {
        for (String reference : references.split(";")) {
            String pathText = reference.strip().split("#", 2)[0];
            require(!pathText.isBlank() && referenceExists(pathText),
                    kind + " does not exist for " + metricId + ": " + reference);
        }
    }

    private static boolean referenceExists(String reference) {
        // Catalog 2026-12-12.1 pins the logical producer name before the shared-module move.
        // Never let a stale copy at the former Spring location satisfy RUN-008.
        if (reference.equals("src/main/java/com/mobileagent/app/rag/RagPipeline.java")) {
            reference = "demo/shared/bank-products/" + reference;
        }
        String configuredUiRoot = System.getenv("BANK_UI_REPO");
        Path bank = Path.of(System.getenv().getOrDefault("BANK_SOURCE_ROOT", ".")).toAbsolutePath().normalize();
        if (!reference.startsWith(BANK_UI_REFERENCE_PREFIX)) {
            Path base = reference.startsWith("src/") ? bank.resolve("demo/mobile-bank-spring-ai")
                    : reference.startsWith("demo/") ? bank : Path.of("").toAbsolutePath().normalize();
            Path source = base.resolve(reference).normalize();
            return source.startsWith(base) && Files.isRegularFile(source);
        }
        Path uiRoot = Path.of(configuredUiRoot == null || configuredUiRoot.isBlank()
                ? bank.resolve("demo/mobile-bank-ui").toString() : configuredUiRoot).toAbsolutePath().normalize();
        Path target = uiRoot.resolve(reference.substring(BANK_UI_REFERENCE_PREFIX.length())).normalize();
        return target.startsWith(uiRoot) && Files.exists(target);
    }

    private static String collectionFor(
            String metricId,
            String sourceSheet,
            String implementation,
            String dataPlane,
            List<String> derivedSourceIds) {
        String governedCollection = switch (metricId) {
            case "BUS-001" -> "BankControllerKeywordHandoff";
            case "QLT-021", "QLT-022", "QLT-023", "QLT-031" -> "AnswerPresentedEvent + AnswerFeedbackEvent";
            case "BUS-021" -> "TerminalSession + SessionRating";
            case "RUN-016" -> "SettledTurnPush";
            case "QLT-027" -> "QuestionSubmitEvent + TurnOutcomeEvent";
            case "BUS-002", "BUS-003", "BUS-022", "BUS-023" -> "TurnOutcomeEvent";
            case "BUS-007", "BUS-008" -> "SuggestionImpressionEvent + SuggestionClickEvent";
            case "BUS-009", "BUS-018" -> "ResultCardEvent + BusinessFlowStartedEvent";
            case "BUS-012" -> "BusinessFlowStartedEvent + BusinessFlowCompletedEvent";
            case "BUS-017" -> "ResultCardImpressionEvent + ResultCardClickEvent";
            case "RUN-014" -> "PrometheusRecordingRule(RUN-011,RUN-012)";
            case "RUN-024" -> "PrometheusRecordingRule(RUN-014,REL-016)";
            case "REL-005" -> "TurnLifecycleMetrics + PrometheusRecordingRule";
            case "REL-018" -> "LlmCallLifecycleMetrics + PrometheusRecordingRule";
            default -> "";
        };
        if (!governedCollection.isBlank()) {
            return governedCollection;
        }
        if (implementation.contains("派生计算") && !derivedSourceIds.isEmpty()) {
            return "DerivedMetric(" + String.join(",", derivedSourceIds) + ")";
        }
        if (implementation.contains("离线评估") || dataPlane.contains("Offline Evaluation")) {
            return "EvaluationLabelEvent";
        }
        if (implementation.contains("周边系统")) {
            return "ExternalBusinessEventAdapter";
        }
        return switch (sourceSheet) {
            case "D1_用户交互" -> "FrontendBusinessEvent + SessionEvent";
            case "D2_运行性能" -> "Spring AI Observation + OTel + FrontendTimingEvent";
            case "D3_Agent工具链" -> "AgentSpanEvent + ToolExecutionEvent";
            case "D4_服务可靠性" -> "ReliabilityEvent + OTel";
            case "D5_模型知识质量" -> "EvaluationLabelEvent + RagRetrievalEvent + FeedbackEvent";
            case "D6_业务价值" -> "FrontendBusinessEvent + SessionEvent + BusinessResultEvent";
            case "D7_安全观测治理" -> "SecurityDecisionEvent + RedactionEvent + AuditEvent";
            default -> throw new IllegalStateException("Unknown source sheet: " + sourceSheet);
        };
    }

    /**
     * A structured SLO pair (both numeric columns present and parseable) always wins over the
     * descriptive text: the text column is a human note, not the machine-readable contract.
     */
    private static String targetStatus(String target, String warningThreshold, String riskThreshold) {
        if (hasThresholdPair(warningThreshold, riskThreshold)) {
            return "ACTIVE";
        }
        if (target.isBlank()) {
            return "UNSET";
        }
        if (target.contains("【WAITING_SOURCE")) {
            return "WAITING_SOURCE";
        }
        if (target.contains("【方向性目标")) {
            return "DIRECTIONAL";
        }
        if (target.contains("待按") || target.contains("待设定") || target.contains("待评审")) {
            return "WAITING_SOURCE";
        }
        return "ACTIVE";
    }

    /**
     * Emits the comparison operator that describes how the target is phrased, matching
     * {@code MetricThresholdEvaluator.direction(String, ThresholdOperator)}: "越高越好" means the
     * goal reads "≥ X" (GTE), "越低越好" means "≤ X" (LTE). Only when shape cannot be derived from
     * the declared direction do we fall back to scraping the descriptive text.
     */
    private static String thresholdOperator(
            String target,
            String status,
            String direction,
            String warningThreshold,
            String riskThreshold) {
        if (!status.equals("ACTIVE")) {
            return "";
        }
        if (hasThresholdPair(warningThreshold, riskThreshold)) {
            String normalized = nullToEmpty(direction).trim().toUpperCase(Locale.ROOT);
            if (normalized.contains("越高越好") || normalized.startsWith("↑")
                    || normalized.contains("LOW_BAD")) {
                return "GTE";
            }
            if (normalized.contains("越低越好") || normalized.startsWith("↓")
                    || normalized.contains("HIGH_BAD")) {
                return "LTE";
            }
            return "";
        }
        if (target.contains("≥") || target.contains(">=")) {
            return "GTE";
        }
        if (target.contains("≤") || target.contains("<=")) {
            return "LTE";
        }
        if (target.contains(">")) {
            return "GT";
        }
        if (target.contains("<")) {
            return "LT";
        }
        return "";
    }

    private static boolean hasThresholdPair(String warningThreshold, String riskThreshold) {
        return parseThresholdNumber(warningThreshold) != null && parseThresholdNumber(riskThreshold) != null;
    }

    /** Mirrors the runtime parser so the generated catalogue never claims a value it cannot bind. */
    private static Double parseThresholdNumber(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().replace(",", "");
        boolean percent = value.endsWith("%");
        if (percent) {
            value = value.substring(0, value.length() - 1).trim();
        }
        try {
            double parsed = Double.parseDouble(value);
            return percent ? parsed / 100.0 : parsed;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String evidenceMode(String dataPlane, String notes) {
        String normalized = notes.toLowerCase(Locale.ROOT);
        boolean online = normalized.contains("online_observed");
        boolean offline = normalized.contains("offline_confirmed");
        if (online && offline) {
            return "online_observed+offline_confirmed";
        }
        if (offline || dataPlane.contains("Offline Evaluation")) {
            return "offline_confirmed";
        }
        return "online_observed";
    }

    private static List<String> derivedSourceIds(String id, String... values) {
        if (id.equals("GOV-002")) {
            return List.of("GOV-004");
        }
        // BUS-003 is evaluated from the same terminal-outcome event stream as
        // BUS-002; keep it as a direct projection so a stale/partial source
        // cannot be silently treated as a generic derived metric.
        // RUN-024/REL-005/AGT-002 keep empty derived_source_ids: generic RATIO would
        // divide timer duration by a counter. Tagged SQL fallback is RecordingRuleDerivedQuery.
        if (id.equals("BUS-003") || id.equals("BUS-023") || id.equals("BUS-008") || id.equals("RUN-024") || id.equals("REL-005") || id.equals("AGT-002")) {
            return List.of();
        }
        LinkedHashSet<String> references = new LinkedHashSet<>();
        for (String value : values) {
            Matcher matcher = METRIC_ID_REFERENCE.matcher(nullToEmpty(value));
            while (matcher.find()) {
                if (!matcher.group().equals(id)) {
                    references.add(matcher.group());
                }
            }
        }
        return List.copyOf(references);
    }

    private static String derivedFormula(
            String id,
            String instrument,
            String numerator,
            String denominator,
            String aggregation,
            String notes) {
        if (id.equals("GOV-002")) {
            return "1 - GOV-004";
        }
        if (!numerator.isBlank() && !denominator.isBlank()) {
            return "(" + numerator + ") / (" + denominator + ")";
        }
        if (instrument.equals("DERIVED")) {
            return !aggregation.isBlank() ? aggregation : notes;
        }
        return "";
    }

    private static Integer minimumSampleCount(String text) {
        Matcher matcher = MINIMUM_SAMPLE_COUNT.matcher(nullToEmpty(text));
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    private static String normalizeSemanticType(String type) {
        return switch (type) {
            case "计数" -> "COUNT";
            case "去重计数" -> "DISTINCT_COUNT";
            case "Gauge" -> "GAUGE";
            case "耗时分布" -> "DURATION";
            case "比率", "派生比率" -> "RATIO";
            case "速率" -> "RATE";
            case "质量评分" -> "SCORE";
            case "派生", "派生分布" -> "DERIVED";
            default -> throw new IllegalStateException("Unknown workbook metric type: " + type);
        };
    }

    private static String instrumentFor(String semanticType) {
        return switch (semanticType) {
            case "COUNT" -> "COUNTER";
            case "GAUGE" -> "GAUGE";
            case "DURATION" -> "TIMER";
            case "SCORE" -> "DISTRIBUTION_SUMMARY";
            default -> "DERIVED";
        };
    }

    private static String normalizeBusinessPriority(String priority) {
        return switch (priority) {
            case "高" -> "HIGH";
            case "中" -> "MEDIUM";
            case "低" -> "LOW";
            default -> throw new IllegalStateException("Unknown business priority: " + priority);
        };
    }

    private static String normalizeUnit(String unit) {
        return switch (unit) {
            case "%", "分或%", "分数" -> "1";
            case "毫秒", "毫秒/分钟" -> "ms";
            case "Token", "Token/任务", "Token/轮", "token/轮" -> "{token}";
            case "req/s" -> "{request}/s";
            case "人" -> "{user}";
            case "会话" -> "{session}";
            case "次", "次/人", "个" -> "1";
            default -> unit;
        };
    }

    private static String value(Map<String, String> row, String key) {
        return value(row, key, "");
    }

    private static String value(Map<String, String> row, String key, String fallback) {
        String value = nullToEmpty(row.get(key)).trim();
        return value.isBlank()
                || value.equals("-")
                || value.equals("—")
                || value.matches("#(?:REF!|DIV/0!|VALUE!|NAME\\?|N/A)")
                ? fallback
                : value;
    }

    private static String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(path)));
    }

    private static String quote(String value) {
        String escaped = nullToEmpty(value)
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n");
        return "\"" + escaped + "\"";
    }

    private static String stringList(List<String> values) {
        return values.stream().map(MetricCatalogGenerator::quote).collect(Collectors.joining(", ", "[", "]"));
    }

    private static String numberList(List<Double> values) {
        return values.stream()
                .map(value -> value % 1d == 0d ? Long.toString(value.longValue()) : Double.toString(value))
                .collect(Collectors.joining(", ", "[", "]"));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private record MetricSource(String sheetName, Map<String, String> row) {
    }

    private record EvidenceRow(
            String metricId,
            String implementationStatus,
            String evidenceType,
            String producerRef,
            String sourceSignal,
            String queryRef,
            String testRef,
            String dependencyOwner,
            String missingContract) {
    }

    private record Metric(
            String id,
            String canonicalMetricId,
            String displayName,
            String canonicalName,
            String instrumentDescription,
            String dimension,
            String subDimension,
            String sourceSheet,
            String definition,
            String semanticType,
            String instrument,
            String unit,
            String displayUnit,
            List<Double> bucketsMs,
            List<Double> percentiles,
            List<String> allowedTags,
            Map<String, String> fixedTags,
            String status,
            String implementationPriority,
            String businessPriority,
            String numerator,
            String denominator,
            String aggregation,
            String dataPlane,
            String dataSource,
            String implementationMethod,
            String collection,
            String nativeSupport,
            String securityLevel,
            String classification,
            String governanceTier,
            String displayTier,
            String target,
            String targetStatus,
            String thresholdOperator,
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
            String missingContract,
            String semanticMappingVersion) {
    }

    private record PhysicalInstrumentKey(String canonicalName, String instrument, String unit) {
    }

    private record Workbook(Map<String, List<List<String>>> sheets) {

        List<List<String>> sheet(String name) {
            List<List<String>> rows = sheets.get(name);
            if (rows == null) {
                throw new IllegalStateException("Workbook sheet not found: " + name + "; available=" + sheets.keySet());
            }
            return rows;
        }

        static Workbook read(Path path) throws Exception {
            try (ZipFile zip = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
                List<String> sharedStrings = readSharedStrings(zip);
                Map<String, String> relationshipTargets = readRelationships(zip);
                Document workbookXml = parse(requiredEntry(zip, "xl/workbook.xml"));
                LinkedHashMap<String, List<List<String>>> sheets = new LinkedHashMap<>();
                NodeList sheetNodes = workbookXml.getElementsByTagNameNS("*", "sheet");
                for (int i = 0; i < sheetNodes.getLength(); i++) {
                    Element sheet = (Element) sheetNodes.item(i);
                    String name = sheet.getAttribute("name");
                    String relationshipId = sheet.getAttributeNS(
                            "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
                    String target = relationshipTargets.get(relationshipId);
                    require(target != null, "Missing worksheet relationship for " + name);
                    sheets.put(name, readSheet(zip, target, sharedStrings));
                }
                return new Workbook(Map.copyOf(sheets));
            }
        }

        private static List<String> readSharedStrings(ZipFile zip) throws Exception {
            ZipEntry entry = zip.getEntry("xl/sharedStrings.xml");
            if (entry == null) {
                return List.of();
            }
            Document document = parse(zip.getInputStream(entry));
            NodeList items = document.getElementsByTagNameNS("*", "si");
            List<String> strings = new ArrayList<>(items.getLength());
            for (int i = 0; i < items.getLength(); i++) {
                NodeList textNodes = ((Element) items.item(i)).getElementsByTagNameNS("*", "t");
                StringBuilder text = new StringBuilder();
                for (int j = 0; j < textNodes.getLength(); j++) {
                    text.append(textNodes.item(j).getTextContent());
                }
                strings.add(text.toString());
            }
            return strings;
        }

        private static Map<String, String> readRelationships(ZipFile zip) throws Exception {
            Document document = parse(requiredEntry(zip, "xl/_rels/workbook.xml.rels"));
            NodeList relationships = document.getElementsByTagNameNS("*", "Relationship");
            Map<String, String> targets = new LinkedHashMap<>();
            for (int i = 0; i < relationships.getLength(); i++) {
                Element relationship = (Element) relationships.item(i);
                String target = relationship.getAttribute("Target").replace('\\', '/');
                if (target.startsWith("/")) {
                    target = target.substring(1);
                } else if (!target.startsWith("xl/")) {
                    target = "xl/" + target;
                }
                targets.put(relationship.getAttribute("Id"), target);
            }
            return targets;
        }

        private static List<List<String>> readSheet(
                ZipFile zip,
                String entryName,
                List<String> sharedStrings) throws Exception {
            Document document = parse(requiredEntry(zip, entryName));
            NodeList rowNodes = document.getElementsByTagNameNS("*", "row");
            List<List<String>> rows = new ArrayList<>(rowNodes.getLength());
            for (int i = 0; i < rowNodes.getLength(); i++) {
                Element rowElement = (Element) rowNodes.item(i);
                NodeList cellNodes = rowElement.getElementsByTagNameNS("*", "c");
                List<String> row = new ArrayList<>();
                for (int j = 0; j < cellNodes.getLength(); j++) {
                    Element cell = (Element) cellNodes.item(j);
                    int column = columnIndex(cell.getAttribute("r"));
                    while (row.size() <= column) {
                        row.add("");
                    }
                    row.set(column, cellValue(cell, sharedStrings));
                }
                rows.add(row);
            }
            return rows;
        }

        private static String cellValue(Element cell, List<String> sharedStrings) {
            String type = cell.getAttribute("t");
            if (type.equals("inlineStr")) {
                NodeList textNodes = cell.getElementsByTagNameNS("*", "t");
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < textNodes.getLength(); i++) {
                    text.append(textNodes.item(i).getTextContent());
                }
                return text.toString();
            }
            NodeList values = cell.getElementsByTagNameNS("*", "v");
            if (values.getLength() == 0) {
                return "";
            }
            String raw = values.item(0).getTextContent();
            if (type.equals("s")) {
                int index = Integer.parseInt(raw);
                return index >= 0 && index < sharedStrings.size() ? sharedStrings.get(index) : "";
            }
            if (type.equals("b")) {
                return raw.equals("1") ? "true" : "false";
            }
            return raw;
        }

        private static int columnIndex(String reference) {
            int index = 0;
            int position = 0;
            while (position < reference.length() && Character.isLetter(reference.charAt(position))) {
                index = index * 26 + Character.toUpperCase(reference.charAt(position)) - 'A' + 1;
                position++;
            }
            return Math.max(0, index - 1);
        }

        private static InputStream requiredEntry(ZipFile zip, String name) throws IOException {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                throw new IOException("XLSX entry not found: " + name);
            }
            return zip.getInputStream(entry);
        }

        private static Document parse(InputStream input) throws Exception {
            try (InputStream stream = input) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
                return factory.newDocumentBuilder().parse(stream);
            }
        }
    }
}
