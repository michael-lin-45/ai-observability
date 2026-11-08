package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Real authorized service + H2 repositories; directory values are explicit fixtures. */
@DataJpaTest(showSql=false, properties={"spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true"})
@Import({TraceQueryService.class, TraceRootFactBindingTest.Beans.class})
class TraceRootFactBindingTest {
    static final String SYSTEM="mobile-bank-jiuwen-java", PRODUCER="mobile-bank-jiuwen-java-e2e";
    static final String ROOT="intent-bank-router", LEAF="transfer-agent", SID="bound-session", TRACE="trace-bound";
    static final Instant AT=Instant.parse("2026-11-01T01:00:00Z");
    static final String PROFILE="""
            {"schemaVersion":1,"systemKey":"mobile-bank-jiuwen-java","rootServiceName":"intent-bank-router",
             "sessionProducer":"mobile-bank-jiuwen-java-e2e","entryProfileId":"consumer-restricted-recovery-v1"}
            """;
    static final Path DIRECTORY, FILE;
    static {
        try {
            DIRECTORY=Files.createTempDirectory("bank-root-fact-binding-"); FILE=DIRECTORY.resolve("profile.json");
            Files.writeString(FILE,PROFILE);
        } catch(Exception error) { throw new ExceptionInInitializerError(error); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) throws Exception {
        registry.add("observability.trace.root-fact-binding.enabled",()->"true");
        registry.add("observability.trace.root-fact-binding.file",()->FILE.toString());
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(FILE)));
        registry.add("observability.trace.root-fact-binding.sha256",()->hash);
    }
    @AfterAll static void removeOwnedFile() throws Exception { Files.deleteIfExists(FILE);Files.deleteIfExists(DIRECTORY); }

    @TestConfiguration(proxyBeanMethods=false)
    @ComponentScan(basePackageClasses=TraceQueryService.class,useDefaultFilters=false,
            includeFilters=@ComponentScan.Filter(type=FilterType.REGEX,
                    pattern="com\\.observability\\.service\\.TraceRootFactBindingConfiguration"))
    static class Beans {
        @Bean ObjectMapper objectMapper(){return new ObjectMapper();}
        @Bean RedisMetricsService redisMetricsService(){return mock(RedisMetricsService.class);}
        @Bean SettingsService settingsService(){return mock(SettingsService.class);}
        @Bean DirectoryFixture directoryFixture(){return new DirectoryFixture();}
    }
    static class DirectoryFixture implements SystemDirectory {
        boolean active=true, registered=true;
        public List<RegisteredSystem> systems(){return List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",
                Set.of(ROOT,LEAF),"demo",active?"ACTIVE":"INACTIVE"));}
        public Optional<String> systemKeyForProducer(String p){return registered && Set.of(PRODUCER,"foreign-source").contains(p)
                ?Optional.of(SYSTEM):Optional.empty();}
    }
    @Autowired TraceQueryService service;
    @Autowired SpanRepository spans;
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired SessionFactEventRepository facts;
    @Autowired DirectoryFixture directory;
    @Autowired EntityManagerFactory factory;
    @Autowired EntityManager entityManager;
    @org.junit.jupiter.api.io.TempDir Path sdkProfiles;
    final ObjectMapper mapper=new ObjectMapper();

    @BeforeEach void setup() {
        directory.active=true;directory.registered=true;
        spans.saveAndFlush(span("root",null,ROOT,"SERVER"));
        spans.saveAndFlush(span("dispatch","root",ROOT,"CLIENT"));
        spans.saveAndFlush(span("leaf","dispatch",LEAF,"SERVER"));
        sessions.saveAndFlush(Session.builder().systemKey(SYSTEM).producer(PRODUCER).sessionId(SID)
                .userId("private-session-user").startTime(AT).build());
    }
    SpanEntity span(String id,String parent,String resource,String kind) {
        SpanEntity s=new SpanEntity();s.setTraceId(TRACE);s.setSpanId(id);s.setParentSpanId(parent);
        s.setSystemKey(SYSTEM);s.setServiceName(resource);s.setKind(kind);
        s.setOperationName("dispatch".equals(id)?"sub_agent.dispatch":"http.request");
        s.setStartTime(AT);s.setEndTime(AT.plusMillis(50));s.setStatusCode("OK");
        s.setAttributes("{\"session.id\":\""+SID+"\",\"session_id\":\""+SID+"\"}");return s;
    }
    void seed(String business,String producer,long sequence,String turnId) throws Exception {
        String eventType="TURN_COMPLETED",status="COMPLETED",schema="1.1";
        Map<String,Object> projection=new LinkedHashMap<>();
        if("WAITING_USER".equals(business)){eventType="TURN_WAITING_USER";status="WAITING_USER";}
        else if("ACTIVE".equals(business)){eventType="TURN_STARTED";status="ACTIVE";schema="1.0";}
        else if(!"MISSING".equals(business)) {
            Map<String,Object> op=new LinkedHashMap<>(Map.of("operation_id","op-1","tool_call_id","call-1","attempt",1,
                    "tool_name","execute_transfer","outcome",business,"result_code",business));
            if("COMPLETED".equals(business)) {
                op.put("code_source","TOOL_STATUS");op.put("receipt_kind","DEMO_SIMULATION_RESULT");
                op.put("receipt",Map.of("amount",100,"currency","CNY","transferId","TR-DEMO"));
            } else if("CANCELLED".equals(business)) {
                op.put("code_source","CONFIRMATION_STATUS");op.put("confirmation_decision","CANCELLED");
            } else {eventType="TURN_FAILED";status="FAILED";op.put("result_code","REMOTE_UNAVAILABLE");op.put("code_source","REMOTE_ERROR_CODE");}
            projection.put("business_result_state","AVAILABLE");projection.put("business_result",Map.of(
                    "schema_version","1","scope","DEMO","summary",business,"operations",List.of(op)));
        }
        SessionFactEvent fact=new SessionFactEvent(new SessionEventIngestRequest(schema,"event-"+producer+sequence,eventType,
                AT,producer,SID,turnId,sequence,TRACE,null,null,null,status,null,projection),mapper.writeValueAsString(projection),AT);
        fact.assignSystemKey(SYSTEM);facts.saveAndFlush(fact);
        turns.saveAndFlush(SessionTurn.builder().systemKey(SYSTEM).producer(producer).sessionId(SID).turnId(turnId)
                .sequenceNo(sequence).turnNumber((int)sequence).traceId(TRACE).status(status.toLowerCase(Locale.ROOT))
                .userMessage("private-turn-input").aiResponse("private-turn-output").timestamp(AT).build());
    }
    com.observability.dto.TraceDetailVO detail(){return service.findTraceDetailForRead(TRACE,new SystemQueryScope(null,Set.of(SYSTEM))).detail();}
    void unknown(){assertThat(detail().getBusinessStatus()).isEqualTo("UNKNOWN");assertThat(detail().getBusinessStatusSource()).isEqualTo("WAITING_SOURCE");}
    SpanEntity find(String id){return spans.findAll().stream().filter(s->id.equals(s.getSpanId())).findFirst().orElseThrow();}

    TraceRootFactBinding sdkBinding() throws Exception {
        Path file=sdkProfiles.resolve("sdk-root-v2.json");
        byte[] bytes=PROFILE.replace("\"schemaVersion\":1","\"schemaVersion\":2")
                .replace("consumer-restricted-recovery-v1","consumer-sdk-root-v2").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(file,bytes);
        return TraceRootFactBinding.load(file.toString(),HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes)),directory,facts,turns,mapper);
    }
    void sdkRoot(String turn) throws Exception {
        var root=find("root");root.setKind("INTERNAL");root.setOperationName("agent.root.sdk_input");
        root.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID,"turn.id",turn)));
        spans.saveAndFlush(root);
    }
    @ParameterizedTest @ValueSource(strings={"FAILED","COMPLETED","CANCELLED","WAITING_USER","ACTIVE"})
    void sdkProfileJoinsOnlyTheExactPersistedInputTurnAndRetainsLegacyIsolation(String state) throws Exception {
        seed(state,PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        var projection=sdkBinding().resolve(TRACE,spans.findAll()).orElseThrow();
        assertThat(projection.businessStatus()).isEqualTo(state);
        assertThat(projection.turnId()).isEqualTo("private-sdk-turn");
        unknown(); // The same SDK shape is still refused by the original SERVER-only deployment.
    }
    @Test void sdkProfileStillSupportsTheOriginalServerEntry() throws Exception {
        seed("COMPLETED",PRODUCER,1,"server-turn");
        assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isPresent();
    }
    @ParameterizedTest @ValueSource(strings={"old-generation","", "another-input"})
    void sdkWrongInputCoordinateCannotBorrowARealCompletedFact(String coordinate) throws Exception {
        seed("COMPLETED",PRODUCER,1,"private-sdk-turn");sdkRoot(coordinate);
        assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @Test void sdkMissingTurnCoordinateCannotBeSuppliedByALeaf() throws Exception {
        seed("COMPLETED",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        var root=find("root");root.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID)));spans.saveAndFlush(root);
        var leaf=find("leaf");leaf.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID,"turn.id","private-sdk-turn")));
        spans.saveAndFlush(leaf);assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"INPUT_REQUIRED","COMPLETED","CANCELLED","funds rolled back"})
    void publicSdkFieldsAndLogsCannotSupplyAPersistedBusinessDecision(String publicDecision) throws Exception {
        sdkRoot("private-sdk-turn");var root=find("root");
        root.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID,"turn.id","private-sdk-turn",
                "business_status",publicDecision,"task.state",publicDecision,"log",publicDecision)));
        spans.saveAndFlush(root);assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"http.request","agent.root.sdk_input.fake","INPUT_REQUIRED"})
    void arbitraryInternalOperationsAreNotSdkAdmission(String operation) throws Exception {
        seed("COMPLETED",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        var root=find("root");root.setOperationName(operation);spans.saveAndFlush(root);
        assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @Test void sdkWaitingSurvivesTimeoutAndStreamLossDiagnostics() throws Exception {
        seed("WAITING_USER",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");var root=find("root");
        root.setStatusCode("ERROR");
        root.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID,"turn.id","private-sdk-turn",
                "diagnostic","stream disconnected after timeout; cancelled")));
        root.setEndTime(AT.plusSeconds(86400));spans.saveAndFlush(root);
        assertThat(sdkBinding().resolve(TRACE,spans.findAll()).orElseThrow().businessStatus()).isEqualTo("WAITING_USER");
        assertThat(facts.findAll()).singleElement().satisfies(f->assertThat(f.getStatus()).isEqualTo("WAITING_USER"));
    }
    @Test void sdkProjectionWithoutReliableFactAndDuplicateFactsRemainMissing() throws Exception {
        seed("COMPLETED",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        seed("COMPLETED",PRODUCER,2,"another-turn");
        assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
        facts.deleteAllInBatch();assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @Test void sdkTechnicalCompletionWithoutTypedBusinessResultRemainsMissing() throws Exception {
        seed("MISSING",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"second-root","broken-parent","duplicate-span","wrong-root-service",
            "foreign-system","foreign-producer","leaf-alias","unregistered-leaf","client-kind","server-disguise"})
    void sdkProfileRetainsAllStructuralAndCrossDomainRejections(String variant) throws Exception {
        seed("COMPLETED",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        var root=find("root");var leaf=find("leaf");
        switch(variant) {
            case "second-root" -> spans.saveAndFlush(span("second",null,ROOT,"SERVER"));
            case "broken-parent" -> {leaf.setParentSpanId("missing");spans.saveAndFlush(leaf);}
            case "duplicate-span" -> spans.saveAndFlush(span("leaf","dispatch",LEAF,"SERVER"));
            case "wrong-root-service" -> {root.setServiceName(LEAF);spans.saveAndFlush(root);}
            case "foreign-system" -> {root.setSystemKey("foreign-system");spans.saveAndFlush(root);}
            case "foreign-producer" -> {
                root.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID,"turn.id","private-sdk-turn",
                        "obs.producer","foreign-source")));spans.saveAndFlush(root);
            }
            case "leaf-alias" -> {leaf.setAttributes("{\"sessionId\":\"foreign-session\"}");spans.saveAndFlush(leaf);}
            case "unregistered-leaf" -> {leaf.setServiceName("unknown-service");spans.saveAndFlush(leaf);}
            case "client-kind" -> {root.setKind("CLIENT");spans.saveAndFlush(root);}
            case "server-disguise" -> {root.setKind("SERVER");spans.saveAndFlush(root);}
            default -> throw new AssertionError("unknown negative fixture");
        }
        assertThat(sdkBinding().resolve(TRACE,spans.findAll())).isEmpty();
    }
    @Test void sdkAuthorizedQueryProjectsOnlyBusinessStatusAndKeepsCompletenessIndependent() throws Exception {
        seed("COMPLETED",PRODUCER,1,"private-sdk-turn");sdkRoot("private-sdk-turn");
        Object original=org.springframework.test.util.ReflectionTestUtils.getField(service,"traceRootFactBinding");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(service,"traceRootFactBinding",sdkBinding());
            var d=detail();assertThat(d.getBusinessStatus()).isEqualTo("COMPLETED");
            assertThat(d.getBusinessStatusSource()).isEqualTo("REGISTERED_ROOT_FACT");
            assertThat(d.getTelemetryCompleteness()).isEqualTo("NOT_PROVEN");
            assertThat(d.getStatusCode()).isEqualTo("OK");
            assertThat(d.getInputText()).isNotEqualTo("private-turn-input");
            assertThat(d.getOutputText()).isNotEqualTo("private-turn-output");
            assertThat(service.findTraceDetailForRead(TRACE,new SystemQueryScope(null,Set.of())).isFound()).isFalse();
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(service,"traceRootFactBinding",original);
        }
    }

    @ParameterizedTest @ValueSource(strings={"FAILED","COMPLETED","CANCELLED","WAITING_USER","ACTIVE"})
    void registeredRootProjectsExactFactAcrossLeafWithoutChangingTechnicalOrCompleteness(String state) throws Exception {
        seed(state,PRODUCER,1,"turn-1");var d=detail();
        assertThat(d.getBusinessStatus()).isEqualTo(state);assertThat(d.getBusinessStatusSource()).isEqualTo("REGISTERED_ROOT_FACT");
        assertThat(d.getStatusCode()).isEqualTo("OK");assertThat(d.getTelemetryCompleteness()).isEqualTo("NOT_PROVEN");
        assertThat(d.getFieldEvidence()).containsKey("businessStatus");
        assertThat(d.getUserId()).isNotEqualTo("private-session-user");
        assertThat(d.getInputText()).isNotEqualTo("private-turn-input");assertThat(d.getOutputText()).isNotEqualTo("private-turn-output");
    }
    @Test void anotherProducerWithTheSameSidDoesNotSupplyTheFact() throws Exception {
        seed("COMPLETED","foreign-source",1,"foreign-turn");unknown();
    }
    @Test void explicitBindingDisambiguatesOwnFactWithoutBorrowingForeignFact() throws Exception {
        seed("FAILED",PRODUCER,1,"own-turn");seed("COMPLETED","foreign-source",1,"foreign-turn");
        assertThat(detail().getBusinessStatus()).isEqualTo("FAILED");
    }
    @Test void conflictingRootProducerIsNotOverridden() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var root=find("root");
        root.setAttributes("{\"session.id\":\""+SID+"\",\"obs.producer\":\"foreign-source\"}");spans.saveAndFlush(root);unknown();
    }
    @ParameterizedTest @ValueSource(strings={"foreign-source","foreign-system-producer",""})
    void conflictingExplicitLeafProducerDoesNotAuthorizeTheRootFact(String producer) throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var leaf=find("leaf");
        leaf.setAttributes(mapper.writeValueAsString(Map.of("session.id",SID,"obs.producer",producer)));
        spans.saveAndFlush(leaf);unknown();
    }
    @Test void onlyLeafSidCannotSupplyRootIdentity() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var root=find("root");root.setAttributes("{}");spans.saveAndFlush(root);unknown();
    }
    @Test void conflictingCanonicalRootAliasIsMissingSource() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var root=find("root");root.setAttributes("{\"session.id\":\""+SID+"\",\"session_id\":\"other\"}");spans.saveAndFlush(root);unknown();
    }
    @ParameterizedTest @ValueSource(strings={"session_id","session.id","openjiuwen.session_id","sessionId","conversation_id"})
    void everyKnownLeafSessionAliasMustAgreeWithTheRoot(String alias) throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var leaf=find("leaf");
        Map<String,Object> attrs=new LinkedHashMap<>();attrs.put("session.id",SID);attrs.put(alias,"other-session");
        leaf.setAttributes(mapper.writeValueAsString(attrs));
        spans.saveAndFlush(leaf);unknown();
    }
    @Test void aSecondParentlessRootIsNotGuessedByTimestamp() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");spans.saveAndFlush(span("second",null,LEAF,"SERVER"));unknown();
    }
    @Test void missingParentAndCycleCannotEstablishTheBinding() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var leaf=find("leaf");leaf.setParentSpanId("missing");spans.saveAndFlush(leaf);unknown();
        leaf.setParentSpanId("dispatch");spans.saveAndFlush(leaf);var dispatch=find("dispatch");dispatch.setParentSpanId("leaf");spans.saveAndFlush(dispatch);unknown();
    }
    @Test void exactFactAndTurnSequenceMustAgree() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var turn=turns.findAll().get(0);turn.setSequenceNo(2L);turns.saveAndFlush(turn);unknown();
    }
    @Test void projectionAloneOrMoreThanOneTurnCannotAuthorizeTheJoin() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");facts.deleteAllInBatch();unknown();
        seed("COMPLETED",PRODUCER,2,"turn-2");unknown();
    }
    @Test void anInputCompletionWithoutGovernedBusinessResultStaysUnknown() throws Exception {
        seed("MISSING",PRODUCER,1,"turn-1");unknown();
    }
    @Test void registryRevocationIsRecheckedAfterStartup() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");directory.active=false;unknown();directory.active=true;directory.registered=false;unknown();
    }
    @ParameterizedTest @ValueSource(strings={"", "null", "[]", "{\"session.id\":1}",
            "{\"session.id\":\"wrong\",\"session.id\":\"bound-session\"}",
            "{\"session.id\":\"bound-session\"} {}"})
    void malformedOrAmbiguousRootAttributesStayMissing(String raw) throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var root=find("root");
        root.setAttributes(raw);spans.saveAndFlush(root);unknown();
    }
    @ParameterizedTest @ValueSource(strings={"null", "[]", "{} {}", "duplicate-summary", "mismatched-summary", "MIXED"})
    void malformedOrAmbiguousBusinessProjectionStaysMissing(String variant) throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");String raw=variant;
        String original=facts.findAll().get(0).getSafeProjectionJson();
        if("duplicate-summary".equals(variant))raw=original.replace("\"summary\":\"COMPLETED\"",
                "\"summary\":\"FAILED\",\"summary\":\"COMPLETED\"");
        if("mismatched-summary".equals(variant))raw=original.replace("\"summary\":\"COMPLETED\"","\"summary\":\"FAILED\"");
        if("MIXED".equals(variant))raw=original.replace("\"summary\":\"COMPLETED\"","\"summary\":\"MIXED\"");
        entityManager.createNativeQuery("update session_fact_events set safe_projection_json = :raw")
                .setParameter("raw",raw).executeUpdate();entityManager.clear();unknown();
    }
    @Test void unregisteredLeafAndDuplicateSpanIdentityCannotAuthorizeTheJoin() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");var leaf=find("leaf");leaf.setServiceName("unregistered-agent");
        spans.saveAndFlush(leaf);unknown();leaf.setServiceName(LEAF);spans.saveAndFlush(leaf);
        spans.saveAndFlush(span("dispatch","root",ROOT,"CLIENT"));unknown();
    }
    @Test void unauthorizedOrCrossSystemSnapshotsStopBeforeBindingReads() throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");
        var statistics=factory.unwrap(SessionFactory.class).getStatistics();statistics.clear();
        assertThat(service.findTraceDetailForRead(TRACE,new SystemQueryScope(null,Set.of())).isFound()).isFalse();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        var foreign=span("foreign","root",LEAF,"SERVER");foreign.setSystemKey("foreign-system");spans.saveAndFlush(foreign);statistics.clear();
        assertThat(service.findTraceDetailForRead(TRACE,new SystemQueryScope(null,Set.of(SYSTEM))).isFound()).isFalse();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(ints={0,2,32})
    void recommendationCountDoesNotReplacePrivateRootIdentity(int count) throws Exception {
        seed("COMPLETED",PRODUCER,1,"turn-1");
        var op=new LinkedHashMap<String,Object>(Map.of("operation_id","op-rec","tool_call_id","call-rec","attempt",1,
                "tool_name","recommend_wealth","outcome","COMPLETED","result_code","COMPLETED","code_source","TOOL_STATUS",
                "receipt_kind","DEMO_RECOMMENDATION_RESULT_V1","receipt",Map.of("recommendation_count",count)));
        String raw=mapper.writeValueAsString(Map.of("business_result_state","AVAILABLE","business_result",
                Map.of("schema_version","1","scope","DEMO","summary","COMPLETED","operations",List.of(op))));
        entityManager.createNativeQuery("update session_fact_events set safe_projection_json = :raw").setParameter("raw",raw).executeUpdate();entityManager.clear();
        assertThat(detail().getBusinessStatus()).isEqualTo("COMPLETED");
        assertThat(detail().getBusinessStatusSource()).isEqualTo("REGISTERED_ROOT_FACT");
        assertThat(detail().getTelemetryCompleteness()).isEqualTo("NOT_PROVEN");
        var root=find("root");root.setAttributes("{}");spans.saveAndFlush(root);unknown();
    }
    @Test void disabledRecommendationDiagnosticIsNotCompletedBusinessEvidence() throws Exception {
        seed("MISSING",PRODUCER,1,"turn-1");
        String raw=mapper.writeValueAsString(Map.of("business_result_state","WAITING_SOURCE","business_result_reason","NOT_ENABLED"));
        entityManager.createNativeQuery("update session_fact_events set safe_projection_json = :raw").setParameter("raw",raw).executeUpdate();entityManager.clear();unknown();
    }

}
