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



import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;


import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:dual;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "observability.m1.producers=dfa", "OBS_INGEST_SYSTEMS=df-a,df-b",
        "OBS_INGEST_WRITERS=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa:df-a:dfa,bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb:df-b:dfb",
        "observability.m3.tenant=11111111-1111-1111-1111-111111111111",
        "observability.m3.app=22222222-2222-2222-2222-222222222222",
        "observability.m3.release=33333333-3333-3333-3333-333333333333",
        "observability.m3.version=1",
        "observability.m3.second.tenant=11111111-1111-1111-1111-111111111111",
        "observability.m3.second.app=44444444-4444-4444-4444-444444444444",
        "observability.m3.second.release=55555555-5555-5555-5555-555555555555",
        "observability.m3.second.version=2",
        "observability.m3.rollback=ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles({"m3-dify-dual","m1-online","m1-committed","m1-isolated-test"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({JacksonAutoConfiguration.class, JpaSystemDirectory.class, SystemResolver.class,
        SessionEventIngestService.class, SessionMaterializer.class, OnlineSignalLedger.class,
        M3DualProjection.class, M3Facts.class, M3Domain.class, M3Ledger.class, BackendMetricCatalog.class,
        SatisfactionFunnelQueryAdapter.class, M3DualLedgerTest.IsolatedStore.class})
class M3DualLedgerTest {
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
                db.update("insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('df-b','second','ACTIVE','legacy-default-v1','[]',now(),now())");
                db.update("insert into obs_system_producer(producer,system_key,created_at) values('dfb','df-b',now())");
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

    private static final IngestServicePrincipal OTHER = new IngestServicePrincipal("telemetry-ingest", Set.of("df-b"), "dfb");

    private M3Event event(String system, String signal, String id, long seq, String vote, long prior) {
        var b = domain.select(system);
        return new M3Event("a13812345678" + "b".repeat(52), key("answer"), b.app(), id, UTC + seq,
                0, prior==0 ? "" : key("feedback"), prior,b.producer(),vote,b.release(),key("request"),seq,
                key("session"),signal,key(signal+"source"),system,b.tenant(),key("turn"),seq);
    }

    private double read(String system, String metric) {
        var q = catalog.governQuery(metric,null,Instant.ofEpochSecond(UTC/1000000-1),
                Instant.ofEpochSecond(UTC/1000000+1),"5m",Map.of())
                .withSystemKey(system).withGrantedSystemKeys(List.of(system));
        var result=ScopedMetricQueryResults.verifyPointsWithinScope(q,query.query(q));
        assertThat(result.points()).hasSize(1);
        return result.points().get(0).value();
    }

    @Test
    void sameKeysAreIndependentIncludingRollbackRevocationAndRevision() {
        var first=event("df-a","session",key("session"),1,"",0);
        assertThatThrownBy(()->ledger.submit(OTHER,first)).isInstanceOf(AccessDeniedException.class);
        for (String signal: List.of("session","presented")) {
            for (String system: List.of("df-a","df-b")) {
                var w=system.equals("df-a")? WRITER:OTHER;
                var e=event(system,signal,key(signal),1,"",0);
                assertThat(ledger.submit(w,e).outcome()).isEqualTo("COMMITTED");
                assertThat(ledger.submit(w,e).outcome()).isEqualTo("DUPLICATE");
            }
        }
        var a=ledger.submit(WRITER,event("df-a","feedback",key("feedback"),1,"like",0));
        var b=ledger.submit(OTHER,event("df-b","feedback",key("feedback"),1,"dislike",0));
        assertThat(a.effective() && b.effective()).isTrue();
        assertThat(b.revision()).isNotEqualTo(a.revision());
        assertThat(read("df-a","QLT-021")).isEqualTo(1);
        assertThat(read("df-b","QLT-021")).isZero();
        assertThat(ledger.submit(OTHER,event("df-b","feedback",key("bad"),2,"like",a.revision())).outcome()).isEqualTo("CONFLICT");
        assertThatThrownBy(()->ledger.submit(OTHER,event("df-b","feedback","f".repeat(64),2,"like",b.revision())))
                .hasMessage("M3_ROLLBACK_INJECTED");
        assertThat(domain.generation(domain.select("df-b"),false)).isEqualTo(3);
        db.update("update obs_system set status='DISABLED' where system_key='df-b'");
        assertThatThrownBy(()->ledger.lookup(domain.select("df-b"),"feedback",key("feedback")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->ledger.submit(OTHER,event("df-b","feedback",key("edit"),2,"like",b.revision())))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(ledger.submit(WRITER,event("df-a","feedback",key("edit"),2,"dislike",a.revision())).effective()).isTrue();
        db.update("update obs_system set status='ACTIVE' where system_key='df-b'");
        assertThat(ledger.submit(OTHER,event("df-b","feedback",key("edit"),2,"like",b.revision())).effective()).isTrue();
        assertThat(read("df-b","QLT-021")).isEqualTo(1);
        assertThat(read("df-a","QLT-021")).isZero();
        for (String system : List.of("df-a","df-b")) {
            var owner=domain.select(system);
            assertThat(ledger.lookup(owner,"feedback",key("feedback"))).extracting(M3Ledger.Receipt::effective).containsExactly(false);
            assertThat(ledger.lookup(owner,"feedback",key("edit"))).extracting(M3Ledger.Receipt::effective).containsExactly(true);
            assertThat(domain.generation(owner,false)).isEqualTo(4);
            assertThat(read(system,"QLT-023")).isEqualTo(1);
        }
        assertThat(db.queryForObject("select count(*) from m3_answer_feedback_revision",Long.class)).isEqualTo(2);
        assertThatThrownBy(()->db.update("""
                insert into m3_answer_feedback_revision(domain_key,feedback_id,effective_at,rating)
                select 'df-a',id,now(),'satisfied' from m3_answer_feedback where domain_key='df-b'
                """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
