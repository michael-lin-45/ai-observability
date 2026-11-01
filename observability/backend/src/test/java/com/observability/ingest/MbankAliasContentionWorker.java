package com.observability.ingest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * R125-T03/T04 的独立 JDBC 工作进程（跨 JVM 争用）。
 *
 * <p>协议（R125-04 修正）：连接 → 读前态（必须相同）→ 写 READY 旗标文件 → 等 GO 旗标 →
 * 进入写路径 apply() → 打印 OUTCOME → 退出码 0/1。父进程收齐两份 READY 才放 GO；
 * 未 READY/超时/未知异常一律失败，顺序运行不得冒充争用。
 *
 * <p>modes：normal | badurl（连接失败）| crash（READY 前退出）| hang（永不 READY）
 * | fakesuccess（伪造成功 OUTCOME 后异常退出——落库未动，验收必须以持久化状态为准）。
 */
public final class MbankAliasContentionWorker {

    public static void main(String[] args) {
        String url = args[0];
        String workerId = args[1];
        String mode = args[2];
        Path dir = Paths.get(args[3]);
        try {
            if ("badurl".equals(mode)) {
                url = url + ";WRONG_PARAM=1";
            }
            SimpleDriverDataSource dataSource = new SimpleDriverDataSource(
                    (java.sql.Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                    url, "sa", "");
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);

            if ("crash".equals(mode)) {
                System.out.println("CRASH:" + workerId);
                System.out.flush();
                System.exit(3);
            }
            if ("hang".equals(mode)) {
                System.out.println("HANG:" + workerId);
                System.out.flush();
                Thread.sleep(Duration.ofMinutes(10).toMillis());
                System.exit(2);
            }

            // 读前态并打印（父进程核对两份一致）
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT resource_service_names FROM obs_system WHERE system_key = 'mbank-demo'");
            String preState = String.valueOf(row.values().iterator().next());
            System.out.println("PRE:" + workerId + ":" + preState);

            // READY 旗标
            Files.writeString(dir.resolve("ready-" + workerId + ".flag"),
                    String.valueOf(System.currentTimeMillis()));
            System.out.println("READY:" + workerId);

            // 等 GO（最长 180s）
            Path goFlag = dir.resolve("go.flag");
            long deadline = System.currentTimeMillis() + 180_000;
            boolean go = false;
            while (System.currentTimeMillis() < deadline) {
                if (Files.exists(goFlag)) {
                    go = true;
                    break;
                }
                Thread.sleep(50);
            }
            if (!go) {
                System.out.println("OUTCOME:TIMEOUT|" + workerId + "|no go flag");
                System.out.flush();
                System.exit(2);
            }
            System.out.println("GO-RECEIVED:" + workerId);

            // fakesuccess：伪造一条成功 OUTCOME（格式与真成功完全一致），但**不进入写路径**，
            // 且以非零码退出——验收必须发现「OUTCOME 声称成功 × 退出码异常 × 落库未动」三者矛盾。
            if ("fakesuccess".equals(mode)) {
                System.out.println("OUTCOME:mbank-resource-alias-v1|COMPLETED|true|true");
                System.out.flush();
                System.exit(5);
            }

            // 进入写路径（与 ApplicationRunner 相同的 apply() 入口）
            MbankResourceAliasMigration.MigrationOutcome outcome = new MbankResourceAliasMigration(
                    jdbc, new ObjectMapper(), new DataSourceTransactionManager(dataSource)).apply();
            System.out.println("OUTCOME:" + outcome.migrationKey() + "|" + outcome.state() + "|"
                    + outcome.aliasAppended() + "|" + outcome.aliasPresent());
            System.out.flush();
            System.exit(0);
        } catch (Exception failure) {
            System.out.println("OUTCOME:FAILED|" + workerId + "|" + failure.getClass().getSimpleName()
                    + "|" + String.valueOf(failure.getMessage()).replace('\n', ' '));
            System.out.flush();
            System.exit(1);
        }
    }

    private MbankAliasContentionWorker() {
    }
}
