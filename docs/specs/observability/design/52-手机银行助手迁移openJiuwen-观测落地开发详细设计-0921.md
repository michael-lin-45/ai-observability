# 手机银行助手迁移 openJiuwen：观测落地开发详细设计

日期：2026-09-21  
状态：待评审（本文只出设计，未动任何生产代码）  
配套：`51-手机银行助手迁移openJiuwen-观测落地总体设计-0921.md`（范围与选型）、测试方案与用例见 `docs/tests/observability/`  
基线：openJiuwen `dev-stable` @ `f38d72ba`（本地 `D:\GitHub\jiuwenswarm`）；我方 `mobile-ai-bank-demo`  
纪律：**一切映射以对方 `attributes.py` / `METRIC_SPECS` 的常量名为准，不以行号为准**（分支间行号已换三拨）

## 0. 一处设计更正（相对 `49`/`51` 初稿）

原计划在对方进程内挂 `RedactingSpanProcessor` 做上报前脱敏。**实测评估后改为不做**：OTel Python 的 `SpanProcessor.on_end()` 收到的是 **不可变 ReadableSpan**，没有公开的克隆/改写 API，在进程内做属性级掩码要么依赖私有实现、要么必须自研 exporter，代价与脆弱度都高于收益。

改为**两层分工**：

| 目标 | 实现 | 是否写代码 |
|---|---|---|
| ~~档①：内容不出进程~~ / ~~档②：掩码后保留~~ → **档④：仅敏感个人信息值级脱敏**（**2026-09-22 批复，权威见 `55 §4.4` + `56 §D0/§D0.1`**） | 对方 `OTEL_LOG_MESSAGES` 保持 `True`、`OTEL_REDACT_PROMPTS/COMPLETIONS` 保持 **`False`**（对方 redact 为"全有或全无"，开任何一档都与档④不符）；掩码由**我方 Collector 值级 `replace_pattern` + 中台入库前 L-c** 两处做，规则必须同源 | 配置级 + 中台少量代码（T0-4） |
| ~~Resource 注入与安全默认值强制~~ → 仍需要，但"安全默认值"含义变更 | `BankTelemetryProviderExtension`（官方扩展点）注入 `service.name`（须登记进 `obs_system`）等 Resource；**不再负责内容删键** | 少量 Python |

⇒ **我方在对方仓里只需要写 rail + provider 扩展两件事**，不写 processor。工作量与风险同步下降（`52` §A 由 6-9 pd 降为 4-6 pd）。

## A. 仓 A：openJiuwen 侧扩展包（Python）

### A0. 扩展包位置与装载硬约束（实测 `rail_manager.py`）

```
<workspace>/agent/jiuwenclaw_workspace/extensions/bank_obs/     # 企业版按租户 workspace 解析
├── rail.py                 # 必需，文件名固定
├── provider_ext.py         # provider 扩展（非 RailManager 管，走 ExtensionRegistry）
├── session_sink.py         # 会话事件落盘 + 推送
├── config.py               # 环境变量与默认值
└── README.md
```

四条硬约束，**任一不满足即静默失效或装载失败**：

1. 文件夹名必须是**合法 ASCII 标识符**（`name.isidentifier() and name.isascii()`）⇒ 用 `bank_obs`，不要 `bank-obs`。
2. 必须存在 **`rail.py`**。
3. `rail.py` 必须包含字符串 `DeepAgentRail`，且类名匹配正则 `class\s+(\w+Rail)\s*\(\s*(DeepAgentRail|AgentRail)\s*\)` ⇒ 类名必须以 `Rail` 结尾、**直接单继承**、写法不能变形。
4. 优先级必须写成 **`priority: int = 30`**（带类型注解）。对方 `_extract_priority` 的正则是 `priority\s*:\s*int\s*=\s*(\d+)`，**写成 `priority = 30` 会匹配失败并静默取默认 50**——这是最容易踩的坑，已列为测试用例。

装载与启停：`RailManager.import_extension(folder_path)` → `toggle_extension(name, True)` → `set_agent_instance(agent)` → `hot_reload_rail(name, True)` 内部执行 `await agent.register_rail(instance)`。配置持久化在 `extensions/extensions_config.json`。

### A1. `rail.py` — BankGovernedRail

**职责边界**：只写治理属性、只推会话事件。**不创建 span、不改对方 span 名、不覆盖 `ai.span.kind`**（对方 `gen_ai.span.type` 与我方 `SpanAttributesHelper` 式的 `span.kind → ai.span.kind` 别名通路已由中台处理）。

```python
# rail.py
from __future__ import annotations
from typing import Any
from openjiuwen.harness.rails.base import DeepAgentRail
from opentelemetry import trace

from .config import load_config
from .session_sink import SessionSink

class BankGovernedRail(DeepAgentRail):
    """Inject bank observability governance attributes and push session events.

    Non-invasive: never creates spans, never rewrites upstream span names,
    never raises into the business path.
    """

    priority: int = 30          # 必须带注解，见 A0 约束 4；晚于 Telemetry(10)/Audit(20)

    def __init__(self) -> None:
        self._cfg = load_config()
        self._sink = SessionSink(self._cfg)

    async def before_invoke(self, ctx: Any) -> None:
        span = self._root_span(ctx)
        if span is None:
            self._sink.count_skip("no_root_span")
            return
        turn_id = self._sink.begin_turn(ctx)          # 生成 turn.id 并落本地序号
        self._safe_set(span, {
            "agent.layer": "L0",                       # 入口层
            "turn.id": turn_id,
            "ai.intent": self._sink.pending_intent(),  # 上一轮分类结果（若有）
            "service.tier": self._cfg.tier,
        })
        self._sink.emit("turn_started", ctx, turn_id, span)

    async def after_invoke(self, ctx: Any) -> None:
        span = self._root_span(ctx)
        turn_id = self._sink.current_turn(ctx)
        if span is not None and turn_id:
            self._safe_set(span, {"agent.layer": "L0", "turn.id": turn_id})
        self._sink.emit("turn_completed", ctx, turn_id, span)

    async def before_task_iteration(self, ctx: Any) -> None:
        # 长驻 supervisor 任务内恢复根 span 的场景：只补 layer，不动上下文绑定
        span = self._root_span(ctx)
        if span is not None:
            self._safe_set(span, {"agent.layer": "L0"})
```

**取根 span 的双路兜底**（对方代码注释明示：单 Agent 模式下 `get_team_span()` 为 None，其 `ObservabilityRail` 会 early return，故必须双路）：

```python
    @staticmethod
    def _root_span(ctx: Any):
        try:
            session = getattr(ctx, "session", None)
            getter = getattr(session, "get_session_id", None)
            if callable(getter):
                from jiuwenswarm.telemetry import get_telemetry_runtime
                binding = get_telemetry_runtime().trace_bindings.resolve_session(str(getter() or ""))
                if binding is not None and binding.root_span is not None:
                    return binding.root_span
        except Exception:
            pass
        try:
            from openjiuwen.extensions.observability.span_context import get_root_span
            return get_root_span()
        except Exception:
            return trace.get_current_span() or None
```

**LLM / 工具 / 技能层的治理属性**：rail 的 invoke 级钩子拿不到子 span，需按对方 `telemetry/enrichment/callbacks.py` 的**回调注册机制**（`NAMESPACE` + `INPUT_PRIORITY=-100` / `OUTPUT_PRIORITY=+100` + 13 个事件）另注册一组我方回调，命名空间独立为 `bank.obs.governance`，priority 置于对方 OUTPUT 之后。

> ✅ **已核实（2026-09-21，克隆 `agent-core` @ `c7e844b` 后关闭原 DD-002）**：回调框架是 `openjiuwen.core.runner.callback` 的 **`AsyncCallbackFramework`**，配套 `CallbackChain`（带回滚）、`HookType`/`FilterAction`/`ChainAction` 枚举、`EventFilter`/`RateLimitFilter`/`CircuitBreakerFilter` 过滤器、`CallbackMetrics`；rail 侧通过 **`DeepAgentRail.get_callbacks(...)`**（`harness/rails/base.py:73`）把回调交给框架。官方 API 文档已生成于 `docs/en/2.Development Guide/API Docs/openjiuwen.core/runner/callback/`（`framework.md`/`enums.md`/`filters.md`/`chain.md`）。
> **实施要求**：我方回调命名空间独立为 `bank.obs.governance`，priority 置于对方 enrichment 的 `OUTPUT_PRIORITY=+100` 之后；复用其 `validate_core_ordering()` 的断言思路，在我方单测里锁住"core → enrichment → bank_obs"的顺序契约。**退化方案（改由 Collector 推导）保留为兜底，但不再是主路。**

各层写入内容：

| 层 | 触发 | 写入属性 |
|---|---|---|
| LLM | model 回调 OUTPUT | `agent.layer=L1`、`ai.metric.id=RUN-005/RUN-011/RUN-012/RUN-004`（按指标分别打到对应 metric，不打到 span）、`turn.id` |
| 工具 | tool FINISHED | `agent.layer=L2`、`ai.intent`（若该工具即意图动作）、`turn.id` |
| 技能 | skill loaded/released | `agent.layer=L2`、`skill.name`（用于 AGT 族新增条目） |

**指标 ID 的落点说明**：`ai.metric.id` 是 **metric datapoint 属性**（我方 `resolveMetricId` 从 datapoint attributes 取），不是 span 属性。因此我方回调**不写 span**，而是在**指标记录路径**上通过对方 `TelemetryMetrics` 的 tags 传入（若其 API 不支持自定义 tag，则退回 Collector 按指标名映射，见 `52` §B1 已覆盖全部 21 条 ⇒ **即使 rail 不写 `ai.metric.id`，映射也能覆盖**，rail 写它只是双保险）。

### A2. `session_sink.py` — 会话事件推送

**不引入新的写库路径**，复用我方既有摄入契约。

```python
POST {BANK_OBS_INGEST_URL}/api/v1/sessions/events     # 默认 http://127.0.0.1:9090
Content-Type: application/json
Authorization: Bearer {BANK_OBS_INGEST_TOKEN}
```

单事件 body（**snake_case，实测我方 `SessionEventIngestRequest` 为 `@JsonNaming(SnakeCaseStrategy)` 的 record，非数组**）：

```json
{
  "schema_version": "1.0",
  "event_id": "evt_<uuid4>",
  "event_type": "TURN_STARTED|TURN_COMPLETED|TURN_FAILED|SESSION_STARTED|SESSION_ENDED",
  "occurred_at": "2026-09-21T10:53:13.123Z",
  "producer": "jiuwenswarm-mobile-bank-agent",
  "session_id": "<tokenized>",
  "turn_id": "<turn-uuid>",
  "sequence": 17,
  "trace_id": "<32hex>",
  "graph_run_id": null,
  "resume_of_graph_run_id": null,
  "graph_id": null,
  "status": "RUNNING|COMPLETED|FAILED|WAITING_USER",
  "payload_ref": null,
  "safe_projection": {"intent": "balance_query", "channel": "app", "tool_count": 2}
}
```

可靠性设计（对齐我方 Outbox 语义，但用轻量实现）：

1. **本地 SQLite 落盘队列**（`~/.jiuwenswarm/bank_obs_outbox.db`，表 `outbox(event_id PK, seq, body, status, attempt, next_retry_at)`）。
2. 后台单线程派发：HTTP 2xx → `SENT`；4xx（除 429）→ `DEAD` **不重试**（对齐我方"投影超限 400 即 DEAD"的既有语义，避免毒消息堵塞）；5xx/超时/429 → 指数退避重试，上限后 `DEAD`。
3. `sequence` 按 session 单调递增，取自落盘表，**不依赖内存**（进程重启不重号）。
4. `safe_projection` 上限 512 字符/键、总量对齐我方 4096 投影限制，**超限即本地截断并打 `truncated=true`**（防止 400→DEAD 造成整轮会话丢失，这是我方 0914 修过的同类问题）。
5. 全部异常吞掉并计数（`bank_obs_sink_error_total`），**绝不影响业务**。

`event_type` 取值必须与我方 `SessionEventType` 枚举一致 ⇒ P0 需核对枚举字面量，不一致则以我方枚举为准做映射表。

### A3. `provider_ext.py` — Resource 注入与安全默认值

```python
from jiuwenswarm.extensions.sdk.telemetry_provider import TelemetryProviderExtension

class BankTelemetryProviderExtension(TelemetryProviderExtension):
    """Inject bank resource attributes and enforce safe telemetry defaults."""

    async def build_providers(self, cfg):
        # 1) 强制安全默认值（不依赖部署方记得配）
        _enforce_safe_defaults(cfg)      # log_messages=False 除非显式 BANK_OBS_CONTENT=masked
        # 2) 复用对方默认 provider 构建，仅替换 Resource
        from jiuwenswarm.telemetry.provider import build_default_providers
        bundle = build_default_providers(cfg)
        return _with_resource(bundle, {
            "service.name": cfg.service_name,          # 不用默认 "jiuwenclaw"
            "app.id": os.environ["BANK_APP_ID"],       # 多系统隔离主键（优先于 service.name）
            "domain.id": os.environ.get("BANK_DOMAIN_ID", "mobile-bank"),
            "deployment.environment.name": os.environ["BANK_ENV"],   # 真值，非 demo
            "bank.obs.extension.version": __version__,
        })
    async def shutdown(self) -> None: ...
```

注册：`ExtensionRegistry.get_instance().register_telemetry_provider(BankTelemetryProviderExtension())`，在业务启动前完成（对方 `init_providers()` 会优先取扩展，返回 None 才回落默认）。  
注意对方对 `ProviderBundle` 有类型与 Resource 冲突校验（`provider.py:117-137`）⇒ **不要自造 bundle 字段**，只改 Resource。

### A4. 配置项

| 变量 | 默认 | 说明 |
|---|---|---|
| `BANK_OBS_ENABLED` | false | 总开关；关闭时 rail 与 sink 全 no-op |
| `BANK_OBS_INGEST_URL` | `http://127.0.0.1:9090` | 会话事件端点 |
| `BANK_OBS_INGEST_TOKEN` | 无 | 缺失则 sink 失败关闭并告警（不静默） |
| `BANK_APP_ID` / `BANK_DOMAIN_ID` / `BANK_ENV` | 必填/`mobile-bank`/必填 | Resource 注入 |
| `BANK_OBS_CONTENT` | `pii_only` | **档④ 下固定为 `pii_only`**：不改内容、只做 PII 值级掩码（掩码动作发生在 Collector 与中台 L-c，扩展包本身不删不掩）。旧值 `none`(档①)/`masked`(档②) **作废** |
| `BANK_OBS_ID_TOKEN_KEY` | 必填 | 身份令牌化 HMAC 密钥，**与我方 collector 同一密钥**（否则两侧哈希不一致，关联断裂） |
| 对方原生 | `OTEL_ENABLED=true`（默认 **False**）、`OTEL_EXPORTER_TYPE=otlp`（默认 **`"none"`**）、`OTEL_EXPORTER_OTLP_ENDPOINT=http://<collector>:4317`、**`OTEL_LOG_MESSAGES=True`（保持默认，正文需保留）**、**`OTEL_REDACT_PROMPTS=False` / `OTEL_REDACT_COMPLETIONS=False`（必须保持 False；开任何一档 = 对方"全有或全无"式全量替换，与档④冲突）** | 部署清单固化，不依赖默认值 |
| **`OTEL_SERVICE_NAME`** | 默认 **`jiuwenclaw`** | ⚠️ **T0 新增前置**：该值必须登记进 `obs_system.resource_service_names`，否则全部数据落 `UNKNOWN`（`56 §A2`）。建议由 A3 provider 扩展改写为可读名（如 `mbank-jiuwen-agent`），同时把 `jiuwenclaw` 登记为别名防漏 |
| **`OTEL_SAMPLE_RATE`** | 默认 **1.0**（被 `max(0.0,min(1.0,x))` 夹取，`config.py:33,261,300`） | 实测**无 Dify 式 0.1 丢数陷阱**；仍要求部署清单**显式写 1.0**，不依赖对方未来版本的默认值 |

### A5. 完成判据（仓 A）

1. `import_extension` 成功、`extensions_config.json` 出现 `bank_obs`、`toggle` 后 `get_registered_rail_names()` 含该名。
2. 一次真实请求后：span 上出现 `agent.layer`/`turn.id`，Resource 上出现 `app.id`/`deployment.environment.name`（非 demo）。
3. `POST /api/v1/sessions/events` 收到 `TURN_STARTED`+`TURN_COMPLETED`，我方会话页出现该轮。
4. 断开中台 60s 再恢复：本地队列补投成功、`sequence` 不重号、无 `DEAD`。
5. rail 加载失败（故意改坏类名）：业务照常启动，日志有显式告警，`bank_obs_rail_loaded=0`。

## B. 仓 B：我方中台与前端（Java / React）

### B1. 指标映射：**改为 profile，不再扩充 Java 常量**

> **2026-09-22 回写修订（原方案作废）**：本节原主张"`OtlpParserService` 内加 `JIUWEN_METRIC_ID_BY_NAME` 常量表"。T0-2（`56 §B5`）确立"内核零框架常量"后，该做法与多框架并存正面冲突 ⇒ **映射一律落到 `semantic-mapping/openjiuwen-v1.yaml`**，Java 侧不新增任何框架专有指标名常量。映射内容 12 条**原样迁移**，不变。

```yaml
profile: openjiuwen-v1          # 由 obs_system.mapping_profile 指向（56 §A1/A2）
match_rules:
  - {source_name: jiuwenclaw.request.count,       metric_id: REL-016}
  - {source_name: jiuwenclaw.request.error.count, metric_id: REL-005}
  - {source_name: jiuwenclaw.request.duration,    metric_id: REL-001}
  - {source_name: jiuwenclaw.agent.duration,      metric_id: RUN-002}
  - {source_name: gen_ai.tool.duration,           metric_id: AGT-020}   # 新增目录条目
  - {source_name: gen_ai.tool.call.count,         metric_id: AGT-021}
  - {source_name: gen_ai.tool.error.count,        metric_id: AGT-022}
  - {source_name: gen_ai.skill.call.count,        metric_id: AGT-016}   # 了结长期 WAITING_SOURCE
  - {source_name: gen_ai.skill.duration,          metric_id: AGT-017}
  - {source_name: gen_ai.skill.error.count,       metric_id: AGT-018}
  - {source_name: gen_ai.tool.token.usage,        metric_id: RUN-013}
  - {source_name: gen_ai.skill.token.usage,       metric_id: RUN-015}
```

**无需 profile 的 3 条**（内核现有归一已覆盖，避免重复声明）：`gen_ai.client.operation.duration`→RUN-005、`gen_ai.client.token.usage`→RUN-011/012、`gen_ai.client.token.first_token_duration`→RUN-004（子串 `first_token`）。

token 子类（`gen_ai.token.type` ∈ `cache_read`/`cache_creation`/`reasoning`）按 §6.3 裁决**显式映射为 RUN-011/012 的子维度**（保留 `gen_ai.token.type` 标签，不合并、不丢弃），在 profile 内用 `on_attr` 表达。

> 新增 ID（AGT-016~022、RUN-013/015）必须**先在目录工作簿登记再落 profile**，走既有 xlsx → `MetricCatalogGenerator` → 发布闸门流程；`MetricCompatibilityGuard` 会拦未登记 ID，且 profile 加载校验（`56 §B4`）会在启动期直接拒绝引用不存在 ID 的规则。
>
> **仍有 6 条对方指标无映射**（`gen_ai.client.operation.count` + `jiuwenclaw.session.active`/`.created.count`/`.state`/`.stuck`/`.stuck_age_ms`），处置待 `59 §9 Q2` 拍板；未处置前会以 `UNMAPPED` 现形于台账（属预期，不是缺陷）。

### B2. 指标准入（改为"按名解析兜底 + 台账留痕"）

> **2026-09-22 回写修订（原方案有误，会误杀）**：原提议 `if (metricId == null) return;` 一刀切。但 `resolveMetricId()` 返回 null **不等于不可治理**——`OtlpParserService:715` 只是"null 且不受管"才 return，其后 `BackendMetricCatalog.resolveForIngest()`（`:99-102`）**仍能按目录规范名解析出 ID**。一刀切会把"目录里已有规范名、但 profile 未列"的点也杀掉。

现状两条分支的准确描述（本轮实测）：

| 情形 | 现状行为 | 问题 |
|---|---|---|
| `metricId==null` 且**不受管** | `:715-717` 静默 `return` | 无任何留痕（I-2 违背） |
| `metricId==null` 但**受管** | 继续走 `resolveForIngest` 按名解析 ⇒ 正常入库，`metric_fact.metric_id` 永不为 NULL（列本身 `NOT NULL`，`schema.sql:19`） | 不是缺陷；**不能杀** |
| 受管但校验失败（状态/名/instrument/fixedTag） | `rejectGovernedPoint()`（`:364-369`）逐点拒收 + IdentityHashMap 防重复计入 | 只 `log.warn`，**不可观测** |

修订后的做法（与 `56 §C` 同源，**本期不写新管线，只接台账**）：

```java
String metricId = mappingRepository.active(systemKey).resolveId(metricName, attributeMap);  // T0-2 后的形态
if (metricId == null) {
    // ① 不杀：交目录按规范名解析（现状能力保留）；② 解析仍失败才丢弃，并留痕
    if (!metricCatalog.governsCanonicalName(metricName)) {
        rejectionLedger.record(systemKey, metricName, UNMAPPED, null);   // I-2
        return;
    }
}
```

配套（取代原"计数器 + CI 断言"两句）：

- 台账表 `obs_metric_rejection`，按 `(system_key, source_metric_name, reason)` **聚合累加**而非逐点插行（`56 §C1/C2`）。
- 治理指标 `OBS-001` = `obs.metric.unmapped.count`、`OBS-002` = `obs.metric.rejection.count`（⚠️ `metric_id VARCHAR(32)`，短 ID 是硬约束）。
- **CI 断言升级为两条**（取代原"`metric_id IS NULL`"——该断言在当前实现下恒真，无检测力）：① 业务指标入库侧 `metric_id IS NULL` = 0；② `UNMAPPED` 名单与设计的映射清单（含 §B1 的 6 条已知缺口）**一一对应，多一条即缺陷**。

### B3. `spans.attributes` 扩容（**已由 T0-5 统一承接，本节只留结论与更正**）

> **2026-09-22 更正**：本节原写"列为 `VARCHAR(4096)` 且要装 attributes + `otel.events` ⇒ 必然溢出"。实测两点需修正：① `buildAttributesJson` 序列化 events 时**只写 `name` 与 `timeUnixNano`，事件属性被丢弃**（`OtlpParserService:629-634`；模型侧 `dto/OtlpTracePayload.SpanEvent:185,:191` 确有 attributes 字段）⇒ 溢出主因不是 events；② 真正的矛盾是**我方自己**给治理内容键开了 32768 字符上限（`:577 MAX_GOVERNED_IO_CHARS`，作用于 `ai.io.prompt`/`ai.io.response`/`graph.node.input`/`graph.node.output`），而整包 JSON 共用一个 `VARCHAR(4096)` 列（`schema.sql:79`）⇒ 上限形同虚设；超限时逐条 catch → `saveFailures++` → `:471` **整批 OTLP 请求失败**。对方 10240 长值同样超列。

- **施工归属变更**：拆列与迁移**并入 `56 §E1` / `56 §I`**（T0-5），本节不再单列脚本；`52` 侧只需保证 openJiuwen 联调时 T0-5 已交付（`59 §8` 的 G-T0b 门）。
- **events 分列本期不做**：受绑定规则 **B-1** 约束（`55 §4.4`）——事件属性入库必须与 L-c 值级脱敏同批上线，否则等于把未脱敏正文收进库里。当前保持丢弃现状，开关 `observability.ingest.persist-span-events=false`。
- 兜底原则保留：**不得因单条超限静默丢整条 span**；改为逐条记 `PERSIST_FAILED` 台账 + 批次 `partial` 标记（`56 §E2`）。

### B4. 时间性与新鲜度（工作量已下调）

**实测更正**：`applyCounterDelta()`（`:324-350`）已按 `counterSeriesKey(metricName, dpTags)` 隔离序列并对 CUMULATIVE 做增量换算，注释明示"temporality 缺失或无法识别时按 CUMULATIVE 处理：宁可少计也不虚涨"⇒ **计数器路径已覆盖，无需改造**。

剩余待验两处（P5 各 0.5-1 pd）：

1. histogram 路径（`gen_ai.client.operation.duration`、`first_token_duration`）是否同样按 temporality 归一；
2. `MetricDataStatus.FRESH/STALE` 判定在"值不变但持续上报"时是否误判为 FRESH（我方 delta 注释正是为此而设）⇒ 若误判，改为"值变化 OR 时间戳前进 + 变化量>0"双条件。

### B5. 前端

| 文件 | 改动 |
|---|---|
| `components/trace-detail/InspectorPanel.jsx` | 增加 `gen_ai.*` 展示分组（模型/用量五类/上下文六段/工具/技能）；现仅对 `graph.definition`、`ai.io.prompt`、`ai.io.response` 特判 |
| `components/trace-detail/GraphRunView.jsx` + `tvdModel.js` | 无 `graph.definition` 时显示**明确降级提示**（"该来源为 ReAct 执行模型，无图定义，已切换为调用树视图"），不得空白或报错 |
| `pages/DashboardPage.jsx` + 后端 `DefaultDisplayConfigFactory` | 默认 19 卡重排：移入 RUN-004/005/011/012（开箱可亮）与 REL-001/005/016、AGT-002、RUN-014/024、USG-001/003（映射后可亮）；移出 RAG/满意度/漏斗 7 卡或标 `NOT_IMPLEMENTED` |
| 全局 | 任何 `WAITING_*`/`NOT_IMPLEMENTED` 一律显示状态徽标，**禁止渲染为 0** |

### B6. 完成判据（仓 B）

1. 21 条指标全部有明确归属（映射成功或显式丢弃并计数），`metric_fact` 无 null ID 行。
2. 单条含 8KB 属性 + 多条事件的 span 可完整入库，不截断不报错。
3. 大屏默认可见卡 ≥8 张有数据；被移出的卡在字典页显示真实状态。
4. 链路详情四个 TAB 中三个正常、路径图显示降级提示。

## C. 仓 C：Collector 配置（`observability/otel-collector/config-jiuwenclaw.yaml`）

关键片段（完整文件在实施时产出）：

```yaml
receivers:
  otlp:
    protocols: {grpc: {endpoint: 0.0.0.0:4317}, http: {endpoint: 0.0.0.0:4318}}

processors:
  # 1) 身份令牌化：哈希保留关联，不删除（traces/logs 管线现状是完全不处理身份键）
  transform/identity:
    trace_statements:
      - context: span
        statements:
          - replace_pattern(attributes["user.id"], "(.+)", "SHA256")     # 或 hash 函数按 0.156 语法核实
          - delete_key(attributes, "jiuwenclaw.user.id")                # 双写别名去一
          - delete_key(attributes, "jiuwenclaw.domain.id")
          - delete_key(attributes, "jiuwenclaw.app.id")
    # logs 管线同样处理
  # 2) 内容处理：档④ = 只做 PII 值级掩码，不删正文（规则与 56 §D0.1 同源，权威见 55 §4.4）
  transform/redact_bank:
    trace_statements:
      - context: span
        statements:
          # ❗前置动作：撤销 config-demo.yaml:21-33 的 9 条正文 delete_key
          #   （gen_ai.prompt / completion / request.prompt / response.completion /
          #     input.messages / output.messages / system_instructions / rag.query /
          #     exception.message / ai.agent.graph.state）与 :36-39 的 4 条 logs 删除
          #   —— 保留原文即可诊断，删键与档④直接冲突
          # ❗本节原列的"新增 delete_key：tool.arguments / tool.result / tool.definitions /
          #    gen_ai.context.*" 与"delete_matching_keys(span.events.attributes, .*") 全部作废：
          #    前者删的是该保留的正文；后者属档①。事件属性本期仍不收（B-1，见 56 §D4）
          # 值级 PII 掩码（唯一保留项；键名正则匹配不到自由文本里的号码）
          - replace_pattern(attributes["gen_ai.input.messages"],  "(1[3-9]\\d)\\d{4}(\\d{4})", "$1****$2")      # 手机号 前3后4
          - replace_pattern(attributes["gen_ai.output.messages"], "(1[3-9]\\d)\\d{4}(\\d{4})", "$1****$2")
          - replace_pattern(attributes["gen_ai.tool.result"],     "(1[3-9]\\d)\\d{4}(\\d{4})", "$1****$2")
          - replace_pattern(attributes["gen_ai.tool.arguments"],  "(1[3-9]\\d)\\d{4}(\\d{4})", "$1****$2")
          - replace_pattern(attributes["ai.io.prompt"],           "(?i)\\b(?:sk|ak)-[A-Za-z0-9_-]{8,}\\b", "[REDACTED_KEY]")
          # 身份证(18) 与银行卡(13-19) 同型规则各一条，前后保留位数见 56 §D0.1；
          # 数字类必须带边界断言（防误掩 19 位订单号/流水号）——Collector 与中台 L-c 两份规则必须一致
  # 3) 环境标识：撤销 upsert demo，改按来源透传 + 缺失才补
  resource/environment:
    attributes:
      - {key: deployment.environment.name, from_attribute: BANK_ENV, action: insert}   # insert 不覆盖真值
      - {key: service.version, from_attribute: service.version, action: insert}

exporters:
  otlp_http/json_backend: {endpoint: http://127.0.0.1:9090, encoding: json}
  prometheus: {endpoint: 127.0.0.1:9464}

service:
  pipelines:
    traces:  {receivers: [otlp], processors: [memory_limiter, transform/identity, transform/redact_bank, resource/environment, batch], exporters: [otlp_http/json_backend]}
    metrics: {receivers: [otlp], processors: [memory_limiter, transform/identity, resource/environment, batch], exporters: [otlp_http/json_backend, prometheus]}
    logs:    {receivers: [otlp], processors: [memory_limiter, transform/identity, transform/redact_bank, resource/environment, batch], exporters: [otlp_http/json_backend]}
```

四条纪律：**外部数据只连 4317/4318，不得直连 9090**（我方接收端只吃 JSON）；**不得保留 `debug` exporter**；**不得使用对方默认密钥**；**我方 collector 为唯一入口**（demo 期 Langfuse 只用于对账，正式期停用）。

### C1. 完成判据（仓 C）

1. 三信号入库；`deployment.environment.name` 为真实值而非 `demo`。
2. 敏感串矩阵（卡号/身份证/手机号/API Key）在 **属性、事件、日志** 三通道均无泄漏（G2 硬门）。
3. 身份键为哈希值，且**按用户/会话下钻仍可用**（哈希稳定）。
4. 现有 Spring AI 链路回归无变化（专用 pipeline 不影响既有 `config-demo.yaml`）。

## D. 部署与联调顺序

1. 起我方中台与 collector（新配置）→ 起 openJiuwen PoC Agent（`OTEL_ENABLED=true`，endpoint 指我方 collector）。
2. `RailManager.import_extension` 导入 `bank_obs` → `toggle` → `hot_reload`。
3. 注册 provider 扩展 → 重启 AgentServer → 核验 Resource。
4. 跑 PoC 场景（意图分类 / 工具调用 / HITL 挂起恢复 / 流式）。
5. 五功能逐项验收（按测试用例）。
6. demo 期并行 Langfuse 对账：同一批请求比对 trace 条数、token 总量、耗时分布，差异须在容差内并写明原因。

**双角色提醒**：对方有 `ProcessRole = gateway | agentserver`，两侧都要配 endpoint 与扩展，否则单侧无数据。

## E. 工作量（相对 `50` §5.1 的修正）

| 项 | 原估 | 修正 | 原因 |
|---|---|---|---|
| A3 上报前脱敏 processor | 6-9 pd | **0**（改配置） | §0 设计更正 |
| A1/A2 rail + sink | 8-12 pd | **6-9 pd** | 不写 processor，但 sink 落盘队列仍在 |
| B4 时间性 | 5-8 pd | **1-2 pd** | `applyCounterDelta` 已覆盖计数器（MIG-002） |
| 其余 | — | 不变 | |
| **方向 A 合计** | 79-85 pd | **约 70-78 pd** | |

## F. 遗留问题与跟踪

| 编号 | 问题 | 处理 |
|---|---|---|
| DD-001 | 原设计的进程内脱敏 processor 在 OTel Python 下不可靠 | §0 更正为"原生开关 + Collector 掩码"两层分工；工作量下调 |
| DD-002 | 回调注册 API（`AgentEvents`/`LLMCallEvents`/`ToolCallEvents`）在上游 `agent-core`，本仓不可见 | **已关闭**：克隆 `agent-core` @ `c7e844b` 后实测到 `AsyncCallbackFramework` + `DeepAgentRail.get_callbacks()` + 官方 API 文档，详见 §A1 |
| DD-003 | `priority` 注解写法陷阱 | A0 约束 4 + 测试用例 TC-EXT-04 覆盖 |
| DD-004 | 时间性风险被高估 | B4 下调；剩余两处列为 P5 验证项 |
| DD-005 | `SessionEventType` 枚举字面量未核 | A2 列为 P0 核对项，不一致则以我方枚举为准建映射表 |
| DD-006 | `app.id`/`domain.id` 与 `jiuwenclaw.*` 双写造成 PII 冗余 | C 段令牌化 + 别名删一份；密钥两侧必须同一把，否则关联断裂（已列为配置纪律） |
| DD-007 | 对方 `SpanRecordProcessor` 支持**在途 span 快照**（`publish_snapshot(span,"started")` / `consume_snapshot` / `encode_recording_span_snapshot_to_otlp_json` / `_next_revision`），我方只在 span 结束后入库 | 记为**净增能力机会**（可做"进行中链路"实时视图），但需我方后端支持按 `span_id + revision` 幂等更新 ⇒ **不在本期范围**，建议单独立项 |
| DD-008 | 是否可用 `SpanRecordProcessor.add_consumer()` 做脱敏 | **不可**：consumer 是旁路消费，不改变实际导出内容 ⇒ §0 的两层分工（原生开关 + collector 掩码）结论不变 |
| DD-009 | 出现"业务基于 LangChain"的第三场景 | 见 `51` §10：可行，对方已有 `CliAgentAdapter` + `TRACEPARENT` 注入 + loopback OTLP receiver + bridge（已用于 claude/codex）；两形态与六处变化、+8~20 pd 增量已评估 |
| DD-010 | 本文 §A 的 rail 代码片段基于对方 `AgentTraceBindingRail` 的钩子形态反推 | 施工首日须以 `agent-core` 的 `harness/rails/base.py` 与官方 callback 文档核对**钩子全集与 ctx 契约**（`before_task_iteration`/`after_task_iteration`/`get_callbacks` 已确认，model/tool 级钩子名以文档为准），不得直接照抄本文片段 |
| **W-1** | 2026-09-22 **§B1 作废并替换**：原"Java 常量表 `JIUWEN_METRIC_ID_BY_NAME`"与 T0-2「内核零框架常量」（`56 §B5`）冲突 | 改为 `semantic-mapping/openjiuwen-v1.yaml` profile，**12 条映射内容原样迁移**；目录登记与 `MetricCompatibilityGuard`、profile 启动校验三重约束不变 |
| **W-2** | 2026-09-22 **§B2 原方案会误杀**：`if (metricId==null) return;` 一刀切，但 `resolveForIngest:99-102` 之后仍能按目录规范名解析出 ID | §B2 重写为"profile 未命中→按名解析兜底→仍失败记 `UNMAPPED` 台账后丢弃"；CI 断言从恒真的"`metric_id IS NULL`=0"升级为"入库 0 条 + 台账名单与设计清单一一对应"（`55 V4`） |
| **W-3** | 2026-09-22 §A4 缺两个 T0 新增前置变量 | 补 `OTEL_SERVICE_NAME`（默认 `jiuwenclaw`，**必须登记进 `obs_system`** 否则全落 UNKNOWN）与 `OTEL_SAMPLE_RATE`（实测默认 **1.0**、有 0..1 夹取 ⇒ 无 Dify 式丢数陷阱，但仍要求显式写值）。`OTEL_ENABLED`/`OTEL_EXPORTER_TYPE` 原表已有 |
| **W-4** | 2026-09-22 **§B3 溢出归因不准**：原文称"列要装 attributes + `otel.events` ⇒ 必然溢出" | 实测 events **只序列化 name+time，事件属性被丢弃**（`:629-634`）⇒ 溢出主因是**我方自设的 32768 治理键上限**（`:577`）与 4096 单列矛盾，且超限会 `:471` **整批失败**。施工归属改到 `56 §E1/§I`（T0-5）；**events 分列受绑定规则 B-1 约束本期不做** |
| **W-5** | 2026-09-22 §E 的 70-78 pd 与 T0 重复计数 | `§B2`（≈P3）与 `§B3`（≈P9+P5 局部）已被 T0 吸收 ⇒ T5 增量取 **62-70 pd**（`plan §3.1`）。§E 表不重算，以本条为准 |
| **W-6** | 2026-09-22 DD-009 的"形态 α"结论已被推翻 | bridge **非透传丢原始属性**、claude flavour 无 TRACEPARENT、常驻 Python 进程走的 `ExternalTeamClient` 通道无 trace 关联 ⇒ α 已从本期关键路径摘除（`51 §11 MIG-010`）。LangChain 二期独立接入，见 `plan §1.3` |
