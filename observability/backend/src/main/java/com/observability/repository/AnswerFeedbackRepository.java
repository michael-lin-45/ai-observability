package com.observability.repository;

import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerFeedbackRevision;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AnswerFeedbackRepository extends JpaRepository<AnswerFeedback, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AnswerFeedback> findByAnswerIdAndUserIdHash(String answerId, String userIdHash);

    List<AnswerFeedback> findAllByCreatedAtBetween(Instant from, Instant to);

    @Modifying
    @Query(value = """
            INSERT INTO answer_feedback_revision (feedback_id, rating, effective_at)
            SELECT id, rating, updated_at FROM answer_feedback WHERE id = :feedbackId
            """, nativeQuery = true)
    void preserveCurrentRating(@Param("feedbackId") long feedbackId);

    @Query("""
            SELECT revision FROM AnswerFeedbackRevision revision JOIN FETCH revision.feedback feedback
            WHERE feedback.createdAt BETWEEN :from AND :to AND revision.effectiveAt <= :to
            """)
    List<AnswerFeedbackRevision> findRevisionsForFeedbackCreatedBetween(@Param("from") Instant from,
            @Param("to") Instant to);
}
