package com.observability.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.repository.SpanRepository;
import com.observability.security.*;
import com.observability.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real catalog and auxiliary service, no fabricated IllegalArgumentException for invalid queries. */
class MetricsQueryControllerAuxiliaryWindowTest {
    private final MetricQueryPort port = mock(MetricQueryPort.class);
    private final SpanRepository spans = mock(SpanRepository.class);
    private final SystemScopeService scopes = mock(SystemScopeService.class);
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private MockMvc mvc;

    @BeforeEach void setup() {
        when(scopes.requireReadableSystems(any(), any())).thenReturn(List.of("bank"));
        when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(any(),any(),any())).thenReturn(List.of());
        when(port.query(any())).thenAnswer(c -> MetricQueryResult.noData(c.getArgument(0), "sql"));
        var mapper = new ObjectMapper();
        var service = new MetricsQueryService(null,null,null,spans,mapper,null,null,catalog,null,null);
        ReflectionTestUtils.setField(service,"scopedAuxiliaryMetrics",new ScopedAuxiliaryMetrics(port,catalog,mapper));
        var controller = new MetricsQueryController(service,catalog,
                Clock.fixed(Instant.parse("2026-11-08T00:00:00Z"),ZoneOffset.UTC),Duration.ofMinutes(1),scopes);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver()).build();
    }

    @ParameterizedTest @ValueSource(ints={0,-1,169})
    void invalidHoursAre400BeforeAnySourceRead(int hours) throws Exception {
        mvc.perform(get("/api/v1/metrics/trend").param("hours",String.valueOf(hours)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(port,spans);
    }
    @ParameterizedTest @ValueSource(strings={"1m","15m","garbage"})
    void unsupportedHistoryStepIs400BeforeAnySourceRead(String step) throws Exception {
        mvc.perform(get("/api/v1/metrics/history").param("step",step))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(port,spans);
    }
    @Test void reversedOrOversizeRangeIs400() throws Exception {
        for (String from : List.of("2026-11-09T00:00:00Z","2026-08-09T00:00:00Z")) {
            mvc.perform(get("/api/v1/metrics/history").param("from",from)
                    .param("to","2026-11-08T00:00:00Z")).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(port,spans);
    }
    @Test void anExplicitOldEndDoesNotMoveTheMissingStartAwayFromItsExistingNowDefault() throws Exception {
        mvc.perform(get("/api/v1/metrics/history").param("to","2026-11-07T00:00:00Z"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(port,spans);
    }
    @Test void malformedExternalTimeIs400AtBinding() throws Exception {
        mvc.perform(get("/api/v1/metrics/history").param("from","2026-11-07T22:34:51:00"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(port,spans);
    }
    @Test void validEmptyHistoryKeepsEmptyDataAndStatesAndScope() throws Exception {
        mvc.perform(get("/api/v1/metrics/history")).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.meta.applied_systems[0]").value("bank"))
                .andExpect(jsonPath("$.meta.source_states.RUN-005").value("NO_DATA"));
        verify(port,atLeastOnce()).query(any());
    }
    @ParameterizedTest @ValueSource(ints={25,72,168})
    void extendedTrendHoursRemainAvailable(int hours) throws Exception {
        mvc.perform(get("/api/v1/metrics/trend").param("hours", String.valueOf(hours)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.tokens.length()").value(hours * 2));
        verify(port, atLeastOnce()).query(any());
    }
    @ParameterizedTest @ValueSource(strings={"1h","1d"})
    void expandedHistoryStepsRemainAvailable(String step) throws Exception {
        mvc.perform(get("/api/v1/metrics/history").param("step", step)).andExpect(status().isOk());
        verify(port, atLeastOnce()).query(any());
    }
    @Test void validEmptyTrendKeepsNullSamplesAndSourceStates() throws Exception {
        String body=mvc.perform(get("/api/v1/metrics/trend").param("hours","6"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.meta.source_states.RUN-011").value("NO_DATA"))
                .andReturn().getResponse().getContentAsString();
        var data=new ObjectMapper().readTree(body).path("data");
        assertThat(data.path("tokens")).hasSize(12);assertThat(data.path("tokens")).allSatisfy(x -> assertThat(x.isNull()).isTrue());
        assertThat(data.path("requests")).allSatisfy(x -> assertThat(x.isNull()).isTrue());
    }
    @Test void admissionDoesNotConvertAStoreIllegalArgumentExceptionInto400() {
        doThrow(new IllegalArgumentException("store-failure-fixture")).when(port).query(any());
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/metrics/history")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class).hasStackTraceContaining("store-failure-fixture");
    }
    @Test void authorizationRefusalWinsOverInvalidHours() {
        when(scopes.requireReadableSystems(any(),any())).thenThrow(new AccessDeniedException("fixture-refused"));
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/metrics/trend").param("hours","72")))
                .hasRootCauseInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(port,spans);
    }
}
