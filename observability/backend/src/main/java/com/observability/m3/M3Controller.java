package com.observability.m3;

import com.observability.repository.AuthUserRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.IngestServicePrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

@RestController
@Profile({"m3-dify", "m3-dify-dual"})
class M3Controller {
    private final M3Ledger ledger;
    private final M3Domain domain;
    private final AuthUserRepository users;
    private final SystemScopeService scopes;

    M3Controller(M3Ledger ledger, M3Domain domain, AuthUserRepository users, SystemScopeService scopes) {
        this.ledger = ledger;
        this.domain = domain;
        this.users = users;
        this.scopes = scopes;
    }

    @PostMapping("/v1/m3/events")
    ResponseEntity<?> write(@AuthenticationPrincipal IngestServicePrincipal writer, HttpServletRequest request) {
        M3Event event;
        try {
            String type = request.getContentType();
            if (type == null || !"application/json".equalsIgnoreCase(type.split(";", 2)[0].trim())
                    || request.getQueryString() != null || request.getHeader("Content-Encoding") != null)
                return ResponseEntity.badRequest().build();
            event = M3Event.parse(request.getInputStream().readNBytes(4097));
        } catch (IOException | IllegalArgumentException invalid) {
            return ResponseEntity.badRequest().build();
        }
        var receipt = ledger.submit(writer, event);
        int status = switch (receipt.outcome()) {
            case "COMMITTED", "DUPLICATE" -> 200;
            case "CONFLICT" -> 409;
            default -> 422;
        };
        return ResponseEntity.status(status).body(Map.of("data", receipt));
    }

    @GetMapping("/api/v1/admin/m3/receipts")
    ResponseEntity<?> read(@AuthenticationPrincipal CurrentUserPrincipal principal, HttpServletRequest request) {
        if (principal == null || request.getHeader("Authorization") != null || request.getSession(false) == null
                || request.getCookies() == null || Arrays.stream(request.getCookies())
                .noneMatch(c -> "OBSSESSION".equals(c.getName()) && request.getSession(false).getId().equals(c.getValue())))
            throw new AccessDeniedException("M3_SESSION_REQUIRED");

        var params = request.getParameterMap();
        if (!params.keySet().equals(Set.of("system", "producer", "signal", "event", "point"))
                || params.values().stream().anyMatch(values -> values.length != 1))
            return ResponseEntity.badRequest().build();
        var signal = request.getParameter("signal");
        var event = request.getParameter("event");
        if (!"0".equals(request.getParameter("point")) || !M3Event.SIGNALS.contains(signal) || !event.matches(M3Event.KEY))
            return ResponseEntity.badRequest().build();
        String permission = PermissionCodes.OBS_ADMIN_DIAGNOSTICS;
        var fresh = users.findByUsername(principal.getUsername()).map(CurrentUserPrincipal::from)
                .orElseThrow(() -> new AccessDeniedException("M3_REVOKED"));
        var selected = domain.select(request.getParameter("system"));
        if (!selected.producer().equals(request.getParameter("producer"))
                || !principal.equals(fresh) || fresh.getAuthVersion() != principal.getAuthVersion()
                || !fresh.isEnabled() || fresh.isMustChangePassword() || !fresh.isAccountNonLocked()
                || !fresh.getPermissionCodes().contains(permission)
                || !scopes.requireReadableSystems(selected.system(), permission, fresh).contains(selected.system()))
            throw new AccessDeniedException("M3_REVOKED");
        return ResponseEntity.ok(Map.of("data", domain.dual ? ledger.lookup(selected, signal, event) : ledger.lookup(signal, event)));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Void> denied() {
        return ResponseEntity.status(403).build();
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(503).build();
    }
}
