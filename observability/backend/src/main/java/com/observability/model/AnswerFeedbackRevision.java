package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;

/** A previous rating and the instant when it took effect. */
@Entity
@Immutable
@Table(name = "answer_feedback_revision", uniqueConstraints = @UniqueConstraint(
        name = "uk_answer_feedback_revision", columnNames = {"feedback_id", "effective_at"}))
public class AnswerFeedbackRevision {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "feedback_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private AnswerFeedback feedback;

    @Column(nullable = false, length = 16)
    private String rating;

    @Column(name = "effective_at", nullable = false)
    private Instant effectiveAt;

    protected AnswerFeedbackRevision() {
    }

    public AnswerFeedback asFeedback() {
        return AnswerFeedback.builder()
                .sessionId(feedback.getSessionId())
                .answerId(feedback.getAnswerId())
                .userIdHash(feedback.getUserIdHash())
                .rating(rating)
                .createdAt(feedback.getCreatedAt())
                .updatedAt(effectiveAt)
                .build();
    }
}
