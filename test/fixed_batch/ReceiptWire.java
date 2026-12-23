import com.google.protobuf.util.JsonFormat;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import java.nio.charset.StandardCharsets;

/** Uses the platform's own pinned OTLP messages, including int64 JSON mapping. */
final class ReceiptWire {
    public static void main(String[] args) throws Exception {
        if ("read".equals(args[0])) {
            var message = ExportMetricsServiceResponse.parseFrom(System.in);
            System.out.print(JsonFormat.printer().print(message));
        } else {
            var builder = ExportMetricsServiceResponse.newBuilder();
            JsonFormat.parser().merge(new String(System.in.readAllBytes(), StandardCharsets.UTF_8), builder);
            System.out.write(builder.build().toByteArray());
        }
        System.out.flush();
    }
}
