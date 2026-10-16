import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.display.DefaultDisplayConfigFactory;
import com.observability.metrics.BackendMetricCatalog;

/** Actual validated factory output for an owned-copy configuration fixture. */
class DashboardDefaultProbe {
    public static void main(String[] args) throws Exception {
        System.out.println(new ObjectMapper().findAndRegisterModules()
                .writeValueAsString(DefaultDisplayConfigFactory.create(new BackendMetricCatalog())));
    }
}
