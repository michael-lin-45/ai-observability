package com.observability.studio;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Read-only JDBC adapter for the versioned agent-studio trace schema. Credentials are supplied
 * by the host application; this adapter never writes to the Studio database.
 */
public final class JdbcStudioTraceSource implements StudioTraceSource {
    private static final String PROFILE_VERSION = "studio-trace-v1";
    private static final TypeReference<Map<String, Object>> ATTRIBUTE_MAP = new TypeReference<>() { };
    private static final Map<String, Set<String>> REQUIRED_COLUMNS = Map.of(
            "trace_summary", Set.of("id", "trace_id", "space_id", "mode", "status", "duration", "inputs"),
            "trace_detail", Set.of("id", "trace_id", "span_id", "parent_span_id", "span_type",
                    "span_name", "start_time_micros", "end_time_micros", "status_code", "input",
                    "output", "attributes"));

    private final String configuredSourceInstance;
    private final String configuredProducer;
    private final DataSource dataSource;
    private final ObjectMapper objectMapper;

    public JdbcStudioTraceSource(String sourceInstance, DataSource dataSource) {
        this(sourceInstance, null, dataSource, new ObjectMapper().findAndRegisterModules());
    }

    public JdbcStudioTraceSource(String sourceInstance, String producer, DataSource dataSource) {
        this(sourceInstance, producer, dataSource, new ObjectMapper().findAndRegisterModules());
    }

    public JdbcStudioTraceSource(String sourceInstance, DataSource dataSource, ObjectMapper objectMapper) {
        this(sourceInstance, null, dataSource, objectMapper);
    }

    public JdbcStudioTraceSource(String sourceInstance, String producer, DataSource dataSource,
                                 ObjectMapper objectMapper) {
        this.configuredSourceInstance = requireText(sourceInstance, "sourceInstance");
        this.configuredProducer = producer == null || producer.isBlank() ? null : producer.trim();
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public String schemaFingerprint(String sourceInstance) {
        requireConfiguredSource(sourceInstance);
        return withReadOnlyConnection(connection -> fingerprint(connection));
    }

    @Override
    public List<StudioTraceSummary> readSummariesAfter(String sourceInstance, long afterId, int limit) {
        requireConfiguredSource(sourceInstance);
        if (afterId < 0) {
            throw new IllegalArgumentException("STUDIO_SOURCE_CURSOR_INVALID");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("STUDIO_READ_LIMIT_INVALID");
        }
        return withReadOnlyConnection(connection -> {
            List<StudioTraceSummary> rows = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT id, trace_id, space_id, mode, status, duration, inputs
                      FROM trace_summary
                     WHERE id > ?
                     ORDER BY id
                     LIMIT ?
                    """)) {
                statement.setLong(1, afterId);
                statement.setInt(2, limit);
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        rows.add(new StudioTraceSummary(
                                result.getLong("id"),
                                result.getString("trace_id"),
                                sessionIdFromInputs(result.getString("inputs")),
                                result.getInt("mode"),
                                result.getString("status"),
                                nullableLong(result, "duration"),
                                configuredProducer,
                                result.getString("space_id")));
                    }
                }
            }
            return List.copyOf(rows);
        });
    }

    @Override
    public List<StudioTraceDetail> readDetails(String sourceInstance, String traceId) {
        requireConfiguredSource(sourceInstance);
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("STUDIO_TRACE_ID_REQUIRED");
        }
        return withReadOnlyConnection(connection -> {
            List<StudioTraceDetail> rows = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT trace_id, span_id, parent_span_id, span_type, span_name,
                           start_time_micros, end_time_micros, status_code, input, output, attributes
                      FROM trace_detail
                     WHERE trace_id = ?
                     ORDER BY id
                    """)) {
                statement.setString(1, traceId);
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        rows.add(new StudioTraceDetail(
                                result.getString("trace_id"),
                                result.getString("span_id"),
                                result.getString("parent_span_id"),
                                result.getString("span_type"),
                                result.getString("span_name"),
                                nullableLong(result, "start_time_micros"),
                                nullableLong(result, "end_time_micros"),
                                result.getString("status_code"),
                                result.getString("input"),
                                result.getString("output"),
                                attributesFromJson(result.getString("attributes"))));
                    }
                }
            }
            return List.copyOf(rows);
        });
    }

    private String fingerprint(Connection connection) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        String product = metadata.getDatabaseProductName().toLowerCase(Locale.ROOT);
        Map<String, List<String>> schema = new LinkedHashMap<>();
        for (String logicalTable : REQUIRED_COLUMNS.keySet().stream().sorted().toList()) {
            String actualTable = findTableName(metadata, connection, logicalTable);
            if (actualTable == null) {
                throw new IllegalStateException("STUDIO_SOURCE_TABLE_MISSING");
            }
            List<String> columns = new ArrayList<>();
            try (ResultSet columnRows = metadata.getColumns(
                    connection.getCatalog(), null, actualTable, null)) {
                while (columnRows.next()) {
                    String name = columnRows.getString("COLUMN_NAME").toLowerCase(Locale.ROOT);
                    int type = columnRows.getInt("DATA_TYPE");
                    int size = columnRows.getInt("COLUMN_SIZE");
                    columns.add(name + ":" + type + ":" + size);
                }
            }
            Set<String> discovered = columns.stream()
                    .map(column -> column.substring(0, column.indexOf(':')))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (!discovered.containsAll(REQUIRED_COLUMNS.get(logicalTable))) {
                throw new IllegalStateException("STUDIO_SOURCE_SCHEMA_INCOMPLETE");
            }
            columns.sort(String::compareTo);
            schema.put(logicalTable, columns);
        }
        String canonical = PROFILE_VERSION + "\n" + product + "\n" +
                schema.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + String.join(",", entry.getValue()))
                        .collect(java.util.stream.Collectors.joining("\n"));
        return PROFILE_VERSION + ":" + sha256(canonical);
    }

    private static String findTableName(DatabaseMetaData metadata, Connection connection, String expected)
            throws SQLException {
        try (ResultSet tables = metadata.getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                String table = tables.getString("TABLE_NAME");
                if (expected.equalsIgnoreCase(table)) {
                    return table;
                }
            }
        }
        return null;
    }

    private String sessionIdFromInputs(String inputs) {
        if (inputs == null || inputs.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(inputs);
            JsonNode conversationId = root == null ? null : root.get("conversation_id");
            return conversationId != null && conversationId.isTextual()
                    && !conversationId.asText().isBlank() ? conversationId.asText() : null;
        } catch (Exception malformedJson) {
            throw new IllegalArgumentException("STUDIO_INPUTS_NOT_PROJECTABLE");
        }
    }

    private Map<String, Object> attributesFromJson(String attributes) {
        if (attributes == null || attributes.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = objectMapper.readTree(attributes);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException("STUDIO_ATTRIBUTES_NOT_PROJECTABLE");
            }
            return objectMapper.convertValue(root, ATTRIBUTE_MAP);
        } catch (IllegalArgumentException invalidObject) {
            if ("STUDIO_ATTRIBUTES_NOT_PROJECTABLE".equals(invalidObject.getMessage())) {
                throw invalidObject;
            }
            throw new IllegalArgumentException("STUDIO_ATTRIBUTES_NOT_PROJECTABLE");
        } catch (Exception malformedJson) {
            throw new IllegalArgumentException("STUDIO_ATTRIBUTES_NOT_PROJECTABLE");
        }
    }

    private <T> T withReadOnlyConnection(SqlWork<T> work) {
        try (Connection connection = dataSource.getConnection()) {
            boolean restoreReadOnly = !connection.isReadOnly();
            if (restoreReadOnly) {
                connection.setReadOnly(true);
            }
            try {
                return work.apply(connection);
            } finally {
                if (restoreReadOnly) {
                    try {
                        connection.setReadOnly(false);
                    } catch (SQLException ignored) {
                        // Connection close below returns/discards it according to the pool policy.
                    }
                }
            }
        } catch (IllegalArgumentException | IllegalStateException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException("STUDIO_SOURCE_READ_FAILED");
        }
    }

    private void requireConfiguredSource(String sourceInstance) {
        if (!configuredSourceInstance.equals(sourceInstance)) {
            throw new IllegalArgumentException("STUDIO_SOURCE_INSTANCE_MISMATCH");
        }
    }

    private static Long nullableLong(ResultSet result, String column) throws SQLException {
        long value = result.getLong(column);
        return result.wasNull() ? null : value;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T apply(Connection connection) throws Exception;
    }
}
