package com.observability.config;

import java.nio.charset.StandardCharsets;
import com.observability.model.AlertRule;
import com.observability.model.BusinessEvent;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.BusinessEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ensures all tables in schema.sql exist at startup.
 * Since spring.sql.init.mode=never, we manually execute schema.sql
 * with CREATE TABLE IF NOT EXISTS statements (idempotent).
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaInitializer implements ApplicationRunner {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private AlertRuleRepository alertRuleRepository;

    @Autowired
    private BusinessEventRepository businessEventRepository;

    @Value("${observability.demo.seed-systems:false}")
    private boolean seedSystemsEnabled;

    @Value("${observability.demo.seed-business-events:false}")
    private boolean seedBusinessEventsEnabled;

    @Value("${observability.trace.candidate-projection-enabled:true}")
    private boolean traceCandidateProjectionEnabled = true;

    @Override
    public void run(ApplicationArguments args) {
        initializeSchema();
    }

    public void initializeSchema() {
        try (Connection conn = dataSource.getConnection()) {
            // schema.sql 是 UTF-8；不指定编码时 ScriptUtils 按平台默认（GBK）读，
            // 中文种子经幂等 MERGE 每次启动都会被写成乱码（T07 完整行集守恒实测抓到）
            ScriptUtils.executeSqlScript(conn, new org.springframework.core.io.support.EncodedResource(
                    new ClassPathResource("schema.sql"), StandardCharsets.UTF_8));
            if (seedSystemsEnabled) {
                ScriptUtils.executeSqlScript(conn, new org.springframework.core.io.support.EncodedResource(
                        new ClassPathResource("db/seed-demo-systems.sql"), StandardCharsets.UTF_8));
            }
            upgradeLegacyAttributeColumns(conn);
            ensureSpanIdentityUniqueIndex(conn);
            advanceStaleLogIdentity(conn);
            log.info("[SchemaInitializer] Schema initialization completed successfully");
        } catch (Exception e) {
            if (traceCandidateProjectionEnabled) verifyTraceCandidateIndex();
            throw new IllegalStateException("Schema or tenant initialization failed", e);
        }
        if (traceCandidateProjectionEnabled) verifyTraceCandidateIndex();
        // T-B：幂等种子 5 条默认告警规则（schema 已建表，确保 table 存在后再写入）
        seedDefaultAlertRules();
        // Demo fixtures are opt-in and must never be confused with observed facts.
        if (seedSystemsEnabled && seedBusinessEventsEnabled) {
            seedBusinessEvents();
        }
    }

    // A failed H2 sequence reservation at startup can leave a cold file with
    // committed log IDs above the persisted next value. Never rewind a healthy
    // counter or rewrite any log. This runs before the ingest readiness gate.
    private void advanceStaleLogIdentity(Connection conn) throws SQLException {
        if (!"H2".equalsIgnoreCase(conn.getMetaData().getDatabaseProductName())) return;
        long next;
        long maximum;
        try (var statement = conn.createStatement();
             var rows = statement.executeQuery("""
                     SELECT identity_base, (SELECT MAX(id) FROM logs)
                     FROM information_schema.columns
                     WHERE table_schema = CURRENT_SCHEMA AND LOWER(table_name) = 'logs'
                       AND LOWER(column_name) = 'id' AND identity_increment = 1
                     """)) {
            if (!rows.next()) return;
            next = rows.getLong(1);
            if (rows.wasNull()) return;
            maximum = rows.getLong(2);
            if (rows.wasNull() || next > maximum) return;
        }
        long start = Math.incrementExact(maximum);
        try (var statement = conn.createStatement()) {
            statement.execute("ALTER TABLE logs ALTER COLUMN id RESTART WITH " + start);
        }
        log.warn("[SchemaInitializer] advanced stale H2 log identity from {} to {}", next, start);
    }

    /**
     * 新库必须带 {@code spans(trace_id, span_id)} 唯一约束，保证过程首写元数据不被重复行改写。
     *
     * <p>历史库可能已存在同身份重复行；此时建索引会失败，只能如实记录并保持可启动，
     * 由 Reader 按最早期限/冲突规则拒绝返回过程内容，不得自动删除历史行。</p>
     */
    private void ensureSpanIdentityUniqueIndex(Connection connection) {
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uk_spans_trace_span ON spans(trace_id, span_id)");
        } catch (Exception e) {
            log.warn("[SchemaInitializer] Span identity unique index unavailable; historical duplicate rows "
                    + "must be reconciled explicitly (errorType={})", e.getClass().getSimpleName());
        }
    }

    /** Read-only startup prerequisite for the hinted query; never repair or silently fall back here. */
    private void verifyTraceCandidateIndex() {
        try (Connection connection = dataSource.getConnection()) {
            String table = null;
            try (var rows = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(), null, null)) {
                while (rows.next()) {
                    if ("spans".equalsIgnoreCase(rows.getString("TABLE_NAME"))) table = rows.getString("TABLE_NAME");
                }
            }
            if (table == null) throw new IllegalStateException("TRACE_CANDIDATE_INDEX_NOT_READY");
            Map<Integer,String> columns = new java.util.TreeMap<>();
            try (var rows = connection.getMetaData().getIndexInfo(connection.getCatalog(), connection.getSchema(), table, false, false)) {
                while (rows.next()) {
                    if ("idx_spans_candidate_system_time_trace".equalsIgnoreCase(rows.getString("INDEX_NAME"))) {
                        String column = rows.getString("COLUMN_NAME");
                        if (column != null) columns.put(rows.getInt("ORDINAL_POSITION"), column.toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
            if (!List.copyOf(columns.values()).equals(List.of("business_candidate_v1", "system_key", "start_time", "trace_id"))) {
                throw new IllegalStateException("TRACE_CANDIDATE_INDEX_NOT_READY");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("TRACE_CANDIDATE_INDEX_NOT_READY");
        }
    }

    /**
     * Demo H2 upgrades, based on actual metadata rather than repeating type-changing DDL.
     * A restored CLOB must never be narrowed to TEXT and rebuilt back to CLOB on every start.
     * Keep the streaming span contract; preserve already adequate log strings/LOBs.
     */
    private void upgradeLegacyAttributeColumns(Connection connection) throws SQLException {
        record Column(int type, long size) { }
        Map<String,Column> columns = new HashMap<>();
        try (var rows = connection.getMetaData().getColumns(connection.getCatalog(), connection.getSchema(), null, null)) {
            while (rows.next()) {
                String table = rows.getString("TABLE_NAME").toLowerCase(java.util.Locale.ROOT);
                if ((table.equals("spans") || table.equals("logs"))
                        && rows.getString("COLUMN_NAME").equalsIgnoreCase("attributes")) {
                    columns.put(table, new Column(rows.getInt("DATA_TYPE"), rows.getLong("COLUMN_SIZE")));
                }
            }
        }
        for (String table : List.of("spans", "logs")) {
            Column column = columns.get(table);
            if (column == null) throw new SQLException("Missing attributes column: " + table);
            if (column.type() == Types.CLOB || column.type() == Types.NCLOB) continue;
            boolean string = switch (column.type()) {
                case Types.CHAR, Types.NCHAR, Types.VARCHAR, Types.NVARCHAR,
                        Types.LONGVARCHAR, Types.LONGNVARCHAR -> true;
                default -> false;
            };
            if (!string) throw new SQLException("Unsupported attributes column type: " + table);
            if (table.equals("logs") && column.size() >= 1_000_000_000L) continue;
            try (var statement = connection.createStatement()) {
                statement.execute("ALTER TABLE " + table + " ALTER COLUMN attributes "
                        + (table.equals("spans") ? "CLOB" : "TEXT"));
            }
        }
    }

    /** T-B 默认 5 条规则种子（§3.2⑤）。幂等：已存在则跳过。 */
    private void seedDefaultAlertRules() {
        try {
            if (alertRuleRepository.count() > 0) {
                return;
            }
            List<AlertRule> defaults = List.of(
                    AlertRule.builder()
                            .ruleName("请求量突增(CRITICAL)")
                            .metricId("REL-016").metricName("ai.agent.http.request.count")
                            .aggregation("SUM").window("5m")
                            .threshold(100000.0).operator(">")
                            .durationSeconds(60).dataSourceStatus("AVAILABLE").version(1)
                            .severity("CRITICAL").enabled(true).notifyChannels("dingtalk")
                            .evaluationInterval(30).build(),
                    AlertRule.builder()
                            .ruleName("LLM错误率过高(CRITICAL)")
                            .metricId("REL-018").metricName("ai.agent.model.call.error.rate")
                            .aggregation("LAST_VALUE").window("5m")
                            .threshold(0.5).operator(">")
                            .durationSeconds(60).dataSourceStatus("AVAILABLE").version(1)
                            .severity("CRITICAL").enabled(true).notifyChannels("feishu")
                            .evaluationInterval(30).build(),
                    AlertRule.builder()
                            .ruleName("P95延迟过高(WARNING)")
                            .metricId("RUN-001").metricName("ai.agent.turn.client.duration")
                            .aggregation("P95").window("5m")
                            .threshold(5000.0).operator(">")
                            .durationSeconds(60).dataSourceStatus("AVAILABLE").version(1)
                            .severity("WARNING").enabled(true).notifyChannels("email")
                            .evaluationInterval(30).build(),
                    AlertRule.builder()
                            .ruleName("TTFT超时(WARNING)")
                            .metricId("RUN-004").metricName("gen_ai.client.operation.time_to_first_chunk")
                            .aggregation("P95").window("5m")
                            .threshold(3000.0).operator(">")
                            .durationSeconds(60).dataSourceStatus("AVAILABLE").version(1)
                            .severity("WARNING").enabled(true).notifyChannels("dingtalk,feishu")
                            .evaluationInterval(30).build(),
                    AlertRule.builder()
                            .ruleName("服务满意度过低(WARNING)")
                            .metricId("BUS-015").metricName("ai.agent.feedback.csat")
                            .aggregation("LAST_VALUE").window("5m")
                            .threshold(0.8).operator("<")
                            .durationSeconds(300).dataSourceStatus("AVAILABLE").version(1)
                            .severity("WARNING").enabled(true).notifyChannels("email")
                            .evaluationInterval(30).build()
            );
            alertRuleRepository.saveAll(defaults);
            log.info("[SchemaInitializer] Seeded {} default alert rules", defaults.size());
        } catch (Exception e) {
            log.warn("[SchemaInitializer] Failed to seed default alert rules: errorType={}",
                    e.getClass().getSimpleName());
        }
    }

    /**
     * V23 M1/M2 业务埋点演示种子（§8.1.9 / 任务分解 B2）。
     * 幂等：business_events 非空则跳过。固定数量只是显式启用后的演示夹具，不是观测事实。
     * 固定时间和 event_id 保证可复现；channel=demo 使查询层可明确排除演示数据。
     */
    private void seedBusinessEvents() {
        try {
            if (businessEventRepository.count() > 0) {
                return;
            }
            List<BusinessEvent> rows = new java.util.ArrayList<>();
            Instant base = Instant.parse("2026-08-01T00:00:00Z");
            String[] cardTypes = {"credit_card", "debit_card", "loan", "wealth"};
            String[] sources = {"chat_bar", "card_menu", "timeout"};

            // 业务引导办理 1,284
            for (int i = 0; i < 1284; i++) {
                BusinessEvent e = new BusinessEvent();
                e.setSystemKey(com.observability.ingest.DemoSystemRegistrar.DEMO_SYSTEM_KEY);
                e.setEventId("demo-card-" + i);
                e.setSessionId("s-card-" + i);
                e.setTraceId("t-card-" + i);
                e.setUserId("u-" + (i % 200));
                e.setAgent("bankAssistant");
                e.setEventType("mbank_card_click");
                e.setCardType(cardTypes[i % cardTypes.length]);
                e.setSource(null);
                e.setChannel("demo");
                e.setCreatedAt(base.plusSeconds((long) i * 120));
                rows.add(e);
            }
            // 转人工 96
            for (int i = 0; i < 96; i++) {
                BusinessEvent e = new BusinessEvent();
                e.setSystemKey(com.observability.ingest.DemoSystemRegistrar.DEMO_SYSTEM_KEY);
                e.setEventId("demo-human-" + i);
                e.setSessionId("s-human-" + i);
                e.setTraceId("t-human-" + i);
                e.setUserId("u-" + (i % 50));
                e.setAgent("bankAssistant");
                e.setEventType("mbank_human_click");
                e.setCardType(null);
                e.setSource(sources[i % sources.length]);
                e.setChannel("demo");
                e.setCreatedAt(base.plusSeconds((long) i * 1500));
                rows.add(e);
            }
            businessEventRepository.saveAll(rows);
            log.info("[SchemaInitializer] Seeded {} business_events (card_click=1284, human_click=96)", rows.size());
        } catch (Exception e) {
            log.warn("[SchemaInitializer] Failed to seed business_events: errorType={}",
                    e.getClass().getSimpleName());
        }
    }
}
