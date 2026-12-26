package com.observability.m3;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.CanonicalJson;
import com.observability.ingest.JpaSystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.*;
import com.observability.security.IngestServicePrincipal;
import com.observability.session.SessionEventIngestService;
import com.observability.session.SessionMaterializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:m3;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "observability.m1.producers=dfa", "OBS_INGEST_SYSTEMS=df-a",
        "OBS_INGEST_WRITERS=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa:df-a:dfa",
        "observability.m3.tenant=11111111-1111-1111-1111-111111111111",
        "observability.m3.app=22222222-2222-2222-2222-222222222222",
        "observability.m3.release=33333333-3333-3333-3333-333333333333",
        "observability.m3.rollback=ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles({"m3-dify","m1-online","m1-committed","m1-isolated-test"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({JacksonAutoConfiguration.class, JpaSystemDirectory.class, SystemResolver.class,
        SessionEventIngestService.class, SessionMaterializer.class, OnlineSignalLedger.class,
        M3Facts.class, M3Domain.class, M3Ledger.class, BackendMetricCatalog.class,
        SatisfactionFunnelQueryAdapter.class, M3LedgerTest.IsolatedStore.class})
class M3LedgerTest {
    @TestConfiguration
    static class IsolatedStore {
        @Bean OnlineMetricLedger online() {
            var mock = mock(OnlineMetricLedger.class);
            when(mock.system()).thenReturn("df-a");
            return mock;
        }

        @Bean @Order(0) ApplicationRunner registration(JdbcTemplate db) {
            return args -> {
                new ResourceDatabasePopulator(new ClassPathResource("m1-online.sql")).execute(db.getDataSource());
                db.update("insert into m1_state values('df-a',0,0,null,'dfa')");
                db.update("""
                        insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at)
                        values('df-a','isolated','ACTIVE','legacy-default-v1','[]',current_timestamp,current_timestamp)
                        """);
                db.update("insert into obs_system_producer(producer,system_key,created_at) values('dfa','df-a',current_timestamp)");
            };
        }
    }

    private static final IngestServicePrincipal WRITER = new IngestServicePrincipal("telemetry-ingest", Set.of("df-a"), "dfa");
    private static final long UTC = 1_780_000_000_123_456L;
    @Autowired private M3Domain domain;
    @Autowired private M3Ledger ledger;
    @Autowired private JdbcTemplate db;
    @Autowired private BackendMetricCatalog catalog;
    @Autowired private SatisfactionFunnelQueryAdapter query;

    private static String key(String name) { return CanonicalJson.sha256Hex(name); }

    private M3Event event(int turn, String signal, String event, long sequence, long version, String rating, String prior,
                          long revision) {
        return new M3Event("a13812345678" + "b".repeat(52), key("answer" + turn), domain.app, event,
                UTC + turn + version, 0, prior, revision, "dfa", rating, domain.release, key("request" + turn),
                sequence, key("session"), signal, key(signal + turn), "df-a", domain.tenant, key("turn" + turn), version);
    }

    private M3Event initial(int turn, String signal, String id) {
        return event(turn, signal, id, turn, 1, signal.equals("feedback") ? "like" : "", "", 0);
    }

    private long count(String table) { return db.queryForObject("select count(*) from " + table, Long.class); }

    private MetricQueryResult read(String id, long endUs) {
        var from = Instant.ofEpochSecond(UTC / 1_000_000 - 1);
        var to = Instant.ofEpochSecond(UTC / 1_000_000, (UTC % 1_000_000 + endUs) * 1000);
        var request = catalog.governQuery(id, null, from, to, "5m", Map.of())
                .withSystemKey("df-a").withGrantedSystemKeys(List.of("df-a"));
        var result = ScopedMetricQueryResults.verifyPointsWithinScope(request, query.query(request));
        assertThat(result.source()).isNotEqualTo(ScopedMetricQueryResults.CONTAMINATED_SYSTEM_SCOPE_SOURCE);
        var foreign = request.withSystemKey("df-b").withGrantedSystemKeys(List.of("df-b"));
        assertThat(query.query(foreign).points()).isEmpty();
        if (!result.points().isEmpty()) {
            assertThat(ScopedMetricQueryResults.verifyPointsWithinScope(foreign, result).source())
                    .isEqualTo(ScopedMetricQueryResults.CONTAMINATED_SYSTEM_SCOPE_SOURCE);
        }
        return result;
    }

    @Test
    void realTransactionsRollbackReplayReviseAndReadThroughTheExistingProjection() {
        var rollback = initial(1, "session", "f".repeat(64));
        assertThatThrownBy(() -> ledger.submit(WRITER, rollback)).hasMessage("M3_ROLLBACK_INJECTED");
        for (String table : List.of("sessions","session_turns","session_fact_events","session_event_inbox",
                "obs_ingest_mutation_lock","m1_signal_receipt","m3_event_receipt")) assertThat(count(table)).isZero();
        M3Event session = initial(1, "session", key("session1"));
        assertThatThrownBy(() -> ledger.submit(new IngestServicePrincipal("shared", Set.of("df-a")), session))
                .isInstanceOf(AccessDeniedException.class);
        db.update("update obs_system set status='DISABLED'");
        assertThatThrownBy(() -> ledger.submit(WRITER, session)).isInstanceOf(AccessDeniedException.class);
        db.update("update obs_system set status='ACTIVE'");
        var first = CompletableFuture.supplyAsync(() -> ledger.submit(WRITER, session));
        var second = ledger.submit(WRITER, session);
        assertThat(List.of(first.join().outcome(), second.outcome())).containsExactlyInAnyOrder("COMMITTED","DUPLICATE");
        assertThat(ledger.lookup("session",session.event())).extracting(M3Ledger.Receipt::effective).containsExactly(true,false);
        assertThat(count("m1_signal_receipt")).isOne();
        assertThat(ledger.submit(WRITER, event(1,"session",session.event(),1,2,"","",0)).outcome()).isEqualTo("CONFLICT");
        assertThat(ledger.submit(WRITER, initial(1,"session",key("impostor"))).outcome()).isEqualTo("CONFLICT");
        assertThat(ledger.submit(WRITER, initial(1,"feedback",key("unseen"))).outcome()).isEqualTo("REJECTED");
        assertThat(read("QLT-023",10).points()).isEmpty();
        assertThat(ledger.submit(WRITER, initial(1,"presented",key("p1"))).effective()).isTrue();
        for (int turn : List.of(2,3)) assertThat(ledger.submit(WRITER, initial(turn,"session",key("s"+turn))).effective()).isTrue();
        assertThat(ledger.submit(WRITER, initial(2,"presented",key("p2"))).effective()).isTrue();
        var like = initial(1,"feedback",key("like"));
        var original = ledger.submit(WRITER, like);
        assertThat(ledger.submit(WRITER, like).revision()).isEqualTo(original.revision());
        assertThat(read("QLT-021",10).points().get(0).value()).isEqualTo(1);
        assertThatThrownBy(() -> ledger.submit(WRITER, event(1,"feedback","f".repeat(64),2,4,"dislike",like.event(),original.revision())))
                .hasMessage("M3_ROLLBACK_INJECTED");
        assertThat(count("answer_feedback_revision")).isZero();
        assertThat(ledger.lookup("feedback", "f".repeat(64))).isEmpty();
        var edit = event(1,"feedback",key("edit"),2,4,"dislike",like.event(),original.revision());
        assertThat(ledger.submit(WRITER, edit).effective()).isTrue();
        assertThat(ledger.submit(WRITER, event(1,"feedback",key("stale"),3,5,"like",like.event(),original.revision()))
                .outcome()).isEqualTo("CONFLICT");
        assertThat(count("answer_feedback_revision")).isOne();
        assertThat(ledger.lookup("feedback", like.event())).noneMatch(M3Ledger.Receipt::effective);
        assertThat(ledger.lookup("feedback", edit.event()).get(0).effective()).isTrue();
        assertThat(read("QLT-021",10).points().get(0).value()).isZero();
        assertThat(read("QLT-022",10).points().get(0).value()).isOne();
        assertThat(read("QLT-023",10).points().get(0).value()).isEqualTo(0.5);
        assertThat(read("QLT-021",4).points().get(0).value()).isOne();
        domain.run(null);
        db.update("delete from answer_presented");
        assertThat(ledger.lookup("feedback",edit.event()).get(0).effective()).isFalse();
        assertThat(read("QLT-023",10).points()).isEmpty();
    }

    @Test
    void strictJsonAndStableDigest() throws Exception {
        var event = initial(1,"session",key("parse"));
        String raw = new ObjectMapper().writeValueAsString(event);
        assertThat(M3Event.parse(raw.getBytes(StandardCharsets.UTF_8))).isEqualTo(event);
        assertThat(event.digest()).isEqualTo(CanonicalJson.sha256Hex(raw));
        for (String bad : List.of(raw+" {}", raw.replaceFirst("\\{", "{\"point\":0,"),
                raw.replaceFirst("\\{", "{\"identity\":\"unsafe\","),
                raw.replace("\"version\":1", "\"version\":true"),
                raw.replace("\"sequence\":1", "\"sequence\":1.0"),
                raw.replace("\"sequence\":1", "\"sequence\":\"1\""),
                raw.replace("\"point\":0", "\"point\":null"),
                raw.replace("\"sequence\":1", "\"sequence\":9223372036854775808"))) {
            assertThatThrownBy(() -> M3Event.parse(bad.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOfAny(IOException.class, IllegalArgumentException.class);
        }
    }
}
