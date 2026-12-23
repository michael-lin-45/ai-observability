import java.io.File;
import java.sql.Driver;
import java.util.Properties;

public class LocalPause {
    public static void main(String[] args) throws Exception {
        String expectedDir = System.getProperty("m13.pause.dir", "");
        if (expectedDir.isBlank()) {
            throw new IllegalStateException("m13.pause.dir is required");
        }
        if (!new File(".").getCanonicalFile().equals(new File(expectedDir).getCanonicalFile())) {
            throw new IllegalStateException("cwd mismatch for LocalPause");
        }
        Class.forName("org.springframework.boot.loader.launch.JarLauncher")
                .getMethod("main", String[].class)
                .invoke(null, (Object) new String[0]);
        boolean paused = false;
        try {
            var loader = Thread.currentThread().getContextClassLoader();
            var driver = (Driver) Class.forName("org.h2.Driver", true, loader).getConstructor().newInstance();
            var props = new Properties();
            props.setProperty("user", "sa");
            props.setProperty("password", "");
            try (var c = driver.connect(
                    "jdbc:h2:file:./data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE", props);
                 var s = c.createStatement()) {
                try {
                    while (true) {
                        int k = System.in.read();
                        if (k == 'p' && !paused) {
                            s.execute("alter table metric_fact rename to m1_paused");
                            paused = true;
                            System.out.println("M13PAUSED");
                            System.out.flush();
                        } else if (k == 'r' && paused) {
                            s.execute("alter table m1_paused rename to metric_fact");
                            paused = false;
                            System.out.println("M13BACK");
                            System.out.flush();
                        } else {
                            break;
                        }
                    }
                } finally {
                    if (paused) {
                        s.execute("alter table m1_paused rename to metric_fact");
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }
}
