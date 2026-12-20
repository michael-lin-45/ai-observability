package com.observability.ingest;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Driver;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RV24-19 —— 旧配置 jar 级验收（真实 Spring 进程门，1024 复核 §2 / 下发提示词 Q5）：
 *
 * <ul>
 *   <li>**旧 jar 负控制**：20261023-055443 jar（无迁移代码）启动合成旧配置文件库 ⇒
 *       别名不得被追加、检查点不得产生——旧 jar 的 4/4 通过不能证明迁移发生，本腿证明其确实**不执行**；</li>
 *   <li>**fresh jar 首启**：目标 alias（{@code mobile-ai-demo}）恰好一次 + 检查点 COMPLETED（appended=true 的落库证据）；</li>
 *   <li>**fresh jar 二启**：幂等（appended=false ⇒ 别名仍一次、检查点仍一条），行集守恒。</li>
 * </ul>
 *
 * <p>范围合同：本类只签 jar 级启动腿；函数级/持久化子门由 {@link MbankResourceAliasRestartSequenceTest} 承担。
 * fresh jar 缺席（未 package）时对应方法 assumeTrue 跳过，不伪造 PASS。
 */
class MbankAliasOldConfigJarAcceptanceTest {

    private static final String KEY = MbankResourceAliasMigration.MIGRATION_KEY;
    private static final String ALIAS = MbankResourceAliasMigration.ALIAS_SERVICE_NAME;

    private static final Path OLD_JAR = Path.of(
            "../../tmp/test/maven-targets/observability-backend/target-20261023-055443/observability-backend-0.1.0-SNAPSHOT.jar")
            .toAbsolutePath().normalize();

    /**
     * 解析「当前构建」的 fresh jar。★ 构建目录被重定向到
     * tmp/test/maven-targets/observability-backend/target-&lt;时间戳&gt;/（每轮新目录），
     * 默认 target/ 下的同名 jar 可能是数月前的陈旧产物（本测试首跑就中了 8/26 的旧 jar）
     * ——必须按目录名（字典序=时间序）取最新。
     */
    private static Path newestFreshJar() throws Exception {
        Path redirect = Path.of("../../tmp/test/maven-targets/observability-backend")
                .toAbsolutePath().normalize();
        Path best = null;
        if (Files.isDirectory(redirect)) {
            try (var dirs = Files.list(redirect)) {
                best = dirs.filter(Files::isDirectory)
                        .sorted((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString()))
                        .map(d -> d.resolve("observability-backend-0.1.0-SNAPSHOT.jar"))
                        .filter(Files::exists)
                        .findFirst().orElse(null);
            }
        }
        Path defaultJar = Path.of("target/observability-backend-0.1.0-SNAPSHOT.jar").toAbsolutePath().normalize();
        if (Files.exists(defaultJar) && (best == null
                || Files.getLastModifiedTime(defaultJar).toMillis() > Files.getLastModifiedTime(best).toMillis())) {
            best = defaultJar;
        }
        // C126-09：制品显式绑定——jar 必须不早于当前源码最新修改，否则显式失败（不静默用陈旧制品）
        if (best != null) {
            long newestSource = 0;
            Path sourceRoot = Path.of("src/main/java").toAbsolutePath().normalize();
            if (Files.isDirectory(sourceRoot)) {
                try (var walk = Files.walk(sourceRoot)) {
                    newestSource = walk.filter(x -> x.toString().endsWith(".java"))
                            .mapToLong(x -> {
                                try {
                                    return Files.getLastModifiedTime(x).toMillis();
                                } catch (Exception e) {
                                    return 0L;
                                }
                            })
                            .max().orElse(0L);
                }
            }
            if (newestSource > 0 && Files.getLastModifiedTime(best).toMillis() < newestSource) {
                throw new IllegalStateException(
                        "C126-09: JAR artifact is stale (older than source) — run `mvnw -o package -DskipTests` "
                                + "then re-run this test so the artifact binds to the current version: " + best);
            }
        }
        return best;
    }

    @TempDir
    Path work;

    private JdbcTemplate jdbcFor(AliasOldConfigFixture fixture) throws Exception {
        SimpleDriverDataSource ds = new SimpleDriverDataSource(
                (Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                fixture.url(), "sa", "");
        return new JdbcTemplate(ds);
    }

    private String aliasJson(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
                "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'", String.class);
    }

    private List<String> checkpointStates(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT state FROM obs_migration_state WHERE migration_key = ?", String.class, KEY);
    }

    /** 启动一个 jar（合成旧配置库），等健康检查 UP（迁移在启动期执行），随后结束进程。返回启动是否就绪。 */
    private boolean bootJar(Path jar, AliasOldConfigFixture fixture, String tag, int port, boolean migrationEnabled) throws Exception {
        String javaBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java").toString();
        ProcessBuilder pb = new ProcessBuilder(javaBin, "-Dfile.encoding=UTF-8", "-jar", jar.toString(),
                "--observability.demo.seed-systems=true",
                "--server.port=" + port,
                "--management.server.port=" + (port + 2),
                "--spring.datasource.url=" + fixture.url(),
                "--spring.datasource.username=sa", "--spring.datasource.password=",
                "--obs.retention-days=0", "--obs.metric-query.source=sql",
                "--obs.prometheus.enabled=false", "--obs.backend.bind-address=127.0.0.1");
        if (migrationEnabled) {
            pb.command().add("--observability.migrations.mbank-resource-alias-1022.enabled=true");
        }
        // ★ bootstrap 凭据的属性键是环境变量名（OBS_BOOTSTRAP_ADMIN_*）——命令行小写点分形式
        //   在 environment.getProperty 精确查找下不匹配 ⇒ 必须走 env（gate 测试同款）。
        pb.environment().put("NO_PROXY", "*");
        pb.environment().put("OBS_BOOTSTRAP_ADMIN_USERNAME", "jar-accept-admin");
        pb.environment().put("OBS_BOOTSTRAP_ADMIN_PASSWORD", "JarAccept#2026z");
        // ★ boot 日志写到固定证据目录（@TempDir 会被 JUnit 清理，首跑诊断信息就是被它吃掉的）
        Path evidenceDir = Path.of("../../tmp/test/ai-insight-r3/w4/jar-boot").toAbsolutePath().normalize();
        Files.createDirectories(evidenceDir);
        Path out = evidenceDir.resolve("boot-" + tag + "-" + System.currentTimeMillis() + ".log");
        pb.redirectErrorStream(true).redirectOutput(out.toFile());
        Process proc = pb.start();
        System.out.println("[EVIDENCE] boot-cmd[" + tag + "]=" + pb.command());
        try {
            long deadline = System.currentTimeMillis() + 180_000;
            while (System.currentTimeMillis() < deadline) {
                if (!proc.isAlive()) {
                    return false;   // 进程提前退出（负控制腿允许“未迁移”，但就绪判定按 false 记录）
                }
                try {
                    var http = java.net.http.HttpClient.newHttpClient();
                    var req = java.net.http.HttpRequest.newBuilder()
                            .uri(java.net.URI.create("http://127.0.0.1:" + (port + 2) + "/actuator/health"))
                            .timeout(java.time.Duration.ofSeconds(2)).GET().build();
                    var resp = http.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
                    if (resp.statusCode() == 200 && resp.body().contains("UP")) {
                        return true;
                    }
                } catch (Exception probeFailure) {
                    // 未就绪，继续等
                }
                Thread.sleep(1000);
            }
            return false;
        } finally {
            // 就绪后立刻结束进程（迁移已在启动期完成；落库断言由调用方在 DB 上做）
            if (proc.isAlive()) {
                proc.destroy();
                long deadline = System.currentTimeMillis() + 20_000;
                while (proc.isAlive() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(200);
                }
                if (proc.isAlive()) {
                    proc.destroyForcibly();
                }
                // R126-15a 收尾修复：H2 文件锁随进程死亡才释放——destroy 宽限不足时
                // 调用方随后的 JDBC 连接会 CannotGetJdbcConnection。等端口真正释放再返回。
                long portDeadline = System.currentTimeMillis() + 30_000;
                while (System.currentTimeMillis() < portDeadline) {
                    try (var probe = new java.net.Socket("127.0.0.1", port)) {
                        Thread.sleep(300); // 仍监听 = 进程未死透，继续等
                    } catch (java.io.IOException freed) {
                        break; // 端口已释放
                    }
                }
            }
        }
    }

    private void assertCheckpointRowSetsConserved(JdbcTemplate jdbc, Map<String, Object> guardBefore) {
        Map<String, Object> guardNow = jdbc.queryForMap(
                "SELECT * FROM obs_system WHERE system_key = 'mbank-demo'");
        assertThat(guardNow.get("display_name")).as("管理者列守恒 display_name").isEqualTo(guardBefore.get("display_name"));
        assertThat(guardNow.get("status")).as("管理者列守恒 status").isEqualTo(guardBefore.get("status"));
        assertThat(guardNow.get("producer")).as("producer 守恒").isEqualTo(guardBefore.get("producer"));
    }

    @Test
    void oldJarMustNotMigrateSyntheticOldConfig() throws Exception {
        Assumptions.assumeTrue(Files.exists(OLD_JAR), "old jar not present: " + OLD_JAR);
        Path workDir = Files.createTempDirectory("aic-oldjar-neg");
        AliasOldConfigFixture fixture = AliasOldConfigFixture.build(workDir, "oldcfg");
        JdbcTemplate jdbc = jdbcFor(fixture);
        fixture.assertPreState();
        Map<String, Object> guardBefore = jdbc.queryForMap("SELECT * FROM obs_system WHERE system_key = 'mbank-demo'");

        boolean ready = bootJar(OLD_JAR, fixture, "old", 19290, false);
        // 负控制真值在落库：无论旧 jar 就绪与否，都不得发生迁移
        System.out.println("[EVIDENCE] oldJar ready=" + ready
                + " alias=" + aliasJson(jdbc) + " checkpoints=" + checkpointStates(jdbc));
        assertThat(aliasJson(jdbc)).as("旧 jar 不得追加别名").isEqualTo(AliasOldConfigFixture.PRE_ALIAS_JSON);
        assertThat(checkpointStates(jdbc)).as("旧 jar 不得产生检查点").isEmpty();
        assertCheckpointRowSetsConserved(jdbc, guardBefore);
    }

    @Test
    void freshJarMigratesOnceThenSecondBootIsIdempotent() throws Exception {
        Path freshJar = newestFreshJar();
        Assumptions.assumeTrue(freshJar != null,
                "fresh jar not built yet — run `mvnw -o package -DskipTests` first");
        System.out.println("[EVIDENCE] freshJar=" + freshJar);
        Path workDir = Files.createTempDirectory("aic-freshjar");
        AliasOldConfigFixture fixture = AliasOldConfigFixture.build(workDir, "oldcfg");
        JdbcTemplate jdbc = jdbcFor(fixture);
        fixture.assertPreState();
        Map<String, Object> guardBefore = jdbc.queryForMap("SELECT * FROM obs_system WHERE system_key = 'mbank-demo'");

        // 1) 首次启动：目标 alias 恰好一次 + COMPLETED（appended=true 的落库证据）
        boolean firstReady = bootJar(freshJar, fixture, "fresh1", 19291, true);
        // 断言前先吐出应用自身的迁移结论行（诊断可读）
        try (var lines = Files.list(Path.of("../../tmp/test/ai-insight-r3/w4/jar-boot").toAbsolutePath().normalize())) {
            for (Path log : lines.filter(p -> p.getFileName().toString().startsWith("boot-fresh1")).toList()) {
                for (String line : new String(Files.readAllBytes(log), java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
                    String lower = line.toLowerCase();
                    if (lower.contains("migration") || lower.contains("Started Observability")) {
                        System.out.println("[APPLOG] " + line.substring(0, Math.min(line.length(), 220)));
                    }
                }
            }
        }
        System.out.println("[EVIDENCE] fresh1 ready=" + firstReady + " alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc));
        assertThat(firstReady).as("fresh jar 首启必须就绪").isTrue();
        assertThat(aliasJson(jdbc).split(ALIAS, -1)).as("首启后别名恰好一次").hasSize(2);
        assertThat(checkpointStates(jdbc)).as("检查点恰一条 COMPLETED").containsExactly("COMPLETED");
        assertCheckpointRowSetsConserved(jdbc, guardBefore);

        // 2) 第二次启动：幂等——appended=false ⇒ 落库不变
        boolean secondReady = bootJar(freshJar, fixture, "fresh2", 19292, true);
        System.out.println("[EVIDENCE] fresh2 ready=" + secondReady + " alias=" + aliasJson(jdbc)
                + " checkpoints=" + checkpointStates(jdbc));
        assertThat(secondReady).as("fresh jar 二启必须就绪").isTrue();
        assertThat(aliasJson(jdbc).split(ALIAS, -1)).as("二启不得再追加").hasSize(2);
        assertThat(checkpointStates(jdbc)).as("检查点仍恰一条 COMPLETED").containsExactly("COMPLETED");
        assertCheckpointRowSetsConserved(jdbc, guardBefore);

        // schema.sql 基线完整性（夹具可复跑）：不额外断言，防夹具漂移只由 fixture.assertPreState 承担
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));
    }
}
