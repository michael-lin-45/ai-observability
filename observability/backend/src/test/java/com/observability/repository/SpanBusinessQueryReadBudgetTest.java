package com.observability.repository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.util.Map;

/** Executes the real repository SQL, not a mirrored query or a source-text assertion. */
public class SpanBusinessQueryReadBudgetTest {
    private static final AtomicInteger READS = new AtomicInteger();
    private static final AtomicInteger PATTERN_EVALUATIONS = new AtomicInteger();
    private static final Instant BASE = Instant.parse("2026-09-01T00:00:00Z");
    private Connection db;

    public static String readAttribute(String value) {
        READS.incrementAndGet();
        return value;
    }

    public static String evaluatePattern(String value) {
        PATTERN_EVALUATIONS.incrementAndGet();
        return value;
    }

    @BeforeEach
    void open() throws Exception {
        db = DriverManager.getConnection("jdbc:h2:mem:tq_" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
        try (var s = db.createStatement()) {
            s.execute("CREATE ALIAS READ_ATTRIBUTE FOR '" + getClass().getName() + ".readAttribute'");
            s.execute("CREATE ALIAS EVALUATE_PATTERN FOR '" + getClass().getName() + ".evaluatePattern'");
            s.execute("CREATE TABLE spans(trace_id VARCHAR, span_id VARCHAR, system_key VARCHAR, parent_span_id VARCHAR, start_time TIMESTAMP, "
                    + "operation_name VARCHAR, attributes CLOB, business_candidate_v1 BOOLEAN)");
            s.execute("CREATE INDEX idx_spans_candidate_system_time_trace ON spans(business_candidate_v1,system_key,start_time,trace_id)");
        }
    }

    @AfterEach
    void close() throws Exception { db.close(); }

    @Test
    void noiseAttributesAreReadAtMostOncePerCandidateByBothQueries() throws Exception {
        for (int i = 0; i < 3; i++) insert("noise" + i, "allowed", i, "component.scheduler", "x".repeat(10000));
        READS.set(0);
        assertThat(page("allowed", BASE, 10, 0)).isEmpty();
        assertThat(READS.get()).as("paged SQL CLOB evaluations").isLessThanOrEqualTo(3);
        READS.set(0);
        assertThat(ids("allowed", BASE)).isEmpty();
        assertThat(READS.get()).as("candidate SQL CLOB evaluations").isLessThanOrEqualTo(3);
    }

    @Test
    void transportNoiseDoesNotEvaluateTheExpensiveRegexPattern() throws Exception {
        for (int i = 0; i < 3; i++) insert("transport" + i, "allowed", i, "component.scheduler",
                "{\"service.name\":\"telemetry-exporter\",\"obs.system_key\":\"allowed\",\"body\":\""
                        + "x".repeat(10000) + "\"}");
        PATTERN_EVALUATIONS.set(0);
        assertThat(page("allowed", BASE, 10, 0)).isEmpty();
        assertThat(PATTERN_EVALUATIONS.get()).as("noise must skip regex compilation").isZero();
        insert("model", "allowed", 10, "opaque", "{\"gen_ai.span.type\":\"model\"}");
        PATTERN_EVALUATIONS.set(0);
        assertThat(ids("allowed", BASE)).containsExactly("model");
        assertThat(PATTERN_EVALUATIONS.get()).as("only the possible semantic row evaluates regex").isEqualTo(1);
    }

    @Test
    void semanticVocabularyAndLegacyLikeCompatibilityArePreserved() throws Exception {
        List<String> expected = new ArrayList<>();
        int index = 0;
        for (String key : List.of("gen_ai.span.type", "gen_ai.operation.name")) {
            for (String type : List.of("model", "llm", "chat", "generate_content", "text_completion",
                    "tool", "execute_tool", "agent", "invoke_agent", "chain")) {
                String id = "semantic" + index++;
                insert(id, "allowed", index, "opaque", "{\"" + key + "\":\"" + type + "\"}");
                expected.add(id);
            }
        }
        for (String kind : List.of("GRAPH_RUN", "GRAPH_NODE", "AGENT", "GEN_AI", "RAG", "MCP", "SKILL",
                "TOOL", "BUSINESS_NODE", "SPRING_AI_CALL", "LLM_CALL", "BUSINESS_RUN")) {
            String id = "kind" + index++;
            insert(id, "allowed", index, "opaque", "{\"ai.span.kind\":\"" + kind + "\"}");
            expected.add(id);
        }
        insert("tool", "allowed", 100, "opaque", "{\"gen_ai.tool.name\":\"lookup\"}");
        // Existing LIKE '_' is a single-character wildcard, including a newline. Do not change it here.
        insert("legacy-wildcard", "allowed", 101, "opaque", "{\"genXai.span.type\":\"generate\ncontent\"}");
        expected.addAll(List.of("tool", "legacy-wildcard"));
        insert("noise", "allowed", 102, "opaque", "{\"gen_ai.span.type\":\"transport\"}");
        insert("wrong-case", "allowed", 103, "opaque", "{\"gen_ai.span.type\":\"MODEL\"}");
        insert("null-attribute", "allowed", 104, "opaque", null);
        assertThat(ids("allowed", BASE)).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(page("allowed", BASE, 100, 0)).hasSize(34)
                .allSatisfy(row -> assertThat(((Number) row[1]).longValue()).isEqualTo(34));
    }

    @Test
    void innerUnderscoreWildcardRemainsOneUtf16UnitButToolSuffixCanContainEmoji() throws Exception {
        // H2 LIKE '_' advances one UTF-16 unit; regex '.' consumes one code point.
        // A supplementary character cannot replace an inner '_' before a fixed suffix.
        insert("wrong-key", "allowed", 1, "opaque", "{\"gen💳ai.span.type\":\"model\"}");
        insert("wrong-value", "allowed", 2, "opaque", "{\"gen_ai.span.type\":\"generate💳content\"}");
        insert("wrong-kind", "allowed", 3, "opaque", "{\"ai.span.kind\":\"GRAPH💳RUN\"}");
        // Tool's old '_%' tail accepts any nonempty suffix, including a surrogate pair.
        insert("emoji-tool", "allowed", 4, "opaque", "{\"gen_ai.tool.name\":\"💳\"}");
        // Characterize the installed H2 LIKE contract independently of the new regex.
        try (var s = db.createStatement(); var old = s.executeQuery("SELECT COUNT(*) FROM spans WHERE "
                + "attributes LIKE '%\"gen_ai.span.type\":\"model\"%' OR "
                + "attributes LIKE '%\"gen_ai.span.type\":\"generate_content\"%' OR "
                + "attributes LIKE '%\"ai.span.kind\":\"GRAPH_RUN\"%'")) {
            old.next();
            assertThat(old.getInt(1)).isZero();
        }
        assertThat(ids("allowed", BASE)).containsExactly("emoji-tool");
        var result = page("allowed", BASE, 10, 0);
        assertThat(result).hasSize(1);
        assertThat(result.get(0)[0]).isEqualTo("emoji-tool");
        assertThat(((Number) result.get(0)[1]).longValue()).isEqualTo(1);
    }

    @Test
    void scopeTotalDedupMinOrderingOffsetAndFromRemainIntact() throws Exception {
        insert("older", "allowed", 10, "L1-Agent", "{}");
        insert("older", "allowed", 100, "L1-Agent", "{}");
        insert("newer", "allowed", 20, "opaque", "{\"gen_ai.span.type\":\"tool\"}");
        insert("foreign", "denied", 300, "L1-Agent", "{}");
        insert("noise", "allowed", 400, "opaque", "{}");
        var first = page("allowed", BASE, 1, 0);
        assertThat(first).hasSize(1);
        assertThat(first.get(0)[0]).isEqualTo("newer");
        assertThat(((Number) first.get(0)[1]).longValue()).isEqualTo(2);
        assertThat(page("allowed", BASE, 1, 1).get(0)[0]).isEqualTo("older");
        assertThat(page("allowed", BASE, 1, 2)).isEmpty();
        assertThat(page("ungranted", BASE, 10, 0)).isEmpty();
        assertThat(ids("allowed", BASE.plusSeconds(101))).isEmpty();
    }

    @Test
    void projectedBranchesSkipLobReadsWhileNullRowsKeepTheOldClassifierAndAcl() throws Exception {
        insert("projected-business", "allowed", 30, "L0:real", "{}");
        insert("projected-noise", "allowed", 400, "component.scheduler", "x".repeat(10000));
        insert("legacy-null", "allowed", 20, "opaque", "{\"gen_ai.span.type\":\"model\"}");
        insert("foreign", "denied", 500, "L0:private", "{}");
        try(var s=db.createStatement()) {
            s.executeUpdate("UPDATE spans SET business_candidate_v1=TRUE WHERE trace_id IN ('projected-business','foreign')");
            s.executeUpdate("UPDATE spans SET business_candidate_v1=FALSE WHERE trace_id='projected-noise'");
        }
        READS.set(0);
        var rows=page("allowed",BASE,10,0);
        assertThat(rows).extracting(row->row[0]).containsExactly("projected-business","legacy-null");
        assertThat(rows).allSatisfy(row->assertThat(((Number)row[1]).longValue()).isEqualTo(2));
        assertThat(READS.get()).as("only one NULL semantic row reads attributes twice; projected rows never read LOB").isEqualTo(2);
        READS.set(0);
        assertThat(ids("allowed",BASE)).containsExactly("projected-business","legacy-null");
        assertThat(READS.get()).isEqualTo(2);
    }

    private void insert(String trace, String system, int seconds, String operation, String attrs) throws Exception {
        try (var s = db.prepareStatement("INSERT INTO spans(trace_id,system_key,start_time,operation_name,attributes) VALUES(?,?,?,?,?)")) {
            s.setString(1, trace); s.setString(2, system); s.setTimestamp(3, Timestamp.from(BASE.plusSeconds(seconds)));
            s.setString(4, operation); s.setString(5, attrs); s.executeUpdate();
        }
    }

    private List<Object[]> page(String system, Instant from, int limit, int offset) throws Exception {
        String sql = SpanRepository.class.getMethod("findBusinessTracePageSince", Instant.class, int.class,
                int.class, java.util.Collection.class).getAnnotation(Query.class).value();
        List<Object[]> rows = new ArrayList<>();
        // Instrument each real column reference, not a view (H2 materializes a view expression once).
        return new NamedParameterJdbcTemplate(new SingleConnectionDataSource(db,true)).query(instrument(sql),
                Map.of("from",Timestamp.from(from),"systemKeys",List.of(system),"limit",limit,"offset",offset),
                (result,n)->new Object[]{result.getString(1),result.getLong(2)});
    }

    private List<String> ids(String system, Instant from) throws Exception {
        String sql = SpanRepository.class.getMethod("findBusinessTraceIdsSince", Instant.class, int.class,
                java.util.Collection.class).getAnnotation(Query.class).value();
        List<String> rows = new ArrayList<>();
        return new NamedParameterJdbcTemplate(new SingleConnectionDataSource(db,true)).query(instrument(sql),
                Map.of("from",Timestamp.from(from),"systemKeys",List.of(system),"cap",100),
                (result,n)->result.getString(1));
    }

    private String instrument(String sql) {
        // The real H2 matcher remains in place. This nondeterministic alias only
        // counts evaluations of its pattern argument, including within CASE.
        return sql.replace("attributes", "READ_ATTRIBUTE(attributes)")
                .replace("REGEXP_LIKE(READ_ATTRIBUTE(attributes), '",
                        "REGEXP_LIKE(READ_ATTRIBUTE(attributes), EVALUATE_PATTERN('")
                .replace("', 'n')", "'), 'n')");
    }
}
