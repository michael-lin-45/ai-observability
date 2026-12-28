package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.controller.GraphDefinitionQueryController;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.IngestServicePrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DifyNativeManifestTest {
    private static final String SYSTEM = "df-a";
    private static final String TENANT = "e50503c2-8b5f-41a3-8d00-31c74a4d9f16";
    private static final String APP = "5b8edda1-2add-4605-a26f-fdb8e145722a";
    private static final String RELEASE = "a2223feb-ce27-4188-903c-629c33836bbe";
    private static final String HISTORY = "85c9faa5-d32e-4a93-aeeb-ec439dc3cd49";
    private static final String GRAPH = "df-current";
    private static final String OLD_GRAPH = "https-obs-live";
    private static final String VERSION = "2026-12-28 10:17:34.619267";
    private static final String SERVICE = "dify-native-export";
    private static final String REGISTRATION = "fixture";
    private static final DifySourceDomain CURRENT = new DifySourceDomain(TENANT, APP, RELEASE);
    private static final DifySourceDomain OLD = new DifySourceDomain(TENANT, APP, HISTORY);
    private static final long INITIAL_TIME = 1_800_000_000L;

    @TempDir Path directory;
    private Path file;
    private DifyNativeAdmission admission;
    private final AtomicLong seconds = new AtomicLong(INITIAL_TIME);
    private final AtomicLong ticks = new AtomicLong();
    private final ObjectMapper mapper = new ObjectMapper();
    private final IngestServicePrincipal writer = new IngestServicePrincipal("exporter", Set.of(SYSTEM), "df-agent");

    @BeforeEach
    void configureSecureDirectoryAndSource() throws Exception {
        secureDirectory(directory);
        setUpAdmission();
    }

    static void secureDirectory(Path directory) throws Exception {
        var posix = Files.getFileAttributeView(directory, PosixFileAttributeView.class);
        if (posix != null) {
            posix.setPermissions(Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        } else {
            var acl = Files.getFileAttributeView(directory, AclFileAttributeView.class);
            acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                    .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                    .setPermissions(AclEntryPermission.values()).build()));
        }
    }

    private void setUpAdmission() {
        file = directory.resolve("publications.json");
        var resolver = mock(SystemResolver.class);
        when(resolver.resolveResource(SERVICE, Map.of())).thenReturn(SystemResolution.matched(SYSTEM));
        when(resolver.resolveProducer("df-native")).thenReturn(SystemResolution.matched(SYSTEM));
        when(resolver.resolveProducer("df-agent")).thenReturn(SystemResolution.matched(SYSTEM));
        var clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(ignored -> Instant.ofEpochSecond(seconds.get()));
        // Even configured static pairs have no authority while a manifest is selected.
        admission = new DifyNativeAdmission(resolver,
                String.join(",", SYSTEM, TENANT, APP, RELEASE, REGISTRATION, SERVICE, "-", "-"),
                file.toString(), clock, ticks::get);
    }

    @Test
    void completeSnapshotsReplaceStaticDomainsAndExpireWithoutFallback() throws Exception {
        assertThat(admission.allowsDomain(CURRENT)).isFalse();
        publish(INITIAL_TIME, INITIAL_TIME + 20, current(), history());
        nextPoll();
        assertThat(admission.current(SYSTEM, REGISTRATION)).isTrue();
        assertThat(admission.allowsGraphSource(SYSTEM, CURRENT, VERSION, GRAPH, true)).isTrue();
        assertThat(admission.allowsGraphSource(SYSTEM, CURRENT, VERSION, OLD_GRAPH, false)).isFalse();
        assertThat(admission.allowsGraphSource(SYSTEM, CURRENT, "other-version", GRAPH, false)).isFalse();
        assertThat(admission.allowsGraphSource(SYSTEM, OLD, "old-version", OLD_GRAPH, false)).isTrue();
        assertThat(admission.allowsGraphSource(SYSTEM, OLD, "old-version", OLD_GRAPH, true)).isFalse();
        assertThat(admission.manifestAccess(SYSTEM).allowsGraph(VERSION, GRAPH, false)).isTrue();
        assertThat(admission.manifestAccess("other")).isNull();
        seconds.addAndGet(20);
        assertThat(admission.current(SYSTEM, REGISTRATION)).isFalse();
        assertThat(admission.allowsDomain(CURRENT)).isFalse();
    }

    @Test
    void monotonicGenerationRejectsRolledBackAndMutatedSnapshots() throws Exception {
        publish(INITIAL_TIME, INITIAL_TIME + 600, current());
        var approved = admission.manifestAccess(SYSTEM);
        assertThat(approved.allowsDomain(CURRENT)).isTrue();

        publish(INITIAL_TIME, INITIAL_TIME + 600, history());
        nextPoll();
        assertThat(admission.allowsDomain(OLD)).isFalse();
        assertThat(admission.allowsDomain(CURRENT)).isFalse();

        publish(INITIAL_TIME + 1, INITIAL_TIME + 600, history());
        seconds.incrementAndGet();
        nextPoll();
        assertThat(admission.allowsDomain(OLD)).isTrue();
        assertThat(admission.allowsDomain(CURRENT)).isFalse();

        publish(INITIAL_TIME, INITIAL_TIME + 600, current());
        nextPoll();
        assertThat(admission.allowsDomain(CURRENT)).isFalse();
        assertThat(admission.allowsDomain(OLD)).isFalse();

        Files.writeString(file, "invalid");
        nextPoll();
        assertThat(admission.allowsDomain(CURRENT)).isFalse();
        // A failed load cannot overwrite the previously accepted generation barrier.
        publish(INITIAL_TIME, INITIAL_TIME + 600, current());
        nextPoll();
        assertThat(admission.allowsDomain(CURRENT)).isFalse();
    }

    @Test
    void malformedFieldsAndDuplicatePublicationsFailClosed() throws Exception {
        String valid = json(INITIAL_TIME, INITIAL_TIME + 600, current(), history());
        for (String malformed : List.of(
                valid.replace("\"schema\":1", "\"schema\":1,\"schema\":1"),
                valid.replace("\"schema\":1", "\"schema\":\"1\""),
                valid.replace("\"schema\":1", "\"schema\":1,\"extra\":false"),
                valid.replace("\"app\":\"" + APP + "\"", "\"app\":\"*\""),
                valid.replace("\"registration\":\"fixture\"", "\"registration\":\"elsewhere\""),
                valid.replace("\"expiresAt\":" + (INITIAL_TIME + 600), "\"expiresAt\":" + (INITIAL_TIME + 601)),
                valid + "{}",
                json(INITIAL_TIME, INITIAL_TIME + 600, current(), current()),
                json(INITIAL_TIME, INITIAL_TIME + 600, current(), history().replace("false", "true")),
                json(INITIAL_TIME + 1, INITIAL_TIME + 600, current()),
                " ".repeat(256 * 1024 + 1))) {
            Files.writeString(file, malformed);
            nextPoll();
            assertThat(admission.allowsDomain(CURRENT)).isFalse();
        }
        Files.writeString(file, valid);
        nextPoll();
        assertThat(admission.allowsDomain(CURRENT)).isTrue();
    }

    @Test
    void historicalPublicationReadsButRejectsAllGraphWrites() throws Exception {
        publish(INITIAL_TIME, INITIAL_TIME + 600, history());
        var directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM, "dify", Set.of(), null, "ACTIVE")));
        var topologyRepository = mock(GraphTopologyRepository.class);
        var bindings = mock(GraphRunBindingRepository.class);
        var executions = mock(GraphRunExecutionRepository.class);
        var coordinator = mock(IngestMutationCoordinator.class);
        when(coordinator.execute(eq("run"), eq(SYSTEM), eq("old-run"), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(3)).get());
        var runs = new GraphRunIngestService(topologyRepository, bindings, executions, directory, coordinator);
        ReflectionTestUtils.setField(runs, "difyNativeAdmission", admission);
        var topologyService = new GraphTopologyIngestService(topologyRepository, directory, mapper);
        ReflectionTestUtils.setField(topologyService, "difyNativeAdmission", admission);

        String raw = """
                {"graphId":"https-obs-live","nodes":[{"id":"start"}],"edges":[]}
                """;
        String hash = CanonicalJson.sha256Hex(raw);
        var topology = new GraphTopology();
        topology.setTopologySource("workflow_snapshot");
        topology.setDefinitionJson(raw);
        topology.setDifyWorkflowVersion("old-version");
        when(topologyRepository.findBySystemKeyAndGraphIdAndContentHash(SYSTEM, OLD_GRAPH, hash))
                .thenReturn(Optional.of(topology));
        var stored = new GraphRunBinding();
        stored.setGraphId(OLD_GRAPH);
        stored.setDifyWorkflowVersion("old-version");
        stored.bindSourceDomain(OLD);
        when(bindings.findBySystemKeyAndRunId(SYSTEM, "old-run")).thenReturn(Optional.of(stored));

        var scopes = mock(SystemScopeService.class);
        var reader = mock(CurrentUserPrincipal.class);
        when(scopes.visibleSystemKeys(reader, PermissionCodes.OBS_TRACE_READ)).thenReturn(Set.of(SYSTEM));
        var definitions = new GraphDefinitionQueryController(topologyRepository, scopes, mapper);
        ReflectionTestUtils.setField(definitions, "difyNativeAdmission", admission);
        assertThat(definitions.get(SYSTEM, OLD_GRAPH, hash, reader).getStatusCode().value()).isEqualTo(200);
        assertThat(runs.lookup(writer, SYSTEM, "old-run")).isPresent();

        assertDenied(() -> topologyService.publish(writer, SYSTEM, OLD_GRAPH, "workflow_snapshot",
                "old-version", mapper.readTree(raw)));
        assertDenied(() -> runs.submit(writer, SYSTEM, OLD_GRAPH, "old-run", hash, "old-version",
                Instant.EPOCH, 1, List.of(new GraphRunIngestService.ExecutionInput("ex", "start", null, 0)),
                "succeeded", OLD));
        assertDenied(() -> runs.submit(writer, SYSTEM, OLD_GRAPH, "old-run", hash, "old-version",
                Instant.EPOCH, 1, List.of()));
        verify(executions).findBySystemKeyAndRunIdOrderByStepIndexAsc(SYSTEM, "old-run");
        verifyNoMoreInteractions(executions);

        publish(INITIAL_TIME + 1, INITIAL_TIME + 600);
        seconds.incrementAndGet();
        nextPoll();
        assertThat(definitions.get(SYSTEM, OLD_GRAPH, hash, reader).getStatusCode().value()).isEqualTo(404);
        assertThat(runs.lookup(writer, SYSTEM, "old-run")).isEmpty();
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(GraphIngestRejected.class,
                failure -> assertThat(failure.code()).isEqualTo("DIFY_SOURCE_DOMAIN_DENIED"));
    }

    private static String current() {
        return entry(RELEASE, VERSION, GRAPH, true);
    }

    private static String history() {
        return entry(HISTORY, "old-version", OLD_GRAPH, false);
    }

    private static String entry(String release, String version, String graph, boolean writable) {
        return """
                {"app":"%s","release":"%s","version":"%s","graphId":"%s","writable":%s}
                """.formatted(APP, release, version, graph, writable);
    }

    private static String json(long issued, long expires, String... publications) {
        return """
                {"schema":1,"system":"%s","tenant":"%s","registration":"%s",
                 "generatedAt":%d,"expiresAt":%d,"publications":[%s]}
                """.formatted(SYSTEM, TENANT, REGISTRATION, issued, expires, String.join(",", publications));
    }

    private void publish(long issued, long expires, String... publications) throws Exception {
        Files.writeString(file, json(issued, expires, publications));
    }

    private void nextPoll() {
        ticks.addAndGet(1_000_000_000L);
    }
}
