package com.observability.service;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Diagnose the actual DB boundary, without changing the service window or ACL. */
@DataJpaTest(showSql = false, properties = {
        "spring.application.name=session-window-precision",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class SessionListWindowPrecisionTest {
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired JdbcTemplate jdbc;

    @Test
    void nanosecondFixtureAtUpperBoundaryCanRoundOutsideItsOwnQueryWindow() {
        Instant source = Instant.parse("2026-10-01T10:00:00.123456700Z");
        Session row = new Session();
        row.setSystemKey("precision-system");
        row.setProducer("precision-producer");
        row.setSessionId("precision-session");
        row.setStartTime(source);
        sessions.saveAndFlush(row);
        Instant stored = jdbc.queryForObject(
                "select start_time from sessions where session_id='precision-session'",
                OffsetDateTime.class).toInstant();
        assertThat(stored).isEqualTo(Instant.parse("2026-10-01T10:00:00.123457Z"));
        assertThat(stored).isAfter(source);
        SessionService service = new SessionService(sessions, turns, mock(SpanRepository.class));
        SystemQueryScope grant = new SystemQueryScope(null, Set.of("precision-system"));
        Map<String, Object> excluded = service.listSessions(source.minusSeconds(60), source,
                null, null, null, null, null, null, 0, 20, grant);
        assertThat((List<?>) excluded.get("content")).isEmpty();
        Map<String, Object> included = service.listSessions(source.minusSeconds(60), stored,
                null, null, null, null, null, null, 0, 20, grant);
        assertThat((List<?>) included.get("content")).hasSize(1);
        assertThat(included.get("applied_systems")).isEqualTo(List.of("precision-system"));
    }
}
