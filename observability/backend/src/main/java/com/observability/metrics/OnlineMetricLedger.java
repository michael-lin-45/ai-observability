package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.security.IngestServicePrincipal;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/** Single registered isolation domain. Neither a resource tag nor the transport selects the writer. */
@Component
@Profile("m1-online")
public class OnlineMetricLedger {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final SqlMetricQueryAdapter facts;
    private final String system;
    private final Set<String> producers;
    private final String failBeforeCommit;
    private final OnlineSnapshot snapshot;
    private final boolean test;

    public OnlineMetricLedger(JdbcTemplate db, PlatformTransactionManager manager, SqlMetricQueryAdapter facts,
                              ObjectMapper mapper, Environment env) throws java.sql.SQLException {
        this.db = db;
        this.facts = facts;
        tx = new TransactionTemplate(manager);
        system = env.getRequiredProperty("observability.m1.system");
        producers = Set.of(env.getRequiredProperty("observability.m1.producers").split(",", -1));
        var source = Objects.requireNonNull(db.getDataSource());
        try (var connection = source.getConnection()) {
            if (!connection.getMetaData().getURL().startsWith("jdbc:h2:file:")
                    || !"127.0.0.1".equals(env.getProperty("server.address"))
                    || !env.getProperty("observability.ingest.fixed-batch-admission", Boolean.class, false)
                    || !env.getProperty("observability.metrics.fixed-batch.enabled", Boolean.class, false)
                    || system.length() > 64 || !safe(system) || producers.stream().anyMatch(p -> !safe(p)))
                throw new IllegalStateException("M1_ISOLATION_REQUIRED");
        }
        var bound = new TreeSet<String>();
        for (String binding : env.getRequiredProperty("OBS_INGEST_WRITERS").split(",")) {
            String[] fields = binding.split(":");
            if (fields.length == 3 && system.equals(fields[1])) bound.add(fields[2]);
        }
        if (!bound.equals(producers)) throw new IllegalStateException("M1_BINDING_MISMATCH");
        test = env.matchesProfiles("m1-isolated-test");
        failBeforeCommit = test ? env.getProperty("observability.m1.rollback", "") : "";
        new ResourceDatabasePopulator(new ClassPathResource("m1-online.sql")).execute(source);
        String membership = String.join(",", bound);
        tx.executeWithoutResult(status -> {
            var existing = db.queryForList("select producers from m1_state where domain_key=?", String.class,system);
            if (existing.isEmpty()) {
                db.update("insert into m1_state values(?,0,0,null,?)",system,membership);
                for (String p : bound) db.update("insert into m1_seal values(?,?,0,0)",system,p);
            } else if (!existing.equals(List.of(membership))) throw new IllegalStateException("M1_MEMBERSHIP_CHANGED");
        });
        snapshot = new OnlineSnapshot(system, db, mapper, test);
    }

    public String system() { return system; }

    public boolean governs(String key, String metric) {
        return system.equals(key) && (FixedBatchQuery.RAW.contains(metric) || "RUN-005".equals(metric));
    }

    public static final class Refusal extends IllegalArgumentException {
        Refusal(String message) { super(message); }
    }

    private static boolean safe(String value) {
        return value != null && value.matches("[A-Za-z0-9_.-]{1,96}") && !IngestMaskingPolicy.wouldMaskText(value);
    }

    private record Key(String writer, String event, int point, int size, long sequence, long version,
                       String request, String replaces, long priorVersion) {}

    private Key key(Map<String,String> tags) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof IngestServicePrincipal p) || p.writer() == null
                || !p.allowsSystem(system) || !producers.contains(p.writer())) throw new Refusal("UNTRUSTED_WRITER");
        String event = tags.get("obs.m1.event");
        String request = tags.get("obs.m1.request");
        String replaces = tags.get("obs.m1.replaces");
        if (!safe(event) || !safe(request) || (replaces != null && !safe(replaces))
                || (replaces == null) != (tags.get("obs.m1.prior") == null)) throw new Refusal("INVALID_EVENT_KEY");
        try {
            int point = Integer.parseInt(tags.get("obs.m1.ordinal"));
            int size = Integer.parseInt(tags.getOrDefault("obs.m1.size","1"));
            long seq = Long.parseLong(tags.get("obs.m1.sequence"));
            long version = Long.parseLong(tags.get("obs.m1.version"));
            long prior = replaces == null ? 0 : Long.parseLong(tags.get("obs.m1.prior"));
            if (point < 0 || point >= size || size > 4096 || seq < 1 || version < 1 || prior < 0)
                throw new Refusal("INVALID_EVENT_KEY");
            return new Key(p.writer(),event,point,size,seq,version,request,replaces,prior);
        } catch (NumberFormatException invalid) {
            throw new Refusal("INVALID_EVENT_KEY");
        }
    }

    private long lock() {
        return db.queryForObject("select revision from m1_state where domain_key=? for update", Long.class, system);
    }

    private <T> T write(Supplier<T> action) {
        try {
            return tx.execute(status -> action.get());
        } catch (RuntimeException failure) {
            throw new MetricIngestException("Online metric transaction failed",failure);
        }
    }

    public void reject(Map<String,String> tags, String reason) {
        Key k;
        try { k = key(tags); } catch (Refusal noIdentity) { return; }
        write(() -> receipt(k, "REJECTED", reason, lock(), null));
    }

    public void submit(MetricObservation observation, Map<String,String> tags, String start, String end) {
        Key k = key(tags);
        String result = write(() -> apply(k, observation, start, end));
        if (result != null) throw new Refusal(result);
    }

    private String receipt(Key k, String outcome, String reason, long revision, String digest) {
        db.update("insert into m1_receipt(domain_key,producer,event_id,point_no,source_version,seq_no,"
                + "outcome,reason,revision,digest) values(?,?,?,?,?,?,?,?,?,?)",
                system,k.writer,k.event,k.point,k.version,k.sequence,outcome,reason,revision,digest);
        return reason.isEmpty() ? null : reason;
    }

    private String apply(Key k, MetricObservation o, String start, String end) {
        long revision = lock();
        String digest = o.fingerprint();
        var prior = db.queryForList("select digest,revision from m1_entry where domain_key=? and producer=? "
                + "and event_id=? and point_no=?",system,k.writer,k.event,k.point);
        if (!prior.isEmpty()) {
            var old = prior.get(0);
            if (digest.equals(old.get("digest")))
                return receipt(k,"DUPLICATE","",((Number) old.get("revision")).longValue(),digest);
            return receipt(k,"CONFLICT","POINT_CONFLICT",revision,digest);
        }
        if (o.temporality() != MetricAggregationTemporality.DELTA || !validTime(start,end)
                || ("REL-016".equals(o.metricId()) && !Double.valueOf(1).equals(o.value())))
            return receipt(k,"REJECTED","INVALID_EVENT_INTERVAL",revision,digest);
        var events = db.queryForList("select * from m1_event where domain_key=? and producer=? and (event_id=? or seq_no=?)",
                system,k.writer,k.event,k.sequence);
        for (var e : events) {
            if (!k.event.equals(e.get("event_id")) || k.sequence != (long)e.get("seq_no"))
                return receipt(k,"CONFLICT","SEQUENCE_CONFLICT",revision,digest);
            if (k.size != (int)e.get("point_count") || k.version != (long)e.get("source_version"))
                return receipt(k,"CONFLICT","EVENT_CONFLICT",revision,digest);
        }
        long at = Long.parseLong(end);
        var active = db.queryForList("select a.*,e.source_version from m1_entry a join m1_event e "
                + "on a.domain_key=e.domain_key and a.producer=e.producer and a.event_id=e.event_id "
                + "where a.domain_key=? and a.request_id=? and a.metric_id=? and a.effective=true",system,k.request,o.metricId());
        String fact = digest;
        // Corrections cannot use another producer's active contribution as authority.
        if (k.replaces == null) {
            if (!active.isEmpty()) return receipt(k,"CONFLICT","BUSINESS_KEY_CONFLICT",revision,digest);
        } else {
            if (active.size() != 1) return receipt(k,"CONFLICT","INVALID_PREDECESSOR",revision,digest);
            var old = active.get(0);
            if (!k.writer.equals(old.get("producer")) || !k.replaces.equals(old.get("event_id"))
                    || k.point != (int)old.get("point_no") || k.priorVersion != (long)old.get("source_version")
                    || k.version <= k.priorVersion || at != (long)old.get("end_ns"))
                return receipt(k,"CONFLICT","INVALID_PREDECESSOR",revision,digest);
            fact = (String)old.get("fact_key");
            db.update("update m1_entry set effective=false where domain_key=? and revision=?",system,old.get("revision"));
        }
        if (events.isEmpty()) db.update("insert into m1_event values(?,?,?,?,?,?)",
                system,k.writer,k.event,k.sequence,k.size,k.version);
        facts.writeVersion(o,fact,k.replaces != null);
        db.update("insert into m1_entry values(?,?,?,?,?,?,?,?,?,?,?,true)",
                system,k.writer,k.event,k.point,k.request,o.metricId(),at,digest,fact,k.replaces,revision+1);
        db.update("update m1_state set revision=revision+1,generation=generation+1 where domain_key=?",system);
        db.update("update m1_seal set through_ms=least(through_ms,?) where domain_key=? and producer=?",
                FixedBatchFormula.end(o.windowEnd()).minusSeconds(300).toEpochMilli(),system,k.writer);
        receipt(k,"COMMITTED","",revision+1,digest);
        if (k.event.equals(failBeforeCommit)) throw new IllegalStateException("M1_TEST_ROLLBACK");
        return null;
    }

    private static boolean validTime(String start, String end) {
        try {
            long a = Long.parseLong(start), b = Long.parseLong(end);
            return a > 0 && b >= a;
        } catch (NumberFormatException invalid) { return false; }
    }

    boolean seal(String writer, long last, Instant through) {
        if (writer == null || !producers.contains(writer) || last < 0 || through == null
                || !FixedBatchQuery.aligned(through) || through.isBefore(Instant.EPOCH)
                || through.getEpochSecond() > Long.MAX_VALUE / 1_000_000_000L) return false;
        return Boolean.TRUE.equals(tx.execute(status -> {
            lock();
            long at = through.toEpochMilli();
            var old = db.queryForMap("select * from m1_seal where domain_key=? and producer=?",system,writer);
            if (last < (long)old.get("last_seq") || at < (long)old.get("through_ms")) return false;
            long complete = db.queryForObject("select count(*) from m1_event e where domain_key=? and producer=? "
                    + "and seq_no<=? and point_count=(select count(*) from m1_entry a where a.domain_key=e.domain_key "
                    + "and a.producer=e.producer and a.event_id=e.event_id)", Long.class,system,writer,last);
            if (complete != last || db.queryForObject("select count(*) from m1_event e join m1_entry a on "
                    + "a.domain_key=e.domain_key and a.producer=e.producer and a.event_id=e.event_id "
                    + "where e.domain_key=? and e.producer=? and seq_no>? and end_ns<=?",Long.class,system,writer,last,Math.multiplyExact(at,1_000_000L)) != 0)
                return false;
            if (last == (long)old.get("last_seq") && at == (long)old.get("through_ms")) return true;
            db.update("update m1_seal set last_seq=?,through_ms=? where domain_key=? and producer=?",last,at,system,writer);
            db.update("update m1_state set generation=generation+1 where domain_key=?",system);
            return true;
        }));
    }

    List<Map<String,Object>> lookup(String producer, String event) {
        return db.queryForList("select receipt_id,producer,event_id,point_no,source_version,seq_no,outcome,reason,"
                + "revision,digest from m1_receipt where domain_key=? and producer=? and event_id=? order by receipt_id",
                system,producer,event);
    }

    Map<String,Object> state() {
        return db.queryForMap("select revision,generation,test_time,(select min(through_ms) from m1_seal "
                + "where domain_key=?) as through_ms from m1_state where domain_key=?",system,system);
    }

    void time(Instant instant) {
        if (!test) throw new IllegalStateException();
        db.update("update m1_state set generation=generation+1,test_time=? where domain_key=?",instant.toEpochMilli(),system);
    }

    Map<String,MetricQueryResult> read(List<MetricQuery> queries, BackendMetricCatalog catalog) {
        return snapshot.read(queries,catalog);
    }

    int barrier(int passes) { return snapshot.barrier(passes); }
}
