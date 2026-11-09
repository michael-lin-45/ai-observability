package com.observability.process;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.model.SpanEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

import static com.observability.process.ProcessDemoAdmission.Decision.*;
import static org.assertj.core.api.Assertions.assertThat;

class ProcessDemoAdmissionTest {
    private static final String TRACE = "a".repeat(32);
    private static final Instant END = ProcessDemoAdmission.ACCEPTANCE_END;
    private static final Instant START = END.minus(Duration.ofHours(1));
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir Path temporary;
    private Path run;
    private Path resources;
    private Path acceptanceFile;
    private ObjectNode acceptance;
    private String windowSha;
    private final TraceProcessProperties properties = new TraceProcessProperties();
    private final MockEnvironment environment = new MockEnvironment();

    @BeforeEach
    void prepareFixture() throws Exception {
        run = Files.createDirectory(temporary.resolve("test-only-run")).toRealPath();
        Path evidence = Files.createDirectory(run.resolve("evidence"));
        Files.createFile(run.resolve("admission.lock"));
        String db = ProcessDemoAdmission.portable(run.resolve("observability"));
        environment.setProperty("server.address", "127.0.0.1");
        environment.setProperty("spring.datasource.url", "jdbc:h2:file:" + db + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");

        var assets = JSON.createObjectNode().put("runtime_identity", ProcessDemoAdmission.runtimeIdentity())
                .put("storage_identity", Files.getOwner(run).getName())
                .put("db_path", db + ".mv.db").put("source_artifact_paths", ProcessDemoAdmission.portable(evidence));
        var window = JSON.createObjectNode().put("decision_id", ProcessDemoAdmission.DECISION)
                .put("run_id", "test-only-run").put("run_directory", ProcessDemoAdmission.portable(run))
                .put("acceptance_expires_at", END.toString()).put("decided_at", START.toString());
        window.set("asset_custodians", assets);
        window.putObject("model_roles").put("test_role", "test-only");
        byte[] windowBytes = JSON.writeValueAsBytes(window);
        windowSha = ProcessDemoAdmission.sha(windowBytes);
        Files.write(run.resolve("window.json"), windowBytes);

        var manifest = JSON.createObjectNode().put("run_id", "test-only-run")
                .put("data_classification", "SYNTHETIC_ONLY").put("transport", "LOOPBACK_ISOLATED")
                .put("window_sha256", windowSha);
        manifest.set("model_roles", window.get("model_roles"));
        manifest.putArray("cases").addObject().put("name", "wealth-recommend").put("trace_id", TRACE)
                .put("input_sha256", "a".repeat(64)).put("account_source", "SYNTHETIC_FIXTURE");
        byte[] manifestBytes = JSON.writeValueAsBytes(manifest);
        Files.write(run.resolve("data-manifest.json"), manifestBytes);

        acceptance = JSON.createObjectNode()
                .put("decision_id", ProcessDemoAdmission.DECISION).put("decision", "ACCEPTED_CONDITIONAL")
                .put("activation_status", "READY").put("run_id_binding", "test-only-run")
                .put("started_at", START.toString()).put("acceptance_expires_at", END.toString())
                .put("data_manifest_sha", ProcessDemoAdmission.sha(manifestBytes)).put("window_sha256", windowSha);
        acceptance.putObject("acceptor_identity").put("kind", "AI_AGENT").put("name", "Codex");
        acceptance.putObject("scope").put("max_runs", 1).put("max_duration_hours", 24)
                .put("data_classification", "SYNTHETIC_ONLY").put("database", "NEW_ISOLATED_ONLY");
        acceptance.set("asset_custodians", assets);
        acceptanceFile = run.resolve("acceptance.json");
        resources = run.resolve("resources.json");
        properties.setEnabled(true);
        properties.setP0Directory(run.toString());
        bind();
    }

    @Test
    void reservesBeforeWriteAndKeepsCountsAfterReconstructionAndRetry() throws Exception {
        List<SpanEntity> first = List.of(span(TRACE, 1), span(TRACE, 2));
        assertThat(at(START).reserve(first)).isEqualTo(READY);
        assertThat(at(START.plusSeconds(1)).reserve(first)).isEqualTo(READY);
        assertThat(at(START.plusSeconds(2)).reserve(List.of(span(TRACE, 3)))).isEqualTo(READY);
        assertThat(JSON.readTree(resources.toFile()).path("accepted_process_span_count").asInt()).isEqualTo(3);
        Files.delete(resources);
        assertThat(at(START.plusSeconds(3)).reserve(first)).isEqualTo(RECORD_TAMPERED);
    }

    @Test
    void deniesUnknownInputsAndOverBudgetBatchWithoutPartialReservation() throws Exception {
        assertThat(at(START).reserve(List.of(span("b".repeat(32), 1)))).isEqualTo(DATA_NOT_SYNTHETIC);
        assertThat(at(START).reserve(IntStream.rangeClosed(1, 17).mapToObj(id -> span(TRACE, id)).toList()))
                .isEqualTo(CAPACITY_GUARD_ACTIVE);
        assertThat(JSON.readTree(resources.toFile()).path("accepted_process_span_count").asInt()).isZero();
    }

    @Test
    void finalizedRunCannotResumeWritesAndDoesNotHideExistingRecords() throws Exception {
        assertThat(at(START).reserve(List.of(span(TRACE, 1)))).isEqualTo(READY);
        var ledger = (ObjectNode) JSON.readTree(resources.toFile());
        ledger.put("closed_at", START.plusSeconds(1).toString());
        JSON.writeValue(resources.toFile(), ledger);
        assertThat(at(START.plusSeconds(2)).reserve(List.of(span(TRACE, 2)))).isEqualTo(RUN_SCOPE_MISMATCH);
        assertThat(at(START.plusSeconds(2)).hides(TRACE)).isFalse();
    }

    @Test
    void expiryAtEqualityStopsWritesAndLeavesReadExpiryIndependent() {
        assertThat(at(END.minusMillis(1)).reserve(List.of())).isEqualTo(READY);
        assertThat(at(END).reserve(List.of())).isEqualTo(ACCEPTANCE_EXPIRED);
        assertThat(at(END.plusMillis(1)).reserve(List.of())).isEqualTo(ACCEPTANCE_EXPIRED);
        assertThat(at(END).hides(TRACE)).isFalse();
    }

    @Test
    void rejectsUnboundWrongIdentityWrongDatabaseAndTamperedOriginal() throws Exception {
        properties.setP0Directory(null);
        assertThat(at(START).reserve(List.of())).isEqualTo(P0_UNBOUND);
        properties.setP0Directory(run.toString());
        environment.setProperty("spring.datasource.url", "jdbc:h2:mem:foreign");
        assertThat(at(START).reserve(List.of())).isEqualTo(RUN_SCOPE_MISMATCH);
        String db = ProcessDemoAdmission.portable(run.resolve("observability"));
        environment.setProperty("spring.datasource.url", "jdbc:h2:file:" + db + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        acceptance.withObject("asset_custodians").put("runtime_identity", "UNBOUND");
        bind();
        assertThat(at(START).reserve(List.of())).isEqualTo(RUN_SCOPE_MISMATCH);
        Files.writeString(acceptanceFile, "{}");
        assertThat(at(START).reserve(List.of())).isEqualTo(RECORD_TAMPERED);
    }

    @Test
    void rejectsSecondRunAgainstExistingDecisionBindingAndChangedManifest() throws Exception {
        Path original = temporary.resolve(ProcessDemoAdmission.DECISION + ".json");
        var binding = (ObjectNode) JSON.readTree(original.toFile());
        binding.put("run_id", "different-run");
        JSON.writeValue(original.toFile(), binding);
        assertThat(at(START).reserve(List.of())).isEqualTo(RUN_SCOPE_MISMATCH);
        bind();
        Files.writeString(run.resolve("data-manifest.json"), "{}");
        assertThat(at(START).reserve(List.of())).isEqualTo(RECORD_TAMPERED);
    }

    @Test
    void incidentStopsWritesAndHidesOnlyAffectedTrace() throws Exception {
        var incident = JSON.createObjectNode();
        incident.putArray("affected_trace_ids").add(TRACE);
        JSON.writeValue(run.resolve("invalidated.json").toFile(), incident);
        assertThat(at(START).reserve(List.of())).isEqualTo(ACCEPTANCE_INVALIDATED);
        assertThat(at(START).hides(TRACE)).isTrue();
        assertThat(at(START).hides("b".repeat(32))).isFalse();
    }

    @Test
    void rejectsOldDecisionWrongExpiryAndTamperedWindow() throws Exception {
        acceptance.put("decision_id", "D02-PROCESS-DEMO-1108");
        bind();
        assertThat(at(START).reserve(List.of())).isEqualTo(RUN_SCOPE_MISMATCH);
        acceptance.put("decision_id", "D02-PROCESS-DEMO-1109-A1");
        bind();
        assertThat(at(START).reserve(List.of())).isEqualTo(RUN_SCOPE_MISMATCH);
        acceptance.put("decision_id", ProcessDemoAdmission.DECISION);
        acceptance.put("acceptance_expires_at", END.plusSeconds(1).toString());
        bind();
        assertThat(at(START).reserve(List.of())).isEqualTo(RUN_SCOPE_MISMATCH);
        Files.writeString(run.resolve("window.json"), "{}");
        assertThat(at(START).reserve(List.of())).isEqualTo(RECORD_TAMPERED);
    }

    private ProcessDemoAdmission at(Instant now) {
        return new ProcessDemoAdmission(properties, environment, Clock.fixed(now, ZoneOffset.UTC), windowSha);
    }

    private static SpanEntity span(String trace, int id) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(trace);
        span.setSpanId(String.format("%016x", id));
        return span;
    }

    private void bind() throws Exception {
        byte[] bytes = JSON.writeValueAsBytes(acceptance);
        String sha = ProcessDemoAdmission.sha(bytes);
        Files.write(acceptanceFile, bytes);
        properties.setP0AcceptanceSha256(sha);
        JSON.writeValue(temporary.resolve(ProcessDemoAdmission.DECISION + ".json").toFile(),
                JSON.createObjectNode().put("run_id", "test-only-run").put("acceptance_record_sha", sha)
                        .put("started_at", START.toString()).put("window_sha256", windowSha));
        var ledger = JSON.createObjectNode().put("run_id", "test-only-run")
                .put("acceptance_record_id", ProcessDemoAdmission.DECISION).put("acceptance_record_sha", sha)
                .put("started_at", START.toString()).put("deadline", END.toString())
                .put("acceptance_expires_at", END.toString()).put("data_classification", "SYNTHETIC_ONLY")
                .put("db_path", acceptance.path("asset_custodians").path("db_path").asText())
                .put("data_manifest_sha", acceptance.path("data_manifest_sha").asText())
                .put("trace_limit", 50).put("process_span_limit_per_trace", 16)
                .put("ingest_max_uncompressed_bytes", 1048576).put("ingest_max_concurrency", 2)
                .put("payload_budget_bytes", 13107200).put("directory_quota_bytes", 1073741824)
                .put("reserve_bytes", 2147483648L).put("baseline_directory_bytes", 0)
                .put("backup_count", 0).put("accepted_trace_count", 0).put("accepted_process_span_count", 0);
        ledger.set("asset_custodians", acceptance.get("asset_custodians"));
        ledger.putObject("reserved_spans");
        JSON.writeValue(resources.toFile(), ledger);
    }
}
