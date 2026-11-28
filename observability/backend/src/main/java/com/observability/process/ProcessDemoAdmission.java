package com.observability.process;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.model.SpanEntity;
import com.sun.security.auth.module.NTSystem;
import com.sun.security.auth.module.UnixSystem;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Fail-closed write admission for the one isolated D02 run. Queries keep their own expiry. */
@Slf4j
@Component
public class ProcessDemoAdmission {
    public static final int MAX_BODY_BYTES = 1024 * 1024;
    public static final int MAX_CONCURRENT_REQUESTS = 2;
    static final int TRACE_LIMIT = 50;
    static final int SPANS_PER_TRACE = 16;
    static final long DIRECTORY_QUOTA = 1024L * 1024 * 1024;
    static final long MAX_BASELINE = DIRECTORY_QUOTA / 4;
    static final long DISK_RESERVE = 2 * DIRECTORY_QUOTA;
    static final String DECISION = "D02-PROCESS-DEMO-1109-A2";
    static final Instant ACCEPTANCE_END = Instant.parse("2026-11-10T10:00:00Z");
    private static final String WINDOW_SHA256 = "82644476650e5c703471680ba6d9bae5f845e47b45f45d92769c25d8de5ce034";
    static final String SYNTHETIC = "SYNTHETIC_ONLY";

    public enum Decision {
        READY, P0_UNBOUND, ACCEPTANCE_EXPIRED, ACCEPTANCE_INVALIDATED,
        DATA_NOT_SYNTHETIC, RUN_SCOPE_MISMATCH, RECORD_TAMPERED, CAPACITY_GUARD_ACTIVE
    }

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final TraceProcessProperties properties;
    private final Environment environment;
    private final Clock clock;
    private final String windowSha256;

    @Autowired
    public ProcessDemoAdmission(TraceProcessProperties properties, Environment environment,
                                @Qualifier("processRetentionClock") Clock clock) {
        this(properties, environment, clock, WINDOW_SHA256);
    }

    ProcessDemoAdmission(TraceProcessProperties properties, Environment environment, Clock clock, String windowSha256) {
        this.properties = properties;
        this.environment = environment;
        this.clock = clock;
        this.windowSha256 = windowSha256;
    }

    @PostConstruct
    void checkStartup() {
        if (properties.isEnabled() && properties.isRequireD02Window()) {
            log.info("[trace-process] D02 startup admission={}", reserve(List.of()));
        } else if (properties.isEnabled()) {
            log.info("[trace-process] D02 write admission bypassed (require-d02-window=false)");
        }
    }

    /** The file lock covers checks and durable reservation before any Span is saved. */
    public synchronized Decision reserve(List<SpanEntity> candidates) {
        String configured = properties.getP0Directory();
        if (!properties.isEnabled() || configured == null || configured.isBlank()) return Decision.P0_UNBOUND;
        try {
            Path directory = Path.of(configured).toAbsolutePath().normalize();
            if (!directory.equals(directory.toRealPath()) || directory.getParent() == null) {
                return Decision.RUN_SCOPE_MISMATCH;
            }
            try (var channel = FileChannel.open(directory.resolve("admission.lock"), StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS); var acquired = channel.tryLock()) {
                if (acquired == null) return Decision.CAPACITY_GUARD_ACTIVE;
                return verifyAndReserve(directory, candidates);
            }
        } catch (OverlappingFileLockException busy) {
            return Decision.CAPACITY_GUARD_ACTIVE;
        } catch (IOException | RuntimeException invalid) {
            return Decision.RECORD_TAMPERED;
        }
    }

    /** Only the separately controlled incident marker hides records before their own expiry. */
    public boolean hides(String traceId) {
        String configured = properties.getP0Directory();
        if (configured == null || configured.isBlank()) return false;
        Path marker = Path.of(configured).resolve("invalidated.json");
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            JsonNode traces = read(marker).path("affected_trace_ids");
            if (!traces.isArray() || traces.isEmpty()) return true;
            for (JsonNode id : traces) {
                if (!id.asText().matches("[a-f0-9]{32}") || traceId.equals(id.asText())) return true;
            }
            return false;
        } catch (IOException | RuntimeException invalid) {
            return true;
        }
    }

    private Decision verifyAndReserve(Path directory, List<SpanEntity> candidates) throws IOException {
        if (!Files.notExists(directory.resolve("invalidated.json"), LinkOption.NOFOLLOW_LINKS)) {
            return Decision.ACCEPTANCE_INVALIDATED;
        }
        byte[] windowBytes = bytes(directory.resolve("window.json"));
        if (!windowSha256.equals(sha(windowBytes))) return Decision.RECORD_TAMPERED;
        JsonNode window = JSON.readTree(windowBytes);
        byte[] acceptanceBytes = bytes(directory.resolve("acceptance.json"));
        String digest = sha(acceptanceBytes);
        if (!digest.equals(properties.getP0AcceptanceSha256())) return Decision.RECORD_TAMPERED;
        JsonNode acceptance = JSON.readTree(acceptanceBytes);
        JsonNode scope = acceptance.path("scope");
        String run = directory.getFileName().toString();
        if (!DECISION.equals(text(window, "decision_id"))
                || !ACCEPTANCE_END.equals(Instant.parse(text(window, "acceptance_expires_at")))
                || !run.equals(text(window, "run_id"))
                || !portable(directory).equals(text(window, "run_directory"))
                || !windowSha256.equals(text(acceptance, "window_sha256"))
                || !window.path("asset_custodians").equals(acceptance.path("asset_custodians"))
                || !DECISION.equals(text(acceptance, "decision_id"))
                || !"ACCEPTED_CONDITIONAL".equals(text(acceptance, "decision"))
                || !"READY".equals(text(acceptance, "activation_status"))
                || !"AI_AGENT".equals(text(acceptance.path("acceptor_identity"), "kind"))
                || !"Codex".equals(text(acceptance.path("acceptor_identity"), "name"))
                || !run.equals(text(acceptance, "run_id_binding"))
                || scope.path("max_runs").asInt() != 1 || scope.path("max_duration_hours").asInt() != 24
                || !"NEW_ISOLATED_ONLY".equals(text(scope, "database"))) return Decision.RUN_SCOPE_MISMATCH;
        if (!SYNTHETIC.equals(text(scope, "data_classification"))) return Decision.DATA_NOT_SYNTHETIC;

        JsonNode binding = read(directory.getParent().resolve(DECISION + ".json"));
        if (!run.equals(text(binding, "run_id")) || !digest.equals(text(binding, "acceptance_record_sha"))
                || !windowSha256.equals(text(binding, "window_sha256"))) {
            return Decision.RUN_SCOPE_MISMATCH;
        }
        JsonNode custodians = acceptance.path("asset_custodians");
        String db = portable(directory.resolve("observability"));
        Path evidence = directory.resolve("evidence");
        if (!runtimeIdentity().equals(text(custodians, "runtime_identity"))
                || !Files.getOwner(directory, LinkOption.NOFOLLOW_LINKS).getName().equals(text(custodians, "storage_identity"))
                || !(db + ".mv.db").equals(text(custodians, "db_path"))
                || !evidence.toRealPath().equals(evidence)
                || !portable(evidence).equals(text(custodians, "source_artifact_paths"))
                || !environmentMatches(db)) return Decision.RUN_SCOPE_MISMATCH;

        Instant now = clock.instant();
        Instant expiry = Instant.parse(text(acceptance, "acceptance_expires_at"));
        Instant started = Instant.parse(text(binding, "started_at"));
        if (!started.equals(Instant.parse(text(acceptance, "started_at")))) return Decision.RECORD_TAMPERED;
        Instant deadline = started.plus(Duration.ofHours(24));
        if (expiry.isBefore(deadline)) deadline = expiry;
        if (!ACCEPTANCE_END.equals(expiry) || now.isBefore(started)
                || started.isBefore(Instant.parse(text(window, "decided_at")))) return Decision.RUN_SCOPE_MISMATCH;
        if (!now.isBefore(deadline)) return Decision.ACCEPTANCE_EXPIRED;

        byte[] manifestBytes = bytes(directory.resolve("data-manifest.json"));
        if (!sha(manifestBytes).equals(text(acceptance, "data_manifest_sha"))) return Decision.RECORD_TAMPERED;
        JsonNode manifest = JSON.readTree(manifestBytes);
        if (!windowSha256.equals(text(manifest, "window_sha256"))
                || !window.path("model_roles").equals(manifest.path("model_roles"))) return Decision.RECORD_TAMPERED;
        Set<String> allowed = allowedTraces(manifest, run);
        if (allowed.isEmpty()) return Decision.DATA_NOT_SYNTHETIC;

        Path resourceFile = directory.resolve("resources.json");
        JsonNode stored = read(resourceFile);
        if (!(stored instanceof ObjectNode resources)
                || !DECISION.equals(text(resources, "acceptance_record_id"))
                || !run.equals(text(resources, "run_id")) || !digest.equals(text(resources, "acceptance_record_sha"))
                || !started.equals(Instant.parse(text(resources, "started_at")))
                || !deadline.equals(Instant.parse(text(resources, "deadline")))
                || !expiry.equals(Instant.parse(text(resources, "acceptance_expires_at")))
                || !text(acceptance, "data_manifest_sha").equals(text(resources, "data_manifest_sha"))
                || !SYNTHETIC.equals(text(resources, "data_classification"))
                || !custodians.equals(resources.path("asset_custodians"))
                || !(db + ".mv.db").equals(text(resources, "db_path"))
                || resources.path("backup_count").asInt(-1) != 0
                || resources.path("baseline_directory_bytes").asLong(-1) < 0
                || resources.path("baseline_directory_bytes").asLong() > MAX_BASELINE
                || !validLimits(resources)) return Decision.RECORD_TAMPERED;

        if (resources.has("closed_at")) return Decision.RUN_SCOPE_MISMATCH;
        if (!(resources.get("reserved_spans") instanceof ObjectNode reservations)
                || !validReservations(resources, reservations, allowed)) return Decision.RECORD_TAMPERED;
        long occupied = measure(directory);
        long free = Files.getFileStore(directory).getUsableSpace();
        long inFlight = (long) MAX_BODY_BYTES * MAX_CONCURRENT_REQUESTS;
        if (occupied > DIRECTORY_QUOTA - inFlight || free < DISK_RESERVE + inFlight) {
            return Decision.CAPACITY_GUARD_ACTIVE;
        }

        for (SpanEntity candidate : candidates) {
            String trace = candidate.getTraceId();
            String span = candidate.getSpanId();
            if (trace == null || !allowed.contains(trace) || span == null || !span.matches("[a-f0-9]{16}")) {
                return Decision.DATA_NOT_SYNTHETIC;
            }
            ObjectNode spans = reservations.has(trace) ? (ObjectNode) reservations.get(trace) : reservations.putObject(trace);
            if (spans.has(span)) continue;
            if (spans.size() >= SPANS_PER_TRACE || reservations.size() > TRACE_LIMIT) {
                return Decision.CAPACITY_GUARD_ACTIVE;
            }
            spans.put(span, true);
        }

        resources.put("accepted_trace_count", reservations.size());
        resources.put("accepted_process_span_count", count(reservations));
        resources.put("current_directory_bytes", occupied);
        resources.put("peak_directory_bytes", Math.max(resources.path("peak_directory_bytes").asLong(), occupied));
        resources.put("free_disk_bytes", free);
        resources.put("last_measured_at", now.toString());
        resources.put("measurement_status", "MEASURED");
        resources.put("admission_reason", Decision.READY.name());
        replace(resourceFile, resources);
        return Decision.READY;
    }

    private static Set<String> allowedTraces(JsonNode manifest, String run) {
        JsonNode cases = manifest.path("cases");
        if (!run.equals(text(manifest, "run_id")) || !SYNTHETIC.equals(text(manifest, "data_classification"))
                || !"LOOPBACK_ISOLATED".equals(text(manifest, "transport"))
                || !cases.isArray() || cases.size() != 1) return Set.of();
        Set<String> allowed = new HashSet<>();
        for (JsonNode testCase : cases) {
            String traceId = text(testCase, "trace_id");
            if (!"wealth-recommend".equals(text(testCase, "name")) || !traceId.matches("[0-9a-f]{32}") || !allowed.add(traceId)
                    || !text(testCase, "input_sha256").matches("[0-9a-f]{64}")
                    || !"SYNTHETIC_FIXTURE".equals(text(testCase, "account_source"))) return Set.of();
        }
        return allowed;
    }

    private boolean environmentMatches(String db) {
        String url = "jdbc:h2:file:" + db + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        return url.equals(environment.getProperty("spring.datasource.url"))
                && "127.0.0.1".equals(environment.getProperty("server.address"))
                && !environment.getProperty("spring.h2.console.enabled", Boolean.class, false)
                && !environment.getProperty("obs.admin.destructive-endpoints", Boolean.class, false);
    }

    private static boolean validLimits(JsonNode resources) {
        return resources.path("trace_limit").asInt() == TRACE_LIMIT
                && resources.path("process_span_limit_per_trace").asInt() == SPANS_PER_TRACE
                && resources.path("ingest_max_uncompressed_bytes").asInt() == MAX_BODY_BYTES
                && resources.path("ingest_max_concurrency").asInt() == MAX_CONCURRENT_REQUESTS
                && resources.path("directory_quota_bytes").asLong() == DIRECTORY_QUOTA
                && resources.path("reserve_bytes").asLong() == DISK_RESERVE
                && resources.path("payload_budget_bytes").asLong() == TRACE_LIMIT * SPANS_PER_TRACE * 16L * 1024;
    }

    private static boolean validReservations(JsonNode resources, ObjectNode reservations, Set<String> allowed) {
        if (reservations.size() != resources.path("accepted_trace_count").asInt(-1)
                || reservations.size() > TRACE_LIMIT
                || count(reservations) != resources.path("accepted_process_span_count").asInt(-1)) return false;
        var entries = reservations.fields();
        while (entries.hasNext()) {
            var item = entries.next();
            if (!allowed.contains(item.getKey()) || !item.getValue().isObject()
                    || item.getValue().isEmpty() || item.getValue().size() > SPANS_PER_TRACE) return false;
            var spans = item.getValue().fields();
            while (spans.hasNext()) {
                var span = spans.next();
                if (!span.getKey().matches("[0-9a-f]{16}") || !span.getValue().isBoolean()
                        || !span.getValue().booleanValue()) return false;
            }
        }
        return true;
    }

    private static int count(JsonNode reservations) {
        int count = 0;
        for (JsonNode spans : reservations) count += spans.size();
        return count;
    }

    private static long measure(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            long size = 0;
            for (var iterator = paths.iterator(); iterator.hasNext();) {
                Path path = iterator.next();
                if (Files.isSymbolicLink(path) || !path.toRealPath().equals(path)) throw new IOException("linked asset");
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) size = Math.addExact(size, Files.size(path));
                if (size > DIRECTORY_QUOTA) return size;
            }
            return size;
        }
    }

    private static byte[] bytes(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("missing bound file");
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] result = stream.readNBytes(128 * 1024 + 1);
            if (result.length > 128 * 1024) throw new IOException("bound file too large");
            return result;
        }
    }

    private static JsonNode read(Path file) throws IOException {
        return JSON.readTree(bytes(file));
    }

    private static String text(JsonNode node, String key) {
        return node.path(key).asText("");
    }

    static String portable(Path path) {
        return path.toString().replace('\\', '/');
    }

    static String runtimeIdentity() {
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return "windows:" + new NTSystem().getUserSID();
        }
        return "unix:" + new UnixSystem().getUid();
    }

    static String sha(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void replace(Path file, ObjectNode resources) throws IOException {
        Path temporary = Files.createTempFile(file.getParent(), "resources-", ".tmp");
        try {
            try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(JSON.writeValueAsBytes(resources));
                while (bytes.hasRemaining()) output.write(bytes);
                output.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
