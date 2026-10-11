import java.sql.*;
import java.util.*;

/** One read-only JDBC connection; measures visibility from the caller's first send. */
class LedgerVisibilityProbe {
    public static void main(String[] args) {
        try { run(args); }
        catch (Exception failure) {
            // Never echo JDBC configuration, credentials or arbitrary input.
            System.err.println("Read-only ledger probe failed: " + failure.getClass().getSimpleName());
            System.exit(2);
        }
    }

    private static void run(String[] args) throws Exception {
        if (args.length < 4 || !args[0].matches("[A-Za-z0-9._-]{1,128}"))
            throw new IllegalArgumentException();
        String system = args[0];
        long startedAt = Long.parseLong(args[1]);
        long budget = Long.parseLong(args[2]);
        if (budget < 1 || budget > 30000 || startedAt > System.currentTimeMillis())
            throw new IllegalArgumentException();
        Map<String, Long> expected = new TreeMap<>();
        for (int i = 3; i < args.length; i++) {
            String[] pair = args[i].split("=", -1);
            if (pair.length != 2 || !pair[0].matches("t0\\.admission\\.[a-f0-9-]+\\.[a-z]+"))
                throw new IllegalArgumentException();
            long count = Long.parseLong(pair[1]);
            if (count < 1 || expected.put(pair[0], count) != null) throw new IllegalArgumentException();
        }
        String jdbcUrl = System.getenv("SPRING_DATASOURCE_URL");
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:h2:file:")) throw new IllegalArgumentException();
        String placeholders = String.join(",", Collections.nCopies(expected.size(), "?"));
        String sql = "SELECT system_key,source_metric_name,reason,count_value FROM obs_metric_rejection "
                + "WHERE system_key=? AND reason='UNMAPPED' AND source_metric_name IN (" + placeholders + ") ORDER BY source_metric_name";
        List<String> rows = new ArrayList<>(), observations = new ArrayList<>();
        boolean visible = false;
        long elapsed = System.currentTimeMillis() - startedAt;
        if (elapsed < budget) {
            try (Connection connection = DriverManager.getConnection(jdbcUrl, "sa", "")) {
                connection.setReadOnly(true);
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setQueryTimeout(5);
                    statement.setString(1, system);
                    int index = 2;
                    for (String name : expected.keySet()) statement.setString(index++, name);
                    while ((elapsed = System.currentTimeMillis() - startedAt) < budget) {
                        Map<String, Long> actual = new TreeMap<>();
                        rows.clear();
                        try (ResultSet result = statement.executeQuery()) {
                            while (result.next()) {
                                String name = result.getString("source_metric_name");
                                long count = result.getLong("count_value");
                                if (actual.put(name, count) != null) throw new IllegalStateException();
                                // system/name were restricted and bound above, reason is a constant.
                                rows.add("{\"system_key\":\"" + system + "\",\"source_metric_name\":\"" + name
                                        + "\",\"reason\":\"UNMAPPED\",\"count_value\":" + count + "}");
                            }
                        }
                        elapsed = System.currentTimeMillis() - startedAt;
                        observations.add("{\"elapsedMs\":" + elapsed + ",\"rows\":" + rows.size() + "}");
                        if (actual.equals(expected) && elapsed <= budget) { visible = true; break; }
                        if (elapsed >= budget) break;
                        Thread.sleep(Math.min(100, budget - elapsed));
                    }
                }
            }
        }
        // Measurement ends at the successful query, not process shutdown/stdout delivery.
        System.out.println("{\"rows\":[" + String.join(",", rows) + "],\"elapsedMs\":" + elapsed
                + ",\"visible\":" + visible + ",\"observations\":[" + String.join(",", observations) + "]}");
    }
}
