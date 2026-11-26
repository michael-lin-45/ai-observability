package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.observability.dto.OtlpLogPayload;
import com.observability.security.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Content-free application logs: failure compatibility must not widen identity or raw shape. */
class BankFailedTurnLogContractTest {
    final ObjectMapper mapper=new ObjectMapper();
    final BankInputExecutionIdentity identity=new BankInputExecutionIdentity(new SystemDirectory(){
        public List<RegisteredSystem> systems(){return List.of(new RegisteredSystem(BankInputExecutionIdentity.SYSTEM,
                "openjiuwen-v1",Set.of(BankInputExecutionIdentity.PRODUCER),"demo","ACTIVE"));}
        public Optional<String> systemKeyForProducer(String p){return BankInputExecutionIdentity.PRODUCER.equals(p)
                ?Optional.of(BankInputExecutionIdentity.SYSTEM):Optional.empty();}
    });
    @BeforeEach void authorize(){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new IngestServicePrincipal("failed-log-contract",Set.of(BankInputExecutionIdentity.SYSTEM)),null,
                List.of(new SimpleGrantedAuthority(IngestTokenFilter.INGEST_AUTHORITY))));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    ObjectNode attr(String key,String value){return mapper.createObjectNode().put("key",key)
            .set("value",mapper.createObjectNode().put("stringValue",value));}
    ObjectNode fixture(boolean failed){
        String event=failed?"workflow.turn.failed":"workflow.turn.observed";
        var record=mapper.createObjectNode().put("timeUnixNano","1795710000000000000")
                .put("traceId","1234567890abcdef1234567890abcdef").put("spanId","1234567890abcdef")
                .put("eventName",event).put("severityText",failed?"ERROR":"INFO").put("severityNumber",failed?17:9);
        record.set("body",mapper.createObjectNode().put("stringValue",event));
        var attrs=record.putArray("attributes");
        attrs.add(attr("producer",BankInputExecutionIdentity.PRODUCER));attrs.add(attr("system.key",BankInputExecutionIdentity.SYSTEM));
        attrs.add(attr("session.id","failed-log-contract-session"));
        attrs.add(attr("request.id","11111111-1111-4111-8111-111111111111"));
        attrs.add(attr("turn.id","22222222-2222-4222-8222-222222222222"));
        attrs.add(attr("bank.input.execution.id","33333333-3333-4333-8333-333333333333"));
        attrs.add(attr("bank.input.execution.version","1"));attrs.add(attr("bank.input.execution.source_mode","BANK_INPUT_EXECUTION_V1"));
        var scope=mapper.createObjectNode();scope.set("scope",mapper.createObjectNode().put("name","bank-workflow.turn"));scope.putArray("logRecords").add(record);
        var resource=mapper.createObjectNode();var ra=mapper.createObjectNode().putArray("attributes");
        ra.add(attr("service.name",BankInputExecutionIdentity.PRODUCER));ra.add(attr("producer",BankInputExecutionIdentity.PRODUCER));ra.add(attr("system_key",BankInputExecutionIdentity.SYSTEM));
        resource.set("resource",mapper.createObjectNode().set("attributes",ra));resource.putArray("scopeLogs").add(scope);
        var payload=mapper.createObjectNode();payload.putArray("resourceLogs").add(resource);return payload;
    }
    ObjectNode record(ObjectNode p){return (ObjectNode)p.at("/resourceLogs/0/scopeLogs/0/logRecords/0");}
    void typed(ObjectNode p)throws Exception{
        var payload=mapper.treeToValue(p,OtlpLogPayload.class);var resource=payload.getResourceLogs().get(0);
        var scope=resource.getScopeLogs().get(0);identity.authorizeAppLogTyped(resource.getResource().getAttributes(),scope.getScope(),scope.getLogRecords().get(0));
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void exactObservedAndFailedPairsPassRawAndTyped(boolean failed)throws Exception{
        var p=fixture(failed);var before=p.deepCopy();var result=identity.preflight("logs",p);
        assertThat(result.rejected()).isZero();assertThat(result.hasOwnedLogs()).isTrue();assertThat(p).isEqualTo(before);
        typed(p);
    }
    @Test void observedRetainsItsOptionalMetadataCompatibility()throws Exception{
        var p=fixture(false);record(p).remove(List.of("eventName","severityText","severityNumber"));
        assertThat(identity.preflight("logs",p).rejected()).isZero();typed(p);
    }
    @ParameterizedTest @ValueSource(strings={"eventMissing","eventWrong","textMissing","numberMissing","infoPair",
            "wrongNumber","numberString","unknownBody","bodyExtra","wrongSystem","wrongProducer","wrongResource",
            "wrongScope","extraAttribute","missingExecution","wrongVersion","invalidTrace","invalidClock"})
    void rawRefusesMismatchedFailuresAndExistingIdentityViolations(String mutation){
        var p=fixture(true);mutate(p,mutation);var before=p.deepCopy();var result=identity.preflight("logs",p);
        assertThat(result.rejected()).as(mutation).isEqualTo(1);
        assertThat(result.payload().at("/resourceLogs/0/scopeLogs/0/logRecords")).isEmpty();
        assertThat(result.hasOwnedLogs()).isFalse();assertThat(p).isEqualTo(before);
    }
    @ParameterizedTest @ValueSource(strings={"textMissing","numberMissing","infoPair","wrongNumber","unknownBody",
            "wrongSystem","wrongProducer","wrongResource","wrongScope","extraAttribute","missingExecution","invalidTrace","invalidClock"})
    void typedRefusesMismatchedFailuresAndExistingIdentityViolations(String mutation){
        var p=fixture(true);mutate(p,mutation);assertThatThrownBy(()->typed(p)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
    @Test void observedCannotBeRelabelledAsError(){
        var p=fixture(false);record(p).put("severityText","ERROR").put("severityNumber",17);
        assertThat(identity.preflight("logs",p).rejected()).isEqualTo(1);
        assertThatThrownBy(()->typed(p)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
    @Test void validFailureCannotBypassMachineSystemScope(){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new IngestServicePrincipal("foreign-scope",Set.of("mbank-demo")),null,
                List.of(new SimpleGrantedAuthority(IngestTokenFilter.INGEST_AUTHORITY))));
        var p=fixture(true);
        var rejected=identity.preflight("logs",p);
        assertThat(rejected.rejected()).isEqualTo(1);
        assertThat(rejected.payload().at("/resourceLogs/0/scopeLogs/0/logRecords")).isEmpty();
        assertThat(rejected.hasOwnedLogs()).isFalse();
        assertThatThrownBy(()->typed(p)).isInstanceOf(BankInputExecutionIdentity.ScopeDenied.class);
    }
    void mutate(ObjectNode p,String kind){
        var r=record(p);var attrs=(ArrayNode)r.get("attributes");
        switch(kind){
            case "eventMissing"->r.remove("eventName");case "eventWrong"->r.put("eventName","workflow.turn.observed");
            case "textMissing"->r.remove("severityText");case "numberMissing"->r.remove("severityNumber");
            case "infoPair"->r.put("severityText","INFO").put("severityNumber",9);
            case "wrongNumber"->r.put("severityNumber",18);case "numberString"->r.put("severityNumber","17");
            case "unknownBody"->((ObjectNode)r.get("body")).put("stringValue","workflow.turn.other");
            case "bodyExtra"->((ObjectNode)r.get("body")).put("intValue",17);
            case "wrongSystem"->((ObjectNode)attrs.get(1).get("value")).put("stringValue","mbank-demo");
            case "wrongProducer"->((ObjectNode)attrs.get(0).get("value")).put("stringValue","other-producer");
            case "wrongResource"->((ObjectNode)p.at("/resourceLogs/0/resource/attributes/0/value")).put("stringValue","other-producer");
            case "wrongScope"->((ObjectNode)p.at("/resourceLogs/0/scopeLogs/0/scope")).put("name","other-scope");
            case "extraAttribute"->attrs.add(attr("exception.message","must-not-enter-contract"));
            case "missingExecution"->attrs.remove(5);
            case "wrongVersion"->((ObjectNode)attrs.get(6).get("value")).put("stringValue","2");
            case "invalidTrace"->r.put("traceId","0".repeat(32));case "invalidClock"->r.put("timeUnixNano","0");
            default->throw new IllegalArgumentException(kind);
        }
    }
}
