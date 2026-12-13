package com.observability.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.MetricDictionaryDtos.RevisionRequest;
import com.observability.metrics.catalog.CatalogRevisionConflictException;
import com.observability.metrics.catalog.MetricCatalogDocument;
import com.observability.metrics.catalog.MetricCatalogStore;
import com.observability.metrics.catalog.MetricDictionaryService;
import com.observability.metrics.catalog.MetricDictionaryWorkbookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

    @Test
    void syncBaselineUpdatesDraftAndMapsRevisionConflicts() throws Exception {
        MetricCatalogStore.VersionSnapshot synced = new MetricCatalogStore.VersionSnapshot(
                2L, "2026-10-31.1-draft", "DRAFT", "BASELINE_SYNC",
                "c".repeat(64), "d".repeat(64), 1L, 95, 4L, Instant.EPOCH, null, null);
        when(dictionary.syncDraftToBaseline(3L)).thenReturn(synced);

        mvc.perform(post("/api/v1/metric-dictionary/sync-baseline")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsBytes(Map.of("revision", 3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.sourceType").value("BASELINE_SYNC"))
                .andExpect(jsonPath("$.data.revision").value(4));
        verify(dictionary).syncDraftToBaseline(3L);

        when(dictionary.syncDraftToBaseline(5L)).thenThrow(new CatalogRevisionConflictException(5L, 6L));
        mvc.perform(post("/api/v1/metric-dictionary/sync-baseline")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsBytes(Map.of("revision", 5))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATALOG_REVISION_CONFLICT"));
    }

    @Test
    void syncBaselineRequiresMetricDictionaryWriteAuthority() throws Exception {
        PreAuthorize annotation = MetricDictionaryController.class
                .getMethod("syncBaseline", RevisionRequest.class)
                .getAnnotation(PreAuthorize.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasAuthority('OBS_METRIC_DICT_WRITE')");

        when(dictionary.syncDraftToBaseline(3L)).thenReturn(
                version(2L, "2026-10-31.1-draft", "DRAFT", 4L));
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(SecuredControllerConfig.class);
            context.registerBean(MetricDictionaryController.class,
                    () -> new MetricDictionaryController(dictionary, workbooks, store));
            context.refresh();

            MetricDictionaryController secured = context.getBean(MetricDictionaryController.class);
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("reader", "n/a", "OBS_METRIC_DICT_READ"));
            assertThatThrownBy(() -> secured.syncBaseline(new RevisionRequest(3L)))
                    .isInstanceOf(AccessDeniedException.class);
            verify(dictionary, never()).syncDraftToBaseline(anyLong());

            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("writer", "n/a", "OBS_METRIC_DICT_WRITE"));
            assertThat(secured.syncBaseline(new RevisionRequest(3L))).isNotNull();
            verify(dictionary).syncDraftToBaseline(3L);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Configuration
    @EnableMethodSecurity
    static class SecuredControllerConfig {
    }

    private static MetricCatalogStore.VersionSnapshot version(
            Long id, String code, String state, Long revision) {
        return new MetricCatalogStore.VersionSnapshot(
                id, code, state, "MANUAL", "a".repeat(64), "b".repeat(64),
                null, 95, revision, Instant.EPOCH, null, null);
    }
}
