package com.observability.service;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class SessionServiceListWindowTest {

    private static final Instant NOW = Instant.parse("2026-09-04T08:00:00Z");

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository sessionTurnRepository;

    @Test
    void recentlyActivePhoneSessionIsListedEvenWhenStartTimeIsOlderThanDefaultWindow() {
        sessionRepository.save(session(
                "100888",
                NOW.minus(Duration.ofDays(30)),
                NOW.minus(Duration.ofMinutes(2))));
        sessionRepository.save(session(
                "idle-old",
                NOW.minus(Duration.ofDays(30)),
                NOW.minus(Duration.ofDays(20))));
        sessionRepository.save(session(
                "fresh-seed",
                NOW.minus(Duration.ofHours(1)),
                NOW.minus(Duration.ofMinutes(50))));

        SessionService service = new SessionService(
                sessionRepository,
                sessionTurnRepository,
                mock(SpanRepository.class));

        Map<String, Object> page = service.listSessions(
                NOW.minus(Duration.ofDays(7)), NOW, null, null, null,
                null, null, null, 0, 10, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        assertThat(content).extracting(row -> row.get("sessionId"))
                .containsExactly("100888", "fresh-seed")
                .doesNotContain("idle-old");
        assertThat(content.get(0).get("time")).isEqualTo("2026-09-04 15:58:00");
        assertThat(sessionRepository.findAllByLastActivityBetween(
                NOW.minus(Duration.ofDays(7)), NOW))
                .extracting(Session::getSessionId)
                .containsExactly("100888", "fresh-seed");
    }

    @Test
    void listBySessionIdReturnsExactMatchInsideWindow() {
        sessionRepository.save(session(
                "100888",
                NOW.minus(Duration.ofHours(2)),
                NOW.minus(Duration.ofMinutes(2))));
        sessionRepository.save(session(
                "fresh-seed",
                NOW.minus(Duration.ofHours(1)),
                NOW.minus(Duration.ofMinutes(50))));

        SessionService service = new SessionService(
                sessionRepository,
                sessionTurnRepository,
                mock(SpanRepository.class));

        Map<String, Object> page = service.listSessions(
                NOW.minus(Duration.ofDays(7)), NOW, null, null, null,
                "100888", null, null, 0, 10, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        assertThat(content).extracting(row -> row.get("sessionId"))
                .containsExactly("100888");
        assertThat(page.get("totalElements")).isEqualTo(1L);
    }

    @Test
    void omittingFromAndToReturnsAllHistoricalSessionsWithoutSevenDayCutoff() {
        sessionRepository.save(session(
                "recent-session",
                NOW.minus(Duration.ofHours(2)),
                NOW.minus(Duration.ofMinutes(10))));
        sessionRepository.save(session(
                "older-than-7d",
                NOW.minus(Duration.ofDays(45)),
                NOW.minus(Duration.ofDays(40))));
        sessionRepository.save(session(
                "older-than-90d",
                NOW.minus(Duration.ofDays(120)),
                NOW.minus(Duration.ofDays(115))));

        SessionService service = new SessionService(
                sessionRepository,
                sessionTurnRepository,
                mock(SpanRepository.class));

        Map<String, Object> allPage = service.listSessions(
                null, null, null, null, null,
                null, null, null, 0, 10, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> allContent = (List<Map<String, Object>>) allPage.get("content");
        assertThat(allContent).extracting(row -> row.get("sessionId"))
                .containsExactly("recent-session", "older-than-7d", "older-than-90d");
        assertThat(allPage.get("totalElements")).isEqualTo(3L);

        Map<String, Object> last90dPage = service.listSessions(
                NOW.minus(Duration.ofDays(90)), null, null, null, null,
                null, null, null, 0, 10, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> last90dContent = (List<Map<String, Object>>) last90dPage.get("content");
        assertThat(last90dContent).extracting(row -> row.get("sessionId"))
                .containsExactly("recent-session", "older-than-7d");
        assertThat(last90dPage.get("totalElements")).isEqualTo(2L);
    }

    @Test
    void beijingDayIncludesLastMicrosecondButNotNextMidnightOrOtherSystems() {
        Instant start = Instant.parse("2026-09-03T16:00:00Z");
        Instant end = Instant.parse("2026-09-04T15:59:59.999999Z");
        sessionRepository.save(session("last", start, end));
        sessionRepository.save(session("next", start, end.plusNanos(1000)));
        Session other = session("hidden", start, end);
        other.setSystemKey("unrelated");
        sessionRepository.save(other);
        var service = new SessionService(sessionRepository, sessionTurnRepository, mock(SpanRepository.class));
        var page = service.listSessions(start, end, null, null, null, null, null, null, 0, 10,
                new com.observability.security.SystemQueryScope("mbank-demo", java.util.Set.of("mbank-demo")));
        assertThat(page.get("totalElements")).isEqualTo(1L);
        assertThat(((Map<?, ?>) ((List<?>) page.get("content")).get(0)).get("sessionId")).isEqualTo("last");
    }

    private static Session session(String sessionId, Instant start, Instant end) {
        return Session.builder().systemKey("mbank-demo").producer("mobile-ai-bank-agent")
                .sessionId(sessionId)
                .userId("phone-user")
                .channel("app")
                .startTime(start)
                .endTime(end)
                .turnCount(1)
                .status("completed")
                .build();
    }
}
