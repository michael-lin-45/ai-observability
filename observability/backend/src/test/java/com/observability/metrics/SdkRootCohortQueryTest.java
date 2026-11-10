package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.controller.SdkRootCohortController;
import com.observability.security.SdkRootCohortSecurity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.GenericWebApplicationContext;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SdkRootCohortQueryTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SYS="owned-system", AGENT="owned-agent", OWNER="owner", EPOCH="test-epoch";
    private static final byte[] KEY=new byte[32];
    private static final String PREFIX="observability.metrics.sdk-root-cohort.";
    private long from;
    private JdbcTemplate jdbc;
    private SdkRootCohortQuery source;
    private MockEnvironment env;

    @BeforeEach void open() {
        var db=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("controlled-ddl/sdk-root-cohort-v1.sql")).execute(db);
        jdbc=new JdbcTemplate(db);
        env=new MockEnvironment().withProperty(PREFIX+"system-key",SYS).withProperty(PREFIX+"agent-id",AGENT)
                .withProperty(PREFIX+"source-owner",OWNER).withProperty(PREFIX+"epoch",EPOCH)
                .withProperty(PREFIX+"max-proof-age-ms","60000")
                .withProperty("BANK_ROOT_COHORT_SIGNING_KEY",Base64.getEncoder().encodeToString(KEY));
        source=new SdkRootCohortQuery(jdbc,new DataSourceTransactionManager(db),env);
        from=Instant.now().toEpochMilli()-1_000;
    }

    @Test void pairsByRootAndOnlyCountsTerminalsBeforeCutoff() throws Exception {
        var frame=frame();
        var resumed = root("a",10,35,"SUCCESS");
        ((ObjectNode) resumed.get("terminal")).put("inputId","resumed-input-a").put("generation",2);
        frame.withArray("roots").add(resumed);
        frame.withArray("roots").add(root("b",50,0,null));
        accept(frame);
        assertThat(at(0,35).status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(at(0,36).points().get(0).value()).isEqualTo(1.0);
        assertThat(at(0,50).points().get(0).count()).isEqualTo(1.0);
        assertThat(at(0,51).status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(at(0,101).status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(at(50,100).status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test void failedCohortIsZeroAndAChangedTerminalSticksAsConflict() throws Exception {
        var frame=frame();
        frame.withArray("roots").add(root("a",10,20,"FAILED"));
        String first=accept(frame);
        assertThat(accept(frame)).isEqualTo(first);
        assertThat(at(0,30).points().get(0).value()).isZero();
        frame.withArray("roots").set(0,root("a",10,20,"SUCCESS"));
        accept(frame);
        frame.withArray("roots").set(0,root("a",10,20,"FAILED"));
        accept(frame);
        assertThat(at(0,30).status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test void lostRosterAndWrongIdentityDoNotProduceValue() throws Exception {
        var frame=frame();
        frame.withArray("roots").add(root("a",10,20,"SUCCESS"));
        frame.withArray("roots").add(root("b",50,60,"SUCCESS"));
        accept(frame);
        jdbc.update("delete from obs_sdk_root_lifecycle_fact where task_id='b'");
        assertThat(at(0,30).status()).isEqualTo(MetricDataStatus.NO_DATA);
        frame.put("epoch","wrong");
        assertThatThrownBy(()->accept(frame)).isInstanceOf(SecurityException.class);
    }

    @Test void authenticationAndClosedSchemaAreRequired() throws Exception {
        var frame=frame();
        byte[] bytes=JSON.writeValueAsBytes(frame);
        assertThatThrownBy(()->source.accept(bytes,sha(bytes),"f".repeat(64))).isInstanceOf(SecurityException.class);
        frame.put("trusted",true);
        assertThatThrownBy(()->accept(frame)).isInstanceOf(IllegalArgumentException.class);
        assertThat(at(0,100).status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test void signedHttpIntakeReturnsExactCommittedDigest() throws Exception {
        var frame = frame();
        frame.withArray("roots").add(root("a",10,20,"SUCCESS"));
        byte[] bytes = JSON.writeValueAsBytes(frame);
        String digest = sha(bytes);
        var mvc = MockMvcBuilders.standaloneSetup(new SdkRootCohortController(source)).build();
        mvc.perform(post(SdkRootCohortController.PATH).contentType("application/json").content(bytes)
                .header("Idempotency-Key",digest))
                .andExpect(status().isForbidden());
        assertThat(at(0,30).status()).isEqualTo(MetricDataStatus.NO_DATA);
        mvc.perform(post(SdkRootCohortController.PATH).contentType("application/json").content(bytes)
                .header("Idempotency-Key",digest).header("X-Sdk-Root-Cohort-Signature",signature(bytes)))
                .andExpect(status().isAccepted()).andExpect(header().string("X-Sdk-Root-Cohort-Receipt",digest));
        assertThat(at(0,30).points().get(0).value()).isEqualTo(1.0);
    }

    @Test void signedFirstGenerationTerminalMustBelongToTheBirthInput() throws Exception {
        var frame = frame();
        var row = root("a", 10, 20, "SUCCESS");
        var terminal = (ObjectNode) row.get("terminal");
        terminal.put("inputId", "different-input");
        frame.withArray("roots").add(row);
        byte[] invalid = JSON.writeValueAsBytes(frame);
        var mvc = MockMvcBuilders.standaloneSetup(new SdkRootCohortController(source)).build();

        var submission = post(SdkRootCohortController.PATH).contentType("application/json").content(invalid)
                .header("Idempotency-Key", sha(invalid))
                .header("X-Sdk-Root-Cohort-Signature", signature(invalid));
        mvc.perform(submission).andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Sdk-Root-Cohort-Receipt"));
        assertThat(jdbc.queryForObject("select count(*) from obs_sdk_root_source_coverage", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from obs_sdk_root_lifecycle_fact", Integer.class)).isZero();
        assertThat(at(0, 30).status()).isEqualTo(MetricDataStatus.NO_DATA);

        terminal.put("inputId", "input-a");
        assertThat(accept(frame)).isEqualTo(sha(JSON.writeValueAsBytes(frame)));
        mvc.perform(submission).andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Sdk-Root-Cohort-Receipt"));
        assertThat(at(0, 30).points()).singleElement().satisfies(point -> assertThat(point.value()).isEqualTo(1.0));
    }

    enum WrongWireType { TEXT_TIME, FRACTIONAL_GENERATION, TEXT_CONFLICT, NUMERIC_CONFLICT, NUMERIC_TASK, NUMERIC_SCHEMA }

    @ParameterizedTest
    @EnumSource(WrongWireType.class)
    void signedBatchWithWrongScalarTypeIsRejectedBeforePersistence(WrongWireType type) throws Exception {
        var frame = frame();
        var row = root("123", 10, 20, "SUCCESS");
        var birth = (ObjectNode) row.get("birth");
        var terminal = (ObjectNode) row.get("terminal");
        switch (type) {
            case TEXT_TIME -> frame.put("fromMs", Long.toString(from));
            case FRACTIONAL_GENERATION -> birth.put("generation", 1.5);
            case TEXT_CONFLICT -> row.put("conflict", "false");
            case NUMERIC_CONFLICT -> row.put("conflict", 0);
            case NUMERIC_TASK -> row.put("taskId", 123);
            case NUMERIC_SCHEMA -> terminal.put("sourceSchema", 1.1);
        }
        frame.withArray("roots").add(row);
        byte[] bytes = JSON.writeValueAsBytes(frame);
        var mvc = MockMvcBuilders.standaloneSetup(new SdkRootCohortController(source)).build();
        mvc.perform(post(SdkRootCohortController.PATH).contentType("application/json").content(bytes)
                .header("Idempotency-Key", sha(bytes)).header("X-Sdk-Root-Cohort-Signature", signature(bytes)))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Sdk-Root-Cohort-Receipt"));
        assertThat(jdbc.queryForObject("select count(*) from obs_sdk_root_source_coverage", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from obs_sdk_root_lifecycle_fact", Integer.class)).isZero();
    }

    @Test void failedCheckpointDoesNotAcknowledgeAndExactReplayCanFlush() throws Exception {
        var faultedJdbc = spy(jdbc);
        doThrow(new DataAccessResourceFailureException("checkpoint failed"))
                .doCallRealMethod().when(faultedJdbc).execute("CHECKPOINT SYNC");
        source = new SdkRootCohortQuery(faultedJdbc,
                new DataSourceTransactionManager(jdbc.getDataSource()), env);
        var frame = frame();
        frame.withArray("roots").add(root("a",10,20,"FAILED"));

        assertThatThrownBy(() -> accept(frame)).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(accept(frame)).isEqualTo(sha(JSON.writeValueAsBytes(frame)));
        assertThat(jdbc.queryForObject("select count(*) from obs_sdk_root_lifecycle_fact", Integer.class)).isEqualTo(1);
    }

    @Test void enablingCohortRegistersItsScannedSecurityChain() {
        try (var context = new GenericWebApplicationContext(new MockServletContext())) {
            context.setAllowBeanDefinitionOverriding(false);
            context.setEnvironment(new MockEnvironment().withProperty(SdkRootCohortQuery.ENABLED, "true"));
            new AnnotatedBeanDefinitionReader(context).register(WebSecurityTestConfig.class);
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(SdkRootCohortSecurity.class));
            scanner.scan(SdkRootCohortSecurity.class.getPackageName());
            context.refresh();

            var chain = context.getBean("sdkRootCohortSecurityFilterChain", SecurityFilterChain.class);
            var request = new MockHttpServletRequest("POST", SdkRootCohortController.PATH);
            request.setServletPath(SdkRootCohortController.PATH);
            assertThat(chain.matches(request)).isTrue();
            request.setMethod("GET");
            assertThat(chain.matches(request)).isFalse();
        }
    }

    @EnableWebSecurity
    static class WebSecurityTestConfig {}

    private MetricQueryResult at(long a,long b){
        return source.query(new MetricQuery("AGT-002","agent_success",Instant.ofEpochMilli(from+a),
                Instant.ofEpochMilli(from+b),"1m",Map.of(),SYS,List.of(SYS)));
    }
    private ObjectNode frame(){
        var frame=JSON.createObjectNode().put("version","SDK_ROOT_COHORT_BATCH_V1")
                .put("systemKey",SYS).put("agentId",AGENT).put("sourceOwner",OWNER).put("epoch",EPOCH)
                .put("fromMs",from).put("throughMs",from+100).put("expiresMs",from+60000);
        frame.putArray("roots");
        return frame;
    }
    private ObjectNode root(String task,long birth,long end,String outcome) throws Exception{
        var root=JSON.createObjectNode().put("taskId",task).put("conflict",false);
        root.set("birth",fact(task,"BIRTH",birth,null));
        if(outcome==null)root.putNull("terminal");
        else root.set("terminal",fact(task,"TERMINAL",end,outcome));
        return root;
    }
    private ObjectNode fact(String task,String kind,long observed,String outcome) throws Exception{
        var f=JSON.createObjectNode().put("kind",kind).put("generation",1).put("inputId","input-"+task)
                .put("id",sha(JSON.writeValueAsBytes(List.of("SDK_ROOT_LIFECYCLE_FACT_V1",kind,SYS,AGENT,OWNER,task))))
                .put("sdkReference","a".repeat(64)).put("sdkTaskSha256","b".repeat(64)).put("observedMs",from+observed);
        if(outcome!=null)f.put("outcome",outcome).put("sourceEventId","event-"+task).put("sourceSequence",1)
                .put("sourceSchema","1.1").put("sourceOccurredAt",Instant.ofEpochMilli(from+observed).toString());
        return f;
    }
    private String accept(ObjectNode frame) throws Exception{
        byte[] bytes=JSON.writeValueAsBytes(frame);
        return source.accept(bytes,sha(bytes),signature(bytes));
    }
    private static String signature(byte[] bytes) throws Exception {
        var mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY,"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(bytes));
    }
    private static String sha(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
