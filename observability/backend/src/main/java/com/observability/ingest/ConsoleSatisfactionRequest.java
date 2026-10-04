package com.observability.ingest;

/** Console-only fields; the anonymous DTO deliberately does not accept identity claims. */
public class ConsoleSatisfactionRequest extends AnswerFeedbackRequest {
    private String systemKey;
    private String producer;
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getProducer() { return producer; }
    public void setProducer(String producer) { this.producer = producer; }
}
