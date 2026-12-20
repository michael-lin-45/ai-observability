package com.observability.session;

import static com.observability.session.SessionEventIngestOutcome.ACCEPTED;
import static com.observability.session.SessionEventIngestOutcome.DUPLICATE;
import static com.observability.session.SessionEventIngestOutcome.EVENT_CONFLICT;
import static com.observability.session.SessionEventIngestOutcome.SEQUENCE_CONFLICT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.IngestMutationCoordinator;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.security.IngestServicePrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

class SessionReplayScopeGuardTest {
    private static final String PRODUCER = "scope-probe-owner";
    private static final String OWNER = "scope-probe-system";
    private static final String SESSION = "scope-probe-session";
    private static final String OTHER_SYSTEM = "scope-probe-other";

    private final SessionInboxEventRepository inbox = mock(SessionInboxEventRepository.class);
    private final SessionFactEventRepository facts = mock(SessionFactEventRepository.class);
    private final SessionEventQuarantineRepository quarantine = mock(SessionEventQuarantineRepository.class);
    private final SessionMaterializer materializer = mock(SessionMaterializer.class);
    private final SystemResolver directory = mock(SystemResolver.class);
    private final MetricRejectionLedger rejectionLedger = mock(MetricRejectionLedger.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(directory.resolveProducer(PRODUCER)).thenReturn(SystemResolution.matched(OWNER));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0", "1.1"})
    void deniedMachineNeverLooksUpSessionEventFacts(String schema) {
        authenticate(OTHER_SYSTEM);
        var ingest = service(null);
        assertDenied(() -> ingest.ingest(event(schema, 1, "safe summary")));
        verifyNoInteractions(inbox, facts, materializer, quarantine);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0", "1.1"})
    void deniedBatchNeverLooksUpSessionEventFacts(String schema) {
        authenticate(OTHER_SYSTEM);
        var controller = new SessionEventIngestController(service(null), mapper);
        assertDenied(() -> controller.ingestBatch(mapper.valueToTree(List.of(event(schema, 1, "safe summary")))));
        verifyNoInteractions(inbox, facts, materializer, quarantine);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0", "1.1"})
    void ownReplayAndSequenceConflictKeepTheirBatchAcknowledgements(String schema) {
        authenticate(OWNER);
        var original = event(schema, 1, "safe summary");
        var differentEvent = event(schema, 2, "another event");
        var stored = new SessionFactEvent(original, "{\"output_summary\":\"safe summary\"}", Instant.EPOCH);
        stored.assignSystemKey(OWNER);
        when(inbox.existsByProducerAndEventId(PRODUCER, original.eventId())).thenReturn(true);
        when(facts.findByProducerAndEventId(PRODUCER, original.eventId())).thenReturn(Optional.of(stored));
        when(facts.findByProducerAndSessionIdAndSequenceNo(PRODUCER, SESSION, original.sequence()))
                .thenReturn(Optional.of(stored));

        var ingest = service(null);
        assertThat(ingest.ingest(original).outcome()).isEqualTo(DUPLICATE);
        var changed = ingest.ingest(event(schema, 1, "a changed summary"));
        assertThat(changed.outcome()).isEqualTo("1.1".equals(schema) ? EVENT_CONFLICT : DUPLICATE);
        if ("1.1".equals(schema)) {
            assertThat(changed.reasonCode()).isEqualTo("EVENT_CONTENT_CONFLICT");
        }
        assertThat(ingest.ingest(differentEvent).outcome()).isEqualTo(SEQUENCE_CONFLICT);

        var controller = new SessionEventIngestController(ingest, mapper);
        var batch = controller.ingestBatch(mapper.valueToTree(List.of(original, differentEvent)));
        assertThat(batch.getStatusCode().value()).isEqualTo(207);
        var items = mapper.valueToTree(batch.getBody()).path("data").path("results");
        assertThat(items.get(0).path("http_status").asInt()).isEqualTo(200);
        assertThat(items.get(0).path("result").path("code").asText()).isEqualTo("SESSION_EVENT_DUPLICATE");
        assertThat(items.get(1).path("http_status").asInt()).isEqualTo(409);
        assertThat(items.get(1).path("result").path("code").asText()).isEqualTo("SESSION_EVENT_SEQUENCE_CONFLICT");
        verifyNoInteractions(materializer, quarantine);
    }

    @Test
    void directoryFailureCannotTriggerReplayReadsBeforeAuthorization() {
        authenticate(OTHER_SYSTEM);
        var outage = new DataAccessResourceFailureException("directory unavailable");
        when(directory.resolveProducer(PRODUCER)).thenThrow(outage);
        assertThatThrownBy(() -> service(null).ingest(event("1.0", 1, "safe summary"))).isSameAs(outage);
        verifyNoInteractions(inbox, facts, materializer, quarantine);
    }

    @Test
    void coordinatorFailureCannotTriggerReplayReadsBeforeAuthorization() {
        authenticate(OTHER_SYSTEM);
        var outage = new DataAccessResourceFailureException("coordinator unavailable");
        var coordinator = mock(IngestMutationCoordinator.class);
        when(coordinator.execute(any(), any(), any(), any())).thenThrow(outage);
        assertThatThrownBy(() -> service(coordinator).ingest(event("1.1", 1, "safe summary"))).isSameAs(outage);
        verifyNoInteractions(inbox, facts, materializer, quarantine);
    }

    @Test
    void authorizedMutationCanStillClassifyAConcurrentReplay() {
        authenticate(OWNER);
        var original = event("1.1", 1, "safe summary");
        var stored = new SessionFactEvent(original, "{\"output_summary\":\"safe summary\"}", Instant.EPOCH);
        stored.assignSystemKey(OWNER);
        when(inbox.existsByProducerAndEventId(PRODUCER, original.eventId()))
                .thenReturn(false, true);
        when(inbox.saveAndFlush(any())).thenThrow(new org.springframework.dao.DuplicateKeyException("concurrent write"));
        when(facts.findByProducerAndEventId(PRODUCER, original.eventId())).thenReturn(Optional.of(stored));
        assertThat(service(null).ingest(original).outcome()).isEqualTo(DUPLICATE);
        verifyNoInteractions(materializer, quarantine);
    }

    @Test
    void allSystemMachineRejectsUnknownAndAuditsBeforeMaterialization() {
        authenticate(IngestServicePrincipal.ALL_SYSTEMS);
        when(directory.resolveProducer(PRODUCER)).thenReturn(SystemResolution.unregistered());
        var ingest = service(null);
        assertThat(ingest.ingest(event("1.0", 1, "safe summary")).outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        verifyNoInteractions(inbox, facts, materializer, quarantine);
        verify(rejectionLedger).record(SystemResolution.UNKNOWN, PRODUCER, "UNREGISTERED_SYSTEM", null);
    }

    @Test
    void unregisteredInputSchemaStopsBeforeReplayLookup() {
        authenticate(IngestServicePrincipal.ALL_SYSTEMS);
        when(directory.resolveProducer(PRODUCER)).thenReturn(SystemResolution.unregistered());
        var denied = service(null).ingest(event("1.1", 1, "safe summary"));
        assertThat(denied.reasonCode()).isEqualTo("REGISTERED_OWNER_REQUIRED");
        verifyNoInteractions(inbox, facts, materializer, quarantine);
    }

    private SessionEventIngestService service(IngestMutationCoordinator coordinator) {
        return new SessionEventIngestService(inbox, facts, quarantine, materializer, mapper, transactions,
                directory, rejectionLedger, coordinator);
    }

    private static SessionEventIngestRequest event(String schema, long suffix, String summary) {
        return new SessionEventIngestRequest(schema, String.format("%064x", suffix), "TURN_COMPLETED",
                Instant.parse("2026-11-01T00:00:00Z"), PRODUCER, SESSION, "scope-probe-turn", 1L,
                "4bf92f3577b34da6a3ce929d0e0e4736", null, null, null, "COMPLETED", null,
                Map.of("output_summary", summary));
    }

    private static void authenticate(String allowedSystem) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                new IngestServicePrincipal("scope-probe", Set.of(allowedSystem)), null, List.of());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class, denial -> {
            assertThat(denial.getStatusCode().value()).isEqualTo(403);
            assertThat(denial.getReason()).isEqualTo("INGEST_SYSTEM_DENIED");
        });
    }
}
