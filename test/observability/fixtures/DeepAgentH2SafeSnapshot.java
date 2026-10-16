import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Post-stop H2 snapshot. Queries only identity/status columns; never reads event or projection payloads. */
public final class DeepAgentH2SafeSnapshot {
    private DeepAgentH2SafeSnapshot() { }

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !args[0].startsWith("jdbc:h2:file:")
                || args[0].contains("AUTO_SERVER") || args[0].contains("tcp:")) {
            throw new IllegalArgumentException("Expected isolated file H2 URL, system key, producer, and output path.");
        }
        String systemKey = args[1];
        String producer = args[2];
        Path output = Path.of(args[3]).toAbsolutePath().normalize();
        try (Connection connection = DriverManager.getConnection(args[0], "sa", "")) {
            connection.setReadOnly(true);
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("schema_version", 1);
            snapshot.put("system_key", systemKey);
            snapshot.put("producer", producer);
            snapshot.put("inbox", query(connection,
                    "SELECT event_id, producer, session_id, sequence_no, status, system_key "
                    + "FROM session_event_inbox WHERE system_key = ? AND producer = ? ORDER BY sequence_no",
                    systemKey, producer));
            snapshot.put("facts", query(connection,
                    "SELECT event_id, producer, session_id, turn_id, sequence_no, trace_id, event_type, status, system_key "
                    + "FROM session_fact_events WHERE system_key = ? AND producer = ? ORDER BY session_id, sequence_no",
                    systemKey, producer));
            snapshot.put("traces", query(connection,
                    "SELECT trace_id, COUNT(*) AS span_count FROM spans WHERE system_key = ? "
                    + "GROUP BY trace_id ORDER BY trace_id", systemKey));
            Files.createDirectories(output.getParent());
            Files.writeString(output, json(snapshot) + System.lineSeparator(), StandardCharsets.UTF_8);
        }
    }

    private static List<Map<String, Object>> query(Connection connection, String sql, String... parameters)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) statement.setString(i + 1, parameters[i]);
            try (ResultSet result = statement.executeQuery()) {
                ResultSetMetaData metadata = result.getMetaData();
                List<Map<String, Object>> rows = new ArrayList<>();
                while (result.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int column = 1; column <= metadata.getColumnCount(); column++) {
                        String name = metadata.getColumnLabel(column).toLowerCase(java.util.Locale.ROOT);
                        Object value = result.getObject(column);
                        if (value instanceof Number number) value = number.longValue();
                        row.put(name, value);
                    }
                    rows.add(row);
                }
                return rows;
            }
        }
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof String string) return quote(string);
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) {
            List<String> fields = new ArrayList<>();
            map.forEach((key, item) -> fields.add(quote(String.valueOf(key)) + ":" + json(item)));
            return "{" + String.join(",", fields) + "}";
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> items = new ArrayList<>();
            iterable.forEach(item -> items.add(json(item)));
            return "[" + String.join(",", items) + "]";
        }
        throw new IllegalArgumentException("Unsupported snapshot value type: " + value.getClass().getName());
    }

    private static String quote(String value) {
        StringBuilder quoted = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (character < 0x20) quoted.append(String.format("\\u%04x", (int) character));
                    else quoted.append(character);
                }
            }
        }
        return quoted.append('"').toString();
    }
}
