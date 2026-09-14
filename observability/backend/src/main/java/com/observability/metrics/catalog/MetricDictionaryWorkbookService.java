package com.observability.metrics.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricCatalogImportJobRecord;
import com.observability.repository.MetricCatalogImportJobRepository;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class MetricDictionaryWorkbookService {

    public static final String DICTIONARY_SHEET = "指标字典";
    public static final int MAX_FILE_BYTES = 10 * 1024 * 1024;
    public static final int MAX_ROWS = 2_000;
    public static final int MAX_COLUMNS = 100;
    private static final Duration JOB_TTL = Duration.ofMinutes(30);
    private static final TypeReference<List<MetricCatalogDocument>> DOCUMENTS_TYPE = new TypeReference<>() { };
    private static final List<String> HEADERS = List.of(
            "指标ID", "一级维度", "二级维度", "数据来源", "实现方式",
            "业务优先级", "实施优先级", "实现状态", "指标名称", "完整定义JSON");

    static {
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(20L * 1024 * 1024);
        ZipSecureFile.setMaxTextSize(10L * 1024 * 1024);
    }

    private final MetricCatalogStore store;
    private final MetricCatalogImportJobRepository imports;
    private final MetricCatalogValidator validator;
    private final MetricCatalogDiffService diffs;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public MetricDictionaryWorkbookService(
            MetricCatalogStore store,
            MetricCatalogImportJobRepository imports,
            MetricCatalogValidator validator,
            MetricCatalogDiffService diffs,
            ObjectMapper objectMapper) {
        this(store, imports, validator, diffs, objectMapper, Clock.systemUTC());
    }

    MetricDictionaryWorkbookService(
            MetricCatalogStore store,
            MetricCatalogImportJobRepository imports,
            MetricCatalogValidator validator,
            MetricCatalogDiffService diffs,
            ObjectMapper objectMapper,
            Clock clock) {
        this.store = store;
        this.imports = imports;
        this.validator = validator;
        this.diffs = diffs;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public byte[] exportXlsx(Long versionId, CatalogEntryQuery query) {
        List<MetricCatalogDocument> rows = store.listAll(versionId).stream()
                .filter(query::matches)
                .toList();
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet dictionary = workbook.createSheet(DICTIONARY_SHEET);
            writeHeader(workbook, dictionary);
            int rowIndex = 1;
            for (MetricCatalogDocument row : rows) {
                Row target = dictionary.createRow(rowIndex++);
                List<String> values = List.of(
                        row.metricId(), row.dimension(), safe(row.subDimension()),
                        safe(row.dataSource()), safe(row.implementationMethod()), row.businessPriority(),
                        row.implementationPriority(), row.implementationStatus(), row.displayName(),
                        objectMapper.writeValueAsString(row.payload()));
                for (int column = 0; column < values.size(); column++) {
                    target.createCell(column).setCellValue(safeForExcel(values.get(column)));
                }
            }
            dictionary.createFreezePane(2, 1);
            dictionary.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(
                    0, Math.max(0, rows.size()), 0, HEADERS.size() - 1));
            int[] widths = {14, 22, 22, 32, 28, 14, 14, 22, 32, 80};
            for (int index = 0; index < widths.length; index++) {
                dictionary.setColumnWidth(index, Math.min(255, widths[index]) * 256);
            }
            writeInstructions(workbook, versionId, rows.size());
            workbook.write(output);
            return output.toByteArray();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to export metric dictionary", exception);
        }
    }

    @Transactional
    public ImportPreview validateImport(
            String fileName,
            byte[] bytes,
            long expectedRevision) {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        if (draft.revision() != expectedRevision) {
            throw new CatalogRevisionConflictException(expectedRevision, draft.revision());
        }
        validateEnvelope(fileName, bytes);
        List<MetricCatalogDocument> existing = store.listAll(draft.id());
        List<MetricCatalogDocument> parsed = parse(bytes, existing);
        MetricCatalogValidator.CatalogValidationReport report = validator.validate(parsed);
        MetricCatalogDiffService.CatalogDiff diff = diffs.diff(existing, parsed);
        MetricCatalogImportJobRecord job = new MetricCatalogImportJobRecord();
        job.setId(UUID.randomUUID().toString());
        job.setFileName(fileName);
        job.setFileSha256(sha256(bytes));
        job.setBaseVersionId(draft.id());
        job.setBaseRevision(draft.revision());
        job.setStatus(report.valid() ? "VALIDATED" : "INVALID");
        job.setNormalizedPayloadJson(write(parsed));
        job.setDiffJson(write(diff));
        job.setValidationJson(write(report));
        job.setCreatedAt(clock.instant());
        job.setExpiresAt(clock.instant().plus(JOB_TTL));
        imports.save(job);
        return new ImportPreview(job.getId(), parsed.size(), diff, report.errors(), report.warnings());
    }

    @Transactional
    public MetricCatalogStore.VersionSnapshot commitImport(String jobId, long expectedRevision) {
        MetricCatalogImportJobRecord job = imports.findById(jobId)
                .orElseThrow(() -> new ExpiredImportJobException(jobId));
        if (job.getExpiresAt().isBefore(clock.instant())) {
            throw new ExpiredImportJobException(jobId);
        }
        if ("INVALID".equals(job.getStatus())) {
            MetricCatalogValidator.CatalogValidationReport report =
                    validator.validate(read(job.getNormalizedPayloadJson()));
            throw new CatalogValidationException(report);
        }
        if (!"VALIDATED".equals(job.getStatus())) {
            throw new ExpiredImportJobException(jobId);
        }
        if (job.getBaseRevision() != expectedRevision) {
            throw new CatalogRevisionConflictException(expectedRevision, job.getBaseRevision());
        }
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        if (draft.revision() != expectedRevision || !draft.id().equals(job.getBaseVersionId())) {
            throw new CatalogRevisionConflictException(expectedRevision, draft.revision());
        }
        List<MetricCatalogDocument> parsed = read(job.getNormalizedPayloadJson());
        MetricCatalogValidator.CatalogValidationReport report = validator.validate(parsed);
        if (!report.valid()) {
            throw new CatalogValidationException(report);
        }
        MetricCatalogStore.VersionSnapshot updated = store.replaceDraft(parsed, expectedRevision);
        job.setStatus("COMMITTED");
        imports.save(job);
        return updated;
    }

    private List<MetricCatalogDocument> parse(
            byte[] bytes,
            List<MetricCatalogDocument> existing) {
        Map<String, MetricCatalogDocument> existingById = new HashMap<>();
        existing.forEach(row -> existingById.put(row.metricId(), row));
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (!workbook.getExternalLinksTable().isEmpty()) {
                throw new CatalogValidationException("XLSX external links are not allowed");
            }
            Sheet sheet = workbook.getSheet(DICTIONARY_SHEET);
            if (sheet == null) {
                throw new CatalogValidationException("XLSX must contain 指标字典 sheet");
            }
            int headerIndex = findHeaderRow(sheet);
            if (sheet.getLastRowNum() - headerIndex > MAX_ROWS) {
                throw new CatalogValidationException("XLSX may contain at most 2000 data rows");
            }
            Row headerRow = sheet.getRow(headerIndex);
            if (headerRow == null || headerRow.getLastCellNum() > MAX_COLUMNS) {
                throw new CatalogValidationException("XLSX may contain at most 100 columns");
            }
            Map<String, Integer> headers = headers(headerRow);
            int idColumn = requiredColumn(headers, "指标ID");
            int nameColumn = requiredColumn(headers, "指标名称", "指标名");
            Set<String> ids = new HashSet<>();
            List<MetricCatalogDocument> result = new ArrayList<>();
            for (int rowIndex = headerIndex + 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null || row.getLastCellNum() < 0) {
                    continue;
                }
                if (row.getLastCellNum() > MAX_COLUMNS) {
                    throw new CatalogValidationException("XLSX may contain at most 100 columns");
                }
                String metricId = cellText(row.getCell(idColumn));
                if (metricId.isBlank()) {
                    continue;
                }
                if (!ids.add(metricId)) {
                    throw new CatalogValidationException("duplicate metricId in XLSX: " + metricId);
                }
                String payloadJson = value(row, headers, "完整定义JSON");
                MetricCatalogDocument base = existingById.get(metricId);
                Map<String, Object> payload = payloadJson.isBlank()
                        ? basePayload(base) : objectMapper.readValue(payloadJson, new TypeReference<>() { });
                String status = firstNonBlank(value(row, headers, "实现状态"),
                        base == null ? "WAITING_SOURCE" : base.implementationStatus());
                String businessPriority = normalizeBusinessPriority(firstNonBlank(
                        value(row, headers, "业务优先级", "优先级"),
                        base == null ? "MEDIUM" : base.businessPriority()));
                String implementationPriority = firstNonBlank(
                        value(row, headers, "实施优先级"),
                        base == null ? "STANDARD" : base.implementationPriority());
                MetricCatalogDocument document = new MetricCatalogDocument(
                        metricId,
                        firstNonBlank(value(row, headers, "一级维度"), base == null ? "" : base.dimension()),
                        firstNonBlank(value(row, headers, "二级维度"), base == null ? "" : base.subDimension()),
                        firstNonBlank(value(row, headers, "数据来源"), base == null ? "" : base.dataSource()),
                        firstNonBlank(value(row, headers, "实现方式", "采集方式"), base == null ? "" : base.implementationMethod()),
                        base == null ? "" : base.collection(),
                        businessPriority, implementationPriority, status,
                        firstNonBlank(cellText(row.getCell(nameColumn)),
                                base == null ? "" : base.displayName()),
                        payload);
                result.add(normalize(document));
            }
            return result;
        } catch (CatalogValidationException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new CatalogValidationException("invalid XLSX: " + exception.getMessage());
        }
    }

    private MetricCatalogDocument normalize(MetricCatalogDocument row) {
        Map<String, Object> payload = new LinkedHashMap<>(row.payload());
        payload.put("metricId", row.metricId());
        payload.put("canonicalMetricId", row.metricId());
        payload.put("dimension", row.dimension());
        payload.put("subDimension", row.subDimension());
        payload.put("dataSource", row.dataSource());
        payload.put("implementationMethod", row.implementationMethod());
        payload.put("collection", row.collection());
        payload.put("businessPriority", row.businessPriority());
        payload.put("implementationPriority", row.implementationPriority());
        payload.put("status", row.implementationStatus());
        payload.put("displayName", row.displayName());
        return new MetricCatalogDocument(
                row.metricId(), row.dimension(), row.subDimension(), row.dataSource(),
                row.implementationMethod(), row.collection(),
                row.businessPriority(), row.implementationPriority(), row.implementationStatus(),
                row.displayName(), payload);
    }

    private static void validateEnvelope(String fileName, byte[] bytes) {
        if (fileName == null || !fileName.toLowerCase().endsWith(".xlsx")) {
            throw new CatalogValidationException("only .xlsx files are accepted");
        }
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_FILE_BYTES) {
            throw new CatalogValidationException("XLSX size must be between 1 byte and 10 MB");
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase();
                if (name.contains("vbaproject.bin") || name.startsWith("xl/externallinks/")) {
                    throw new CatalogValidationException("XLSX macros and external links are not allowed");
                }
            }
        } catch (CatalogValidationException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new CatalogValidationException("invalid XLSX container");
        }
    }

    private static void writeHeader(Workbook workbook, Sheet sheet) {
        CellStyle style = workbook.createCellStyle();
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        Font font = workbook.createFont();
        font.setColor(IndexedColors.WHITE.getIndex());
        font.setBold(true);
        style.setFont(font);
        Row header = sheet.createRow(0);
        for (int index = 0; index < HEADERS.size(); index++) {
            Cell cell = header.createCell(index);
            cell.setCellValue(HEADERS.get(index));
            cell.setCellStyle(style);
        }
    }

    private void writeInstructions(Workbook workbook, Long versionId, int rows) {
        Sheet sheet = workbook.createSheet("导出说明");
        MetricCatalogStore.VersionSnapshot version = versionId.equals(store.activeVersion().id())
                ? store.activeVersion() : store.draftVersion();
        String[][] values = {
                {"字段", "值"},
                {"目录版本", version.versionCode()},
                {"目录状态", version.state()},
                {"导出行数", String.valueOf(rows)},
                {"来源SHA-256", safe(version.sourceSha256())},
                {"内容SHA-256", version.contentSha256()},
                {"导入规则", "只读取单元格值；不执行公式、宏、OLE或外部链接。"}
        };
        for (int rowIndex = 0; rowIndex < values.length; rowIndex++) {
            Row row = sheet.createRow(rowIndex);
            row.createCell(0).setCellValue(values[rowIndex][0]);
            row.createCell(1).setCellValue(values[rowIndex][1]);
        }
        sheet.setColumnWidth(0, 18 * 256);
        sheet.setColumnWidth(1, 80 * 256);
    }

    private static Map<String, Integer> headers(Row row) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int index = 0; index < row.getLastCellNum(); index++) {
            String value = cellText(row.getCell(index));
            if (!value.isBlank()) {
                result.put(value.trim(), index);
            }
        }
        return result;
    }

    private static int findHeaderRow(Sheet sheet) {
        for (int rowIndex = 0; rowIndex <= Math.min(sheet.getLastRowNum(), 9); rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            if (row != null && headers(row).containsKey("指标ID")) {
                return rowIndex;
            }
        }
        throw new CatalogValidationException("XLSX 指标字典 sheet has no 指标ID header");
    }

    private static int requiredColumn(Map<String, Integer> headers, String... names) {
        for (String name : names) {
            if (headers.containsKey(name)) {
                return headers.get(name);
            }
        }
        throw new CatalogValidationException("XLSX missing required column: " + names[0]);
    }

    private static String value(Row row, Map<String, Integer> headers, String... names) {
        for (String name : names) {
            Integer index = headers.get(name);
            if (index != null) {
                return cellText(row.getCell(index));
            }
        }
        return "";
    }

    private static String cellText(Cell cell) {
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == CellType.FORMULA && !hasCachedFormulaValue(cell)) {
            // A formula cell whose <v> cache is missing or empty reads as blank. This mirrors
            // MetricCatalogGenerator.Workbook, which parses the very same workbook straight from
            // XML and yields "" for that case. Without this guard POI coerces the empty cache to
            // the numeric 0 and the import would silently write "0" into dimension, unit, priority
            // and every other projected column instead of inheriting the existing catalog value.
            // Workbook writers such as openpyxl drop cached results on save, so this is a normal
            // input to expect from a round-tripped export.
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA
                ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case STRING -> unescapeExcelText(cell.getStringCellValue());
            case NUMERIC -> java.math.BigDecimal.valueOf(cell.getNumericCellValue())
                    .stripTrailingZeros().toPlainString();
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            case BLANK -> "";
            case ERROR, _NONE, FORMULA -> throw new CatalogValidationException(
                    "formula cell must have a non-error cached value");
        };
    }

    /**
     * True when the cell carries a usable cached formula result, i.e. the underlying XML has a
     * non-empty {@code <v>} element. Error caches ({@code #REF!} and friends) still count as
     * present so that {@link #cellText} keeps rejecting them.
     */
    private static boolean hasCachedFormulaValue(Cell cell) {
        if (!(cell instanceof XSSFCell xssfCell)) {
            return true;
        }
        CTCell raw = xssfCell.getCTCell();
        return raw != null && raw.isSetV() && raw.getV() != null && !raw.getV().isEmpty();
    }

    private static Map<String, Object> basePayload(MetricCatalogDocument base) {
        return base == null ? new LinkedHashMap<>() : new LinkedHashMap<>(base.payload());
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to serialize metric dictionary import", exception);
        }
    }

    private List<MetricCatalogDocument> read(String value) {
        try {
            return objectMapper.readValue(value, DOCUMENTS_TYPE);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to deserialize metric dictionary import", exception);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static String safeForExcel(String value) {
        String safe = safe(value);
        return safe.isEmpty() || "=+-@".indexOf(safe.charAt(0)) < 0 ? safe : "'" + safe;
    }

    private static String unescapeExcelText(String value) {
        return value != null && value.length() > 1 && value.charAt(0) == '\''
                && "=+-@".indexOf(value.charAt(1)) >= 0 ? value.substring(1) : safe(value);
    }

    private static String firstNonBlank(String first, String fallback) {
        return first == null || first.isBlank() ? safe(fallback) : first;
    }

    private static String normalizeBusinessPriority(String value) {
        return switch (safe(value).trim().toUpperCase()) {
            case "高", "P0", "HIGH" -> "HIGH";
            case "中", "P1", "MEDIUM" -> "MEDIUM";
            case "低", "P2", "P3", "LOW" -> "LOW";
            default -> safe(value).trim().toUpperCase();
        };
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public record ImportPreview(
            String jobId,
            int rows,
            MetricCatalogDiffService.CatalogDiff diff,
            List<MetricCatalogValidator.CatalogValidationIssue> errors,
            List<MetricCatalogValidator.CatalogValidationIssue> warnings) {
        public ImportPreview {
            errors = List.copyOf(errors);
            warnings = List.copyOf(warnings);
        }
    }
}
