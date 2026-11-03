package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Pinned original single-system SQL, offline backup, actual forward script twice; never shared DB. */
class Local46MigrationAcceptanceTest {
    @TempDir Path scratch;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void sys11And12PinnedSpringOnlySchemaBackupForwardAndSecondRunPreserveRowsAndDefinitions(boolean diagnostics) throws Exception {
        String pinnedSchema = System.getProperty("local46.pinned.schema");
        byte[] original;
        if (pinnedSchema == null) {
            var git = new ProcessBuilder("git", "show", "92afed9:observability/backend/src/main/resources/schema.sql").start();
            original = git.getInputStream().readAllBytes();
            assertThat(git.waitFor()).isZero();
        } else {
            // A create-only source snapshot has no .git; the producer exports this exact Git blob.
            original = Files.readAllBytes(Path.of(pinnedSchema));
        }
        assertThat(sha(original)).isEqualTo("71710d729c4d6e1798606e7afb2bf645796e41e53993d40fe8f8e161ea55e4aa");
        String url = "jdbc:h2:file:" + scratch.resolve("spring-only").toAbsolutePath().toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        var source = new DriverManagerDataSource(url, "sa", "");
        var jdbc = new JdbcTemplate(source);
        try (var connection = source.getConnection()) { ScriptUtils.executeSqlScript(connection, new ByteArrayResource(original)); }
        jdbc.update("INSERT INTO sessions(id,session_id,user_id,start_time,status,total_tokens) VALUES (701,'spring-old','spring-user','2026-09-21 10:00:00','COMPLETED',17)");
        jdbc.update("INSERT INTO session_turns(id,session_id,turn_id,turn_number,trace_id,\"timestamp\") VALUES (702,'spring-old','spring-turn',1,'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','2026-09-21 10:00:01')");
        jdbc.update("INSERT INTO spans(id,trace_id,span_id,operation_name,start_time,end_time,duration_ms,status_code,attributes) VALUES (703,'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','bbbbbbbbbbbbbbbb','L0-SpringAI','2026-09-21 10:00:00','2026-09-21 10:00:01',1000,'OK','{\"ai.io.prompt\":\"历史正文保持\"}')");
        jdbc.update("INSERT INTO logs(id,trace_id,\"level\",message,\"timestamp\",attributes) VALUES (704,'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','INFO','历史日志保持','2026-09-21 10:00:01','{}')");
        Map<String, List<String>> oldColumns = new LinkedHashMap<>();
        Map<String, Object> before = new LinkedHashMap<>();
        for (String table : List.of("sessions", "session_turns", "spans", "logs")) {
            oldColumns.put(table, jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema='public' AND table_name=? ORDER BY ordinal_position", String.class, table));
            before.put(table, values(jdbc, table, oldColumns.get(table)));
            assertThat(oldColumns.get(table)).doesNotContain("system_key");
        }
        // Last connection closed: physical H2 copy is consistent and recoverable, not a live-file copy.
        Path db = scratch.resolve("spring-only.mv.db"), backup = scratch.resolve("spring-only-before.mv.db");
        Files.copy(db, backup);
        assertThat(sha(Files.readAllBytes(backup))).isEqualTo(sha(Files.readAllBytes(db)));
        executeCurrentScript(source, diagnostics);
        for (String table : oldColumns.keySet()) {
            assertThat(values(jdbc, table, oldColumns.get(table))).as(table + " original columns, PK and body").isEqualTo(before.get(table));
            assertThat(jdbc.queryForList("SELECT DISTINCT system_key FROM " + table, String.class)).containsExactly("mbank-demo");
        }
        // Mixed-system forward path never reattributes explicit identities. Unknown is not guessed.
        jdbc.update("UPDATE sessions SET system_key='native-jiuwen',producer='native-producer' WHERE id=701");
        jdbc.update("UPDATE session_turns SET system_key='UNKNOWN',producer='unknown' WHERE id=702");
        var constraints = jdbc.queryForList("SELECT table_name,constraint_name,constraint_type FROM information_schema.table_constraints ORDER BY table_name,constraint_name");
        var columns = jdbc.queryForList("SELECT table_name,column_name,data_type FROM information_schema.columns WHERE table_schema='public' ORDER BY table_name,ordinal_position");
        var indexes = jdbc.queryForList("SELECT table_name,index_name,index_type_name FROM information_schema.indexes WHERE table_schema='public' ORDER BY table_name,index_name");
        executeCurrentScript(source, diagnostics);
        assertThat(jdbc.queryForObject("SELECT system_key FROM sessions WHERE id=701", String.class)).isEqualTo("native-jiuwen");
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions WHERE id=701", String.class)).isEqualTo("native-producer");
        assertThat(jdbc.queryForObject("SELECT system_key FROM session_turns WHERE id=702", String.class)).isEqualTo("UNKNOWN");
        assertThat(jdbc.queryForList("SELECT table_name,constraint_name,constraint_type FROM information_schema.table_constraints ORDER BY table_name,constraint_name")).isEqualTo(constraints);
        assertThat(jdbc.queryForList("SELECT table_name,column_name,data_type FROM information_schema.columns WHERE table_schema='public' ORDER BY table_name,ordinal_position")).isEqualTo(columns);
        assertThat(jdbc.queryForList("SELECT table_name,index_name,index_type_name FROM information_schema.indexes WHERE table_schema='public' ORDER BY table_name,index_name")).isEqualTo(indexes);
        for (String table : oldColumns.keySet()) assertThat(values(jdbc, table, oldColumns.get(table))).isEqualTo(before.get(table));
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("pinnedSpringOnlySchema", "92afed9"); evidence.put("schemaSha256", sha(original));
        evidence.put("offlineBackupSha256", sha(Files.readAllBytes(backup)));
        evidence.put("originalColumnsAndValues", before); evidence.put("secondRunDefinitionsUnchanged", true);
        evidence.put("explicitMixedAndUnknownPreserved", true); evidence.put("isolatedH2Only", true);
        evidence.put("perStatementDiagnostics", diagnostics);
        Path output = Path.of("../../tmp/test/jiuwen-local46-20261013/migration-" + diagnostics + ".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent()); mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), evidence);
    }
    private List<List<String>> values(JdbcTemplate jdbc, String table, List<String> columns) {
        String selected = columns.stream().map(name -> "\"" + name + "\"").collect(java.util.stream.Collectors.joining(","));
        return jdbc.query("SELECT " + selected + " FROM " + table + " ORDER BY id", (rs, index) -> {
            List<String> row = new ArrayList<>();
            for (int i = 1; i <= columns.size(); i++) row.add(rs.getString(i)); return row;
        });
    }
    private void executeCurrentScript(DriverManagerDataSource source, boolean diagnostics) throws Exception {
        try (var connection = source.getConnection()) {
            if (!diagnostics) {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
                return;
            }
            var traced = (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{java.sql.Connection.class}, (proxy, method, args) -> {
                Object result;
                try { result = method.invoke(connection, args); }
                catch (java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
                if (!method.getName().equals("createStatement")) return result;
                var statement = (java.sql.Statement) result;
                return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{java.sql.Statement.class},
                        (p, m, a) -> {
                    Object value;
                    try { value = m.invoke(statement, a); }
                    catch (java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
                    if (m.getName().equals("execute") && a != null && a[0] instanceof String sql) {
                        try (var check = connection.createStatement(); var rows = check.executeQuery("SELECT COUNT(*) FROM spans")) {
                            rows.next();
                            if (rows.getLong(1) != 1) System.out.println("MIGRATION_SPANS_COUNT=" + rows.getLong(1) + " AFTER " + sql);
                        }
                    }
                    return value;
                });
            });
            ScriptUtils.executeSqlScript(traced, new ClassPathResource("schema.sql"));
        }
    }
    private static String sha(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
}
