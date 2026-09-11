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
 * Answer-level feedback fact. Session-level satisfaction is intentionally kept
 * on {@link Session} for BUS-015 and must not be used as a substitute here.
 */
@Entity
@Table(
        name = "answer_feedback",
        indexes = {
                @Index(name = "idx_answer_feedback_session", columnList = "session_id"),
                @Index(name = "idx_answer_feedback_created", columnList = "created_at")
        },
        uniqueConstraints = @UniqueConstraint(
                name = "uk_answer_feedback_user",
                columnNames = {"answer_id", "user_id_hash"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnswerFeedback {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false, length = 128)
    private String sessionId;

    @Column(name = "answer_id", nullable = false, length = 128)
    private String answerId;

    /** SHA-256 of the owning user identifier; raw user identifiers are not stored. */
    @Column(name = "user_id_hash", nullable = false, length = 64)
    private String userIdHash;

    /** satisfied | neutral | unsatisfied */
    @Column(nullable = false, length = 16)
    private String rating;

    @Column(length = 512)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
