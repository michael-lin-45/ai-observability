package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OnlineWindowIsolationTest {
    private static final Instant START = Instant.parse("2026-12-24T23:55:00Z");
    private static final Instant MID = START.plusSeconds(300);
    private static final Instant END = MID.plusSeconds(300);
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final ObjectMapper mapper = new ObjectMapper();
    private final SingleConnectionDataSource source = new SingleConnectionDataSource(
            "jdbc:h2:mem:;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "", true);
    private int changes;
    private int loads;
    private final JdbcTemplate db = new JdbcTemplate(source) {
        @Override public void query(String sql, RowCallbackHandler handler, Object... args) {
            super.query(sql, handler, args);
            loads++;
            // Publish a replacement after all rows were consumed but before the generation recheck.
            if (changes > 0) {
                changes--;
                update("update metric_fact set metric_value=metric_value+100 where fingerprint='a-RUN-011'");
                update("update m1_state set generation=generation+1, revision=revision+1");
            }
        }
    };
    private final OnlineSnapshot snapshot = new OnlineSnapshot("sys-a", db, mapper, true);
    private int revision;

    @BeforeEach
    void setUp() throws Exception {
        db.execute("create table m1_state(domain_key varchar, generation bigint, revision bigint, test_time bigint)");
        db.execute("create table m1_seal(domain_key varchar, through_ms bigint)");
        db.execute("create table m1_entry(domain_key varchar, request_id varchar, metric_id varchar, end_ns bigint,"
                + " fact_key varchar, revision bigint, effective boolean)");
        db.execute("create table metric_fact(system_key varchar, metric_id varchar, fingerprint varchar,"
                + " metric_value bigint, tags_json varchar)");
        db.update("insert into m1_state values('sys-a',4,9,?)", END.plusSeconds(120).toEpochMilli());
        db.update("insert into m1_seal values('sys-a',?)", END.toEpochMilli());
        request("a", MID.minusSeconds(10), "alpha", 2, 3);
        request("b", MID, "beta", 7, 8);
        request("c", END, "alpha", 11, 19);
    }

    @AfterEach
    void close() {
        source.destroy();
    }

    private void request(String key, Instant at, String model, int input, int output) throws Exception {
        for (var id : List.of("REL-016", "RUN-011", "RUN-012")) {
            var tags = new HashMap<>(catalog.describe(id).fixedTags());
            if (!id.equals("REL-016")) tags.put("model", model);
            int value = id.equals("REL-016") ? 1 : id.equals("RUN-011") ? input : output;
            db.update("insert into m1_entry values('sys-a',?,?,?,?,?,true)",
                    key, id, at.getEpochSecond() * 1_000_000_000L, key + "-" + id, ++revision);
            db.update("insert into metric_fact values('sys-a',?,?,?,?)",
                    id, key + "-" + id, value, mapper.writeValueAsString(tags));
        }
    }

    private MetricQuery query(String id, Instant from, Instant to) {
        return catalog.governQuery(id, null, from, to, "5m", Map.of()).withGrantedSystemKeys(List.of("sys-a"));
    }

    private List<MetricQuery> six() {
        var filtered = catalog.governQuery("RUN-011", null, START, END, "5m", Map.of("model", "alpha"))
                .withGrantedSystemKeys(List.of("sys-a"));
        return List.of(filtered, query("RUN-012", START, END), query("RUN-014", START, END),
                query("RUN-024", START, END), query("REL-016", START, END), query("REL-001", START, END));
    }

    @Test
    void filteredInputDoesNotNarrowOtherOperandsOrCoverage() {
        var results = snapshot.read(six(), catalog);
        assertThat(loads).isOne();
        assertThat(results.get("RUN-011").rangeSummary().value()).isEqualTo(13.0);
        assertThat(results.get("RUN-012").rangeSummary().value()).isEqualTo(30.0);
        assertThat(results.get("REL-016").rangeSummary().value()).isEqualTo(3.0);
        assertThat(results.get("REL-001").rangeSummary().value()).isEqualTo(2.0 / 60);
        assertThat(results.get("RUN-014").points()).extracting(MetricPoint::value).containsExactly(20.0, 30.0);
        var mean = results.get("RUN-024");
        assertThat(mean.points()).extracting(MetricPoint::value).containsExactly(10.0, 30.0);
        assertThat(mean.rangeSummary().count()).isEqualTo(3.0);
        assertThat(mean.rangeSummary().value()).isEqualTo(50.0 / 3);
        var unfiltered = snapshot.read(List.of(query("RUN-011", START, END)), catalog);
        assertThat(unfiltered.get("RUN-011").rangeSummary().value()).isEqualTo(20.0);
        assertThat(loads).isEqualTo(2);
    }

    @Test
    void mixedBoundsAndForeignGrantCannotReuseAnotherWindow() {
        var results = snapshot.read(List.of(query("RUN-014", START, END), query("RUN-011", START, MID),
                query("RUN-012", MID, END), query("RUN-024", START, END).withGrantedSystemKeys(List.of("sys-b"))), catalog);
        assertThat(results.get("RUN-014").rangeSummary().value()).isEqualTo(50.0);
        assertThat(results.get("RUN-011").rangeSummary().value()).isEqualTo(9.0);
        assertThat(results.get("RUN-012").rangeSummary().value()).isEqualTo(19.0);
        var foreign = results.get("RUN-024");
        assertThat(foreign.status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
        assertThat(foreign.points()).isEmpty();
        assertThat(foreign.rangeSummary()).isNull();
        assertThat(loads).isEqualTo(3);
    }

    @Test
    void changedGenerationRebuildsEveryOperand() {
        changes = 1;
        var results = snapshot.read(six(), catalog);
        assertThat(loads).isEqualTo(2);
        assertThat(results.values()).hasSize(6).allSatisfy(r -> assertThat(r.source()).isEqualTo("fixed-batch/online-r10-g5"));
        assertThat(results.get("RUN-011").rangeSummary().value()).isEqualTo(113.0);
        assertThat(results.get("RUN-014").rangeSummary().value()).isEqualTo(150.0);
        assertThat(results.get("RUN-024").rangeSummary().value()).isEqualTo(50.0);
    }

    @Test
    void secondChangeDiscardsBothAttempts() {
        changes = 2;
        var results = snapshot.read(six(), catalog);
        assertThat(loads).isEqualTo(2);
        assertThat(results.values()).hasSize(6).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
            assertThat(r.source()).isEqualTo("fixed-batch/version-changed");
            assertThat(r.points()).isEmpty();
            assertThat(r.rangeSummary()).isNull();
        });
    }

    @Test
    void duplicateAcrossBucketsInvalidatesOnlyThatWindowWithoutRereading() {
        db.update("update m1_entry set request_id='a' where request_id='c'");
        var results = snapshot.read(List.of(query("REL-016", START, END), query("RUN-014", START, END),
                query("RUN-011", START, MID)), catalog);
        assertThat(loads).isEqualTo(2);
        for (String id : List.of("REL-016", "RUN-014")) {
            assertThat(results.get(id).status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
            assertThat(results.get(id).source()).isEqualTo("fixed-batch/unverified");
            assertThat(results.get(id).points()).isEmpty();
        }
        assertThat(results.get("RUN-011").rangeSummary().value()).isEqualTo(9.0);
    }

    @Test
    void incompleteUsageOutsideFilterInvalidatesTokensButNotRequests() {
        db.update("update m1_entry set effective=false where fact_key='b-RUN-012'");
        var results = snapshot.read(six(), catalog);
        for (var id : List.of("RUN-011", "RUN-012", "RUN-014", "RUN-024")) {
            assertThat(results.get(id).status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
            assertThat(results.get(id).points()).isEmpty();
            assertThat(results.get(id).rangeSummary()).isNull();
        }
        assertThat(results.get("REL-016").rangeSummary().value()).isEqualTo(3.0);
        assertThat(results.get("REL-001").rangeSummary().value()).isEqualTo(2.0 / 60);
    }
}
