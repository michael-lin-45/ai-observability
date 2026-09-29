package com.observability.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.observability.dto.LogEntryVO;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Log queries are authorized by the server-side system scope, never by whatever the client sent
 * (design §N.2.2, ruling R-41 and invariant I-14).
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Import(LogQueryService.class)
class LogQueryServiceSystemScopeTest {

    @Autowired
    private LogRepository logRepository;

    @Autowired
    private LogQueryService logQueryService;

    @BeforeEach
    void seedOneRowPerSystem() {
        logRepository.deleteAll();
        logRepository.saveAndFlush(log("mbank-demo", "row of the demo system"));
        logRepository.saveAndFlush(log("openjiuwen", "row of the jiuwen system"));
    }

    @Test
    void anOmittedSystemKeyReadsExactlyTheAuthorizedRangeAndEchoesIt() {
        Map<String, Object> result = query(new SystemQueryScope(null, Set.of("mbank-demo", "openjiuwen")));

        assertThat(messages(result)).containsExactlyInAnyOrder("row of the demo system", "row of the jiuwen system");
        assertThat(result.get("applied_systems")).isEqualTo(List.of("mbank-demo", "openjiuwen"));
        assertThat(rows(result)).extracting(LogEntryVO::getSystemKey)
                .containsExactlyInAnyOrder("mbank-demo", "openjiuwen");
    }

    @Test
    void aPartialGrantNeverLeaksRowsOfTheUngantedSystem() {
        Map<String, Object> result = query(new SystemQueryScope(null, Set.of("openjiuwen")));

        assertThat(messages(result)).containsExactly("row of the jiuwen system");
        assertThat(result.get("totalElements")).isEqualTo(1L);
        assertThat(result.get("applied_systems")).isEqualTo(List.of("openjiuwen"));
    }

    @Test
    void anAccountWithoutAnyGrantSeesNothingInsteadOfEverySystem() {
        Map<String, Object> result = query(new SystemQueryScope(null, Set.of()));

        assertThat(messages(result)).isEmpty();
        assertThat(result.get("totalElements")).isEqualTo(0L);
        assertThat(result.get("applied_systems")).isEqualTo(List.of());
    }

    @Test
    void anExplicitSystemKeyNarrowsTheAuthorizedRange() {
        Map<String, Object> result = query(new SystemQueryScope("openjiuwen", Set.of("mbank-demo", "openjiuwen")));

        assertThat(messages(result)).containsExactly("row of the jiuwen system");
        assertThat(result.get("applied_systems")).isEqualTo(List.of("openjiuwen"));
    }

    @Test
    void anExplicitSystemKeyOutsideTheGrantIsRejectedRatherThanWidening() {
        assertThatThrownBy(() -> query(new SystemQueryScope("other-tenant", Set.of("mbank-demo"))))
                .isInstanceOf(AccessDeniedException.class);
    }

    private Map<String, Object> query(SystemQueryScope scope) {
        return logQueryService.queryLogs(
                null, null, null, null, null, null, null, 0, 50, scope);
    }

    @SuppressWarnings("unchecked")
    private List<LogEntryVO> rows(Map<String, Object> result) {
        return (List<LogEntryVO>) result.get("content");
    }

    private List<String> messages(Map<String, Object> result) {
        return rows(result).stream().map(LogEntryVO::getMessage).toList();
    }

    private LogEntity log(String systemKey, String message) {
        LogEntity entity = new LogEntity();
        entity.setSystemKey(systemKey);
        entity.setMessage(message);
        entity.setLevel("INFO");
        entity.setTraceId("trace-scope");
        entity.setTimestamp(Instant.now());
        return entity;
    }
}
