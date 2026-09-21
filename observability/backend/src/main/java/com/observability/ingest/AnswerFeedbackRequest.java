package com.observability.ingest;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Strict public answer-level feedback payload. */
@JsonIgnoreProperties(ignoreUnknown = false)
public class AnswerFeedbackRequest {

    @JsonAlias("session_id")
    private String sessionId;
    @JsonAlias("message_id")
    private String messageId;
    private String rating;
    private String reason;

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }
    public String getRating() { return rating; }
    public void setRating(String rating) { this.rating = rating; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("unknown field: " + name);
    }
}
