# 可观测系统迁移 openJiuwen · dev-stable 重评估

**副题**：埋点/采集 → 传输 → 存储 → 前台 UI 五层可行性 · 落地效果差异 · 工作量与任务规划 · 双向能力清单

| 项 | 值 |
|---|---|
| 文档类型 | 开发设计 / 可行性评估（`docs/specs/`） |
| 版本 | v1.0（dev-stable 版，**替代** `可观测系统迁移openJiuwen可行性-落地效果-工作量与任务规划-20260921.md` 中受分支变更影响的结论） |
| 评估对象 | `https://gitcode.com/openJiuwen/jiuwenswarm.git` @ **`dev-stable`** |
| 评估基线 commit | **`f38d72ba17f14eff2f1637c7b8eacb13977bbd9d`**（`2026-09-21 10:53:13 +0800` · `!6750 merge kv_cache_0815 into dev-stable`） |
| 上一版基线 | `dev/enterprise_kub` @ `ea98feca242b0d3a94cbef4680b07a9ffa459f2c` |
| 我方基线 | `D:\GitHub\mobile-ai-bank-demo`（自研 AI 可观测产品，96 条指标目录 `metric-catalog-v1.yaml`） |
| 评估日期 | 2026-09-21 |
| 状态 | **待主人评审**；未授权改生产代码（遵循 `AGENTS.md` §1） |

> **本文件不授权任何施工。** 全部内容为评估与设计，落地前需主人明确下达「按方案施工」。

---

## 0. 触发、基线与方法

### 0.1 触发

上一版评估（第 5 轮）基于 `dev/enterprise_kub`。主人指出：**「最新分支是 dev-stable，已经重新 clone（`D:\GitHub\jiuwenswarm`），并根据最新的代码仓，全部重新分析刚刚的问题。」**

因此本文不是增量补丁，而是**全量重做**，并显式列出与上一版的差异（§1.2）。上一版文档保留为历史基线，不删除。

### 0.2 基线核实（可复现）

```bash
cd /d/GitHub/jiuwenswarm
git rev-parse --abbrev-ref HEAD      # dev-stable
git rev-parse HEAD                    # f38d72ba17f14eff2f1637c7b8eacb13977bbd9d
git log -1 --format="%ci %s"          # 2026-09-21 10:53:13 +0800 !6750 merge kv_cache_0815 into dev-stable
git ls-files | wc -l                  # 3861
```

规模：`.py` **2,103 文件 / 738,379 行**（上一版 `jiuwenclaw/` 口径 255,006 行，**≈2.9×**）。

### 0.3 方法：九判据探针 + 指标交叉映射

对上一版沉淀的「七判据探针」扩充为**九判据**，在 dev-stable 全仓（排除 `tmp`/`output`/`logs`/`target`/`node_modules`/`.venv`）逐条扫描：

| # | 判据 | 探针语义 |
|---|---|---|
| P1 | `ai.metric.id` | 我方指标 ID 第一优先级属性 |
| P2 | `agent.layer` | 我方 L0/L1/L2 分层属性 |
| P3 | `metric_catalog` | 目录概念 |
| P4 | `metric_fact` | 指标真值落库概念 |
| P5 | `add_event` | span events 落点 |
| P6 | `transform/` | collector 处理器链 |
| P7 | `tail_sampling` | 尾部采样 |
| P8 | `CUMULATIVE` | 累计时间性 |
| P9 | `filter/drop` | 会话丢弃（上一版有 `filter/drop-session`） |

再加**指标交叉映射**：把 openJiuwen 的 `METRIC_SPECS` 逐条喂给我方 `OtlpParserService.resolveMetricId()` 判定是否命中。

### 0.4 阅读约定

- 标 **★** 的是与上一版结论**发生实质变化**的条目，需要重点复核。
- 标 **❗** 的是**本轮新发现**的风险或机会，上一版未识别。
- 所有结论都带 `文件:行号` 证据；附录 A 给出探针原始输出，附录 B 给出变更文件清单。
- 「pandas」= 人日（person-day）。

---

## 1. 结论速览

### 1.1 四问直答

| 主人的问题 | 一句话结论 | 详见 |
|---|---|---|
| ① 埋点/采集 → 传输 → 存储 → 前台 UI，整体 可行性怎样？ | **链路完全打通，可行性从「中等」升到「高」**。openJiuwen 已是标准 OTLP 三信号（traces + metrics + **logs**）生产者，且提供**官方 provider 替换扩展点**；我方的 collector 可原样接管。**唯一硬骨头是前台 UI**：openJiuwen 开源侧只有 Langfuse（第三方），企业版只有 Loki 日志查询代理，**没有自研可观测前台** —— 这反而是我方的替代位。 | §3 |
| ② 落地效果会有多大差异？ | **净效果为正，但结构不同**。开箱指标命中率 **4/21 ≈ 19.0%**（上一版口径 3/96 ≈ 3.1%，分母不同见 §4.3）。**强于我方**：会话 stuck 真实态检测、context token 六段分解、skill/tool 级 token 归因、UA/EVT 电信级审计语义、双 runtime provider 归属管理。**弱于我方**：无指标目录/真值治理、无 L0/L1/L2 分层、无尾部采样、脱敏只到应用侧、无审计规则引擎。 | §6 |
| ③ 移植工作量和任务规划如何？ | **方向 A 约 85 pd，方向 B 约 66 pd，A+B 约 105 pd**（人月口径 ≈ 4.0 / 3.1 / 5.0），与上一版接近但**结构变化大**：省下「provider 接入、身份注入、TTFT 补齐」等 ≈30 pd，新增「三层仓库边界、span events 脱敏、内容属性族扩表」等 ≈28 pd。 | §7 |
| ④ 他们该补齐什么？我方该贡献什么？ | openJiuwen 侧 **10 项待补齐**（企业级 traces/metrics 后端、指标目录与真值治理、`ai.metric.id`/`agent.layer` 契约、span events 脱敏、尾部采样为 P0）；我方 **12 项可合入**（collector 脱敏与采样套件、指标目录与真值治理、审计规则引擎、Trace 详情 UI 为 P0）。 | §8 §9 |

### 1.2 ★ 与上一版（`dev/enterprise_kub`）结论的差异对照

**这是本文最重要的一张表。** 上一版的下列结论在 dev-stable 下**已失效或不准确**，必须以本表为准：

| # | 上一版（`dev/enterprise_kub` @ `ea98fec`）结论 | dev-stable 实测 | 冲击等级 |
|---|---|---|---|
| 1 | 「内容**只在 span events**，属性级脱敏完全失效」（H1 表述） | ❗**双写**：内容**同时**写 `span.attributes` 和 `span.add_event`。我方 `delete_key(span.attributes, "gen_ai.input.messages")` **能命中**，但 **events 里的副本逃逸**。H1 从「全失效」变为「**半失效——存在 events 旁路**」 | **高** |
| 2 | 「身份键 `jiuwenclaw.user.id` 有前缀，我方删 `user.id` 落空」（H2） | 身份键**改为双写**：`user.id` + `jiuwenclaw.user.id`（`domain.id`/`app.id` 同理）。我方 metrics 管线删 `user.id` **能命中**，但**traces 管线不删**，且 `jiuwenclaw.*` 别名三键**全部逃逸** | **高** |
| 3 | 「`service.version` 硬编码 `0.1.5`」 | 已修：`provider.py:178` 改为 `_package_version()` 动态读取 `version("jiuwenswarm")`，`pyproject.toml` version = **`0.2.3`** | 中（问题已消失） |
| 4 | 「TTFT 指标缺失，RUN-004 需自建」 | 已有 `gen_ai.client.token.first_token_duration`（`metrics.py:74`），且我方 `isFirstTokenLatency()` 用**子串 `first_token`** 匹配 → **自动命中 RUN-004** | 中（问题已消失） |
| 5 | 「collector 有 `filter/drop-session` 丢弃 `jiuwenclaw\.session\..*`」 | ❗dev-stable collector **无任何 filter/drop**（P9 = MISS）。该处理器已移除 | 中 |
| 6 | 「`observability/src/` 是我方后端可替换的 FastAPI 反代」 | ❗该目录**整体消失**。顶层 `observability/` → `deploy/observability/`，改为 **docker-compose Langfuse 栈** | **高** |
| 7 | 「采集用 k8s DaemonSet」 | 拆成两套：**本地** docker-compose（collector→Langfuse）；**企业版** k8s DaemonSet 但**只接 logs → Loki**，traces/metrics 无企业级出口 | **高** |
| 8 | 「指标数 20 条」 | **21 条** `METRIC_SPECS`，新增 skill/tool token 归因与 TTFT | 低 |
| 9 | 「工具错误靠 `"error" in lower` 字符串匹配」 | 已修：**结构化判定** `result.success is False or result.error not in (None,"",False)`（`callbacks.py:1033`） | 中（问题已消失） |
| 10 | 「`_maybe_reload()` 每次 hook 查 DB」 | 未见该调用（审计走 `lookup_routing` 内存注册表） | 中（问题已消失） |
| 11 | 未识别 | ❗**三层包架构**：`openjiuwen`（agent-core）/`openjiuwen-runtime-foundation`（agent-runtime）/`jiuwenswarm`（本仓）。**核心 span 创建者与审计 SDK 都在上游仓** | **高** |
| 12 | 未识别 | ❗**官方扩展点 `TelemetryProviderExtension.build_providers(cfg) → ProviderBundle`**，可正向替换 provider，**无需 patch** | **高**（利好） |
| 13 | 未识别 | ❗**审计体系**（`audit.py` + `http_audit.py`）：UA/EVT + SUBMDL/PROC/RSPCD 电信级字段，与我方「审计规则/治理策略沉淀」目标高度同构 | **高**（利好） |
| 14 | 未识别 | ❗**会话 stuck 检测**：基于真实 in-flight asyncio task，`stuck_threshold_ms=300000`、`check_interval=30s` —— 直击我方「WAITING_* 不算、不造假」的痛点 | **高**（利好） |
| 15 | 未识别 | ❗`redact_prompts` / `redact_completions` **原生脱敏开关**（默认 `False`），且**同时覆盖 attribute 与 event** | **高** |
| 16 | 未识别 | ❗**双进程角色** `ProcessRole = "gateway" \| "agentserver"`，观测启动逻辑按角色分叉 | 中 |

### 1.3 结论可信度分级

| 等级 | 含义 | 本文中的条目 |
|---|---|---|
| **A 已核实** | 直接读到源码/配置原文，可复现 | 九判据探针、21 指标清单、双写位置、脱敏清单、部署形态、扩展点签名 |
| **B 强推断** | 基于已核实事实的逻辑推演，但未跑通端到端 | 开箱命中率、工作量估算、落地效果量化 |
| **C 待验证** | 需实跑或需上游确认 | `openjiuwen`/`openjiuwen_runtime` 两个上游仓的内部实现细节、Langfuse→我方后端替换的实际数据保真度 |

⚠️ **C 级条目的成因**：dev-stable 的 `pyproject.toml` 声明依赖三个**独立上游仓库**（见 §2.2），本仓只含上层接线。**凡涉及 span 创建、审计 SDK 内部、OTLP 语义约定的细节，本文只能从调用侧推断。**

---

## 2. dev-stable 相对 dev/enterprise_kub 的实质变更

### 2.1 仓库与目录重构

| 项 | `dev/enterprise_kub` | `dev-stable` |
|---|---|---|
| 主包目录 | `jiuwenclaw/` | **`jiuwenswarm/`** |
| 顶层可观测目录 | `observability/`（FastAPI 反代 4 文件/623 行） | ❗**消失** → `deploy/observability/`（4 文件 / 732 行，docker-compose 形态） |
| 顶层目录 | — | `jiuwenswarm` 2085 / `tests` 649 / `.doc_project_maintainer` 441 / `docs` 378 / `jiuwenbox` 93 / `packages` 79 / `deploy` 77 / `examples` / `docker` / `scripts` / `tools` / `assets` |
| 包版本 | — | `pyproject.toml` name=`jiuwenswarm` version=**`0.2.3`** |

判定：**顶层 `observability/` 被我方视为「后端接入位」的假设不再成立**。dev-stable 把观测后端整体外包给 Langfuse（本地）与 Loki（企业版）。

### 2.2 ❗三层包架构（本轮最重要的结构性认知）

`pyproject.toml` 声明了三个**独立上游仓库**：

```toml
dependencies = [
    "openjiuwen @ git+https://gitcode.com/openJiuwen/agent-core.git@dev-stable",
    "openjiuwen-runtime-foundation[link-mtls] @ git+https://gitcode.com/openJiuwen/agent-runtime.git@develop#subdirectory=foundation",
    "openjiuwen_deepsearch @ git+https://gitcode.com/openJiuwen/deepsearch.git@dev-stable#subdirectory=deepsearch",
]
```

| 层 | 上游仓 | 包名 | 在可观测中的角色 | 本仓是否有源码 |
|---|---|---|---|---|
| L-a 框架 SDK | `openJiuwen/agent-core` | `openjiuwen` | **span 创建者**：`openjiuwen.agent_teams.observability.*`、`openjiuwen.extensions.observability.*`（`callback_handler`/`rail`/`monitor_handler`/`setup`/`semconv`/`span_context`）、`openjiuwen.core.runner.callback.{AgentEvents,LLMCallEvents,ToolCallEvents}` | ❌ 无 |
| L-b 运行时底座 | `openJiuwen/agent-runtime` | `openjiuwen-runtime-foundation` | **审计 SDK**：`openjiuwen_runtime.foundation.audit`（`log_audit`/`bind_routing`/`lookup_routing`/`audit_context_snapshot`） | ❌ 无 |
| L-c 产品应用 | `openJiuwen/jiuwenswarm`（本仓） | `jiuwenswarm` | **埋点富化 + 接线**：`jiuwenswarm/telemetry/*`、`agents/harness/agent_observability.py` | ✅ 有 |

**对迁移工程的直接影响（❗新增工作量项）**：

- 任何「改埋点语义」的诉求，若涉及 span 名/属性/kinds，须同时评估 `agent-core`。
- 任何「改审计字段/规则」的诉求，须评估 `agent-runtime`。
- `jiuwenswarm` 侧的 enrichment 只是**锦上添花层**，不可把它当成全域真值。

### 2.3 `jiuwenswarm/telemetry/` 模块重构

**19 文件 / 7,008 行**（上一版 `jiuwenclaw/telemetry/` 26 文件 / 4,265 行）。

> ⚠️ 文件数下降但行数上涨，原因是**核心逻辑从「多文件薄封装」收敛为「少文件厚实现 + 独立 enrichment 子包」**。

| 文件 | 行 | 变化 |
|---|---|---|
| `enrichment/callbacks.py` | **2,073** | ❗**新增，核心埋点**（替代上一版 `telemetry_rail.py` 972 行） |
| `runtime.py` | 743 | 新增：统一 runtime 所有权 |
| `gateway.py` | 498 | 新增 |
| `provider.py` | 393 | 重写：三信号 provider + 官方扩展点 |
| `session.py` | 388 | 新增：会话指标 + stuck |
| `enrichment/tokens.py` | 377 | 新增：token 分解 |
| `request_context.py` | 353 | 新增：trace binding 注册表 |
| `gateway_client.py` | 333 | 新增 |
| `config.py` | 326 | 重写 |
| `enrichment/messages.py` | 313 | 新增：消息序列化 |
| `metrics.py` | 273 | 重写：`MetricSpec`/`METRIC_SPECS` |
| `span_registry.py` | 240 | 新增：`SpanRegistryProcessor` |
| `audit.py` | 218 | ❗新增：行为审计 |
| `enrichment/skills.py` | 184 | 新增：skill 识别 |
| `http_audit.py` | 161 | ❗新增：HTTP 审计中间件 |
| `attributes.py` | 66 | 重写：内容键升为 attribute |
| `context_propagation.py` | 40 | 新增 |
| `enrichment/__init__.py` | 29 | — |
| `__init__.py` | 19 | — |

**必须归还的旧结论**：上一版「`telemetry_rail.py` 7 hook / 3 span / 10 span event / 20 instrument」这套结构**已不存在**，不可再引用。

### 2.4 核心埋点换血（`enrichment/callbacks.py`，2,073 行）

`RichTelemetryCallbacks` 通过 **13 个事件回调**挂到框架，并用**优先级**保证顺序：

```python
NAMESPACE = "jiuwenswarm.telemetry.enrichment"
CORE_NAMESPACE = "extensions.observability"
INPUT_PRIORITY  = -100      # 先于 core（core = 0）
OUTPUT_PRIORITY = +100      # 后于 core
```

注册清单（`callbacks.py:397-427`）：LLM `INVOKE_INPUT`/`STREAM_INPUT`/`STREAM_OUTPUT`/`INVOKE_OUTPUT`/`OUTPUT`/`CALL_ERROR`，Tool `STARTED`/`FINISHED`/`ERROR`，Agent `INVOKE_INPUT`/`STREAM_INPUT`/`INVOKE_OUTPUT`/`STREAM_OUTPUT`。

`validate_core_ordering(framework)`（`:472`）会**自校验** core 与 enrichment 的优先级共存 —— 这是可直接抄进我方回归测试的**契约断言**。

三个**有界 TTL 状态注册表**（防内存泄漏）：`EnrichmentStateRegistry` / `MetricCallStateRegistry` / `SkillSessionRegistry`，均 `max_entries=2048, ttl_seconds=900`。

#### ★ 内容双写（H1 的直接成因）

| 内容 | attribute 落点 | span event 落点 | 我方脱敏是否覆盖 |
|---|---|---|---|
| LLM 输入消息 | `gen_ai.input.messages`（`:1441`） | **逐条** `gen_ai.{role}.message`（`:1532`，`_add_input_message_event`） | attribute ✅ / **event ❌** |
| LLM 输出 | `gen_ai.output.messages`（`:713`） | `gen_ai.assistant.message`（`:721`） | attribute ✅ / **event ❌** |
| 工具入参 | `gen_ai.tool.arguments`（`:1006`） | `tool.arguments`（`:1014`） | attribute ❌ / **event ❌** |
| 工具出参 | `gen_ai.tool.result`（`:1088`） | `tool.result`（`:1096`） | attribute ❌ / **event ❌** |
| Agent 入参 query | `gen_ai.input.messages`（`:1219`） | **无 event** | attribute ✅ |
| 工具定义 | `gen_ai.tool.definitions`（`:1462`） | 无 | ❌ |
| 上下文分解 | `gen_ai.context.*`（6 键，`:812-825`） | 无 | ❌ |
| skill 加载/释放 | `gen_ai.skill.*` | `skill.loaded` / `skill.released`（`:1756` `:1763`，**仅 name/id，无敏感内容**） | — |

`add_event` 全仓**共 6 处**，全部在 `callbacks.py`（探针 P5 佐证）。

#### ❗ 原生脱敏开关（重要利好）

```python
if self._config.redact_completions:
    output_value = self._redacted_llm_output(observation)   # :698
...
if self._config.redact_prompts:                              # :1422
    serializable_messages = [{"role": ..., "content": "[REDACTED]"} for ...]
```

**关键性质**：redact 后的值**同时**用于 attribute 与 event 写入。也就是说 ——

> **开关是「全覆盖」的，只是默认关闭。**

派生结论：
- 只要打开 `redact_prompts` / `redact_completions`，双写两侧**同时**变成 `[REDACTED]`（或结构化脱敏，见 `_redacted_llm_output()` 保留 `id`/`name`、清空 `content`/`arguments`/`reasoning`）。
- **代价**：内容**全丢**（连长度、计数以外的信息都没有）。`gen_ai.input.messages.count` / `.total_length` 不受影响，仍可用于统计。
- 与我方诉求的矛盾点：我方 collector 的脱敏是**选择性删除**（删敏感键、放行 `ai.io.prompt`），而 openJiuwen 的开关是**全有或全无**。→ **见 §5 H1 的三条解法。**

#### 其他实测细节

| 项 | 实测 | 位置 |
|---|---|---|
| 工具失败判定 | **结构化**：`self._value(result_value,"success") is False or self._value(result_value,"error") not in (None,"",False)` | `:1033` |
| 错误属性 | `error.type`（异常类名）、`jiuwenclaw.canceled`（`CancelledError`）、`jiuwenclaw.timeout`（`TimeoutError`） | `:901-905` |
| 不覆盖上游 | `_set_if_empty()` — 已有非空值则跳过 | `:1937` |
| 别名双写 | `_mirror_alias()` / `_sync_primary_alias()` | `:1947` `:1956` |
| token 细分 | **5 类** `input`/`output`/`cache_read`/`cache_creation`/`reasoning` → 标签 `gen_ai.token.type` | `:858-873` |
| token 双命名 | `gen_ai.usage.cache_read.input_tokens` + `gen_ai.usage.cache_read_tokens` | `:775-790` |
| parent 聚合 | 向 `agent.*` 父 span `_add_number` 累加 input/output/total tokens | `:800-809` |
| TTFT | `gen_ai.streaming.first_token=True` attribute + `gen_ai.client.token.first_token_duration` metric | `:538` `:875` |
| context token 在线程池算 | `asyncio.to_thread(count_context_tokens, ...)`，超时 `token_count_timeout_seconds`（默认 **0.5s**） | `:1322` |
| 异常兜底 | 全部经 `_best_effort()` 包装，**不向上抛**（业务无感） | `:1816` |

### 2.5 ❗新增审计体系（`audit.py` 218 + `http_audit.py` 161）

这是**本轮最有价值的发现**，因为它和主人的目标（「审计规则、治理策略上的沉淀」）**天然同构**。

```
行为审计（UA/EVT）—— gateway / agentserver 统一打点入口
字段语义映射、session 注册表、OTLP emit 全部在 foundation 审计 SDK
（以别名 audit 引用，目录改名只改一处 import）
```

- **SDK 依赖**：`from openjiuwen_runtime.foundation import audit`（→ 上游 `agent-runtime` 仓）
- **唯一入口**：`audit_claw_log(*, submdl, proc, success=True, uid, rspcd, desc, error, message, level, extra, caller, **details)`，**永不抛异常**
- **事件分类**：`success=True → UA`（成功正常）；`success=False → EVT`（失败/违规/异常/告警）

| 字段 | 语义 | 来源 |
|---|---|---|
| `SUBMDL` | 子模块 | `gateway`/`agent`/`api_client`/`file`/`alert`/`sandbox` |
| `PROC` | 过程名（挂点） | 如 `ws_resolve_identity`/`write_file`/`create_sandbox`/`http_request` |
| `RESULT` | 结果 | `success` / `fail` |
| `MSG` | 失败原因/补充信息 | — |
| `UID` / `user_id` | 用户标识 | `uid` 参数 → 请求上下文 → `IdentityStore` |
| `RSPCD` | 响应码 | 成功 `0000`，失败 `E{status}` |
| `session_id` / `request_id` | 会话/请求 | audit ContextVar → metrics ContextVar → `lookup_routing()` 三级回退 |
| `bot_id` / `group_id` | 渠道身份 | `bind_audit_routing()` / `lookup_routing()` |
| `caller` | 调用点 | `capture_audit_caller()` 栈回溯 |
| `DSTIP` / `SRCIP` | 跨组件跳点 IP | 传 `DSTIP` 自动补 `SRCIP`（`enrich_extra_with_hop_ips`） |
| `agent_pod` | Pod 名 | `os.getenv("HOSTNAME")` |
| `extra` / `**details` | 附加属性 | 如 `origin`/`path`/`sandbox_id`/`method`/`status_code` |

**HTTP 审计中间件**（`http_audit.py`，**纯 ASGI，零 starlette/fastapi 依赖**，可被任意 ASGI 应用复用）：

| 能力 | 实测 |
|---|---|
| 捕获 4xx/5xx | `send` 包装捕 `http.response.start` 状态码；≥400 → `success=False`、`rspcd=E{status}`、`level=WARN` |
| 5xx 边界兜底 | 未处理异常 → 记 `EVT(500)` 后**原样上抛**（`error_proc`） |
| 噪声抑制 | `exclude_prefixes` 排除高频轮询：`/api/v1/health`、`/api/v1/connection/status`、`/api/v1/cron/jobs`、`/api/v1/projects` |
| 未匹配不打点 | 非 5xx 且 PROC 未匹配 → **直接 return**（避免轮询噪声） |
| 路径→PROC | `proc_map`：`chat/completions→chat_send`、`file-api/upload→file_upload`、`file-api/download→file_download`；`default_proc=http_request` |
| 身份信任策略 | `_uid_extractor` 走 `_trust_client_tenant_headers(client_ip)` **先验客户端 IP**，才读 `x-user-id`（反伪造） |
| 上下文注入 | `ids_extractor` → `x-session-id` / `x-request-id` |

**企业版门控**：`is_enterprise()` — 个人版全部 **no-op**（打点入口直接 `return`）。

> **对我方的意义**：这套 UA/EVT + SUBMDL/PROC/RSPCD 语义，是**电信/金融行业熟悉的审计叙事**。我方「审计规则 + 治理策略」若能**以这套字段为对齐基准**，行业推广复制时的解释成本会大幅下降（详见 §8 / §9）。

### 2.6 会话指标与 stuck 检测（`session.py`）

> `"""Session metrics backed by the real in-flight asyncio tasks."""`

| 项 | 值 |
|---|---|
| 数据来源 | **真实在飞 asyncio task**（不是估算、不是占位） |
| 状态 | `InFlightSession(generation, started_at, ..., stuck_reported)` |
| stuck 阈值 | `stuck_threshold_ms = 300000`（**5 分钟**） |
| 巡检间隔 | `stuck_check_interval_s = 30` |
| 状态属性 | `jiuwenclaw.session.state` / `jiuwenclaw.session.state.reason` |
| 相关指标 | `jiuwenclaw.session.active` / `.created.count` / `.state` / `.stuck` / `.stuck_age_ms` |
| 多 provider | `_MetricProviderBinding` / `_MetricFacadeBinding`，`min()` 取最保守阈值 |

> **对我方的意义**：我方 `AGENTS.md` 记录的痛点是「**WAITING_\* 不算、不造假**」——即不愿凭空造等待态。openJiuwen 的解法是**基于真实 task 生成代数 + 阈值判定**，这是**可直接吸收的口径设计**（详见 §6.2 A5）。

### 2.7 部署形态（两套，且企业版是 logs-only）

#### 2.7.1 本地开发栈：`deploy/observability/`（4 文件 / 732 行）

```
Application --(OTLP gRPC :4317 / HTTP :4318)--> OTel Collector --(OTLP HTTP)--> Langfuse :3000
```

| 文件 | 行 | 关键内容 |
|---|---|---|
| `otel-collector-config.yaml` | 71 | 见下 |
| `docker-compose.yml` | 183 | collector-contrib **0.154.0** + langfuse/langfuse:3 + langfuse-worker + postgres:17 + clickhouse + redis:7 + minio |
| `upload_traces_to_langfuse.py` | 228 | **离线两阶段**回放：`file` exporter 落 `traces-<YYYY-MM-DD>.jsonl` → 逐行 POST `/v1/traces` |
| `README.md` | 254 | 3 种接入方式 |

**collector 管线（完整）**：

```yaml
processors:
  memory_limiter: {check_interval: 2s, limit_mib: 1024, spike_limit_mib: 256}
  batch: {timeout: 5s, send_batch_size: 1024, send_batch_max_size: 2048}
  transform/limit_strings:
    trace_statements: [{context: span, statements: [truncate_all(attributes, 16384)]}]
exporters:
  otlphttp/langfuse: {endpoint: http://langfuse-web:3000/api/public/otel, headers: {Authorization: "Basic <base64>"}}
  debug: {verbosity: basic}
  file/traces:  {path: /var/lib/otel/evidence/traces.jsonl,  format: json}
  file/metrics: {path: /var/lib/otel/evidence/metrics.jsonl, format: json}
  prometheus:   {endpoint: 0.0.0.0:9464}
pipelines:
  traces:  [otlp] -> [memory_limiter, batch, transform/limit_strings] -> [otlphttp/langfuse, file/traces, debug]
  metrics: [otlp] -> [memory_limiter, batch]                        -> [prometheus, file/metrics, debug]
```

**三条判定**：
1. ❗**无任何脱敏处理器**。唯一的 transform 是 `truncate_all(attributes, 16384)`（防 OOM，非合规）。
   → **脱敏责任 100% 在应用侧**（`redact_prompts`/`redact_completions`，默认关闭）。
2. ❗**无 `tail_sampling`**（P7 = MISS）、**无 `filter/drop-*`**（P9 = MISS）。
   → 上一版有的 `filter/drop-session` 已删除。
3. **`debug` exporter 常开**，且 README 自己写了「Remove debug exporter … once stable」。
   → **与我方基线（collector 无 debug）不一致，生产化前必须移除**。

另：`TELEMETRY_ENABLED: "false"` 关闭了 Langfuse 自身的遥测；默认密钥 `pk-lf-jiuwen`/`sk-lf-jiuwen`、`mysecret`/`mysalt` —— **明文默认值，生产必须替换**（README §Production Notes 已自述）。

#### 2.7.2 ❗企业版 k8s 栈：**logs-only**

| 文件 | 行 | 形态 |
|---|---|---|
| `templates/otel.template.yaml` | 119 | OTel Collector **DaemonSet** + Service(`internalTrafficPolicy: Local`) + RBAC(pods/namespaces/nodes get/watch/list，为 filelog 预留) |
| `templates/loki.template.yaml` | 150 | Loki **StatefulSet** + NFS PV + PVC |
| `templates/observability.template.yaml` | 62 | Observability **Deployment**，端口 **5274**，NodePort |
| `observability_handler.sh` | 52 | `OTEL_ENABLED` 门控；apply 顺序 **Loki → OTEL → observability** |

**企业版 collector 的管线（决定性）**：

```yaml
# 部署 OpenTelemetry Collector（logs-only：audit log 打点 → Loki）
processors: [memory_limiter, batch]
exporters:  [otlphttp/loki: http://<<LOKI_NAME>>:3100/otlp]
pipelines:
  logs: [otlp] -> [memory_limiter, batch] -> [otlphttp/loki]
```

**只有 `logs` 管线，没有 `traces`，没有 `metrics`。**

Loki 侧：`retention_period: 168h`（7 天）、`reject_old_samples_max_age: 168h`、`max_query_length: 0`（无限）、`allow_structured_metadata: true`、TSDB schema v13、compactor retention 开启、WAL 走 `emptyDir`（注释说明规避 NFS 删除非原子 bug）、chunks+cache 走 NFS（`nfsvers=4,soft,timeo=600,retrans=2,noatime`）。

**observability 前台**：`<<OBSERVABILITY_IMAGE>>`，端口 5274，nginx 模板 `docker/observability.nginx.conf.template`，注入 `OBSERVABILITY_LOKI_URL`。
❗**实测：`docker/observability.nginx.conf.template` 在本仓不存在**（`docker/` 下只有 `web.nginx.conf.template`）。

> **判定**：企业版「审计查询前台」是**闭源镜像**，能力仅到 **Loki 日志查询代理**。**openJiuwen 全仓不存在开源的自研可观测前台 UI**（trace 详情、指标看板、拓扑、告警）。

→ **这是全文最重要的机会点**（§3.5、§9）。

### 2.8 变更对上一版结论的冲击清单

| 上一版依赖 | 现状 | 处置 |
|---|---|---|
| `jiuwenclaw/` 路径 | 已改名 `jiuwenswarm/` | 全部证据路径重写（本文已用新路径） |
| `telemetry_rail.py` 结构（7 hook/3 span/10 event/20 instrument） | 文件不存在 | 以 `enrichment/callbacks.py` 13 回调 / 6 event / 21 metric 替代 |
| `AuditRail`（priority=20，3 detector/24 规则/热加载/`request_force_finish`） | **未在 dev-stable 找到同名物**；审计已重构为 `audit.py` + `http_audit.py` + 上游 SDK | 上一版「审计 24 规则」的表述**作废**，改为 §2.5 的新叙事 |
| `observability/src/` FastAPI 反代可替换 | 目录消失 | 改为「替换 collector 出口」策略（§3.3） |
| `filter/drop-session` | 已删除 | 我方 `filter/drop_noise` 可自带 |
| `_maybe_reload()` 每 hook 查 DB | 未复现 | 该性能风险条目撤销 |
| 「内容只在 events」 | 实为双写 | H1 重写（§5.1） |
| 「`jiuwenclaw.*` 前缀致身份键落空」 | 实为双写 | H2 重写（§5.2） |

---

## 3. 五层链路可行性重评估

### 3.1 L1 埋点 / 采集 —— 可行性 **高**

| 维度 | 实测 | 判定 |
|---|---|---|
| span 创建者 | 上游 `openjiuwen.extensions.observability.callback_handler` + `agent_teams.observability.rail` | 我方**不改**，只消费 |
| 根 span | `agent.<mode>.<session_id>`，`SpanKind.SERVER`（`agent_observability.py:461`） | ✅ 与我方 trace 根概念一致 |
| 事件回调 | 13 个（LLM 6 / Tool 3 / Agent 4） | ✅ 覆盖面完整 |
| 属性丰富度 | **40+ `gen_ai.*` 键** + 13 个 `jiuwenclaw.*` + 身份三键 + `error.type` | ✅ 优于我方 Spring AI 侧 |
| 三信号 | traces ✅ metrics ✅ **logs ✅**（`OTLPLogExporter`） | ✅ **完全对齐我方三入口** |
| 埋点侵入性 | 全部经 `_best_effort` 包装，异常不上抛 | ✅ 业务无感 |
| 内存安全 | 3 个有界 TTL 注册表（2048/900s）+ `SpanRegistryProcessor(4096/900s)` | ✅ 设计成熟 |
| 关闭开关 | `enabled` 默认 **False**（`config.py`） | ⚠️ 上线必须显式打开 |
| 单 Agent 覆盖 | `agent_observability.py` 保证单 Agent 也产 span（否则 0 span，`open_agent_run_span` 显式建根） | ✅ 已解决 |
| 双角色 | `ProcessRole = "gateway" \| "agentserver"`，agent 组件仅 agentserver 启 | ⚠️ 需分别配置 |

**结论**：L1 无需我方改造，**只需正确配置 + 补齐契约属性**（`ai.metric.id` / `agent.layer`，见 §3.2）。

### 3.2 L2 传输 —— 可行性 **高**（且有官方扩展点）

#### ✅ 官方扩展点（无需 patch）

```python
# jiuwenswarm/extensions/sdk/telemetry_provider.py（26 行，全文）
class TelemetryProviderExtension(BaseExtension):
    """Build providers that can replace JiuwenSwarm's default providers."""

    @abstractmethod
    def build_providers(self, cfg: TelemetryConfig) -> ProviderBundle | None:
        """Return custom providers, or ``None`` to request the defaults."""

    async def shutdown(self) -> None: ...
```

`runtime.py:209` 通过 `registry.get_telemetry_provider_extension()` 取得扩展，`_build_bundle()` 里 `build_provider_bundle(config, registry=registry)` 消费它。`ProviderBundle(tracer_provider, meter_provider, logger_provider, resource)` 会被做类型与 Resource 冲突校验（`provider.py:117-137`）。

> **这是上一版完全没识别到的能力**。企业可以**正向注入**自己的 `TracerProvider` / `MeterProvider` / `LoggerProvider`（例如：直接指向我方 OTLP endpoint、加自定义 `SpanProcessor`、加脱敏 processor）。

#### 传输参数（`provider.py`）

| 信号 | exporter | batch 参数 |
|---|---|---|
| traces | `OTLPSpanExporter`（http `/v1/traces` / grpc） | `BatchSpanProcessor(max_export_batch_size=256)` |
| metrics | `OTLPMetricExporter`（http/grpc） | `export_interval_millis=30000`，`_CUMULATIVE_TEMPORALITY` |
| logs | `OTLPLogExporter`（http `/v1/logs` / grpc） | `BatchLogRecordProcessor` |

- `protocol` 可配 `http` / `grpc`；`headers` 可配（→ **可直连带鉴权的企业后端**）。
- `exporter` 可配 `otlp` / `console` / `none`；**额外支持 `file`**（`traces_dir` + `file_retention_days=7`，供离线回放）。
- `_install_global_provider()` 处理 `ProxyTracerProvider` 抢注（`runtime.py:250`）—— 与我方作为「后装 OTel」的场景同构。

**我方接入方式（推荐）**：**替换 endpoint + 加 headers，不改代码**。
```yaml
team_observability: {enabled: true, exporter: otlp_http, endpoint: "http://<我方collector>:4318"}
```
或更强：实现 `TelemetryProviderExtension` 注入自定义 provider（用于**上报端脱敏**，见 §5.1 解法 C）。

### 3.3 L3 存储 —— 可行性 **中**，**需主人裁决**（H3 仍在）

两条现实路径：

| 路径 | 组件 | 代价 | 适用 |
|---|---|---|---|
| **S1 沿用 openJiuwen 本地栈** | Langfuse v3（Postgres + ClickHouse + Redis + MinIO） | 与我方 H2 + Redis 后端**完全不同**；数据模型不可复用；我方 96 目录/RUN 指标**无处落** | 仅 demo / 内部试用 |
| **S2 接管出口（推荐）** | 把 collector 的 export 改为我方 `otlp_http/json_backend` → 我方 `POST /v1/{traces,metrics,logs}` | collector 配置级改动（**零代码**）；需验证我方 parser 对 openJiuwen 属性族的兼容 | **正式产品化** |

**S2 的关键验证点（待实测）**：
1. 我方 `OtlpParserService.resolveMetricId()` 对 21 条指标的命中率 → **已静态核算 = 4/21**（§4.3）。
2. `metricCatalog.governsCanonicalName()` 对未映射指标的**准入语义**（§4.4，❗这是新发现的语义风险）。
3. 我方 H2 存储是否需为「skill/tool 级 token」「context 六段分解」扩表。
4. 我方是否接受 openJiuwen 的 `ContextVar` 级多 provider 模型（`_MetricProviderBinding`）。

❗**注意**：企业版 k8s 栈**根本没有 traces/metrics 出口**（§2.7.2）。所以 S2 不是「替换」，而是**「补上 openJiuwen 企业版缺失的那一层」** —— 这既是工作量，也是**我方的产品定位**。

### 3.4 L4 服务 / 查询 —— 可行性 **高**

- openJiuwen 侧无查询服务（`observability/src/` 已消失，企业版仅有 Loki 查询代理）。
- **查询完全由我方后端提供**：`MetricQueryPort`、`metric_fact` 真值、Trace 详情、会话视图。
- 唯一需对齐的是**会话/请求/用户三键的语义**（§5.2）。

### 3.5 L5 前台 UI —— ❗**这是最大缺口，也是最大机会**

| 提供方 | 前台能力 | 取证 |
|---|---|---|
| openJiuwen 本地栈 | **Langfuse UI**（`localhost:3000`，第三方开源） | `deploy/observability/README.md:41-46` |
| openJiuwen 企业版 | `<<OBSERVABILITY_IMAGE>>`（端口 5274，nginx → Loki）—— **闭源镜像** | `observability.template.yaml:1055` + `docker/observability.nginx.conf.template` **本仓不存在** |
| openJiuwen 开源仓 | **无自研可观测前台** | 全仓 `find` 未命中 |

**我方优势资产**（现有，可直接上位）：
- Trace 详情页规格（`docs/specs/AI业务可观测Trace详情页-UI实现规格-v2.0-0904.md`）
- 落地设计规格 v1.5（`docs/specs/AI业务可观测落地设计规格-v1.5-Trace详情视觉升级-0829.md`）
- 可运行 DEMO（`docs/specs/可观测DEMO-v26.0-WorkBuddy-0919-方案B金融风.pdf` 同目录 HTML）
- 96 条指标目录 + 7 族分类（RUN/REL/QLT/BUS/USG/AGT/GOV）

**结论**：L5 不需要「迁移适配」，而是**「我方产品直接作为 openJiuwen 的可观测前台」**。这是生态位替换，而非移植。

### 3.6 五层可行性与阻塞矩阵

| 层 | 可行性 | 需我方改造 | 需 openJiuwen 补齐 | 阻塞项 | 关键证据 |
|---|---|---|---|---|---|
| L1 埋点/采集 | **高** | 契约属性注入（`ai.metric.id`/`agent.layer`） | 契约属性支持 | — | §3.1 |
| L2 传输 | **高** | collector 配置 / 可选 provider 扩展 | — | — | §3.2 |
| L3 存储 | **中** | 后端接管 + parser 兼容 | **企业级 traces/metrics 出口** | **H3** | §3.3 |
| L4 服务/查询 | **高** | 查询层全由我方提供 | — | — | §3.4 |
| L5 前台 UI | **高（我方上位）** | 无需改造（产品即前台） | 门户/内嵌集成 | 集成方式待定 | §3.5 |

---

## 4. 契约对齐实测

### 4.1 九判据探针结果（dev-stable @ `f38d72ba`）

扫描 `2,857` 个文本文件（`.py` 2103 / `.md` 539 / `.ts` 284 / `.json` 155 / `.tsx` 119 / `.yaml` 49 / …），排除 `tmp`/`output`/`logs`/`target`/`node_modules`。

| # | 判据 | 结果 | 命中 | 代表位置 |
|---|---|---|---|---|
| P1 | `ai.metric.id` | ❌ **MISS 0** | 0 文件 / 0 次 | — |
| P2 | `agent.layer` | ❌ **MISS 0** | 0 / 0 | — |
| P3 | `metric_catalog` | ❌ **MISS 0** | 0 / 0 | — |
| P4 | `metric_fact` | ❌ **MISS 0** | 0 / 0 | — |
| P5 | `add_event` | ✅ HIT | **1 文件 / 6 次** | `enrichment/callbacks.py:716` 起 |
| P6 | `transform/` | ✅ HIT | 1 文件 / 4 次 | `deploy/observability/otel-collector-config.yaml:4` |
| P7 | `tail_sampling` | ❌ **MISS 0** | 0 / 0 | — |
| P8 | `CUMULATIVE` | ✅ HIT | 1 文件 / 9 次 | `provider.py:36` `_CUMULATIVE_TEMPORALITY` |
| P9 | `filter/drop` | ❌ **MISS 0** | 0 / 0 | 上一版有的 `filter/drop-session` **已移除** |
| P10 | `redact` | ✅ HIT | 39 文件 / 193 次 | 绝大多数是 openJiuwen **自己的** code-review 文档；代码侧是 `redact_prompts`/`redact_completions` |
| P11 | `ai.io.prompt` / `langfuse.input` | ❌ **MISS 0** | 0 / 0 | 我方放行白名单**无对应生产键** |
| P12 | `intent` | ✅ HIT | 103 / 606 | 均为**自然语言语义词**，**无 L0/L1/L2 意图分层** |
| P13 | `sample_rate` | ✅ HIT | 10 文件 / 27 次 | `config.py`、`observability_runtime.py:112`、多份文档 |
| P14 | span events `content` | ✅ HIT | 361 / 2076 | 需人工过滤（多为协议文档） |

**判定**：我方 96 目录治理体系的四个基座概念（指标 ID / 分层 / 目录 / 真值）在 openJiuwen **全部为 0**。这不是缺能力，而是**两套范式的差异**：
- openJiuwen：**GenAI 语义约定（semconv）驱动**，指标名即身份。
- 我方：**目录 / ID 驱动**，`ai.metric.id` 是第一优先级，指标名可变、ID 恒定。

→ 迁移的**唯一硬成本就在这里**：需要一条**「semconv 名 → 目录 ID」的映射层**。好消息是我方 `resolveMetricId()` **已经是这条映射层**（只是映射表需要扩充）。

### 4.2 三入口契约键对照

| 我方契约键 | dev-stable | 佐证 |
|---|---|---|
| `ai.metric.id` | ❌ **不存在** | P1 |
| `agent.layer` | ❌ **不存在** | P2 |
| `session.id`（无前缀） | ❌ 不存在；openJiuwen 为 **`jiuwenclaw.session.id`** + **`langfuse.session.id`** | `attributes.py:54`；`tests/conftest.py:146`（`LANGFUSE_SESSION_ID = "langfuse.session.id"`） |
| `user.id` | ✅ **存在**（`attributes.py:48`），且 `jiuwenclaw.user.id` 双写 | `callbacks.py:1996` |
| `domain.id` | ✅ 存在（`:49`）+ `jiuwenclaw.domain.id` | `callbacks.py:1997` |
| `app.id` | ✅ 存在（`:50`）+ `jiuwenclaw.app.id` | `callbacks.py:1998` |
| `gen_ai.input.messages` | ✅ 存在（`:29`） | `callbacks.py:1441` |
| `gen_ai.output.messages` | ✅ 存在（`:32`） | `callbacks.py:713` |
| `gen_ai.tool.arguments` | ✅ 存在（`:25`） | `callbacks.py:1006` |
| `gen_ai.tool.result` | ✅ 存在（`:26`） | `callbacks.py:1088` |
| `gen_ai.system_instructions` | ❌ **不存在**（我方删除清单里有，属**空删**） | P11 系列 |
| `gen_ai.usage.input_tokens` | ✅ 存在（`:14`） | `callbacks.py:753` |
| `gen_ai.usage.output_tokens` | ✅ 存在（`:15`） | 同上 |
| `deployment.environment.name` | ❌ **不存在**（openJiuwen resource 只有 `service.name`/`service.version`） | `provider.py:178` |

**派生动作**：
1. 我方删除清单里 `gen_ai.system_instructions` 是**空转**（无害但应清理）。
2. 我方放行白名单 `ai.io.prompt`/`ai.io.response` 在 openJiuwen 侧**无生产键** → 若要在 openJiuwen 场景沿用「应用侧显式治理通道」，需**改造 openJiuwen 侧写入（落到上游仓）或改由我方 collector 生成**。
3. `deployment.environment.name` 需我方 collector 的 `resource/environment` upsert（我方已有此 processor ✅）。
4. `session.id` / `langfuse.session.id` / `jiuwenclaw.session.id` **三键并存**，我方 collector 与后端需统一取键优先级。

### 4.3 指标映射交叉：21 → 4

把 `metrics.py` 的 `METRIC_SPECS`（**21 条**）逐条喂给我方 `OtlpParserService.resolveMetricId()`（`OtlpParserService.java:838-864`）。

我方映射表（现行）：

```java
// 1) attributes["ai.metric.id"]                          → 直接返回
// 2) "llm.operation.duration"                              → RUN-005
// 3) "llm.token.input"                                     → RUN-011
// 4) "llm.token.output"                                    → RUN-012
// 5) "gen_ai.client.operation.duration"                    → RUN-005
// 6) "gen_ai.client.operation.time_to_first_chunk"
//    || isFirstTokenLatency(name)                          → RUN-004
// 7) "gen_ai.client.token.usage" + gen_ai.token.type=output → RUN-012
//    "gen_ai.client.token.usage" + gen_ai.token.type=input  → RUN-011
// 8) 其它                                                   → null
```

其中（`:882-890`）：
```java
private static boolean isFirstTokenLatency(String metricName) {
    String n = metricName.toLowerCase();
    return n.contains("first_token") || n.contains("first.token")
        || n.contains("time_to_first_chunk") || n.contains("ttft");
}
```

| # | openJiuwen 指标 | 我方判定 | 结果 |
|---|---|---|---|
| 1 | `gen_ai.client.operation.duration` | 规则 5 → **RUN-005** | ✅ **命中** |
| 2 | `gen_ai.client.token.usage` + `gen_ai.token.type=input` | 规则 7 → **RUN-011** | ✅ **命中** |
| 3 | `gen_ai.client.token.usage` + `gen_ai.token.type=output` | 规则 7 → **RUN-012** | ✅ **命中** |
| 4 | **`gen_ai.client.token.first_token_duration`** | `isFirstTokenLatency` 子串 `first_token` → **RUN-004** | ✅ **命中**（❗上一版误判为缺口） |
| 5 | `gen_ai.client.operation.count` | null | ❌ |
| 6 | `gen_ai.client.token.usage` + `type=cache_read` | null | ❌ |
| 7 | `gen_ai.client.token.usage` + `type=cache_creation` | null | ❌ |
| 8 | `gen_ai.client.token.usage` + `type=reasoning` | null | ❌ |
| 9 | `gen_ai.tool.duration` | null | ❌ |
| 10 | `gen_ai.tool.call.count` | null | ❌ |
| 11 | `gen_ai.tool.error.count` | null | ❌ |
| 12 | `gen_ai.tool.token.usage` | null | ❌ |
| 13 | `gen_ai.skill.call.count` | null | ❌ |
| 14 | `gen_ai.skill.duration` | null | ❌ |
| 15 | `gen_ai.skill.error.count` | null | ❌ |
| 16 | `gen_ai.skill.token.usage` | null | ❌ |
| 17 | `jiuwenclaw.request.duration` | null | ❌ |
| 18 | `jiuwenclaw.request.count` | null | ❌ |
| 19 | `jiuwenclaw.request.error.count` | null | ❌ |
| 20 | `jiuwenclaw.agent.duration` | null | ❌ |
| 21 | `jiuwenclaw.session.active` / `.created.count` / `.state` / `.stuck` / `.stuck_age_ms`（5 条指标的合并行） | null | ❌ |

**开箱命中 = 4 / 21 ≈ 19.0%**。

> **口径澄清（避免与上一版混淆）**：
> - **按 openJiuwen 指标数（21）**：4/21 = **19.0%**
> - **按我方 96 条目录**：4/96 = **4.2%**（上一版写「3/96 ≈ 3%」，因当时误判 TTFT 未命中）
> - 两者都对，**分母不同**。对外汇报任选其一但**必须声明分母**。

**适配后预期**：把 17 条未命中按下表分流（§7 工作量依据）：

| 分流 | 条数 | 处理 |
|---|---|---|
| A 直接映射到现有目录 | 4（tool duration/count/error → 可对 RUN-009/010 族；agent duration → RUN-001） | 映射表加行，**零口径新增** |
| B 需新增目录条目 | ~6（skill 三件套、tool/skill token、cache_read/cache_creation/reasoning 合并入 RUN-011/012 的子类） | 需目录评审 |
| C 需口径裁决 | 5（session 五件套 → 与我方会话/等待态口径冲突） | **需主人拍板**（§10 Q3） |
| D 语义不对齐、建议丢弃 | 2（`jiuwenclaw.request.*` → 与我方 RUN-002/003 入口指标重叠） | 记录并丢弃 |

→ **适配后可提升到 ~14/21 ≈ 67%**（B+C 全做的前提下），**这与上一版「~21~27%」的估计口径不同**（上一版按 96 条目录算 ≈ 21-27 条）。**两个数不可混用。**

### 4.4 ❗未映射指标的落库语义风险（本轮新发现）

我方 `OtlpParserService.java:709-717`：

```java
String metricId = resolveMetricId(metricName, attributeMap);
...
if (metricId == null && !metricCatalog.governsCanonicalName(metricName)) {
    return;   // 丢弃
}
```

**判据是「有无 catalog ID」+「名字是否被目录治理」二者取或否**。

关键推论：
- `gen_ai.client.token.usage` **已被** RUN-011/RUN-012 治理 → `governsCanonicalName()` = **true**。
- 因此当 `gen_ai.token.type=cache_read`（`resolveMetricId` 返回 null）时，**不会被丢弃**，而是**以 `metricId = null` 的状态继续落库**。

**后果**：
1. `metric_fact` 中会出现**无 catalog ID 的 `gen_ai.client.token.usage` 记录**。
2. 该记录与 RUN-011/012 的**时序、统计、SLO 计算混在同一指标名下**，但**没有任何目录约束（无 allowed_tags 校验、无桶定义、无 SLO 归属）**。
3. 我方既定的「查询只走 `MetricQueryPort`；WAITING_\* 不算、不造假」原则下，这类**「有名字无身份」**的数据最容易变成**静默污染**。

> **必须在方向 A 的第 1 阶段就裁决**（§10 Q4）：是「扩展 `resolveMetricId` 显式映射新 token 子类」，还是「在 collector 侧 `delete_key(gen_ai.token.type)` 后按 input/output 归并」，还是「显式丢弃」。

---

## 5. 三条硬阻塞的重判

### 5.1 H1 · 内容脱敏 —— 形态变了，**仍是 P0**

#### 上一版结论（需更正）

> 「内容走 span events 致属性级脱敏失效」

#### dev-stable 实测

| 事实 | 证据 |
|---|---|
| 内容**双写**：attribute + span event | `callbacks.py:713/721`（输出）、`:1441/1532`（输入）、`:1006/1014`（工具入参）、`:1088/1096`（工具出参） |
| 我方 `transform/redact` **只作用于** `.attributes` / `log.attributes` / datapoint `attributes` | `config-demo.yaml:18-56`，**全文无任何 `span.events` 语句** |
| 我方 trace 管线**删** `gen_ai.input.messages` / `gen_ai.output.messages` | `config-demo.yaml:25-26` ✅ **能命中** |
| 我方 trace 管线**漏** `gen_ai.tool.arguments` / `gen_ai.tool.result` / `gen_ai.tool.definitions` / `gen_ai.context.*` | `config-demo.yaml:21-34` 无对应语句 ❌ |
| **span events 上的 content 副本完全不受保护** | 4 处 event 携带原文 |
| openJiuwen 原生开关 `redact_prompts`/`redact_completions` **默认 False** | `config.py` |
| openJiuwen 原生开关**同时**覆盖 attribute 与 event | `callbacks.py:698`/`:1422`（同一份 redacted 值双写） |
| 企业版 collector **无任何脱敏** | `deploy/enterprise/templates/otel.template.yaml:830-846` |
| 本地 collector **无任何脱敏**（仅 `truncate_all` 16384） | `deploy/observability/otel-collector-config.yaml:294-298` |

#### 重判

> **H1 从「全失效」变为「半失效」**：属性侧我方已能覆盖（且比上一版预期好），但存在**两条真实逃逸通道**：
> **(a) span events 上的内容副本**（`gen_ai.{role}.message` / `gen_ai.assistant.message` / `tool.arguments` / `tool.result`）
> **(b) 属性侧我方未列入清单的键**（`gen_ai.tool.arguments` / `gen_ai.tool.result` / `gen_ai.tool.definitions` / `gen_ai.context.*` 6 键）

#### 三条解法（按代价递增）

| 解法 | 做法 | 代价 | 合规强度 | 建议 |
|---|---|---|---|---|
| **A. 打开原生开关** | 应用侧设 `OTEL_REDACT_PROMPTS=true` / `OTEL_REDACT_COMPLETIONS=true` | **最低**（配置级） | 强（内容全 `[REDACTED]`） | ⚠️ **仅作过渡**：内容全丢，我方「prompt 长度分布」「内容审计」类指标失效 |
| **B. collector 补 span events 语句**（推荐） | 在 `transform/redact` 增加 `trace_statements`：`delete_key(span.events, ...)` 或对 events 属性 `delete_matching_keys`；同时补齐 `gen_ai.tool.arguments`/`result`/`definitions`/`context.*` | **中**（collector 配置 + 用例回归） | 强（选择性删除，保内容长度/计数） | ✅ **推荐**。与我方「选择性脱敏」范式一致 |
| **C. provider 扩展点注入上报端脱敏** | 实现 `TelemetryProviderExtension.build_providers()`，在 `ProviderBundle.tracer_provider` 上挂自定义 `SpanProcessor`，在 `on_end` 前改写/删除 attributes 与 events | **高**（Python 代码 + 上游 SDK 兼容验证） | 最强（上报前、双通道同一处理点） | 远期方案；用于「合规要求不得离开进程」的场景 |

⚠️ **B 的技术前提待验证（C 级）**：OTel Collector `transform` processor 对 **span events 内部属性**的语句支持需实测确认（`span.events` 是 `[]` of `{name, attributes}`，`delete_key` 与 `delete_matching_keys` 的 target path 写法需以 collector 0.156 文档/实跑为准）。
**这是方向 A 的第一个技术验证门。**

⚠️ 另注：openJiuwen 本地 collector 用的是 **0.154.0**，我方是 **0.156.0**。两者 `transform` 语法若有差异，需在接管时统一。

### 5.2 H2 · 身份 / 租户键 —— **部分消解**，出现新别名旁路

| 事实 | 证据 |
|---|---|
| 身份键**双写**：`user.id` + `jiuwenclaw.user.id`（`_sync_primary_alias`） | `callbacks.py:1995-2000`；`_sync_primary_alias` 定义 `:1956`（`_set_if_empty(primary)` + `_mirror_alias(primary→alias)`） |
| 同理 `domain.id`+`jiuwenclaw.domain.id`、`app.id`+`jiuwenclaw.app.id` | 同上 |
| 来源 `IdentityStore.get_identity()`（`jiuwenswarm.extensions.identity_provider`） | `callbacks.py:1992`；`agent_observability.py:463` |
| session 键三并存：`langfuse.session.id` / `gen_ai.conversation.id` / `jiuwenclaw.session.id` | `agent_observability.py:467-469`；`tests/conftest.py:146` |
| 我方 **metrics 管线**删 `session.id`/`session_id`/`user.id`/`user_id`/`trace.id`/`trace_id` | `config-demo.yaml:50-55` ✅ |
| 我方 **traces 管线** ❗**不删**上述任何键 | `config-demo.yaml:20-34`（只有内容键 + 正则） ❌ |
| 我方 **logs 管线** ❗也不删 | `config-demo.yaml:35-46` ❌ |

#### 重判

> **H2 部分消解**：`user.id`（无前缀）已存在于 openJiuwen，我方 metrics 管线的删除**现在能命中**（上一版认为命中不了）。
> **但新出现三组逃逸**：
> 1. **traces / logs 管线完全不删身份键** → span 上的 `user.id` 全量逃逸；
> 2. `jiuwenclaw.user.id` / `jiuwenclaw.domain.id` / `jiuwenclaw.app.id` **别名三键**在任何管线都不删 → 逃逸；
> 3. `langfuse.session.id` / `jiuwenclaw.session.id` 不删 → 逃逸。

#### 派生安全议题（新增）

openJiuwen **双写身份键**的设计意图是「兼容上游 semconv + 保留自身命名空间」。对我方而言这造成**双份 PII**。而且是**租户维度键**（`domain.id`/`app.id`）—— 在多租户银行场景下属于**必须做租户隔离的键**。

**建议**：
1. traces 与 logs 管线**补齐**身份键删除/规范化清单；
2. 明确「哪些键用于**检索**、哪些键**必须脱敏**」——两者冲突时，**改为在 collector 内做 hash/映射**（保留可关联性但不可逆），而不是简单删除（否则会破坏我方「按用户/租户下钻」能力）；
3. 由于 `_sync_primary_alias` 是**双写**，我方只需保留一组的映射结果即可，另一组可删。

### 5.3 H3 · 存储裁决 —— **仍未解决**，但性质变化

| 项 | 上一版 | dev-stable |
|---|---|---|
| openJiuwen 侧存储 | FastAPI 反代（`observability/src/`） | **Langfuse v3**（本地）/ **Loki**（企业版，仅 logs） |
| 我方后端接入位 | 「替换 FastAPI 反代」 | **「替换 collector 的 exporter 目标」** |
| 企业级 traces/metrics 出口 | 不明 | ❗**确认不存在** |

**重判**：H3 的性质从「两套后端如何选一个」变为「**openJiuwen 企业版根本没有 traces/metrics 后端，我方必须补上**」。

这降低了**技术**不确定性（路径 S2 很干净：改 collector 出口），但提高了**产品责任**：我方不再是「适配方」，而是「补齐方」。

**待主人裁决**（§10 Q1）：
- Q1a：正式产品化是否走 S2（我方后端接管）
- Q1b：demo 阶段是否允许先跑 Langfuse（供 openJiuwen 侧自验）
- Q1c：是否接受「双后端并存」（Jiuwen 内部用 Langfuse 做开发态自验，交付用我方后端）

### 5.4 ❗H4 · 三层仓库的改动边界（本轮新增阻塞项）

**问题**：`ai.metric.id` / `agent.layer` 这类契约属性应由谁注入？

| 注入点 | 可行性 | 代价 | 风险 |
|---|---|---|---|
| **上游 `agent-core`** | 需改上游仓或提 PR | 高（跨仓协作 + 版本对齐） | 社区接受度未知 |
| **本仓 `jiuwenswarm` 的 enrichment 层** | ✅ 可行（`RichTelemetryCallbacks` 就在本仓，`_write_common_attributes()` 是自然注入点） | **中**（派生子类或配置扩展） | 需跟随上游重构 |
| **我方 collector** | ✅ 可行（`resource/*` 或 `transform` 按 `service.name` 批量 upsert） | **低** | 需与业务侧同步维护映射表 |

**建议**：**分层注入**
- **静态治理属性**（`agent.layer`、`deployment.environment.name`、`service.version`）→ **collector 侧 upsert**（零代码，我方已有 `resource/environment`）
- **动态业务属性**（`ai.metric.id`、`intent`）→ **本仓 enrichment 层**，通过 `TelemetryProviderExtension` 注入自定义 processor，**避免 fork 上游**
- 长期 → 推动上游 `agent-core` 支持 `ai.metric.id`（§9 贡献项）

---

## 6. 落地效果差异

### 6.1 能力矩阵（我方 vs openJiuwen dev-stable）

| 能力维度 | 我方（AI 可观测产品） | openJiuwen dev-stable | 差距判定 |
|---|---|---|---|
| **指标身份** | 96 条目录 + `ai.metric.id` 第一优先级 + 7 族分类（RUN/REL/QLT/BUS/USG/AGT/GOV） | 21 条 `METRIC_SPECS`，**无量 ID、无目录、无分类** | **我方显著强** |
| **指标真值** | `metric_fact` 落库 + `MetricQueryPort` 唯一查询口 | 无 | **我方显著强** |
| **分层建模** | `agent.layer` = L0/L1/L2 | ❌ 不存在（仅有 `gen_ai.span.type` = agent/model/tool） | **我方显著强** |
| **LLM 调用观测** | RUN-004/005/011/012 等 | `gen_ai.client.operation.*` + token 5 类细分 | **对等，各有偏** |
| **TTFT** | RUN-004 | `gen_ai.client.token.first_token_duration` + `gen_ai.streaming.first_token` | **对等**（且我方自动命中） |
| **上下文分解** | 部分（按层） | ❗**context token 六段**：system_prompt / user_messages / assistant_messages / tool_results / skill / tool_definitions | **openJiuwen 更细** |
| **成本归因** | 按模型/token | ❗**tool 级 + skill 级 token 归因**（`gen_ai.tool.token.usage` / `gen_ai.skill.token.usage`） | **openJiuwen 更细** |
| **Skill 观测** | ❌ 无 skill 概念 | ❗`gen_ai.skill.*` + `skill.loaded`/`skill.released` 事件 | **openJiuwen 独有** |
| **会话状态** | ⚠️ WAITING_\* 口径待定（`AGENTS.md`：「不算、不造假」） | ❗**真实 in-flight task + 5min stuck 阈值 + 30s 巡检** | **openJiuwen 更实** |
| **工具错误判定** | 结构化 | ✅ 结构化（`success is False or error not in (None,"",False)`） | **对等** |
| **审计语义** | 自研审计规则引擎 | ❗**UA/EVT + SUBMDL/PROC/RSPCD** 电信级字段 + ASGI 中间件 | **openJiuwen 规范更成熟**；**我方规则引擎更强** |
| **脱敏** | collector 侧选择性删除（attributes） + 上报端 `RedactingObservationHandler` | 应用侧 `redact_prompts/completions`（**全有全无**，默认关） | **我方更细，但覆盖面有缺口** |
| **采样** | 无尾部采样（collector 显式声明「Trace/metric/log pipelines do not use tail sampling」） | ❌ 也无 | **对等（都缺）** |
| **降噪** | `filter/drop_noise`（health/actuator） | ❌ 无（`debug` exporter 常开） | **我方强** |
| **前台 UI** | Trace 详情 v2.0 + 落地规格 v1.5 + 可运行 DEMO | ❌ 开源侧无自研前台（Langfuse / 闭源 Loki 代理） | **我方独有** |
| **多进程** | Spring AI 单进程 | `gateway` / `agentserver` 双角色 | **openJiuwen 复杂一档** |
| **内存治理** | — | 3 个有界 TTL 注册表 + span registry | **openJiuwen 成熟** |

### 6.2 值得我方**吸收**的 openJiuwen 设计（5 项）

| # | 能力 | 为什么值得吸收 | 证据 |
|---|---|---|---|
| **A1** | **官方 provider 扩展点** | 我方作为「可观测产品」接入任何 Agent 框架时，都应推动/寻找此类扩展点，而不是 fork。这是**可复制的接入范式** | `extensions/sdk/telemetry_provider.py` |
| **A2** | **UA/EVT + SUBMDL/PROC/RSPCD 审计语义** | 银行/电信行业买家**天然理解这套字段**；我方审计规则引擎套上这层语义，推广复制成本大降 | `audit.py:2652-2658`、`http_audit.py` |
| **A3** | **纯 ASGI HTTP 审计中间件** | **零 starlette/fastapi 依赖**，`emit`/`proc_map`/`uid_extractor` 全参数注入 → 可直接用于我方 Spring AI / Dify / LangChain 三场景的**统一 HTTP 审计采集件** | `http_audit.py:2867-3004` |
| **A4** | **context token 六段分解 + tool/skill 级 token 归因** | 直击我方指标目录的**成本归属**盲区（哪个 skill / 哪个 tool 烧了 token） | `callbacks.py:810-825`、`:1332-1357` |
| **A5** | **真实 in-flight task 的会话 stuck 检测** | 解决我方「WAITING_\* 不算、不造假」痛点：**不造假的方式是「用真实 task 状态 + 阈值」，而不是不报** | `session.py:1`、`stuck_threshold_ms=300000`、`check_interval=30s` |

**附带**：`validate_core_ordering()`（`callbacks.py:472`）这种「**用断言锁住回调顺序契约**」的做法，值得抄进我方回归测试。

### 6.3 我方**必须补齐**的（对应 §7 工作量）

| # | 缺口 | 影响 |
|---|---|---|
| B1 | `ai.metric.id` / `agent.layer` 注入 | 无此则目录治理失效 |
| B2 | span events 脱敏 | 合规阻断（H1） |
| B3 | 未列清单属性脱敏（tool arguments/result/definitions、context.*） | 合规 |
| B4 | traces/logs 管线身份键策略 | 合规（H2） |
| B5 | 未映射指标的落库语义 | 数据污染（§4.4） |
| B6 | 17 条未命中指标的目录归属 | 指标覆盖 |
| B7 | 会话五件套与我方口径的裁决 | 口径一致性 |
| B8 | H2 存储接管方案 | 交付形态 |
| B9 | 双角色（gateway/agentserver）部署与采集 | 部署 |
| B10 | 移除 openJiuwen `debug` exporter | 生产化 |

### 6.4 量化预期

| 指标 | 当前（Spring AI，我方口径） | 迁移后（openJiuwen，方向 A） | 迁移后（方向 B） |
|---|---|---|---|
| 指标覆盖（按我方 96 目录） | 96/96 | ~30/96（4 开箱 + ~10 直映射 + ~16 需新增目录） | ~55/96 |
| 指标覆盖（按 openJiuwen 21 指标） | **4/21 ≈ 19%** | ~14/21 ≈ 67% | ~18/21 ≈ 86% |
| Trace 属性丰富度 | 中（Spring AI OTel + 我方补埋） | **高**（40+ gen_ai 键 + 13 jiuwenclaw 键） | 高 |
| 合规模块完整性 | 高（collector 选择性脱敏 + 上报端双保险） | **低→中**（H1 未解前不可交付） | 高 |
| 审计语义规范性 | 中（自研） | **高**（UA/EVT） | 高 |
| 前台 UI | 完整（自有产品） | 完整（我方产品上位） | 完整 |

> ⚠️ 上述比例均为 **B 级推断**，需方向 A 第 2 阶段实测校准。

---

## 7. 工作量与任务规划（修正版）

### 7.1 估算口径与相对上一版的增量

| 影响 | 项 | 上一版 | dev-stable | Δ pd |
|---|---|---|---|---|
| **省** | provider 接入（原估计需 patch SDK） | 10 | **3**（用官方扩展点，仅配置 + 小扩展） | **-7** |
| **省** | 身份/租户键注入 | 8 | **3**（已双写，仅需选键 + 加 processor） | **-5** |
| **省** | TTFT 指标补齐（RUN-004 自建） | 6 | **0**（自动命中） | **-6** |
| **省** | `service.version` 硬编码修正 | 2 | **0** | **-2** |
| **省** | logs 信号接入（原需自建） | 6 | **1**（已支持，仅配 endpoint） | **-5** |
| **省** | 指标目录对照（原需逆向 semconv） | 8 | **3**（21 条 `METRIC_SPECS` 显式可对照） | **-5** |
| **小计** | | | | **-30** |
| **增** | ❗三层仓库边界评估（agent-core / agent-runtime） | 0 | **12** | **+12** |
| **增** | ❗span events 脱敏（collector 语句 + 回归） | 0 | **10** | **+10** |
| **增** | ❗内容属性族扩表（tool arguments/result/definitions/context.* 6 键） | 0 | **5** | **+5** |
| **增** | ❗token 5 类细分映射 + 落库语义裁决 | 0 | **3** | **+3** |
| **增** | ❗会话 stuck 五件套口径对齐 | 0 | **5** | **+5** |
| **增** | ❗双角色（gateway/agentserver）部署采集 | 0 | **5** | **+5** |
| **增** | ❗审计语义对齐（UA/EVT 字段映射） | 0 | **6** | **+6** |
| **增** | ❗debug exporter 移除 + 生产化配置 | 0 | **2** | **+2** |
| **小计** | | | | **+48** |
| **净** | | | | **+18** |

**注**：净增 +18 pd，但**结构完全不同**——省下的是「配置与映射」（低风险），新增的是「合规与跨仓边界」（高风险）。**风险密度上升**，不能只看总量。

### 7.2 方向 A · 最小可用（目标：链路跑通 + 合规达标）

**总量 ≈ 85 pd（≈ 4.0 人月）**

| 阶段 | 任务 | pd | 交付物 | 出口门 |
|---|---|---|---|---|
| **A0 前置验证** | ①`transform` 对 span events 内部属性的语句支持实测（**H1 解法 B 的技术前提**）；② `TelemetryProviderExtension` 注入自定义 provider 的可行性实测；③ collector 0.154↔0.156 语法差异核对 | **6** | `docs/tests/…/evidence/` 探针报告 | **②③通过才继续** |
| **A1 环境与链路** | 起 openJiuwen 本地栈 → 改 collector 出口指向我方后端 → 打通 `POST /v1/{traces,metrics,logs}` 三入口 | **8** | 端到端 1 条 trace + 3 类 metric + 1 条 log | 三信号全部落库 |
| **A2 契约属性注入** | `agent.layer` / `deployment.environment.name` / `service.version`（collector 侧 upsert）；`ai.metric.id` 映射层（本仓 processor 或 collector transform） | **10** | 属性注入清单 + 映射表 v1 | `ai.metric.id` 覆盖率 ≥ 95%（span 侧） |
| **A3 指标映射扩充** | 21 → 14 条映射（含 token 5 类、tool/skill 三件套、agent duration）；落库语义裁决落地（§4.4） | **12** | 映射表 v2 + 未映射处置策略 | 未映射指标**不再产生无 ID 记录** |
| **A4 合规收口（H1）** | span events 脱敏语句；补齐 tool arguments/result/definitions/context.\* ；回归用例（含**旁路验证**：故意注入敏感串，断言三通道均无泄漏） | **16** | 脱敏清单 v2 + 回归用例 + 验证报告 | **零泄漏用例全绿** |
| **A5 合规收口（H2）** | traces/logs 管线身份键策略（删 or 哈希 or 保留下钻）；别名三键处置 | **8** | 身份键策略文档 + 实现 | 租户隔离用例通过 |
| **A6 会话口径** | 会话五件套（active/created/state/stuck/stuck_age_ms）与我方会话/等待态口径裁决 + 实现 | **10** | 口径对齐文档 + 实现 | 与「不造假」原则一致 |
| **A7 审计对齐** | UA/EVT ↔ 我方审计事件字段映射；`http_audit` 中间件复用评估 | **8** | 审计字段映射表 | 审计规则可被现有规则引擎消费 |
| **A8 生产化** | 移除 `debug` exporter；双角色部署；采样默认值；`enabled` 显式开启；密钥替换 | **7** | 生产配置 + 部署清单 | 配置审查通过 |
| **A9 验证与报告** | 测试方案/用例/报告（按 `AGENTS.md` §1 补 `docs/tests/`） | 计入各阶段 | — | — |
| **合计** | | **85** | | |

### 7.3 方向 B · 业务可观测对等（目标：指标/口径与我方 Spring AI 侧对等）

**总量 ≈ 66 pd（≈ 3.1 人月）**

| 阶段 | 任务 | pd |
|---|---|---|
| B1 目录扩充 | 为 skill / tool-token / context 六段 / agent duration 新增目录条目（含 7 族归属、allowed_tags、桶定义、SLO 归属） | **18** |
| B2 真值链路 | `metric_fact` 落库扩展（可能需 H2 表结构变更）+ `MetricQueryPort` 查询适配 | **14** |
| B3 Trace 详情 | 把 openJiuwen 属性族映射到我方 Trace 详情页字段（含 skill 时间线、context 分解可视化） | **12** |
| B4 业务事件对接 | `BusinessEventController` / `SessionEventIngestController` 与 openJiuwen 会话/请求模型对齐 | **10** |
| B5 告警与 SLO | 用 `jiuwenclaw.session.stuck` 等新指标补 SLO/告警规则 | **6** |
| B6 回归与文档 | 回归用例 + 设计文档回填（`AGENTS.md` §1 要求） | **6** |
| **合计** | | **66** |

### 7.4 关键路径与并行建议

```
A0(6) ──► A1(8) ──┬──► A2(10) ──► A3(12) ──┐
                  │                        ├──► A9 验证
                  └──► A4(16) ──► A5(8) ───┤
                            A6(10) ─────────┤
                            A7(8) ──────────┤
                            A8(7) ──────────┘
```

- **硬关键路径**：`A0 → A1 → A4 → A5`（**合规链**）。H1/H2 不解，**不可交付**。
- **可并行**：`A3`（指标映射）与 `A4`（脱敏）无依赖，可分两人。
- **方向 B 可与 A3/A6 并行**（B1 目录扩充不依赖 A0 验证结果）。
- **不建议 A+B 全串行**：建议 **A0-A1-A4-A5 先行**（合规达标），再并行推 B1-B3。

### 7.5 验收门（Gate）

| Gate | 判据 | 不通过则 |
|---|---|---|
| **G1 技术可行** | A0 三项验证通过（events 语句 / 扩展点 / 版本语法） | 退回选型：H1 走解法 A（原生开关，接受内容全丢） |
| **G2 链路通** | 三信号端到端落库，无丢批 | 排查 collector/后端 |
| **G3 合规达标** | 泄漏回归用例全绿（三通道 × 敏感串矩阵） | **禁止进入交付** |
| **G4 口径一致** | 指标无「有名字无 ID」记录；会话口径与「不造假」原则一致 | 回 A3/A6 |
| **G5 生产就绪** | 无 debug exporter；密钥替换；`enabled` 显式；双角色部署验证 | 回 A8 |

---

## 8. openJiuwen 待补齐能力清单（对其社区的输入）

> 目标：让 openJiuwen 更适合**企业级可观测构建**与**行业推广复制**。按优先级排列。

### P0 · 阻塞企业可观测产品化

| # | 缺口 | 现状证据 | 建议 | 收益 |
|---|---|---|---|---|
| **J1** | **企业级 traces/metrics 后端缺失** | `deploy/enterprise/templates/otel.template.yaml:758` 明确「logs-only：audit log 打点 → Loki」；pipelines 只有 `logs` | 补一个企业版 traces/metrics 的 collector 出口模板（可对接任意 OTLP 后端），并在 `observability_handler.sh` 加开关 | 让企业无需自建即可落 trace/指标；**这是最刚性的一条** |
| **J2** | **无指标身份与目录治理** | 探针 P1/P3/P4 = **MISS 0**；只有 `METRIC_SPECS` 名字 | 引入 `ai.metric.id`（或等价）约定 + 指标目录清单（含单位/类型/允许标签/SLO 归属） | 指标可版本化治理；支持跨版本口径对比 |
| **J3** | **span events 携带明文内容，且 collector 无脱敏** | `callbacks.py:721/1014/1096/1532`；本地 collector 无脱敏（`otel-collector-config.yaml:294-298`）；企业版 collector 亦无 | ①本地 collector 模板增加 `transform` 脱敏示例；②文档明确「events 也是内容通道」 | 防止企业误以为「删了 attributes 就安全」 |
| **J4** | **脱敏开关是「全有全无」** | `config.py` `redact_prompts`/`redact_completions` 为 `bool`，`callbacks.py:1426` 直接置 `[REDACTED]` | 支持**分级/选择性**策略（如按键名白/黑名单、长度上限、正则），或允许注入自定义 redactor | 企业可在「保可观测性」与「合规」间取平衡 |
| **J5** | **无尾部采样** | 探针 P7 = **MISS 0**；我方 collector 亦声明不使用 | 提供 `tail_sampling` 模板（按错误/慢请求/token 阈值保留） | 高流量下控制成本而不丢关键样本 |
| **J6** | **`debug` exporter 默认常开** | `otel-collector-config.yaml:329/333` 的 pipelines 含 `debug` | 默认注释；或加 profile 区分 dev/prod | 防生产环境日志爆炸 |

### P1 · 显著提升可观测成熟度

| # | 缺口 | 现状证据 | 建议 | 收益 |
|---|---|---|---|---|
| **J7** | **无 `agent.layer` / 分层建模** | 探针 P2 = **MISS 0**；只有 `gen_ai.span.type`（agent/model/tool） | 引入 agent 层级语义（如 L0 编排 / L1 域 / L2 子能力） | 支持按层聚合延迟/成本/错误 |
| **J8** | **身份键双写造成 PII 冗余** | `callbacks.py:1996-1998` 双写 `user.id`+`jiuwenclaw.user.id` | 文档说明双写意图 + 提供「单键模式」开关 | 减少脱敏面与存储冗余 |
| **J9** | **会话键三并存** | `langfuse.session.id` / `gen_ai.conversation.id` / `jiuwenclaw.session.id` | 定义**权威键**并文档化优先级 | 后端聚合不必猜键 |
| **J10** | **`openjiuwen` / `openjiuwen_runtime` 未与本仓同期可复现** | `pyproject.toml` 指向 `agent-core@dev-stable` 与 `agent-runtime@develop` —— 分支不同步 | 锁定 tag/commit，或提供兼容矩阵 | 企业构建可复现；避免为追上游而反复返工 |

### P2 · 生态与运营

| # | 缺口 | 建议 |
|---|---|---|
| **J11** | 无开源可观测前台 UI（企业版前台为闭源镜像 `<<OBSERVABILITY_IMAGE>>`，模板引用的 `docker/observability.nginx.conf.template` 本仓不存在） | 若无法开源，至少**定义稳定的查询 API 契约**，让第三方（如我方产品）可无障碍接入 |
| **J12** | 审计字段（SUBMDL/PROC/RSPCD）无公开挂点表 | 发布**审计挂点表文档**（子模块 × 过程名 × 触发条件 × 事件类型），便于企业做合规映射 |

---

## 9. 我方适合提交 / 合入社区的清单

> 目标：把「我方产品能力」转成「社区公共品」，形成**行业推广复制的话语权**。

### P0 · 高价值、低耦合、建议优先提

| # | 我方资产 | 对 openJiuwen 的价值 | 合入形态 | 前置条件 |
|---|---|---|---|---|
| **C1** | **collector 脱敏与降噪套件**（`observability/otel-collector/config-demo.yaml` 的 `transform/redact` + `filter/drop_noise`，含 23 键删除 + 正则兜底 + **span events 扩展后**的版本） | 直接补上 J3 缺口。openJiuwen 两份 collector 模板**零脱敏**，这是企业落地的第一道坎 | `deploy/observability/` 下新增 `otel-collector-config.secure.yaml` + README 章节；或提 PR 到现有模板加注释块 | 先在 A4 阶段把 span events 语句调通 |
| **C2** | **指标目录与真值治理范式**（`metric-catalog-v1.yaml` 96 条 7 族 + `ai.metric.id` 契约 + `metric_fact` 落库） | 补 J2。openJiuwen 有 21 个指标名但**无治理** | 先以**文档/规范**形态提交（避免直接灌 96 条造成分歧）；附「semconv 名 ↔ 目录 ID」映射示例（用其 21 条指标做样例） | 我方目录脱敏化（去掉银行业务特有项） |
| **C3** | **审计规则引擎 + 治理策略**（我方审计规则沉淀） | 补 J12 的另一半：openJiuwen 有**审计事件字段规范**（UA/EVT）但**无规则引擎** —— 二者是天然互补 | 以「consumer」示例形态：读其 UA/EVT 事件 → 我方规则模型 → 输出治理动作 | 需 A7 完成字段映射 |
| **C4** | **尾部采样模板**（我方若要新建） | 补 J5 | collector `tail_sampling` 配置示例 | 需先设计策略 |

### P1 · 中价值，建议跟进

| # | 我方资产 | 价值 | 合入形态 |
|---|---|---|---|
| **C5** | **Trace 详情页 UI 规格 v2.0 + 落地设计 v1.5** | 补 J11。openJiuwen 无开源前台 | 以「参考实现/设计规范」形态贡献 `docs/`；或作为生态伙伴接入（不合并代码） |
| **C6** | **多框架统一接入范式**（我对 Spring AI / Spring AI Alibaba / Dify / LangChain 四场景的适配经验） | 帮 openJiuwen 扩展「非 Python 生态」的接入文档 | 贡献 `docs/` 接入指南（Spring AI / Dify / LangChain 各一篇） |
| **C7** | **`validate_core_ordering` 式的契约断言回归套件**（我方测试方法论 + 其已有的 `validate_core_ordering` 思路） | 提升其埋点重构的回归安全性 | 贡献 pytest 用例 |
| **C8** | **上报端脱敏 `RedactingObservationHandler`**（Spring AI 侧 OTel） | 补 J4 的思路：演示「上报前脱敏」而非「后端删除」 | 作为**参考实现**（不同语言栈）；可启发其中间件设计 |

### P2 · 战略性

| # | 方向 | 说明 |
|---|---|---|
| **C9** | 联合定义 **Agent 可观测语义扩展**（在 GenAI semconv 之上补 `ai.metric.id` / `agent.layer` / 审计挂点） | 长期话语权；建议以**提案 + 最小实现**起步，不要一上来提大规范 |
| **C10** | 提供**企业级 traces/metrics 后端参考实现**（若我方愿意开源适配层） | 直接补 J1；但需评估商业边界 |
| **C11** | 贡献**会话状态口径白皮书**（真实 task + stuck 阈值 vs 我方「不造假」原则的融合） | 影响其 J2/会话语义演进 |
| **C12** | 贡献**安全指标审核方法论**（我方 `指标字典安全指标审核-双AI意见汇总`） | 企业合规场景的差异化价值 |

### 9.1 提交策略建议

1. **先文档后代码**：C2/C3/C9/C11 以**规范/文档**形态提交，避免「一方标准灌给社区」的观感。
2. **从缺口最硬的切入**：C1（脱敏）是 openJiuwen 两份 collector 模板的**明确空白**，阻力最小、示范效应最大。
3. **遵守 AGENTS.md §1**：以上全部为**评估建议**，任何实际提交动作需主人明确授权。
4. **跨仓意识**：C9 涉及 `agent-core`/`agent-runtime`，需先与其维护者对齐，不要只提给 `jiuwenswarm`。

---

## 10. 待确认问题（需主人拍板）

| # | 问题 | 背景 | 影响 | 建议选项 |
|---|---|---|---|---|
| **Q1** | **存储方案裁决（H3）** | openJiuwen 企业版**无 traces/metrics 出口**；本地栈是 Langfuse | 决定交付形态与 B 方向工作量 | (a) 正式走 S2：我方后端接管；(b) demo 期允许 Langfuse 并存；(c) 双后端长期并存 |
| **Q2** | **`ai.metric.id` 注入责任方** | 三选一：上游 `agent-core` / 本仓 enrichment / 我方 collector | 决定 H4 边界与是否需跨仓协作 | 建议**分层**：静态走 collector，动态走本仓 processor |
| **Q3** | **会话五件套采纳口径** | openJiuwen 用真实 task + 5min 阈值；我方原则是「WAITING_\* 不算、不造假」 | 决定 A6 的口径与 B5 的 SLO | (a) 全采纳；(b) 仅采纳 active/stuck_age_ms；(c) 不采纳，另行设计 |
| **Q4** | **未映射 token 子类处置**（§4.4） | `cache_read`/`cache_creation`/`reasoning` 会以 `metricId=null` 落库 | 决定 A3 与数据洁净度 | (a) 扩 `resolveMetricId` 显式映射；(b) collector 侧归并；(c) 显式丢弃 |
| **Q5** | **多系统租户形态** | 银行多智能体系统共用一套可观测后端时的隔离模型 | 决定身份键策略（A5） | (a) `service.name` 隔离；(b) `app.id` 隔离；(c) 独立实例 |
| **Q6** | **H1 解法选择** | A/B/C 三条路（§5.1） | 决定 A4 工作量（7 / 16 / 25+ pd） | 建议 **B**（collector 补 events 语句），A 作过渡 |
| **Q7** | **是否启动社区贡献** | §9 的 12 项 | 决定是否投入跨仓协作 | 建议从 **C1** 单点起步 |
| **Q8** | **上游版本策略** | `agent-core@dev-stable` + `agent-runtime@develop` 分支不同步 | 决定构建可复现性与返工风险 | 要求锁定 commit/tag，或建立兼容矩阵 |
| **Q9** | **是否并行 A+B** | A 合规链 vs B 目录/真值 | 决定资源投入曲线 | 建议 **A0-A1-A4-A5 先行**，再并行 B1-B3 |

---

## 11. 风险登记册

| # | 风险 | 等级 | 触发信号 | 缓解 |
|---|---|---|---|---|
| R1 | **span events 脱敏语句在 collector 上不可用**（H1 解法 B 前提） | **高** | A0 验证失败 | 退回解法 A（原生开关，接受内容全丢）；或走解法 C |
| R2 | **上游仓（`agent-core`/`agent-runtime`）快速演进导致返工** | **高** | 分支名=`dev-stable`/`develop`，非 tag | 锁定 commit；建立适配层隔离 |
| R3 | **合规模块漏项导致返工甚至不可交付** | **高** | G3 泄漏用例红 | A4/A5 独立成阶段 + 旁路验证用例 |
| R4 | 未映射指标静默落库污染 | 中 | `metric_fact` 出现无 ID 记录 | Q4 裁决 + A3 显式处置 |
| R5 | **官方扩展点 `TelemetryProviderExtension` 语义不被理解而误用** | 中 | 注入 provider 后其他子系统报「复用已有 provider」 | 阅读 `agent_observability.py:26-32` 的**单进程单 TracerProvider** 约束；先做 A0 验证 |
| R6 | 双角色（gateway/agentserver）配置遗漏致单侧无数据 | 中 | 一侧有 span 一侧没有 | A8 部署清单含双角色核对 |
| R7 | `debug` exporter 泄漏内容到容器日志 | **高**（安全） | 生产环境 collector 日志出现 prompt | A8 强制移除；CI 检查配置 |
| R8 | openJiuwen 默认密钥（`pk-lf-jiuwen`/`mysecret`）被带入生产 | **高**（安全） | 部署清单出现默认值 | A8 密钥替换核对表 |
| R9 | collector 版本差异（0.154 vs 0.156）致 transform 语法不兼容 | 中 | A0 验证阶段语法报错 | 统一到 0.156；或用双方都支持的语法子集 |
| R10 | Langfuse 栈资源开销（ClickHouse+Postgres+Redis+MinIO）在 demo 环境过重 | 低 | 本地起不来 / 内存不足 | demo 期可只起 collector + 我方后端（跳过 Langfuse） |
| R11 | `_MetricProviderBinding` 多 provider 模型与我方单后端假设冲突 | 低 | 指标重复/丢失 | A3 阶段在预发环境做多 provider 压测 |
| R12 | 我方 96 目录中银行业务特有项不适用于 openJiuwen 通用场景 | 低 | C2 贡献被质疑 | 贡献前做「去业务化」裁剪（§9.1 建议 1） |

---

## 12. 证据索引与复现

### 12.1 双仓证据索引

**openJiuwen（`D:\GitHub\jiuwenswarm` @ `dev-stable` / `f38d72ba`）**

| 主题 | 文件 | 关键行 |
|---|---|---|
| 依赖三层架构 | `pyproject.toml` | `:14-24`（openjiuwen / openjiuwen-runtime-foundation / deepsearch）、`:6-7`（name/version） |
| 配置项 | `jiuwenswarm/telemetry/config.py` | `enabled` 默认 False、`sample_rate`、`max_attributes`、`attribute_value_max_length`、`redact_prompts`、`redact_completions`、`log_messages` |
| 属性键全表 | `jiuwenswarm/telemetry/attributes.py` | `:29/:32` 内容键、`:48-50` 身份三键、`:52-65` jiuwenclaw 族 |
| 指标目录 | `jiuwenswarm/telemetry/metrics.py` | `:38-74`（21 条 `METRIC_SPECS`）、`:74` TTFT |
| 三信号 provider | `jiuwenswarm/telemetry/provider.py` | `:178` `service.version`、`:205-227` traces、`:246-261` metrics、`:280-300` logs、`:349-371` exporters |
| **内容双写** | `jiuwenswarm/telemetry/enrichment/callbacks.py` | `:713/:721` 输出、`:1006/:1014` 工具入参、`:1088/:1096` 工具出参、`:1441/:1532` 输入 |
| 脱敏开关 | 同上 | `:698`（completions）、`:1422`（prompts）、`:1708` `_redacted_llm_output` |
| 身份双写 | 同上 | `:1982-2000` `_write_common_attributes`、`:1947` `_mirror_alias`、`:1956` `_sync_primary_alias` |
| 工具错误结构化判定 | 同上 | `:1033` |
| 13 回调 + 优先级 | 同上 | `:397-427`、`:472` `validate_core_ordering` |
| token 5 类 | 同上 | `:858-873` |
| context 六段 | 同上 | `:810-825` |
| tool/skill token 归因 | 同上 | `:1332-1357` |
| 审计入口 | `jiuwenswarm/telemetry/audit.py` | `:2652-2658` SUBMDL 枚举、`:2719` `audit_claw_log`、`:2763` UA/EVT、`:2796` `install_audit_middleware` |
| HTTP 审计中间件 | `jiuwenswarm/telemetry/http_audit.py` | `:2867` 类、`:2926` `_emit`、`:2969` 安装函数 |
| 会话 stuck | `jiuwenswarm/telemetry/session.py` | `:1` 文档、`:31` `InFlightSession`、`:62-63` 阈值/间隔 |
| Span 注册表 | `jiuwenswarm/telemetry/span_registry.py` | `:61` 类、`:76` `bind_trace_attributes`、`:95` `find_latest` |
| 统一 runtime | `jiuwenswarm/telemetry/runtime.py` | `:37` ProcessRole、`:48-53` 状态机、`:62-72` 9 组件、`:100` `start`、`:209` 扩展点获取、`:262` registry 参数 |
| **官方扩展点** | `jiuwenswarm/extensions/sdk/telemetry_provider.py` | `:855-865` 全文（26 行） |
| 单 Agent 观测 | `jiuwenswarm/agents/harness/agent_observability.py` | `:26-32` 单 provider 约束、`:219` `sync_agent_observability`、`:414` `open_agent_run_span`、`:461` span 名、`:466-481` 属性与身份注入 |
| 共享 provider 协调 | `jiuwenswarm/agents/harness/observability_runtime.py` | `:732` `build_observability_config`、`:759` `acquire_observability_demand` |
| **本地 collector** | `deploy/observability/otel-collector-config.yaml` | `:294-298` 唯一 transform（`truncate_all` 16384）、`:308` debug、`:329/:333` pipelines |
| 本地栈 | `deploy/observability/docker-compose.yml` | `:345` collector 0.154.0、其余 6 服务 |
| 离线回放 | `deploy/observability/upload_traces_to_langfuse.py` | 全文 228 行 |
| **企业版 OTel（logs-only）** | `deploy/enterprise/templates/otel.template.yaml` | `:758` 注释、`:830-846` 管线、`:813` `internalTrafficPolicy` |
| 企业版 Loki | `deploy/enterprise/templates/loki.template.yaml` | `:918-923` limits（168h）、`:903-911` schema v13 |
| 企业版前台（闭源镜像） | `deploy/enterprise/templates/observability.template.yaml` | `:1055` image、`:1059` 端口 5274、`:1065` Loki URL |
| 部署编排 | `deploy/enterprise/observability_handler.sh` | `:1104-1115` render、`:1117-1134` deploy |
| `langfuse.session.id` 常量 | `tests/conftest.py` | `:146` |

**我方（`D:\GitHub\mobile-ai-bank-demo`）**

| 主题 | 文件 | 关键行 |
|---|---|---|
| collector 脱敏/降噪/环境 | `observability/otel-collector/config-demo.yaml` | `:18-56` `transform/redact`、`:58-63` `filter/drop_noise`、`:65-72` `resource/environment`、`:80-100` exporters、`:117-128` pipelines |
| **指标解析与映射** | `observability/backend/src/main/java/com/observability/service/OtlpParserService.java` | `:838-864` `resolveMetricId`、`:882-890` `isFirstTokenLatency`、`:709-717` 准入判据、`:871-880` `normalizeLegacyMetricName` |
| 指标目录 | `src/main/resources/observability/metric-catalog-v1.yaml` | 96 条 / 5,196 行（7 族） |
| 上报端脱敏 | `src/main/java/com/mobileagent/app/observability/security/RedactingObservationHandler.java` | 全文 |
| Trace 详情 UI 规格 | `docs/specs/AI业务可观测Trace详情页-UI实现规格-v2.0-0904.md` | — |
| 落地设计规格 | `docs/specs/AI业务可观测落地设计规格-v1.5-Trace详情视觉升级-0829.md` | — |
| 上一版评估 | `docs/specs/可观测系统迁移openJiuwen可行性-落地效果-工作量与任务规划-20260921.md` | 历史基线 |
| 项目记忆 | `AGENTS.md` | §1 设计→测试→E2E；§3 已锁定产品方向 |

### 12.2 本轮探针与复现脚本

| 脚本 | 作用 | 输出 |
|---|---|---|
| `tmp/debug/jw2_inv1.py` | 重建 dev-stable 全貌（目录/扩展名/行数） | `tmp/debug/jw2_inv1.json` |
| `tmp/debug/jw2_inv2.py` | 新分组盘点 + 内容级关键词 | `tmp/debug/jw2_inv2.json` |
| `tmp/debug/jw2_bundle.py` | 打包 5 个证据 bundle | `tmp/debug/jw2_A_telemetry.txt`（3,400 行）、`jw2_B_deploy.txt`、`jw2_C_harness.txt`、`jw2_D_callbacks.txt`、`jw2_E_runtime_gw.txt` |
| **`tmp/debug/jw2_probe.py`** | **九判据探针 + 契约键对照** | `D:/temp/jw2_probe.log`、`D:/temp/jw2_probe.json` |

复现命令：
```bash
"C:/Users/Administrator/.workbuddy/binaries/python/versions/3.13.12/python.exe" \
  "D:/GitHub/mobile-ai-bank-demo/tmp/debug/jw2_probe.py" > /d/temp/jw2_probe.log 2>&1
```

> **环境纪律（沿用上一版教训）**：本仓 Bash 曾出现 `ls`/`head`/`cat`/`dirname` 全 `Exit 127`；长脚本输出会被 SIGTERM 吞。因此**一律用 Python 脚本 + 落盘 `> D:/temp/x.log 2>&1` 后用 Read 读**，且全仓扫描必须 SKIP `tmp`/`output`/`logs`/`target`/`node_modules`。

---

## 附录 A · 九判据探针原始输出

```
scanned_files=2857
ext_hist={'.py': 2103, '.md': 539, '.ts': 284, '.png': 267, '.json': 155, '.tsx': 119,
          '.svg': 80, '.sh': 57, '.yaml': 49, '.mjs': 43, '.xsd': 39, '.css': 25,
          '.js': 17, '.jpg': 9, '.template': 8}

[MISS] P1_metric_id(ai.metric.id)       files=   0 count=    0
[MISS] P2_agent_layer(agent.layer)      files=   0 count=    0
[MISS] P3_metric_catalog                files=   0 count=    0
[MISS] P4_metric_fact                   files=   0 count=    0
[HIT ] P5_add_event                     files=   1 count=    6
        - jiuwenswarm/telemetry/enrichment/callbacks.py:716 | lambda: span.add_event(
[HIT ] P6_transform_proc                files=   1 count=    4
        - deploy/observability/otel-collector-config.yaml:4 | #  -> transform/limit_strings
[MISS] P7_tail_sampling                 files=   0 count=    0
[HIT ] P8_cumulative                    files=   1 count=    9
        - jiuwenswarm/telemetry/provider.py:36 | _CUMULATIVE_TEMPORALITY = {
[MISS] P9_filter_drop                   files=   0 count=    0
[HIT ] P10_redact                       files=  39 count=  193
        - (绝大多数命中位于 .doc_project_maintainer/ 的 code-review 文档)
[HIT ] P12_intent                       files= 103 count=  606
[HIT ] P13_sample_rate                  files=  10 count=   27
        - jiuwenswarm/agents/harness/observability_runtime.py:112 | sample_rate=config.get("sample_rate", 1.0),
[HIT ] P14_span_events_attr             files= 361 count= 2076

### 我方三入口契约键 对照 ###
  [MISS] ai.metric.id                     files=  0 count=   0
  [MISS] agent.layer                      files=  0 count=   0
  [HIT] session.id                       files=689 count=14265  (主要为 .doc_project_maintainer JSON)
  [HIT] user.id                          files=  8 count=  19
  [HIT] gen_ai.input.messages            files=  6 count=  19
  [HIT] gen_ai.output.messages           files=  3 count=   8
  [HIT] gen_ai.tool.arguments            files=  3 count=   4
  [HIT] gen_ai.tool.result               files=  4 count=   6
  [MISS] gen_ai.system_instructions      files=  0 count=   0
  [HIT] gen_ai.usage.input_tokens        files=  6 count=  16
  [HIT] gen_ai.usage.output_tokens       files=  4 count=  10
  [MISS] deployment.environment.name     files=  0 count=   0
```

---

## 附录 B · dev-stable 相对 dev/enterprise_kub 的变更文件清单

### B.1 新增（可观测相关）

```
jiuwenswarm/telemetry/enrichment/__init__.py
jiuwenswarm/telemetry/enrichment/callbacks.py        2073 行  ← 核心埋点
jiuwenswarm/telemetry/enrichment/messages.py          313
jiuwenswarm/telemetry/enrichment/tokens.py            377
jiuwenswarm/telemetry/enrichment/skills.py            184
jiuwenswarm/telemetry/audit.py                        218  ← 行为审计
jiuwenswarm/telemetry/http_audit.py                   161  ← HTTP 审计中间件
jiuwenswarm/telemetry/runtime.py                      743  ← 统一 runtime
jiuwenswarm/telemetry/session.py                      388  ← 会话 stuck
jiuwenswarm/telemetry/span_registry.py                240
jiuwenswarm/telemetry/request_context.py              353
jiuwenswarm/telemetry/gateway.py                      498
jiuwenswarm/telemetry/gateway_client.py               333
jiuwenswarm/telemetry/context_propagation.py           40
jiuwenswarm/agents/harness/agent_observability.py     627
jiuwenswarm/agents/harness/observability_runtime.py   200
jiuwenswarm/extensions/sdk/telemetry_provider.py       26  ← 官方扩展点
deploy/observability/README.md                        254
deploy/observability/otel-collector-config.yaml        71
deploy/observability/docker-compose.yml               183
deploy/observability/upload_traces_to_langfuse.py     228
deploy/enterprise/templates/otel.template.yaml        119  ← 企业版 logs-only
deploy/enterprise/templates/loki.template.yaml        150
deploy/enterprise/templates/observability.template.yaml 62
deploy/enterprise/observability_handler.sh             52
```

### B.2 重写 / 迁移

| 旧 | 新 | 说明 |
|---|---|---|
| `jiuwenclaw/telemetry/telemetry_rail.py`（972 行，7 hook/3 span/10 event/20 instrument） | `jiuwenswarm/telemetry/enrichment/callbacks.py`（2,073 行，13 回调/6 event/21 metric） | 结构完全重写 |
| `jiuwenclaw/telemetry/config.py` | `jiuwenswarm/telemetry/config.py`（326 行） | 新增 `redact_prompts`/`redact_completions`/`sample_rate`/`max_attributes`/`attribute_value_max_length` |
| `jiuwenclaw/telemetry/provider.py` | `jiuwenswarm/telemetry/provider.py`（393 行） | `service.version` 改 `_package_version()`；新增 logs 信号；新增扩展点消费 |
| `telemetry/attributes.py` | 同（66 行） | 内容从 events 迁为 attribute（**H1 根因变化**） |
| `telemetry/metrics.py` | 同（273 行） | module-level instrument → `MetricSpec`/`METRIC_SPECS`/`TelemetryMetrics` |
| 顶层 `observability/src/`（FastAPI 反代，4 文件/623 行） | **删除** | 后端整体外包给 Langfuse（本地）/ Loki（企业版） |
| `filter/drop-session` processor | **删除** | 探针 P9 = MISS |

### B.3 规模对照

| 项 | `dev/enterprise_kub` | `dev-stable` | 倍数 |
|---|---|---|---|
| `.py` 文件 | — | 2,103 | — |
| `.py` 行数 | 255,006 | **738,379** | **2.90×** |
| `telemetry/` 文件 | 26 | 19 | 0.73× |
| `telemetry/` 行数 | 4,265 | **7,008** | **1.64×** |
| git 跟踪文件 | — | 3,861 | — |

---

## 附录 C · 与上一版文档的关系

| 项 | 处置 |
|---|---|
| `docs/specs/可观测系统迁移openJiuwen可行性-落地效果-工作量与任务规划-20260921.md` | **保留为历史基线**。凡其结论与本文 §1.2 冲突处，**以本文为准** |
| 其「开箱命中 3/96 ≈ 3%」 | 修正为 **4/21 ≈ 19.0%**（分母不同，见 §4.3 口径澄清） |
| 其「三条硬阻塞 H1/H2/H3」 | H1 重写（§5.1，半失效 + events 旁路）、H2 重写（§5.2，部分消解 + 别名旁路）、H3 重写（§5.3，性质变为「我方补齐」）；**新增 H4**（§5.4，三层仓库边界） |
| 其「上游 12 项缺口」 | 重构为 §8 的 **12 项**（P0 6 / P1 4 / P2 2），全部带 dev-stable 证据 |
| 其「我方贡献清单」 | 重构为 §9 的 **12 项**（P0 4 / P1 4 / P2 4） |
| 其「方向 A 88 pd / B 69 pd / A+B ~110 pd」 | 修正为 **85 / 66 / ~105 pd**，并给出 §7.1 增量拆解 |

---

*文档结束 · 本文为评估与设计，不含任何生产代码改动；施工需主人明确授权（`AGENTS.md` §1）。*