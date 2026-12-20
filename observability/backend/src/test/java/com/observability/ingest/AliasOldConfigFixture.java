package com.observability.ingest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Driver;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * 82§7 小型合成旧配置文件库（W4/T01/T06/T07/T09 的默认夹具）。
 *
 * <p>构造：空文件库 → schema.sql（默认种子，mbank-demo 含 mobile-ai-demo）→ 正常关库 →
 * 仅在夹具准备阶段：去掉目标 alias、改成自定义别名顺序、加自定义字段哨兵、
 * 其它系统与 producer 哨兵。不冒充历史备份，migration checkpoint 由迁移自己产生。
 *
 * <p>确定性：同名重建内容一致；默认全量不读取 data/observability.mv.db，
 * 干净检出也能复跑。
 */
final class AliasOldConfigFixture {

    /** 迁移前 mbank-demo 的别名数组（自定义顺序，不含目标 alias）。 */
    static final String PRE_ALIAS_JSON =
            "[\"fixture-custom-first\",\"mobile-ai-bank-agent\",\"mobile-bank-demo\"]";

    /** 迁移后应得到的数组：原顺序保持，目标 alias 追加在尾部。 */
    static final String POST_ALIAS_JSON =
            "[\"fixture-custom-first\",\"mobile-ai-bank-agent\",\"mobile-bank-demo\",\""
                    + MbankResourceAliasMigration.ALIAS_SERVICE_NAME + "\"]";

    private final String url;
    private final Path dbFile;

    private AliasOldConfigFixture(String url, Path dbFile) {
        this.url = url;
        this.dbFile = dbFile;
    }

    String url() {
        return url;
    }

    Path dbFile() {
        return dbFile;
    }

    /** 在 dir 下以 name 建一份新的合成旧配置库；重复调用内容一致。 */
    static AliasOldConfigFixture build(Path dir, String name) throws Exception {
        Files.createDirectories(dir);
        Path dbFile = dir.resolve(name + ".mv.db");
        if (Files.exists(dbFile)) {
            Files.delete(dbFile);
        }
        String url = "jdbc:h2:file:" + dir.resolve(name).toAbsolutePath().toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";

        SimpleDriverDataSource dataSource = new SimpleDriverDataSource(
                (Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                url, "sa", "");
        // 1) 默认种子建库（mbank-demo 含 mobile-ai-demo；另有 jiuwenclaw / credit-mall-lc）
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(dataSource);

        // 2) 夹具准备（仅此未发布 fixture；源库不参与）
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("UPDATE obs_system SET resource_service_names = ?, updated_at = CURRENT_TIMESTAMP "
                + "WHERE system_key = 'mbank-demo'", PRE_ALIAS_JSON);
        // 自定义字段哨兵：mapping_profile 改成夹具值，验证迁移不改管理者拥有的列
        jdbc.update("UPDATE obs_system SET mapping_profile = 'fixture-keep-me' "
                + "WHERE system_key = 'mbank-demo'");
        // 其它系统 + producer 哨兵
        jdbc.update("MERGE INTO obs_system (system_key, display_name, status, mapping_profile, "
                + "resource_service_names, deployment_environment, created_at, updated_at) "
                + "KEY (system_key) VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                "fixture-other", "夹具哨兵系统", "ACTIVE", "fixture-v1",
                "[\"fixture-other-agent\"]", "fixture");
        jdbc.update("MERGE INTO obs_system_producer (producer, system_key, created_at) "
                + "KEY (producer) VALUES (?, ?, CURRENT_TIMESTAMP)",
                "fixture-sentinel-producer", "mbank-demo");
        // 3) 确保没有目标迁移检查点（新库本无；防御性清除仅限此 fixture）
        jdbc.update("DELETE FROM obs_migration_state WHERE migration_key = ?",
                MbankResourceAliasMigration.MIGRATION_KEY);

        // 让每条连接用完即还；SimpleDriverDataSource 不池化，语句结束即关
        return new AliasOldConfigFixture(url, dbFile);
    }

    JdbcTemplate open() throws Exception {
        SimpleDriverDataSource dataSource = new SimpleDriverDataSource(
                (Driver) Class.forName("org.h2.Driver").getDeclaredConstructor().newInstance(),
                url, "sa", "");
        return new JdbcTemplate(dataSource);
    }

    /** 夹具自检：迁移前状态必须与合同一致。 */
    void assertPreState() throws Exception {
        JdbcTemplate jdbc = open();
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT resource_service_names, mapping_profile FROM obs_system WHERE system_key = 'mbank-demo'");
        if (!PRE_ALIAS_JSON.equals(String.valueOf(row.get("RESOURCE_SERVICE_NAMES")))
                && !PRE_ALIAS_JSON.equals(String.valueOf(row.get("resource_service_names")))) {
            throw new AssertionError("fixture pre-state mismatch: " + row);
        }
        List<Map<String, Object>> checkpoints = jdbc.queryForList(
                "SELECT state FROM obs_migration_state WHERE migration_key = ?",
                MbankResourceAliasMigration.MIGRATION_KEY);
        if (!checkpoints.isEmpty()) {
            throw new AssertionError("fixture must not contain the alias checkpoint: " + checkpoints);
        }
    }
}
