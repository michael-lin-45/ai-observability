package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.service.SatisfactionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SatisfactionControllerAnswerFeedbackTest {

    @Mock
    private SatisfactionService satisfactionService;

    @Test
    void messageIdIsForwardedAndResponseDeclaresAnswerScope() {
        SatisfactionController controller = new SatisfactionController(satisfactionService);
        when(satisfactionService.submitSatisfaction("s-1", "ai-1", "satisfied", "helpful"))
                .thenReturn(true);

        ApiResponse<Map<String, Object>> response = controller.submitSatisfaction(new LinkedHashMap<>(Map.of(
                "sessionId", "s-1",
                "messageId", "ai-1",
                "rating", "satisfied",
                "reason", "helpful")));

        assertThat(response.getCode()).isZero();
        assertThat(response.getData())
                .containsEntry("scope", "ANSWER")
                .containsEntry("messageId", "ai-1");
        verify(satisfactionService).submitSatisfaction("s-1", "ai-1", "satisfied", "helpful");
    }

    @Test
    void missingMessageIdRemainsSessionScope() {
        SatisfactionController controller = new SatisfactionController(satisfactionService);
        when(satisfactionService.submitSatisfaction("s-1", "neutral", "session"))
                .thenReturn(true);

        ApiResponse<Map<String, Object>> response = controller.submitSatisfaction(new LinkedHashMap<>(Map.of(
                "sessionId", "s-1",
                "rating", "neutral",
                "reason", "session")));

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).containsEntry("scope", "SESSION");
        verify(satisfactionService).submitSatisfaction("s-1", "neutral", "session");
    }
}
