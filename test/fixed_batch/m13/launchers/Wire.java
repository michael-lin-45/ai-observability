import com.google.protobuf.util.JsonFormat;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import java.nio.charset.StandardCharsets;

public class Wire {
    public static void main(String[] args) throws Exception {
        var b = ExportMetricsServiceRequest.newBuilder();
        JsonFormat.parser().merge(new String(System.in.readAllBytes(), StandardCharsets.UTF_8), b);
        System.out.write(b.build().toByteArray());
        System.out.flush();
    }
}
