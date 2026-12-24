package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.ArrayList;
import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SecuritySchemaIntegrationTest {

    @Test
    void securitySchemaIsIdempotentAndSupportsTheFrozenPermissionCatalog() {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        try {
            ResourceDatabasePopulator schema = new ResourceDatabasePopulator(
                    new ClassPathResource("schema.sql"));
            schema.execute(database);
            schema.execute(database);

            JdbcTemplate jdbc = new JdbcTemplate(database);
            assertThat(tableCount(jdbc, "auth_user")).isEqualTo(1);
            assertThat(tableCount(jdbc, "auth_role")).isEqualTo(1);
            assertThat(tableCount(jdbc, "auth_permission")).isEqualTo(1);
            assertThat(tableCount(jdbc, "auth_user_role")).isEqualTo(1);
            assertThat(tableCount(jdbc, "auth_role_permission")).isEqualTo(1);
            assertThat(tableCount(jdbc, "security_audit_event")).isEqualTo(1);

            for (String code : PermissionCodes.ALL) {
                jdbc.update("INSERT INTO auth_permission "
                                + "(code, name, permission_group, description, display_order) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        code, code, "test", code, 0);
            }
            assertThat(jdbc.queryForObject("select count(*) from auth_permission", Integer.class))
                    .isEqualTo(PermissionCodes.ALL.size());
            List<String> userColumns = jdbc.query(
                    "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS "
                            + "WHERE LOWER(TABLE_NAME) = LOWER(?)",
                    (resultSet, rowNumber) -> resultSet.getString("COLUMN_NAME"),
                    "auth_user");
            assertThat(userColumns)
                    .contains("USERNAME", "PASSWORD_HASH", "MUST_CHANGE_PASSWORD", "AUTH_VERSION");
            assertThat(constraintCount(jdbc, "auth_user", "PRIMARY KEY")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_role", "PRIMARY KEY")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_permission", "PRIMARY KEY")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_user_role", "PRIMARY KEY")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_role_permission", "PRIMARY KEY")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "security_audit_event", "PRIMARY KEY")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_user", "UNIQUE", "uk_auth_user_username")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_role", "UNIQUE", "uk_auth_role_code")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_user_role", "FOREIGN KEY",
                    "fk_auth_user_role_user")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_user_role", "FOREIGN KEY",
                    "fk_auth_user_role_role")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_role_permission", "FOREIGN KEY",
                    "fk_auth_role_permission_role")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "auth_role_permission", "FOREIGN KEY",
                    "fk_auth_role_permission_permission")).isEqualTo(1);
            assertThat(constraintCount(jdbc, "security_audit_event", "FOREIGN KEY",
                    "fk_security_audit_actor")).isEqualTo(1);
            assertThat(indexCount(jdbc, "auth_user", "idx_auth_user_enabled")).isEqualTo(1);
            assertThat(indexCount(jdbc, "auth_user", "idx_auth_user_locked_until")).isEqualTo(1);
            assertThat(indexCount(jdbc, "auth_permission", "idx_auth_permission_group_order")).isEqualTo(1);
            assertThat(indexCount(jdbc, "auth_user_role", "idx_auth_user_role_role")).isEqualTo(1);
            assertThat(indexCount(jdbc, "auth_role_permission", "idx_auth_role_permission_permission")).isEqualTo(1);
            assertThat(indexCount(jdbc, "security_audit_event", "idx_security_audit_occurred_at")).isEqualTo(1);
            assertThat(indexCount(jdbc, "security_audit_event", "idx_security_audit_actor")).isEqualTo(1);
            assertThat(PermissionCodes.ORDERED).containsExactly(
                    PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ,
                    PermissionCodes.OBS_SESSION_READ, PermissionCodes.OBS_TRACE_READ,
                    PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_INSIGHT_READ,
                    PermissionCodes.OBS_INSIGHT_ACTION, PermissionCodes.OBS_ALERT_READ,
                    PermissionCodes.OBS_ALERT_WRITE, PermissionCodes.OBS_DISPLAY_CONFIG_READ,
                    PermissionCodes.OBS_DISPLAY_CONFIG_WRITE, PermissionCodes.OBS_METRIC_DICT_READ,
                    PermissionCodes.OBS_METRIC_DICT_WRITE, PermissionCodes.OBS_METRIC_DICT_PUBLISH,
                    PermissionCodes.OBS_SETTINGS_READ, PermissionCodes.OBS_SETTINGS_WRITE,
                    PermissionCodes.OBS_PROMPT_READ, PermissionCodes.OBS_PROMPT_WRITE,
                    PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE,
                    PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                    PermissionCodes.OBS_SECURITY_AUDIT_READ, PermissionCodes.OBS_ADMIN_DIAGNOSTICS,
                    PermissionCodes.OBS_TRACE_RAW_TEST_READ, PermissionCodes.OBS_TRACE_RAW_TEST_MANAGE,
                    PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH, PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN);
            assertThat(PermissionCodes.ALL).containsExactlyElementsOf(PermissionCodes.ORDERED);
            assertThat(PermissionCodes.isKnown(PermissionCodes.OBS_DASHBOARD_READ)).isTrue();
            assertThat(PermissionCodes.isKnown("OBS_NOT_IN_CATALOG")).isFalse();
        } finally {
            database.shutdown();
        }
    }

    @Test
    void rejectsExistingButIncompleteSecurityTablesBeforeBootstrap() {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE auth_user (id BIGINT PRIMARY KEY, username VARCHAR(64), "
                    + "display_name VARCHAR(128), password_hash VARCHAR(255), enabled BOOLEAN, "
                    + "must_change_password BOOLEAN, failed_attempts INT, locked_until TIMESTAMP, "
                    + "last_login_at TIMESTAMP, password_changed_at TIMESTAMP, auth_version BIGINT, "
                    + "created_at TIMESTAMP, updated_at TIMESTAMP, version BIGINT)");
            jdbc.execute("CREATE TABLE auth_role (id BIGINT PRIMARY KEY, code VARCHAR(64), name VARCHAR(128), "
                    + "description VARCHAR(512), system_role BOOLEAN, created_at TIMESTAMP, "
                    + "updated_at TIMESTAMP, version BIGINT)");
            jdbc.execute("CREATE TABLE auth_permission (code VARCHAR(64) PRIMARY KEY, name VARCHAR(128), "
                    + "permission_group VARCHAR(64), description VARCHAR(512), display_order INT)");
            jdbc.execute("CREATE TABLE auth_user_role (user_id BIGINT, role_id BIGINT, "
                    + "PRIMARY KEY(user_id, role_id))");
            jdbc.execute("CREATE TABLE auth_role_permission (role_id BIGINT, permission_code VARCHAR(64), "
                    + "PRIMARY KEY(role_id, permission_code))");
            jdbc.execute("CREATE TABLE security_audit_event (event_id VARCHAR(64) PRIMARY KEY, "
                    + "occurred_at TIMESTAMP, actor_user_id BIGINT, actor_username VARCHAR(64), "
                    + "action VARCHAR(64), target_type VARCHAR(64), target_id VARCHAR(128), "
                    + "outcome VARCHAR(32), request_id VARCHAR(128), client_ip VARCHAR(64), details_json CLOB)");

            AuthUserRepository users = mock(AuthUserRepository.class);
            AuthRoleRepository roles = mock(AuthRoleRepository.class);
            AuthPermissionRepository permissions = mock(AuthPermissionRepository.class);
            SecurityAuditEventRepository audits = mock(SecurityAuditEventRepository.class);
            Environment environment = mock(Environment.class);
            when(users.count()).thenReturn(0L);

            assertThatThrownBy(() -> new SecurityBootstrapInitializer(
                    users, roles, permissions, audits, environment, jdbc).initialize())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("security schema validation failed");
        } finally {
            database.shutdown();
        }
    }

    @Test
    void rejectsSecurityTablesWithCompleteNamesButInvalidColumnMetadataOrDeleteRulesBeforeSeeding() {
        List<SchemaMutation> mutations = List.of(
                new SchemaMutation("username nullable", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(64)", "VARCHAR(255) NOT NULL", "TRUE",
                        "CASCADE", "CASCADE", "SET NULL"),
                new SchemaMutation("username length", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(63) NOT NULL", "VARCHAR(255) NOT NULL", "TRUE",
                        "CASCADE", "CASCADE", "SET NULL"),
                new SchemaMutation("user id not identity", "BIGINT PRIMARY KEY",
                        "VARCHAR(64) NOT NULL", "VARCHAR(255) NOT NULL", "TRUE",
                        "CASCADE", "CASCADE", "SET NULL"),
                new SchemaMutation("password hash JDBC type", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(64) NOT NULL", "CHAR(255) NOT NULL", "TRUE",
                        "CASCADE", "CASCADE", "SET NULL"),
                new SchemaMutation("enabled default", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(64) NOT NULL", "VARCHAR(255) NOT NULL", "FALSE",
                        "CASCADE", "CASCADE", "SET NULL"),
                new SchemaMutation("user-role delete rule", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(64) NOT NULL", "VARCHAR(255) NOT NULL", "TRUE",
                        "NO ACTION", "CASCADE", "SET NULL"),
                new SchemaMutation("role-permission delete rule", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(64) NOT NULL", "VARCHAR(255) NOT NULL", "TRUE",
                        "CASCADE", "NO ACTION", "SET NULL"),
                new SchemaMutation("audit actor delete rule", "BIGINT AUTO_INCREMENT PRIMARY KEY",
                        "VARCHAR(64) NOT NULL", "VARCHAR(255) NOT NULL", "TRUE",
                        "CASCADE", "CASCADE", "CASCADE"));

        for (SchemaMutation mutation : mutations) {
            EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                    .generateUniqueName(true)
                    .setType(EmbeddedDatabaseType.H2)
                    .build();
            try {
                JdbcTemplate jdbc = new JdbcTemplate(database);
                createCompleteSecuritySchema(jdbc, mutation.userIdDefinition(),
                        mutation.usernameDefinition(), mutation.passwordHashDefinition(),
                        mutation.enabledDefault(), mutation.userRoleDeleteRule(),
                        mutation.rolePermissionDeleteRule(), mutation.auditDeleteRule());

                AuthUserRepository users = mock(AuthUserRepository.class);
                AuthRoleRepository roles = mock(AuthRoleRepository.class);
                AuthPermissionRepository permissions = mock(AuthPermissionRepository.class);
                SecurityAuditEventRepository audits = mock(SecurityAuditEventRepository.class);
                Environment environment = mock(Environment.class);

                assertThatThrownBy(() -> new SecurityBootstrapInitializer(
                        users, roles, permissions, audits, environment, jdbc).initialize())
                        .as(mutation.description())
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("security schema validation failed");
                verifyNoInteractions(users, roles, permissions, audits);
            } finally {
                database.shutdown();
            }
        }
    }

    private void createCompleteSecuritySchema(JdbcTemplate jdbc, String userIdDefinition,
                                              String usernameDefinition, String passwordHashDefinition,
                                              String enabledDefault, String userRoleDeleteRule,
                                              String rolePermissionDeleteRule, String auditDeleteRule) {
        jdbc.execute("CREATE TABLE auth_user (id " + userIdDefinition + ", username "
                + usernameDefinition + ", display_name VARCHAR(128) NOT NULL, "
                + "password_hash " + passwordHashDefinition + ", enabled BOOLEAN NOT NULL DEFAULT "
                + enabledDefault + ", "
                + "must_change_password BOOLEAN NOT NULL DEFAULT TRUE, "
                + "failed_attempts INT NOT NULL DEFAULT 0, locked_until TIMESTAMP, "
                + "last_login_at TIMESTAMP, password_changed_at TIMESTAMP NOT NULL, "
                + "auth_version BIGINT NOT NULL DEFAULT 0, created_at TIMESTAMP NOT NULL, "
                + "updated_at TIMESTAMP NOT NULL, version BIGINT NOT NULL DEFAULT 0, "
                + "CONSTRAINT uk_auth_user_username UNIQUE (username))");
        jdbc.execute("CREATE TABLE auth_role (id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                + "code VARCHAR(64) NOT NULL, name VARCHAR(128) NOT NULL, "
                + "description VARCHAR(512), system_role BOOLEAN NOT NULL DEFAULT FALSE, "
                + "created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, "
                + "version BIGINT NOT NULL DEFAULT 0, CONSTRAINT uk_auth_role_code UNIQUE (code))");
        jdbc.execute("CREATE TABLE auth_permission (code VARCHAR(64) PRIMARY KEY, "
                + "name VARCHAR(128) NOT NULL, permission_group VARCHAR(64) NOT NULL, "
                + "description VARCHAR(512), display_order INT NOT NULL DEFAULT 0)");
        jdbc.execute("CREATE TABLE auth_user_role (user_id BIGINT NOT NULL, role_id BIGINT NOT NULL, "
                + "PRIMARY KEY (user_id, role_id), CONSTRAINT fk_auth_user_role_user FOREIGN KEY (user_id) "
                + "REFERENCES auth_user(id) ON DELETE " + userRoleDeleteRule + ", "
                + "CONSTRAINT fk_auth_user_role_role FOREIGN KEY (role_id) REFERENCES auth_role(id) "
                + "ON DELETE " + userRoleDeleteRule + ")");
        jdbc.execute("CREATE TABLE auth_role_permission (role_id BIGINT NOT NULL, "
                + "permission_code VARCHAR(64) NOT NULL, PRIMARY KEY (role_id, permission_code), "
                + "CONSTRAINT fk_auth_role_permission_role FOREIGN KEY (role_id) REFERENCES auth_role(id) "
                + "ON DELETE " + rolePermissionDeleteRule + ", CONSTRAINT fk_auth_role_permission_permission "
                + "FOREIGN KEY (permission_code) REFERENCES auth_permission(code) ON DELETE "
                + rolePermissionDeleteRule + ")");
        jdbc.execute("CREATE TABLE security_audit_event (event_id VARCHAR(64) PRIMARY KEY, "
                + "occurred_at TIMESTAMP NOT NULL, actor_user_id BIGINT, actor_username VARCHAR(64), "
                + "action VARCHAR(64) NOT NULL, target_type VARCHAR(64), target_id VARCHAR(128), "
                + "outcome VARCHAR(32) NOT NULL, request_id VARCHAR(128), client_ip VARCHAR(64), "
                + "details_json CLOB, CONSTRAINT fk_security_audit_actor FOREIGN KEY (actor_user_id) "
                + "REFERENCES auth_user(id) ON DELETE " + auditDeleteRule + ")");
        jdbc.execute("CREATE INDEX idx_auth_user_enabled ON auth_user(enabled)");
        jdbc.execute("CREATE INDEX idx_auth_user_locked_until ON auth_user(locked_until)");
        jdbc.execute("CREATE INDEX idx_auth_permission_group_order ON auth_permission(permission_group, display_order)");
        jdbc.execute("CREATE INDEX idx_auth_user_role_role ON auth_user_role(role_id)");
        jdbc.execute("CREATE INDEX idx_auth_role_permission_permission ON auth_role_permission(permission_code)");
        jdbc.execute("CREATE INDEX idx_security_audit_occurred_at ON security_audit_event(occurred_at)");
        jdbc.execute("CREATE INDEX idx_security_audit_actor ON security_audit_event(actor_user_id, occurred_at)");
    }

    private record SchemaMutation(String description, String userIdDefinition,
                                  String usernameDefinition, String passwordHashDefinition,
                                  String enabledDefault, String userRoleDeleteRule,
                                  String rolePermissionDeleteRule, String auditDeleteRule) {
    }

    private int tableCount(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                        + "WHERE LOWER(TABLE_NAME) = LOWER(?)",
                Integer.class,
                tableName);
        return count == null ? 0 : count;
    }

    private int constraintCount(JdbcTemplate jdbc, String tableName, String type) {
        return constraintCount(jdbc, tableName, type, null);
    }

    private int constraintCount(JdbcTemplate jdbc, String tableName, String type, String name) {
        String sql = "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS "
                + "WHERE LOWER(TABLE_NAME) = LOWER(?) AND CONSTRAINT_TYPE = ?";
        if (name == null) {
            Integer count = jdbc.queryForObject(sql, Integer.class, tableName, type);
            return count == null ? 0 : count;
        }
        Integer count = jdbc.queryForObject(sql + " AND LOWER(CONSTRAINT_NAME) = LOWER(?)",
                Integer.class, tableName, type, name);
        return count == null ? 0 : count;
    }

    private int indexCount(JdbcTemplate jdbc, String tableName, String indexName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                        + "WHERE LOWER(TABLE_NAME) = LOWER(?) AND LOWER(INDEX_NAME) = LOWER(?)",
                Integer.class, tableName, indexName);
        return count == null ? 0 : count;
    }
}
