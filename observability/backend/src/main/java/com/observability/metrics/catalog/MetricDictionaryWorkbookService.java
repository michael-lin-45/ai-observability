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
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class MetricDictionaryWorkbookService {

    public static final String DICTIONARY_SHEET = "指标字典";
    public static final int MAX_FILE_BYTES = 10 * 1024 * 1024;
    public static final int MAX_ROWS = 2_000;
    public static final int MAX_COLUMNS = 100;
    public static final String EXPORT_FORMAT_VERSION = "2";
    public static final String EXPORT_SOURCE = "metric-dictionary-web";
    private static final Duration JOB_TTL = Duration.ofMinutes(30);
    private static final TypeReference<List<MetricCatalogDocument>> DOCUMENTS_TYPE = new TypeReference<>() { };
    private static final List<String> HEADERS = List.of(
            "指标ID", "一级维度", "二级维度", "数据来源", "实现方式",
            "业务优先级", "实施优先级", "实现状态", "指标名称", "完整定义JSON");
    /** Stable payload columns appended after the legacy ten governance columns. */
    private static final List<String> PAYLOAD_COLUMNS = List.of(
            "canonicalMetricId", "canonicalName", "instrumentDescription", "dimensionName",
            "sourceSheet", "semanticType", "instrument", "unit", "displayUnit", "bucketsMs",
            "percentiles", "allowedTags", "fixedTags", "status", "implementationPriority",
            "businessPriority", "definition", "numerator", "denominator", "aggregation",
            "dataPlane", "dataSource", "implementationMethod", "collection", "nativeSupport",
            "securityLevel", "classification", "governanceTier", "displayTier", "target",
            "targetStatus", "thresholdOperator", "warningThreshold", "riskThreshold", "direction",
            "evidenceMode", "freshnessSla", "labelCoverageRequirement", "responsibilityDomain",
            "derivedSourceIds", "derivedFormula", "minimumSampleCount", "legacyCanonicalNames",
            "evidenceType", "producerRef", "sourceSignal", "queryRef", "testRef",
            "dependencyOwner", "missingContract", "semanticMappingVersion");
    private static final List<String> FULL_HEADERS = join(HEADERS, PAYLOAD_COLUMNS);
    private static final List<String> RAW_HEADERS = join(List.of("metricId"), PAYLOAD_COLUMNS);
    private static final Map<String, Integer> PAYLOAD_COLUMN_INDEX = index(PAYLOAD_COLUMNS);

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
        List<MetricCatalogDocument> sourceRows = store.listAll(versionId);
        List<MetricCatalogDocument> rows = sourceRows.stream()
                .filter(query::matches)
                .toList();
        boolean fullSnapshot = isUnfiltered(query) && rows.size() == sourceRows.size();
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet dictionary = workbook.createSheet(DICTIONARY_SHEET);
            writeHeader(workbook, dictionary, FULL_HEADERS);
            int rowIndex = 1;
            for (MetricCatalogDocument row : rows) {
                Row target = dictionary.createRow(rowIndex++);
                List<String> values = new ArrayList<>(List.of(
                        row.metricId(), row.dimension(), safe(row.subDimension()),
                        safe(row.dataSource()), safe(row.implementationMethod()), row.businessPriority(),
                        row.implementationPriority(), row.implementationStatus(), row.displayName(),
                        objectMapper.writeValueAsString(row.payload())));
                for (String column : PAYLOAD_COLUMNS) {
                    values.add(serializePayload(row, column));
                }
                for (int column = 0; column < values.size(); column++) {
                    target.createCell(column).setCellValue(safeForExcel(values.get(column)));
                }
            }
            dictionary.createFreezePane(2, 1);
            dictionary.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(
                    0, Math.max(0, rows.size()), 0, FULL_HEADERS.size() - 1));
            for (int index = 0; index < FULL_HEADERS.size(); index++) {
                dictionary.setColumnWidth(index, widthFor(FULL_HEADERS.get(index)) * 256);
            }
            writeRawPayload(workbook, rows);
            writeSummary(workbook, rows);
            writeInstructions(workbook, versionId, query, sourceRows.size(), rows.size(), fullSnapshot);
            workbook.setForceFormulaRecalculation(true);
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
        ParsedImport parsedImport = parse(bytes, existing);
        List<MetricCatalogDocument> parsed = parsedImport.documents();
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
        return new ImportPreview(
                job.getId(), parsed.size(), diff, report.errors(), report.warnings(),
                parsedImport.fullSnapshot(), parsedImport.exportScope(),
                parsedImport.clearedTotal(), parsedImport.cleared(), diff.removed());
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

    private ParsedImport parse(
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
            Map<String, String> metadata = instructionMetadata(workbook);
            boolean formatV2 = metadata.containsKey("导出格式版本");
            boolean fullSnapshot = false;
            String exportScope = "LEGACY";
            if (formatV2) {
                if (!EXPORT_FORMAT_VERSION.equals(metadata.get("导出格式版本"))
                        || !EXPORT_SOURCE.equals(metadata.get("导出来源"))
                        || !Set.of("FULL", "FILTERED").contains(metadata.get("导出范围"))) {
                    throw new CatalogValidationException("INVALID_SNAPSHOT_METADATA");
                }
                exportScope = metadata.get("导出范围");
                fullSnapshot = "FULL".equals(exportScope);
                if (!fullSnapshot) {
                    throw new CatalogValidationException("PARTIAL_SNAPSHOT_NOT_IMPORTABLE");
                }
                String sourceRows = metadata.get("源版本总行数");
                String exportedRows = metadata.get("本次导出行数");
                if (sourceRows == null || exportedRows == null
                        || !sourceRows.equals(exportedRows)) {
                    throw new CatalogValidationException("INVALID_SNAPSHOT_METADATA");
                }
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
            ClearAccumulator cleared = new ClearAccumulator();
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
                    if (fullSnapshot && hasMeaningfulCells(row)) {
                        throw new CatalogValidationException("REQUIRED_FIELD: metricId");
                    }
                    continue;
                }
                if (!ids.add(metricId)) {
                    throw new CatalogValidationException("duplicate metricId in XLSX: " + metricId);
                }
                String payloadJson = value(row, headers, "完整定义JSON");
                MetricCatalogDocument base = existingById.get(metricId);
                recordCoreClears(row, headers, fullSnapshot, base, cleared, metricId, nameColumn);
                Map<String, Object> payload = payloadJson.isBlank()
                        ? (fullSnapshot && headers.containsKey("完整定义JSON")
                        ? new LinkedHashMap<>() : basePayload(base))
                        : objectMapper.readValue(payloadJson, new TypeReference<>() { });
                applyExplicitPayloadColumns(payload, row, headers, fullSnapshot, base, cleared, metricId);
                String status = scalarValue(row, headers, "实现状态", base == null ? "WAITING_SOURCE" : base.implementationStatus(), fullSnapshot);
                String businessPriority = normalizeBusinessPriority(scalarValue(
                        row, headers, "业务优先级", base == null ? "MEDIUM" : base.businessPriority(), fullSnapshot));
                String implementationPriority = scalarValue(
                        row, headers, "实施优先级", base == null ? "STANDARD" : base.implementationPriority(), fullSnapshot);
                MetricCatalogDocument document = new MetricCatalogDocument(
                        metricId,
                        scalarValue(row, headers, "一级维度", base == null ? "" : base.dimension(), fullSnapshot),
                        scalarValue(row, headers, "二级维度", base == null ? "" : base.subDimension(), fullSnapshot),
                        scalarValue(row, headers, "数据来源", base == null ? "" : base.dataSource(), fullSnapshot),
                        scalarValue(row, headers, "实现方式", "采集方式", base == null ? "" : base.implementationMethod(), fullSnapshot),
                        scalarValue(row, headers, "collection", base == null ? "" : base.collection(), fullSnapshot),
                        businessPriority, implementationPriority, status,
                        scalarCellValue(row, nameColumn, base == null ? "" : base.displayName(), fullSnapshot),
                        payload);
                result.add(normalize(document));
            }
            return new ParsedImport(result, fullSnapshot, exportScope, cleared);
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

    private static void recordCoreClears(
            Row row,
            Map<String, Integer> headers,
            boolean fullSnapshot,
            MetricCatalogDocument base,
            ClearAccumulator cleared,
            String metricId,
            int nameColumn) {
        if (!fullSnapshot || base == null) {
            return;
        }
        recordCoreClear(row, headers, new String[]{"一级维度"}, "dimension", base.dimension(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"二级维度"}, "subDimension", base.subDimension(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"数据来源"}, "dataSource", base.dataSource(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"实现方式", "采集方式"}, "implementationMethod",
                base.implementationMethod(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"collection"}, "collection", base.collection(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"业务优先级", "优先级"}, "businessPriority",
                base.businessPriority(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"实施优先级"}, "implementationPriority",
                base.implementationPriority(), cleared, metricId);
        recordCoreClear(row, headers, new String[]{"实现状态"}, "implementationStatus",
                base.implementationStatus(), cleared, metricId);
        if (nameColumn >= 0 && cellText(row.getCell(nameColumn)).isBlank()
                && !hasMissingFormulaCache(row.getCell(nameColumn)) && !safe(base.displayName()).isBlank()) {
            cleared.add(metricId, "displayName", summarize(base.displayName()));
        }
    }

    private static void recordCoreClear(
            Row row,
            Map<String, Integer> headers,
            String[] names,
            String field,
            String before,
            ClearAccumulator cleared,
            String metricId) {
        Integer column = null;
        for (String name : names) {
            if (headers.containsKey(name)) {
                column = headers.get(name);
                break;
            }
        }
        if (column != null && cellText(row.getCell(column)).isBlank()
                && !hasMissingFormulaCache(row.getCell(column)) && !safe(before).isBlank()) {
            cleared.add(metricId, field, summarize(before));
        }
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

    private static void writeHeader(Workbook workbook, Sheet sheet, List<String> headers) {
        CellStyle style = workbook.createCellStyle();
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        Font font = workbook.createFont();
        font.setColor(IndexedColors.WHITE.getIndex());
        font.setBold(true);
        style.setFont(font);
        Row header = sheet.createRow(0);
        for (int index = 0; index < headers.size(); index++) {
            Cell cell = header.createCell(index);
            cell.setCellValue(headers.get(index));
            cell.setCellStyle(style);
        }
    }

    private void writeRawPayload(Workbook workbook, List<MetricCatalogDocument> rows) {
        Sheet sheet = workbook.createSheet("指标主数据");
        writeHeader(workbook, sheet, RAW_HEADERS);
        int rowIndex = 1;
        for (MetricCatalogDocument document : rows) {
            Row row = sheet.createRow(rowIndex++);
            row.createCell(0).setCellValue(safeForExcel(document.metricId()));
            for (int column = 0; column < PAYLOAD_COLUMNS.size(); column++) {
                row.createCell(column + 1).setCellValue(
                        safeForExcel(serializePayload(document, PAYLOAD_COLUMNS.get(column))));
            }
        }
        sheet.createFreezePane(1, 1);
        sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(
                0, Math.max(0, rows.size()), 0, RAW_HEADERS.size() - 1));
        for (int column = 0; column < RAW_HEADERS.size(); column++) {
            sheet.setColumnWidth(column, widthFor(RAW_HEADERS.get(column)) * 256);
        }
    }

    private void writeSummary(Workbook workbook, List<MetricCatalogDocument> rows) {
        Sheet sheet = workbook.createSheet("指标总览");
        List<String> headers = List.of(
                "一级维度", "指标总数", "AVAILABLE", "WAITING_SOURCE", "WAITING_EXTERNAL",
                "WAITING_EVALUATION", "高优先级", "中优先级", "低优先级", "含告警阈值",
                "派生指标", "契约缺口");
        writeHeader(workbook, sheet, headers);
        Set<String> dimensions = new TreeSet<>(rows.stream()
                .map(MetricCatalogDocument::dimension)
                .filter(value -> value != null && !value.isBlank())
                .toList());
        // Keep a valid one-row range even when a filtered export has no data rows.
        String lastRow = String.valueOf(Math.max(2, rows.size() + 1));
        String dimensionRange = "'指标字典'!$B$2:$B$" + lastRow;
        String statusRange = "'指标字典'!$H$2:$H$" + lastRow;
        String businessPriorityRange = "'指标字典'!$F$2:$F$" + lastRow;
        String warningRange = "'指标字典'!$" + columnLetter(PAYLOAD_COLUMN_INDEX.get("warningThreshold") + HEADERS.size() + 1)
                + "$2:$" + columnLetter(PAYLOAD_COLUMN_INDEX.get("warningThreshold") + HEADERS.size() + 1) + "$" + lastRow;
        String derivedFormulaRange = "'指标字典'!$" + columnLetter(PAYLOAD_COLUMN_INDEX.get("derivedFormula") + HEADERS.size() + 1)
                + "$2:$" + columnLetter(PAYLOAD_COLUMN_INDEX.get("derivedFormula") + HEADERS.size() + 1) + "$" + lastRow;
        String missingContractRange = "'指标字典'!$" + columnLetter(PAYLOAD_COLUMN_INDEX.get("missingContract") + HEADERS.size() + 1)
                + "$2:$" + columnLetter(PAYLOAD_COLUMN_INDEX.get("missingContract") + HEADERS.size() + 1) + "$" + lastRow;
        int rowIndex = 1;
        for (String dimension : dimensions) {
            Row row = sheet.createRow(rowIndex++);
            row.createCell(0).setCellValue(dimension);
            String criteria = "A" + (rowIndex);
            row.createCell(1).setCellFormula("COUNTIF(" + dimensionRange + "," + criteria + ")");
            row.createCell(2).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + statusRange + ",\"AVAILABLE\")");
            row.createCell(3).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + statusRange + ",\"WAITING_SOURCE\")");
            row.createCell(4).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + statusRange + ",\"WAITING_EXTERNAL\")");
            row.createCell(5).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + statusRange + ",\"WAITING_EVALUATION\")");
            row.createCell(6).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + businessPriorityRange + ",\"HIGH\")");
            row.createCell(7).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + businessPriorityRange + ",\"MEDIUM\")");
            row.createCell(8).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + businessPriorityRange + ",\"LOW\")");
            row.createCell(9).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + warningRange + ",\"<>\")");
            row.createCell(10).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + derivedFormulaRange + ",\"<>\")");
            row.createCell(11).setCellFormula("COUNTIFS(" + dimensionRange + "," + criteria + "," + missingContractRange + ",\"<>\")");
        }
        sheet.createFreezePane(1, 1);
        sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(
                0, Math.max(0, dimensions.size()), 0, headers.size() - 1));
        for (int column = 0; column < headers.size(); column++) {
            sheet.setColumnWidth(column, widthFor(headers.get(column)) * 256);
        }
    }

    private void writeInstructions(
            Workbook workbook,
            Long versionId,
            CatalogEntryQuery query,
            int sourceRows,
            int rows,
            boolean fullSnapshot) {
        Sheet sheet = workbook.createSheet("导出说明");
        MetricCatalogStore.VersionSnapshot version = versionId.equals(store.activeVersion().id())
                ? store.activeVersion() : store.draftVersion();
        String scope = fullSnapshot ? "FULL" : "FILTERED";
        String summary = filterSummary(query);
        String[][] values = {
                {"字段", "值"},
                {"导出格式版本", EXPORT_FORMAT_VERSION},
                {"导出来源", EXPORT_SOURCE},
                {"导出范围", scope},
                {"源版本ID", String.valueOf(version.id())},
                {"目录版本", version.versionCode()},
                {"目录状态", version.state()},
                {"源版本总行数", String.valueOf(sourceRows)},
                {"导出行数", String.valueOf(rows)},
                {"本次导出行数", String.valueOf(rows)},
                {"筛选摘要", summary},
                {"筛选摘要SHA-256", sha256(summary.getBytes(StandardCharsets.UTF_8))},
                {"来源SHA-256", safe(version.sourceSha256())},
                {"内容SHA-256", version.contentSha256()},
                {"contentHashVersion", String.valueOf(version.contentHashVersion())},
                {"空值规则", fullSnapshot ? "网站格式2 FULL：空单元格表示清空；缺少列表示继承。" : "FILTERED 仅供下载审计，不可整表回导。"},
                {"字段覆盖", "指标字典包含完整 payload 字段；数组/对象列使用 JSON 文本，完整定义JSON保留扩展字段。"},
                {"公式规则", "指标总览使用 COUNTIF/COUNTIFS；打开 Excel 时重算，指标字典本身使用 DB 快照值。"},
                {"导入规则", "只读取单元格值；不执行公式、宏、OLE或外部链接。"},
                {"生成时间", clock.instant().toString()}
        };
        for (int rowIndex = 0; rowIndex < values.length; rowIndex++) {
            Row row = sheet.createRow(rowIndex);
            row.createCell(0).setCellValue(values[rowIndex][0]);
            row.createCell(1).setCellValue(values[rowIndex][1]);
        }
        sheet.setColumnWidth(0, 18 * 256);
        sheet.setColumnWidth(1, 80 * 256);
    }

    private void applyExplicitPayloadColumns(
            Map<String, Object> payload,
            Row row,
            Map<String, Integer> headers,
            boolean fullSnapshot,
            MetricCatalogDocument base,
            ClearAccumulator cleared,
            String metricId) {
        for (String field : PAYLOAD_COLUMNS) {
            if (!headers.containsKey(field)) {
                continue;
            }
            String value = value(row, headers, field);
            if (value.isBlank()) {
                if (!fullSnapshot) {
                    continue;
                }
                if (hasMissingFormulaCache(row.getCell(headers.get(field)))) {
                    continue;
                }
                Object empty = emptyValueFor(field);
                recordCleared(base, field, empty, cleared, metricId);
                if (base == null || !base.payload().containsKey(field)) {
                    payload.remove(field);
                } else {
                    payload.put(field, empty);
                }
                continue;
            }
            payload.put(field, parsePayloadValue(field, value));
        }
    }

    private static void recordCleared(
            MetricCatalogDocument base,
            String field,
            Object empty,
            ClearAccumulator cleared,
            String metricId) {
        if (base == null || isEmptyValue(base.payload().get(field))) {
            return;
        }
        cleared.add(metricId, field, summarize(base.payload().get(field)));
    }

    private static Object emptyValueFor(String field) {
        if (Set.of("bucketsMs", "percentiles", "allowedTags", "derivedSourceIds",
                "legacyCanonicalNames").contains(field)) {
            return List.of();
        }
        if ("fixedTags".equals(field)) {
            return Map.of();
        }
        if ("minimumSampleCount".equals(field)) {
            return null;
        }
        return "";
    }

    private static boolean isEmptyValue(Object value) {
        if (value == null) return true;
        if (value instanceof String text) return text.isBlank();
        if (value instanceof Collection<?> collection) return collection.isEmpty();
        if (value instanceof Map<?, ?> map) return map.isEmpty();
        return false;
    }

    private static String summarize(Object value) {
        String text = String.valueOf(value);
        return text.length() <= 160 ? text : text.substring(0, 157) + "...";
    }

    private Object parsePayloadValue(String field, String value) {
        if (Set.of("bucketsMs", "percentiles", "allowedTags", "fixedTags",
                "derivedSourceIds", "legacyCanonicalNames").contains(field)) {
            try {
                return objectMapper.readValue(value, Object.class);
            } catch (Exception exception) {
                throw new CatalogValidationException("invalid JSON in column " + field);
            }
        }
        if ("minimumSampleCount".equals(field)) {
            try {
                return Integer.valueOf(value);
            } catch (NumberFormatException exception) {
                throw new CatalogValidationException("invalid integer in column minimumSampleCount");
            }
        }
        return value;
    }

    private String serializePayload(MetricCatalogDocument document, String field) {
        Object value = document.payload().get(field);
        if (value == null) {
            return "";
        }
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to serialize payload field " + field, exception);
        }
    }

    private static int widthFor(String header) {
        if ("完整定义JSON".equals(header)) return 80;
        if (header.length() > 18) return 28;
        if (header.length() > 10) return 22;
        return 16;
    }

    private static String columnLetter(int oneBasedColumn) {
        int value = oneBasedColumn;
        StringBuilder result = new StringBuilder();
        while (value > 0) {
            int remainder = (value - 1) % 26;
            result.insert(0, (char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return result.toString();
    }

    private static List<String> join(List<String> first, List<String> second) {
        List<String> result = new ArrayList<>(first.size() + second.size());
        result.addAll(first);
        result.addAll(second);
        return List.copyOf(result);
    }

    private static Map<String, Integer> index(List<String> columns) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            result.put(columns.get(i), i);
        }
        return Map.copyOf(result);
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

    private static Map<String, String> instructionMetadata(Workbook workbook) {
        Sheet sheet = workbook.getSheet("导出说明");
        if (sheet == null) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (int rowIndex = 0; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            if (row == null || row.getLastCellNum() < 2) {
                continue;
            }
            String key = cellText(row.getCell(0)).trim();
            String value = cellText(row.getCell(1));
            if (!key.isBlank()) {
                result.put(key, value);
            }
        }
        return result;
    }

    private static boolean hasMeaningfulCells(Row row) {
        for (int index = 0; index < row.getLastCellNum(); index++) {
            if (!cellText(row.getCell(index)).isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static String scalarValue(
            Row row,
            Map<String, Integer> headers,
            String name,
            String fallback,
            boolean fullSnapshot) {
        return scalarValue(row, headers, new String[]{name}, fallback, fullSnapshot);
    }

    private static String scalarValue(
            Row row,
            Map<String, Integer> headers,
            String firstName,
            String secondName,
            String fallback,
            boolean fullSnapshot) {
        return scalarValue(row, headers, new String[]{firstName, secondName}, fallback, fullSnapshot);
    }

    private static String scalarValue(
            Row row,
            Map<String, Integer> headers,
            String[] names,
            String fallback,
            boolean fullSnapshot) {
        Integer index = null;
        for (String name : names) {
            if (headers.containsKey(name)) {
                index = headers.get(name);
                break;
            }
        }
        if (index == null) {
            return safe(fallback);
        }
        String value = cellText(row.getCell(index));
        return value.isBlank() && (!fullSnapshot || hasMissingFormulaCache(row.getCell(index)))
                ? safe(fallback) : value;
    }

    private static String scalarCellValue(Row row, int column, String fallback, boolean fullSnapshot) {
        String value = cellText(row.getCell(column));
        return value.isBlank() && (!fullSnapshot || hasMissingFormulaCache(row.getCell(column)))
                ? safe(fallback) : value;
    }

    private static boolean isUnfiltered(CatalogEntryQuery query) {
        return blank(query.dimension()) && blank(query.subDimension())
                && blank(query.dataSource()) && blank(query.implementationMethod())
                && blank(query.businessPriority()) && blank(query.implementationPriority())
                && blank(query.implementationStatus()) && blank(query.q());
    }

    private static String filterSummary(CatalogEntryQuery query) {
        return String.join("&",
                "dimension=" + safe(query.dimension()),
                "subDimension=" + safe(query.subDimension()),
                "dataSource=" + safe(query.dataSource()),
                "implementationMethod=" + safe(query.implementationMethod()),
                "businessPriority=" + safe(query.businessPriority()),
                "implementationPriority=" + safe(query.implementationPriority()),
                "implementationStatus=" + safe(query.implementationStatus()),
                "q=" + safe(query.q()));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank() || "all".equalsIgnoreCase(value);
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

    private static boolean hasMissingFormulaCache(Cell cell) {
        return cell != null && cell.getCellType() == CellType.FORMULA && !hasCachedFormulaValue(cell);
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

    private record ParsedImport(
            List<MetricCatalogDocument> documents,
            boolean fullSnapshot,
            String exportScope,
            int clearedTotal,
            List<ClearedField> cleared) {
        private ParsedImport {
            documents = List.copyOf(documents);
            cleared = List.copyOf(cleared);
        }

        private ParsedImport(
                List<MetricCatalogDocument> documents,
                boolean fullSnapshot,
                String exportScope,
                ClearAccumulator cleared) {
            this(documents, fullSnapshot, exportScope, cleared.total, cleared.sample);
        }
    }

    private static final class ClearAccumulator {
        private int total;
        private final List<ClearedField> sample = new ArrayList<>();
        private final Set<String> keys = new HashSet<>();

        private void add(String metricId, String field, String before) {
            if (!keys.add(metricId + "\u0000" + field)) {
                return;
            }
            total++;
            if (sample.size() < 100) {
                sample.add(new ClearedField(metricId, field, before));
            }
        }
    }

    public record ClearedField(String metricId, String field, String before) { }

    public record ImportPreview(
            String jobId,
            int rows,
            MetricCatalogDiffService.CatalogDiff diff,
            List<MetricCatalogValidator.CatalogValidationIssue> errors,
            List<MetricCatalogValidator.CatalogValidationIssue> warnings,
            boolean fullSnapshot,
            String exportScope,
            int clearedTotal,
            List<ClearedField> cleared,
            long removedTotal) {
        public ImportPreview(
                String jobId,
                int rows,
                MetricCatalogDiffService.CatalogDiff diff,
                List<MetricCatalogValidator.CatalogValidationIssue> errors,
                List<MetricCatalogValidator.CatalogValidationIssue> warnings) {
            this(jobId, rows, diff, errors, warnings, false, "LEGACY", 0, List.of(), diff.removed());
        }

        public ImportPreview {
            errors = List.copyOf(errors);
            warnings = List.copyOf(warnings);
            cleared = cleared == null ? List.of() : List.copyOf(cleared);
        }
    }
}
