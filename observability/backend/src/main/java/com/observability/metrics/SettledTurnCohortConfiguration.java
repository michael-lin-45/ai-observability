package com.observability.metrics;

import com.observability.repository.BusinessEventRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * RUN-016 / AGT-002 read the platform's own settled-turn facts. No bank process, reverse HTTP
 * call or read token is involved, so a fresh local stack produces values without configuration.
 */
@Configuration(proxyBeanMethods = false)
class SettledTurnCohortConfiguration {

    @Bean
    SettledTurnCohortQuery settledTurnCohortQuery(BusinessEventRepository events) {
        return new SettledTurnCohortQuery((systems, from, to) -> read(events, systems, from, to));
    }

    private static List<SettledTurnCohortQuery.ClosedTurn> read(
            BusinessEventRepository events, List<String> systems, Instant from, Instant to) {
        if (events == null || systems == null || systems.isEmpty()) {
            return List.of();
        }
        return events.settledTurnOutcomes(systems, from, to).stream()
                .map(row -> new SettledTurnCohortQuery.ClosedTurn(
                        (String) row[0],
                        (String) row[1],
                        instant(row[2]),
                        (String) row[3],
                        (String) row[4],
                        instant(row[5])))
                .filter(Objects::nonNull)
                .toList();
    }

    private static Instant instant(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof LocalDateTime local) {
            return local.toInstant(ZoneOffset.UTC);
        }
        if (value instanceof java.util.Date date) {
            return date.toInstant();
        }
        return null;
    }
}
