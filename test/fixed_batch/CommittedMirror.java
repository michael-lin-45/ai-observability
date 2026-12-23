import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Driver;
import java.util.Properties;

/** Isolated H2 lab only. Launch a frozen jar and project committed rows without opening H2 TCP. */
public final class CommittedMirror {
    public static void main(String[] args) throws Exception {
        Class.forName("org.springframework.boot.loader.launch.JarLauncher")
                .getMethod("main", String[].class).invoke(null, (Object) new String[0]);
        var loader = Thread.currentThread().getContextClassLoader();
        var driver = (Driver) loader.loadClass("org.h2.Driver").getConstructor().newInstance();
        var props = new Properties();
        props.setProperty("user", "sa");
        props.setProperty("password", "");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 19872), 4);
        server.createContext("/metrics", exchange -> {
            try (exchange) {
                var text = new StringBuilder();
                try (var db = driver.connect("jdbc:h2:file:./data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE", props);
                     var query = db.createStatement();
                     var rows = query.executeQuery("select system_key,metric_id,count(*),sum(metric_value) "
                             + "from metric_fact group by system_key,metric_id order by system_key,metric_id")) {
                    while (rows.next()) {
                        String domain = rows.getString(1), metric = rows.getString(2);
                        if (!domain.matches("[A-Za-z0-9_.-]+") || !metric.matches("[A-Za-z0-9_.-]+")) {
                            throw new IllegalStateException();
                        }
                        String labels = "{system_key=\"" + domain + "\",metric_id=\"" + metric + "\"} ";
                        text.append("lab_fact_count").append(labels).append(rows.getLong(3)).append('\n');
                        text.append("lab_fact_sum").append(labels).append(rows.getString(4)).append('\n');
                    }
                } catch (Exception unavailable) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                byte[] body = text.toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","text/plain; version=0.0.4; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        System.in.read();
        server.stop(0);
        System.exit(0);
    }
}
