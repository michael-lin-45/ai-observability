package com.observability.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.catalog.CatalogRevisionConflictException;
import com.observability.metrics.catalog.MetricCatalogDocument;
import com.observability.metrics.catalog.MetricCatalogStore;
import com.observability.metrics.catalog.MetricDictionaryService;
import com.observability.metrics.catalog.MetricDictionaryWorkbookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MetricDictionaryControllerTest {

    private MetricDictionaryService dictionary;
    private MetricDictionaryWorkbookService workbooks;
    private MetricCatalogStore store;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        dictionary = mock(MetricDictionaryService.class);
        workbooks = mock(MetricDictionaryWorkbookService.class);
        store = mock(MetricCatalogStore.class);
        mvc = MockMvcBuilders.standaloneSetup(
                new MetricDictionaryController(dictionary, workbooks, store))
                .build();
    }

    @Test
    void listsDraftEntriesWithPagingEnvelope() throws Exception {
        MetricCatalogDocument row = new MetricCatalogDocument(
                "RUN-024", "D2", "Token消耗", "Prometheus同窗派生",
                "Prometheus recording rule派生", "PrometheusRecordingRule(RUN-014,REL-016)",
                "MEDIUM", "STANDARD", "AVAILABLE", "单轮交互平均总Token", Map.of());
        when(dictionary.listDraft(any())).thenReturn(
                new MetricDictionaryService.PageResult(List.of(row), 1, 0, 20));
        when(store.draftVersion()).thenReturn(version(2L, "2026-09-12.1-draft", "DRAFT", 4L));

        mvc.perform(get("/api/v1/metric-dictionary/entries")
                        .param("dimension", "D2", "D4")
                        .param("implementationStatus", "AVAILABLE", "WAITING_SOURCE")
                        .param("implementationMethod", "Prometheus recording rule派生,备注"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].metricId").value("RUN-024"))
                .andExpect(jsonPath("$.data.revision").value(4))
                .andExpect(jsonPath("$.data.total").value(1));
        verify(dictionary).listDraft(argThat(query -> query.dimension().equals(List.of("D2", "D4"))
                && query.implementationStatus().equals(List.of("AVAILABLE", "WAITING_SOURCE"))
                && query.implementationMethod().equals(List.of("Prometheus recording rule派生,备注"))));
    }

    @Test
    void downloadsXlsxWithStableServerGeneratedFileName() throws Exception {
        when(store.activeVersion()).thenReturn(version(1L, "2026-09-12.1", "ACTIVE", 0L));
        when(workbooks.exportXlsx(anyLong(), any())).thenReturn(new byte[]{1, 2, 3});

        mvc.perform(get("/api/v1/metric-dictionary/export.xlsx")
                        .param("implementationStatus", "WAITING_SOURCE", "WAITING_EXTERNAL"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("filename*=UTF-8''")))
                .andExpect(content().bytes(new byte[]{1, 2, 3}));
        verify(workbooks).exportXlsx(eq(1L), argThat(query ->
                query.implementationStatus().equals(List.of("WAITING_SOURCE", "WAITING_EXTERNAL"))));
    }

    @Test
    void mapsOptimisticRevisionConflictsToHttp409() throws Exception {
        when(dictionary.resetDraft(3L)).thenThrow(new CatalogRevisionConflictException(3L, 4L));

        mvc.perform(post("/api/v1/metric-dictionary/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsBytes(Map.of("revision", 3))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATALOG_REVISION_CONFLICT"));
    }

    private static MetricCatalogStore.VersionSnapshot version(
            Long id, String code, String state, Long revision) {
        return new MetricCatalogStore.VersionSnapshot(
                id, code, state, "MANUAL", "a".repeat(64), "b".repeat(64),
                null, 95, revision, Instant.EPOCH, null, null);
    }
}
