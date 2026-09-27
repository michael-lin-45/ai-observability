package com.observability.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "obs_system_producer")
public class ObsSystemProducer {

    @Id
    @Column(nullable = false, length = 64)
    private String producer;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public String getProducer() { return producer; }
    public void setProducer(String producer) { this.producer = producer; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
