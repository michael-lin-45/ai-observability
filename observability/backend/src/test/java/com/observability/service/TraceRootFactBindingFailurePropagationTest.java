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
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Public read failures use this class's own profile file and embedded H2. */
@DataJpaTest(showSql=false, properties={"spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true"})
@Import({TraceQueryService.class, TraceRootFactBindingFailurePropagationTest.Beans.class})
class TraceRootFactBindingFailurePropagationTest {
    static final String SYSTEM="mobile-bank-jiuwen-java", PRODUCER="mobile-bank-jiuwen-java-e2e";
    static final String ROOT="intent-bank-router", LEAF="transfer-agent", SID="bound-session", TRACE="trace-failure";
    static final Instant AT=Instant.parse("2026-11-01T01:00:00Z");
    static final String PROFILE="""
            {"schemaVersion":1,"systemKey":"mobile-bank-jiuwen-java","rootServiceName":"intent-bank-router",
             "sessionProducer":"mobile-bank-jiuwen-java-e2e","entryProfileId":"consumer-restricted-recovery-v1"}
            """;
    static final Path DIRECTORY, FILE;
    static {
        try {
            DIRECTORY=Files.createTempDirectory("e01-root-fact-failure-");
            FILE=DIRECTORY.resolve("profile.json");
            Files.writeString(FILE, PROFILE);
        } catch(Exception error) { throw new ExceptionInInitializerError(error); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) throws Exception {
        registry.add("observability.trace.root-fact-binding.enabled",()->"true");
        registry.add("observability.trace.root-fact-binding.file",()->FILE.toString());
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(FILE)));
        registry.add("observability.trace.root-fact-binding.sha256",()->hash);
        registry.add("spring.jpa.properties.hibernate.session_factory.statement_inspector",
                FactFaultInspector.class::getName);
    }
    @AfterAll static void removeOwnedFile() throws Exception { Files.deleteIfExists(FILE); Files.deleteIfExists(DIRECTORY); }

    public static final class FactFaultInspector implements StatementInspector {
        public static final AtomicInteger factSelects=new AtomicInteger();
        public static final AtomicInteger turnSelects=new AtomicInteger();
        public static volatile boolean failBindingFactRead;
        public static volatile boolean failBindingTurnRead;
        public static void reset(){
            factSelects.set(0); turnSelects.set(0); failBindingFactRead=false; failBindingTurnRead=false;
        }
        @Override public String inspect(String sql) {
            if(sql==null || !sql.stripLeading().toLowerCase(Locale.ROOT).startsWith("select")) return sql;
            String lower=sql.toLowerCase(Locale.ROOT);
            if(lower.contains("session_fact_events")) {
                int seen=factSelects.incrementAndGet();
                if(failBindingFactRead && seen>=2) return "select * from e01_missing_fact_store where 1=0";
            }
            if(lower.contains("session_turns")) {
                int seen=turnSelects.incrementAndGet();
                if(failBindingTurnRead && seen>=1) return "select * from e01_missing_turn_store where 1=0";
            }
            return sql;
        }
    }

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
        int systemsCalls, producerCalls;
        RuntimeException systemsFault, producerFault;
        public List<RegisteredSystem> systems(){
            systemsCalls++;
            if(systemsFault!=null) throw systemsFault;
            return List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",Set.of(ROOT,LEAF),"demo",active?"ACTIVE":"INACTIVE"));
        }
        public Optional<String> systemKeyForProducer(String producer){
            producerCalls++;
            if(producerFault!=null) throw producerFault;
            return registered && Set.of(PRODUCER,"foreign-source").contains(producer)?Optional.of(SYSTEM):Optional.empty();
        }
    }

    @Autowired TraceQueryService service;
    @Autowired SpanRepository spans;
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired SessionFactEventRepository facts;
    @Autowired DirectoryFixture directory;
    @Autowired EntityManagerFactory factory;
    @Autowired EntityManager entityManager;
    final ObjectMapper mapper=new ObjectMapper();

    @BeforeEach void setup() {
        directory.active=true; directory.registered=true;
        directory.systemsFault=null; directory.producerFault=null;
        directory.systemsCalls=0; directory.producerCalls=0;
        FactFaultInspector.reset();
        spans.saveAndFlush(span("root",null,ROOT,"SERVER"));
        spans.saveAndFlush(span("dispatch","root",ROOT,"CLIENT"));
        spans.saveAndFlush(span("leaf","dispatch",LEAF,"SERVER"));
        sessions.saveAndFlush(Session.builder().systemKey(SYSTEM).producer(PRODUCER).sessionId(SID)
                .userId("private-session-user").startTime(AT).build());
    }
    @AfterEach void clearFaults(){ FactFaultInspector.reset(); directory.systemsFault=null; directory.producerFault=null; }

    SpanEntity span(String id,String parent,String resource,String kind) {
        SpanEntity s=new SpanEntity(); s.setTraceId(TRACE); s.setSpanId(id); s.setParentSpanId(parent);
        s.setSystemKey(SYSTEM); s.setServiceName(resource); s.setKind(kind);
        s.setOperationName("dispatch".equals(id)?"sub_agent.dispatch":"http.request");
        s.setStartTime(AT); s.setEndTime(AT.plusMillis(50)); s.setStatusCode("OK");
        s.setAttributes("{\"session.id\":\""+SID+"\",\"session_id\":\""+SID+"\"}"); return s;
    }
    void seed() throws Exception {
        Map<String,Object> op=new LinkedHashMap<>(Map.of("operation_id","op-1","tool_call_id","call-1","attempt",1,
                "tool_name","execute_transfer","outcome","COMPLETED","result_code","COMPLETED"));
        op.put("code_source","TOOL_STATUS"); op.put("receipt_kind","DEMO_SIMULATION_RESULT");
        op.put("receipt",Map.of("amount",100,"currency","CNY","transferId","TR-DEMO"));
        Map<String,Object> projection=new LinkedHashMap<>();
        projection.put("business_result_state","AVAILABLE");
        projection.put("business_result",Map.of("schema_version","1","scope","DEMO","summary","COMPLETED","operations",List.of(op)));
        SessionFactEvent fact=new SessionFactEvent(new SessionEventIngestRequest("1.1","event-failure", "TURN_COMPLETED",
                AT,PRODUCER,SID,"turn-1",1L,TRACE,null,null,null,"COMPLETED",null,projection),mapper.writeValueAsString(projection),AT);
        fact.assignSystemKey(SYSTEM); facts.saveAndFlush(fact);
        turns.saveAndFlush(SessionTurn.builder().systemKey(SYSTEM).producer(PRODUCER).sessionId(SID).turnId("turn-1")
                .sequenceNo(1L).turnNumber(1).traceId(TRACE).status("completed")
                .userMessage("private-turn-input").aiResponse("private-turn-output").timestamp(AT).build());
    }
    void armRead() {
        entityManager.flush(); entityManager.clear();
        directory.systemsCalls=0; directory.producerCalls=0; FactFaultInspector.reset();
    }
    SystemQueryScope scope(){ return new SystemQueryScope(null, Set.of(SYSTEM)); }

    @Test void healthyBindingProjectsTheRegisteredFact() throws Exception {
        seed(); armRead();
        var detail=service.findTraceDetailForRead(TRACE, scope()).detail();
        assertThat(detail.getBusinessStatus()).isEqualTo("COMPLETED");
        assertThat(detail.getBusinessStatusSource()).isEqualTo("REGISTERED_ROOT_FACT");
        assertThat(directory.systemsCalls).isEqualTo(1);
        assertThat(directory.producerCalls).isEqualTo(1);
        assertThat(FactFaultInspector.factSelects.get()).isGreaterThanOrEqualTo(2);
    }
    @Test void legitimateMissingFactReturnsUnknownWaitingSource() {
        armRead();
        var detail=service.findTraceDetailForRead(TRACE, scope()).detail();
        assertThat(detail.getBusinessStatus()).isEqualTo("UNKNOWN");
        assertThat(detail.getBusinessStatusSource()).isEqualTo("WAITING_SOURCE");
        assertThat(directory.systemsCalls).isEqualTo(1);
    }
    @Test void unauthorizedReadStopsBeforeBinding() throws Exception {
        seed();
        var statistics=factory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear(); armRead();
        assertThat(service.findTraceDetailForRead(TRACE, new SystemQueryScope(null, Set.of())).isFound()).isFalse();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        assertThat(directory.systemsCalls).isZero();
        assertThat(directory.producerCalls).isZero();
        assertThat(FactFaultInspector.factSelects.get()).isZero();
        var foreign=span("foreign","root",LEAF,"SERVER"); foreign.setSystemKey("foreign-system");
        spans.saveAndFlush(foreign); statistics.clear(); armRead();
        assertThat(service.findTraceDetailForRead(TRACE, scope()).isFound()).isFalse();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        assertThat(directory.systemsCalls).isZero();
        assertThat(FactFaultInspector.factSelects.get()).isZero();
    }
    @Test void directorySystemsFailurePropagatesFromPublicRead() throws Exception {
        seed(); armRead();
        directory.systemsFault=new IllegalStateException("DIRECTORY_SYSTEMS_UNAVAILABLE");
        assertThatThrownBy(()->service.findTraceDetailForRead(TRACE, scope()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("DIRECTORY_SYSTEMS_UNAVAILABLE");
        assertThat(directory.systemsCalls).isEqualTo(1);
        assertThat(directory.producerCalls).isZero();
        assertThat(FactFaultInspector.factSelects.get()).isEqualTo(1);
    }
    @Test void producerMappingFailurePropagatesFromPublicRead() throws Exception {
        seed(); armRead();
        directory.producerFault=new IllegalStateException("PRODUCER_MAPPING_UNAVAILABLE");
        assertThatThrownBy(()->service.findTraceDetailForRead(TRACE, scope()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("PRODUCER_MAPPING_UNAVAILABLE");
        assertThat(directory.systemsCalls).isEqualTo(1);
        assertThat(directory.producerCalls).isEqualTo(1);
        assertThat(FactFaultInspector.factSelects.get()).isEqualTo(1);
    }
    @Test void factQueryFailurePropagatesFromPublicRead() throws Exception {
        seed(); armRead();
        FactFaultInspector.failBindingFactRead=true;
        assertThatThrownBy(()->service.findTraceDetailForRead(TRACE, scope()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("e01_missing_fact_store")
                .hasMessageNotContaining("TRACE_ROOT_FACT_BINDING_INVALID");
        assertThat(directory.systemsCalls).isEqualTo(1);
        assertThat(directory.producerCalls).isEqualTo(1);
        assertThat(FactFaultInspector.factSelects.get()).isGreaterThanOrEqualTo(2);
    }
    @Test void turnQueryFailurePropagatesFromPublicRead() throws Exception {
        seed(); armRead();
        FactFaultInspector.failBindingTurnRead=true;
        assertThatThrownBy(()->service.findTraceDetailForRead(TRACE, scope()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("e01_missing_turn_store")
                .hasMessageNotContaining("TRACE_ROOT_FACT_BINDING_INVALID");
        assertThat(directory.systemsCalls).isEqualTo(1);
        assertThat(directory.producerCalls).isEqualTo(1);
        assertThat(FactFaultInspector.factSelects.get()).isGreaterThanOrEqualTo(2);
        assertThat(FactFaultInspector.turnSelects.get()).isEqualTo(1);
    }
    @Test void startupDirectoryFailureIsWrappedAsBindingInvalid() throws Exception {
        SystemDirectory failing=mock(SystemDirectory.class);
        when(failing.systems()).thenThrow(new IllegalStateException("DIRECTORY_SYSTEMS_UNAVAILABLE"));
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(FILE)));
        new ApplicationContextRunner()
                .withUserConfiguration(TraceRootFactBindingConfiguration.class)
                .withBean(SystemDirectory.class,()->failing)
                .withBean(ObjectMapper.class,ObjectMapper::new)
                .withBean(SessionFactEventRepository.class,()->mock(SessionFactEventRepository.class))
                .withBean(SessionTurnRepository.class,()->mock(SessionTurnRepository.class))
                .withPropertyValues("observability.trace.root-fact-binding.enabled=true",
                        "observability.trace.root-fact-binding.file="+FILE,
                        "observability.trace.root-fact-binding.sha256="+sha)
                .run(context->assertThat(context.getStartupFailure())
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("TRACE_ROOT_FACT_BINDING_INVALID")
                        .hasNoCause());
    }
}
