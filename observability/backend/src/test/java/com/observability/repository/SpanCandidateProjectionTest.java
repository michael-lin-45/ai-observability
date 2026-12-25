package com.observability.repository;

import org.junit.jupiter.api.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Isolated H2: bounded/resumable derived-field writes, never synthetic business evidence. */
class SpanCandidateProjectionTest {
    Connection db;
    @BeforeEach void open() throws Exception {
        db=DriverManager.getConnection("jdbc:h2:mem:projection-"+UUID.randomUUID()+";MODE=MySQL","sa","");
        db.createStatement().execute("CREATE TABLE spans(id BIGINT PRIMARY KEY,system_key VARCHAR,trace_id VARCHAR,"+
                "span_id VARCHAR,parent_span_id VARCHAR,operation_name VARCHAR,start_time TIMESTAMP,attributes CLOB,business_candidate_v1 BOOLEAN)");
        insert(1,"L0:real","{}"); insert(2,"scheduler","{\"body\":\"not business\"}");
        insert(3,"opaque","{\"gen_ai.operation.name\":\"execute_tool\"}");
        db.setAutoCommit(false);
    }
    @AfterEach void close() throws Exception {db.close();}

    @Test void boundedBackfillChangesOnlyDerivedFieldAndKeepsSourceColumnsAndPrimaryKeys() throws Exception {
        var before=facts();
        assertThat(batch(0,3,2)).containsExactly(2,2,2);
        assertThat(flags()).containsExactly(true,false,null);
        db.commit();
        assertThat(facts()).isEqualTo(before);
        assertThat(batch(2,3,2)).containsExactly(1,1,3);
        assertThat(flags()).containsExactly(true,false,true);
        assertThat(facts()).isEqualTo(before);
    }

    @Test void rerunDoesNotReclassifyCompletedRowsAndNewRowsArePickedUpOnNextBoundedRun() throws Exception {
        assertThat(batch(0,3,10)).containsExactly(3,3,3); db.commit();
        assertThat(batch(0,3,10)).containsExactly(0,0,3);
        insert(4,"opaque","{\"ai.span.kind\":\"RAG\"}"); db.commit();
        assertThat(batch(0,4,2)).containsExactly(1,1,4);
        assertThat(flags()).containsExactly(true,false,true,true);
    }

    @Test void failedBatchCanBeRolledBackWithoutPartialProjectionOrSourceMutation() throws Exception {
        db.commit(); db.setAutoCommit(true);
        db.createStatement().execute("ALTER TABLE spans ADD CONSTRAINT reject_true CHECK (business_candidate_v1 IS NULL OR business_candidate_v1=FALSE)");
        db.setAutoCommit(false); var before=facts();
        assertThatThrownBy(()->batch(0,3,3)).hasRootCauseInstanceOf(SQLException.class);
        db.rollback();
        assertThat(flags()).containsExactly(null,null,null);
        assertThat(facts()).isEqualTo(before);
    }

    @Test void invalidBoundsOrAutocommitAreRejectedBeforeWriting() throws Exception {
        for(long[] p:List.of(new long[]{0,3,0},new long[]{0,3,10001},new long[]{-1,3,2},new long[]{4,3,2}))
            assertThatThrownBy(()->batch(p[0],p[1],(int)p[2])).hasRootCauseInstanceOf(IllegalArgumentException.class);
        db.setAutoCommit(true);
        assertThatThrownBy(()->batch(0,3,2)).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(flags()).containsExactly(null,null,null);
    }

    @Test void javaProjectionMatchesHandCheckedLegacyLikeCasesIncludingUtf16AndCase() throws Exception {
        record Fixture(String op,String attrs,boolean expected) {}
        List<Fixture> values=new ArrayList<>(List.of(
                new Fixture("L0-DomainRouter",null,true),new Fixture("agent.graph.x",null,true),
                new Fixture("x-llm:y",null,true),new Fixture("scheduler","{}",false),
                new Fixture(null,null,false),new Fixture("opaque","{\"gen_ai.span.type\":\"MODEL\"}",false),
                new Fixture("opaque","{\"genXai.span.type\":\"generate\ncontent\"}",true),
                new Fixture("opaque","{\"gen💳ai.span.type\":\"model\"}",false),
                new Fixture("opaque","{\"gen_ai.span.type\":\"generate💳content\"}",false),
                new Fixture("opaque","{\"gen_ai.tool.name\":\"💳\"}",true),
                // Legacy LIKE '_%' can consume the closing quote; projection preserves this candidate
                // superset. It is not proof of a real tool call and must not increment business metrics.
                new Fixture("opaque","{\"gen_ai.tool.name\":\"\"}",true)));
        try(var s=db.prepareStatement("SELECT ? LIKE '%\"gen_ai.tool.name\":\"_%'")) {
            s.setString(1,"{\"gen_ai.tool.name\":\"\"}");
            try(var row=s.executeQuery()){row.next();assertThat(row.getBoolean(1)).isTrue();}
        }
        for(String key:List.of("gen_ai.span.type","gen_ai.operation.name"))
            for(String type:List.of("model","llm","chat","generate_content","text_completion","tool","execute_tool","agent","invoke_agent","chain"))
                values.add(new Fixture("opaque","{\""+key+"\":\""+type+"\"}",true));
        for(String kind:List.of("GRAPH_RUN","GRAPH_NODE","AGENT","GEN_AI","RAG","MCP","SKILL","TOOL","BUSINESS_NODE","SPRING_AI_CALL","LLM_CALL","BUSINESS_RUN"))
            values.add(new Fixture("opaque","{\"ai.span.kind\":\""+kind+"\"}",true));
        for(Fixture f:values) assertThat(SpanBusinessCandidate.matches(f.op,f.attrs)).as(f.toString()).isEqualTo(f.expected);
    }

    private long[] batch(long after,long cutoff,int size) throws Exception {
        // Reflection permits a real RED assertion while the operational primitive does not exist yet.
        assertThatCode(()->Class.forName("com.observability.repository.SpanCandidateBackfill"))
                .as("bounded production backfill must exist").doesNotThrowAnyException();
        Object result=Class.forName("com.observability.repository.SpanCandidateBackfill")
                .getMethod("runBatch",Connection.class,long.class,long.class,int.class).invoke(null,db,after,cutoff,size);
        return new long[]{((Number)result.getClass().getMethod("scanned").invoke(result)).longValue(),
                ((Number)result.getClass().getMethod("updated").invoke(result)).longValue(),
                ((Number)result.getClass().getMethod("nextId").invoke(result)).longValue()};
    }
    private void insert(long id,String op,String attrs) throws Exception {
        try(var s=db.prepareStatement("INSERT INTO spans(id,system_key,trace_id,operation_name,start_time,attributes) VALUES(?,?,?,?,?,?)")) {
            s.setLong(1,id);s.setString(2,id==3?"other-system":"test-system");s.setString(3,"trace"+id);
            s.setString(4,op);s.setTimestamp(5,Timestamp.from(Instant.parse("2026-10-01T00:00:00Z")));s.setString(6,attrs);s.executeUpdate();
        }
    }
    private List<Boolean> flags() throws Exception {
        List<Boolean> result=new ArrayList<>();
        try(var s=db.createStatement();var rows=s.executeQuery("SELECT business_candidate_v1 FROM spans ORDER BY id")) {
            while(rows.next()) result.add((Boolean)rows.getObject(1));
        } return result;
    }
    private List<List<Object>> facts() throws Exception {
        List<List<Object>> result=new ArrayList<>();
        try(var s=db.createStatement();var rows=s.executeQuery("SELECT id,system_key,trace_id,operation_name,start_time,attributes FROM spans ORDER BY id")) {
            while(rows.next()) result.add(Arrays.asList(rows.getLong(1),rows.getString(2),rows.getString(3),rows.getString(4),rows.getTimestamp(5),rows.getString(6)));
        } return result;
    }
}
