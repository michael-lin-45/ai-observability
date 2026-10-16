package com.observability.insight;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Real H2 projection. Adding a CLOB column to SELECT breaks the metadata-only schema test. */
class InsightFactEvidenceServiceTest {
    private JdbcTemplate jdbc;
    private InsightFactEvidenceService service;
    private final Instant now=InsightEnrichmentContractTest.NOW;
    private final InsightWindow window=InsightWindow.of("30m",now);
    @BeforeEach void setup() {
        var ds=new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:insight-facts-"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        jdbc=new JdbcTemplate(ds);
        // No CLOB at all: proves the actual projection does not require or read it.
        jdbc.execute("CREATE TABLE session_fact_events (schema_version VARCHAR(16), system_key VARCHAR(64),producer VARCHAR(64),event_id VARCHAR(64),event_type VARCHAR(64),occurred_at TIMESTAMP,session_id VARCHAR(128),trace_id VARCHAR(64))");
        service=new InsightFactEvidenceService(new InsightFactEvidenceRepository(new NamedParameterJdbcTemplate(ds)));
    }
    @Test void exactScopeWindowTypesAndProducerIdentityArePreservedWithStableNoncausalRefs() {
        insert("system-a","producer-a","event-1","CONTEXT_COMMITTED",now.minusSeconds(10),"same-session");
        insert("system-a","producer-b","event-1","TRAJECTORY_RECORDED",now.minusSeconds(10),"same-session");
        insert("system-b","producer-a","event-1","CONTEXT_COMPACTED",now.minusSeconds(10),"same-session");
        insert("system-c","producer-c","event-1","CONTEXT_COMMITTED",now.minusSeconds(10),"same-session");
        insert("system-a","producer-a","out-of-window","CONTEXT_COMMITTED",now,"same-session");
        insert("system-a","producer-a","wrong-type","TURN_COMPLETED",now.minusSeconds(10),"same-session");
        insert("system-a","producer-a","too-old","CONTEXT_COMMITTED",window.from().minusSeconds(1),"same-session");
        var scope=InsightScopeContext.of(List.of("system-a","system-b"),"r1");
        var result=service.read(scope,window);
        assertThat(result.status()).isEqualTo("AVAILABLE");
        assertThat(result.refs()).hasSize(3);
        assertThat(result.refs()).extracting(r->r.get("refId")).doesNotHaveDuplicates();
        assertThat(result.refs()).allSatisfy(r->{assertThat(r.get("relation")).isEqualTo("WINDOW_CONTEXT");assertThat(r).doesNotContainKeys("safe_projection_json","payload_ref");});
        assertThat(service.read(scope,window).refs()).isEqualTo(result.refs());
        assertThat(service.read(InsightScopeContext.of(List.of("system-b"),"r2"),window).refs()).hasSize(1);
        assertThat(service.read(InsightScopeContext.of(List.of(),"r3"),window).status()).isEqualTo("NO_AUTHORIZED_SCOPE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events",Long.class)).isEqualTo(7);
    }
    @Test void boundedReadDeclaresTruncationAndUnsafeIdentitiesNeverBecomeBindings() {
        for (int i=0;i<52;i++) insert("system-a","producer-a","event-"+i,"CONTEXT_COMMITTED",now.minusSeconds(i+1),"safe-session");
        var result=service.read(InsightScopeContext.of(List.of("system-a"),"r1"),window);
        assertThat(result.refs()).hasSize(50);
        assertThat(result.status()).isEqualTo("TRUNCATED");
        jdbc.update("DELETE FROM session_fact_events");
        insert("system-a","producer-a","event-1","CONTEXT_COMMITTED",now.minusSeconds(1),"13812345678");
        assertThat(service.read(InsightScopeContext.of(List.of("system-a"),"r1"),window).refs()).isEmpty();
        assertThat(service.read(InsightScopeContext.of(List.of("system-a"),"r1"),window).status()).isEqualTo("IDENTITY_UNAVAILABLE");
    }
    @Test void absentFactsAndBrokenSourceAreNotReportedAsHealthyZero() {
        var scope=InsightScopeContext.of(List.of("system-a"),"r1");
        assertThat(service.read(scope,window).status()).isEqualTo("WAITING_SOURCE");
        jdbc.execute("DROP TABLE session_fact_events");
        assertThat(service.read(scope,window).status()).isEqualTo("UNAVAILABLE");
    }
    private void insert(String system,String producer,String event,String type,Instant at,String session) {
        jdbc.update("INSERT INTO session_fact_events VALUES ('v1',?,?,?,?,?,?,?)",system,producer,event,type,Timestamp.from(at),session,"trace-1");
    }
}
