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

/** One immutable set of registered authorities per private H2. OnlineMetricLedger checks loopback and file mode. */
@Component
@Profile({"m3-dify", "m3-dify-dual"})
final class M3Domain implements ApplicationRunner {
    final String tenant, app, release, system, producer, rollback;
    private final JdbcTemplate db;
    final boolean dual;
    private final List<Binding> members;
    record Binding(String tenant, String app, String release, String system, String producer, String version) {
        boolean owns(M3Event e) {
            return system.equals(e.system()) && producer.equals(e.producer()) && tenant.equals(e.tenant())
                    && app.equals(e.app()) && release.equals(e.release());
        }
        String fingerprint() {
            return CanonicalJson.sha256Hex(String.join(":", tenant, app, release, system, producer, version));
        }
    }

    Binding select(String key) {
        return members.stream().filter(b -> b.system().equals(key)).findFirst()
                .orElseThrow(() -> new AccessDeniedException("M3_DOMAIN_DENIED"));
    }

    private static Binding registered(Environment env, String prefix, String system, String producer) {
        var b = new Binding(env.getRequiredProperty(prefix + "tenant"), env.getRequiredProperty(prefix + "app"),
                env.getRequiredProperty(prefix + "release"), system, producer, env.getRequiredProperty(prefix + "version"));
        if (!b.tenant.matches(M3Event.UUID) || !b.app.matches(M3Event.UUID) || !b.release.matches(M3Event.UUID)
                || !b.version.matches("[ -~]{1,128}") || b.version.isBlank() || b.version.equals("draft"))
            throw new IllegalStateException("M3_DEFINITION_REQUIRED");
        return b;
    }

    M3Domain(JdbcTemplate db, Environment env, OnlineMetricLedger online) {
        this.db = db;
        system = online.system();
        producer = env.getRequiredProperty("observability.m1.producers");
        tenant = env.getRequiredProperty("observability.m3.tenant");
        app = env.getRequiredProperty("observability.m3.app");
        release = env.getRequiredProperty("observability.m3.release");
        rollback = env.matchesProfiles("m1-isolated-test") ? env.getProperty("observability.m3.rollback", "") : "";
        dual = env.matchesProfiles("m3-dify-dual");
        if (dual) {
            if (env.matchesProfiles("m3-dify") || !env.matchesProfiles("m1-online & m1-committed")
                    || !"df-a".equals(system) || !"dfa".equals(producer)
                    || !"df-a,df-b".equals(env.getProperty("OBS_INGEST_SYSTEMS"))
                    || !env.getProperty("OBS_INGEST_TOKEN", "").isBlank()
                    || env.getProperty("spring.h2.console.enabled", Boolean.class, false)
                    || env.getProperty("observability.demo.seed-business-events", Boolean.class, false)
                    || !rollback.isEmpty() && !rollback.matches(M3Event.KEY))
                throw new IllegalStateException("M3_DUAL_ISOLATION_REQUIRED");
            String[] writers = env.getRequiredProperty("OBS_INGEST_WRITERS").split(",", -1);
            if (writers.length != 2 || !writers[0].matches(M3Event.KEY + ":df-a:dfa")
                    || !writers[1].matches(M3Event.KEY + ":df-b:dfb")
                    || writers[0].substring(0,64).equals(writers[1].substring(0,64)))
                throw new IllegalStateException("M3_WRITER_BINDINGS");
            var a = registered(env, "observability.m3.", system, producer);
            var b = registered(env, "observability.m3.second.", "df-b", "dfb");
            if (a.app.equals(b.app) || a.release.equals(b.release)) throw new IllegalStateException("M3_DUPLICATE_APP");
            members = List.of(a,b);
            return;
        }
        members = List.of(new Binding(tenant,app,release,system,producer,""));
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
        members.forEach(b -> requireRegistered(b, false));
        String domainHash = CanonicalJson.sha256Hex(String.join(":", "81A-v1", tenant, app, system, producer, release));
        if (dual) domainHash = CanonicalJson.sha256Hex("C3A-v1:" + members.get(0).fingerprint() + ":" + members.get(1).fingerprint());
        var existing = db.queryForList("select remarks from information_schema.tables where table_schema=current_schema "
                + "and lower(table_name)='m3_event_receipt'", String.class);
        if (existing.isEmpty()) {
            for (String table : List.of("sessions", "session_turns", "session_event_inbox", "session_fact_events",
                    "answer_presented", "answer_feedback", "answer_feedback_revision")) {
                if (db.queryForObject("select exists(select 1 from " + table + ")", Boolean.class))
                    throw new IllegalStateException("M3_FRESH_FACT_STORE_REQUIRED");
            }
            new ResourceDatabasePopulator(new ClassPathResource("m3-dify.sql")).execute(Objects.requireNonNull(db.getDataSource()));
            if (dual) {
                new ResourceDatabasePopulator(new ClassPathResource("m3-dual.sql")).execute(Objects.requireNonNull(db.getDataSource()));
                for (Binding b : members) db.update("insert into m3_binding(domain_key,producer,identity_hash) values(?,?,?)",
                        b.system,b.producer,b.fingerprint());
            }
            // A table comment freezes even a domain that has not yet received its first event.
            db.execute("comment on table m3_event_receipt is '" + domainHash + "'");
        } else if (!existing.equals(List.of(domainHash))) {
            throw new IllegalStateException("M3_DOMAIN_CHANGED");
        }
        if (dual) {
            if (db.queryForObject("select count(*) from m3_binding", Integer.class) != 2)
                throw new IllegalStateException("M3_BINDING_CHANGED");
            for (Binding b : members) generation(b, false);
        }
    }

    void requireRegistered(Binding b, boolean lock) {
        String system = b.system;
        String producer = b.producer;
        String suffix = lock ? " for update" : "";
        if (!db.queryForList("select status from obs_system where system_key=?" + suffix,
                String.class, system).equals(List.of("ACTIVE"))
                || !db.queryForList("select system_key from obs_system_producer where producer=?" + suffix,
                String.class, producer).equals(List.of(system))) throw new AccessDeniedException("M3_WRITER_REVOKED");
    }

    long generation(Binding b, boolean lock) {
        return db.queryForObject("select generation from m3_binding where domain_key=? and producer=? and identity_hash=?"
                        + (lock ? " for update" : ""), Long.class,b.system,b.producer,b.fingerprint());
    }

    Binding requireWriter(IngestServicePrincipal writer, M3Event event) {
        if (writer == null || writer.allowedSystems().size() != 1)
            throw new AccessDeniedException("M3_WRITER_SCOPE");
        Binding b = select(writer.allowedSystems().iterator().next());
        if (!b.producer.equals(writer.writer()) || !b.owns(event)) throw new AccessDeniedException("M3_WRITER_SCOPE");
        return b;
    }
}
