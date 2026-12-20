package com.observability.ingest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Driver;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 别名迁移的**事务**合同（1022 §5.2 / R1）。
 *
 * <p>{@code MbankResourceAliasMigrationTest} 里那条并发用例只验证了
 * {@code UPDATE ... WHERE resource_service_names = ?} 这个谓词本身（手写 SQL），并没有让迁移真的撞上
 * 冲突分支。本类补的是「走迁移入口」的情形：
 *
 * <ol>
 *   <li>管理者在「迁移读旧值」与「迁移 CAS 写入」之间改配置 —— 迁移必须被 CAS 挡住，且不覆盖新值；</li>
 *   <li>写完 {@code RUNNING} 检查点后失败 —— 检查点与别名都回滚；</li>
 *   <li>更新别名后失败 —— 别名回滚；</li>
 *   <li>写完 {@code COMPLETED} 但提交前失败 —— 什么都不留。</li>
 * </ol>
 *
 * <p><b>回滚断言不能只看「最后没有」</b>：那和「根本没写」长得一样。每个注入用例都先在
 * <b>事务内</b>读到中间态（检查点已是 RUNNING / COMPLETED、别名已追加），再在事务外确认它被回滚，
 * 才证明「写了并且回滚了」而不是「压根没执行到」。{@code noInjectionStillCommitsBoth} 是对照。
 *
 * <p>注入点用 {@link SeamJdbcTemplate} 实现，<b>不改生产代码</b>：按 SQL 内容在执行前/后插动作。
 * 「重启读回」不在这里 —— 它属于提交后的持久化验收，不能替代事务回滚测试。
 */
class MbankResourceAliasMigrationTransactionTest {

    private static final String KEY = MbankResourceAliasMigration.MIGRATION_KEY;
    private static final String ALIAS = MbankResourceAliasMigration.ALIAS_SERVICE_NAME;

    private static final String RUNNING_CHECKPOINT = "INSERT INTO obs_migration_state";
    private static final String ALIAS_UPDATE = "UPDATE obs_system SET resource_service_names";
    private static final String COMPLETED_CHECKPOINT = "UPDATE obs_migration_state SET state = 'COMPLETED'";

    private static final String INITIAL = "[\"mobile-ai-bank-agent\",\"mobile-bank-demo\"]";

    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        jdbc = new JdbcTemplate(database);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(database);
        jdbc.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'",
                INITIAL);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.shutdown();
        }
    }

    // ------------------------------------------------------------- 对照 ----

    @Test
    void noInjectionStillCommitsBothTheAliasAndTheCheckpoint() {
        // 对照组必须走**同一个** SeamJdbcTemplate（只是不挂任何 hook）。
        // 用普通 JdbcTemplate 做对照只能说明「原实现正常」，说明不了「注入夹具没有改变正常语义」。
        SeamJdbcTemplate seam = new SeamJdbcTemplate(database);
        MbankResourceAliasMigration migration = migrationOn(seam);

        MbankResourceAliasMigration.MigrationOutcome outcome = migration.apply();

        assertThat(outcome.state()).isEqualTo("COMPLETED");
        assertThat(outcome.aliasAppended()).isTrue();
        assertThat(names(row())).containsExactly("mobile-ai-bank-agent", "mobile-bank-demo", ALIAS);
        assertThat(checkpointStates()).containsExactly("COMPLETED");
    }

    // ------------------------------------------------------ 1) CAS 冲突 ----

    @Test
    void casConflictReachedThroughTheMigrationEntryKeepsTheManagerValue() {
        String managerValue = "[\"mobile-ai-bank-agent\",\"manager-new-alias\"]";
        // 在迁移的别名 UPDATE 真正执行之前，用**另一个事务**（另一个线程 -> 另一条连接）改配置，
        // 精确复现「读旧值 -> 管理者更新 -> 迁移拿旧值写」的窗口。
        SeamJdbcTemplate seam = new SeamJdbcTemplate(database);
        seam.before = sql -> {
            if (sql.contains(ALIAS_UPDATE)) {
                rewriteInOwnTransaction(managerValue);
            }
        };
        MbankResourceAliasMigration migration = migrationOn(seam);

        assertThatThrownBy(migration::apply)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("changed concurrently");

        // 管理者的新值原样留存，迁移没有覆盖它
        assertThat(names(row())).containsExactly("mobile-ai-bank-agent", "manager-new-alias");
        // 整笔事务回滚：连 RUNNING 检查点都不该留下
        assertThat(checkpointStates()).isEmpty();
    }

    // --------------------------- 2) 写完 RUNNING 检查点后失败 ----

    @Test
    void failureAfterTheRunningCheckpointRollsBackBothCheckpointAndAlias() {
        AtomicReference<List<String>> insideTransaction = new AtomicReference<>();
        SeamJdbcTemplate seam = new SeamJdbcTemplate(database);
        seam.after = sql -> {
            if (sql.contains(RUNNING_CHECKPOINT)) {
                insideTransaction.set(seam.queryForList(
                        "SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY));
                throw new IllegalStateException("injected: crash right after the RUNNING checkpoint");
            }
        };
        MbankResourceAliasMigration migration = migrationOn(seam);

        assertThatThrownBy(migration::apply)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected");

        // 事务内确实写进了 RUNNING —— 否则「事后为空」可能只是压根没执行到
        assertThat(insideTransaction.get()).containsExactly("RUNNING");
        // 事务外全部回滚
        assertThat(checkpointStates()).isEmpty();
        assertThat(names(row())).containsExactly("mobile-ai-bank-agent", "mobile-bank-demo");
        assertThat(names(row())).doesNotContain(ALIAS);
    }

    // ------------------------------------- 3) 更新别名后失败 ----

    @Test
    void failureAfterTheAliasUpdateRollsTheAliasBack() {
        AtomicReference<List<String>> insideTransaction = new AtomicReference<>();
        SeamJdbcTemplate seam = new SeamJdbcTemplate(database);
        seam.after = sql -> {
            if (sql.contains(ALIAS_UPDATE)) {
                insideTransaction.set(names(seam.queryForMap(
                        "SELECT system_key, resource_service_names FROM obs_system "
                                + "WHERE system_key = 'mbank-demo'")));
                throw new IllegalStateException("injected: crash right after the alias update");
            }
        };
        MbankResourceAliasMigration migration = migrationOn(seam);

        assertThatThrownBy(migration::apply)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected");

        // 事务内别名已经追加（证明这一笔写入真的发生了）
        assertThat(insideTransaction.get())
                .containsExactly("mobile-ai-bank-agent", "mobile-bank-demo", ALIAS);
        // 回滚后必须回到原值 —— 否则会留下「只写了一半」的别名集合
        assertThat(names(row())).containsExactly("mobile-ai-bank-agent", "mobile-bank-demo");
        assertThat(checkpointStates()).isEmpty();
    }

    // ------------------- 4) 写完 COMPLETED 但提交前失败 ----

    @Test
    void failureAfterTheCompletedCheckpointBeforeCommitPersistsNothing() {
        AtomicReference<List<String>> statesInside = new AtomicReference<>();
        AtomicReference<List<String>> namesInside = new AtomicReference<>();
        SeamJdbcTemplate seam = new SeamJdbcTemplate(database);
        seam.after = sql -> {
            if (sql.contains(COMPLETED_CHECKPOINT)) {
                statesInside.set(seam.queryForList(
                        "SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY));
                namesInside.set(names(seam.queryForMap(
                        "SELECT system_key, resource_service_names FROM obs_system "
                                + "WHERE system_key = 'mbank-demo'")));
                throw new IllegalStateException("injected: crash after COMPLETED, before commit");
            }
        };
        MbankResourceAliasMigration migration = migrationOn(seam);

        assertThatThrownBy(migration::apply)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected");

        // 提交前，事务内已经是「别名已追加 + COMPLETED」
        assertThat(statesInside.get()).containsExactly("COMPLETED");
        assertThat(namesInside.get()).contains(ALIAS);
        // 提交前失败 => 两者都不落库（它们必须属于同一个事务）
        assertThat(checkpointStates()).isEmpty();
        assertThat(names(row())).doesNotContain(ALIAS);
    }

    // ------------------------- 5) 跨 JVM 争用（双 READY 屏障，R125-T03/T04） ----

    /** 争用编排结果：READY/GO/退出码/OUTCOME/PRE 全记录，供断言与反例区分。 */
    private record ContentionRun(boolean bothReady, boolean goSent, String failureReason,
                                 List<String> outcomes, List<Integer> exitCodes,
                                 List<String> preStates, List<String> readyMarkers) {
    }

    /**
     * 双 READY 屏障编排：两 worker 各自读到同一前态后写 READY 旗标；父进程收齐两份才放 GO。
     * releaseGo=false 用于反例（不满足前置时父进程拒绝放行）。
     */
    private ContentionRun runDualReadyContention(Path dir, String mode1, String mode2,
                                                 boolean releaseGo, long readyTimeoutMs) throws Exception {
        // 小型合成旧配置文件库（不碰共享库）；AUTO_SERVER 让两个 JVM 同时持有连接
        String dbPath = dir.resolve("contend").toAbsolutePath().toString().replace('\\', '/');
        String url = "jdbc:h2:file:" + dbPath
                + ";AUTO_SERVER=TRUE;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        org.springframework.jdbc.datasource.SimpleDriverDataSource dataSource =
                new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                        (java.sql.Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                        url, "sa", "");
        JdbcTemplate seed = new JdbcTemplate(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(dataSource);
        seed.update("UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'",
                INITIAL);

        String java = Paths.get(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java")
                .toString();
        String classPath = System.getProperty("java.class.path");
        List<Process> workers = new ArrayList<>();
        List<Path> outputs = new ArrayList<>();
        boolean bothReady = false;
        boolean goSent = false;
        String failureReason = null;
        try {
            for (int index = 0; index < 2; index++) {
                String mode = index == 0 ? mode1 : mode2;
                Path out = dir.resolve("worker-" + index + ".txt");
                outputs.add(out);
                workers.add(new ProcessBuilder(java, "-cp", classPath,
                        MbankAliasContentionWorker.class.getName(), url, "w" + index, mode,
                        dir.toAbsolutePath().toString())
                        .redirectErrorStream(true).redirectOutput(out.toFile()).start());
                // 等 w0 的 PRE 出现再起 w1，避免 AUTO_SERVER 未就绪造成基础设施性失败
                if (index == 0) {
                    long until = System.currentTimeMillis() + 30_000;
                    boolean preSeen = false;
                    while (System.currentTimeMillis() < until) {
                        if (Files.exists(out) && Files.readAllLines(out).stream()
                                .anyMatch(l -> l.startsWith("PRE:"))) {
                            preSeen = true;
                            break;
                        }
                        Thread.sleep(50);
                    }
                    if (!preSeen) {
                        failureReason = "worker0 never reached PRE";
                    }
                }
            }

            // 双 READY 屏障：收齐两份 READY 旗标才放 GO
            if (failureReason == null) {
                long deadline = System.currentTimeMillis() + readyTimeoutMs;
                while (System.currentTimeMillis() < deadline) {
                    boolean r0 = Files.exists(dir.resolve("ready-w0.flag"));
                    boolean r1 = Files.exists(dir.resolve("ready-w1.flag"));
                    if (r0 && r1) {
                        bothReady = true;
                        break;
                    }
                    for (Process worker : workers) {
                        if (worker.isAlive() == false && !bothReady) {
                            failureReason = "a worker exited before both READY";
                            break;
                        }
                    }
                    if (failureReason != null) {
                        break;
                    }
                    Thread.sleep(50);
                }
                if (bothReady && releaseGo) {
                    Files.writeString(dir.resolve("go.flag"), String.valueOf(System.currentTimeMillis()));
                    goSent = true;
                } else if (failureReason == null) {
                    failureReason = "READY timeout (" + readyTimeoutMs + "ms)";
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failureReason = "orchestration interrupted";
        }

        // 等 worker 结束（最多 90s）—— 清场必须在退出等待**之后**，
        // 否则会把刚放行 GO、还在迁移的 worker 强杀掉（首测 outcomes=[] 就是这么来的）
        List<Integer> exitCodes = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 90_000;
        for (Process worker : workers) {
            while (worker.isAlive() && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            exitCodes.add(worker.isAlive() ? Integer.MIN_VALUE : worker.exitValue());
        }
        // 兜底清场：仍存活（hang 等）的 worker 此时才强杀
        for (Process worker : workers) {
            if (worker.isAlive()) {
                worker.destroyForcibly();
            }
        }

        List<String> outcomes = new ArrayList<>();
        List<String> preStates = new ArrayList<>();
        List<String> readyMarkers = new ArrayList<>();
        for (Path out : outputs) {
            if (!Files.exists(out)) {
                continue;
            }
            for (String line : Files.readAllLines(out)) {
                if (line.startsWith("OUTCOME:")) {
                    outcomes.add(line);
                } else if (line.startsWith("PRE:")) {
                    preStates.add(line);
                } else if (line.startsWith("READY:")) {
                    readyMarkers.add(line);
                }
            }
        }
        return new ContentionRun(bothReady, goSent, failureReason, outcomes, exitCodes,
                preStates, readyMarkers);
    }

    /** 允许的受控冲突：主键/唯一键冲突或行锁超时（两个 worker 都从同一前态进入写路径的必然结果）。 */
    private boolean isAllowedConflict(String outcomeLine) {
        String lower = outcomeLine.toLowerCase();
        return lower.contains("duplicate") || lower.contains("unique") || lower.contains("primary key")
                || lower.contains("timeout") && lower.contains("lock")
                || lower.contains("concurrent update");
    }

    @Test
    void dualReadyBarrierProducesExactlyOneAppendAndAllowedConflictsOnly() throws Exception {
        Path work = Files.createTempDirectory("aic-dual-ready");
        ContentionRun run = runDualReadyContention(work, "normal", "normal", true, 120_000);

        System.out.println("[EVIDENCE] bothReady=" + run.bothReady() + " goSent=" + run.goSent()
                + " failureReason=" + run.failureReason()
                + " exitCodes=" + run.exitCodes() + " outcomes=" + run.outcomes());
        assertThat(run.bothReady()).as("双 READY 必须收齐").isTrue();
        assertThat(run.goSent()).isTrue();
        assertThat(run.failureReason()).isNull();
        assertThat(run.preStates()).hasSize(2);
        // PRE 行格式为 "PRE:<workerId>:<json>"，比较的是前态本身而不是带 id 的整行
        String pre0 = run.preStates().get(0).substring(run.preStates().get(0).indexOf(':', 4) + 1);
        String pre1 = run.preStates().get(1).substring(run.preStates().get(1).indexOf(':', 4) + 1);
        assertThat(pre0).as("两 worker 读到同一前态").isEqualTo(pre1);

        // 恰好一次成功追加；另一 worker 只允许幂等短路或受控冲突。
        // 两种 OUTCOME 格式不同：
        //   成功: OUTCOME:<key>|<state>|<appended>|<aliasPresent>
        //   失败: OUTCOME:FAILED|<workerId>|<异常类>|<消息>
        long appended = 0;
        for (String outcome : run.outcomes()) {
            String body = outcome.substring("OUTCOME:".length());
            String[] parts = body.split("\\|");
            if ("FAILED".equals(parts[0])) {
                assertThat(isAllowedConflict(body))
                        .as("失败必须是受控冲突类别: " + outcome).isTrue();
            } else {
                assertThat(parts[1]).as("成功路径必须是 COMPLETED: " + outcome).isEqualTo("COMPLETED");
                if ("true".equals(parts[2])) {
                    appended++;
                }
            }
        }
        assertThat(appended).as("outcomes=%s", run.outcomes()).isEqualTo(1);

        // 最终库状态：别名只出现一次、检查点恰一条 COMPLETED
        String dbPath = work.resolve("contend").toAbsolutePath().toString().replace('\\', '/');
        String url = "jdbc:h2:file:" + dbPath + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        org.springframework.jdbc.datasource.SimpleDriverDataSource dataSource =
                new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                        (java.sql.Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                        url, "sa", "");
        JdbcTemplate verify = new JdbcTemplate(dataSource);
        List<String> states = verify.queryForList(
                "SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY);
        assertThat(states).containsExactly("COMPLETED");
        String names = verify.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'",
                String.class);
        assertThat(names.split(ALIAS, -1)).as("别名只出现一次: " + names).hasSize(2);
    }

    @Test
    void orchestrationRefusesToReleaseGoWhenAWorkerNeverReadies() throws Exception {
        Path work = Files.createTempDirectory("aic-not-ready");
        ContentionRun run = runDualReadyContention(work, "normal", "hang", true, 15_000);

        System.out.println("[EVIDENCE] notReady: bothReady=" + run.bothReady() + " goSent=" + run.goSent()
                + " failureReason=" + run.failureReason() + " outcomes=" + run.outcomes());
        assertThat(run.bothReady()).as("hang worker 永不 READY").isFalse();
        assertThat(run.goSent()).as("父进程不得放行").isFalse();
        assertThat(run.failureReason()).contains("READY");
        // 反例：不允许任何 worker 报告成功追加
        assertThat(run.outcomes().stream().filter(l -> l.contains("|true|")).count())
                .as("未 READY 就不得有成功追加").isZero();
    }

    @Test
    void workerCrashBeforeReadyFailsTheOrchestration() throws Exception {
        Path work = Files.createTempDirectory("aic-crash");
        ContentionRun run = runDualReadyContention(work, "normal", "crash", true, 15_000);

        System.out.println("[EVIDENCE] crash: bothReady=" + run.bothReady() + " goSent=" + run.goSent()
                + " failureReason=" + run.failureReason() + " outcomes=" + run.outcomes()
                + " exitCodes=" + run.exitCodes());
        assertThat(run.bothReady()).isFalse();
        assertThat(run.goSent()).as("崩溃后不得放行").isFalse();
        assertThat(run.failureReason()).isNotNull();
        assertThat(run.outcomes().stream().filter(l -> l.contains("|true|")).count()).isZero();
    }

    /**
     * RV24-18 反例：一个 worker 伪造「成功 OUTCOME」后以非零码退出（落库未动）。
     * 朴素按 OUTCOME 行计数会得出 2 次成功追加；验收真值=持久化状态（第三连接重开）：
     * 检查点恰一条 COMPLETED、别名恰好一次——伪造声明被落库状态否决。
     */
    @Test
    void fabricatedSuccessOutcomeIsRejectedByPersistedState() throws Exception {
        Path work = Files.createTempDirectory("aic-fake-outcome");
        ContentionRun run = runDualReadyContention(work, "normal", "fakesuccess", true, 120_000);

        System.out.println("[EVIDENCE] fake: bothReady=" + run.bothReady() + " goSent=" + run.goSent()
                + " exitCodes=" + run.exitCodes() + " outcomes=" + run.outcomes());
        assertThat(run.bothReady()).as("双 READY 收齐").isTrue();
        assertThat(run.goSent()).isTrue();
        assertThat(run.outcomes().stream().anyMatch(l -> l.contains("COMPLETED|true|true")))
                .as("伪造 OUTCOME 必须出现在输出中").isTrue();
        // 伪造者（w1）必须以非零码退出：OUTCOME 声称成功 × 退出码异常 = 矛盾证据
        assertThat(run.exitCodes().get(1)).as("伪造 worker 必须异常退出").isNotEqualTo(0);
        // 朴素 OUTCOME 统计 > 1（反例成立的前提：只信 OUTCOME 会误判两次成功）
        long naiveAppended = run.outcomes().stream()
                .filter(l -> !l.startsWith("OUTCOME:FAILED") && l.contains("|true|")).count();
        assertThat(naiveAppended).as("朴素 OUTCOME 计数必须 > 1（反例才成立）").isGreaterThan(1);
        // 第三连接重开：持久化状态才是真值
        String dbPath = work.resolve("contend").toAbsolutePath().toString().replace('\\', '/');
        String url = "jdbc:h2:file:" + dbPath + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        org.springframework.jdbc.datasource.SimpleDriverDataSource dataSource =
                new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                        (java.sql.Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                        url, "sa", "");
        JdbcTemplate verify = new JdbcTemplate(dataSource);
        List<String> states = verify.queryForList(
                "SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY);
        assertThat(states).as("检查点恰一条 COMPLETED（伪造者不产生检查点）").containsExactly("COMPLETED");
        String names = verify.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'",
                String.class);
        assertThat(names.split(ALIAS, -1)).as("别名只出现一次（伪造者未落库）: " + names).hasSize(2);
    }


    // --------------------------------------------------------------- 夹具 ----

    private MbankResourceAliasMigration migrationOn(SeamJdbcTemplate seam) {
        return new MbankResourceAliasMigration(seam, new ObjectMapper(),
                new DataSourceTransactionManager(database));
    }

    /** 用另一个线程执行，保证是**独立事务**：同线程会通过 DataSourceUtils 加入当前事务。 */
    private void rewriteInOwnTransaction(String json) {
        Thread manager = new Thread(() -> new JdbcTemplate(database).update(
                "UPDATE obs_system SET resource_service_names = ? WHERE system_key = 'mbank-demo'", json));
        manager.start();
        try {
            manager.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("manager update was interrupted", interrupted);
        }
    }

    private List<String> checkpointStates() {
        return jdbc.queryForList("SELECT state FROM obs_migration_state WHERE migration_key = ?",
                String.class, KEY);
    }

    /** 单列取值：文件库开着 DATABASE_TO_LOWER=TRUE、内存库是大写列名，按列名取会踩大小写差异。 */
    private List<String> namesOf(JdbcTemplate template, String sql) {
        Map<String, Object> map = template.queryForMap(sql);
        Object value = map.values().iterator().next();
        try {
            return new ObjectMapper().readValue(String.valueOf(value), new TypeReference<List<String>>() { });
        } catch (Exception failure) {
            throw new AssertionError("resource_service_names is not a legal string array", failure);
        }
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap(
                "SELECT system_key, resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'");
    }

    private List<String> names(Map<String, Object> row) {
        try {
            return new ObjectMapper().readValue(
                    String.valueOf(row.get("RESOURCE_SERVICE_NAMES")), new TypeReference<List<String>>() { });
        } catch (Exception failure) {
            throw new AssertionError("resource_service_names is not a legal string array", failure);
        }
    }

    /**
     * 独立 JDBC 工作进程：只连库、只跑迁移，不起 Web 后端（1022 §13.3-2 跨 JVM 补证）。
     * 先在屏障上等测试放行，两个进程才同时进入迁移，制造真实争用。
     */
    public static final class AliasMigrationWorker {

        public static void main(String[] args) throws Exception {
            String url = args[0];
            long deadline = System.currentTimeMillis() + 60_000;
            org.springframework.jdbc.datasource.SimpleDriverDataSource dataSource =
                    new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                            (Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                            url, "sa", "");
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            while (System.currentTimeMillis() < deadline) {
                String phase = jdbc.queryForObject("SELECT phase FROM aic_barrier WHERE id = 1", String.class);
                if ("go".equals(phase)) {
                    break;
                }
                Thread.sleep(20);
            }
            try {
                MbankResourceAliasMigration.MigrationOutcome outcome =
                        new MbankResourceAliasMigration(jdbc, new ObjectMapper(),
                                new DataSourceTransactionManager(dataSource)).apply();
                System.out.println("OUTCOME:" + outcome.migrationKey() + "|" + outcome.state() + "|"
                        + outcome.aliasAppended() + "|" + outcome.aliasPresent());
                System.out.flush();
                System.exit(0);
            } catch (Exception failure) {
                System.out.println("OUTCOME:FAILED|" + failure.getClass().getSimpleName() + "|"
                        + String.valueOf(failure.getMessage()).replace('\n', ' '));
                System.out.flush();
                System.exit(1);
            }
        }

        private AliasMigrationWorker() {
        }
    }

    /**
     * 只在测试里存在的故障注入点：按 SQL 内容决定「执行前」与「执行后」做什么。
     * 它是 JdbcTemplate 的子类，因此连接、事务、参数绑定语义全部保持原样；
     * 注入动作可以再用本实例查询，从而在**同一事务内**读到中间态。
     */
    private static final class SeamJdbcTemplate extends JdbcTemplate {

        private Consumer<String> before;
        private Consumer<String> after;

        SeamJdbcTemplate(javax.sql.DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public int update(String sql, Object... args) {
            if (before != null) {
                before.accept(sql);
            }
            int rows = super.update(sql, args);
            if (after != null) {
                after.accept(sql);
            }
            return rows;
        }
    }
}
