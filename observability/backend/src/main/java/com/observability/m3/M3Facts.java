package com.observability.m3;

import com.observability.ingest.IngestMutationCoordinator;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.session.SessionEventIngestOutcome;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionEventIngestService;
import com.observability.session.SessionFactEventRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Called only inside the locked event transaction. Existing projections remain the QLT authority. */
@Component
@Profile({"m3-dify", "m3-dify-dual"})
final class M3Facts {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private M3DualProjection dual;
    private final JdbcTemplate db;
    private final IngestMutationCoordinator locks;
    private final SessionEventIngestService sessions;
    private final SessionFactEventRepository facts;
    private final AnswerPresentedRepository presented;
    private final AnswerFeedbackRepository feedback;

    M3Facts(JdbcTemplate db, IngestMutationCoordinator locks, SessionEventIngestService sessions,
            SessionFactEventRepository facts, AnswerPresentedRepository presented, AnswerFeedbackRepository feedback) {
        this.db = db;
        this.locks = locks;
        this.sessions = sessions;
        this.facts = facts;
        this.presented = presented;
        this.feedback = feedback;
    }

    long project(M3Event e) {
        if (dual != null && !"session".equals(e.signal())) return dual.project(e);
        return switch (e.signal()) {
            case "session" -> complete(e);
            case "presented" -> presented.saveAndFlush(AnswerPresented.builder()
                    .eventId(e.event()).sessionId(e.session()).turnId(e.turn()).answerId(e.answer())
                    .userIdHash(e.actor()).presentedAt(e.occurredAt()).presentationVersion(1)
                    .answerStatus("completed").source(e.source()).build()).getId();
            case "feedback" -> rate(e);
            default -> throw new IllegalStateException();
        };
    }

    private long complete(M3Event e) {
        // Avoid the generic coordinator's independent lock initializer on a first-ever session.
        locks.prepareIsolatedSession(e.producer(), e.session());
        var event = new SessionEventIngestRequest("1.0", e.event(), "TURN_COMPLETED", e.occurredAt(),
                e.producer(), e.session(), e.turn(), e.sequence(), null, null, null, null, "COMPLETED",
                null, Map.of("user_id_token", e.actor()));
        if (sessions.ingest(event).outcome() != SessionEventIngestOutcome.ACCEPTED)
            throw new IllegalStateException("M3_SESSION_NOT_ACCEPTED");
        return facts.findByProducerAndEventId(e.producer(), e.event()).orElseThrow().getId();
    }

    private long rate(M3Event e) {
        var current = feedback.findByAnswerIdAndUserIdHash(e.answer(), e.actor());
        AnswerFeedback row;
        if (e.priorRevision() == 0) {
            if (current.isPresent()) throw new IllegalStateException("M3_UNMANAGED_FEEDBACK");
            row = AnswerFeedback.builder().sessionId(e.session()).answerId(e.answer())
                    .userIdHash(e.actor()).createdAt(e.occurredAt()).build();
        } else {
            row = current.orElseThrow();
            feedback.preserveCurrentRating(row.getId());
        }
        row.setUpdatedAt(e.occurredAt());
        row.setRating(e.projectedRating());
        return feedback.saveAndFlush(row).getId();
    }

    boolean matches(M3Event e, long ref) {
        if (dual != null && !"session".equals(e.signal())) return dual.matches(e, ref);
        return switch (e.signal()) {
            case "session" -> facts.findById(ref).filter(f -> e.event().equals(f.getEventId())
                    && e.system().equals(f.getSystemKey()) && e.producer().equals(f.getProducer())
                    && e.session().equals(f.getSessionId()) && e.turn().equals(f.getTurnId())
                    && "TURN_COMPLETED".equals(f.getEventType()) && "COMPLETED".equals(f.getStatus())
                    && e.sequence() == f.getSequenceNo() && e.occurredAt().equals(f.getOccurredAt())).isPresent()
                    && projectedSession(e);
            case "presented" -> presented.findById(ref).filter(a -> e.event().equals(a.getEventId())
                    && e.session().equals(a.getSessionId()) && e.turn().equals(a.getTurnId())
                    && e.actor().equals(a.getUserIdHash()) && e.answer().equals(a.getAnswerId())
                    && e.occurredAt().equals(a.getPresentedAt()) && e.source().equals(a.getSource())
                    && Integer.valueOf(1).equals(a.getPresentationVersion())
                    && "completed".equals(a.getAnswerStatus())).isPresent();
            case "feedback" -> feedback.findById(ref).filter(f -> e.actor().equals(f.getUserIdHash())
                    && e.answer().equals(f.getAnswerId()) && e.session().equals(f.getSessionId())
                    && e.occurredAt().equals(f.getUpdatedAt()) && e.projectedRating().equals(f.getRating())).isPresent();
            default -> false;
        };
    }

    private boolean projectedSession(M3Event e) {
        return db.queryForObject("""
                select count(*) from sessions s
                  join session_turns t on t.system_key=s.system_key and t.producer=s.producer and t.session_id=s.session_id
                  join session_event_inbox i on i.system_key=s.system_key and i.producer=s.producer and i.session_id=s.session_id
                where s.system_key=? and s.producer=? and s.session_id=? and s.user_id=?
                  and t.turn_id=? and t.sequence_no=? and t.status='completed'
                  and i.event_id=? and i.sequence_no=t.sequence_no and i.status='PROCESSED'
                  and (? or (select count(*) from sessions where session_id=s.session_id)=1)
                """, Long.class, e.system(), e.producer(), e.session(), e.actor(),
                e.turn(), e.sequence(), e.event(), dual != null) == 1;
    }
}
