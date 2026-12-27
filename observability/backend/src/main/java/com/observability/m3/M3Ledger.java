package com.observability.m3;

import com.observability.security.IngestServicePrincipal;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

@Service
@Profile({"m3-dify", "m3-dify-dual"})
class M3Ledger {
    record Receipt(long receiptId, String system, String producer, String signal, String event, long point,
                   long version, long sequence, String digest, String outcome, long revision,
                   boolean effective, String reason) {}

    private record Entry(long id, M3Event event, String digest, String outcome, long revision, long ref, String reason) {
        Receipt receipt(boolean effective) {
            return new Receipt(id, event.system(), event.producer(), event.signal(), event.event(), event.point(),
                    event.version(), event.sequence(), digest, outcome, revision, effective, reason);
        }
    }

    private static final RowMapper<Entry> ROW = (rs, n) -> new Entry(rs.getLong("receipt_id"),
            readEvent(rs), rs.getString("payload_sha256"), rs.getString("result"),
            rs.getLong("revision"), rs.getLong("fact_ref"), rs.getString("reason_code"));

    private static M3Event readEvent(ResultSet rs) throws SQLException {
        var time = rs.getObject("occurred_at", OffsetDateTime.class).toInstant();
        long micros = time.getEpochSecond() * 1_000_000L + time.getNano() / 1_000L;
        return new M3Event(rs.getString("actor_key"), rs.getString("answer_id"), rs.getString("app_id"),
                rs.getString("event_id"), micros, rs.getInt("point_no"), rs.getString("previous_event"),
                rs.getLong("previous_revision"), rs.getString("producer"), rs.getString("rating"),
                rs.getString("release_id"), rs.getString("request_id"), rs.getLong("seq_no"),
                rs.getString("session_id"), rs.getString("signal"), rs.getString("source_id"),
                rs.getString("domain_key"), rs.getString("tenant"), rs.getString("turn_id"),
                rs.getLong("source_version"));
    }

    private final M3Domain domain;
    private final M3Facts facts;
    private final JdbcTemplate db;

    M3Ledger(M3Domain domain, M3Facts facts, JdbcTemplate db) {
        this.domain = domain;
        this.facts = facts;
        this.db = db;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt submit(IngestServicePrincipal writer, M3Event e) {
        var owner = domain.requireWriter(writer, e);
        if (domain.dual) domain.generation(owner,true);
        else db.queryForObject("select revision from m1_state where domain_key=? for update", Long.class, domain.system);
        domain.requireRegistered(owner,true);
        List<Entry> old = entries(owner, e.signal(), e.event());
        if (!old.isEmpty() && !old.get(0).digest.equals(e.digest()))
            return conflict(e, "EVENT_CONFLICT");
        for (Entry entry : old) {
            if ("COMMITTED".equals(entry.outcome))
                return append(e, "DUPLICATE", "", entry.revision, null);
        }
        if (!e.validTransition()) return rejected(e, "INVALID_VERSION_OR_RATING");
        if ("session".equals(e.signal())) {
            if (exists(e.system(), "signal='session' and (turn_id=? or request_id=? or answer_id=? or source_id=?)",
                    e.turn(), e.request(), e.answer(), e.source())) return conflict(e, "SESSION_KEY_CONFLICT");
            var previous = db.query("""
                    select * from m3_event_receipt where signal='session' and result='COMMITTED'
                    and domain_key=? and session_id=? order by seq_no desc limit 1
                    """, ROW, e.system(), e.session());
            if (!previous.isEmpty()) {
                Entry last = previous.get(0);
                if (!last.event.actor().equals(e.actor()) || e.occurredUs() < last.event.occurredUs()
                        || !effective(last)) return rejected(e, "SESSION_OWNER_OR_TIME");
            }
        } else {
            Entry parent = latest(e.system(), e.signal().equals("presented") ? "session" : "presented", e.answer());
            if (parent == null || !e.sameAnswer(parent.event) || e.occurredUs() < parent.event.occurredUs()
                    || !effective(parent)) return rejected(e, "PARENT_REQUIRED");
            Entry current = latest(e.system(), e.signal(), e.answer());
            if (current == null) {
                if (e.priorRevision() != 0 || exists(e.system(), "signal=? and source_id=?", e.signal(), e.source()))
                    return conflict(e, "SOURCE_CONFLICT");
            } else if (!"feedback".equals(e.signal()) || !e.sameAnswer(current.event)
                    || !e.source().equals(current.event.source()) || !e.priorEvent().equals(current.event.event())
                    || e.priorRevision() != current.revision || e.version() <= current.event.version()
                    || e.occurredUs() <= current.event.occurredUs() || !effective(current)) {
                return conflict(e, "REVISION_CONFLICT");
            }
        }
        long sequence = db.queryForObject("""
                select coalesce(max(seq_no),0) from m3_event_receipt where result='COMMITTED'
                and domain_key=? and signal=? and (signal<>'session' or session_id=?)
                """, Long.class, e.system(), e.signal(), e.session());
        if (e.sequence() != sequence + 1) return conflict(e, "SEQUENCE_CONFLICT");

        long revision = domain.dual ? db.queryForObject("select next value for m3_revision", Long.class)
                : db.queryForObject("select coalesce(max(committed_revision),0)+1 from m3_event_receipt", Long.class);
        long ref = facts.project(e);
        if (!facts.matches(e, ref)) throw new IllegalStateException("M3_FACT_NOT_VISIBLE");
        Receipt receipt = append(e, "COMMITTED", "", revision, ref);
        if (domain.dual) {
            domain.requireRegistered(owner,true);
            if (db.update("update m3_binding set generation=generation+1 where domain_key=?", e.system()) != 1)
                throw new IllegalStateException("M3_GENERATION");
        }
        if (domain.rollback.equals(e.event())) throw new IllegalStateException("M3_ROLLBACK_INJECTED");
        return receipt;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public List<Receipt> lookup(String signal, String event) {
        if (domain.dual) throw new IllegalStateException("M3_SCOPE_REQUIRED");
        return lookup(domain.select(domain.system), signal, event);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public List<Receipt> lookup(M3Domain.Binding b, String signal, String event) {
        if (domain.dual) {
            domain.requireRegistered(b,false);
            domain.generation(b,false);
        }
        return entries(b, signal, event).stream().map(entry -> entry.receipt(effective(entry))).toList();
    }

    private List<Entry> entries(M3Domain.Binding b, String signal, String event) {
        return db.query("""
                select * from m3_event_receipt where domain_key=? and producer=? and signal=? and event_id=?
                and point_no=0 and tenant=? and app_id=? and release_id=? order by receipt_id
                """, ROW, b.system(), b.producer(), signal, event, b.tenant(), b.app(), b.release());
    }

    private boolean exists(String system, String filter, Object... parameters) {
        Object[] args = new Object[parameters.length + 1];
        args[0] = system;
        System.arraycopy(parameters,0,args,1,parameters.length);
        return db.queryForObject("select exists(select 1 from m3_event_receipt where domain_key=? and result='COMMITTED' and "
                + filter + ")", Boolean.class, args);
    }

    private Entry latest(String system, String signal, String answer) {
        return db.query("""
                select * from m3_event_receipt where domain_key=? and result='COMMITTED' and signal=? and answer_id=?
                order by revision desc limit 1
                """, ROW, system, signal, answer).stream().findFirst().orElse(null);
    }

    private boolean effective(Entry row) {
        M3Event e = row.event;
        if (!"COMMITTED".equals(row.outcome) || row.revision <= 0 || !e.digest().equals(row.digest)
                || !domain.select(e.system()).owns(e)
                || exists(e.system(), "replaces_revision=?", row.revision) || !facts.matches(e, row.ref)) return false;
        if ("session".equals(e.signal())) return true;
        Entry parent = latest(e.system(), e.signal().equals("presented") ? "session" : "presented", e.answer());
        return parent != null && e.sameAnswer(parent.event) && parent.event.occurredUs() <= e.occurredUs()
                && effective(parent);
    }

    private Receipt conflict(M3Event e, String reason) { return append(e, "CONFLICT", reason, 0, null); }
    private Receipt rejected(M3Event e, String reason) { return append(e, "REJECTED", reason, 0, null); }

    private Receipt append(M3Event e, String outcome, String reason, long revision, Long ref) {
        boolean committed = "COMMITTED".equals(outcome);
        String kind = switch (e.signal()) {
            case "session" -> "session_fact_events";
            case "presented" -> "answer_presented";
            case "feedback" -> "answer_feedback";
            default -> throw new IllegalStateException();
        };
        if (domain.dual && !e.signal().equals("session")) kind = "m3_" + kind;
        String digest = e.digest();
        long id = Objects.requireNonNull(db.queryForObject("""
                select receipt_id from final table (
                insert into m3_event_receipt(
                     tenant,domain_key,app_id,release_id,producer,signal,event_id,point_no,source_version,seq_no,
                     payload_sha256,result,reason_code,revision,previous_revision,previous_event,fact_kind,fact_ref,
                     business_key_digest,actor_key,session_id,turn_id,request_id,answer_id,source_id,rating,occurred_at,
                     commit_key,committed_business_key,committed_revision,replaces_revision)
                values (?,?,?,?,?,?,?,?,?,?, ?,?,?,?,?,?,?,?,?,?, ?,?,?,?,?,?,?,?,?,?, ?))
                """, Long.class, e.tenant(), e.system(), e.app(), e.release(), e.producer(), e.signal(), e.event(),
                e.point(), e.version(), e.sequence(), digest, outcome, reason, revision, e.priorRevision(), e.priorEvent(),
                committed ? kind : null, ref, e.businessKey(), e.actor(), e.session(), e.turn(), e.request(),
                e.answer(), e.source(), e.rating(), e.occurredAt().atOffset(ZoneOffset.UTC),
                committed ? e.commitKey() : null, committed ? e.businessKey() : null,
                committed ? revision : null, committed && e.priorRevision() > 0 ? e.priorRevision() : null));
        return new Entry(id, e, digest, outcome, revision, committed ? ref : 0L, reason).receipt(committed);
    }
}
