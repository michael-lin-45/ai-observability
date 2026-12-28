package com.observability.m3;

import com.observability.metrics.*;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.function.Supplier;

/** Dedicated, immutable domain ownership. The ordinary answer tables remain untouched. */
@Component
@Profile("m3-dify-dual")
public class M3DualProjection {
    private final JdbcTemplate db;
    private final M3Domain domains;
    private final ObjectProvider<CachedMetricQueryService> cache;

    M3DualProjection(JdbcTemplate db, M3Domain domains, ObjectProvider<CachedMetricQueryService> cache) {
        this.db = db;
        this.domains = domains;
        this.cache = cache;
    }

    public long project(M3Event e) {
        var at = e.occurredAt().atOffset(ZoneOffset.UTC);
        if ("presented".equals(e.signal())) {
            return db.queryForObject("""
                    select id from final table (insert into m3_answer_presented
                    (domain_key,producer,session_id,turn_id,answer_id,user_id_hash,event_id,source_id,presented_at)
                    values(?,?,?,?,?,?,?,?,?))
                    """, Long.class,e.system(),e.producer(),e.session(),e.turn(),e.answer(),e.actor(),e.event(),e.source(),at);
        }
        if (e.priorRevision() == 0) {
            return db.queryForObject("""
                    select id from final table (insert into m3_answer_feedback
                    (domain_key,session_id,answer_id,user_id_hash,rating,created_at,updated_at) values(?,?,?,?,?,?,?))
                    """, Long.class,e.system(),e.session(),e.answer(),e.actor(),e.projectedRating(),at,at);
        }
        long id = db.queryForObject("""
                select id from m3_answer_feedback where domain_key=? and session_id=? and answer_id=? and user_id_hash=?
                and updated_at<? for update
                """, Long.class,e.system(),e.session(),e.answer(),e.actor(),at);
        if (db.update("""
                insert into m3_answer_feedback_revision(domain_key,feedback_id,effective_at,rating)
                select domain_key,id,updated_at,rating from m3_answer_feedback where domain_key=? and id=?
                """,e.system(),id)!=1 || db.update("""
                update m3_answer_feedback set rating=?,updated_at=? where domain_key=? and id=?
                """,e.projectedRating(),at,e.system(),id)!=1) throw new IllegalStateException("M3_REVISION_LOST");
        return id;
    }

    public boolean matches(M3Event e, long id) {
        var at = e.occurredAt().atOffset(ZoneOffset.UTC);
        if ("presented".equals(e.signal())) {
            return db.queryForObject("""
                    select count(*) from m3_answer_presented where domain_key=? and producer=? and id=? and session_id=?
                    and turn_id=? and answer_id=? and user_id_hash=? and event_id=? and source_id=? and presented_at=?
                    """, Long.class,e.system(),e.producer(),id,e.session(),e.turn(),e.answer(),e.actor(),e.event(),e.source(),at)==1;
        }
        return db.queryForObject("""
                select count(*) from m3_answer_feedback where domain_key=? and id=? and session_id=?
                and answer_id=? and user_id_hash=? and rating=? and updated_at=?
                """, Long.class,e.system(),id,e.session(),e.answer(),e.actor(),e.projectedRating(),at)==1;
    }

    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    public MetricQueryResult query(MetricQuery q, Instant now, Duration freshness) {
        if (!q.hasResolvedSystemScope() || q.readableSystemKeys().size()!=1
                || !AnswerFeedbackFunnelQuery.supports(q.metricId()))
            throw new AccessDeniedException("M3_READ_SCOPE");
        String system = q.readableSystemKeys().get(0);
        if (q.systemKey()!=null && !system.equals(q.systemKey())) throw new AccessDeniedException("M3_READ_SCOPE");
        var owner = domains.select(system);
        domains.requireRegistered(owner,false);
        long generation = domains.generation(owner,false);
        Supplier<MetricQueryResult> read = () -> compute(q,owner,now,freshness);
        var redis = cache.getIfAvailable();
        return redis == null ? read.get() : redis.queryProjection(q,owner.fingerprint(),generation,read);
    }

    private MetricQueryResult compute(MetricQuery q, M3Domain.Binding b, Instant now, Duration freshness) {
        org.slf4j.LoggerFactory.getLogger(M3DualProjection.class).info("M3_DIRECT_READ system={} metric={}", b.system(), q.metricId());
        var from = q.from().atOffset(ZoneOffset.UTC);
        var to = q.to().atOffset(ZoneOffset.UTC);
        var answers = db.query("""
                select a.* from m3_answer_presented a
                where a.domain_key=? and a.producer=? and a.presented_at>? and a.presented_at<=?
                and exists(select 1 from sessions s join session_turns t on t.system_key=s.system_key
                and t.producer=s.producer and t.session_id=s.session_id
                where s.system_key=a.domain_key and s.producer=a.producer and s.session_id=a.session_id
                and s.user_id=a.user_id_hash and t.turn_id=a.turn_id and t.status='completed')
                """,(rs,n)->AnswerPresented.builder().sessionId(rs.getString("session_id"))
                .answerId(rs.getString("answer_id")).userIdHash(rs.getString("user_id_hash"))
                .eventId(rs.getString("event_id")).turnId(rs.getString("turn_id"))
                .presentationVersion(1).answerStatus("completed").source(rs.getString("source_id"))
                .presentedAt(rs.getTimestamp("presented_at").toInstant()).build(),b.system(),b.producer(),from,to);
        var votes=db.query("""
                select session_id,answer_id,user_id_hash,rating,created_at,updated_at from m3_answer_feedback
                where domain_key=? and created_at>? and created_at<=?
                union all
                select f.session_id,f.answer_id,f.user_id_hash,h.rating,f.created_at,h.effective_at
                from m3_answer_feedback_revision h join m3_answer_feedback f
                on h.domain_key=f.domain_key and h.feedback_id=f.id
                where h.domain_key=? and f.created_at>? and f.created_at<=?
                """,(rs,n)->AnswerFeedback.builder().sessionId(rs.getString(1)).answerId(rs.getString(2))
                .userIdHash(rs.getString(3)).rating(rs.getString(4)).createdAt(rs.getTimestamp(5).toInstant())
                .updatedAt(rs.getTimestamp(6).toInstant()).build(),b.system(),from,to,b.system(),from,to);
        MetricQueryResult r=AnswerFeedbackFunnelQuery.evaluate(q,answers,votes,now,freshness);
        var points=r.points().stream().map(p->new MetricPoint(p.timestamp(),p.value(),p.count(),p.sum(),
                p.p50(),p.p95(),p.p99(),p.tags(),b.system(),p.sourceContract())).toList();
        return new MetricQueryResult(r.metricId(),r.canonicalName(),r.window(),points,r.status(),r.sourceUpdatedAt(),
                r.freshnessSeconds(),r.source(),r.thresholdStatus(),r.sourceStates(),r.rangeSummary());
    }
}
