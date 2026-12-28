# T02 Diagnostic: QLT-024 (`WAITING_SOURCE`)

- **Date**: 2026-12-25
- **Metric**: `QLT-024` (Low-Confidence / Ambiguous Intent Routing Ratio)
- **Status**: `WAITING_SOURCE` (per approved decision A2 — no production changes made)
- **Diagnostic Test**: `D:\GitHub\openJiuwen-mobile-bank-intent-core\openJiuwen-mobile-bank-server\src\test\java\com\mobileagent\app\router\subgraph\CardL1bConfidenceDiagnosticTest.java`
- **Platform Contract Test (T01)**: `D:\cc\ai-observability\observability\backend\src\test\java\com\observability\metrics\CardIntentToolContractTest.java`

## Root Cause Findings (Static + Unit-Test Verified)

| Area | Exact Location | Verified Behavior |
|---|---|---|
| Prompt prose vs. JSON contract | `openJiuwen-mobile-bank-intent-core/openJiuwen-mobile-bank-server/src/main/resources/prompts/l1-intention.st` (L69, L72 vs. L89-L97, L100-L108, L111-L119) | Prose mentions `confidence=0.3~0.5` and `confidence=0.8~0.95`, but the JSON output schema and both few-shot JSON examples omit `"confidence"`. |
| Missing-field default fallback | `openJiuwen-mobile-bank-intent-core/openJiuwen-mobile-bank-server/src/main/java/com/mobileagent/app/router/subgraph/SubGraphRouter.java` (L224) | `double confidence = node.has("confidence") ? node.get("confidence").asDouble() : 0.7;` silently substitutes `0.7` when the model omits `"confidence"`. |
| Parse/exception fallback | `SubGraphRouter.java` (L127, L258) | On LLM call exception (L127) or JSON parse failure (L258), returns hardcoded `confidence(0.3)` and `intentName("UNKNOWN")`. |
| Reserved unused threshold | `openJiuwen-mobile-bank-intent-core/openJiuwen-mobile-bank-server/src/main/resources/application.yml` (L145) & `SubGraphProperties.java` (L85) | `routing.confidence.disambiguation-threshold: 0.70` is commented as reserved/unused and is not referenced by `SubGraphResolver`. |
| Bypass-only threshold | `application.yml` (L146-L147) & `SubGraphResolver.java` (L23, L31-L32, L139) | `routing.confidence.high-confidence-bypass: 0.85` (with `candidate-count-threshold: 2`) only skips disambiguation when `phase2.isAmbiguous()` is true and `candidateIntents.size() <= candidateCountThreshold`. |

## Why Fallback Values Cannot Feed `QLT-024`

1. The `0.7` default on absent `"confidence"` and the `0.3` fallback on parse/exception failures are synthetic defaults, not explicit model-predicted confidence values.
2. Emitting `ai.intent.routing.total` from `0.7` / `0.3` fallbacks would fabricate low-confidence/normal-confidence buckets and distort `QLT-024`.
3. `T01` (`CardIntentToolContractTest`) verifies that once explicit predictions are emitted as `ai.intent.routing.total`, the observability platform correctly ingests `Wave5RawLifecycleProjection.RAW_INTENT_ROUTING_ID` and derives `QLT-024` via union semantics (1 count per turn, strict `< threshold`, no double-counting when both `confidence_bucket=low` and `ambiguous=true`).

## Exact Conditions to Unblock `QLT-024`

1. Update the L1b prompt contract (`l1-intention.st` JSON schema and examples) so the model emits an explicit numeric `"confidence"` in `[0, 1]`.
2. Distinguish confidence provenance explicitly inside L1b parsing (`EXPLICIT_MODEL` finite `[0, 1]` vs. `MISSING` / `INVALID` / `DEFAULT_FALLBACK` / `RULE`) so only `EXPLICIT_MODEL` predictions participate in `confidence_bucket` accounting.
3. Approve and version the low-confidence threshold policy (`confidence_threshold_version`) separately from the disambiguation bypass knob (`high-confidence-bypass: 0.85`).
4. Emit `ai.intent.routing.total` once per routed turn with allow-listed tags (`confidence_bucket`, `ambiguous`, `confidence_threshold_version`) from the registered credit-card producer and verify end-to-end with real LLM traffic.
