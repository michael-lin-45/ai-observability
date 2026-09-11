package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Client-confirmed answer presentation fact.  A completed server turn is not
 * enough to enter the QLT denominator: the answer must have been rendered by
 * the mobile UI and therefore be eligible for the thumbs controls.
 */
@Entity
@Table(
        name = "answer_presented",
        indexes = {
                @Index(name = "idx_answer_presented_time", columnList = "presented_at"),
                @Index(name = "idx_answer_presented_session", columnList = "session_id"),
                @Index(name = "idx_answer_presented_answer", columnList = "answer_id")
        },
        uniqueConstraints = @UniqueConstraint(
                name = "uk_answer_presented_event", columnNames = "event_id"))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnswerPresented {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, length = 128)
    private String eventId;

    @Column(name = "session_id", nullable = false, length = 128)
    private String sessionId;

    @Column(name = "turn_id", nullable = false, length = 128)
    private String turnId;

    @Column(name = "answer_id", nullable = false, length = 128)
    private String answerId;

    @Column(name = "user_id_hash", nullable = false, length = 64)
    private String userIdHash;

    @Column(length = 64)
    private String intent;

    @Column(name = "answer_status", nullable = false, length = 32)
    private String answerStatus;

    @Column(name = "presented_at", nullable = false)
    private Instant presentedAt;

    @Column(name = "presentation_version")
    private Integer presentationVersion;

    @Column(length = 64)
    private String source;

    @Column(name = "app_version", length = 32)
    private String appVersion;
}
