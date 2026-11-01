import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.HttpSessionEventTransport;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.InputTurnBoundaryFactory;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.SessionEventOutbox;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.SessionEventTransport;
import com.openjiuwen.service.spec.dto.QueryResponse;
import com.openjiuwen.service.spec.dto.ServeRequest;
import com.openjiuwen.service.spec.spi.ServeRootResult;
import com.openjiuwen.service.spec.spi.ServeRootState;
import java.net.URI;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test-only child JVM. Compile with the sealed S classpath, never the W backend classpath.
 * Arguments name one owned ephemeral properties file, never a token or source/historical DB.
 * Positive payloads come exclusively from the public production settlement APIs.
 */
public final class SessionOutboxWorkerCarrier {
    private static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final Set<String> OUTBOX_COLUMNS = Set.of("event_id", "session_id", "sequence_no", "event_json",
            "status", "attempt", "created_at", "next_attempt_at", "lease_until", "last_error");

    public static void main(String[] args) {
        try {
            require(args.length == 1, "ONE_OWNED_CONFIG_REQUIRED");
            var config = new Properties();
            try (var input = Files.newInputStream(Path.of(args[0]))) { config.load(input); }
            Path root = Path.of(required(config, "ownedRoot")).toAbsolutePath().normalize().toRealPath();
            Path db = owned(root, required(config, "database"));
            Path receipt = owned(root, required(config, "receipt"));
            require(!Files.exists(receipt), "NEW_RECEIPT_REQUIRED");
            Map<String,String> artifacts = boundArtifacts(config);
            var result = new LinkedHashMap<String,Object>();
            result.put("pid", ProcessHandle.current().pid());
            result.put("mode", required(config, "mode"));
            result.put("classOrigins", classOrigins(artifacts));
            String mode = required(config, "mode");
            switch (mode) {
                case "prepare11", "prepare10" -> prepare(config, db, mode, result);
                case "send" -> send(config, db, result);
                case "send-approved-entry" -> send(config, db, result, mode);
                case "observe-retryable", "retry-existing" -> send(config, db, result, mode);
                case "inspect" -> result.put("snapshot", snapshot(db));
                case "inspect-wal" -> result.put("snapshot", snapshot(db, false));
                case "halt-before-http", "halt-after-accepted" -> haltOwnedWorker(config, root, db, result, artifacts, mode);
                case "recover-inflight" -> recoverInflight(config, db, result);
                case "hold-single-step" -> holdSingleStep(config,root,db,result,artifacts);
                case "corrupt-schema" -> corruptOwnedNegativeFixture(config, db, result);
                case "block-for-interruption-test" -> blockForInterruptionControl(config, root);
                default -> throw new IllegalArgumentException("UNKNOWN_CARRIER_MODE");
            }
            require(boundArtifacts(config).equals(artifacts), "ARTIFACTS_CHANGED");
            Files.write(receipt, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(result), StandardOpenOption.CREATE_NEW);
            System.out.println("OWNED_SESSION_WORKER_CARRIER_COMPLETE");
        } catch (Throwable failed) {
            // No exception text/stack, config, payload or environment can leak into the child log.
            System.err.println("OWNED_SESSION_WORKER_CARRIER_FAILED:" + failed.getClass().getSimpleName());
            System.exit(1);
        }
    }

    /** Explicit test fixture only: no worker, HTTP or database; parent must terminate this process. */
    private static void blockForInterruptionControl(Properties config, Path root) throws Exception {
        Path ready = owned(root, required(config, "ready"));
        Path staging = owned(root, ready.getFileName() + ".staging");
        require(!Files.exists(ready) && !Files.exists(staging), "NEW_READY_BARRIER_REQUIRED");
        Files.write(staging, JSON.writeValueAsBytes(Map.of("pid", ProcessHandle.current().pid(),
                "parentPid", ProcessHandle.current().parent().orElseThrow().pid(), "mode", "BLOCKING_OWNED_TEST_CHILD")), StandardOpenOption.CREATE_NEW);
        Files.move(staging, ready, StandardCopyOption.ATOMIC_MOVE);
        new java.util.concurrent.CountDownLatch(1).await();
        throw new IllegalStateException("BLOCKING_TEST_CHILD_MUST_NOT_COMPLETE_NATURALLY");
    }

    private static void prepare(Properties config, Path db, String mode, Map<String,Object> result) throws Exception {
        require(!Files.exists(db), "NEW_PREPARE_DATABASE_REQUIRED");
        Clock clock = Clock.systemUTC();
        var transport = http(config);
        String producer = required(config, "producer"), session = required(config, "session"), event;
        try (var outbox = new SessionEventOutbox(db, producer, transport, clock,
                Duration.ofSeconds(60), Duration.ofSeconds(60), false, Duration.ofMillis(50), 1)) {
            if (mode.equals("prepare11")) {
                var request = new ServeRequest();
                request.setConversationId(session);
                request.setMessages(List.of(Map.of("role", "user", "content", "owned W3 synthetic input")));
                var boundary = new InputTurnBoundaryFactory(producer, outbox, clock).open(request);
                request.setInputTurnContext(boundary);
                var completed = new ServeRootResult(ServeRootState.COMPLETED,
                        new QueryResponse(Map.of("content", "owned W3 synthetic output"), session), null);
                var first = boundary.finishDurably(completed);
                var second = boundary.finishDurably(completed);
                require(first.equals(second), "SETTLEMENT_RETRY_CHANGED_IDENTITY");
                event = first.eventId();
                require(first.sequence() == 1, "PREPARE_SEQUENCE_ONE_REQUIRED");
                result.put("settlementRetriedSameIdentity", true);
            } else {
                event = outbox.publishTerminal(session, null, true, 7,
                        Map.of("input_summary", "owned legacy synthetic input", "output_summary", "owned legacy synthetic output"));
            }
        }
        Map<String,Object> state = snapshot(db);
        Map<String,Object> row = onlyRow(state);
        require(event.equals(row.get("event_id")) && "PENDING".equals(row.get("status")), "PREPARE_DURABLE_ROW_MISMATCH");
        require(number(row, "attempt") == 0 && number(row, "lease_until") == 0, "PREPARE_LIFECYCLE_MISMATCH");
        result.put("snapshot", state);
    }

    private static void send(Properties config, Path db, Map<String,Object> result) throws Exception {
        send(config, db, result, "send");
    }

    private static void send(Properties config, Path db, Map<String,Object> result, String mode) throws Exception {
        require(Files.isRegularFile(db), "EXISTING_OWNED_DATABASE_REQUIRED");
        Map<String,Object> before = snapshot(db);
        boolean approved = "send-approved-entry".equals(mode);
        Map<String,Object> row = approved ? approvedRow(config, db, before) : onlyRow(before);
        String event = required(config, "eventId"), producer = required(config, "producer");
        String expected = required(config, "expectedStatus");
        boolean retryableObservation = "observe-retryable".equals(mode), retrying = "retry-existing".equals(mode);
        require(retryableObservation ? "PENDING".equals(expected) : Set.of("SENT", "DEAD").contains(expected), "LIFECYCLE_EXPECTATION_REQUIRED");
        // This is a whitelist of the entire copy, not a worker batch-size claim.
        require(event.equals(row.get("event_id")) && "PENDING".equals(row.get("status")), "RUNNABLE_COPY_NOT_EXACT_EVENT");
        long oldAttempt = approved ? number(row, "attempt") : retrying ? 1 : 0;
        require(number(row, "attempt") == oldAttempt && number(row, "lease_until") == 0, "EXACT_PENDING_ATTEMPT_REQUIRED");
        long wallBefore = Clock.systemUTC().millis(), dueAt = number(row, "next_attempt_at"), offsetMs = 0;
        if (retrying) {
            require("INVALID_INGEST_ACK".equals(row.get("last_error")), "EXISTING_RETRY_REASON_REQUIRED");
            require(dueAt > wallBefore, "RETRY_CLOCK_CONTROL_WINDOW_ELAPSED");
            offsetMs = Math.subtractExact(Math.addExact(dueAt, 1000), wallBefore);
            require(offsetMs > 0 && offsetMs <= Duration.ofHours(1).toMillis(), "OWNED_RETRY_CLOCK_OFFSET_OUT_OF_RANGE");
        } else require(dueAt <= wallBefore, "PENDING_EVENT_NOT_DUE");
        Clock clock = Clock.offset(Clock.systemUTC(), Duration.ofMillis(offsetMs));
        long injectedBefore = clock.millis();
        require(dueAt <= injectedBefore, "INJECTED_CLOCK_MUST_REACH_DUE_TIME");
        JsonNode payload = JSON.readTree((String)row.get("event_json"));
        require(event.equals(payload.path("event_id").asText()) && producer.equals(payload.path("producer").asText())
                && row.get("session_id").equals(payload.path("session_id").asText())
                && number(row, "sequence_no") == payload.path("sequence").asLong(), "FROZEN_ENVELOPE_IDENTITY_MISMATCH");
        List<Map<String,Object>> calls = new CopyOnWriteArrayList<>();
        var realHttp = http(config);
        SessionEventTransport observed = (id, owner, body) -> {
            require(Thread.currentThread().getName().equals("openjiuwen-session-event-outbox"), "ORIGINAL_BACKGROUND_THREAD_REQUIRED");
            require(event.equals(id) && producer.equals(owner) && row.get("event_json").equals(body), "TRANSPORT_CHANGED_ENVELOPE");
            var actual = realHttp.deliver(id, owner, body);
            var evidence = new LinkedHashMap<String,Object>();
            evidence.put("thread", Thread.currentThread().getName());
            evidence.put("threadId", Thread.currentThread().getId());
            evidence.put("disposition", actual.disposition().name());
            evidence.put("acknowledgedEventId", actual.acknowledgedEventId());
            evidence.put("reason", actual.reason());
            calls.add(evidence);
            return actual; // No fixture receipt is ever fabricated or substituted.
        };
        Duration retryDelay = retryableObservation || retrying ? Duration.ofMinutes(5) : Duration.ofSeconds(60);
        try (var outbox = new SessionEventOutbox(db, producer, observed, clock,
                retryDelay, retryDelay, true, Duration.ofMillis(50), 1)) {
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            boolean terminal = false;
            while (System.nanoTime() < deadline) {
                Map<String,Object> current = approved ? eventRow(snapshot(db, false), event) : onlyRow(snapshot(db, false));
                if (retryableObservation && "PENDING".equals(current.get("status")) && number(current, "attempt") == oldAttempt + 1) {
                    require("INVALID_INGEST_ACK".equals(current.get("last_error")) && number(current, "lease_until") == 0
                            && number(current, "next_attempt_at") > clock.millis(), "RETRYABLE_PERSISTED_LIFECYCLE_MISMATCH");
                    terminal = true; // A durable retryable observation, not a terminal delivery claim.
                    break;
                }
                if (Set.of("SENT", "DEAD").contains(current.get("status"))) {
                    require(expected.equals(current.get("status")), "UNEXPECTED_TERMINAL_STATUS");
                    terminal = true;
                    break;
                }
                Thread.sleep(25);
            }
            require(terminal, "WORKER_TERMINAL_TIMEOUT");
        }
        require(calls.size() == 1, "EXACT_ONE_ACTUAL_HTTP_CALL_REQUIRED");
        Map<String,Object> after = snapshot(db);
        Map<String,Object> finalRow = approved ? eventRow(after, event) : onlyRow(after);
        require(expected.equals(finalRow.get("status")), "CLOSED_WORKER_TERMINAL_MISMATCH");
        require(number(finalRow, "attempt") == oldAttempt + 1, "EXACT_NEXT_ATTEMPT_REQUIRED");
        if (approved) {
            require(before.get("schema").equals(after.get("schema")) && before.get("columns").equals(after.get("columns"))
                    && before.get("sequenceRows").equals(after.get("sequenceRows")), "NON_TARGET_SCHEMA_OR_SEQUENCE_CHANGED");
            @SuppressWarnings("unchecked") var oldRows = (List<Map<String,Object>>)before.get("rows");
            @SuppressWarnings("unchecked") var newRows = (List<Map<String,Object>>)after.get("rows");
            require(oldRows.size() == newRows.size(), "ROW_CARDINALITY_CHANGED");
            for (Map<String,Object> previous : oldRows) {
                var current = new LinkedHashMap<>(eventRow(after, (String)previous.get("event_id")));
                if (event.equals(previous.get("event_id")))
                    for (String key : List.of("status", "attempt", "next_attempt_at", "lease_until", "last_error")) current.put(key, previous.get(key));
                require(previous.equals(current), "NON_APPROVED_ROW_MUTATION");
            }
            require(number(finalRow,"lease_until") == 0 && finalRow.get("last_error") == null, "APPROVED_SENT_LIFECYCLE");
        }
        if (retryableObservation) require("RETRYABLE".equals(calls.get(0).get("disposition")), "ACTUAL_RETRYABLE_TRANSPORT_REQUIRED");
        if (retrying) require("DUPLICATE".equals(calls.get(0).get("disposition")) && event.equals(calls.get(0).get("acknowledgedEventId")), "ACTUAL_DUPLICATE_ACK_REQUIRED");
        result.put("before", before);
        result.put("snapshot", after);
        result.put("calls", calls);
        result.put("clock", Map.of("wallBefore", wallBefore, "wallAfter", Clock.systemUTC().millis(),
                "dueAt", dueAt, "offsetMs", offsetMs, "injectedBefore", injectedBefore));
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> eventRow(Map<String,Object> state, String event) {
        var rows = ((List<Map<String,Object>>)state.get("rows")).stream().filter(r -> event.equals(r.get("event_id"))).toList();
        require(rows.size() == 1, "EXACT_APPROVED_EVENT_REQUIRED");
        return rows.get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> approvedRow(Properties config, Path db, Map<String,Object> state) throws Exception {
        Path plan = owned(db.getParent().toRealPath(), required(config,"approvedPlan"));
        byte[] raw = Files.readAllBytes(plan);
        require(sha(raw).equals(required(config,"approvedPlanSha256")), "APPROVED_PLAN_SHA");
        JsonNode document = JSON.readTree(raw), entry = document.path("entry");
        require(document.size() == 4 && "outbox-copy-requeue-plan/v1".equals(document.path("version").asText())
                && entry.size() == 13 && "DEAD".equals(entry.path("expectedStatus").asText())
                && "UNSUPPORTED_SCHEMA".equals(entry.path("expectedReason").asText()), "APPROVED_PLAN_SHAPE");
        String event = required(config,"eventId");
        var row = eventRow(state,event);
        require("SENT".equals(required(config,"expectedStatus")) && event.equals(entry.path("eventId").asText())
                && required(config,"producer").equals(entry.path("producer").asText()), "APPROVED_PLAN_IDENTITY");
        require("PENDING".equals(row.get("status")) && row.get("last_error") == null
                && number(row,"attempt") == entry.path("oldAttempt").longValue()
                && number(row,"created_at") == entry.path("oldCreatedAt").longValue()
                && number(row,"next_attempt_at") == entry.path("nowMs").longValue()
                && number(row,"lease_until") == 0 && entry.path("oldAttempt").longValue() == 1,
                "APPROVED_REQUEUED_LIFECYCLE");
        var rows = (List<Map<String,Object>>)state.get("rows");
        require(rows.stream().filter(r -> Set.of("PENDING","IN_FLIGHT").contains(r.get("status"))).count() == 1,
                "NON_APPROVED_RUNNABLE_REJECTED");
        JsonNode payload = JSON.readTree((String)row.get("event_json"));
        require(sha(((String)row.get("event_json")).getBytes(java.nio.charset.StandardCharsets.UTF_8)).equals(entry.path("payloadSha256").asText())
                && row.get("session_id").equals(entry.path("sessionId").asText())
                && number(row,"sequence_no") == entry.path("sequence").longValue()
                && payload.path("turn_id").asText().equals(entry.path("turnId").asText()), "APPROVED_ENVELOPE_MISMATCH");
        return row;
    }

    private static HttpSessionEventTransport http(Properties config) {
        URI endpoint = URI.create(required(config, "endpoint"));
        require("http".equals(endpoint.getScheme()) && "127.0.0.1".equals(endpoint.getHost())
                && endpoint.getPort() > 0 && "/api/v1/sessions/events".equals(endpoint.getPath())
                && endpoint.getRawQuery() == null && endpoint.getFragment() == null && endpoint.getUserInfo() == null,
                "OWNED_LOOPBACK_INGEST_ENDPOINT_REQUIRED");
        return new HttpSessionEventTransport(endpoint, required(config, "token"), Duration.ofSeconds(8), true);
    }

    /** The actual background callback observes its committed claim, then deliberately stops this owned JVM. */
    private static void haltOwnedWorker(Properties config, Path root, Path db, Map<String,Object> result,
                                        Map<String,String> artifacts, String mode) throws Exception {
        Map<String,Object> original = snapshot(db);
        Map<String,Object> row = onlyRow(original);
        String event = required(config,"eventId"), producer = required(config,"producer");
        require("PENDING".equals(row.get("status")) && number(row,"attempt") == 0 && number(row,"lease_until") == 0
                && event.equals(row.get("event_id")), "EXACT_INITIAL_HALT_COPY_REQUIRED");
        require(number(row,"next_attempt_at") <= Clock.systemUTC().millis(), "HALT_COPY_NOT_DUE");
        boolean beforeHttp = mode.equals("halt-before-http");
        String phase = beforeHttp ? "BEFORE_HTTP" : "AFTER_ACCEPTED_BEFORE_FINISH";
        int haltCode = beforeHttp ? 91 : 92;
        Path marker = owned(root,required(config,"marker")), ready = owned(root,required(config,"haltReady"));
        require(!Files.exists(marker) && !Files.exists(ready), "NEW_HALT_ARTIFACTS_REQUIRED");
        var realHttp = http(config);
        SessionEventTransport observed = (id, owner, body) -> {
            require(Thread.currentThread().getName().equals("openjiuwen-session-event-outbox"), "ORIGINAL_BACKGROUND_THREAD_REQUIRED");
            require(event.equals(id) && producer.equals(owner) && row.get("event_json").equals(body), "HALT_TRANSPORT_IDENTITY_MISMATCH");
            try {
                Map<String,Object> claim = snapshot(db,false);
                Map<String,Object> claimed = onlyRow(claim);
                require("IN_FLIGHT".equals(claimed.get("status")) && number(claimed,"attempt") == 1
                        && number(claimed,"lease_until") > 0 && event.equals(claimed.get("event_id"))
                        && body.equals(claimed.get("event_json")), "ACTUAL_COMMITTED_CLAIM_REQUIRED");
                SessionEventTransport.DeliveryReceipt actual = beforeHttp ? null : realHttp.deliver(id,owner,body);
                if (!beforeHttp) require(actual != null && actual.disposition() == SessionEventTransport.Disposition.ACCEPTED
                        && event.equals(actual.acknowledgedEventId()) && actual.reason() == null, "ACTUAL_ACCEPTED_RECEIPT_REQUIRED");
                require(boundArtifacts(config).equals(artifacts), "HALT_ARTIFACTS_CHANGED");
                var evidence = new LinkedHashMap<String,Object>();
                evidence.put("version","owned-session-worker-halt/v1");
                evidence.put("phase",phase); evidence.put("haltCode",haltCode);
                evidence.put("nonce",required(config,"nonce"));
                evidence.put("pid",ProcessHandle.current().pid()); evidence.put("parentPid",ProcessHandle.current().parent().orElseThrow().pid());
                evidence.put("eventId",id); evidence.put("producer",owner);
                evidence.put("bodySha256",sha(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                evidence.put("thread",Thread.currentThread().getName()); evidence.put("httpAttempted",!beforeHttp);
                evidence.put("claim",claim);
                Map<String,Object> actualReceipt = null;
                if (actual != null) {
                    actualReceipt = new LinkedHashMap<>();
                    actualReceipt.put("disposition",actual.disposition().name()); actualReceipt.put("acknowledgedEventId",actual.acknowledgedEventId());
                    actualReceipt.put("reason",actual.reason());
                }
                evidence.put("receipt",actualReceipt);
                evidence.put("classpathManifestSha256",required(config,"classpathManifestSha256"));
                evidence.put("artifacts",artifacts); evidence.put("classOrigins",result.get("classOrigins"));
                byte[] bytes = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(evidence);
                createForced(marker,bytes);
                createForced(ready,JSON.writeValueAsBytes(Map.of("version","owned-session-worker-halt-ready/v1",
                        "nonce",required(config,"nonce"),"pid",ProcessHandle.current().pid(),
                        "parentPid",ProcessHandle.current().parent().orElseThrow().pid(),"phase",phase,"haltCode",haltCode,"markerSha256",sha(bytes))));
                Runtime.getRuntime().halt(haltCode);
                throw new IllegalStateException("OWNED_HALT_MUST_NOT_RETURN");
            } catch (Exception failedObservation) { throw new IllegalStateException("OWNED_HALT_OBSERVATION_FAILED",failedObservation); }
        };
        try (var outbox = new SessionEventOutbox(db,producer,observed,Clock.systemUTC(),Duration.ofMinutes(5),Duration.ofMinutes(5),true,Duration.ofMillis(50),1)) {
            new java.util.concurrent.CountDownLatch(1).await(20,java.util.concurrent.TimeUnit.SECONDS);
            throw new IllegalStateException("OWNED_HALT_DID_NOT_OCCUR");
        }
    }

    /** Separate recovery contract: inspect WAL first; the original constructor expires the lease using its injected Clock. */
    private static void recoverInflight(Properties config, Path db, Map<String,Object> result) throws Exception {
        Map<String,Object> before = snapshot(db,false);
        Map<String,Object> row = onlyRow(before);
        String event = required(config,"eventId"), producer = required(config,"producer");
        require("SENT".equals(required(config,"expectedStatus")) && "IN_FLIGHT".equals(row.get("status"))
                && number(row,"attempt") == 1 && event.equals(row.get("event_id")), "EXACT_INFLIGHT_ONE_REQUIRED");
        long lease = number(row,"lease_until"), wallBefore = Clock.systemUTC().millis();
        require(lease > wallBefore, "INFLIGHT_CLOCK_CONTROL_WINDOW_ELAPSED");
        long offset = Math.subtractExact(Math.addExact(lease,1000),wallBefore);
        require(offset > 0 && offset <= Duration.ofHours(1).toMillis(), "INFLIGHT_CLOCK_OFFSET_OUT_OF_RANGE");
        Clock clock = Clock.offset(Clock.systemUTC(),Duration.ofMillis(offset));
        long injectedBefore = clock.millis();
        require(injectedBefore > lease, "INFLIGHT_RECOVERY_CLOCK_MUST_EXCEED_LEASE");
        var realHttp = http(config);
        List<Map<String,Object>> calls = new CopyOnWriteArrayList<>();
        SessionEventTransport observed = (id,owner,body) -> {
            require(Thread.currentThread().getName().equals("openjiuwen-session-event-outbox"), "ORIGINAL_BACKGROUND_THREAD_REQUIRED");
            require(event.equals(id) && producer.equals(owner) && row.get("event_json").equals(body), "RECOVERY_TRANSPORT_IDENTITY_MISMATCH");
            var actual = realHttp.deliver(id,owner,body);
            var receipt = new LinkedHashMap<String,Object>();
            receipt.put("thread",Thread.currentThread().getName()); receipt.put("disposition",actual.disposition().name());
            receipt.put("acknowledgedEventId",actual.acknowledgedEventId()); receipt.put("reason",actual.reason());
            calls.add(receipt);
            return actual;
        };
        try (var outbox = new SessionEventOutbox(db,producer,observed,clock,Duration.ofMinutes(5),Duration.ofMinutes(5),true,Duration.ofMillis(50),1)) {
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            boolean sent = false;
            while (System.nanoTime() < deadline) {
                Map<String,Object> current = onlyRow(snapshot(db,false));
                if ("SENT".equals(current.get("status"))) { require(number(current,"attempt") == 2,"RECOVERY_ATTEMPT_TWO_REQUIRED"); sent = true; break; }
                require(!"DEAD".equals(current.get("status")), "RECOVERY_UNEXPECTED_DEAD");
                Thread.sleep(25);
            }
            require(sent,"INFLIGHT_RECOVERY_TIMEOUT");
        }
        require(calls.size() == 1 && Set.of("ACCEPTED","DUPLICATE").contains(calls.get(0).get("disposition"))
                && event.equals(calls.get(0).get("acknowledgedEventId")), "GENUINE_RECOVERY_ACK_REQUIRED");
        result.put("before",before); result.put("snapshot",snapshot(db)); result.put("calls",calls);
        result.put("clock",Map.of("leaseUntil",lease,"wallBefore",wallBefore,"wallAfter",Clock.systemUTC().millis(),"offsetMs",offset,"injectedBefore",injectedBefore));
    }

    private static void createForced(Path path, byte[] bytes) throws Exception {
        try (var channel = java.nio.channels.FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
            var buffer = java.nio.ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }

    /** B2 is a public single-step algorithm gate, not the natural background scheduler. */
    private static void holdSingleStep(Properties config, Path root, Path db, Map<String,Object> result, Map<String,String> artifacts) throws Exception {
        String client = required(config,"client"), event = required(config,"eventId"), producer = required(config,"producer");
        require(Set.of("A","B").contains(client),"EXACT_STEP_CLIENT_REQUIRED");
        Map<String,Object> before = snapshot(db,false);
        Map<String,Object> row = onlyRow(before);
        require(event.equals(row.get("event_id")),"STEP_EVENT_MISMATCH");
        long wall = Clock.systemUTC().millis(), offset = 0;
        if (client.equals("A")) require("PENDING".equals(row.get("status")) && number(row,"attempt") == 0 && number(row,"lease_until") == 0,"STEP_A_INITIAL_COPY_REQUIRED");
        else {
            long lease = Long.parseLong(required(config,"advancePastLease"));
            require("IN_FLIGHT".equals(row.get("status")) && number(row,"attempt") == 1 && number(row,"lease_until") == lease,"STEP_B_OBSERVED_LEASE_REQUIRED");
            offset = Math.max(1,Math.subtractExact(Math.addExact(lease,1000),wall));
            require(offset <= Duration.ofHours(1).toMillis(),"STEP_CLOCK_OFFSET_OUT_OF_RANGE");
        }
        Clock clock = Clock.offset(Clock.systemUTC(),Duration.ofMillis(offset));
        Map<String,Object> clockEvidence = Map.of("wallBefore",wall,"offsetMs",offset,"injectedBefore",clock.millis(),"oldLease",number(row,"lease_until"));
        var real = http(config);
        Path held = owned(root,required(config,"heldMarker")), heldReady = owned(root,required(config,"heldReady")), heldSignal = owned(root,required(config,"heldSignal"));
        Path release = owned(root,required(config,"release")), releaseSignal = owned(root,required(config,"releaseSignal"));
        Path after = owned(root,required(config,"afterMarker")), afterReady = owned(root,required(config,"afterReady")), afterSignal = owned(root,required(config,"afterSignal"));
        var releasedRealReceipt = new java.util.concurrent.atomic.AtomicBoolean();
        SessionEventTransport observed = (id,owner,body) -> {
            require(event.equals(id) && producer.equals(owner) && row.get("event_json").equals(body),"STEP_IMMUTABLE_ENVELOPE_REQUIRED");
            var actual = real.deliver(id,owner,body);
            require(actual != null && event.equals(actual.acknowledgedEventId()) && actual.reason() == null
                    && actual.disposition() == (client.equals("A") ? SessionEventTransport.Disposition.ACCEPTED : SessionEventTransport.Disposition.DUPLICATE),"ACTUAL_STEP_RECEIPT_REQUIRED");
            try {
                var marker = stepIdentity(config,"HOLDING_REAL_RECEIPT");
                marker.put("claim",snapshot(db,false)); marker.put("clock",clockEvidence);
                marker.put("receipt",Map.of("disposition",actual.disposition().name(),"acknowledgedEventId",actual.acknowledgedEventId()));
                marker.put("artifacts",artifacts); marker.put("classOrigins",result.get("classOrigins"));
                marker.put("bodySha256",sha(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                byte[] bytes = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(marker);
                publishStep(config,"HOLDING_REAL_RECEIPT",held,heldReady,heldSignal,bytes);
                awaitStepSignal(releaseSignal,Duration.ofSeconds(90));
                JsonNode permission = JSON.readTree(Files.readAllBytes(release));
                requireStepIdentity(config,permission,"RELEASE_REAL_RECEIPT");
                require(sha(bytes).equals(permission.path("heldMarkerSha256").asText()),"STEP_RELEASE_MARKER_SHA_MISMATCH");
                releasedRealReceipt.set(true);
                return actual; // Preserve this exact real HTTP receipt until the parent releases this client.
            } catch (Exception failedBarrier) { throw new IllegalStateException("OWNED_STEP_BARRIER_FAILED",failedBarrier); }
        };
        try (var outbox = new SessionEventOutbox(db,producer,observed,clock,Duration.ofMinutes(5),Duration.ofMinutes(5),false,Duration.ofMillis(50),1)) {
            int actualReturn = outbox.retryPending(false,1);
            // Save the original call's real outcome BEFORE close and WITHOUT checking the expected fence result.
            Map<String,Object> actualAfter = snapshot(db,false);
            var marker = stepIdentity(config,"AFTER_PUBLIC_FINISH");
            marker.put("publicReturn",actualReturn); marker.put("snapshot",actualAfter); marker.put("outboxClosed",false);
            marker.put("releasedRealReceipt",releasedRealReceipt.get());
            marker.put("artifacts",artifacts); marker.put("classOrigins",result.get("classOrigins"));
            publishStep(config,"AFTER_PUBLIC_FINISH",after,afterReady,afterSignal,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(marker));
            result.put("publicReturn",actualReturn); result.put("afterFinish",actualAfter); result.put("clock",clockEvidence);
        }
    }

    private static Map<String,Object> stepIdentity(Properties config, String phase) {
        var identity = new LinkedHashMap<String,Object>();
        identity.put("version","owned-session-step/v1"); identity.put("phase",phase);
        for (String name : List.of("caseNonce","nonce","client","eventId","producer","classpathManifestSha256")) identity.put(name,required(config,name));
        identity.put("pid",ProcessHandle.current().pid()); identity.put("parentPid",ProcessHandle.current().parent().orElseThrow().pid());
        return identity;
    }
    private static void requireStepIdentity(Properties config, JsonNode value, String phase) {
        require("owned-session-step/v1".equals(value.path("version").asText()) && phase.equals(value.path("phase").asText())
                && value.path("pid").isIntegralNumber() && value.path("pid").asLong() == ProcessHandle.current().pid()
                && value.path("parentPid").asLong() == ProcessHandle.current().parent().orElseThrow().pid(),"STEP_CONTROL_IDENTITY_MISMATCH");
        for (String name : List.of("caseNonce","nonce","client","eventId","producer","classpathManifestSha256"))
            require(value.path(name).isTextual() && required(config,name).equals(value.path(name).asText()),"STEP_CONTROL_BINDING_MISMATCH");
    }
    private static void publishStep(Properties config, String phase, Path marker, Path ready, Path signal, byte[] bytes) throws Exception {
        createForced(marker,bytes);
        var identity = stepIdentity(config,phase); identity.put("markerSha256",sha(bytes));
        createForced(ready,JSON.writeValueAsBytes(identity));
        createForced(signal,new byte[0]); // Notification only; the force-closed JSON above is the authority.
    }
    private static void awaitStepSignal(Path signal, Duration timeout) throws Exception {
        try (var watcher = FileSystems.getDefault().newWatchService()) {
            signal.getParent().register(watcher,StandardWatchEventKinds.ENTRY_CREATE);
            long deadline = System.nanoTime() + timeout.toNanos();
            while (!Files.exists(signal)) {
                long remaining = deadline - System.nanoTime();
                require(remaining > 0,"STEP_RELEASE_DEADLINE_EXCEEDED");
                var key = watcher.poll(remaining,java.util.concurrent.TimeUnit.NANOSECONDS);
                require(key != null,"STEP_RELEASE_DEADLINE_EXCEEDED"); key.pollEvents(); require(key.reset(),"STEP_WATCH_CLOSED");
            }
        }
    }

    /** Deliberately corrupts only an owned copy for the 422 negative leg, never a positive payload. */
    private static void corruptOwnedNegativeFixture(Properties config, Path db, Map<String,Object> result) throws Exception {
        Map<String,Object> before = snapshot(db);
        Map<String,Object> row = onlyRow(before);
        require(required(config, "eventId").equals(row.get("event_id")) && "PENDING".equals(row.get("status")), "NEGATIVE_FIXTURE_TARGET_MISMATCH");
        String previous = (String)row.get("event_json");
        ObjectNode payload = (ObjectNode)JSON.readTree(previous);
        require("1.1".equals(payload.path("schema_version").asText()), "GENUINE_PREPARED_11_REQUIRED");
        payload.put("schema_version", "9.9");
        String replacement = JSON.writeValueAsString(payload);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            connection.setAutoCommit(false);
            try (var update = connection.prepareStatement("UPDATE session_event_outbox SET event_json=? WHERE event_id=? AND event_json=? AND status='PENDING'")) {
                update.setString(1, replacement); update.setString(2, required(config, "eventId")); update.setString(3, previous);
                require(update.executeUpdate() == 1, "NEGATIVE_FIXTURE_EXACT_UPDATE_REQUIRED");
            }
            connection.commit();
        }
        result.put("fixtureOnlyMutation", "schema_version:1.1->9.9");
        result.put("oldPayloadSha256", sha(previous.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        result.put("newPayloadSha256", sha(replacement.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        result.put("snapshot", snapshot(db));
    }

    /** Independent read-only connection; no Outbox constructor, worker, writes, or pending-count oracle. */
    private static Map<String,Object> snapshot(Path db) throws Exception {
        return snapshot(db, true);
    }

    private static Map<String,Object> snapshot(Path db, boolean closed) throws Exception {
        require(Files.isRegularFile(db), "SNAPSHOT_OWNED_DATABASE_REQUIRED");
        if (closed) {
            for (String suffix : List.of("-wal", "-journal")) {
                Path sidecar = Path.of(db + suffix);
                require(!Files.exists(sidecar) || Files.size(sidecar) == 0, "CLOSED_CHECKPOINTED_FIXTURE_REQUIRED");
            }
        }
        // immutable=1 is restricted to process-closed, checkpointed fixtures. Live polling must see WAL commits.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db.toUri() + "?mode=ro" + (closed ? "&immutable=1" : ""))) {
            try (var statement = connection.createStatement()) {
                statement.execute("PRAGMA query_only=ON");
                statement.execute("PRAGMA busy_timeout=5000");
            }
            connection.setAutoCommit(false);
            var state = new LinkedHashMap<String,Object>();
            List<Map<String,Object>> schema = query(connection, "SELECT name,sql FROM sqlite_master WHERE type='table' ORDER BY name");
            require(schema.size() == 2 && Set.of("session_event_outbox", "session_event_sequence").equals(
                    new HashSet<>(schema.stream().map(item -> (String)item.get("name")).toList())), "EXACT_TWO_TABLES_REQUIRED");
            List<Map<String,Object>> columns = query(connection, "PRAGMA table_info(session_event_outbox)");
            require(columns.size() == OUTBOX_COLUMNS.size() && OUTBOX_COLUMNS.equals(
                    new HashSet<>(columns.stream().map(item -> (String)item.get("name")).toList())), "PRODUCTION_OUTBOX_COLUMNS_REQUIRED");
            var allColumns = new LinkedHashMap<String,Object>();
            allColumns.put("session_event_outbox", columns);
            allColumns.put("session_event_sequence", query(connection, "PRAGMA table_info(session_event_sequence)"));
            state.put("schema", schema);
            state.put("columns", allColumns);
            state.put("rows", query(connection, "SELECT * FROM session_event_outbox ORDER BY event_id"));
            state.put("sequenceRows", query(connection, "SELECT * FROM session_event_sequence ORDER BY session_id"));
            connection.commit();
            return state;
        }
    }

    private static List<Map<String,Object>> query(Connection connection, String sql) throws SQLException {
        var result = new ArrayList<Map<String,Object>>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            var metadata = rows.getMetaData();
            while (rows.next()) {
                var row = new LinkedHashMap<String,Object>();
                for (int column = 1; column <= metadata.getColumnCount(); column++) row.put(metadata.getColumnLabel(column), rows.getObject(column));
                result.add(row);
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> onlyRow(Map<String,Object> snapshot) {
        var rows = (List<Map<String,Object>>)snapshot.get("rows");
        var sequences = (List<Map<String,Object>>)snapshot.get("sequenceRows");
        require(rows.size() == 1 && sequences.size() == 1, "EXACT_ONE_OWNED_ROW_AND_SEQUENCE_REQUIRED");
        require(rows.get(0).get("session_id").equals(sequences.get(0).get("session_id"))
                && number(rows.get(0), "sequence_no") == number(sequences.get(0), "last_sequence"), "SEQUENCE_CONSERVATION_REQUIRED");
        return rows.get(0);
    }

    private static Map<String,String> boundArtifacts(Properties config) throws Exception {
        Path manifest = Path.of(required(config, "classpathManifest"));
        byte[] bytes = Files.readAllBytes(manifest);
        require(sha(bytes).equals(required(config, "classpathManifestSha256")), "MANIFEST_SHA_MISMATCH");
        JsonNode spec = JSON.readTree(bytes);
        require(spec.isObject() && spec.size() == 2 && "session-outbox-worker-classpath/v1".equals(spec.path("version").asText())
                && spec.path("classpath").isArray() && !spec.path("classpath").isEmpty(), "MANIFEST_SCHEMA_MISMATCH");
        Map<String,String> artifacts = new LinkedHashMap<>();
        for (JsonNode entry : spec.path("classpath")) {
            require(entry.isObject() && entry.size() == 2 && entry.path("path").isTextual() && entry.path("sha256").isTextual(), "ARTIFACT_SCHEMA_MISMATCH");
            Path path = Path.of(entry.path("path").asText()).toRealPath();
            String actual = sha(Files.readAllBytes(path));
            require(actual.equals(entry.path("sha256").asText()) && artifacts.put(path.toString(), actual) == null, "ARTIFACT_SHA_OR_DUPLICATE_MISMATCH");
        }
        return artifacts;
    }

    private static Map<String,Object> classOrigins(Map<String,String> artifacts) throws Exception {
        var origins = new LinkedHashMap<String,Object>();
        for (Class<?> type : List.of(SessionEventOutbox.class, HttpSessionEventTransport.class, InputTurnBoundaryFactory.class,
                ServeRequest.class, ObjectMapper.class, com.fasterxml.jackson.core.JsonFactory.class,
                io.opentelemetry.api.trace.Span.class, io.opentelemetry.context.Context.class, org.sqlite.JDBC.class)) {
            Path origin = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
            require(artifacts.containsKey(origin.toString()), "UNSEALED_LOADED_CLASS_ORIGIN");
            try (var input = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
                require(input != null, "LOADED_CLASS_BYTES_REQUIRED");
                origins.put(type.getName(), Map.of("artifact", origin.toString(), "artifactSha256", artifacts.get(origin.toString()), "classSha256", sha(input.readAllBytes())));
            }
        }
        return origins;
    }

    private static Path owned(Path root, String raw) throws Exception {
        Path path = Path.of(raw).toAbsolutePath().normalize();
        require(path.startsWith(root) && !path.equals(root) && root.equals(path.getParent().toRealPath()), "OWNED_DIRECT_CHILD_REQUIRED");
        require(!Files.isSymbolicLink(path), "SYMLINK_REJECTED");
        if (Files.exists(path)) require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && !Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isOther(), "REGULAR_OWNED_FILE_REQUIRED");
        return path;
    }
    private static String required(Properties config, String name) {
        String value = config.getProperty(name);
        require(value != null && !value.isBlank(), "REQUIRED_CONFIG_FIELD");
        return value;
    }
    private static long number(Map<String,Object> row, String name) { return ((Number)row.get(name)).longValue(); }
    private static String sha(byte[] data) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
    private static void require(boolean condition, String code) { if (!condition) throw new IllegalStateException(code); }
}
