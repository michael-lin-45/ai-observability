package com.observability.service;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConversionFunnelServiceTest {

    @Test
    void emptyWindowDoesNotFabricateASession() {
        SessionRepository repo = mock(SessionRepository.class);
        when(repo.findByTimeRange(any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        ConversionFunnelService service = new ConversionFunnelService(repo);

        Map<String, Object> funnel = service.getFunnel(Instant.now().minusSeconds(60), Instant.now());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = (List<Map<String, Object>>) funnel.get("stages");
        assertThat(stages.get(0).get("stage")).isEqualTo("进入会话");
        assertThat(stages.get(0).get("count")).isEqualTo(0L);
        assertThat(((Number) stages.get(0).get("rate")).doubleValue()).isEqualTo(0.0);
    }
}
