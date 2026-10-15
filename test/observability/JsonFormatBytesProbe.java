// 一次性取证程序（阶段③ 开工前）：证明"直接套 protobuf-java-util 的 JsonFormat"
// 会把 OTLP 的 id 打成 base64，而 OTLP/JSON 规范与本平台解析端要的是小写 hex。
// 详设 79 §13-P-39 把这条列为"表面绿灯、实际脏数据"的坑一；此前只有推断，本程序用
// 真夹具（test/observability/fixtures/otlp-dual/traces.otlp.pb，由 otelcol-contrib 产出的
// OTLP/protobuf）实测一遍。
//
// 跑法（离线 m2，四枚 jar 足够；输出只取 id/bytes 相关行，不打业务正文）：
//   M2=$USERPROFILE/.m2/repository
//   CP="$M2/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar"
//   CP="$CP;$M2/com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar"
//   CP="$CP;$M2/com/google/protobuf/protobuf-java-util/4.33.2/protobuf-java-util-4.33.2.jar"
//   CP="$CP;$M2/com/google/code/gson/gson/2.14.0/gson-2.14.0.jar"
//   CP="$CP;$M2/com/google/guava/guava/33.4.8-jre/guava-33.4.8-jre.jar"
//   javac -cp "$CP" -d tmp/debug/jsonprobe test/observability/JsonFormatBytesProbe.java
//   java -cp "$CP;tmp/debug/jsonprobe" JsonFormatBytesProbe test/observability/fixtures/otlp-dual/traces.otlp.pb
//
// 只读夹具、不碰 observability/backend、不改 upstream/。
import com.google.protobuf.util.JsonFormat;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;

import java.nio.file.Files;
import java.nio.file.Path;

public class JsonFormatBytesProbe {
    public static void main(String[] argv) throws Exception {
        if (argv.length < 1) {
            System.err.println("用法：JsonFormatBytesProbe <traces.otlp.pb>");
            System.exit(2);
        }
        byte[] raw = Files.readAllBytes(Path.of(argv[0]));
        ExportTraceServiceRequest req = ExportTraceServiceRequest.parseFrom(raw);
        String json = JsonFormat.printer().print(req);
        System.out.println("protobuf 输入字节数 " + raw.length
                + "，JsonFormat 输出 " + json.getBytes("UTF-8").length + " 字节");
        int shown = 0;
        for (String line : json.split("\n")) {
            String t = line.trim();
            if (t.contains("\"traceId\"") || t.contains("\"spanId\"")
                    || t.contains("\"parentSpanId\"") || t.contains("\"bytesValue\"")) {
                System.out.println("JsonFormat 写法 >>> " + t);
                shown++;
            }
            if (shown >= 8) {
                break;
            }
        }
        System.out.println("（对照：同一份夹具里 OTLP/JSON 侧写的是 32 位小写 hex，见 MANIFEST.json）");
    }
}
