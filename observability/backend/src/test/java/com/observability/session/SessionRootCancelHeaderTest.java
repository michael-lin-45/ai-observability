package com.observability.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.SessionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest(showSql=false,properties={"spring.jpa.hibernate.ddl-auto=create-drop","logging.level.org.hibernate.SQL=OFF"})
@Import({JacksonAutoConfiguration.class,SessionEventIngestService.class,SessionMaterializer.class,SessionInputTurnContractTest.Directory.class})
class SessionRootCancelHeaderTest {
    private static final String HEADER="X-OpenJiuwen-Root-Cancel";
    @Autowired SessionEventIngestService service;
    @Autowired ObjectMapper mapper;
    @Autowired SessionRepository sessions;
    @Autowired SessionFactEventRepository facts;
    @Autowired SessionInboxEventRepository inbox;
    private Map<String,Object> event(String producer) {
        var body=new LinkedHashMap<String,Object>();
        body.put("schema_version","1.0");body.put("event_id","a".repeat(64));
        body.put("event_type","SESSION_CANCELLED");body.put("occurred_at","2026-10-19T00:00:00Z");
        body.put("producer",producer);body.put("session_id","root-cancel-header");body.put("turn_id","trusted-turn");
        body.put("sequence",1);body.put("status","CANCELLED");body.put("safe_projection",Map.of());
        return body;
    }
    private org.springframework.test.web.servlet.MockMvc mvc(){return MockMvcBuilders.standaloneSetup(new SessionEventIngestController(service,mapper)).build();}
    @Test void registeredRootCancelKeepsOldSchemaAndRegisteredIdentity() throws Exception {
        mvc().perform(post("/api/v1/sessions/events").header(HEADER,"1").contentType("application/json").content(mapper.writeValueAsBytes(event("p161-owner")))).andExpect(status().isAccepted());
        assertThat(facts.findAll()).singleElement().satisfies(f->{assertThat(f.getSchemaVersion()).isEqualTo("1.0");assertThat(f.getEventType()).isEqualTo("SESSION_CANCELLED");assertThat(f.getSystemKey()).isEqualTo("p161-bank");});
    }
    @Test void unregisteredRootCancelDoesNotCreateUnknownOrAnyFacts() throws Exception {
        mvc().perform(post("/api/v1/sessions/events").header(HEADER,"1").contentType("application/json").content(mapper.writeValueAsBytes(event("unknown-owner")))).andExpect(status().isBadRequest());
        assertThat(sessions.count()).isZero();assertThat(facts.count()).isZero();assertThat(inbox.count()).isZero();
    }
    @Test void absentHeaderPreservesSec03LegacyUnknownAcceptance() throws Exception {
        mvc().perform(post("/api/v1/sessions/events").contentType("application/json").content(mapper.writeValueAsBytes(event("unknown-owner")))).andExpect(status().isAccepted());
        assertThat(sessions.findAll()).singleElement().satisfies(s->assertThat(s.getSystemKey()).isEqualTo("UNKNOWN"));
    }
    @Test void malformedCapabilityIsNotSilentlyDowngraded() throws Exception {
        mvc().perform(post("/api/v1/sessions/events").header(HEADER,"2").contentType("application/json").content(mapper.writeValueAsBytes(event("p161-owner")))).andExpect(status().isBadRequest());
        assertThat(facts.count()).isZero();
    }
    @Test void markedBatchRejectsUnknownOwnerWithoutBlockingRegisteredSibling() throws Exception {
        var good=event("p161-owner");good.put("event_id","b".repeat(64));
        var response=mvc().perform(post("/api/v1/sessions/events/batch").header(HEADER,"1").contentType("application/json")
                .content(mapper.writeValueAsBytes(List.of(event("unknown-owner"),good)))).andExpect(status().isMultiStatus()).andReturn().getResponse();
        var results=mapper.readTree(response.getContentAsString()).path("data").path("results");
        assertThat(results.get(0).path("http_status").asInt()).isEqualTo(422);assertThat(results.get(1).path("http_status").asInt()).isEqualTo(202);
        assertThat(facts.count()).isEqualTo(1);assertThat(inbox.count()).isEqualTo(1);
        assertThat(sessions.findAll()).singleElement().satisfies(s->assertThat(s.getSystemKey()).isEqualTo("p161-bank"));
    }
    @Test void capabilityCannotMarkCompletionAsCancellation() throws Exception {
        var body=event("p161-owner");body.put("event_type","TURN_COMPLETED");body.put("status","COMPLETED");
        mvc().perform(post("/api/v1/sessions/events").header(HEADER,"1").contentType("application/json").content(mapper.writeValueAsBytes(body))).andExpect(status().isBadRequest());
        assertThat(facts.count()).isZero();
    }
    @Test void nullInputEventTypeIsInvalidNotServerError() throws Exception {
        var body=event("p161-owner");body.put("schema_version","1.1");body.put("event_type",null);
        mvc().perform(post("/api/v1/sessions/events").contentType("application/json").content(mapper.writeValueAsBytes(body))).andExpect(status().isBadRequest());
        assertThat(sessions.count()).isZero();
    }
    @Test void batchMissingTypeDoesNotAbortValidSibling() throws Exception {
        var bad=event("p161-owner");bad.put("schema_version","1.1");bad.remove("event_type");
        var good=event("p161-owner");good.put("event_id","b".repeat(64));
        var response=mvc().perform(post("/api/v1/sessions/events/batch").contentType("application/json").content(mapper.writeValueAsBytes(List.of(bad,good)))).andExpect(status().isMultiStatus()).andReturn().getResponse();
        var results=mapper.readTree(response.getContentAsString()).path("data").path("results");
        assertThat(results.get(0).path("http_status").asInt()).isEqualTo(422);assertThat(results.get(1).path("http_status").asInt()).isEqualTo(202);
        assertThat(facts.count()).isEqualTo(1);
    }
}
