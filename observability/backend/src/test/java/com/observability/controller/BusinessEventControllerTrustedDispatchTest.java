package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.BusinessEventIngestRequest;
import com.observability.ingest.SystemDirectory;
import com.observability.service.BusinessEventQueryService;
import com.observability.service.BusinessEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WP-1 平台侧统一受信任分发（BFF-BE-01 / 03 / 04 的平台半边）。
 *
 * <p>旧实现的 {@code validScopedDemoEvent} 只硬编码放行 5 类事件，且 {@code DEMO_PAGES} 漏了
 * {@code home}，其余带 {@code systemKey}/{@code producer} 的事件全部落到 {@code else} 分支被当成
 * {@code question_submit} 返回 40002 —— 这正是匿名入口隔离后浏览器漏斗断流的根因。</p>
 */
class BusinessEventControllerTrustedDispatchTest {

    private static final String SYSTEM = "mbank-demo";
    private static final String PRODUCER = "mobile-ai-bank-agent";
    private static final String JIUWEN_SYSTEM = "mobile-bank-jiuwen-java";
    private static final String JIUWEN_PRODUCER = "mobile-bank-jiuwen-java-workflow";

    private BusinessEventService service;
    private BusinessEventController controller;

    @BeforeEach
    void setUp() {
        service = mock(BusinessEventService.class);
        SystemDirectory directory = mock(SystemDirectory.class);
        when(directory.systemKeyForProducer(PRODUCER)).thenReturn(Optional.of(SYSTEM));
        when(directory.systemKeyForProducer(JIUWEN_PRODUCER)).thenReturn(Optional.of(JIUWEN_SYSTEM));
        when(service.ingest(any())).thenReturn(true);
        when(service.ingestScopedPageView(any())).thenReturn(true);
        when(service.ingestScopedQuestion(any())).thenReturn(true);
        when(service.ingestScopedOutcome(any())).thenReturn(true);
        when(service.ingestSettledTurnOutcome(any())).thenReturn(true);
        when(service.ingestScopedSuggestionImpression(any())).thenReturn(true);
        when(service.ingestScopedSessionInterruption(any())).thenReturn(true);
        when(service.ingestTrustedBrowserEvent(any())).thenReturn(true);
        when(service.ingestTrustedAnswerPresented(any())).thenReturn(true);
        controller = new BusinessEventController(service, mock(BusinessEventQueryService.class));
        ReflectionTestUtils.setField(controller, "systemDirectory", directory);
    }

    @Test
    void rejectsAForgedProducerThatDoesNotBelongToTheClaimedSystem() {
        // BFF-BE-01 的平台侧：即使客户端伪造 systemKey/producer 组合，也必须按目录严格匹配拒收。
        BusinessEventIngestRequest forged = pageView("home", "other-sys", "fake");

        ApiResponse<Void> response = controller.ingest(forged);

        assertThat(response.getCode()).isEqualTo(40002);
        verify(service, never()).ingestScopedPageView(any());
        verify(service, never()).ingest(any());
    }

    @Test
    void acceptsHomePageWhichTheOldWhitelistRejected() {
        // BFF-BE-03：home 页面此前不在 DEMO_PAGES，会误报 40002。
        assertThat(controller.ingest(pageView("home", SYSTEM, PRODUCER)).getCode()).isZero();
        verify(service).ingestScopedPageView(any());
    }

    @Test
    void dispatchesEveryBrowserEventThroughTheUnifiedTrustedBranch() {
        // BFF-BE-03：13 类浏览器交互事件 + 客户端中断全部可入库，不再落入 question_submit 分支。
        for (String eventType : List.of(
                "mbank_page_view", "mbank_session_start", "mbank_session_complete",
                "mbank_online_heartbeat", "mbank_turn_client_timing", "mbank_suggestion_click",
                "mbank_card_click", "mbank_human_click", "mbank_result_card_impression",
                "mbank_result_card_click", "mbank_business_flow_started",
                "mbank_business_flow_completed", "mbank_session_interrupted")) {
            ApiResponse<Void> response = controller.ingest(browserEvent(eventType));
            assertThat(response.getCode()).as("event %s", eventType).isZero();
        }
        verify(service, never()).ingestScopedQuestion(any());
    }

    @Test
    void routesServerAuthorityEventsToTheirOwnBranches() {
        assertThat(controller.ingest(questionSubmit()).getCode()).isZero();
        verify(service).ingestScopedQuestion(any());

        assertThat(controller.ingest(answerPresented()).getCode()).isZero();
        verify(service).ingestTrustedAnswerPresented(any());

        assertThat(controller.ingest(turnOutcome()).getCode()).isZero();
        verify(service).ingestScopedOutcome(any());
    }

    @Test
    void routesAClosedTripleToTheSettledTurnPath() {
        // BFF-BE-04 / TRN-BE-01：带闭合三元组的服务端终态走闭合入库，不再强绑前置提问。
        BusinessEventIngestRequest settled = turnOutcome();
        settled.setAdmittedAt("2026-12-12T10:04:50Z");
        settled.setTechnicalOutcome("FAILURE");
        settled.setInferenceStatus("CONTEXT_LIMIT_FAILURE");
        settled.setResult("error");
        settled.setOutcomeReason("UPSTREAM_ERROR");

        assertThat(controller.ingest(settled).getCode()).isZero();
        verify(service).ingestSettledTurnOutcome(any());
        verify(service, never()).ingestScopedOutcome(any());
    }

    @Test
    void rejectsPartialOrUncontrolledClosureFields() {
        BusinessEventIngestRequest partial = turnOutcome();
        partial.setAdmittedAt("2026-12-12T10:04:50Z");
        assertThat(controller.ingest(partial).getCode()).isEqualTo(40002);

        BusinessEventIngestRequest badOutcome = turnOutcome();
        badOutcome.setAdmittedAt("2026-12-12T10:04:50Z");
        badOutcome.setTechnicalOutcome("MAYBE");
        badOutcome.setInferenceStatus("ENTERED");
        assertThat(controller.ingest(badOutcome).getCode()).isEqualTo(40002);

        BusinessEventIngestRequest badInference = turnOutcome();
        badInference.setAdmittedAt("2026-12-12T10:04:50Z");
        badInference.setTechnicalOutcome("SUCCESS");
        badInference.setInferenceStatus("SOMETIMES");
        assertThat(controller.ingest(badInference).getCode()).isEqualTo(40002);

        verify(service, never()).ingestSettledTurnOutcome(any());
    }

    @Test
    void acceptsBothBankStacksThroughTheirOwnRegisteredProducer() {
        assertThat(controller.ingest(pageView("home", SYSTEM, PRODUCER)).getCode()).isZero();
        assertThat(controller.ingest(pageView("home", JIUWEN_SYSTEM, JIUWEN_PRODUCER)).getCode()).isZero();
        verify(service, org.mockito.Mockito.times(2)).ingestScopedPageView(any());
    }

    @Test
    void rejectsUnknownPagesAndOversizedIdentifiers() {
        assertThat(controller.ingest(pageView("vault", SYSTEM, PRODUCER)).getCode()).isEqualTo(40002);
        BusinessEventIngestRequest longId = pageView("home", SYSTEM, PRODUCER);
        longId.setUserId("u".repeat(65));
        assertThat(controller.ingest(longId).getCode()).isEqualTo(40002);
    }

    private static BusinessEventIngestRequest pageView(String page, String system, String producer) {
        var request = new BusinessEventIngestRequest();
        request.setEventId("pv-" + page);
        request.setEventType("mbank_page_view");
        request.setPage(page);
        request.setSessionId("session-1");
        request.setUserId("user_042");
        request.setSystemKey(system);
        request.setProducer(producer);
        return request;
    }

    private static BusinessEventIngestRequest browserEvent(String eventType) {
        var request = new BusinessEventIngestRequest();
        request.setEventId("evt-" + eventType);
        request.setEventType(eventType);
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setUserId("user_042");
        request.setSystemKey(SYSTEM);
        request.setProducer(PRODUCER);
        request.setPage("chat");
        request.setChannel("app");
        if ("mbank_page_view".equals(eventType)) {
            request.setPage("home");
        }
        if ("mbank_turn_client_timing".equals(eventType)) {
            request.setDurationMs(1200L);
            request.setResult("completed");
        }
        if ("mbank_suggestion_click".equals(eventType) || "mbank_suggestion_impression".equals(eventType)) {
            request.setSuggestionId("prompt-home-0");
            request.setExposureId("exposure-1");
        }
        if ("mbank_card_click".equals(eventType)) {
            request.setCardType("WEALTH_PRODUCT");
        }
        if ("mbank_human_click".equals(eventType)) {
            request.setSource("chat_bar");
        }
        if (eventType.startsWith("mbank_result_card")) {
            request.setCardType("FUND_PRODUCT");
            request.setSearchId("search-1");
            request.setCardId("card-1");
            request.setExposureId("exposure-1");
            request.setPosition(0);
            request.setActionType("primary_action");
        }
        if (eventType.startsWith("mbank_business_flow")) {
            request.setFlowId("flow-1");
            request.setCardId("card-1");
            request.setBusinessType("fund_purchase");
            request.setResult("SUCCESS");
        }
        return request;
    }

    private static BusinessEventIngestRequest questionSubmit() {
        var request = new BusinessEventIngestRequest();
        request.setEventId("question-1");
        request.setEventType("mbank_question_submit");
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setUserId("user_042");
        request.setSystemKey(SYSTEM);
        request.setProducer(PRODUCER);
        return request;
    }

    private static BusinessEventIngestRequest answerPresented() {
        var request = new BusinessEventIngestRequest();
        request.setEventId("presented-1");
        request.setEventType("mbank_answer_presented");
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setAnswerId("turn-1");
        request.setAnswerStatus("COMPLETED");
        request.setPresentationVersion(1);
        request.setSystemKey(SYSTEM);
        request.setProducer(PRODUCER);
        return request;
    }

    private static BusinessEventIngestRequest turnOutcome() {
        var request = new BusinessEventIngestRequest();
        request.setEventId("outcome-1");
        request.setEventType("mbank_turn_outcome");
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setResult("completed");
        request.setSystemKey(SYSTEM);
        request.setProducer(PRODUCER);
        return request;
    }
}
