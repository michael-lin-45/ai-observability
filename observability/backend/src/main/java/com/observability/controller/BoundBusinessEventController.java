/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 */
package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.BoundInteractionService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Machine ingest path for bound card interactions (79 supplement §5.1).
 *
 * <p>Default off: {@code observability.bound-interaction.enabled=true} plus key material
 * under {@code observability.bound-interaction.keys.<keyId>} (base64, vault-sourced, kept
 * out of URLs and logs). The page sends only the binding and one allowed action; every
 * identity comes from the verified payload.</p>
 */
@RestController
@RequestMapping("/api/v1/ingest")
@ConditionalOnProperty(name = "observability.bound-interaction.enabled", havingValue = "true")
public class BoundBusinessEventController {

    private final BoundInteractionService service;

    public BoundBusinessEventController(BoundInteractionService service) {
        this.service = service;
    }

    @PostMapping("/purchase-flow")
    public ResponseEntity<ApiResponse<Map<String, Object>>> purchase(@RequestBody Map<String, String> body) {
        return respond(() -> {
            var receipt = service.acceptPurchase(body.get("binding"));
            return Map.of("eventId", receipt.eventId(), "flowId", receipt.flowId(), "replay", receipt.replay());
        });
    }

    @PostMapping("/bound-business-events")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ingest(@RequestBody Map<String, String> body) {
        return respond(() -> {
            BoundInteractionService.Receipt receipt = service.accept(body.get("binding"), body.get("action"));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("eventId", receipt.eventId());
            data.put("replay", receipt.replay());
            return data;
        });
    }

    private ResponseEntity<ApiResponse<Map<String, Object>>> respond(
            java.util.function.Supplier<Map<String, Object>> action) {
        try {
            return ResponseEntity.ok(ApiResponse.ok(action.get()));
        } catch (BoundInteractionService.BadRequestException invalid) {
            return ResponseEntity.badRequest().body(ApiResponse.error(40001, "BOUND_INTERACTION_INVALID"));
        } catch (BoundInteractionService.UnauthorizedException unverified) {
            return ResponseEntity.status(401).body(ApiResponse.error(40101, "BOUND_INTERACTION_UNVERIFIED"));
        } catch (BoundInteractionService.ExpiredException expired) {
            return ResponseEntity.status(403).body(ApiResponse.error(40301, "BOUND_INTERACTION_EXPIRED"));
        } catch (BoundInteractionService.UnregisteredException unregistered) {
            return ResponseEntity.status(403).body(ApiResponse.error(40302, "BOUND_INTERACTION_UNREGISTERED"));
        } catch (BoundInteractionService.ConflictException conflict) {
            return ResponseEntity.status(409).body(ApiResponse.error(40901, "BOUND_INTERACTION_CONFLICT"));
        }
    }
}
