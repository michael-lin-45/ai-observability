import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;

public class Local {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "run".equals(args[0])) {
            Class.forName("org.springframework.boot.loader.launch.JarLauncher")
                    .getMethod("main", String[].class)
                    .invoke(null, (Object) new String[0]);
            System.in.read();
            System.exit(0);
        }
        try (var c = DriverManager.getConnection(
                "jdbc:h2:file:./data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE", "sa", "");
             var s = c.createStatement()) {
            var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            for (String line; (line = in.readLine()) != null; ) {
                if (line.isBlank()) {
                    continue;
                }
                if (s.execute(line)) {
                    try (var r = s.getResultSet()) {
                        while (r.next()) {
                            for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
                                System.out.print(r.getString(i) + "|");
                            }
                            System.out.println();
                        }
                    }
                }
            }
        }
    }
}
