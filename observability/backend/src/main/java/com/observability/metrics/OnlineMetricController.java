package com.observability.metrics;

import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

@RestController
@Profile("m1-online")
@RequestMapping("/api/v1/admin/m1")
class OnlineMetricController {
    private final OnlineMetricLedger ledger;
    private final SystemScopeService scopes;

    private final OnlineSignalLedger signals;

    OnlineMetricController(OnlineMetricLedger ledger, SystemScopeService scopes, OnlineSignalLedger signals) {
        this.signals = signals;
        this.ledger = ledger;
        this.scopes = scopes;
    }

    private void authorize(CurrentUserPrincipal principal, String system, boolean write) {
        if (principal == null || !ledger.system().equals(system)
                || !scopes.requireReadableSystems(system,principal).contains(system)
                || (write && !principal.getRoleCodes().contains(SystemScopeService.ADMIN_ROLE)))
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
    }

    @GetMapping("/signals")
    Object signals(@AuthenticationPrincipal CurrentUserPrincipal user, @RequestParam String system,
                   @RequestParam String producer, @RequestParam String signal, @RequestParam String event) {
        authorize(user,system,false);
        return Map.of("data",signals.lookup(producer,signal,event));
    }

    @GetMapping("/receipts")
    Object receipts(@AuthenticationPrincipal CurrentUserPrincipal user, @RequestParam String system,
                    @RequestParam String producer, @RequestParam String event) {
        authorize(user,system,false);
        return Map.of("data",ledger.lookup(producer,event));
    }

    @GetMapping("/state")
    Object state(@AuthenticationPrincipal CurrentUserPrincipal user, @RequestParam String system) {
        authorize(user,system,false);
        return Map.of("data",ledger.state());
    }

    record Seal(String system, String producer, long last, Instant through) {}

    @PostMapping("/seal")
    Object seal(@AuthenticationPrincipal CurrentUserPrincipal user, @RequestBody Seal seal) {
        authorize(user,seal.system(),true);
        return Map.of("data",ledger.seal(seal.producer(),seal.last(),seal.through()));
    }
}

@RestController
@Profile("m1-online & m1-isolated-test")
@RequestMapping("/api/v1/admin/m1/test")
class OnlineTestController {
    private final OnlineMetricLedger ledger;

    OnlineTestController(OnlineMetricLedger ledger) { this.ledger = ledger; }

    record Control(Instant now, Integer passes) {}

    @PostMapping("/control")
    Object control(@AuthenticationPrincipal CurrentUserPrincipal user, @RequestBody Control control) {
        if (user == null || !user.getRoleCodes().contains(SystemScopeService.ADMIN_ROLE))
            throw new AccessDeniedException("TEST_ADMIN_REQUIRED");
        if (control.now() != null) ledger.time(control.now());
        return Map.of("data",ledger.barrier(control.passes() == null ? -1 : control.passes()));
    }
}

@RestControllerAdvice(assignableTypes = com.observability.controller.OtlpV1Receiver.class)
@Profile("m1-online")
class OnlineFailureResponse {
    @ExceptionHandler(MetricIngestException.class)
    org.springframework.http.ResponseEntity<Void> unavailable() {
        return org.springframework.http.ResponseEntity.status(503).build();
    }
}
