package com.observability.service;

import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.model.Session;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SatisfactionServiceAnswerFeedbackTest {

    private static final String PRESENTED_USER_HASH = "a".repeat(64);

    @Mock
    private SessionRepository sessionRepository;

    @Mock
    private SessionTurnRepository sessionTurnRepository;

    @Mock
    private AnswerFeedbackRepository answerFeedbackRepository;

    @Mock
    private AnswerPresentedRepository answerPresentedRepository;

    @InjectMocks
    private SatisfactionService service;

    @Test
    void answerFeedbackIsPersistedWithoutMutatingSessionSatisfaction() {
        Session session = Session.builder().sessionId("s-1").systemKey("mbank-demo").producer("mobile-ai-bank-agent").userId("user-1").build();
        when(sessionRepository.findBySessionIdIn(List.of("s-1"))).thenReturn(List.of(session));
        when(answerPresentedRepository.findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc("s-1", "a-1"))
                .thenReturn(List.of(presented("s-1", "a-1", PRESENTED_USER_HASH)));
        when(answerFeedbackRepository.findByAnswerIdAndUserIdHash(eq("a-1"), any()))
                .thenReturn(Optional.empty());

        assertThat(service.submitSatisfaction("s-1", "a-1", "satisfied", "helpful")).isTrue();

        ArgumentCaptor<AnswerFeedback> captor = ArgumentCaptor.forClass(AnswerFeedback.class);
        verify(answerFeedbackRepository).save(captor.capture());
        AnswerFeedback saved = captor.getValue();
        assertThat(saved.getSessionId()).isEqualTo("s-1");
        assertThat(saved.getAnswerId()).isEqualTo("a-1");
        assertThat(saved.getUserIdHash()).hasSize(64).doesNotContain("user-1");
        assertThat(saved.getRating()).isEqualTo("satisfied");
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();
        verify(sessionRepository, never()).save(any(Session.class));
    }

    @Test
    void sameAnswerAndUserIsUpdatedIdempotently() {
        Session session = Session.builder().sessionId("s-1").systemKey("mbank-demo").producer("mobile-ai-bank-agent").userId("user-1").build();
        Instant firstVoteAt = Instant.parse("2026-12-03T10:00:00Z");
        AnswerFeedback existing = AnswerFeedback.builder()
                .id(1L)
                .sessionId("s-1")
                .answerId("a-1")
                .userIdHash("8b3f2b2f6e7b9f7f6d3e2c17f0db2f6f2e5a9b7f2e1f6a6d1d8d7c6b5a4f3e2d")
                .rating("satisfied")
                .reason("old")
                .createdAt(firstVoteAt)
                .updatedAt(firstVoteAt)
                .build();
        when(sessionRepository.findBySessionIdIn(List.of("s-1"))).thenReturn(List.of(session));
        when(answerPresentedRepository.findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc("s-1", "a-1"))
                .thenReturn(List.of(presented("s-1", "a-1", existing.getUserIdHash())));
        when(answerFeedbackRepository.findByAnswerIdAndUserIdHash(eq("a-1"), any()))
                .thenReturn(Optional.of(existing));

        assertThat(service.submitSatisfaction("s-1", "a-1", "unsatisfied", "changed")).isTrue();

        verify(answerFeedbackRepository).preserveCurrentRating(1L);
        verify(answerFeedbackRepository).save(existing);
        assertThat(existing.getRating()).isEqualTo("unsatisfied");
        assertThat(existing.getReason()).isEqualTo("changed");
        assertThat(existing.getUpdatedAt()).isNotNull();
        verify(sessionRepository, never()).save(any(Session.class));
    }

    @Test
    void feedbackForAnAnswerThatWasNotPresentedIsRejected() {
        when(answerPresentedRepository.findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc("s-1", "a-missing"))
                .thenReturn(List.of());

        assertThat(service.submitSatisfaction("s-1", "a-missing", "satisfied", null)).isFalse();
        verify(answerFeedbackRepository, never()).save(any(AnswerFeedback.class));
        verify(answerPresentedRepository)
                .findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc("s-1", "a-missing");
    }

    @Test
    void presentedAnswerAcceptsFeedbackBeforeSessionProjectionExists() {
        AnswerPresented presented = presented("s-late", "a-1", PRESENTED_USER_HASH);
        when(sessionRepository.findBySessionIdIn(List.of("s-late"))).thenReturn(List.of());
        when(answerPresentedRepository.findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc("s-late", "a-1"))
                .thenReturn(List.of(presented));
        when(answerFeedbackRepository.findByAnswerIdAndUserIdHash("a-1", PRESENTED_USER_HASH))
                .thenReturn(Optional.empty());

        assertThat(service.submitSatisfaction("s-late", "a-1", "satisfied", null)).isTrue();

        ArgumentCaptor<AnswerFeedback> captor = ArgumentCaptor.forClass(AnswerFeedback.class);
        verify(answerFeedbackRepository).save(captor.capture());
        assertThat(captor.getValue().getUserIdHash()).isEqualTo(PRESENTED_USER_HASH);
        assertThat(captor.getValue().getSessionId()).isEqualTo("s-late");
    }

    @Test
    void missingMessageIdKeepsLegacySessionScope() {
        Session session = Session.builder().sessionId("s-1").systemKey("mbank-demo").producer("mobile-ai-bank-agent").userId("user-1").build();
        when(sessionRepository.findBySessionIdIn(java.util.List.of("s-1"))).thenReturn(java.util.List.of(session));

        assertThat(service.submitSatisfaction("s-1", null, "neutral", "session reason")).isTrue();

        assertThat(session.getSatisfactionRating()).isEqualTo("neutral");
        assertThat(session.getSatisfactionReason()).isEqualTo("session reason");
        verify(sessionRepository).save(session);
        verify(answerFeedbackRepository, never()).save(any(AnswerFeedback.class));
    }

    private static AnswerPresented presented(String sessionId, String answerId, String userIdHash) {
        return AnswerPresented.builder()
                .sessionId(sessionId)
                .turnId(answerId)
                .answerId(answerId)
                .userIdHash(userIdHash)
                .answerStatus("COMPLETED")
                .build();
    }
}
