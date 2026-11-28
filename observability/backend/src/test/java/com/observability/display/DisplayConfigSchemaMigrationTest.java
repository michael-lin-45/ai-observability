package com.observability.display;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

class DisplayConfigSchemaMigrationTest {

    @Test
    void startupSchemaUpgradesAnExistingTableIdempotentlyWithoutChangingPayload() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:display_schema;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "")) {
            connection.createStatement().execute("create table display_config (id bigint primary key, payload_json clob not null, config_version int not null, updated_at timestamp not null)");
            connection.createStatement().execute("insert into display_config values (1, 'original payload', 7, current_timestamp)");
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            try (var result = connection.createStatement().executeQuery("select payload_json, config_version, legacy_payload_json from display_config where id=1")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("original payload");
                assertThat(result.getInt(2)).isEqualTo(7);
                assertThat(result.getString(3)).isNull();
            }
        }
    }
}
