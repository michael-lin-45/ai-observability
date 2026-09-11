package com.observability.repository;

import com.observability.model.AnswerFeedback;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AnswerFeedbackRepository extends JpaRepository<AnswerFeedback, Long> {

    Optional<AnswerFeedback> findByAnswerIdAndUserIdHash(String answerId, String userIdHash);

    List<AnswerFeedback> findAllByCreatedAtBetween(Instant from, Instant to);
}
