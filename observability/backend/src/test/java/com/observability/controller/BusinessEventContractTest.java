package com.observability.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.ApiResponse;
import com.observability.dto.BusinessEventIngestRequest;
import com.observability.service.BusinessEventQueryService;
import com.observability.service.BusinessEventService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BusinessEventContractTest {

    @Test
    void acceptsSnakeCasePayloadFromExistingFrontendSdk() throws Exception {
        String json = """
                {
                  "event_id": "event-1",
                  "session_id": "session-1",
                  "user_id": "user-1",
                  "event_type": "mbank_turn_client_timing",
                  "duration_ms": 321,
                  "app_version": "0.1.0",
                  "result": "completed"
                }
                """;

        BusinessEventIngestRequest request = new ObjectMapper()
                .readValue(json, BusinessEventIngestRequest.class);

        assertThat(request.getEventId()).isEqualTo("event-1");
        assertThat(request.getSessionId()).isEqualTo("session-1");
        assertThat(request.getUserId()).isEqualTo("user-1");
        assertThat(request.getEventType()).isEqualTo("mbank_turn_client_timing");
        assertThat(request.getDurationMs()).isEqualTo(321L);
        assertThat(request.getAppVersion()).isEqualTo("0.1.0");
    }

    @Test
    void bindsSnakeCaseTrustedAttributionInsteadOfSilentlyGoingAnonymous() {
        // 银行栈与本地脚本都写 system_key；缺别名时 Jackson 绑定为 null，
        // 请求会悄悄落到匿名分支，事件没有 system/producer，永远进不了受治理漏斗。
        String json = """
                {
                  "event_id": "pv-1",
                  "event_type": "mbank_page_view",
                  "page": "home",
                  "system_key": "mbank-demo",
                  "producer": "mobile-ai-bank-agent"
                }
                """;

        assertThatNoException().isThrownBy(() -> {
            BusinessEventIngestRequest request = new ObjectMapper()
                    .readValue(json, BusinessEventIngestRequest.class);
            assertThat(request.getSystemKey()).isEqualTo("mbank-demo");
            assertThat(request.getProducer()).isEqualTo("mobile-ai-bank-agent");
        });
    }

    @Test
    void acceptsControlledPageSessionHeartbeatAndClientTimingEvents() {
        BusinessEventService service = mock(BusinessEventService.class);

        BusinessEventController controller = new BusinessEventController(
                service,
                mock(BusinessEventQueryService.class));

        assertAccepted(controller, pageView());
        assertAccepted(controller, sessionEvent("mbank_session_start"));
        assertAccepted(controller, sessionEvent("mbank_online_heartbeat"));
        assertAccepted(controller, sessionEvent("mbank_question_submit"));
        assertAccepted(controller, sessionEvent("mbank_session_complete"));
        assertAccepted(controller, clientTiming());
        assertAccepted(controller, answerPresented());

        verify(service, org.mockito.Mockito.times(4)).ingestTrustedBrowserEvent(org.mockito.ArgumentMatchers.any());
        verify(service).ingestScopedPageView(org.mockito.ArgumentMatchers.any());
        verify(service).ingestScopedQuestion(org.mockito.ArgumentMatchers.any());
        verify(service).ingestTrustedAnswerPresented(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void unscopedLegacyEventReadsRefuseBeforeExposingInfrastructureDetails() {
        BusinessEventQueryService queryService = mock(BusinessEventQueryService.class);
        when(queryService.aggregate("mbank_page_view", null, null, null))
                .thenThrow(new IllegalStateException("secret jdbc endpoint"));
        when(queryService.getEventCount("mbank_page_view", null, null))
                .thenThrow(new IllegalStateException("secret jdbc endpoint"));
        BusinessEventController controller = new BusinessEventController(
                mock(BusinessEventService.class), queryService);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.agg("mbank_page_view", null, null, null,null,null))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class).hasMessage("NO_SYSTEM_SCOPE");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.count("mbank_page_view", null, null,null,null))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class).hasMessage("NO_SYSTEM_SCOPE");
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    @Test
    void rejectsAnswerPresentationWithoutClientIdentity() {
        BusinessEventController controller = new BusinessEventController(
                mock(BusinessEventService.class), mock(BusinessEventQueryService.class));
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventType("mbank_answer_presented");
        request.setSessionId("session-1");

        ApiResponse<Void> response = controller.ingest(request);

        assertThat(response.getCode()).isEqualTo(40002);
    }

    @Test
    void acceptsCorrelatedCardFunnelPayloadAndControlledEvents() {
        String json = """
                {
                  "event_id": "impression-1",
                  "session_id": "session-1",
                  "turn_id": "turn-search-1",
                  "event_type": "mbank_result_card_impression",
                  "search_id": "search-1",
                  "card_id": "card-transfer-1",
                  "exposure_id": "exposure-1",
                  "card_type": "transfer",
                  "position": 0
                }
                """;

        assertThatNoException().isThrownBy(() -> {
            BusinessEventIngestRequest request = new ObjectMapper()
                    .readValue(json, BusinessEventIngestRequest.class);
            BusinessEventService service = mock(BusinessEventService.class);

            BusinessEventController controller = new BusinessEventController(
                    service, mock(BusinessEventQueryService.class));

            assertAccepted(controller, request);
        });
    }

    @Test
    void rejectsFallbackOutcomeWithoutControlledReason() {
        BusinessEventService service = mock(BusinessEventService.class);
        BusinessEventController controller = new BusinessEventController(
                service, mock(BusinessEventQueryService.class));
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventType("mbank_turn_outcome");
        request.setEventId("outcome-1");
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setResult("fallback");

        ApiResponse<Void> response = controller.ingest(request);

        assertThat(response.getCode()).isEqualTo(40002);
    }

    private static void assertAccepted(BusinessEventController controller,
                                       BusinessEventIngestRequest request) {
        var directory = mock(com.observability.ingest.SystemDirectory.class);
        when(directory.systemKeyForProducer("test-producer")).thenReturn(java.util.Optional.of("test-system"));
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "systemDirectory", directory);
        request.setSystemKey("test-system");
        request.setProducer("test-producer");
        ApiResponse<Void> response = controller.ingest(request);
        assertThat(response.getCode()).isZero();
    }

    private static BusinessEventIngestRequest pageView() {
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventType("mbank_page_view");
        request.setPage("chat");
        return request;
    }

    private static BusinessEventIngestRequest sessionEvent(String eventType) {
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventType(eventType);
        request.setSessionId("session-1");
        return request;
    }

    private static BusinessEventIngestRequest clientTiming() {
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventType("mbank_turn_client_timing");
        request.setDurationMs(100L);
        request.setResult("completed");
        return request;
    }

    private static BusinessEventIngestRequest answerPresented() {
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventType("mbank_answer_presented");
        request.setEventId("presentation-1");
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setAnswerId("turn-1");
        request.setAnswerStatus("COMPLETED");
        request.setPresentationVersion(1);
        return request;
    }
}
