package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.history.HistoryCapacityGenerator;
import com.observability.metrics.history.HistoryRangeQuery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PLT-TC-037/038 U fixture. Runs the actual six-operand port against isolated H2 files.
 * The fact projection has the identity constraint and columns used by OnlineSnapshot only.
 * No receiver, client, application server, production data or Redis is involved.
 */
class HistoryDirectReadTest {
    private static final Instant START = Instant.parse("2026-10-01T00:00:00Z");
    private static final List<String> IDS = List.of("REL-016", "RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-001");
    private static final List<String> SYSTEMS = List.of("sys-a", "sys-b");
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @TempDir Path temp;

    private static final class MeasuredJdbc extends JdbcTemplate {
        private final ThreadLocal<Integer> fetched = ThreadLocal.withInitial(() -> 0);
        private volatile String statement;

        MeasuredJdbc(DriverManagerDataSource source) {
            super(source);
        }

        @Override public void query(String sql, RowCallbackHandler handler, Object... args) {
            if (!sql.contains("from m1_entry a left join metric_fact")) {
                super.query(sql, handler, args);
                return;
            }
            statement = sql;
            int[] count = {0};
            super.query(sql, rs -> {
                count[0]++;
                handler.processRow(rs);
            }, args);
            fetched.set(fetched.get() + count[0]);
        }
    }

    private final class Copy implements AutoCloseable {
        final String system;
        final int minutes;
        final Instant end;
        final Connection keepOpen;
        final MeasuredJdbc db;
        final FixedBatchQuery previous;
        final FixedBatchQuery candidate;
        final List<MetricQuery> queries;

        Copy(Path root, String system, int minutes, boolean initialize) throws Exception {
            this.system = system;
            this.minutes = minutes;
            end = START.plusSeconds(minutes * 60L);
            Path base = root.resolve(system).toAbsolutePath();
            if (initialize && Files.exists(Path.of(base + ".mv.db"))) throw new FileAlreadyExistsException(base.toString());
            var ds = new DriverManagerDataSource("jdbc:h2:file:" + base.toString().replace('\\','/')
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE" + (initialize ? "" : ";IFEXISTS=TRUE"), "sa", "");
            keepOpen = ds.getConnection();
            try {
                db = new MeasuredJdbc(ds);
                var env = new MockEnvironment().withProperty("observability.m1.system", system)
                        .withProperty("observability.m1.producers", "synthetic")
                        .withProperty("server.address", "127.0.0.1")
                        .withProperty("observability.ingest.fixed-batch-admission", "true")
                        .withProperty("observability.metrics.fixed-batch.enabled", "true")
                        .withProperty("OBS_INGEST_WRITERS", "fixture:" + system + ":synthetic");
                env.setActiveProfiles("m1-isolated-test");
                var ledger = new OnlineMetricLedger(db, new DataSourceTransactionManager(ds), null, mapper, env);
                Path empty = root.resolve(system + "-empty.json");
                if (initialize) {
                    Files.writeString(empty, "[]", StandardOpenOption.CREATE_NEW);
                    seed();
                }
                previous = new FixedBatchQuery(null, catalog, mapper, empty.toString());
                candidate = new FixedBatchQuery(null, catalog, mapper, empty.toString());
                ReflectionTestUtils.setField(candidate, "online", ledger);
                queries = IDS.stream().map(id -> catalog.governQuery(id, null, START, end, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(system))).toList();
            } catch (Throwable failure) {
                keepOpen.close();
                throw failure;
            }
        }

        private void seed() throws Exception {
            db.execute("create table metric_fact(system_key varchar(64), fingerprint varchar(64), metric_id varchar(32), "
                    + "metric_value double, tags_json varchar(1024), unique(system_key,fingerprint))");
            String[] tags = new String[3];
            for (int j = 0; j < 3; j++) tags[j] = mapper.writeValueAsString(catalog.describe(IDS.get(j)).fixedTags());
            try (var c = db.getDataSource().getConnection();
                 var fact = c.prepareStatement("insert into metric_fact values(?,?,?,?,?)");
                 var entry = c.prepareStatement("insert into m1_entry values(?,'synthetic',?,?,?,?,?,?,?,null,?,true)")) {
                c.setAutoCommit(false);
                var rows = HistoryCapacityGenerator.stream(START, minutes).filter(s -> system.equals(s.systemKey())).iterator();
                while (rows.hasNext()) {
                    var s = rows.next();
                    for (int j = 0; j < 3; j++) {
                        int rev = 3 * (s.minute() - 1) + j + 1;
                        String key = "fact-" + rev;
                        fact.setString(1, system);
                        fact.setString(2, key);
                        fact.setString(3, IDS.get(j));
                        fact.setLong(4, j == 0 ? 1 : j == 1 ? s.input() : s.output());
                        fact.setString(5, tags[j]);
                        fact.addBatch();
                        entry.setString(1, system);
                        entry.setString(2, s.requestId());
                        entry.setInt(3, j);
                        entry.setString(4, s.requestId());
                        entry.setString(5, IDS.get(j));
                        entry.setLong(6, s.observedAt().getEpochSecond() * 1_000_000_000L);
                        entry.setString(7, "synthetic-" + rev);
                        entry.setString(8, key);
                        entry.setInt(9, rev);
                        entry.addBatch();
                    }
                    if (s.minute() % 500 == 0 || !rows.hasNext()) {
                        fact.executeBatch();
                        entry.executeBatch();
                        c.commit();
                    }
                }
            }
            // No m1_entry for old unversioned facts. They cannot contribute to the new totals.
            db.update("insert into metric_fact values(?, 'legacy', 'REL-016', 999, '{}')", system);
            // Next bucket has an admission but no usage evidence. It must not turn into zero tokens.
            db.update("insert into metric_fact values(?, 'pending', 'REL-016', 1, '{}')", system);
            db.update("insert into m1_entry values(?,'synthetic','pending',0,'pending','REL-016',?,"
                            + "'synthetic-pending','pending',null,?,true)",
                    system, end.plusSeconds(60).getEpochSecond() * 1_000_000_000L, 3L * minutes + 1);
            db.update("update m1_state set revision=?, generation=1, test_time=? where domain_key=?",
                    3L * minutes + 1, end.plusSeconds(420).toEpochMilli(), system);
            db.update("update m1_seal set last_seq=?, through_ms=? where domain_key=?",
                    minutes + 1, end.plusSeconds(300).toEpochMilli(), system);
        }

        String digest() throws Exception {
            var hash = MessageDigest.getInstance("SHA-256");
            int count = 0;
            for (String sql : List.of("select * from metric_fact order by fingerprint",
                    "select * from m1_entry order by revision", "select * from m1_state", "select * from m1_seal")) {
                try (var st = keepOpen.createStatement(); var rs = st.executeQuery(sql)) {
                    while (rs.next()) {
                        count++;
                        for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                            hash.update(mapper.writeValueAsBytes(rs.getString(i)));
                            hash.update((byte) '\n');
                        }
                    }
                }
            }
            assertEquals(6 * minutes + 5, count);
            return count + ":" + HexFormat.of().formatHex(hash.digest());
        }

        void hidden() {
            var values = previous.queryAll(queries);
            assertEquals(IDS.size(), values.size());
            for (var value : values.values()) {
                assertEquals(MetricDataStatus.WAITING_SOURCE, value.status());
                assertNull(value.rangeSummary());
                assertTrue(value.points().isEmpty());
            }
        }

        void waiting() {
            var q = catalog.governQuery("RUN-024", null, end, end.plusSeconds(300), "5m", Map.of())
                    .withGrantedSystemKeys(List.of(system));
            for (var port : List.of(previous, candidate)) {
                var result = port.query(q);
                assertEquals(MetricDataStatus.WAITING_SOURCE, result.status());
                assertTrue(result.points().isEmpty());
                assertNull(result.rangeSummary());
            }
        }

        Sample read(int batch) {
            db.fetched.set(0);
            long start = System.nanoTime();
            var values = candidate.queryAll(queries);
            long elapsed = System.nanoTime() - start;
            int fetched = db.fetched.get();
            assertEquals(3 * minutes, fetched);
            assertEquals(IDS.size(), values.size());
            int factor = system.equals("sys-a") ? 1 : 2;
            double input = cycle(minutes, 7) * factor;
            double output = cycle(minutes, 3) * factor;
            double[] expected = {minutes, input, output, input + output, (input + output) / minutes, 1d / 60};
            for (int j = 0; j < IDS.size(); j++) {
                var result = values.get(IDS.get(j));
                assertEquals(MetricDataStatus.FRESH, result.status());
                assertEquals("fixed-batch/online-r" + (3 * minutes + 1) + "-g1", result.source());
                var summary = result.rangeSummary();
                assertNotNull(summary);
                assertEquals("COMPLETE", summary.state());
                assertEquals(expected[j], summary.value(), 1e-7);
                assertEquals(minutes / 5, result.points().size());
                for (int k = 0; k < result.points().size(); k++) {
                    var point = result.points().get(k);
                    int hi = (k + 1) * 5;
                    double in = (cycle(hi, 7) - cycle(hi - 5, 7)) * factor;
                    double out = (cycle(hi, 3) - cycle(hi - 5, 3)) * factor;
                    double[] bucket = {5, in, out, in + out, (in + out) / 5, 1d / 60};
                    assertEquals(START.plusSeconds(hi * 60L), point.timestamp());
                    assertEquals(system, point.systemKey());
                    assertEquals(bucket[j], point.value(), 1e-7);
                }
            }
            return new Sample(batch, system, elapsed, fetched);
        }

        String plan() {
            assertNotNull(db.statement);
            return db.queryForObject("explain analyze " + db.statement, String.class, system,
                    START.getEpochSecond() * 1_000_000_000L, end.getEpochSecond() * 1_000_000_000L);
        }

        @Override public void close() throws Exception { keepOpen.close(); }
    }

    // Closed-form oracle, independent of the iterator and SQL grouping.
    private static long cycle(int n, int period) {
        long r = n % period;
        return (long) (n / period) * period * (period + 1) / 2 + r * (r + 3) / 2;
    }

    record Sample(int batch, String system, long nanos, int fetchedRows) {}

    @Test void shadowRollbackAndColdReopen() throws Exception {
        for (String system : SYSTEMS) {
            String digest;
            try (var c = new Copy(temp, system, 15, true)) {
                digest = c.digest();
                c.waiting();
                c.hidden();
                var shadow = c.read(0);
                c.hidden();
                var gray = c.read(1);
                assertEquals(digest, c.digest());
                c.hidden();
                assertEquals(digest, c.digest());
                System.out.println("PLT-TC-038 " + system + " before=gray=rollback " + digest);
                System.out.println("PLT-TC-037 smoke " + shadow + " " + gray + "\n" + c.plan());
            }
            try (var reopened = new Copy(temp, system, 15, false)) {
                assertEquals(digest, reopened.digest());
                reopened.hidden();
                reopened.waiting();
                reopened.read(2);
                assertEquals(digest, reopened.digest());
                System.out.println("PLT-TC-038 cold " + system + " " + digest);
            }
        }
    }

    @Test void overLimitIsRejectedByHistoryRequest() {
        var scope = new HistoryRangeQuery.Scope("sys-a", "REL-016", Map.of());
        assertThrows(IllegalArgumentException.class, () -> new HistoryRangeQuery.Request(
                scope, START, START.plusSeconds(31L * 86400 + 300), "v1", false, false));
    }

    /** Manual only, from an externally reserved exclusive slot. Never run by the JUnit suite. */
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !"--exclusive-slot".equals(args[0])) {
            throw new IllegalArgumentException("Expected --exclusive-slot <new output directory>");
        }
        new HistoryDirectReadTest().measure(Files.createDirectory(Path.of(args[1])));
    }

    private void measure(Path root) throws Exception {
        try (var a = new Copy(root, "sys-a", 44640, true); var b = new Copy(root, "sys-b", 44640, true)) {
            var pool = Executors.newFixedThreadPool(8);
            try (var log = Files.newBufferedWriter(root.resolve("samples.jsonl"), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW)) {
                List<Long> times = new ArrayList<>();
                int errors = 0;
                for (int round = -10; round < 13; round++) {
                    int size = round == 12 ? 4 : 8;
                    List<Callable<Sample>> tasks = new ArrayList<>();
                    for (int i = 0; i < size; i++) {
                        int index = round * 8 + i;
                        tasks.add(() -> (index % 2 == 0 ? a : b).read(index));
                    }
                    for (var future : pool.invokeAll(tasks)) {
                        try {
                            Sample sample = future.get();
                            log.write(mapper.writeValueAsString(sample));
                            if (round >= 0) times.add(sample.nanos());
                        } catch (ExecutionException ex) {
                            errors++;
                            log.write(mapper.writeValueAsString(Map.of("round", round, "error", ex.getCause().toString())));
                        }
                        log.newLine();
                        log.flush();
                    }
                    if (errors > 0) throw new AssertionError("Read failures: " + errors);
                    if (round == -1) {
                        Files.writeString(root.resolve("plan-a.txt"), a.plan());
                        Files.writeString(root.resolve("plan-b.txt"), b.plan());
                    }
                }
                Collections.sort(times);
                assertEquals(100, times.size());
                long p95 = times.get(94);
                Files.writeString(root.resolve("result.json"), mapper.writeValueAsString(Map.of(
                        "batches", times.size(), "p95Nanos", p95, "errors", errors, "differences", 0)));
                assertTrue(p95 <= 2_000_000_000L, "p95 exceeds two seconds");
            } finally {
                pool.shutdown();
                if (!pool.awaitTermination(2, TimeUnit.MINUTES)) throw new IllegalStateException("Readers still active");
            }
        }
    }
}
