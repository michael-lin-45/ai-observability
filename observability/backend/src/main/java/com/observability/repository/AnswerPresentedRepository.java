package com.observability.repository;

import com.observability.model.AnswerPresented;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface AnswerPresentedRepository extends JpaRepository<AnswerPresented, Long> {

    @Query("SELECT a FROM AnswerPresented a WHERE a.presentedAt >= :from "
            + "AND a.presentedAt <= :to ORDER BY a.presentedAt ASC")
    List<AnswerPresented> findAllByPresentedAtBetween(
            @Param("from") Instant from, @Param("to") Instant to);

    boolean existsBySessionIdAndAnswerId(String sessionId, String answerId);

    List<AnswerPresented> findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc(
            String sessionId, String answerId);
}
