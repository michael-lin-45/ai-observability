package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicBusinessEventQuarantineTest {
    @TempDir Path directory;
    JdbcTemplate jdbc;
    PublicBusinessEventQuarantine ledger;
    String url;
    @BeforeEach void setup() {
        url="jdbc:h2:file:"+directory.resolve("ledger").toString().replace('\\','/')+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        var ds=new DriverManagerDataSource(url,"sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        jdbc=new JdbcTemplate(ds);
        ledger=new PublicBusinessEventQuarantine(jdbc);
    }

    @Test
    void unboundPublicEventIsExplicitlyQuarantinedRatherThanBecomingABusinessFact() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PublicBusinessEventController(ledger)).build();
        String body="{\"event_id\":\"legacy-a\",\"session_id\":\"private-session\",\"user_id\":\"private-user\",\"event_type\":\"mbank_page_view\",\"page\":\"private-page\"}";
        for(int i=0;i<2;i++) mvc.perform(post("/api/v1/public/business-events").contentType("application/json").content(body))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.message").value("quarantined"));
        assertThat(ledger.snapshot()).singleElement().satisfies(row -> {
            assertThat(row.received_count()).isEqualTo(2);
            assertThat(row.reason()).isEqualTo("NO_TRUSTED_BINDING");
        });
        String json=new ObjectMapper().findAndRegisterModules().writeValueAsString(ledger.snapshot());
        assertThat(json).doesNotContain("private-","legacy-a","UNKNOWN");
        for(String table:java.util.List.of("business_events","answer_presented","sessions","session_fact_events","session_event_inbox","metrics_agg"))
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Long.class)).as(table).isZero();
    }

    @Test
    void publicClientTimingProducesDiagnosticsWithoutRun001OrRun025Facts() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PublicBusinessEventController(ledger)).build();
        mvc.perform(post("/api/v1/public/business-events").contentType("application/json").content("""
                {"eventId":"client-turn-1","eventType":"mbank_turn_client_timing",
                 "sessionId":"private-session","durationMs":321,"result":"completed",
                 "endpoint":"/api/bank/chat"}
                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").value("quarantined"));

        assertThat(ledger.snapshot()).singleElement().satisfies(row -> {
            assertThat(row.event_type()).isEqualTo("mbank_turn_client_timing");
            assertThat(row.received_count()).isEqualTo(1);
            assertThat(row.reason()).isEqualTo("NO_TRUSTED_BINDING");
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM business_events", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
    }

    @Test void unknownEventAndForgedIdentityAreRejectedBeforeLedgerWrite() throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(new PublicBusinessEventController(ledger)).build();
        mvc.perform(post("/api/v1/public/business-events").contentType("application/json")
                .content("{\"event_id\":\"x\",\"event_type\":\"bogus\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/public/business-events").contentType("application/json")
                .content("{\"event_id\":\"x\",\"event_type\":\"mbank_page_view\",\"page\":\"x\",\"system_key\":\"forged\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/public/business-events").contentType("application/json")
                .content("{\"event_id\":\"x\",\"event_type\":\"mbank_page_view\",\"page\":\"x\",\"producer\":\"forged\"}"))
                .andExpect(status().isBadRequest());
        assertThat(ledger.snapshot()).isEmpty();
        assertThatThrownBy(()->ledger.record("unbounded-client-type")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void fileDatabaseReopenPreservesMetadataOnlyAndSchemaIsIdempotent() {
        ledger.record("mbank_online_heartbeat");
        // DriverManagerDataSource closes each connection; explicitly reconstruct everything.
        var reopened=new DriverManagerDataSource(url,"sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(reopened);
        assertThat(new PublicBusinessEventQuarantine(new JdbcTemplate(reopened)).snapshot())
                .singleElement().satisfies(row->assertThat(row.received_count()).isEqualTo(1));
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name='public_business_event_quarantine'",String.class))
                .containsExactlyInAnyOrder("event_type","reason","count_value","first_seen_at","last_seen_at");
    }

    @Test void twoInstancesConcurrentFirstInsertAndUpdatesNeverLoseReceipts() throws Exception {
        var second=new PublicBusinessEventQuarantine(new JdbcTemplate(new DriverManagerDataSource(url,"sa","")));
        var pool=Executors.newFixedThreadPool(4);
        var barrier=new CyclicBarrier(4);
        var futures=new ArrayList<Future<?>>();
        try {
            for(int thread=0;thread<4;thread++) {
                final var target=thread%2==0?ledger:second;
                futures.add(pool.submit(()->{barrier.await();for(int n=0;n<10;n++)target.record("mbank_page_view");return null;}));
            }
            for(var future:futures)future.get(45,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();assertThat(pool.awaitTermination(5,TimeUnit.SECONDS)).isTrue();}
        assertThat(ledger.snapshot()).singleElement().satisfies(row->assertThat(row.received_count()).isEqualTo(40));
    }

    @Test void databaseFailureIs503AndNeverAcknowledgedAsQuarantined() throws Exception {
        jdbc.execute("DROP TABLE public_business_event_quarantine");
        var mvc=MockMvcBuilders.standaloneSetup(new PublicBusinessEventController(ledger)).build();
        mvc.perform(post("/api/v1/public/business-events").contentType("application/json")
                .content("{\"event_id\":\"x\",\"event_type\":\"mbank_page_view\",\"page\":\"x\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").value("quarantine unavailable"));
    }
}
