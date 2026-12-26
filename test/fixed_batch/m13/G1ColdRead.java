import java.sql.*;

/** Fixed-batch profile only. No online tables are created or implied. */
public final class G1ColdRead {
    public static void main(String[] args) throws Exception {
        String url = "jdbc:h2:file:" + args[0]
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r;IFEXISTS=TRUE;AUTO_SERVER=FALSE";
        try (Connection c = DriverManager.getConnection(url, "sa", "");
             Statement s = c.createStatement()) {
            for (String query : new String[]{
                    "select count(*) from auth_user where enabled=true",
                    "select count(*) from obs_user_system_scope",
                    "select count(*) from auth_user_role",
                    "select count(*) from spans",
                    "select count(*) from information_schema.tables where lower(table_name)='m1_receipt'"}) {
                try (ResultSet r = s.executeQuery(query)) {
                    if (!r.next()) throw new SQLException("missing count");
                    System.out.println(r.getLong(1));
                }
            }
            try (ResultSet r = s.executeQuery("select system_key,metric_id,fingerprint,metric_value,"
                    + "window_end,source_series_key from metric_fact order by system_key,fingerprint")) {
                while (r.next()) {
                    System.out.println(String.join("|", r.getString(1), r.getString(2), r.getString(3),
                            r.getString(4), r.getTimestamp(5).toInstant().toString(), r.getString(6)));
                }
            }
        }
    }
}
