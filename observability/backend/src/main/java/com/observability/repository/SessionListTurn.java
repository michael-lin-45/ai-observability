package com.observability.repository;

import com.observability.model.SessionTurn;

/** Narrow, read-only list projection. Transcript and response bodies stay in the detail query. */
public record SessionListTurn(String systemKey, String producer, String sessionId, String intent,
                              Long durationMs, Integer tokens, String traceId, String agentPath) {
    public SessionTurn asTurn() {
        return SessionTurn.builder().systemKey(systemKey).producer(producer).sessionId(sessionId)
                .intent(intent).durationMs(durationMs).tokens(tokens).traceId(traceId).agentPath(agentPath).build();
    }
}
