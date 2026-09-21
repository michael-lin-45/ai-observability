package com.observability.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.AuthUser;
import com.observability.repository.AuthUserRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;

import java.time.Instant;
import java.util.LinkedHashSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthVersionFilterTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void repositoryFailureInvalidatesSessionAndReturnsJson401() throws Exception {
        AuthUserRepository repository = mock(AuthUserRepository.class);
        SessionRegistry sessionRegistry = mock(SessionRegistry.class);
        AuthUser user = AuthUser.builder()
                .id(42L)
                .username("task3-query-error")
                .displayName("task3-query-error")
                .passwordHash("not-used")
                .enabled(true)
                .mustChangePassword(false)
                .failedAttempts(0)
                .passwordChangedAt(Instant.now())
                .authVersion(0)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .roles(new LinkedHashSet<>())
                .build();
        CurrentUserPrincipal principal = CurrentUserPrincipal.from(user);
        when(repository.findById(42L)).thenThrow(new IllegalStateException("database unavailable"));

        MockHttpSession session = new MockHttpSession();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/metrics/catalog");
        request.setSession(session);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));

        new AuthVersionFilter(repository, sessionRegistry,
                new JsonSecurityResponseWriter(new ObjectMapper()))
                .doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("AUTH_REQUIRED");
        assertThat(session.isInvalid()).isTrue();
        verify(chain, never()).doFilter(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }
}
