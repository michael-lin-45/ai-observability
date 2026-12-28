package com.observability.m3;

import com.observability.metrics.OnlineMetricLedger;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AuthUserRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class M3AccessTest {
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("observability.m3.tenant","11111111-1111-1111-1111-111111111111")
            .withProperty("observability.m3.release","22222222-2222-2222-2222-222222222222")
            .withProperty("observability.m3.app","33333333-3333-3333-3333-333333333333")
            .withProperty("observability.m1.producers","dfa").withProperty("OBS_INGEST_SYSTEMS","df-a")
            .withProperty("OBS_INGEST_WRITERS","a".repeat(64)+":df-a:dfa")
            .withProperty("observability.metrics.cache.enabled","false");

    M3AccessTest() {
        env.setActiveProfiles("m3-dify","m1-committed","m1-online");
    }

    private M3Domain domain() {
        var online = mock(OnlineMetricLedger.class);
        when(online.system()).thenReturn("df-a");
        return new M3Domain(mock(JdbcTemplate.class), env, online);
    }

    @Test
    void refusesSharedBindingAndDisablesTestFaultInNormalProfile() {
        env.setProperty("observability.m3.rollback","b".repeat(64));
        assertThat(domain().rollback).isEmpty();
        env.setProperty("OBS_INGEST_WRITERS","a".repeat(64)+":df-a:dfa,"+"b".repeat(64)+":df-b:dfb");
        assertThatThrownBy(this::domain).hasMessage("M3_ISOLATION_REQUIRED");
    }

    @Test
    void receiptsRequireExactDomainFreshPermissionAndPairedScope() {
        var ledger = mock(M3Ledger.class);
        var users = mock(AuthUserRepository.class);
        var scopes = mock(SystemScopeService.class);
        var controller = new M3Controller(ledger, domain(), users, scopes);
        var permission = PermissionCodes.OBS_ADMIN_DIAGNOSTICS;
        var role = AuthRole.builder().code("DIAGNOSTIC").permissions(Set.of(AuthPermission.builder().code(permission).build())).build();
        var user = AuthUser.builder().id(4L).username("auditor").enabled(true).roles(Set.of(role)).build();
        var principal = CurrentUserPrincipal.from(user);
        when(users.findByUsername("auditor")).thenReturn(Optional.of(user));
        var request = new MockHttpServletRequest("GET","/api/v1/admin/m3/receipts");
        request.setParameter("system","df-a");
        request.setParameter("producer","dfa");
        request.setParameter("signal","session");
        request.setParameter("event","a".repeat(64));
        request.setParameter("point","0");
        assertThatThrownBy(() -> controller.read(principal,request)).isInstanceOf(AccessDeniedException.class);
        request.setCookies(new Cookie("OBSSESSION",request.getSession().getId()));
        assertThatThrownBy(() -> controller.read(principal,request)).isInstanceOf(AccessDeniedException.class);
        when(scopes.requireReadableSystems("df-a",permission,principal)).thenReturn(List.of("df-a"));
        assertThat(controller.read(principal,request).getStatusCode().value()).isEqualTo(200);
        request.setParameter("system","df-b");
        assertThatThrownBy(() -> controller.read(principal,request)).isInstanceOf(AccessDeniedException.class);
        request.setParameter("system","df-a");
        user.setRoles(Set.of());
        assertThatThrownBy(() -> controller.read(principal,request)).isInstanceOf(AccessDeniedException.class);
        verify(ledger, only()).lookup("session","a".repeat(64));
    }
}
