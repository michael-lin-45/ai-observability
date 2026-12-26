package com.observability.m3;

import com.observability.ingest.BankInputExecutionIdentity;
import com.observability.ingest.CanonicalJson;
import com.observability.ingest.DemoSystemRegistrar;
import com.observability.metrics.OnlineMetricLedger;
import com.observability.security.IngestServicePrincipal;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** One pre-registered, immutable authority per private H2. OnlineMetricLedger checks loopback and file mode. */
@Component
@Profile("m3-dify")
final class M3Domain implements ApplicationRunner {
    final String tenant, app, release, system, producer, rollback;
    private final JdbcTemplate db;

    M3Domain(JdbcTemplate db, Environment env, OnlineMetricLedger online) {
        this.db = db;
        system = online.system();
        producer = env.getRequiredProperty("observability.m1.producers");
        tenant = env.getRequiredProperty("observability.m3.tenant");
        app = env.getRequiredProperty("observability.m3.app");
        release = env.getRequiredProperty("observability.m3.release");
        rollback = env.matchesProfiles("m1-isolated-test") ? env.getProperty("observability.m3.rollback", "") : "";
        String[] binding = env.getRequiredProperty("OBS_INGEST_WRITERS").split(":", -1);
        if (!env.matchesProfiles("m1-online & m1-committed")
                || !tenant.matches(M3Event.UUID) || !app.matches(M3Event.UUID) || !release.matches(M3Event.UUID)
                || !producer.matches("[a-zA-Z0-9_.-]{1,64}") || !system.equals(env.getProperty("OBS_INGEST_SYSTEMS"))
                || binding.length != 3 || !binding[0].matches(M3Event.KEY) || !system.equals(binding[1])
                || !producer.equals(binding[2]) || !rollback.isEmpty() && !rollback.matches(M3Event.KEY)
                || "UNKNOWN".equalsIgnoreCase(system) || DemoSystemRegistrar.DEMO_SYSTEM_KEY.equalsIgnoreCase(system)
                || BankInputExecutionIdentity.SYSTEM.equalsIgnoreCase(system)
                || env.getProperty("spring.h2.console.enabled", Boolean.class, false)
                || env.getProperty("observability.demo.seed-business-events", Boolean.class, false)
                || env.getProperty("observability.metrics.cache.enabled", Boolean.class, true))
            throw new IllegalStateException("M3_ISOLATION_REQUIRED");
    }

    @Override
    public void run(ApplicationArguments args) {
        requireRegistered(false);
        String domainHash = CanonicalJson.sha256Hex(String.join(":", "81A-v1", tenant, app, system, producer, release));
        var existing = db.queryForList("select remarks from information_schema.tables where table_schema=current_schema "
                + "and lower(table_name)='m3_event_receipt'", String.class);
        if (existing.isEmpty()) {
            for (String table : List.of("sessions", "session_turns", "session_event_inbox", "session_fact_events",
                    "answer_presented", "answer_feedback", "answer_feedback_revision")) {
                if (db.queryForObject("select exists(select 1 from " + table + ")", Boolean.class))
                    throw new IllegalStateException("M3_FRESH_FACT_STORE_REQUIRED");
            }
            new ResourceDatabasePopulator(new ClassPathResource("m3-dify.sql")).execute(Objects.requireNonNull(db.getDataSource()));
            // A table comment freezes even a domain that has not yet received its first event.
            db.execute("comment on table m3_event_receipt is '" + domainHash + "'");
        } else if (!existing.equals(List.of(domainHash))) {
            throw new IllegalStateException("M3_DOMAIN_CHANGED");
        }
    }

    void requireRegistered(boolean lock) {
        String suffix = lock ? " for update" : "";
        if (!db.queryForList("select status from obs_system where system_key=?" + suffix,
                String.class, system).equals(List.of("ACTIVE"))
                || !db.queryForList("select system_key from obs_system_producer where producer=?" + suffix,
                String.class, producer).equals(List.of(system))) throw new AccessDeniedException("M3_WRITER_REVOKED");
    }

    void requireWriter(IngestServicePrincipal writer, M3Event event) {
        if (writer == null || !writer.allowedSystems().equals(Set.of(system)) || !producer.equals(writer.writer())
                || !tenant.equals(event.tenant()) || !app.equals(event.app()) || !release.equals(event.release())
                || !system.equals(event.system()) || !producer.equals(event.producer()))
            throw new AccessDeniedException("M3_WRITER_SCOPE");
    }
}
