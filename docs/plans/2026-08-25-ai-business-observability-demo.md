# AI Business Observability DEMO Implementation Plan

> **For Codex:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task with review checkpoints.

**Goal:** 在不破坏现有 Kafka、Advisor/AOP、Session/Trace 页面和业务 Graph 的前提下，交付可回放 Session、Graph 三级 Trace、84 项指标治理、日志、最小告警、AI 洞察，以及 Prometheus/无 Prometheus 双查询路径。

**Architecture:** 主应用以 Spring AI Alibaba Graph 为业务边界，OTel/OTLP 传 Trace/Metrics/Logs，事务 Outbox 传 Session/业务事件。observability backend 通过 Port/Adapter 同时支持 Prometheus 热查询和 SQL 聚合，Redis 仅作缓存。DEMO 使用可靠 HTTP Dispatcher；生产再切 HA MQ/CDC，并按条件启用 Flink。

**Tech Stack:** Java 17, Spring Boot 3.5.5, Spring AI 1.1.2, Spring AI Alibaba Graph 1.1.2.x, Micrometer Observation, OpenTelemetry Java Agent/Collector, Prometheus, Redis, H2（DEMO）, 银行信创 DB adapter（生产）, React 18, Vite, Ant Design, ECharts, Vitest, JUnit 5.

**Specification:** `docs/specs/AI业务可观测落地设计规格-v1.5-Trace详情视觉升级-0829.md`（原 v1.0 已归档 `docs/specs/backup/`）

---

## Task 1: 锁定依赖、Collector 和安全基线

**Files:**

- Modify: `pom.xml`
- Modify: `src/main/resources/application.yml`
- Create: `src/main/resources/observability/metric-catalog-v1.yaml`
- Create: `src/main/resources/observability/redaction-policy-v1.yaml`
- Modify: `observability/otel-collector/config.yaml`
- Create: `observability/otel-collector/config-demo.yaml`
- Create: `observability/otel-collector/config-prod-ha.example.yaml`
- Create: `docs/specs/observability-version-lock.md`
- Test: `src/test/java/com/mobileagent/app/observability/ObservabilityConfigurationTest.java`

**Step 1: Write the failing configuration test**

```java
@SpringBootTest(properties = {
    "observability.trace.include-prompt=false",
    "observability.trace.include-completion=false"
})
class ObservabilityConfigurationTest {
    @Autowired ObservabilityProperties properties;

    @Test void sensitivePayloadIsDisabledByDefault() {
        assertThat(properties.trace().includePrompt()).isFalse();
        assertThat(properties.trace().includeCompletion()).isFalse();
    }
}
```

**Step 2: Run it and confirm RED**

Run: `mvnw.cmd -Dtest=ObservabilityConfigurationTest test`  
Expected: FAIL because `ObservabilityProperties` does not exist.

**Step 3: Implement the minimum configuration model**

- Add typed `@ConfigurationProperties(prefix="observability")`.
- Default Prompt/Completion/Graph State inclusion to false.
- Pin the exact tested Spring AI Alibaba/OTel versions; record `mvn dependency:tree` evidence in the version lock document.
- Remove tail sampling from the authoritative Collector pipeline.
- Put `memory_limiter` first, then context/transform, then batch; use finite retry and explicit failure telemetry.
- Ensure Collector configuration and binary are the same release before proceeding.

**Step 4: Validate**

Run:

```text
mvnw.cmd -Dtest=ObservabilityConfigurationTest test
observability\otel-collector\otelcol-contrib.exe validate --config observability\otel-collector\config-demo.yaml
```

Expected: test PASS; Collector config PASS; no `tail_sampling` in the authoritative pipeline.

**Step 5: Commit**

```text
git add pom.xml src/main/resources observability/otel-collector docs/specs/observability-version-lock.md src/test
git commit -m "chore: lock observability baseline and safe defaults"
```

## Task 2: 建立 SessionEvent、事务 Outbox 和可靠 Dispatcher

**Files:**

- Create: `src/main/java/com/mobileagent/app/observability/session/SessionEvent.java`
- Create: `src/main/java/com/mobileagent/app/observability/session/SessionEventType.java`
- Create: `src/main/java/com/mobileagent/app/observability/session/SessionEventPublisher.java`
- Create: `src/main/java/com/mobileagent/app/observability/session/OutboxEvent.java`
- Create: `src/main/java/com/mobileagent/app/observability/session/OutboxEventRepository.java`
- Create: `src/main/java/com/mobileagent/app/observability/session/TransactionalSessionEventPublisher.java`
- Create: `src/main/java/com/mobileagent/app/observability/session/SessionOutboxDispatcher.java`
- Modify: `src/main/java/com/mobileagent/app/observability/SessionBridge.java`
- Create: `src/main/resources/db/migration/demo/V001__session_outbox.sql`
- Test: `src/test/java/com/mobileagent/app/observability/session/TransactionalSessionEventPublisherTest.java`
- Test: `src/test/java/com/mobileagent/app/observability/session/SessionOutboxDispatcherTest.java`

**Step 1: Write failing transaction and retry tests**

Tests must prove:

- business transaction rollback also rolls back the Outbox row;
- generated `event_id` is unique and schema version is set;
- backend 500 keeps status PENDING and schedules retry;
- backend 2xx changes status to SENT;
- logs never print serialized request body.

**Step 2: Run focused tests**

Run: `mvnw.cmd -Dtest=TransactionalSessionEventPublisherTest,SessionOutboxDispatcherTest test`  
Expected: RED.

**Step 3: Implement the event envelope and publisher**

```java
public interface SessionEventPublisher {
    void publish(SessionEvent event);
}

public record SessionEvent(
    String schemaVersion,
    String eventId,
    SessionEventType eventType,
    Instant occurredAt,
    String sessionId,
    String turnId,
    long sequence,
    String traceId,
    String graphRunId,
    String payloadRef,
    Map<String, String> safeProjection) {}
```

`SessionBridge` becomes compatibility facade and delegates to the publisher. Do not delete it until all callers migrate.

**Step 4: Implement Dispatcher state machine**

States: `PENDING -> SENDING -> SENT` or `PENDING -> DEAD`; reclaim stale `SENDING`; exponential retry; bounded batch; metrics for lag, pending and dead.

**Step 5: Run tests and application smoke**

Expected: tests PASS; stopping backend accumulates PENDING rows; restart delivers them once.

**Step 6: Commit**

```text
git add src/main/java/com/mobileagent/app/observability/session src/main/resources/db src/test
git commit -m "feat: add transactional session outbox"
```

## Task 3: 用 Inbox + Materializer 重建 Session 查询视图

**Files:**

- Create: `observability/backend/src/main/java/com/observability/session/SessionEventIngestRequest.java`
- Create: `observability/backend/src/main/java/com/observability/session/InboxEvent.java`
- Create: `observability/backend/src/main/java/com/observability/session/InboxEventRepository.java`
- Create: `observability/backend/src/main/java/com/observability/session/SessionEventEntity.java`
- Create: `observability/backend/src/main/java/com/observability/session/SessionEventRepository.java`
- Create: `observability/backend/src/main/java/com/observability/session/SessionMaterializer.java`
- Modify: `observability/backend/src/main/java/com/observability/controller/SessionController.java`
- Modify: `observability/backend/src/main/java/com/observability/service/SessionService.java`
- Modify: `observability/backend/src/main/resources/schema.sql`
- Test: `observability/backend/src/test/java/com/observability/session/SessionMaterializerTest.java`
- Test: `observability/backend/src/test/java/com/observability/session/SessionEventIngestContractTest.java`

**Step 1: Write failing idempotency and ordering tests**

- same event twice → one Inbox row, one materialized update;
- sequence 3 arrives before 2 → final view is ordered and complete;
- materialized view can be dropped/rebuilt from `session_event`;
- unknown schema version → quarantine, not silent acceptance.

**Step 2: Run focused backend tests**

Run from `observability/backend`:  
`mvnw.cmd -Dtest=SessionMaterializerTest,SessionEventIngestContractTest test`

**Step 3: Implement append-only ingest and materialization**

Keep current `Session`/`SessionTurn` entities as read models during migration. Stop direct overwrite writes after dual-write parity is proven.

**Step 4: Add replay command/admin endpoint**

Provide a protected rebuild operation by session/time range. It must be idempotent and audited.

**Step 5: Verify existing pagination contracts**

Run all backend tests and confirm 10-item Session pagination/filter preservation still passes.

**Step 6: Commit**

```text
git add observability/backend/src
git commit -m "feat: materialize session replay from durable events"
```

## Task 4: 实现 Graph Run + Node + 原子调用三级 Span

**Files:**

- Create: `src/main/java/com/mobileagent/app/observability/trace/AgentSpanContext.java`
- Create: `src/main/java/com/mobileagent/app/observability/trace/GraphObservationSupport.java`
- Create: `src/main/java/com/mobileagent/app/observability/trace/GraphNodeObservation.java`
- Modify: `src/main/java/com/mobileagent/app/execution/GraphExecutionEngine.java`
- Modify: Graph configuration/builders under `src/main/java/com/mobileagent/app/**/graph/`
- Review/Modify: `src/main/java/com/mobileagent/app/orchestration/hook/ProgressTraceHook.java`
- Review/Modify: existing manual Chat/RAG/MCP/HTTP instrumentation owners
- Test: `src/test/java/com/mobileagent/app/observability/GraphSpanHierarchyTest.java`
- Test: `src/test/java/com/mobileagent/app/observability/GraphInterruptStatusTest.java`
- Existing Test: `src/test/java/com/mobileagent/app/observability/OtelContextPropagationTest.java`

**Step 1: Write failing in-memory exporter tests**

Fixture: transfer Graph follows `extractParams -> paramRouter -> askReceiver` and interrupts.

Assert:

```text
one graph.run span
three executed node spans
no askAmount span
no executeTransfer span
chat/tool spans are children of the owning node
graph outcome=WAITING_USER and status != ERROR
```

**Step 2: Run tests and confirm RED**

Run: `mvnw.cmd -Dtest=GraphSpanHierarchyTest,GraphInterruptStatusTest,OtelContextPropagationTest test`

**Step 3: Add one Owner per boundary**

- `GraphExecutionEngine` owns Graph Run.
- Wrap each real Node action before graph compilation; do not instrument theoretical routes.
- Spring AI Observation owns Chat/Embedding/Tool where available.
- Java Agent owns HTTP/DB; remove duplicate hand spans only after trace parity test.
- Propagate Context through Reactor/async execution; no ThreadLocal-only design.

**Step 4: Correct outcome reporting**

Fix paths where exceptions currently become COMPLETED. `WAITING_USER` and `INTERRUPTED` are business outcomes; real exceptions are ERROR.

**Step 5: Run full main-app tests**

Expected: hierarchy and concurrency isolation PASS; each boundary appears once.

**Step 6: Commit**

```text
git add src/main/java src/test/java
git commit -m "feat: trace graph runs and executed nodes"
```

## Task 5: 落地白名单属性、结构化日志和 PayloadStore

**Files:**

- Create: `src/main/java/com/mobileagent/app/observability/security/DataClassificationPolicy.java`
- Create: `src/main/java/com/mobileagent/app/observability/security/RedactionService.java`
- Create: `src/main/java/com/mobileagent/app/observability/security/RedactingObservationHandler.java`
- Create: `src/main/java/com/mobileagent/app/observability/security/RedactingLogFilter.java`
- Create: `src/main/java/com/mobileagent/app/observability/payload/PayloadStore.java`
- Create: `src/main/java/com/mobileagent/app/observability/payload/EncryptedPayloadStore.java`
- Modify: `src/main/resources/logback-spring.xml` or create if absent
- Modify: log statements in `SessionBridge`, controllers and Graph execution paths
- Test: `src/test/java/com/mobileagent/app/observability/security/TelemetryRedactionTest.java`
- Test: `src/test/java/com/mobileagent/app/observability/security/PayloadAccessAuditTest.java`

**Step 1: Write a leakage canary test**

Use known test card, phone, ID and Prompt. Capture exported spans/logs and assert none contains the canaries; authorized PayloadStore retrieval returns encrypted/decrypted payload and writes an access audit event.

**Step 2: Implement minimum phase-one policy**

- structured field classification first, regex fallback;
- card/account last four, phone 3+4, tokenized customer ID;
- complex unknown object is dropped, not serialized;
- Prompt/Response/Graph State are denied from telemetry by default.

**Step 3: Run leakage scans**

Run targeted tests and a repository search of generated smoke logs for canaries.

**Step 4: Commit**

```text
git add src/main/java src/main/resources src/test/java
git commit -m "feat: redact telemetry and protect replay payloads"
```

## Task 6: 建立 84 项 MetricCatalog 和类型化 Recorder

**Files:**

- Create: `src/main/java/com/mobileagent/app/observability/metrics/MetricId.java`
- Create: `src/main/java/com/mobileagent/app/observability/metrics/MetricDefinition.java`
- Create: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog.java`
- Create: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalogLoader.java`
- Create: `src/main/java/com/mobileagent/app/observability/metrics/MetricRecorder.java`
- Create: `src/main/java/com/mobileagent/app/observability/metrics/MicrometerMetricRecorder.java`
- Create: `src/main/java/com/mobileagent/app/observability/metrics/MetricTags.java`
- Modify: `src/main/java/com/mobileagent/app/observability/MetricsRegistry.java`
- Modify: `src/main/java/com/mobileagent/app/observability/ObservabilityMetrics.java`
- Test: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`
- Test: `src/test/java/com/mobileagent/app/observability/metrics/MetricCardinalityTest.java`
- Test: `src/test/java/com/mobileagent/app/observability/metrics/HistogramContractTest.java`

**Step 1: Generate a versioned YAML catalog from the approved workbook**

Do not parse Excel at runtime. Commit generated YAML plus a checksum and generator script/test. Each entry contains ID, canonical name, type, unit, buckets, allowed tags, status, canonical_metric_id and semantic mapping version.

**Step 2: Write failing catalog tests**

Assert 84 unique IDs, no same-name type conflicts, BUS-019 aliases QLT-011, RUN-011/012 share token usage with `gen_ai.token.type`, six gray IDs are low implementation priority, and 24 pending IDs are marked correctly.

**Step 3: Implement strict Recorder**

Unknown metric ID/tag throws in test/dev and increments a governance error in production; high-cardinality values never become tags.

**Step 4: Migrate callers incrementally**

Keep old `ObservabilityMetrics` facade while delegating to new Recorder. Do not bulk delete old names until parity fixtures pass.

**Step 5: Verify Histogram math**

Use fixed values and assert count/sum/bucket/P50/P95/P99. Never use random test values.

**Step 6: Commit**

```text
git add src/main/java/com/mobileagent/app/observability src/main/resources/observability src/test
git commit -m "feat: govern agent metrics with catalog"
```

## Task 7: Prometheus 热层、权威 Metric Fact 和查询端口

**Files:**

- Create: `observability/prometheus/prometheus.yml`
- Create: `observability/prometheus/recording-rules.yml`
- Create: `observability/prometheus/alert-rules.yml`
- Modify: `observability/otel-collector/config-demo.yaml`
- Create: `observability/backend/src/main/java/com/observability/metrics/MetricIngestPort.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/MetricQueryPort.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/PrometheusMetricQueryAdapter.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/SqlMetricQueryAdapter.java`
- Modify: `observability/backend/src/main/java/com/observability/service/MetricsQueryService.java`
- Modify: `observability/backend/src/main/java/com/observability/controller/MetricsQueryController.java`
- Modify: `observability/backend/src/main/resources/schema.sql`
- Test: `observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/OtlpMetricIngestTest.java`

**Step 1: Write a shared adapter contract**

Run the same fixed metric fixture against Prometheus adapter and SQL adapter; compare metric_id, window, value, percentiles, status and freshness fields.

**Step 2: Configure the hot path**

`App -> OTLP -> Collector Prometheus exporter -> Prometheus scrape`. Application code must not invoke PromQL.

**Step 3: Configure the authoritative path**

Collector/Session events enter `MetricIngestPort`, persist raw/aggregate facts independently of Prometheus. Prometheus remote-write is not the archive dependency.

**Step 4: Add recording rules for stable hot queries**

Rules reference approved canonical names and label sets. Validate with `promtool check config` and `promtool test rules`.

**Step 5: Run contract and Prometheus tests**

Expected: both adapters satisfy the same API; Prometheus outage yields explicit STALE/fallback state.

**Step 6: Commit**

```text
git add observability/prometheus observability/otel-collector observability/backend/src
git commit -m "feat: add decoupled prometheus metric adapter"
```

## Task 8: Redis 热缓存和无 Prometheus 降级

**Files:**

- Modify: `observability/backend/src/main/java/com/observability/config/RedisConfig.java`
- Modify: `observability/backend/src/main/java/com/observability/service/RedisMetricsService.java`
- Retire after parity: `observability/backend/src/main/java/com/observability/service/RedisH2SyncService.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/CachedMetricQueryService.java`
- Modify: `observability/backend/src/main/resources/application.yml`
- Test: `observability/backend/src/test/java/com/observability/metrics/CachedMetricQueryServiceTest.java`

**Step 1: Write failure-mode tests**

- Redis miss → source query → cache;
- Redis down → source query and response status FRESH;
- Prometheus down → recent cache STALE or SQL fallback;
- cache write failure never fails Session/Trace ingest.

**Step 2: Add namespaced, versioned keys**

Prefix `workbuddy:obs:v1`, configure TTL and size limits, and do not use shared DB 0 without an explicit namespace/environment agreement.

**Step 3: Remove Redis-to-H2 as authority**

Only retire the existing sync job after SQL facts and parity tests are live.

**Step 4: Commit**

```text
git add observability/backend/src
git commit -m "feat: add resilient metric hot cache"
```

## Task 9: 统一告警规则和证据型 AI 洞察

**Files:**

- Create: `observability/backend/src/main/java/com/observability/alert/AlertRuleDefinition.java`
- Create: `observability/backend/src/main/java/com/observability/alert/RuleEvaluationPort.java`
- Create: `observability/backend/src/main/java/com/observability/alert/PrometheusRuleEvaluationAdapter.java`
- Create: `observability/backend/src/main/java/com/observability/alert/SqlRuleEvaluationAdapter.java`
- Modify: `observability/backend/src/main/java/com/observability/service/AlertEngineService.java`
- Modify: `observability/backend/src/main/java/com/observability/service/InsightsEngineService.java`
- Modify: `observability/backend/src/main/java/com/observability/service/AIInsightsService.java`
- Test: `observability/backend/src/test/java/com/observability/alert/AlertRuleContractTest.java`
- Existing Test: `observability/backend/src/test/java/com/observability/service/InsightsEngineReadonlyTest.java`
- Create: `observability/backend/src/test/java/com/observability/insight/InsightProvenanceTest.java`

**Step 1: Write failing rule/provenance tests**

- model error rate denominator is model request count;
- `for_duration` prevents one-sample noise;
- firing/recovery events deduplicate by fingerprint;
- every insight includes evidence metric IDs, sample size, time window and source status;
- WAITING_SOURCE never produces a numeric “real” accuracy.

**Step 2: Implement ports and retain local fallback**

Keep scheduled AlertEngine only for single-instance DEMO. Add leader/idempotency requirement to production profile.

**Step 3: Make AI Insights read-only by default**

LLM may summarize supplied evidence but cannot invent values. Any action requires explicit confirmation and `ai_action_audit`.

**Step 4: Commit**

```text
git add observability/backend/src
git commit -m "feat: unify alert evaluation and insight provenance"
```

## Task 10: 对齐自研 UI 的会话、Graph Trace 和数据状态

**Files:**

- Modify: `observability/frontend/src/pages/SessionViewerPage.jsx`
- Modify: `observability/frontend/src/components/SessionDetailModal.jsx`
- Modify: `observability/frontend/src/components/SessionReplay.jsx`
- Modify: `observability/frontend/src/pages/TraceExplorerPage.jsx`
- Modify: `observability/frontend/src/components/TraceDetailModal.jsx`
- Modify: `observability/frontend/src/components/SpanTree.jsx`
- Modify: `observability/frontend/src/pages/DashboardPage.jsx`
- Modify: `observability/frontend/src/pages/LogViewerPage.jsx`
- Modify: `observability/frontend/src/pages/AlertRulesPage.jsx`
- Modify: `observability/frontend/src/pages/AIInsightsPage.jsx`
- Modify: `observability/frontend/src/api/client.js`
- Test: `observability/frontend/src/components/__tests__/TraceDetailModal.test.jsx`
- Create: `observability/frontend/src/components/__tests__/SessionTraceLink.test.jsx`
- Create: `observability/frontend/src/components/__tests__/DataSourceStatus.test.jsx`

**Step 1: Write failing UI tests**

- Session Turn opens its trace ID;
- Span tree renders Graph Run → only executed Nodes → atomic spans;
- WAITING_USER is not error red;
- sensitive fields are masked;
- WAITING_SOURCE/NOT_IMPLEMENTED/DEMO_FIXTURE render explicit badges;
- no Grafana navigation in phase one.

**Step 2: Update API adapters**

Normalize backend responses in `client.js`/services, not individually in each component. Preserve filter and pagination parameters.

**Step 3: Replace abstract L0/L1/L2 labels with real Graph data**

Use `graphId`, `nodeId`, `spanKind`, `outcome` from the API. Do not render planned-but-unexecuted Nodes as spans.

**Step 4: Apply minimal logs/alerts changes**

Use generic “告警规则引擎” copy. Keep advanced log facets and Grafana link for phase two.

**Step 5: Run UI tests/build and screenshot QA**

Run from `observability/frontend`:

```text
npm test
npm run build
```

Then capture six primary pages and inspect at desktop width. Expected: no overflow, masked details, trace hierarchy correct, all status badges legible.

**Step 6: Commit**

```text
git add observability/frontend/src
git commit -m "feat: align observability ui with graph and source status"
```

## Task 11: 端到端验收、生产 profile 和运维交付

**Files:**

- Create: `observability/scripts/run-demo-prom.ps1`
- Create: `observability/scripts/run-demo-sql.ps1`
- Create: `observability/scripts/verify-observability.ps1`
- Create: `observability/docs/runbook.md`
- Create: `observability/docs/retention-capacity-template.md`
- Create: `observability/docs/production-readiness-checklist.md`
- Create: `test/observability/fixtures/transfer-interrupt.json`
- Create: `test/observability/fixtures/transfer-success.json`
- Create: `test/observability/fixtures/evaluation-waiting-source.json`
- Create: `test/observability/e2e-observability.spec.mjs`

**Step 1: Build deterministic fixtures**

No random IDs except generated correlation IDs; expected business values are fixed. Include success, interrupt/resume, tool failure, model failure, redaction canaries and absent evaluation source.

**Step 2: Verify both metric profiles**

Run `demo-prom`, record API fixture, stop Prometheus, run `demo-sql`, compare the normalized metric API contract.

**Step 3: Run failure drills**

- stop backend → Outbox PENDING → restart → one materialized event;
- stop Collector → Agent continues and Session persists;
- stop Redis → query fallback;
- duplicate/乱序 SessionEvent → correct final replay;
- scan all emitted Span/log attributes for canaries.

**Step 4: Run full verification**

```text
mvnw.cmd test
observability\backend\mvnw.cmd -f observability\backend\pom.xml test
npm --prefix observability\frontend test
npm --prefix observability\frontend run build
```

Also validate Collector and Prometheus configurations and execute browser E2E.

**Step 5: Complete production readiness checklist**

Leave DEC-01..DEC-09 open with owner/due date where the bank has not decided. Do not install Kafka/Flink until the production profile decision enables them.

**Step 6: Request code review and commit**

Use `superpowers:requesting-code-review`, resolve findings, then:

```text
git add observability test docs
git commit -m "test: verify observability demo and production profiles"
```

## Execution notes

- Execute Tasks 1–6 sequentially because they establish schema and ownership boundaries.
- After Task 6, Tasks 7–9 may proceed in separate workstreams if file ownership is explicitly separated.
- Task 10 depends on stable backend contracts from Tasks 3, 7 and 9.
- Task 11 is the completion gate; do not claim delivery until all listed verification commands and screenshot checks pass.
- Preserve all unrelated dirty-worktree changes. Never overwrite v25.3 HTML or the original workbook.
