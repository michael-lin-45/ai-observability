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
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Build-time generator for the governed AI Agent metric catalog.
 *
 * <p>The application never parses Excel at runtime. This source-file-mode tool uses only the
 * Java 17 standard library, reads literal source sheets from the approved workbook, validates the
 * 84 stable metric IDs and writes deterministic YAML. Run from the repository root:</p>
 *
 * <pre>
 * java "-Dfile.encoding=UTF-8" tools/observability/MetricCatalogGenerator.java \
 *   docs/specs/AI_Agent可观测指标体系_整合_0819+安全-落地修订0825.xlsx \
 *   src/main/resources/observability/metric-catalog-v1.yaml
 * </pre>
 */
public final class MetricCatalogGenerator {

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

    private static final String SEMANTIC_MAPPING_VERSION = "workbuddy-otel-genai-v1-2026-08-25";
    private static final List<Double> DEFAULT_TIMER_BUCKETS_MS = List.of(
            5d, 10d, 25d, 50d, 100d, 200d, 500d, 1_000d, 2_000d,
            5_000d, 10_000d, 30_000d, 60_000d);
    private static final List<Double> DEFAULT_PERCENTILES = List.of(0.5d, 0.9d, 0.95d, 0.99d);

    private MetricCatalogGenerator() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: MetricCatalogGenerator <source.xlsx> <output.yaml>");
        }
        Path workbookPath = Path.of(args[0]);
        Path outputPath = Path.of(args[1]);
        Workbook workbook = Workbook.read(workbookPath);

        List<String> dictionaryIds = table(workbook.sheet("指标字典")).stream()
                .map(row -> value(row, "指标ID"))
                .filter(id -> !id.isBlank())
                .toList();
        require(dictionaryIds.size() == 84, "Expected 84 dictionary rows, got " + dictionaryIds.size());
        require(new LinkedHashSet<>(dictionaryIds).size() == 84, "Dictionary metric IDs must be unique");

        Map<String, MetricSource> dimensionMetrics = new LinkedHashMap<>();
        for (String sheetName : DIMENSION_SHEETS) {
            for (Map<String, String> row : table(workbook.sheet(sheetName))) {
                String id = value(row, "指标ID");
                if (!dictionaryIds.contains(id)) {
                    continue;
                }
                MetricSource prior = dimensionMetrics.put(id, new MetricSource(sheetName, row));
                require(prior == null, "Metric appears in multiple dimension sheets: " + id);
            }
        }
        require(dimensionMetrics.size() == 84,
                "Dimension views must resolve all 84 dictionary IDs, got " + dimensionMetrics.size());

        Map<String, Map<String, String>> masterById = indexById(table(workbook.sheet("指标主数据")));
        Map<String, Map<String, String>> statusById = indexById(table(workbook.sheet("落地状态_0825")));
        require(statusById.keySet().containsAll(dictionaryIds), "Landing status sheet is missing dictionary IDs");

        List<Metric> metrics = new ArrayList<>();
        for (String id : dictionaryIds) {
            MetricSource source = dimensionMetrics.get(id);
            Map<String, String> dimension = source.row();
            Map<String, String> master = masterById.getOrDefault(id, Map.of());
            Map<String, String> status = statusById.get(id);
            String semanticType = normalizeSemanticType(value(dimension, "指标类型"));
            String instrument = instrumentFor(semanticType);
            LinkedHashSet<String> allowedTags = parseTags(value(dimension, "关键切片"));
            LinkedHashMap<String, String> fixedTags = new LinkedHashMap<>();
            if (id.equals("RUN-011")) {
                allowedTags.add("gen_ai.token.type");
                fixedTags.put("gen_ai.token.type", "input");
            } else if (id.equals("RUN-012")) {
                allowedTags.add("gen_ai.token.type");
                fixedTags.put("gen_ai.token.type", "output");
            }

            String canonicalMetricId = id.equals("BUS-019") ? "QLT-011" : id;
            String implementationStatus = normalizeStatus(value(status, "实现状态"));
            String implementationPriority = value(status, "一期实现优先级").equals("低") ? "LOW" : "STANDARD";
            List<Double> buckets = instrument.equals("TIMER") ? DEFAULT_TIMER_BUCKETS_MS : List.of();
            List<Double> percentiles = instrument.equals("TIMER") || instrument.equals("DISTRIBUTION_SUMMARY")
                    ? DEFAULT_PERCENTILES : List.of();

            metrics.add(new Metric(
                    id,
                    canonicalMetricId,
                    value(status, "指标名称"),
                    value(status, "落地标准名"),
                    DIMENSION_NAMES.get(source.sheetName()),
                    value(dimension, "二级维度"),
                    value(dimension, "定义/口径"),
                    semanticType,
                    instrument,
                    normalizeUnit(value(dimension, "单位")),
                    value(dimension, "单位"),
                    buckets,
                    percentiles,
                    List.copyOf(allowedTags),
                    Map.copyOf(fixedTags),
                    implementationStatus,
                    implementationPriority,
                    normalizeBusinessPriority(value(status, "业务优先级")),
                    value(dimension, "分子"),
                    value(dimension, "分母"),
                    value(dimension, "聚合方式"),
                    value(dimension, "数据平面"),
                    value(master, "数据来源", value(status, "采集/事件")),
                    value(status, "采集/事件"),
                    value(master, "原生支持判定", "未核验"),
                    value(master, "脱敏/安全级别", "内部"),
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
        require(metrics.size() == 84, "Generated metric count must be 84");
        require(metrics.stream().map(Metric::id).collect(Collectors.toSet()).size() == 84,
                "Generated IDs must be unique");
        Map<String, Long> statuses = metrics.stream()
                .collect(Collectors.groupingBy(Metric::status, TreeMap::new, Collectors.counting()));
        Map<String, Long> expected = Map.of(
                "AVAILABLE", 58L,
                "PROXY", 1L,
                "ALIAS", 1L,
                "WAITING_EVALUATION", 17L,
                "WAITING_EXTERNAL", 7L);
        require(statuses.equals(expected), "Unexpected implementation status distribution: " + statuses);
        Set<String> lowIds = metrics.stream()
                .filter(metric -> metric.implementationPriority().equals("LOW"))
                .map(Metric::id)
                .collect(Collectors.toSet());
        require(lowIds.equals(Set.of("USG-014", "USG-015", "RUN-015", "RUN-016", "QLT-013", "QLT-016")),
                "Unexpected low implementation priority IDs: " + lowIds);
        Metric bus019 = metrics.stream().filter(metric -> metric.id().equals("BUS-019")).findFirst().orElseThrow();
        require(bus019.canonicalMetricId().equals("QLT-011"), "BUS-019 must alias QLT-011");
    }

    private static String renderYaml(String sourceWorkbook, String checksum, List<Metric> metrics) {
        StringBuilder yaml = new StringBuilder(96_000);
        yaml.append("# Generated by tools/observability/MetricCatalogGenerator.java; do not edit by hand.\n");
        yaml.append("schema_version: \"1.0\"\n");
        yaml.append("catalog_version: \"2026-08-25.1\"\n");
        yaml.append("source_workbook: ").append(quote(sourceWorkbook)).append('\n');
        yaml.append("source_sha256: ").append(quote(checksum)).append('\n');
        yaml.append("semantic_mapping_version: ").append(quote(SEMANTIC_MAPPING_VERSION)).append('\n');
        yaml.append("generation_status: \"READY\"\n");
        yaml.append("fail_if_loaded: false\n");
        yaml.append("metric_count: 84\n");
        yaml.append("metrics:\n");
        for (Metric metric : metrics) {
            yaml.append("  - id: ").append(quote(metric.id())).append('\n');
            yaml.append("    canonical_metric_id: ").append(quote(metric.canonicalMetricId())).append('\n');
            yaml.append("    display_name: ").append(quote(metric.displayName())).append('\n');
            yaml.append("    canonical_name: ").append(quote(metric.canonicalName())).append('\n');
            yaml.append("    dimension: ").append(quote(metric.dimension())).append('\n');
            yaml.append("    sub_dimension: ").append(quote(metric.subDimension())).append('\n');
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
            yaml.append("    collection: ").append(quote(metric.collection())).append('\n');
            yaml.append("    native_support: ").append(quote(metric.nativeSupport())).append('\n');
            yaml.append("    security_level: ").append(quote(metric.securityLevel())).append('\n');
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

    private static String normalizeStatus(String status) {
        if (status.equals("一期可实现")) {
            return "AVAILABLE";
        }
        if (status.contains("代理口径")) {
            return "PROXY";
        }
        if (status.contains("复用")) {
            return "ALIAS";
        }
        if (status.contains("评测/标注")) {
            return "WAITING_EVALUATION";
        }
        if (status.contains("外部业务系统")) {
            return "WAITING_EXTERNAL";
        }
        throw new IllegalStateException("Unknown implementation status: " + status);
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
        return value.isBlank() || value.equals("-") || value.equals("—") ? fallback : value;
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

    private record Metric(
            String id,
            String canonicalMetricId,
            String displayName,
            String canonicalName,
            String dimension,
            String subDimension,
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
            String collection,
            String nativeSupport,
            String securityLevel,
            String semanticMappingVersion) {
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
