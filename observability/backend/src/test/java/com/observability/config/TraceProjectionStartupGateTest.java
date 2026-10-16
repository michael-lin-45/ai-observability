package com.observability.config;

import com.observability.repository.AlertRuleRepository;
import com.observability.repository.BusinessEventRepository;
import java.lang.reflect.*;
import java.sql.*;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TraceProjectionStartupGateTest {
    @Test void failedIndexMigrationCannotCompleteStartup() {
        DataSource real = source();
        DataSource blocked = new AbstractDataSource() {
            public Connection getConnection() throws SQLException {
                Connection connection=real.getConnection();
                return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Connection.class},(p,m,args)->{
                    try {
                        Object value=m.invoke(connection,args);
                        if(!m.getName().equals("createStatement"))return value;
                        return Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Statement.class},(s,method,values)->{
                            if(values!=null && values.length>0 && values[0] instanceof String sql
                                    && sql.contains("CREATE INDEX IF NOT EXISTS idx_spans_candidate_system_time_trace"))
                                throw new SQLException("injected index creation failure");
                            try{return method.invoke(value,values);}catch(InvocationTargetException ex){throw ex.getCause();}
                        });
                    }catch(InvocationTargetException ex){throw ex.getCause();}
                });
            }
            public Connection getConnection(String user,String password)throws SQLException{return getConnection();}
        };
        assertThatThrownBy(()->initializer(blocked).initializeSchema()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TRACE_CANDIDATE_INDEX_NOT_READY");
    }

    @Test void wrongNamedIndexColumnOrderCannotCompleteStartup() {
        DataSource source=source();
        SchemaInitializer init=initializer(source);
        init.initializeSchema();
        JdbcTemplate jdbc=new JdbcTemplate(source);
        jdbc.execute("DROP INDEX idx_spans_candidate_system_time_trace");
        jdbc.execute("CREATE INDEX idx_spans_candidate_system_time_trace ON spans(system_key,business_candidate_v1,start_time,trace_id)");
        assertThatThrownBy(init::initializeSchema).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TRACE_CANDIDATE_INDEX_NOT_READY");
    }

    @Test void explicitLegacyRollbackDoesNotRequireTheHintedIndex() {
        DataSource source=source();
        SchemaInitializer init=initializer(source);
        init.initializeSchema();
        JdbcTemplate jdbc=new JdbcTemplate(source);
        jdbc.execute("DROP INDEX idx_spans_candidate_system_time_trace");
        jdbc.execute("CREATE INDEX idx_spans_candidate_system_time_trace ON spans(system_key,business_candidate_v1,start_time,trace_id)");
        ReflectionTestUtils.setField(init,"traceCandidateProjectionEnabled",false);
        assertThatCode(init::initializeSchema).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("SELECT column_name FROM information_schema.index_columns WHERE index_name='idx_spans_candidate_system_time_trace' AND ordinal_position=1",String.class)).isEqualTo("system_key");
    }

    private DataSource source(){return new DriverManagerDataSource("jdbc:h2:mem:projection-gate-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");}
    private SchemaInitializer initializer(DataSource source){
        SchemaInitializer init=new SchemaInitializer();
        ReflectionTestUtils.setField(init,"dataSource",source);
        AlertRuleRepository alerts=mock(AlertRuleRepository.class);
        when(alerts.count()).thenReturn(1L);
        ReflectionTestUtils.setField(init,"alertRuleRepository",alerts);
        ReflectionTestUtils.setField(init,"businessEventRepository",mock(BusinessEventRepository.class));
        return init;
    }
}
