package com.observability.service;

import com.observability.dto.BusinessEventIngestRequest;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricIngestPort;
import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 终态一次性闭合入库（WP-6 / TRN-BE-03 的服务端半边）。
 *
 * <p>闭合轮次的判据：① 不依赖此前的 {@code mbank_question_submit}（取消与前置短路轮次也是真实事实）；
 * ② 三元组原样落库；③ 同一 {@code (systemKey, producer, turnId)} 重放幂等，绝不双计。</p>
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"})
class SettledTurnIngestTest {

    @Autowired
    BusinessEventRepository events;

    private BusinessEventService service;

    @BeforeEach
    void setUp() {
        // Projection into metric_fact is a separate contract; this test owns the closure write itself.
        BusinessEventMetricProjector noProjection =
                new BusinessEventMetricProjector(mock(MetricIngestPort.class),
                        mock(BackendMetricCatalog.class)) {
                    @Override
                    public void project(BusinessEvent event) {
                        // no-op
                    }
                };
        service = new BusinessEventService(events, noProjection);
    }

    @Test
    void closesATurnWithoutAnyPriorQuestionOrUser() {
        BusinessEventIngestRequest settled = settledTurn("turn-a", "2026-12-12T10:04:50Z",
                "FAILURE", "CONTEXT_LIMIT_FAILURE");

        assertThat(service.ingestSettledTurnOutcome(settled)).isTrue();

        List<BusinessEvent> rows = events.findAll();
        assertThat(rows).hasSize(1);
        BusinessEvent row = rows.get(0);
        assertThat(row.getSource()).isEqualTo("settled-turn-push");
        assertThat(row.getAdmittedAt()).isEqualTo(java.time.Instant.parse("2026-12-12T10:04:50Z"));
        assertThat(row.getTechnicalOutcome()).isEqualTo("FAILURE");
        assertThat(row.getInferenceStatus()).isEqualTo("CONTEXT_LIMIT_FAILURE");
        assertThat(row.getUserId()).isNull();
    }

    @Test
    void replaysOfTheSameTurnAreIdempotentEvenWithADifferentSessionId() {
        BusinessEventIngestRequest first = settledTurn("turn-a", "2026-12-12T10:04:50Z", "SUCCESS", "ENTERED");
        first.setSessionId("session-1");
        BusinessEventIngestRequest replay = settledTurn("turn-a", "2026-12-12T10:04:50Z", "SUCCESS", "ENTERED");
        replay.setSessionId("session-2");

        assertThat(service.ingestSettledTurnOutcome(first)).isTrue();
        assertThat(service.ingestSettledTurnOutcome(replay)).isFalse();
        assertThat(events.findAll()).hasSize(1);
    }

    @Test
    void acceptsACancelledTurnWithItsControlledTerminal() {
        BusinessEventIngestRequest cancelled = settledTurn("turn-c", "2026-12-12T10:01:00Z",
                "CANCELLED", "NOT_ENTERED");
        cancelled.setResult("cancelled");

        assertThat(service.ingestSettledTurnOutcome(cancelled)).isTrue();
        assertThat(events.findAll()).singleElement()
                .satisfies(row -> assertThat(row.getTechnicalOutcome()).isEqualTo("CANCELLED"));
    }

    @Test
    void requiresATurnIdentity() {
        BusinessEventIngestRequest missingTurn = settledTurn(null, "2026-12-12T10:01:00Z", "SUCCESS", "ENTERED");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.ingestSettledTurnOutcome(missingTurn))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void stripsPlaceholderIdentitiesFromTrustedBrowserEvents() {
        BusinessEventIngestRequest placeholder = new BusinessEventIngestRequest();
        placeholder.setEventId("pv-1");
        placeholder.setEventType("mbank_page_view");
        placeholder.setPage("home");
        placeholder.setSessionId("session-1");
        placeholder.setUserId("未采集");
        placeholder.setSystemKey("mbank-demo");
        placeholder.setProducer("mobile-ai-bank-agent");

        assertThat(service.ingestTrustedBrowserEvent(placeholder)).isTrue();

        BusinessEvent row = events.findAll().get(0);
        assertThat(row.getUserId()).isNull();
        assertThat(row.getSource()).isEqualTo("bff");
    }

    @Test
    void keepsUpperAndLowercaseUnknownOutOfTheVisitorColumn() {
        assertThat(BusinessEventService.countableIdentity("UNKNOWN")).isNull();
        assertThat(BusinessEventService.countableIdentity("unknown")).isNull();
        assertThat(BusinessEventService.countableIdentity(" 未采集 ")).isNull();
        assertThat(BusinessEventService.countableIdentity("user_042")).isEqualTo("user_042");
        // 自动化标识保留原值，供两侧指标按前缀一致滤除。
        assertThat(BusinessEventService.countableIdentity("test-e2e-01")).isEqualTo("test-e2e-01");
    }

    private static BusinessEventIngestRequest settledTurn(String turn, String admittedAt,
                                                          String outcome, String inference) {
        var request = new BusinessEventIngestRequest();
        request.setEventId("outcome-" + turn);
        request.setEventType("mbank_turn_outcome");
        request.setSessionId("session-1");
        request.setTurnId(turn);
        request.setResult("completed");
        request.setSystemKey("mbank-demo");
        request.setProducer("mobile-ai-bank-agent");
        request.setAdmittedAt(admittedAt);
        request.setTechnicalOutcome(outcome);
        request.setInferenceStatus(inference);
        return request;
    }
}
