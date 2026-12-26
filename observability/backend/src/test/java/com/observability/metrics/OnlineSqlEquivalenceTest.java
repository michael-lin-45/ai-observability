package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OnlineSqlEquivalenceTest {
    private static final Instant FROM = Instant.parse("2026-12-24T23:55:00Z");
    private static final Instant TO = FROM.plusSeconds(300);
    private static final List<String> RAW = List.of("REL-016", "RUN-011", "RUN-012");
    private final SingleConnectionDataSource source = new SingleConnectionDataSource(
            "jdbc:h2:mem:;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "", true);
    private final JdbcTemplate db = new JdbcTemplate(source);
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final ObjectMapper mapper = new ObjectMapper();
    private final OnlineSnapshot snapshot = new OnlineSnapshot("sys-a", db, mapper, true);

    @BeforeEach
    void setUp() {
        db.execute("create table m1_state(domain_key varchar, generation bigint, revision bigint, test_time bigint)");
        db.execute("create table m1_seal(domain_key varchar, through_ms bigint)");
        db.execute("create table m1_entry(domain_key varchar, request_id varchar, metric_id varchar, end_ns bigint,"
                + " fact_key varchar, revision bigint, effective boolean, unique(domain_key, revision))");
        db.execute("create index m1_window on m1_entry(domain_key,effective,end_ns)");
        db.execute("create table metric_fact(system_key varchar, metric_id varchar, fingerprint varchar,"
                + " metric_value double, tags_json varchar, unique(system_key, fingerprint))");
        db.update("insert into m1_state values('sys-a',8,20,?)", TO.plusSeconds(120).toEpochMilli());
        db.update("insert into m1_seal values('sys-a',?)", TO.toEpochMilli());
    }

    @AfterEach
    void close() {
        source.destroy();
    }

    private void request(String system, String key, Instant at, int revision, long input, long output) throws Exception {
        for (String id : RAW) {
            long value = id.equals("REL-016") ? 1 : id.equals("RUN-011") ? input : output;
            db.update("insert into m1_entry values(?,?,?,?,?,?,true)", system, key, id,
                    at.getEpochSecond() * 1_000_000_000L + at.getNano(), key + id, revision++);
            db.update("insert into metric_fact values(?,?,?,?,?)", system, id, key + id, value,
                    mapper.writeValueAsString(catalog.describe(id).fixedTags()));
        }
    }

    private Map<String, MetricQueryResult> read() {
        var queries = List.of("RUN-011", "RUN-014", "REL-016").stream()
                .map(id -> catalog.governQuery(id, null, FROM, TO, "5m", Map.of())
                        .withGrantedSystemKeys(List.of("sys-a"))).toList();
        return snapshot.read(queries, catalog);
    }

    private static void unverified(MetricQueryResult result) {
        assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
        assertThat(result.source()).isEqualTo("fixed-batch/unverified");
        assertThat(result.points()).isEmpty();
        assertThat(result.rangeSummary()).isNull();
    }

    @Test
    void correctedOperandUsesOnlyActiveRevisionAndOwnSystemWithinNanosecondBounds() throws Exception {
        request("sys-a", "right", TO, 1, 7, 11);
        request("sys-b", "right", TO, 1, 101, 103);
        request("sys-a", "first", FROM.plusNanos(1), 4, 3, 5);
        // A correction keeps its predecessor's fact key and replaces the value in place.
        db.update("update m1_entry set effective=false where domain_key='sys-a' and revision=2");
        db.update("insert into m1_entry values('sys-a','right','RUN-011',?,'rightRUN-011',7,true)",
                TO.getEpochSecond() * 1_000_000_000L);
        // Missing facts at excluded instants must never enter the left join's result.
        for (Instant at : List.of(FROM, TO.plusNanos(1))) {
            db.update("insert into m1_entry values('sys-a','outside','RUN-011',?,'absent',?,true)",
                    at.getEpochSecond() * 1_000_000_000L + at.getNano(), at.equals(FROM) ? 8 : 9);
        }
        var results = read();
        assertThat(results.values()).hasSize(3).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(r.source()).isEqualTo("fixed-batch/online-r20-g8");
            assertThat(r.points()).extracting(MetricPoint::timestamp).containsExactly(TO);
        });
        assertThat(results.get("RUN-011").rangeSummary().value()).isEqualTo(10.0);
        assertThat(results.get("RUN-014").rangeSummary().value()).isEqualTo(26.0);
        assertThat(results.get("REL-016").rangeSummary().value()).isEqualTo(2.0);
    }

    @Test
    void absentFactCannotBeSuppliedByAnotherSystemOrAnotherMetric() throws Exception {
        request("sys-a", "r", TO, 1, 5, 7);
        db.update("update m1_entry set fact_key='missing' where metric_id='RUN-011'");
        db.update("insert into metric_fact values('sys-b','RUN-011','missing',17,'{}')");
        assertThat(read().values()).hasSize(3).allSatisfy(OnlineSqlEquivalenceTest::unverified);
        db.update("insert into metric_fact values('sys-a','RUN-012','missing',23,'{}')");
        assertThat(read().values()).hasSize(3).allSatisfy(OnlineSqlEquivalenceTest::unverified);
    }

    @Test
    void corruptNegativeMustNotHideEarlierSafeIntegerOverflow() throws Exception {
        // Corrupt storage only. Event order would cancel the increment before it breaches MAX_SAFE.
        request("sys-a", "late", FROM.plusSeconds(1), 7, -1, 0);
        request("sys-a", "max", FROM.plusSeconds(2), 1, (1L << 53) - 1, 0);
        request("sys-a", "inc", TO, 4, 1, 0);
        var results = read();
        unverified(results.get("RUN-011"));
        unverified(results.get("RUN-014"));
        assertThat(results.get("REL-016").rangeSummary().value()).isEqualTo(3.0);
    }
}
