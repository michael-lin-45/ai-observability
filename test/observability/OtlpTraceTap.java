/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 *
 * Test tool — NOT production code, NOT loaded by any application.
 *
 * Why this exists (P06 / EVT-10):
 * the project's contract forbids using the collector's total as the SDK source
 * ("collector总量不当原SDK源"), and forbids inferring the SDK set from the platform.
 * The Java carrier builds its own SdkTracerProvider with a single OTLP exporter and
 * honours no OTEL_TRACES_EXPORTER, so the only honest place to observe "what the SDK
 * actually handed to the wire" is the socket it exports to. This tap sits exactly
 * there: it records the span identities of every export request and forwards the
 * request bytes unchanged, so the real chain keeps working and nothing is invented.
 *
 * Usage (see run-jiuwen-p06-span-layers.ps1):
 *   java -cp <protobuf>:<otlp-proto>:<this> OtlpTraceTap \
 *        --port 4318 --downstream http://127.0.0.1:19318 --ledger export.jsonl [--label sdk-export]
 *
 * Ledger: one JSON object per export request, each carrying a flat span list
 *   {"label":"sdk-export","receivedAt":"...","contentType":"...","bytes":N,
 *    "spans":[{"spanId":"..","traceId":"..","parentSpanId":"..","name":"..",
 *              "startNanos":N,"endNanos":N,"_scope":"..","statusCode":"..","attributes":{..}}]}
 * The span shape matches jiuwen_sdk_span_source_diff.py's normalizer (spanId/_scope/
 * attributes), so the ledger is usable as a layer original without translation.
 *
 * --selftest proves the tool instead of asserting it: it starts a sink, posts two
 * synthetic export requests, and fails unless the ledger carries exactly the two
 * span ids and the sink received byte-identical bodies.
 */

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

public final class OtlpTraceTap {

    private final String downstream;
    private final Path ledger;
    private final String label;
    private final Object ledgerLock = new Object();

    private OtlpTraceTap(String downstream, Path ledger, String label) {
        this.downstream = downstream;
        this.ledger = ledger;
        this.label = label;
    }

    public static void main(String[] args) {
        try {
            Map<String, String> opts = parse(args);
            if (opts.containsKey("selftest")) {
                System.exit(selftest());
            }
            int port = Integer.parseInt(opts.getOrDefault("port", "4318"));
            String downstream = opts.get("downstream");
            Path ledger = Path.of(opts.getOrDefault("ledger", "otlp-tap.jsonl"));
            String label = opts.getOrDefault("label", "sdk-export");
            if (downstream == null || downstream.isBlank()) {
                System.err.println("--downstream is required");
                System.exit(2);
            }
            new OtlpTraceTap(downstream, ledger, label).serve(port);
        } catch (Throwable failure) {
            // HttpServer threads are non-daemon: without this an error would hang the
            // process and look like a timeout instead of a failure.
            failure.printStackTrace();
            System.exit(1);
        }
    }

    private void serve(int port) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/v1/traces", exchange -> handleTraces(exchange));
        // Application readiness probe: answers without touching the downstream, so a
        // launcher can wait for a real handler response instead of only a live pid.
        server.createContext("/health", exchange -> {
            byte[] ready = "ready".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain;charset=utf-8");
            exchange.sendResponseHeaders(200, ready.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ready);
            }
            exchange.close();
        });
        server.createContext("/", exchange -> forwardUntouched(exchange));
        server.start();
        System.out.println("otlp-tap listening on 127.0.0.1:" + port
                + " downstream=" + downstream + " ledger=" + ledger + " label=" + label);
        Thread.currentThread().join();
    }

    private void handleTraces(HttpExchange exchange) throws IOException {
        byte[] body = readAll(exchange.getRequestBody());
        String contentType = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type"));
        List<Map<String, Object>> spans = List.of();
        String parseError = null;
        try {
            spans = describe(ExportTraceServiceRequest.parseFrom(body));
        } catch (RuntimeException | IOException invalid) {
            // Record the failure instead of hiding it: a body we cannot parse is a
            // finding, and forwarding it unchanged keeps the real chain honest.
            parseError = invalid.getClass().getSimpleName() + ": " + invalid.getMessage();
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("label", label);
        record.put("receivedAt", Instant.now().toString());
        record.put("contentType", contentType);
        record.put("bytes", body.length);
        record.put("spanCount", spans.size());
        record.put("spans", spans);
        if (parseError != null) {
            record.put("parseError", parseError);
        }
        try {
            append(record);
        } catch (IOException unrecorded) {
            System.err.println("otlp-tap ledger unavailable: " + unrecorded.getClass().getSimpleName());
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
            return;
        }
        send(exchange, body);
    }

    /** Non-trace signals (metrics/logs) are forwarded untouched and are not ledgered. */
    private void forwardUntouched(HttpExchange exchange) throws IOException {
        send(exchange, readAll(exchange.getRequestBody()));
    }

    private void send(HttpExchange exchange, byte[] payload) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        URL url = new URL(downstream.replaceAll("/+$", "") + path + (query == null ? "" : "?" + query));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod(exchange.getRequestMethod());
        connection.setDoOutput(true);
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType != null) {
            connection.setRequestProperty("Content-Type", contentType);
        }
        String token = exchange.getRequestHeaders().getFirst("Authorization");
        if (token != null) {
            connection.setRequestProperty("Authorization", token);
        }
        connection.setFixedLengthStreamingMode(payload.length);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(payload);
        }
        int status = connection.getResponseCode();
        byte[] responseBody;
        try (InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
            responseBody = in == null ? new byte[0] : readAll(in);
        }
        exchange.getResponseHeaders().add("Content-Type",
                String.valueOf(connection.getHeaderField("Content-Type") == null
                        ? "application/x-protobuf" : connection.getHeaderField("Content-Type")));
        exchange.sendResponseHeaders(status, responseBody.length == 0 ? -1 : responseBody.length);
        if (responseBody.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(responseBody);
            }
        }
        exchange.close();
    }

    /** Flattens an export request into the span shape the diff normalizer expects. */
    static List<Map<String, Object>> describe(ExportTraceServiceRequest request) {
        List<Map<String, Object>> flattened = new ArrayList<>();
        for (ResourceSpans resource : request.getResourceSpansList()) {
            String service = attribute(resource.getResource().getAttributesList(), "service.name");
            for (ScopeSpans scope : resource.getScopeSpansList()) {
                String scopeName = scope.getScope().getName();
                for (Span span : scope.getSpansList()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("spanId", hex(span.getSpanId().toByteArray()));
                    entry.put("traceId", hex(span.getTraceId().toByteArray()));
                    entry.put("parentSpanId", hex(span.getParentSpanId().toByteArray()));
                    entry.put("name", span.getName());
                    entry.put("startNanos", span.getStartTimeUnixNano());
                    entry.put("endNanos", span.getEndTimeUnixNano());
                    entry.put("_scope", scopeName);
                    entry.put("serviceName", service);
                    entry.put("statusCode", switch (span.getStatus().getCode()) {
                        case STATUS_CODE_UNSET -> "UNSET";
                        case STATUS_CODE_OK -> "OK";
                        case STATUS_CODE_ERROR -> "ERROR";
                        case UNRECOGNIZED -> "UNRECOGNIZED";
                    });
                    Map<String, Object> attributes = new LinkedHashMap<>();
                    for (KeyValue kv : span.getAttributesList()) {
                        attributes.put(kv.getKey(), value(kv));
                    }
                    entry.put("attributes", attributes);
                    flattened.add(entry);
                }
            }
        }
        return flattened;
    }

    private static String attribute(List<KeyValue> attributes, String key) {
        for (KeyValue kv : attributes) {
            if (key.equals(kv.getKey())) {
                return value(kv);
            }
        }
        return null;
    }

    private static String value(KeyValue kv) {
        var any = kv.getValue();
        return switch (any.getValueCase()) {
            case STRING_VALUE -> any.getStringValue();
            case BOOL_VALUE -> Boolean.toString(any.getBoolValue());
            case INT_VALUE -> Long.toString(any.getIntValue());
            case DOUBLE_VALUE -> Double.toString(any.getDoubleValue());
            case BYTES_VALUE -> hex(any.getBytesValue().toByteArray());
            case ARRAY_VALUE -> any.getArrayValue().getValuesList().toString();
            case KVLIST_VALUE -> any.getKvlistValue().getValuesList().toString();
            default -> null;
        };
    }

    private static String hex(byte[] bytes) {
        return bytes.length == 0 ? "" : HexFormat.of().formatHex(bytes);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private void append(Map<String, Object> record) throws IOException {
        synchronized (ledgerLock) {
            Files.writeString(ledger, json(record) + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    @SuppressWarnings("unchecked")
    private static String json(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String text) {
            StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
            for (char c : text.toCharArray()) {
                switch (c) {
                    case '"' -> quoted.append("\\\"");
                    case '\\' -> quoted.append("\\\\");
                    case '\n' -> quoted.append("\\n");
                    case '\r' -> quoted.append("\\r");
                    case '\t' -> quoted.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            quoted.append(String.format("\\u%04x", (int) c));
                        } else {
                            quoted.append(c);
                        }
                    }
                }
            }
            return quoted.append('"').toString();
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : ((Map<Object, Object>) map).entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(json(String.valueOf(entry.getKey()))).append(':').append(json(entry.getValue()));
            }
            return out.append('}').toString();
        }
        if (value instanceof Iterable<?> items) {
            StringBuilder out = new StringBuilder("[");
            boolean first = true;
            for (Object item : items) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(json(item));
            }
            return out.append(']').toString();
        }
        return json(String.valueOf(value));
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                continue;
            }
            String key = arg.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                opts.put(key, args[++i]);
            } else {
                opts.put(key, "true");
            }
        }
        return opts;
    }

    // ── self-test: prove the tap records identities and forwards bytes unchanged ──

    private static final String TRACE_HEX = "0af7651916cd43dd8448eb211c80319c";

    private static int selftest() throws Exception {
        Path ledger = Files.createTempFile("otlp-tap-selftest", ".jsonl");
        Files.deleteIfExists(ledger);
        List<byte[]> received = new ArrayList<>();
        HttpServer sink = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sink.createContext("/", exchange -> {
            synchronized (received) {
                received.add(readAll(exchange.getRequestBody()));
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        sink.start();
        int sinkPort = sink.getAddress().getPort();
        int tapPort = sinkPort == 0 ? 0 : freePort();
        OtlpTraceTap tap = new OtlpTraceTap("http://127.0.0.1:" + sinkPort, ledger, "selftest");
        HttpServer tapServer = HttpServer.create(new InetSocketAddress("127.0.0.1", tapPort), 0);
        tapServer.createContext("/v1/traces", tap::handleTraces);
        tapServer.createContext("/", exchange -> tap.forwardUntouched(exchange));
        tapServer.start();
        int actual = ((InetSocketAddress) tapServer.getAddress()).getPort();

        byte[] first = request("aa01", TRACE_HEX, "agent.run", "bank.agent", 11L);
        byte[] second = request("aa02", TRACE_HEX, "tool.query_balance", "bank.adapter", 22L);
        int statusOne = post(actual, first);
        int statusTwo = post(actual, second);
        tapServer.stop(0);

        List<String> lines = Files.readAllLines(ledger, StandardCharsets.UTF_8);
        List<String> ids = new ArrayList<>();
        long bytesSeen = 0;
        for (String line : lines) {
            bytesSeen += Long.parseLong(line.replaceAll(".*\"bytes\":(\\d+).*", "$1"));
            var matcher = java.util.regex.Pattern.compile("\"spanId\":\"([0-9a-f]+)\"").matcher(line);
            while (matcher.find()) {
                ids.add(matcher.group(1));
            }
        }
        boolean sameBodies;
        synchronized (received) {
            sameBodies = received.size() == 2
                    && java.util.Arrays.equals(received.get(0), first)
                    && java.util.Arrays.equals(received.get(1), second);
        }
        boolean ok = statusOne == 200 && statusTwo == 200
                && lines.size() == 2
                && ids.equals(List.of("aa01", "aa02"))
                && sameBodies
                && bytesSeen == first.length + second.length;
        System.out.println("selftest ledgerLines=" + lines.size() + " ids=" + ids
                + " sinkBytesIdentical=" + sameBodies + " status=" + statusOne + "/" + statusTwo
                + " bytesSeen=" + bytesSeen);
        if (!ok) {
            System.out.println("SELFTEST FAILED");
            return 1;
        }
        // A body we cannot parse must be recorded, not silently dropped.
        Files.deleteIfExists(ledger);
        HttpServer tap2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        OtlpTraceTap tapInstance = new OtlpTraceTap("http://127.0.0.1:" + sinkPort, ledger, "selftest");
        tap2.createContext("/v1/traces", tapInstance::handleTraces);
        tap2.start();
        int statusBad = post(((InetSocketAddress) tap2.getAddress()).getPort(), new byte[] {1, 2, 3, 4});
        tap2.stop(0);
        String badLine = Files.readAllLines(ledger, StandardCharsets.UTF_8).get(0);
        boolean recorded = badLine.contains("\"parseError\"") && badLine.contains("\"spanCount\":0");
        System.out.println("selftest opaqueBody recorded=" + recorded + " status=" + statusBad);
        sink.stop(0);
        if (!recorded) {
            System.out.println("SELFTEST FAILED (opaque body was not recorded)");
            return 1;
        }
        System.out.println("SELFTEST PASS");
        return 0;
    }

    private static int freePort() throws IOException {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static int post(int port, byte[] body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + port + "/v1/traces").openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/x-protobuf");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(body);
        }
        connection.getResponseCode();
        int status = connection.getResponseCode();
        return status;
    }

    private static byte[] request(String spanIdHex, String traceIdHex, String name, String scope, long start) {
        Span span = Span.newBuilder()
                .setSpanId(com.google.protobuf.ByteString.copyFrom(HexFormat.of().parseHex(spanIdHex)))
                .setTraceId(com.google.protobuf.ByteString.copyFrom(HexFormat.of().parseHex(traceIdHex)))
                .setName(name)
                .setStartTimeUnixNano(start)
                .setEndTimeUnixNano(start + 5)
                .addAttributes(KeyValue.newBuilder().setKey("run.id")
                        .setValue(io.opentelemetry.proto.common.v1.AnyValue.newBuilder()
                                .setStringValue("run-selftest").build()))
                .build();
        ScopeSpans scopeSpans = ScopeSpans.newBuilder()
                .setScope(io.opentelemetry.proto.common.v1.InstrumentationScope.newBuilder().setName(scope))
                .addSpans(span)
                .build();
        ResourceSpans resourceSpans = ResourceSpans.newBuilder()
                .setResource(io.opentelemetry.proto.resource.v1.Resource.newBuilder()
                        .addAttributes(KeyValue.newBuilder().setKey("service.name")
                                .setValue(io.opentelemetry.proto.common.v1.AnyValue.newBuilder()
                                        .setStringValue("bank-selftest").build())))
                .addScopeSpans(scopeSpans)
                .build();
        return ExportTraceServiceRequest.newBuilder().addResourceSpans(resourceSpans).build().toByteArray();
    }
}
