package com.observability.lifecycle.spi;

import com.fasterxml.jackson.databind.*;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.lifecycle.persistence.JdbcReliableFactPublisher;
import com.observability.lifecycle.service.LifecycleFactIntakeService;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.ClassPathResource;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class TerminalTransportGovernanceTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    @SuppressWarnings("unchecked")
    private TerminalOutcomeAdapter<JsonNode> adapter(Map<String, String> bindings) throws Exception {
        Class<?>[] found = new Class<?>[1];
        assertThatCode(() -> found[0] = Class.forName("com.observability.lifecycle.spi.AllowlistedTerminalOutcomeAdapter"))
                .as("generic transport governance exists").doesNotThrowAnyException();
        return (TerminalOutcomeAdapter<JsonNode>) found[0].getConstructor(String.class, String.class,
                TerminalSource.class, Map.class, IngestMaskingPolicy.class)
                .newInstance("inventory", "receipt-v1", TerminalSource.SSE, bindings, new IngestMaskingPolicy());
    }
    private Map<String,String> bindings() { return Map.of("schema_version", "/body/schema", "operation_id", "/body/op",
            "attempt_id", "/body/attempt", "occurred_at", "/body/at", "receipt_state", "/body/state",
            "receipt_ref", "/body/ref", "message", "/body/message"); }
    private JsonNode transport() throws Exception { return mapper.readTree("""
        {"headers":{"Authorization":"Bearer sk-fixtureSECRET","Cookie":"session=sk-fixtureCOOKIE","traceparent":"00-11111111111111111111111111111111-2222222222222222-01"},
         "query":{"key":"sk-fixtureQUERY"},"path":"/sk-fixturePATH/13800138000",
         "body":{"schema":"receipt-v1","op":"operation-safe","attempt":"attempt-safe","at":"2026-10-14T00:00:00Z",
         "state":"SETTLED","ref":"receipt-safe","message":"手机号13800138000 身份证110101199001011234 银行卡6222021234567890 密钥sk-fixtureBODY",
         "private":{"secret":"sk-fixtureNESTED"}}}
        """); }
    @Test void transportSecretsAreDroppedAndBodyMasksPreserveOnlySafePropagationBeforeDurablePublish() throws Exception {
        var adapter = adapter(bindings());
        var signal = adapter.adapt(transport()).orElseThrow();
        String safe = mapper.writeValueAsString(signal);
        assertThat(safe).contains("operation-safe", "attempt-safe", "receipt-safe", "138****8000", "110***********1234", "6222 **** **** 7890", "[REDACTED_KEY]",
                "00-11111111111111111111111111111111-2222222222222222-01");
        assertThat(safe).doesNotContain("13800138000", "110101199001011234", "6222021234567890", "sk-fixture", "Authorization", "Cookie", "/sk-", "private");
        var source = new JdbcDataSource(); source.setURL("jdbc:h2:mem:terminal-governance-" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        try (var connection = source.getConnection()) { ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql")); }
        var publisher = new JdbcReliableFactPublisher<String>(source, (key, body) -> PublishResult.ACCEPTED,
                body -> body, Clock.fixed(Instant.parse("2026-10-14T00:00:00Z"), ZoneOffset.UTC), Duration.ofSeconds(30), Duration.ofSeconds(1), Duration.ofSeconds(8));
        var intake = new LifecycleFactIntakeService(publisher, mapper);
        var profiles = new OutcomeProfileRegistry(List.of(new ExplicitReceiptOutcomeProfile("inventory", "receipt-v1", "receipt_state", "receipt_ref", "SETTLED", "DECLINED")));
        assertThat(intake.publishTerminal("native-jiuwen", adapter, transport(), profiles)).contains(PublishResult.ACCEPTED);
        String persisted = new JdbcTemplate(source).queryForObject("SELECT safe_payload_json FROM reliable_fact_outbox", String.class);
        assertThat(persisted).contains("SUCCEEDED", "receipt-safe", "operation-safe", "attempt-safe").doesNotContain("sk-fixture", "13800138000", "headers", "query");
        assertThat(intake.publishTerminal("native-jiuwen", adapter, transport(), profiles)).contains(PublishResult.DUPLICATE);
    }
    @Test void unsafeAllowlistAndMalformedIdentitiesCannotBePublishedOrEchoed() throws Exception {
        var bad = new LinkedHashMap<>(bindings()); bad.put("authorization", "/body/Authorization");
        assertThatThrownBy(() -> adapter(bad)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        var adapter = adapter(bindings());
        var payload = (com.fasterxml.jackson.databind.node.ObjectNode) transport();
        ((com.fasterxml.jackson.databind.node.ObjectNode)payload.get("body")).put("op", "sk-fixtureOPERATION");
        var unsafeOperation = payload;
        assertThatThrownBy(() -> adapter.adapt(unsafeOperation)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("TERMINAL_TRANSPORT_INVALID").hasNoCause();
        payload = (com.fasterxml.jackson.databind.node.ObjectNode) transport();
        ((com.fasterxml.jackson.databind.node.ObjectNode)payload.get("body")).put("message", "x".repeat(4097));
        var overBudget = payload;
        assertThatThrownBy(() -> adapter.adapt(overBudget)).hasMessage("TERMINAL_TRANSPORT_INVALID");
        assertThat(adapter.adapt(mapper.readTree("{\"http_status\":200,\"body\":{\"text\":\"done\"}}"))).isEmpty();
    }
}
