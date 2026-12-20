package com.observability.config;

import com.observability.repository.AlertRuleRepository;
import com.observability.repository.BusinessEventRepository;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SchemaAttributeUpgradeTest {
    @Test void staleLogIdentityIsRepairedWithoutRewindingOrChangingHistory() {
        Fixture f = fixture();
        f.initializer.initializeSchema();
        String insert = "INSERT INTO logs(system_key,\"level\",message,\"timestamp\") "
                + "VALUES('support','INFO',?,CURRENT_TIMESTAMP)";
        f.jdbc.update(insert, "before");
        f.jdbc.execute("ALTER TABLE logs ALTER COLUMN id RESTART WITH 1");
        f.initializer.initializeSchema();
        f.jdbc.update(insert, "after");
        assertThat(f.jdbc.queryForList("SELECT message FROM logs ORDER BY id", String.class))
                .containsExactly("before", "after");
        f.jdbc.execute("ALTER TABLE logs ALTER COLUMN id RESTART WITH 104");
        f.initializer.initializeSchema();
        f.jdbc.update(insert, "later");
        assertThat(f.jdbc.queryForObject("SELECT MAX(id) FROM logs", Long.class)).isEqualTo(104L);
    }

    @Test void wideClobAndTextAreNotAlteredOrRebuiltOnStartup() {
        Fixture f = fixture();
        f.jdbc.execute("CREATE TABLE spans(id BIGINT AUTO_INCREMENT PRIMARY KEY,trace_id VARCHAR(64) NOT NULL,span_id VARCHAR(64) NOT NULL,parent_span_id VARCHAR(64),service_name VARCHAR(64),operation_name VARCHAR(256),kind VARCHAR(16),start_time TIMESTAMP NOT NULL,end_time TIMESTAMP,duration_ms BIGINT,status_code VARCHAR(16),attributes CLOB)");
        f.jdbc.execute("CREATE TABLE logs(id BIGINT AUTO_INCREMENT PRIMARY KEY,trace_id VARCHAR(64),span_id VARCHAR(64),\"level\" VARCHAR(16) NOT NULL,service_name VARCHAR(64),message TEXT NOT NULL,\"timestamp\" TIMESTAMP NOT NULL,attributes TEXT)");
        String original = "original-".repeat(1200);
        f.jdbc.update("INSERT INTO spans(trace_id,span_id,start_time,attributes) VALUES('legacy','legacy',CURRENT_TIMESTAMP,?)", original);
        f.initializer.initializeSchema();
        assertThat(f.attributesDdl).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM spans", String.class)).isEqualTo(original);
        assertThat(f.jdbc.queryForObject("SELECT data_type FROM information_schema.columns WHERE table_name='spans' AND column_name='attributes'", String.class))
                .isEqualTo("character large object");
    }

    @Test void freshSchemaCreatesWideColumnsWithoutAnAlter() {
        Fixture f = fixture();
        f.initializer.initializeSchema();
        assertThat(f.attributesDdl).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT character_maximum_length FROM information_schema.columns WHERE table_name='spans' AND column_name='attributes'", Long.class))
                .isGreaterThanOrEqualTo(1_000_000_000L);
    }

    @Test void legacyNarrowColumnsExpandOncePreservingDataAndAcceptingLongText() {
        Fixture f = fixture();
        f.initializer.initializeSchema();
        f.jdbc.execute("ALTER TABLE spans ALTER COLUMN attributes VARCHAR(4096)");
        f.jdbc.execute("ALTER TABLE logs ALTER COLUMN attributes VARCHAR(1024)");
        f.jdbc.update("INSERT INTO spans(system_key,trace_id,span_id,start_time,attributes) VALUES('upgrade-test','old','old',CURRENT_TIMESTAMP,'keep-original')");
        f.jdbc.update("INSERT INTO logs(system_key,\"level\",message,\"timestamp\",attributes) VALUES('upgrade-test','INFO','legacy-before',CURRENT_TIMESTAMP,'keep-original-log')");
        f.attributesDdl.clear();
        f.initializer.initializeSchema();
        assertThat(f.attributesDdl).hasSize(2);
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM spans", String.class)).isEqualTo("keep-original");
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM logs WHERE message='legacy-before'", String.class)).isEqualTo("keep-original-log");
        String longBody = "long-original-".repeat(1500);
        f.jdbc.update("UPDATE spans SET attributes=?", longBody);
        f.jdbc.update("INSERT INTO logs(system_key,\"level\",message,\"timestamp\",attributes) VALUES('upgrade-test','INFO','test',CURRENT_TIMESTAMP,?)", longBody);
        f.attributesDdl.clear();
        f.initializer.initializeSchema();
        assertThat(f.attributesDdl).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM spans", String.class)).isEqualTo(longBody);
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM logs WHERE message='test'", String.class)).isEqualTo(longBody);
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM logs WHERE message='legacy-before'", String.class)).isEqualTo("keep-original-log");
    }

    @Test void spanWideVarcharMovesToStreamingClobOnlyOnce() {
        Fixture f = fixture();
        f.initializer.initializeSchema();
        f.jdbc.execute("ALTER TABLE spans ALTER COLUMN attributes TEXT");
        f.jdbc.update("INSERT INTO spans(system_key,trace_id,span_id,start_time,attributes) VALUES('upgrade-test','wide','wide',CURRENT_TIMESTAMP,'wide-original')");
        f.attributesDdl.clear();
        f.initializer.initializeSchema();
        assertThat(f.attributesDdl).hasSize(1);
        assertThat(f.jdbc.queryForObject("SELECT data_type FROM information_schema.columns WHERE table_name='spans' AND column_name='attributes'", String.class))
                .isEqualTo("character large object");
        f.attributesDdl.clear();
        f.initializer.initializeSchema();
        assertThat(f.attributesDdl).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT attributes FROM spans", String.class)).isEqualTo("wide-original");
    }

    private record Fixture(JdbcTemplate jdbc, SchemaInitializer initializer, List<String> attributesDdl) { }
    private Fixture fixture() {
        DataSource actual = new DriverManagerDataSource("jdbc:h2:mem:attribute-" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var ddl = new ArrayList<String>();
        DataSource tracking = new AbstractDataSource() {
            public Connection getConnection() throws SQLException { return track(actual.getConnection(), ddl); }
            public Connection getConnection(String user, String password) throws SQLException { return track(actual.getConnection(user, password), ddl); }
        };
        SchemaInitializer initializer = new SchemaInitializer();
        ReflectionTestUtils.setField(initializer, "dataSource", tracking);
        AlertRuleRepository alerts = mock(AlertRuleRepository.class);
        when(alerts.count()).thenReturn(1L);
        ReflectionTestUtils.setField(initializer, "alertRuleRepository", alerts);
        ReflectionTestUtils.setField(initializer, "businessEventRepository", mock(BusinessEventRepository.class));
        return new Fixture(new JdbcTemplate(actual), initializer, ddl);
    }
    private Connection track(Connection actual, List<String> ddl) {
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Connection.class}, (p,m,args) -> {
            try {
                Object result = m.invoke(actual,args);
                if (!m.getName().equals("createStatement")) return result;
                Statement statement = (Statement) result;
                return Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Statement.class}, (s,method,values) -> {
                    if (values != null && values.length > 0 && values[0] instanceof String sql
                            && sql.toLowerCase(java.util.Locale.ROOT).matches("(?s).*alter\\s+table\\s+(spans|logs)\\s+alter\\s+column\\s+attributes.*")) ddl.add(sql);
                    try { return method.invoke(statement,values); }
                    catch (java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
                });
            } catch (java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
        });
    }
}
