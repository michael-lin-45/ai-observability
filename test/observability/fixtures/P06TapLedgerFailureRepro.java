import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.Status;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** Isolated integration fault: two valid exports, second ledger append fails. */
public class P06TapLedgerFailureRepro {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]).toAbsolutePath();
        Files.createDirectory(root);
        Path ledger = root.resolve("export-tap.jsonl");
        Path saved = root.resolve("first-record-preserved.jsonl");
        AtomicInteger received = new AtomicInteger();
        HttpServer sink = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpServer tap = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Class<?> type = Class.forName("OtlpTraceTap");
        Constructor<?> ctor = type.getDeclaredConstructor(String.class, Path.class, String.class);
        ctor.setAccessible(true);
        Object instance = ctor.newInstance("http://127.0.0.1:" + sink.getAddress().getPort(), ledger, "review");
        Method handle = type.getDeclaredMethod("handleTraces", com.sun.net.httpserver.HttpExchange.class);
        handle.setAccessible(true);
        Method request = type.getDeclaredMethod("request", String.class, String.class, String.class, String.class, long.class);
        request.setAccessible(true);
        byte[] first = (byte[]) request.invoke(null, "aa01", "0af7651916cd43dd8448eb211c80319c", "first", "source", 1L);
        byte[] second = (byte[]) request.invoke(null, "aa02", "0af7651916cd43dd8448eb211c80319c", "second", "source", 2L);
        verifyStatuses(first);
        sink.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            int ordinal = received.incrementAndGet();
            if (!Arrays.equals(body, ordinal == 1 ? first : second)) throw new AssertionError("changed body");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        tap.createContext("/v1/traces", exchange -> {
            try { handle.invoke(instance, exchange); }
            catch (Exception failure) { throw new java.io.IOException(failure); }
        });
        try {
            sink.start(); tap.start();
            int status1 = post(tap.getAddress().getPort(), first);
            // Preserve every original byte; only this test's freshly created path
            // becomes unwritable to append. No production file is modified.
            Files.move(ledger, saved);
            Files.createDirectory(ledger);
            int status2 = post(tap.getAddress().getPort(), second);
            Files.delete(ledger); // empty directory owned by this invocation
            Files.move(saved, ledger);
            String text = Files.readString(ledger);
            if (!text.contains("\"statusCode\":\"UNSET\"") || !text.contains("\"_scope\":\"source\"")) {
                throw new AssertionError("wire status or scope missing from the ledger");
            }
            long lines = text.lines().count();
            System.out.println("{\"firstStatus\":" + status1 + ",\"appendFailureStatus\":" + status2
                + ",\"downstreamRequests\":" + received.get() + ",\"ledgerRecords\":" + lines
                + ",\"containsSecondSpan\":" + text.contains("aa02")
                + ",\"recordedParseError\":" + text.contains("parseError") + "}");
        } finally { tap.stop(0); sink.stop(0); }
    }

    private static void verifyStatuses(byte[] raw) throws Exception {
        var request = ExportTraceServiceRequest.parseFrom(raw).toBuilder();
        var span = request.getResourceSpansBuilder(0).getScopeSpansBuilder(0).getSpansBuilder(0);
        String[] expected = {"UNSET", "OK", "ERROR", "UNRECOGNIZED"};
        int[] codes = {0, 1, 2, 99};
        for (int i = 0; i < codes.length; i++) {
            span.setStatus(Status.newBuilder().setCodeValue(codes[i]));
            var rows = OtlpTraceTap.describe(ExportTraceServiceRequest.parseFrom(request.build().toByteArray()));
            if (!expected[i].equals(rows.get(0).get("statusCode")) || !"source".equals(rows.get(0).get("_scope"))) {
                throw new AssertionError("unexpected decoded wire status or scope for code " + codes[i]);
            }
        }
    }

    static int post(int port, byte[] body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/v1/traces").openConnection();
        connection.setConnectTimeout(3000); connection.setReadTimeout(3000);
        connection.setRequestMethod("POST"); connection.setRequestProperty("Content-Type", "application/x-protobuf");
        connection.setDoOutput(true);
        try (var output = connection.getOutputStream()) { output.write(body); }
        int code = connection.getResponseCode();
        connection.disconnect(); return code;
    }
}
