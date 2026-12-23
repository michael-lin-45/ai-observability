package com.observability.metrics;

import com.observability.model.SpanEntity;
import com.observability.repository.SpanRepository;
import com.observability.session.SessionEventIngestResult;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Session outcomes join the existing session transaction. Span writes serialize on the same domain lock. */
@Component
@Profile("m1-online")
public class OnlineSignalLedger {
    private final String system;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final SpanRepository spans;

    public OnlineSignalLedger(OnlineMetricLedger ledger, JdbcTemplate db, PlatformTransactionManager manager,
                              SpanRepository spans) {
        this.spans = spans;
        system = ledger.system();
        this.db = db;
        tx = new TransactionTemplate(manager);
    }

    public boolean applies(String key) { return system.equals(key); }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private void record(String producer, String signal, String event, String result, String reason) {
        db.update("insert into m1_signal_receipt(domain_key,producer,signal,event_digest,outcome,reason) "
                + "values(?,?,?,?,?,?)",system,producer,signal,hash(event),result,reason);
    }

    public void session(String producer, String event, SessionEventIngestResult result) {
        record(producer,"session",event,result.outcome().name(),result.reasonCode());
    }

    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    private static List<?> envelope(SpanEntity span) {
        return Arrays.asList(span.getParentSpanId(),span.getServiceName(),span.getOperationName(),span.getKind(),
                micros(span.getStartTime()),micros(span.getEndTime()),span.getStatusCode(),span.getAttributes(),
                span.getIoPromptMasked(),span.getIoResponseMasked(),span.getGraphNodeInput(),span.getGraphNodeOutput());
    }

    public boolean span(SpanEntity span) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            db.queryForObject("select revision from m1_state where domain_key=? for update",Long.class,system);
            String event = span.getTraceId() + "/" + span.getSpanId();
            var prior = spans.findByTraceIdAndSystemKeyOrderByStartTimeAsc(span.getTraceId(),system)
                    .stream().filter(s -> Objects.equals(span.getSpanId(),s.getSpanId())).findFirst();
            if (prior.isPresent()) {
                boolean same = envelope(prior.get()).equals(envelope(span));
                record(span.getServiceName(),"span",event,same ? "DUPLICATE" : "CONFLICT",
                        same ? null : "SPAN_CONTENT_CONFLICT");
                return false;
            }
            spans.saveAndFlush(span);
            record(span.getServiceName(),"span",event,"COMMITTED",null);
            return true;
        }));
    }

    List<Map<String,Object>> lookup(String producer, String signal, String event) {
        return db.queryForList("select receipt_id,signal,outcome,reason from m1_signal_receipt "
                + "where domain_key=? and producer=? and signal=? and event_digest=? order by receipt_id",
                system,producer,signal,hash(event));
    }
}
