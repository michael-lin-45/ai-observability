import java.sql.*;
import java.util.*;

/** Read-only native SCT-04 oracle. Arguments: owned JDBC URL, case label, traceId, ERROR or OK. */
public final class NativeToolSpanOracle {
    private record Seen(String id, String parent, String name, String status, String kind) { }

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !args[2].matches("[0-9a-f]{32}")) throw new IllegalArgumentException("oracle args");
        Map<String, Seen> spans = new LinkedHashMap<>();
        try (Connection connection = DriverManager.getConnection(args[0], "sa", "");
             PreparedStatement query = connection.prepareStatement(
                     "SELECT span_id,parent_span_id,operation_name,status_code,kind FROM spans WHERE trace_id=?")) {
            connection.setReadOnly(true);
            query.setString(1, args[2]);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Seen span = new Seen(rows.getString(1), rows.getString(2), rows.getString(3),
                            rows.getString(4), rows.getString(5));
                    spans.put(span.id(), span);
                }
            }
        }
        List<Seen> tools = spans.values().stream().filter(s -> "tool.a2a_delegate".equals(s.name())).toList();
        require(tools.size() == 1, "exactly one result-application Tool Span");
        Seen tool = tools.get(0);
        require(args[3].equals(tool.status()), "Tool terminal state");
        Seen chain = spans.get(tool.parent());
        require(chain != null && chain.name().startsWith("chain."), "Tool parent is its chain");
        Seen server = spans.get(chain.parent());
        require(server != null && "SERVER".equals(server.kind()), "chain direct parent is request SERVER");
        List<Seen> dispatches = spans.values().stream().filter(s -> "sub_agent.dispatch".equals(s.name())).toList();
        require(dispatches.size() == 1, "one remote dispatch");
        if ("ERROR".equals(args[3])) require("ERROR".equals(dispatches.get(0).status()), "dispatch remains ERROR");
        else require(!"ERROR".equals(dispatches.get(0).status()), "successful dispatch stays successful");
        require(spans.values().stream().filter(s -> s.name().startsWith("llm.") || s.name().startsWith("chain."))
                .noneMatch(s -> "ERROR".equals(s.status())), "unrelated chain/LLM states unchanged");
        System.out.println("NATIVE_TOOL_ORACLE=PASS case=" + args[1] + " trace=" + args[2]
                + " tool=" + tool.id() + " status=" + tool.status() + " spans=" + spans.size());
    }

    private static void require(boolean condition, String rule) {
        if (!condition) throw new AssertionError(rule);
    }
}
