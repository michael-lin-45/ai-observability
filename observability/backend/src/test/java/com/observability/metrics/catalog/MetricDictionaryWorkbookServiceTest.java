package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.repository.MetricCatalogEntryRepository;
import com.observability.repository.MetricCatalogImportJobRepository;
import com.observability.repository.MetricCatalogVersionRepository;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricDictionaryWorkbookServiceTest {

    @Autowired MetricCatalogVersionRepository versions;
    @Autowired MetricCatalogEntryRepository entries;
    @Autowired MetricCatalogImportJobRepository imports;

    private MetricCatalogStore store;
    private MetricDictionaryWorkbookService service;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Clock clock = Clock.fixed(Instant.parse("2026-09-11T06:30:00Z"), ZoneOffset.UTC);
        store = new MetricCatalogStore(
                versions, entries, imports, mapper, new BackendMetricCatalog(), clock);
        store.initializeIfEmpty();
        service = new MetricDictionaryWorkbookService(
                store, imports, new MetricCatalogValidator(),
                new MetricCatalogDiffService(), mapper, clock);
    }

    @Test
    void exportsAndReimportsTheCompleteCatalogWithoutSemanticDrift() throws Exception {
        MetricCatalogStore.VersionSnapshot active = store.activeVersion();
        byte[] bytes = service.exportXlsx(active.id(), CatalogEntryQuery.all());
        String exportPath = System.getProperty("metric.dictionary.export.path");
        if (exportPath != null && !exportPath.isBlank()) {
            Path target = Path.of(exportPath);
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getSheet("指标字典")).isNotNull();
            assertThat(workbook.getSheet("指标主数据")).isNotNull();
            assertThat(workbook.getSheet("指标总览")).isNotNull();
            assertThat(workbook.getSheet("导出说明")).isNotNull();
            assertThat(workbook.getSheet("指标字典").getLastRowNum()).isEqualTo(99);
            var headers = workbook.getSheet("指标字典").getRow(0);
            var headerValues = new java.util.HashSet<String>();
            for (var cell : headers) {
                headerValues.add(cell.getStringCellValue());
            }
            assertThat(headerValues).contains("canonicalName", "allowedTags", "derivedFormula");
            assertThat(workbook.getSheet("指标总览").getRow(1).getCell(1).getCellFormula())
                    .contains("COUNTIF");
            assertThat(instructions(workbook, "导出范围")).isEqualTo("FULL");
            assertThat(instructions(workbook, "导出格式版本")).isEqualTo("2");
        }

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                "metric-dictionary.xlsx", bytes, store.draftVersion().revision());
        assertThat(preview.errors()).isEmpty();
        assertThat(preview.rows()).isEqualTo(99);
        assertThat(preview.diff().added()).isZero();
        assertThat(preview.diff().removed()).isZero();
        assertThat(preview.diff().changed()).isZero();
        service.commitImport(preview.jobId(), store.draftVersion().revision());
        assertThat(store.listAll(store.draftVersion().id())).hasSize(99);
    }

    @Test
    void rejectsFilteredExportAsAnImportableFullSnapshot() throws Exception {
        byte[] bytes = service.exportXlsx(store.activeVersion().id(),
                new CatalogEntryQuery(java.util.List.of("D2", "D5"), null, null, null, null, null, null, null, 0, 200));

        assertThatThrownBy(() -> service.validateImport(
                "filtered.xlsx", bytes, store.draftVersion().revision()))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("PARTIAL_SNAPSHOT_NOT_IMPORTABLE");
    }

    @Test
    void reportsFullSnapshotClearsSeparatelyFromMissingColumns() throws Exception {
        byte[] exported = service.exportXlsx(store.activeVersion().id(), CatalogEntryQuery.all());
        byte[] cleared;
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(exported));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheet("指标字典");
            int definitionColumn = -1;
            for (var cell : sheet.getRow(0)) {
                if ("definition".equals(cell.getStringCellValue())) {
                    definitionColumn = cell.getColumnIndex();
                }
            }
            assertThat(definitionColumn).isNotNegative();
            sheet.getRow(1).getCell(definitionColumn).setBlank();
            workbook.write(output);
            cleared = output.toByteArray();
        }

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                "full-clear.xlsx", cleared, store.draftVersion().revision());

        assertThat(preview.fullSnapshot()).isTrue();
        assertThat(preview.clearedTotal()).isGreaterThanOrEqualTo(1);
        assertThat(preview.cleared()).anySatisfy(item ->
                assertThat(item.field()).isEqualTo("definition"));
    }

    @Test
    void rejectsClearingRequiredDisplayNameInFullSnapshot() throws Exception {
        byte[] exported = service.exportXlsx(store.activeVersion().id(), CatalogEntryQuery.all());
        byte[] cleared;
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(exported));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            workbook.getSheet("指标字典").getRow(1).getCell(8).setBlank();
            workbook.write(output);
            cleared = output.toByteArray();
        }

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                "full-clear-required.xlsx", cleared, store.draftVersion().revision());

        assertThat(preview.errors())
                .extracting(MetricCatalogValidator.CatalogValidationIssue::code)
                .contains("REQUIRED_FIELD");
        assertThat(preview.cleared()).anySatisfy(item ->
                assertThat(item.field()).isEqualTo("displayName"));
    }

    private static String instructions(XSSFWorkbook workbook, String key) {
        var sheet = workbook.getSheet("导出说明");
        for (int index = 0; index <= sheet.getLastRowNum(); index++) {
            var row = sheet.getRow(index);
            if (row != null && key.equals(row.getCell(0).getStringCellValue())) {
                return row.getCell(1).getStringCellValue();
            }
        }
        return null;
    }

    @Test
    void importsTheAuthoritativeWorkbookWithTitleRowAndInheritedEvidence() throws Exception {
        // The fixture is the original workbook from Git 5736f47, verified against the bundled catalog.
        var workbook = new org.springframework.core.io.ClassPathResource("fixtures/dictionary-authoritative-5736f47.xlsx");
        byte[] bytes = workbook.getContentAsByteArray();
        String actualSha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        assertThat(actualSha).isEqualTo(new com.observability.metrics.BackendMetricCatalog().sourceSha256());

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                workbook.getFilename(), bytes,
                store.draftVersion().revision());

        assertThat(preview.rows()).isEqualTo(99);
        assertThat(preview.errors()).isEmpty();
    }

    @Test
    void rejectsMissingDictionarySheetAndOversizedColumnCount() throws Exception {
        byte[] missingSheet;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            workbook.createSheet("Sheet1");
            workbook.write(output);
            missingSheet = output.toByteArray();
        }
        assertThatThrownBy(() -> service.validateImport(
                "missing.xlsx", missingSheet, store.draftVersion().revision()))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("指标字典");

        byte[] tooWide;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var row = workbook.createSheet("指标字典").createRow(0);
            for (int index = 0; index < 101; index++) {
                row.createCell(index).setCellValue("列" + index);
            }
            row.getCell(0).setCellValue("指标ID");
            workbook.write(output);
            tooWide = output.toByteArray();
        }
        assertThatThrownBy(() -> service.validateImport(
                "wide.xlsx", tooWide, store.draftVersion().revision()))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("100");
    }

    @Test
    void invalidPreviewIsRecordedAsInvalidAndCannotBeCommitted() throws Exception {
        byte[] exported = service.exportXlsx(store.activeVersion().id(), CatalogEntryQuery.all());
        byte[] invalid;
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(exported));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            workbook.getSheet("指标字典").getRow(1).getCell(7).setCellValue("NOT_A_STATUS");
            workbook.write(output);
            invalid = output.toByteArray();
        }

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                "invalid.xlsx", invalid, store.draftVersion().revision());

        assertThat(preview.errors()).isNotEmpty();
        assertThat(imports.findById(preview.jobId()).orElseThrow().getStatus()).isEqualTo("INVALID");
        assertThatThrownBy(() -> service.commitImport(
                preview.jobId(), store.draftVersion().revision()))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("implementationStatus");
    }

    @Test
    void formulaCellsWithoutACachedResultFallBackInsteadOfImportingZero() throws Exception {
        byte[] exported = service.exportXlsx(store.activeVersion().id(), CatalogEntryQuery.all());

        byte[] withoutCache;
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(exported));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheet("指标字典");
            int priorityColumn = -1;
            for (var cell : sheet.getRow(0)) {
                if ("业务优先级".equals(cell.getStringCellValue())) {
                    priorityColumn = cell.getColumnIndex();
                }
            }
            assertThat(priorityColumn).isNotNegative();
            // A writer that drops formula caches (openpyxl does this on every save) leaves a
            // formula cell with no <v> behind. POI coerces that to the numeric 0, which used to
            // surface as INVALID_ENUM on businessPriority and as a silent "0" in every other
            // projected column. The import must treat it as blank and inherit the stored value.
            var priority = sheet.getRow(1).getCell(priorityColumn);
            priority.setBlank();
            priority.setCellFormula("IF(1=1,\"HIGH\",\"LOW\")");
            workbook.write(output);
            withoutCache = output.toByteArray();
        }

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                "exported-without-cache.xlsx", withoutCache, store.draftVersion().revision());

        assertThat(preview.errors()).isEmpty();
        assertThat(preview.diff().changed()).isZero();
    }

    @Test
    void escapesFormulaLikeTextDuringExport() throws Exception {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        var rows = new ArrayList<>(store.listAll(draft.id()));
        MetricCatalogDocument source = rows.get(0);
        var payload = new LinkedHashMap<>(source.payload());
        payload.put("displayName", "=HYPERLINK(\"https://invalid.example\")");
        rows.set(0, new MetricCatalogDocument(
                source.metricId(), source.dimension(), source.subDimension(), source.dataSource(),
                source.collection(), source.businessPriority(), source.implementationPriority(),
                source.implementationStatus(), "=HYPERLINK(\"https://invalid.example\")", payload));
        store.replaceDraft(rows, draft.revision());

        byte[] bytes = service.exportXlsx(store.draftVersion().id(), CatalogEntryQuery.all());
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            String displayName = workbook.getSheet("指标字典").getRow(1).getCell(8).getStringCellValue();
            assertThat(displayName).startsWith("'=");
        }
    }

    @Test
    void importsAnExplicitFullPayloadColumnAlongsideTheJsonEnvelope() throws Exception {
        byte[] exported = service.exportXlsx(store.activeVersion().id(), CatalogEntryQuery.all());
        byte[] changed;
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(exported));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheet("指标字典");
            int canonicalNameColumn = -1;
            for (var cell : sheet.getRow(0)) {
                if ("canonicalName".equals(cell.getStringCellValue())) {
                    canonicalNameColumn = cell.getColumnIndex();
                }
            }
            assertThat(canonicalNameColumn).isNotNegative();
            sheet.getRow(1).getCell(canonicalNameColumn).setCellValue("ai.agent.changed.for.import");
            workbook.write(output);
            changed = output.toByteArray();
        }

        MetricDictionaryWorkbookService.ImportPreview preview = service.validateImport(
                "full-payload-change.xlsx", changed, store.draftVersion().revision());

        assertThat(preview.errors()).isEmpty();
        assertThat(preview.diff().changed()).isEqualTo(1);
    }
}
