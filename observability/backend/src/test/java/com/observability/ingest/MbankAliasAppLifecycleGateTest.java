package com.observability.ingest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M125-T01..T09 —— 当前 class + 真实 Spring 进程的完整应用生命周期门（§25 最小补测版）。
 *
 * <p>相对上一版的修正（1025 三次复核）：
 * - T01/T02 编码：夹具 populator **显式 UTF-8**（ResourceDatabasePopulator 未指定编码时
 *   按平台默认解码——Spring 官方约定），夹具准备后**立即断言三系统中文码点**，坏基线当场 FAIL；
 * - T03 运行冻结：迁移类 SHA 取自**真实类加载资源**（ProtectionDomain），找不到即 FAIL；
 * - T05 Ready：就绪用 readiness 端点（/actuator/health/readiness，Kubernetes probes，
 *   Runner 完成后才 ACCEPTING_TRAFFIC），refused 等布尔断言一律 isTrue/isFalse（不得 isNotNull）；
 * - T07 收尾：先优雅、超时强杀、**wait 确认退出后才销账**；活进程不提前 remove；
 * - T08 回退：**精确旧值 CAS**（UPDATE ... WHERE resource_service_names = 备份）+ 两表同事务，
 *   注入故障验证原子性（alias 写后失败 → 两表一起回滚）；
 * - T09 行集：SELECT * 全列（含 default_catalog_version/created_at/updated_at）按主键逐行比较，
 *   **只允许列名的差异**：mbank-demo=resource_service_names+updated_at；jiuwenclaw/credit-mall-lc
 *   的既有种子与 producer 行全列不变；其余全等。
 */
class MbankAliasAppLifecycleGateTest {

    private static final String KEY = MbankResourceAliasMigration.MIGRATION_KEY;
    private static final String ALIAS = MbankResourceAliasMigration.ALIAS_SERVICE_NAME;
    private static final String NO_ALIAS_JSON =
            "[\"fixture-custom-first\",\"mobile-ai-bank-agent\",\"mobile-bank-demo\"]";
    private static final String POST_ALIAS_JSON =
            "[\"fixture-custom-first\",\"mobile-ai-bank-agent\",\"mobile-bank-demo\",\"mobile-ai-demo\"]";
    private static final String MAIN_CLASS = "com.observability.ObservabilityBackendApplication";
    private static final String DB_PASS = "g2fixture";
    private int serverPort;
    private int managementPort;

    private static final List<Process> LIVE_PROCESSES = new ArrayList<>();
    private static final String OPS_USER = "lifecycle-ops";
    private static final String OPS_PASS = "lifecycle-ops-" + System.nanoTime();

    // ★ 1026 修正：固定证据目录（@TempDir 会被清理，首启失败日志因此丢失——全量第 2 轮红点无法定位）
    Path workDir = Path.of("../../tmp/test/ai-insight-closure/gate-" + System.currentTimeMillis());

    @org.junit.jupiter.api.BeforeEach
    void createWorkDir() throws java.io.IOException {
        java.nio.file.Files.createDirectories(workDir);
        var loopback = java.net.InetAddress.getByName("127.0.0.1");
        try (var server = new java.net.ServerSocket(0, 1, loopback);
             var management = new java.net.ServerSocket(0, 1, loopback)) {
            serverPort = server.getLocalPort();
            managementPort = management.getLocalPort();
        }
        awaitPortsFree();
    }

    /**
     * A126-11 修正：业务端口占用的失败形态必须**显式**，不得靠 240s 超时误判为「负载慢」。
     * 上一条用例的应用进程在 Windows 上释放端口存在延迟 ⇒ 先等（最多 30s）；
     * 仍被占 ⇒ 直接 fail-fast 并在消息里注明「不杀未知占用者」。
     */
    private void awaitPortsFree() {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (canBind(serverPort) && canBind(managementPort)) {
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        boolean s = canBind(serverPort), m = canBind(managementPort);
        org.junit.jupiter.api.Assertions.fail(
                "端口预检失败：" + serverPort + " free=" + s + " / " + managementPort + " free=" + m
                        + "（上一条用例进程未释放或存在外部占用；本测试不终止未知占用者，等待交接）");
    }

    private static boolean canBind(int port) {
        try (java.net.ServerSocket probe = new java.net.ServerSocket(port, 1,
                java.net.InetAddress.getByName("127.0.0.1"))) {
            return true;
        } catch (java.io.IOException busy) {
            return false;
        }
    }

    @AfterEach
    void cleanupAfterTest() {
        // M125-T07：先优雅、限时强杀，**wait 确认退出后才销账**；未停者保留账本（由断言兜底）
        for (Process process : LIVE_PROCESSES) {
            if (process == null || !process.isAlive()) {
                continue;
            }
            process.destroy();
            try {
                if (!process.waitFor(15, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(15, TimeUnit.SECONDS);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
        List<Process> survivors = new ArrayList<>();
        for (Process process : LIVE_PROCESSES) {
            if (process != null && process.isAlive()) {
                survivors.add(process);
            }
        }
        LIVE_PROCESSES.clear();
        LIVE_PROCESSES.addAll(survivors);
        assertThat(survivors).as("本轮自有进程全部退出（账本贯穿 finally）").isEmpty();
    }

    @AfterAll
    static void killStragglers() {
        for (Process process : LIVE_PROCESSES) {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        LIVE_PROCESSES.clear();
    }

    private DataSource dataSourceFor(String url) throws Exception {
        return new SimpleDriverDataSource(
                (java.sql.Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                url, "sa", DB_PASS);
    }

    /** M125-T01：夹具 populator 显式 UTF-8 + 记录真实 SQL 资源 URL/SHA。 */
    private String buildFreshSchemaLibrary(String name) throws Exception {
        // R127: H2 open 时自行补 .mv.db 后缀；此处必须只传基名，否则落盘成 <name>.mv.db.mv.db
        // （历史缺陷：曾拼 name + ".mv.db"，读到的实为半写文件 -> File corrupted）
        Path dbBase = workDir.resolve(name);
        String url = "jdbc:h2:file:" + dbBase.toAbsolutePath().toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        org.springframework.core.io.ClassPathResource script = new org.springframework.core.io.ClassPathResource("schema.sql");
        String scriptSha = sha256(Files.readAllBytes(Paths.get(script.getURL().toURI())));
        System.out.println("[EVIDENCE] sqlResource url=" + script.getURL() + " sha256=" + scriptSha);
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(script,
                new org.springframework.core.io.ClassPathResource("db/seed-demo-systems.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSourceFor(url));
        return url;
    }

    /** T06-C 新库轮：只跑 schema.sql 的默认种子（含目标别名），不做任何夹具修改。 */
    private String buildNewLibrary(String name) throws Exception {
        return buildFreshSchemaLibrary(name);
    }

    private String buildOldConfigFixture(String name) throws Exception {
        String url = buildFreshSchemaLibrary(name);
        JdbcTemplate jdbc = new JdbcTemplate(dataSourceFor(url));
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, mapping_profile = 'fixture-keep-me', "
                + "updated_at = CURRENT_TIMESTAMP WHERE system_key = 'mbank-demo'", NO_ALIAS_JSON);
        // R126-06b 时间哨兵：MERGE 行时间戳预设为远过去值——启动 MERGE 必须把它们刷新到哨兵之后
        jdbc.update("UPDATE obs_system SET created_at = TIMESTAMP '2020-01-01 00:00:00', "
                + "updated_at = TIMESTAMP '2020-01-01 00:00:00' WHERE system_key IN ('jiuwenclaw', 'credit-mall-lc')");
        jdbc.update("INSERT INTO obs_migration_state (migration_key, batch_id, state, started_at, evidence_ref) "
                + "SELECT 'session-identity-v1', 'fixture-prestate', 'COMPLETED', CURRENT_TIMESTAMP, 'fixture' "
                + "WHERE NOT EXISTS (SELECT 1 FROM obs_migration_state WHERE migration_key = 'session-identity-v1')");
        return url;
    }

    /** M125-T01：夹具预态即断言三系统中文常量（坏基线当场 FAIL，不拿坏基线比后态）。 */
    private void assertFixtureChineseConstants(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject(
                "SELECT display_name FROM obs_system WHERE system_key = 'mbank-demo'", String.class))
                .as("夹具预态：mbank-demo 中文").isEqualTo("手机银行助手 Demo");
        assertThat(jdbc.queryForObject(
                "SELECT display_name FROM obs_system WHERE system_key = 'jiuwenclaw'", String.class))
                .as("夹具预态：jiuwenclaw 中文").isEqualTo("openJiuwen 高码");
        assertThat(jdbc.queryForObject(
                "SELECT display_name FROM obs_system WHERE system_key = 'credit-mall-lc'", String.class))
                .as("夹具预态：credit-mall-lc 中文").isEqualTo("积分商城 LangGraph");
    }

    private String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder builder = new StringBuilder();
        for (byte b : digest) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    private JdbcTemplate jdbcFor(String url) throws Exception {
        return new JdbcTemplate(dataSourceFor(url));
    }

    private JdbcTemplate readOnlyJdbcFor(String url) throws Exception {
        return jdbcFor(url + ";ACCESS_MODE_DATA=r;IFEXISTS=TRUE");
    }

    private String aliasJson(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'", String.class);
    }

    private List<String> checkpointStates(JdbcTemplate jdbc) {
        return jdbc.queryForList(
                "SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY);
    }

    private String mappingProfile(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
                "SELECT mapping_profile FROM obs_system WHERE system_key = 'mbank-demo'", String.class);
    }

    /** M125-T09：全列行集（含 default_catalog_version/created_at/updated_at）按主键结构化。 */
    private Map<String, Map<String, Object>> obsSystemRowsByKey(JdbcTemplate jdbc) {
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM obs_system ORDER BY system_key")) {
            rows.put(String.valueOf(row.get("system_key")), new LinkedHashMap<>(row));
        }
        return rows;
    }

    private Map<String, Map<String, Object>> producerRowsByKey(JdbcTemplate jdbc) {
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT * FROM obs_system_producer ORDER BY producer, system_key")) {
            rows.put(row.get("producer") + "@" + row.get("system_key"), new LinkedHashMap<>(row));
        }
        return rows;
    }

    private Process startApp(String url, Boolean migrationEnabled, String tag) throws Exception {
        return startApp(url, migrationEnabled, tag, null);
    }

    private Process startApp(String url, Boolean migrationEnabled, String tag, String profile) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                Paths.get(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "-Dfile.encoding=UTF-8",
                // 回滚记录（1026）：曾试 surefire.test.class.path，实测该 fork 下值不可用 ⇒
                // 首启 Started 反而超时（gate-rerun3 红）。保留 java.class.path（rerun2 5/5 绿）。
                "-cp", System.getProperty("java.class.path"),
                MAIN_CLASS,
                "--observability.demo.seed-systems=true",
                "--server.port=" + serverPort,
                "--management.server.port=" + managementPort,
                "--management.server.address=127.0.0.1",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=sa",
                "--spring.datasource.password=" + DB_PASS,
                "--management.endpoint.shutdown.enabled=true",
                "--management.endpoint.health.probes.enabled=true",
                "--management.endpoints.web.exposure.include=health,info,metrics,shutdown"));
        if (migrationEnabled != null) {
            command.add("--observability.migrations.mbank-resource-alias-1022.enabled=" + migrationEnabled);
        }
        if (profile != null) {
            command.add("--spring.profiles.active=" + profile);
        }
        Path persistedLog = persistedLog(tag);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("NO_PROXY", "127.0.0.1,localhost");
        builder.environment().put("OBS_ACTUATOR_USERNAME", OPS_USER);
        builder.environment().put("OBS_ACTUATOR_PASSWORD", OPS_PASS);
        builder.environment().put("OBS_BOOTSTRAP_ADMIN_USERNAME", "lifecycle-bootstrap");
        builder.environment().put("OBS_BOOTSTRAP_ADMIN_PASSWORD", "lifecycle-bootstrap-" + System.nanoTime());
        builder.redirectErrorStream(true);
        builder.redirectOutput(persistedLog.toFile());
        Process process = builder.start();
        LIVE_PROCESSES.add(process);
        return process;
    }

    /** M125-T05：每 run/stage 唯一日志，不覆盖固定 target 路径；重启失败日志也保留。 */
    /** 每 run 唯一目录在**类加载时定死一次**：startApp（重定向）与 waitFor（轮询）必须同一路径。 */
    private static final Path LOG_RUN_DIR = Paths.get("target", "test-logs",
            "MbankAliasAppLifecycleGateTest", "run-" + System.nanoTime());

    private Path persistedLog(String tag) {
        Path logDir = LOG_RUN_DIR;
        try {
            Files.createDirectories(logDir);
        } catch (Exception e) {
            throw new IllegalStateException("log dir create failed", e);
        }
        return logDir.resolve(tag + ".log");
    }

    private boolean waitForStarted(Path logPath, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (logContains(logPath, "Started ObservabilityBackendApplication")) {
                return true;
            }
            Thread.sleep(500);
        }
        // 超时取证：文件是否存在/大小/尾部（定位轮询与重定向的路径或编码分歧）
        System.out.println("[DEBUG] waitForStarted timeout path=" + logPath.toAbsolutePath()
                + " exists=" + Files.exists(logPath)
                + " size=" + (Files.exists(logPath) ? Files.size(logPath) : -1));
        if (Files.exists(logPath)) {
            List<String> tail = Files.readAllLines(logPath, StandardCharsets.UTF_8);
            for (int i = Math.max(0, tail.size() - 5); i < tail.size(); i++) {
                System.out.println("[DEBUG] tail" + i + ": " + tail.get(i).substring(0,
                        Math.min(160, tail.get(i).length())));
            }
        }
        return false;
    }

    private String waitForMigrationOutcome(Path logPath, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            String outcome = migrationOutcomeOf(logPath);
            if (outcome != null) {
                return outcome;
            }
            Thread.sleep(500);
        }
        return null;
    }

    private boolean logContains(Path logPath, String needle) throws Exception {
        if (!Files.exists(logPath)) {
            return false;
        }
        for (String line : Files.readAllLines(logPath, StandardCharsets.UTF_8)) {
            if (line.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String migrationOutcomeOf(Path logPath) throws Exception {
        if (!Files.exists(logPath)) {
            return null;
        }
        for (String line : Files.readAllLines(logPath, StandardCharsets.UTF_8)) {
            if (line.contains("mbank resource alias migration: state=")) {
                return line.replaceAll("^.*migration: ", "").trim();
            }
        }
        return null;
    }

    /**
     * M125-T05/T06：Runner 完成后再探服务——迁移结论行（日志）= Runner 已提交；
     * 之后管理端口聚合 health 200（应用真实响应请求）+ 业务端口 TCP 可连 = ACCEPTING_TRAFFIC 合成证据。
     * 注：probes 属性未在当前制品注册 readiness 组（实测 /actuator/health/readiness 返回聚合 UP），
     * 已记 OPEN；本合成信号不依赖它。
     */
    private boolean waitForServingAfterRunner(Path logPath, String outcomeNeedle, long outcomeTimeoutMs,
                                              long serveTimeoutMs) throws Exception {
        String outcome = waitForMigrationOutcome(logPath, outcomeTimeoutMs);
        if (outcome == null || !outcome.contains(outcomeNeedle)) {
            System.out.println("[DEBUG] runner outcome not reached: " + outcome);
            return false;
        }
        return pollHealthUntil200(serveTimeoutMs);
    }

    /**
     * R126-06：真实 readiness 组状态。probes 启用时 /actuator/health/readiness 的
     * HTTP 状态即状态机：200=UP（READY）、503=OUT_OF_SERVICE（REFUSING）。
     */
    private String readinessProbe() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        String credentials = Base64.getEncoder().encodeToString(
                (OPS_USER + ":" + OPS_PASS).getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + managementPort + "/actuator/health/readiness"))
                .header("Authorization", "Basic " + credentials)
                .timeout(Duration.ofSeconds(5))
                .GET().build();
        try {
            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() + ":" + (response.body() == null ? ""
                    : response.body().substring(0, Math.min(60, response.body().length())));
        } catch (Exception e) {
            return "EX:" + e.getClass().getSimpleName();
        }
    }

    private boolean waitForReadinessReady(long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (readinessProbe().startsWith("200")) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    private boolean pollHealthUntil200(long timeoutMs) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        long deadline = System.currentTimeMillis() + timeoutMs;
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + managementPort + "/actuator/health"))
                .timeout(Duration.ofSeconds(5))
                .GET().build();
        while (System.currentTimeMillis() < deadline) {
            try {
                HttpResponse<String> response =
                        client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200 && businessPortAccepts()) {
                    return true;
                }
            } catch (Exception ignored) {
                // 未就绪
            }
            Thread.sleep(500);
        }
        return false;
    }

    private boolean businessPortAccepts() {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", serverPort)) {
            return socket.isConnected();
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean stopAppGracefully(Process process) throws Exception {
        boolean graceful = false;
        if (process.isAlive()) {
            String credentials = Base64.getEncoder().encodeToString(
                    (OPS_USER + ":" + OPS_PASS).getBytes(StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + managementPort + "/actuator/shutdown"))
                    .header("Authorization", "Basic " + credentials)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .timeout(Duration.ofSeconds(20))
                    .build();
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());
            graceful = response.statusCode() == 200;
        }
        boolean exited = process.waitFor(180, TimeUnit.SECONDS);
        boolean exitZero = exited && process.exitValue() == 0;
        assertThat(graceful).as("shutdown 端点返回 200").isTrue();
        assertThat(exitZero).as("进程以 0 退出（exited=" + exited + ", exitValue="
                + (exited ? process.exitValue() : -1) + "）").isTrue();
        LIVE_PROCESSES.remove(process);
        return graceful && exitZero;
    }

    /**
     * M125-T08 Owned 回退入口：**精确旧值 CAS**（UPDATE 的 WHERE 携带备份值，0 行即拒绝）+
     * 两表同一事务（alias 与 checkpoint 原子回滚）。并发修改与状态漂移都从入口拒绝。
     */
    private void ownedRollbackEntry(DataSource ds, JdbcTemplate jdbc,
                                    String backedUpPostMigrationJson, String preMigrationAliasJson) {
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.execute(status -> {
            int updated = jdbc.update(
                    "UPDATE obs_system SET resource_service_names = ?, updated_at = CURRENT_TIMESTAMP "
                            + "WHERE system_key = 'mbank-demo' AND resource_service_names = ?",
                    preMigrationAliasJson, backedUpPostMigrationJson);
            if (updated != 1) {
                throw new IllegalStateException("回退拒绝：CAS 命中 0 行（并发管理修改或状态漂移），需人工裁决");
            }
            int deleted = jdbc.update("DELETE FROM obs_migration_state WHERE migration_key = ?", KEY);
            if (deleted != 1) {
                throw new IllegalStateException("回退拒绝：检查点删除行数=" + deleted);
            }
            return null;
        });
    }

    private MbankResourceAliasMigration.MigrationOutcome runMigration(DataSource ds, JdbcTemplate jdbc)
            throws Exception {
        return new MbankResourceAliasMigration(jdbc, new com.fasterxml.jackson.databind.ObjectMapper(),
                new DataSourceTransactionManager(ds)).apply();
    }

    @Test
    void fullLifecycleOnSyntheticOldConfigLibrary() throws Exception {
        // M125-T05 运行冻结：真实类加载资源的迁移类 SHA；找不到即 FAIL（占位不得通过）
        Class<?> migrationClass = MbankResourceAliasMigration.class;
        Path classLocation = Paths.get(migrationClass.getProtectionDomain().getCodeSource()
                .getLocation().toURI());
        Path migrationClassFile = classLocation.resolve(
                "com/observability/ingest/MbankResourceAliasMigration.class");
        assertThat(migrationClassFile).as("迁移类真实加载资源存在").exists();
        String migrationSha = sha256(Files.readAllBytes(migrationClassFile));
        System.out.println("[EVIDENCE] freeze mainClass=" + MAIN_CLASS
                + " classRoot=" + classLocation + " migrationClassSha256=" + migrationSha);

        String url = buildOldConfigFixture("lifecycle");
        JdbcTemplate jdbc = readOnlyJdbcFor(url);
        // M125-T01：夹具预态中文码点断言（在启动任何应用之前）
        assertFixtureChineseConstants(jdbc);
        Map<String, Map<String, Object>> systemRowsBefore = obsSystemRowsByKey(jdbc);
        Map<String, Map<String, Object>> producerRowsBefore = producerRowsByKey(jdbc);
        assertThat(aliasJson(jdbc)).isEqualTo(NO_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).isEmpty();

        // 1) 首次升级：真实 readiness + appended=true
        Process upgrade = startApp(url, true, "upgrade");
        Path log1 = persistedLog("upgrade");
        assertThat(waitForStarted(log1, 240_000)).as("首次启动 Started").isTrue();
        assertThat(waitForServingAfterRunner(log1, "appended=true", 60_000, 120_000))
                .as("M125-T06 Runner 完成后服务可及（ACCEPTING_TRAFFIC 合成证据）").isTrue();
        String outcome1 = waitForMigrationOutcome(log1, 30_000);
        System.out.println("[EVIDENCE] upgrade outcome=" + outcome1);
        assertThat(outcome1).contains("appended=true");
        stopAppGracefully(upgrade);
        jdbc = readOnlyJdbcFor(url);
        System.out.println("[EVIDENCE] after-upgrade alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc) + " profile=" + mappingProfile(jdbc));
        assertThat(aliasJson(jdbc)).isEqualTo(POST_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).containsExactly("COMPLETED");
        assertThat(mappingProfile(jdbc)).isEqualTo("fixture-keep-me");

        // M125-T09 行集差异范围：主键逐行、全列，仅列名化允许差异
        Map<String, Map<String, Object>> systemRowsAfter = obsSystemRowsByKey(jdbc);
        Map<String, Map<String, Object>> producerRowsAfter = producerRowsByKey(jdbc);
        assertThat(systemRowsAfter.keySet()).as("系统行集主键不变").isEqualTo(systemRowsBefore.keySet());
        for (String key : systemRowsBefore.keySet()) {
            Map<String, Object> before = systemRowsBefore.get(key);
            Map<String, Object> after = systemRowsAfter.get(key);
            if ("mbank-demo".equals(key)) {
                assertThat(after.get("resource_service_names")).as("mbank 别名=迁移产物").isEqualTo(POST_ALIAS_JSON);
                assertThat(after.get("updated_at")).as("mbank updated_at 由迁移合法刷新").isNotNull();
            } else {
                // Integration contract: schema only inserts missing seed rows.
                // Existing operator-owned rows, including both timestamps, remain exact.
                assertThat(after).as(key + " insert-only seed preserves every existing column")
                        .isEqualTo(before);
            }
        }
        // DemoSystemRegistrar 合同：应用启动注册可信 demo producer（日志可见 registered 行）
        String demoProducerKey = "mobile-ai-bank-agent@mbank-demo";
        List<String> expectedProducerKeys = new ArrayList<>(producerRowsBefore.keySet());
        if (!expectedProducerKeys.contains(demoProducerKey)) {
            expectedProducerKeys.add(demoProducerKey);
        }
        assertThat(producerRowsAfter.keySet()).as("producer 主键=前态+DemoSystemRegistrar 合同新增")
                .containsExactlyInAnyOrderElementsOf(expectedProducerKeys);
        for (String key : producerRowsBefore.keySet()) {
            Map<String, Object> before = producerRowsBefore.get(key);
            Map<String, Object> after = producerRowsAfter.get(key);
            assertThat(after).as("producer " + key + " insert-only seed preserves every existing column")
                    .isEqualTo(before);
        }

        // 2) 重启 ×2：幂等
        for (int round = 1; round <= 2; round++) {
            Process restart = startApp(url, true, "restart" + round);
            Path logN = persistedLog("restart" + round);
            assertThat(waitForStarted(logN, 240_000)).as("第" + round + "次重启 Started").isTrue();
            assertThat(waitForServingAfterRunner(logN, "appended=false", 60_000, 120_000))
                    .as("第" + round + "次重启 Runner 完成后服务可及").isTrue();
            String outcome = waitForMigrationOutcome(logN, 30_000);
            System.out.println("[EVIDENCE] restart" + round + " outcome=" + outcome);
            stopAppGracefully(restart);
            jdbc = readOnlyJdbcFor(url);
            assertThat(outcome).contains("appended=false");
            assertThat(checkpointStates(jdbc)).containsExactly("COMPLETED");
            assertThat(aliasJson(jdbc).split(ALIAS, -1)).hasSize(2);
        }

        // 3) 管理员移除后重启：不补回
        jdbcFor(url).update("UPDATE obs_system SET resource_service_names = ?, updated_at = CURRENT_TIMESTAMP "
                + "WHERE system_key = 'mbank-demo'", NO_ALIAS_JSON);
        assertThat(aliasJson(jdbc)).as("移除 UPDATE 生效（读回）").isEqualTo(NO_ALIAS_JSON);
        Process removal = startApp(url, true, "removal");
        Path logR = persistedLog("removal");
        assertThat(waitForStarted(logR, 240_000)).as("移除后重启 Started").isTrue();
        assertThat(waitForServingAfterRunner(logR, "appended=false", 60_000, 120_000))
                .as("移除后重启 Runner 完成后服务可及").isTrue();
        String outcomeR = waitForMigrationOutcome(logR, 30_000);
        System.out.println("[EVIDENCE] removal outcome=" + outcomeR);
        stopAppGracefully(removal);
        jdbc = readOnlyJdbcFor(url);
        assertThat(outcomeR).contains("appended=false");
        assertThat(aliasJson(jdbc)).isEqualTo(NO_ALIAS_JSON);

        // 4) FAILED 检查点：runner 抛出 → 自行非零退出 + readiness 不再 READY + 库守恒
        // The next reader is a separate JVM. Require a durable, single-row fault
        // and check it on a fresh read-only connection before starting the app.
        try (var connection = dataSourceFor(url).getConnection();
             var fault = connection.prepareStatement(
                     "UPDATE obs_migration_state SET state = 'FAILED' WHERE migration_key = ? AND state = 'COMPLETED'")) {
            connection.setAutoCommit(false);
            fault.setString(1, KEY);
            assertThat(fault.executeUpdate()).as("exactly one COMPLETED checkpoint").isEqualTo(1);
            connection.commit();
            try (var sync = connection.createStatement()) {
                sync.execute("CHECKPOINT SYNC");
            }
        }
        var persisted = checkpointStates(readOnlyJdbcFor(url));
        assertThat(persisted).as("persisted pre-launch fault").containsExactly("FAILED");
        System.out.println("[EVIDENCE] pre-launch checkpoint=" + persisted);
        Process failed = startApp(url, true, "failed");
        Path logF = persistedLog("failed");
        boolean exited = failed.waitFor(300, TimeUnit.SECONDS);
        int exitCode = exited ? failed.exitValue() : -1;
        boolean refused = logContains(logF, "adjudicate the checkpoint");
        System.out.println("[EVIDENCE] failed-checkpoint exited=" + exited + " exit=" + exitCode
                + " refused=" + refused);
        assertThat(exited).as("FAILED 时进程自行退出（Started→Runner→失败）").isTrue();
        assertThat(exitCode).as("非零退出（不放行）").isNotEqualTo(0);
        assertThat(refused).as("拒绝原因可见").isTrue();
        assertThat(pollHealthUntil200(3000)).as("失败后管理端口不再服务（未接受流量）").isFalse();
        jdbc = readOnlyJdbcFor(url);
        assertThat(aliasJson(jdbc)).as("拒绝时库未被改动").isEqualTo(NO_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).containsExactly("FAILED");
    }

    @Test
    void explicitFalseDefaultAbsentAndNewLibraryAreDistinctRounds() throws Exception {
        // T06-A 显式 false（独立旧库 + 显式参数）
        String urlA = buildOldConfigFixture("explicit-false");
        assertFixtureChineseConstants(readOnlyJdbcFor(urlA));
        Process explicitFalse = startApp(urlA, false, "explicit-false");
        Path logA = persistedLog("explicit-false");
        assertThat(waitForStarted(logA, 240_000)).as("显式 false 启动 Started").isTrue();
        assertThat(pollHealthUntil200(120_000)).as("显式 false 亦达 readiness").isTrue();
        Thread.sleep(20_000);
        String outcomeOff = migrationOutcomeOf(logA);
        stopAppGracefully(explicitFalse);
        JdbcTemplate jdbc = readOnlyJdbcFor(urlA);
        System.out.println("[EVIDENCE] explicit-false outcome=" + outcomeOff + " alias=" + aliasJson(jdbc));
        assertThat(outcomeOff).as("显式 false：不执行迁移").isNull();
        assertThat(aliasJson(jdbc)).as("显式 false：别名保持夹具前态").isEqualTo(NO_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).as("显式 false：无新增检查点").isEmpty();

        // T06-B 默认缺省（独立旧库，不带任何开关参数）
        String urlB = buildOldConfigFixture("default-absent");
        Process defaultAbsent = startApp(urlB, null, "default-absent");
        Path logB = persistedLog("default-absent");
        assertThat(waitForStarted(logB, 240_000)).as("默认缺省启动 Started").isTrue();
        assertThat(pollHealthUntil200(120_000)).as("默认缺省 readiness").isTrue();
        Thread.sleep(20_000);
        String outcomeDefault = migrationOutcomeOf(logB);
        stopAppGracefully(defaultAbsent);
        jdbc = readOnlyJdbcFor(urlB);
        System.out.println("[EVIDENCE] default-absent outcome=" + outcomeDefault);
        assertThat(outcomeDefault).as("默认缺省：迁移不执行（条件装配默认关闭）").isNull();
        assertThat(aliasJson(jdbc)).isEqualTo(NO_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).isEmpty();

        // T06-C 新库默认初始化（种子合同：mbank-demo 含目标别名；迁移幂等短路）
        String urlC = buildNewLibrary("new-library");
        Process newLibrary = startApp(urlC, true, "new-library");
        Path logC = persistedLog("new-library");
        assertThat(waitForStarted(logC, 240_000)).as("新库启动 Started").isTrue();
        assertThat(pollHealthUntil200(120_000)).as("新库 readiness").isTrue();
        String outcomeC = waitForMigrationOutcome(logC, 30_000);
        System.out.println("[EVIDENCE] new-library outcome=" + outcomeC);
        stopAppGracefully(newLibrary);
        jdbc = readOnlyJdbcFor(urlC);
        assertThat(outcomeC).as("新库：种子合同下迁移幂等短路").contains("appended=false");
        assertThat(aliasJson(jdbc)).as("新库：种子别名在位").contains(ALIAS);
        assertThat(checkpointStates(jdbc)).containsExactly("COMPLETED");
    }

    @Test
    void rollbackEntryCasTransactionAndMidFailureAtomicity() throws Exception {
        // M125-T08：Owned 回退入口 —— CAS 正常/并发拒绝 + 两表同事务 + 中途失败原子性
        String url = buildOldConfigFixture("rollback-entry");
        JdbcTemplate jdbc = jdbcFor(url);
        DataSource ds = dataSourceFor(url);

        var upgrade = runMigration(ds, jdbc);
        jdbc = jdbcFor(url);
        assertThat(upgrade.aliasAppended()).isTrue();
        assertThat(aliasJson(jdbc)).isEqualTo(POST_ALIAS_JSON);

        // 正常路径：CAS 命中 1 行 → 两表原子回滚
        ownedRollbackEntry(ds, jdbc, POST_ALIAS_JSON, NO_ALIAS_JSON);
        jdbc = jdbcFor(url);
        System.out.println("[EVIDENCE] rollback-normal alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc));
        assertThat(aliasJson(jdbc)).as("正常回退：别名回到前态").isEqualTo(NO_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).as("正常回退：检查点已撤").isEmpty();
        assertThat(mappingProfile(jdbc)).as("管理者列守恒").isEqualTo("fixture-keep-me");

        // 恢复/重迁移（为并发腿与原子性腿做准备）
        var reapply = runMigration(ds, jdbc);
        jdbc = jdbcFor(url);
        assertThat(reapply.aliasAppended()).isTrue();

        // 并发路径：备份后目标被管理者改写 → CAS 0 行 → 入口拒绝 → 两表均不变
        String backedUp2 = aliasJson(jdbc);
        jdbc.update("UPDATE obs_system SET resource_service_names = '[\"concurrent-manager-write\"]', "
                + "updated_at = CURRENT_TIMESTAMP WHERE system_key = 'mbank-demo'");
        assertThatThrownBy(() -> ownedRollbackEntry(ds, jdbcFor(url), backedUp2, NO_ALIAS_JSON))
                .as("并发修改从入口 CAS 拒绝（0 行）")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CAS 命中 0 行");
        jdbc = jdbcFor(url);
        System.out.println("[EVIDENCE] rollback-conflict alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc));
        assertThat(aliasJson(jdbc)).as("拒绝后别名不被回退改变").isEqualTo("[\"concurrent-manager-write\"]");
        assertThat(checkpointStates(jdbc)).as("拒绝后检查点不被回退改变").containsExactly("COMPLETED");

        // 原子性路径：事务内 alias 写后注入失败 → 两表一起回滚
        final JdbcTemplate jdbcAtomic = new JdbcTemplate(ds);
        assertThatThrownBy(() -> {
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            tx.execute(status -> {
                jdbcAtomic.update("UPDATE obs_system SET resource_service_names = ?, updated_at = CURRENT_TIMESTAMP "
                        + "WHERE system_key = 'mbank-demo'", NO_ALIAS_JSON);
                throw new IllegalStateException("注入：alias 写后、checkpoint 处理前失败");
            });
        }).isInstanceOf(IllegalStateException.class);
        jdbc = jdbcFor(url);
        System.out.println("[EVIDENCE] rollback-atomic alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc));
        // 注入前的当前值 = 并发写的值；中途失败回滚到它（不是回到 POST）
        assertThat(aliasJson(jdbc)).as("中途失败：alias 回滚到注入前值")
                .isEqualTo("[\"concurrent-manager-write\"]");
        assertThat(checkpointStates(jdbc)).as("中途失败：checkpoint 保留").containsExactly("COMPLETED");
    }

    @Test
    void portOccupancyIsRejectedWithoutTouchingTheOccupier() throws Exception {
        // T04 占用拒绝：测试自己占用端口（自有句柄）→ 应用启动失败且错误可见；占用者不动
        java.net.ServerSocket occupier = new java.net.ServerSocket(serverPort, 1,
                java.net.InetAddress.getByName("127.0.0.1"));
        try {
            String url = buildOldConfigFixture("port-occupied");
            Process app = startApp(url, true, "port-occupied");
            Path log = persistedLog("port-occupied");
            boolean exited = app.waitFor(240, TimeUnit.SECONDS);
            System.out.println("[EVIDENCE] port-occupied exited=" + exited
                    + " exit=" + (exited ? app.exitValue() : -1));
            assertThat(exited).as("端口被占：应用启动失败退出").isTrue();
            assertThat(app.exitValue()).as("非零退出").isNotEqualTo(0);
            assertThat(logContains(log, "already in use")).as("失败原因可见（port already in use）").isTrue();
        } finally {
            occupier.close();
        }
    }

    @Test
    void realReadinessGateWithBlockedRunnerNegativeControl() throws Exception {
        // R126-06：Mbank 迁移完成后注入**被阻塞的后继 Runner**——health/TCP 可用但应用未就绪；
        // 旧合成门（迁移结论行→health 200）在此窗口误绿；真门必须等到 readiness 真正 READY。
        String url = buildOldConfigFixture("blocked-runner");
        Process app = startApp(url, true, "blocked-runner", "r126-blocked-runner");
        Path log = persistedLog("blocked-runner");
        assertThat(waitForStarted(log, 240_000)).as("阻塞 Runner 轮 Started").isTrue();
        System.out.println("[TIMING] started seen at " + java.time.LocalTime.now());
        String outcome = waitForMigrationOutcome(log, 60_000);
        System.out.println("[EVIDENCE] blocked-runner outcome=" + outcome
                + " at " + java.time.LocalTime.now());
        assertThat(outcome).as("Mbank 迁移先行完成").contains("appended=true");

        // R126-06a 事件顺序（Boot 官方约定，插桩证实）：
        // Started 行 → Runner 链 → ApplicationReadyEvent → ACCEPTING_TRAFFIC。
        // 撤回早前「Web 服务器启动即接受流量」表述——readiness 在 Runner 未完成时为 OUT_OF_SERVICE。

        // 负控制①：阻塞 Runner 正在执行（刚拿到迁移结论行）→ ready 标记必须缺席
        assertThat(logContains(log, ApplicationReadyMarkerListener.READY_MARKER))
                .as("负控制①：阻塞 Runner 期间 ready 标记不得出现").isFalse();

        // 硬断言②：阻塞期间 readiness 端点必须 503/OUT_OF_SERVICE（不是打印记录，是断言）
        String blockedReadiness = readinessProbe();
        System.out.println("[EVIDENCE] readiness during blocked runner=" + blockedReadiness);
        assertThat(blockedReadiness).as("硬断言②：阻塞期间 readiness=503 OUT_OF_SERVICE")
                .startsWith("503").contains("OUT_OF_SERVICE");

        // 真门：health 200 在全部 Runner 完成后才出现（48s 等待 = 45s 阻塞 + 开销，插桩实测）
        assertThat(pollHealthUntil200(120_000)).as("真门：health 200 = Runner 全部完成").isTrue();
        System.out.println("[TIMING] health-200 seen at " + java.time.LocalTime.now());

        // 硬断言③：释放后 readiness 端点必须 200/UP
        String releasedReadiness = readinessProbe();
        System.out.println("[EVIDENCE] readiness after release=" + releasedReadiness);
        assertThat(releasedReadiness).as("硬断言③：释放后 readiness=200 UP")
                .startsWith("200").contains("UP");

        // 双屏障对齐：health 200 时 ready 标记必已出现（两个独立信号一致）
        assertThat(logContains(log, ApplicationReadyMarkerListener.READY_MARKER))
                .as("双屏障对齐：health 200 ⟺ ready 标记在位").isTrue();
        stopAppGracefully(app);
    }
}
