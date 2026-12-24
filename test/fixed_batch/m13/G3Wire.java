import com.google.protobuf.util.JsonFormat;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import java.io.*;
import java.util.Base64;

class G3Wire {
    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        var print = JsonFormat.printer().printingEnumsAsInts().omittingInsignificantWhitespace();
        for (String line; (line = input.readLine()) != null;) {
            String[] p = line.split(" ", 2);
            if (p[0].equals("read")) {
                System.out.println(print.print(ExportMetricsServiceResponse.parseFrom(Base64.getDecoder().decode(p[1]))));
            } else if (p[0].equals("fixture")) {
                var b = ExportMetricsServiceResponse.newBuilder();
                JsonFormat.parser().merge(p[1], b);
                System.out.println(Base64.getEncoder().encodeToString(b.build().toByteArray()));
            } else if (p[0].equals("write")) {
                var b = ExportMetricsServiceRequest.newBuilder();
                JsonFormat.parser().merge(p[1], b);
                byte[] wire = b.build().toByteArray();
                System.out.println(Base64.getEncoder().encodeToString(wire) + " " +
                    print.print(ExportMetricsServiceRequest.parseFrom(wire)));
            } else throw new IllegalArgumentException("unknown codec operation");
        }
    }
}
