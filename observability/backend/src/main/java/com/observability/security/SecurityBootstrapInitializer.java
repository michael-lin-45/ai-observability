package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.SecurityAuditEvent;
import com.observability.model.AuthUser;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.UUID;

/**
 * Seeds the fixed security catalog and performs the one-time administrator
 * bootstrap after {@link com.observability.config.SchemaInitializer} has run.
 * Every failure is propagated so the application cannot start half-protected.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SecurityBootstrapInitializer implements ApplicationRunner {

    private static final List<String> SECURITY_TABLES = List.of(
            "auth_user", "auth_role", "auth_permission", "auth_user_role",
            "auth_role_permission", "security_audit_event");

    private static final List<ColumnRequirement> COLUMN_REQUIREMENTS = List.of(
            new ColumnRequirement("auth_user", "id", Types.BIGINT, 64, false, true, null),
            new ColumnRequirement("auth_user", "username", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("auth_user", "display_name", Types.VARCHAR, 128, false, false, null),
            new ColumnRequirement("auth_user", "password_hash", Types.VARCHAR, 255, false, false, null),
            new ColumnRequirement("auth_user", "enabled", Types.BOOLEAN, null, false, false, "TRUE"),
            new ColumnRequirement("auth_user", "must_change_password", Types.BOOLEAN, null, false, false, "TRUE"),
            new ColumnRequirement("auth_user", "failed_attempts", Types.INTEGER, 32, false, false, "0"),
            new ColumnRequirement("auth_user", "locked_until", Types.TIMESTAMP, null, true, false, null),
            new ColumnRequirement("auth_user", "last_login_at", Types.TIMESTAMP, null, true, false, null),
            new ColumnRequirement("auth_user", "password_changed_at", Types.TIMESTAMP, null, false, false, null),
            new ColumnRequirement("auth_user", "auth_version", Types.BIGINT, 64, false, false, "0"),
            new ColumnRequirement("auth_user", "created_at", Types.TIMESTAMP, null, false, false, null),
            new ColumnRequirement("auth_user", "updated_at", Types.TIMESTAMP, null, false, false, null),
            new ColumnRequirement("auth_user", "version", Types.BIGINT, 64, false, false, "0"),
            new ColumnRequirement("auth_role", "id", Types.BIGINT, 64, false, true, null),
            new ColumnRequirement("auth_role", "code", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("auth_role", "name", Types.VARCHAR, 128, false, false, null),
            new ColumnRequirement("auth_role", "description", Types.VARCHAR, 512, true, false, null),
            new ColumnRequirement("auth_role", "system_role", Types.BOOLEAN, null, false, false, "FALSE"),
            new ColumnRequirement("auth_role", "created_at", Types.TIMESTAMP, null, false, false, null),
            new ColumnRequirement("auth_role", "updated_at", Types.TIMESTAMP, null, false, false, null),
            new ColumnRequirement("auth_role", "version", Types.BIGINT, 64, false, false, "0"),
            new ColumnRequirement("auth_permission", "code", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("auth_permission", "name", Types.VARCHAR, 128, false, false, null),
            new ColumnRequirement("auth_permission", "permission_group", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("auth_permission", "description", Types.VARCHAR, 512, true, false, null),
            new ColumnRequirement("auth_permission", "display_order", Types.INTEGER, 32, false, false, "0"),
            new ColumnRequirement("auth_user_role", "user_id", Types.BIGINT, 64, false, false, null),
            new ColumnRequirement("auth_user_role", "role_id", Types.BIGINT, 64, false, false, null),
            new ColumnRequirement("auth_role_permission", "role_id", Types.BIGINT, 64, false, false, null),
            new ColumnRequirement("auth_role_permission", "permission_code", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("security_audit_event", "event_id", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("security_audit_event", "occurred_at", Types.TIMESTAMP, null, false, false, null),
            new ColumnRequirement("security_audit_event", "actor_user_id", Types.BIGINT, 64, true, false, null),
            new ColumnRequirement("security_audit_event", "actor_username", Types.VARCHAR, 64, true, false, null),
            new ColumnRequirement("security_audit_event", "action", Types.VARCHAR, 64, false, false, null),
            new ColumnRequirement("security_audit_event", "target_type", Types.VARCHAR, 64, true, false, null),
            new ColumnRequirement("security_audit_event", "target_id", Types.VARCHAR, 128, true, false, null),
            new ColumnRequirement("security_audit_event", "outcome", Types.VARCHAR, 32, false, false, null),
            new ColumnRequirement("security_audit_event", "request_id", Types.VARCHAR, 128, true, false, null),
            new ColumnRequirement("security_audit_event", "client_ip", Types.VARCHAR, 64, true, false, null),
            new ColumnRequirement("security_audit_event", "details_json", Types.CLOB, null, true, false, null));

    private static final List<KeyColumns> PRIMARY_KEYS = List.of(
            new KeyColumns("auth_user", List.of("id")),
            new KeyColumns("auth_role", List.of("id")),
            new KeyColumns("auth_permission", List.of("code")),
            new KeyColumns("auth_user_role", List.of("user_id", "role_id")),
            new KeyColumns("auth_role_permission", List.of("role_id", "permission_code")),
            new KeyColumns("security_audit_event", List.of("event_id")));

    private static final List<NamedKeyColumns> UNIQUE_KEYS = List.of(
            new NamedKeyColumns("auth_user", "uk_auth_user_username", List.of("username")),
            new NamedKeyColumns("auth_role", "uk_auth_role_code", List.of("code")));

    private static final List<ForeignKeyRequirement> FOREIGN_KEYS = List.of(
            new ForeignKeyRequirement("auth_user_role", "fk_auth_user_role_user", "user_id", "auth_user", "id",
                    DatabaseMetaData.importedKeyCascade),
            new ForeignKeyRequirement("auth_user_role", "fk_auth_user_role_role", "role_id", "auth_role", "id",
                    DatabaseMetaData.importedKeyCascade),
            new ForeignKeyRequirement("auth_role_permission", "fk_auth_role_permission_role", "role_id", "auth_role", "id",
                    DatabaseMetaData.importedKeyCascade),
            new ForeignKeyRequirement("auth_role_permission", "fk_auth_role_permission_permission",
                    "permission_code", "auth_permission", "code", DatabaseMetaData.importedKeyCascade),
            new ForeignKeyRequirement("security_audit_event", "fk_security_audit_actor",
                    "actor_user_id", "auth_user", "id", DatabaseMetaData.importedKeySetNull));

    private static final List<IndexRequirement> INDEXES = List.of(
            new IndexRequirement("auth_user", "idx_auth_user_enabled", List.of("enabled")),
            new IndexRequirement("auth_user", "idx_auth_user_locked_until", List.of("locked_until")),
            new IndexRequirement("auth_permission", "idx_auth_permission_group_order",
                    List.of("permission_group", "display_order")),
            new IndexRequirement("auth_user_role", "idx_auth_user_role_role", List.of("role_id")),
            new IndexRequirement("auth_role_permission", "idx_auth_role_permission_permission",
                    List.of("permission_code")),
            new IndexRequirement("security_audit_event", "idx_security_audit_occurred_at", List.of("occurred_at")),
            new IndexRequirement("security_audit_event", "idx_security_audit_actor",
                    List.of("actor_user_id", "occurred_at")));

    private static final String BOOTSTRAP_USERNAME = "OBS_BOOTSTRAP_ADMIN_USERNAME";
    private static final String BOOTSTRAP_PASSWORD = "OBS_BOOTSTRAP_ADMIN_PASSWORD";

    private final AuthUserRepository userRepository;
    private final AuthRoleRepository roleRepository;
    private final AuthPermissionRepository permissionRepository;
    private final SecurityAuditEventRepository auditEventRepository;
    private final Environment environment;
    private final JdbcTemplate jdbcTemplate;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;

    @Autowired
    public SecurityBootstrapInitializer(AuthUserRepository userRepository,
                                       AuthRoleRepository roleRepository,
                                       AuthPermissionRepository permissionRepository,
                                       SecurityAuditEventRepository auditEventRepository,
                                       Environment environment,
                                       JdbcTemplate jdbcTemplate) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.auditEventRepository = auditEventRepository;
        this.environment = environment;
        this.jdbcTemplate = jdbcTemplate;
        this.passwordPolicy = new PasswordPolicy();
        this.passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        initialize();
    }

    /** Exposed for focused tests and for an explicit, repeatable bootstrap call. */
    @Transactional
    public void initialize() {
        verifySecuritySchema();

        // Validate secrets before any seed writes.  A bad first-run credential
        // must not leave a partially-created administrator behind.
        BootstrapCredentials credentials = credentialsIfDatabaseIsEmpty();
        Map<String, AuthPermission> permissions = seedPermissions();
        Map<String, AuthRole> roles = seedBuiltInRoles(permissions);

        if (credentials != null) {
            createBootstrapAdmin(credentials, roles.get("SUPER_ADMIN"));
        }
    }

    private void verifySecuritySchema() {
        if (jdbcTemplate == null) {
            // Unit tests can exercise the repository/bootstrap contract with
            // mocks.  In a running application JdbcTemplate is always present.
            return;
        }
        try {
            for (String table : SECURITY_TABLES) {
                requireTable(table);
            }
            requireColumnMetadata();
            for (KeyColumns requirement : PRIMARY_KEYS) {
                requireConstraintColumns(requirement.table(), "PRIMARY KEY", null, requirement.columns());
            }
            for (NamedKeyColumns requirement : UNIQUE_KEYS) {
                requireConstraintColumns(requirement.table(), "UNIQUE", requirement.name(), requirement.columns());
            }
            for (ForeignKeyRequirement requirement : FOREIGN_KEYS) {
                requireForeignKey(requirement);
            }
            for (IndexRequirement requirement : INDEXES) {
                requireIndex(requirement);
            }
        } catch (Exception ex) {
            if (ex instanceof SchemaValidationException validationException) {
                throw new IllegalStateException("security schema validation failed: "
                        + validationException.getMessage());
            }
            throw new IllegalStateException("security schema validation failed", ex);
        }
    }

    private void requireTable(String table) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                        + "WHERE LOWER(TABLE_NAME) = LOWER(?)",
                Integer.class, table);
        if (count == null || count != 1) {
            throw new SchemaValidationException("missing table " + table);
        }
    }

    private void requireColumnMetadata() throws Exception {
        if (jdbcTemplate.getDataSource() == null) {
            throw new SchemaValidationException("no DataSource for column metadata validation");
        }
        try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            Map<String, Map<String, ColumnMetadata>> actualByTable = new HashMap<>();
            try (ResultSet columns = metadata.getColumns(null, null, null, null)) {
                while (columns.next()) {
                    String tableName = columns.getString("TABLE_NAME");
                    String name = columns.getString("COLUMN_NAME");
                    if (tableName == null || name == null || !SECURITY_TABLES.stream()
                            .anyMatch(table -> table.equalsIgnoreCase(tableName))) {
                        continue;
                    }
                    int size = columns.getInt("COLUMN_SIZE");
                    if (columns.wasNull()) {
                        size = -1;
                    }
                    actualByTable.computeIfAbsent(tableName.toLowerCase(Locale.ROOT), ignored -> new HashMap<>())
                            .put(name.toLowerCase(Locale.ROOT), new ColumnMetadata(
                                    columns.getInt("DATA_TYPE"), size, columns.getInt("NULLABLE"),
                                    columns.getString("IS_AUTOINCREMENT"), columns.getString("COLUMN_DEF")));
                }
            }
            for (String table : SECURITY_TABLES) {
                Map<String, ColumnMetadata> actual = actualByTable.entrySet().stream()
                        .filter(entry -> entry.getKey().equalsIgnoreCase(table))
                        .map(Map.Entry::getValue)
                        .findFirst()
                        .orElseGet(HashMap::new);
                for (ColumnRequirement requirement : COLUMN_REQUIREMENTS) {
                    if (!requirement.table().equalsIgnoreCase(table)) {
                        continue;
                    }
                    ColumnMetadata column = actual.get(requirement.column().toLowerCase(Locale.ROOT));
                    if (column == null) {
                        throw new SchemaValidationException("missing column "
                                + requirement.table() + "." + requirement.column());
                    }
            if (column.jdbcType() != requirement.jdbcType()) {
                        throw new SchemaValidationException("invalid JDBC type on "
                                + requirement.table() + "." + requirement.column());
                    }
                    if (requirement.length() != null && column.size() != requirement.length()) {
                        throw new SchemaValidationException("invalid length on "
                                + requirement.table() + "." + requirement.column());
                    }
                    boolean actualNullable = switch (column.nullable()) {
                        case DatabaseMetaData.columnNoNulls -> false;
                        case DatabaseMetaData.columnNullable -> true;
                        default -> throw new SchemaValidationException("unknown nullable metadata on "
                                + requirement.table() + "." + requirement.column());
                    };
                    if (actualNullable != requirement.nullable()) {
                        throw new SchemaValidationException("invalid nullable on "
                                + requirement.table() + "." + requirement.column());
                    }
                    if (metadataBoolean(column.autoIncrement()) != requirement.identity()) {
                        throw new SchemaValidationException("invalid identity on "
                                + requirement.table() + "." + requirement.column());
                    }
                    String actualDefault = normalizeDefault(column.defaultValue());
                    String expectedDefault = normalizeDefault(requirement.defaultValue());
            if (!java.util.Objects.equals(actualDefault, expectedDefault)) {
                        throw new SchemaValidationException("invalid default on "
                                + requirement.table() + "." + requirement.column());
                    }
                }
            }
        }
    }

    private static boolean metadataBoolean(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "YES", "TRUE", "1" -> true;
            case "NO", "FALSE", "0" -> false;
            default -> throw new SchemaValidationException("unknown boolean metadata value");
        };
    }

    private static String normalizeDefault(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
        while (normalized.length() > 1 && normalized.startsWith("(") && normalized.endsWith(")")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return normalized;
    }

    private void requireConstraintColumns(String table, String type, String name, List<String> expected) {
        String sql = "SELECT K.COLUMN_NAME FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE K "
                + "JOIN INFORMATION_SCHEMA.TABLE_CONSTRAINTS C "
                + "ON C.CONSTRAINT_NAME = K.CONSTRAINT_NAME AND C.TABLE_NAME = K.TABLE_NAME "
                + "WHERE LOWER(K.TABLE_NAME) = LOWER(?) AND C.CONSTRAINT_TYPE = ?";
        List<Object> arguments = new java.util.ArrayList<>(List.of(table, type));
        if (name != null) {
            sql += " AND LOWER(C.CONSTRAINT_NAME) = LOWER(?)";
            arguments.add(name);
        }
        sql += " ORDER BY K.ORDINAL_POSITION";
        List<String> actual = jdbcTemplate.query(sql,
                (resultSet, rowNumber) -> resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT),
                arguments.toArray());
        List<String> normalizedExpected = expected.stream()
                .map(value -> value.toLowerCase(Locale.ROOT)).toList();
        if (!actual.equals(normalizedExpected)) {
            String label = name == null ? type : type + " " + name;
            throw new SchemaValidationException("invalid " + label + " on " + table);
        }
    }

    private void requireForeignKey(ForeignKeyRequirement requirement) throws Exception {
        if (jdbcTemplate.getDataSource() == null) {
            throw new SchemaValidationException("no DataSource for foreign-key validation");
        }
        try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            for (String tablePattern : metadataTablePatterns(requirement.table())) {
                try (ResultSet keys = metadata.getImportedKeys(null, null, tablePattern)) {
                    while (keys.next()) {
                        if (requirement.name().equalsIgnoreCase(keys.getString("FK_NAME"))
                                && requirement.column().equalsIgnoreCase(keys.getString("FKCOLUMN_NAME"))
                                && requirement.referencedTable().equalsIgnoreCase(keys.getString("PKTABLE_NAME"))
                                && requirement.referencedColumn().equalsIgnoreCase(keys.getString("PKCOLUMN_NAME"))
                                && requirement.deleteRule() == keys.getShort("DELETE_RULE")) {
                            return;
                        }
                    }
                }
            }
        }
        throw new SchemaValidationException("missing or invalid foreign key " + requirement.name());
    }

    private void requireIndex(IndexRequirement requirement) throws Exception {
        if (jdbcTemplate.getDataSource() == null) {
            throw new SchemaValidationException("no DataSource for index validation");
        }
        Map<String, List<String>> indexes = new HashMap<>();
        try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            for (String tablePattern : metadataTablePatterns(requirement.table())) {
                Map<String, List<String>> candidate = new HashMap<>();
                try (ResultSet rows = metadata.getIndexInfo(null, null, tablePattern, false, false)) {
                    while (rows.next()) {
                        String indexName = rows.getString("INDEX_NAME");
                        String columnName = rows.getString("COLUMN_NAME");
                        if (indexName != null && columnName != null) {
                            candidate.computeIfAbsent(indexName.toLowerCase(Locale.ROOT), ignored -> new java.util.ArrayList<>())
                                    .add(columnName.toLowerCase(Locale.ROOT));
                        }
                    }
                }
                if (!candidate.isEmpty()) {
                    indexes.putAll(candidate);
                    break;
                }
            }
        }
        List<String> actual = indexes.get(requirement.name().toLowerCase(Locale.ROOT));
        List<String> expected = requirement.columns().stream()
                .map(value -> value.toLowerCase(Locale.ROOT)).toList();
        if (actual == null || !actual.equals(expected)) {
            throw new SchemaValidationException("missing index " + requirement.name());
        }
    }

    private static List<String> metadataTablePatterns(String table) {
        return List.of(table, table.toUpperCase(Locale.ROOT), table.toLowerCase(Locale.ROOT))
                .stream().distinct().toList();
    }

    private BootstrapCredentials credentialsIfDatabaseIsEmpty() {
        if (userRepository.count() > 0) {
            return null;
        }

        String username = environment.getProperty(BOOTSTRAP_USERNAME);
        String password = environment.getProperty(BOOTSTRAP_PASSWORD);
        try {
            String normalizedUsername = passwordPolicy.normalizeUsername(username);
            String validatedPassword = passwordPolicy.validate(normalizedUsername, password);
            return new BootstrapCredentials(normalizedUsername, validatedPassword);
        } catch (IllegalArgumentException ex) {
            // Deliberately omit the cause: diagnostics must not accidentally
            // include a deployment-provided secret.
            throw new IllegalStateException("bootstrap administrator credentials are missing or invalid");
        }
    }

    private Map<String, AuthPermission> seedPermissions() {
        Map<String, AuthPermission> seeded = new LinkedHashMap<>();
        int displayOrder = 0;
        for (String code : PermissionCodes.ORDERED) {
            AuthPermission permission = permissionRepository.findById(code).orElse(null);
            boolean changed = permission == null;
            if (permission == null) {
                permission = new AuthPermission();
                permission.setCode(code);
            }
            String name = humanize(code);
            String permissionGroup = permissionGroup(code);
            if (!name.equals(permission.getName())) {
                permission.setName(name);
                changed = true;
            }
            if (!permissionGroup.equals(permission.getPermissionGroup())) {
                permission.setPermissionGroup(permissionGroup);
                changed = true;
            }
            if (!code.equals(permission.getDescription())) {
                permission.setDescription(code);
                changed = true;
            }
            if (!Integer.valueOf(displayOrder).equals(permission.getDisplayOrder())) {
                permission.setDisplayOrder(displayOrder);
                changed = true;
            }
            if (changed) {
                permission = permissionRepository.save(permission);
            }
            seeded.put(code, permission);
            displayOrder++;
        }
        return seeded;
    }

    private Map<String, AuthRole> seedBuiltInRoles(Map<String, AuthPermission> permissions) {
        Map<String, AuthRole> roles = new LinkedHashMap<>();
        for (RoleDefinition definition : builtInRoleDefinitions()) {
            AuthRole role = roleRepository.findByCode(definition.code()).orElse(null);
            boolean changed = role == null;
            if (role == null) {
                role = AuthRole.builder()
                        .code(definition.code())
                        .name(definition.name())
                        .description(definition.description())
                        .systemRole(true)
                        .permissions(new LinkedHashSet<>())
                        .build();
            }
            if (!role.isSystemRole()) {
                role.setSystemRole(true);
                changed = true;
            }
            if (role.getPermissions() == null) {
                role.setPermissions(new LinkedHashSet<>());
                changed = true;
            }
            for (String permissionCode : definition.permissions()) {
                AuthPermission permission = permissions.get(permissionCode);
                if (permission == null) {
                    throw new IllegalStateException("permission catalog is incomplete");
                }
                if (role.getPermissions().add(permission)) {
                    changed = true;
                }
            }
            if (changed) {
                role = roleRepository.save(role);
            }
            roles.put(definition.code(), role);
        }
        return roles;
    }

    private void createBootstrapAdmin(BootstrapCredentials credentials, AuthRole superAdmin) {
        if (superAdmin == null) {
            throw new IllegalStateException("SUPER_ADMIN role is unavailable");
        }
        Instant now = Instant.now();
        AuthUser admin = AuthUser.builder()
                .username(credentials.username())
                .displayName(credentials.username())
                .passwordHash(passwordEncoder.encode(credentials.password()))
                .enabled(true)
                .mustChangePassword(true)
                .failedAttempts(0)
                .passwordChangedAt(now)
                .authVersion(0)
                .createdAt(now)
                .updatedAt(now)
                .roles(new LinkedHashSet<>(Set.of(superAdmin)))
                .build();
        userRepository.save(admin);

        SecurityAuditEvent auditEvent = SecurityAuditEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .occurredAt(now)
                .actorUsername("bootstrap")
                .action("BOOTSTRAP_ADMIN_CREATED")
                .targetType("AUTH_USER")
                .targetId(credentials.username())
                .outcome("SUCCESS")
                .detailsJson("{\"source\":\"bootstrap\"}")
                .build();
        auditEventRepository.save(auditEvent);
    }

    private static List<RoleDefinition> builtInRoleDefinitions() {
        Set<String> monitoringRead = Set.of(
                PermissionCodes.OBS_DASHBOARD_READ,
                PermissionCodes.OBS_METRICS_READ,
                PermissionCodes.OBS_SESSION_READ,
                PermissionCodes.OBS_TRACE_READ,
                PermissionCodes.OBS_LOG_READ,
                PermissionCodes.OBS_INSIGHT_READ);
        return List.of(
                new RoleDefinition("SUPER_ADMIN", "Super administrator", "All observability and security permissions",
                        PermissionCodes.DEFAULT_BOOTSTRAP_PERMISSIONS),
                new RoleDefinition("OPERATOR", "Operator", "Monitoring, alert and insight operations",
                        union(monitoringRead,
                                Set.of(PermissionCodes.OBS_INSIGHT_ACTION,
                                        PermissionCodes.OBS_ALERT_READ,
                                        PermissionCodes.OBS_ALERT_WRITE,
                                        PermissionCodes.OBS_DISPLAY_CONFIG_READ))),
                new RoleDefinition("VIEWER", "Viewer", "Read-only monitoring",
                        // 展示配置读取是监控页的渲染输入（卡片取舍与排序），不是「配置管理」能力；
                        // 不授给 VIEWER 会让其看到与配置无关的默认布局，并产生系统性 403。
                        union(monitoringRead, Set.of(PermissionCodes.OBS_DISPLAY_CONFIG_READ))),
                new RoleDefinition("AUDITOR", "Auditor", "Read-only monitoring, configuration and security audit",
                        union(monitoringRead,
                                Set.of(PermissionCodes.OBS_ALERT_READ,
                                        PermissionCodes.OBS_DISPLAY_CONFIG_READ,
                                        PermissionCodes.OBS_METRIC_DICT_READ,
                                        PermissionCodes.OBS_SETTINGS_READ,
                                        PermissionCodes.OBS_PROMPT_READ,
                                        PermissionCodes.OBS_SECURITY_AUDIT_READ))));
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        LinkedHashSet<String> result = new LinkedHashSet<>(first);
        result.addAll(second);
        return Set.copyOf(result);
    }

    private static String humanize(String code) {
        return code.replace('_', ' ');
    }

    private static String permissionGroup(String code) {
        if (code.contains("DASHBOARD") || code.contains("METRICS") || code.contains("SESSION")
                || code.contains("TRACE") || code.contains("LOG") || code.contains("INSIGHT")) {
            return "MONITOR";
        }
        if (code.contains("ALERT") || code.contains("DISPLAY") || code.contains("METRIC_DICT")) {
            return "GOVERNANCE";
        }
        if (code.contains("SETTINGS") || code.contains("PROMPT")) {
            return "CONFIGURATION";
        }
        if (code.contains("USER") || code.contains("ROLE") || code.contains("SECURITY")) {
            return "SECURITY";
        }
        return "SYSTEM";
    }

    private static final class SchemaValidationException extends RuntimeException {
        private SchemaValidationException(String message) {
            super(message);
        }
    }

    private record ColumnRequirement(String table, String column, int jdbcType, Integer length,
                                     boolean nullable, boolean identity, String defaultValue) {
    }

    private record ColumnMetadata(int jdbcType, int size, int nullable,
                                  String autoIncrement, String defaultValue) {
    }

    private record KeyColumns(String table, List<String> columns) {
    }

    private record NamedKeyColumns(String table, String name, List<String> columns) {
    }

    private record ForeignKeyRequirement(String table, String name, String column,
                                         String referencedTable, String referencedColumn,
                                         int deleteRule) {
    }

    private record IndexRequirement(String table, String name, List<String> columns) {
    }

    private record BootstrapCredentials(String username, String password) {
    }

    private record RoleDefinition(String code, String name, String description, Set<String> permissions) {
    }
}
