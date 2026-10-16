# LangChain 侧「0 当哨兵」同类核查（2026-10-05）

## 0. 这份核查回答什么，结论是什么

Dify 侧于同日实测确认一条**静默数据污染**模式：`provider_response_latency` / `message_tokens` / `answer_tokens`
三列均为 `nullable=False` + `server_default=0` ⇒ **Dify 用 0 表示"没有值"，从不写 NULL**；
把 0 当测量值上报就会污染下游均值（详见 `00 §2 R-66`、`74 §A1.1`）。

本核查问：**LangChain 侧的 recorder 有没有同族缺陷？**

**三条结论**（按重要性排序）：

| # | 结论 | 强度 |
|---|---|---|
| **1** | **0 直通不是疏漏，而是被 P0 用例锁定的有意设计**（`NEG-07`：`None` 跳过、真 0 才产点）⇒ **与 Dify 侧口径相反**，且两侧汇入**同一套 `match_rules` 链**，需要裁决 | 实测 |
| **2** | **LC 侧 token 链路存在一个已验证的真缺陷**：`ChatOpenAI` 的 `llm_output["token_usage"]` 用的是 **`prompt_tokens`/`completion_tokens`**，而 `record_usage` 只认 `input_tokens`/`output_tokens` ⇒ **token 用量 100% 丢失**，且台账报的原因（`usage_missing`）**是错的** | 实测（1.6.4 wheel + langchain-openai 1.6.7 源码） |
| **3** | **耗时链路（RUN-005）没有真实产出通道**：唯一调用点依赖 `kwargs["duration_seconds"]`，而该 kwarg 在 **langchain-core 1.6.4 全包命中 0 次** | 实测 |

**后果限定（重要）**：结论 2 与 3 **当前都不可达** —— demo 里没有 LLM、且 `BankCallbackHandler` 全仓**无装配点**。
两者都是**潜伏缺陷**，会在 `G-L1` 解封、挂上真实模型的那一刻同时引爆。
**也正因如此**，结论 1 里 `NEG-07` 所依赖的前提（"LangChain 传来的 0 一定是真 0"）**从未被真机验证过**。

**本轮未改任何 LC 代码** —— 理由见 §5 D。

---

## 1. 逐模块核查结果

**对象**：`adapters/langchain-py/bank_obs_lc/`（11 个模块，**全文通读**，非仅 grep）

| 模块 / 检查点 | 有「0 当哨兵」问题？ | 判据 |
|---|---|---|
| `metrics.record_usage`（token） | ⚠️ **0 直通，但有意设计** | `usage[key] is None` 才跳过 ⇒ `{"input_tokens":0}` 产出一个值为 0 的点；`tests/test_contracts.py:116` 锁定该行为 |
| `metrics.record_duration_seconds` | ⚠️ 同类；**且无真实产出通道**（见 §3②） | `seconds is None` 才跳过 |
| `metrics.record_tool` | ⚠️ 同类，且**可达** | `duration_seconds is not None` 才产点 ⇒ 传 0 会产出 `0 s` |
| `metrics.record_cost` | 否 | 不在价格表 → 记 `WAITING_EXTERNAL` + 告警，不产 0 |
| `metrics.record_operation` | 否 | 恒为字面量 `1`，非来源值 |
| `availability.present` | 否（已正确） | `value is None` → `WAITING_SOURCE`、显示 `-`；`RUN-004`/`AGT-016~018` 固定 `NOT_IMPLEMENTED` 且 `value=None` |
| `callbacks._usage` | ⚠️ 见 §3① | 回退链 `usage_metadata` → `token_usage` → `response.usage_metadata` |
| `logs` / `session_sink` / `node_map` / `topology` / `business_events` / `hitl` / `config` | 否 | 无「缺数默认成 0」写法 |
| **naive 时间列**（Dify 侧第二个陷阱） | **不存在对应面** | LC 侧不读数据库；`session_sink.emit` 用 `datetime.now(timezone.utc)` 直接产出 `…Z` |

**「`or 0` 默认值」扫描**：`bank_obs_lc/` 命中 **0**、`tests/` 命中 **0**。
⇒ 本包没有「缺数即填 0」的写法；缺数判据一律 `is None`（`metrics.py` 内 `is None`/`is not None` 共 **5** 处）。

---

## 2. 「0 直通」是**有意设计**（关键证据）

LC 侧不是没人想到这个问题 —— 它被单列成一条 **P0 用例**：

`docs/tests/observability/LangChain与LangGraph适配-测试用例-0922.md:207`

> | NEG-07 | `usage_metadata=None` 且 `token=0` 混淆 | 两者区分：`None` 跳过；真 0 才产点（防 PL-1 假绿） | **P0** |

同文档 `:36` 的 MET-06 规定另一半：

> | MET-06 | **fake 轨**（无 usage） | recorder **不产 0 值点**，改记 `metric_observation_skipped(reason=usage_missing)`；UI 该指标显示 `WAITING_SOURCE`，**不得显示 0**（PL-1 + I-4） | **P0** |

代码与之一致。⇒ **LC 侧立场：0 是真实上报值，必须保留。**

### 与 Dify 侧的口径冲突

| | Dify 侧（DB 投影） | LC 侧（recorder） |
|---|---|---|
| 缺数怎么表达 | **0**（`nullable=False server_default=0`，永不 NULL） | `None` / 键缺失 |
| 收到 0 怎么办 | **视为缺数**：不出耗时、不出 token，记 `SOURCE_NOT_NORMAL` | **视为有效值**：产出 `0 ms` / `0 tok` |
| 依据 | 实测（镜像源码 + 实机 `\d`） | 设计用例 NEG-07（P0） |

两侧产出的是**同一批 canonical 指标名**，经 profile 同一套 `strip_prefixes` + `match_rules` 链落到**同一个目录条目**
（`74 §A1` 明确「不重复造指标」）⇒ **同一指标会被一侧过滤、被另一侧计入**。

---

## 3. 两处附带发现 —— **均已实测确认**（本轮完成了取证）

> 取证过程：本机原无 `langchain`。先 `pip install langchain-core langchain-openai`（隔离 venv），
> 再用 `pip download --no-deps langchain-core==1.6.4` 取**项目锁定版**（`requirements.lock` 写 `langchain-core==1.6.4`）
> 并直接解 wheel 读源码，避免"用错版本取证"。

### ① `llm_output["token_usage"]` 键名与 `record_usage` 不匹配 ⇒ **token 用量 100% 丢失**

**上游实测**（`langchain_openai` **1.6.7** 源码）：

```
chat_models/base.py:2105   token_usage = response_dict.get("usage")          # ← OpenAI 原始 usage
chat_models/base.py:2124   llm_output = {"token_usage": token_usage, ...}
```

`response_dict["usage"]` 是 **OpenAI REST 的原始 usage 对象**，键为 `prompt_tokens`/`completion_tokens`/`total_tokens`。
旁证（同包 `chat_models/azure.py:170-176` 的官方示例）：

```python
response_metadata={
    "token_usage": {"completion_tokens": 6, "prompt_tokens": 28, "total_tokens": 34},
    ...
}
```

**归一化后的键名在别处**：同一函数用 `_create_usage_metadata(token_usage, service_tier)` 产出
`input_tokens`/`output_tokens`，但它落在 **`message.usage_metadata`**（`base.py:2111`），
**不在 `llm_output` 里**。

**我方实测**（`bank_obs_lc/`）：

- `callbacks._usage()`：`llm_output` 无 `usage_metadata` 键时**回退到 `llm_output["token_usage"]`**
  —— 对 `ChatOpenAI`，`llm_output` 只有 `token_usage`/`model_provider`/`model_name`/`system_fingerprint`，
  **没有 `usage_metadata`** ⇒ 必然走这支回退，拿到的是**旧式键名**的 dict；
- `metrics.record_usage()`：只读 `input_tokens` / `output_tokens`；
- 计数取证：包内 `input_tokens|output_tokens` 出现 **4** 次，`prompt_tokens|completion_tokens` 出现 **0** 次。

⇒ **结论**：挂上 `ChatOpenAI` 后，每一次 LLM 调用都是 `operation.count +1` + `skipped: usage_missing`，
**token 用量一个点都不会产出**。

⚠️ **危害性质**：不是静默丢数（有 `skipped` 记录，未违反 I-2），**而是原因误报** ——
数据明明在，台账却说"缺 usage"。更麻烦的是它与 `MET-06` 的**预期**撞脸：
MET-06 本就期望"无 usage 时记 `usage_missing`"，所以这个缺陷会**伪装成按设计工作**，
只有拿真实回调 dump 才能区分。⇒ 这说明 `MET-06` 这条 P0 用例**缺一个否定面**：
"有 usage 却记成 `usage_missing`" 应当单独判红。

> 版本注记：`langchain-openai` **不在**本项目 `requirements.lock` 里（该文件只锁 `langchain-core==1.6.4` /
> `langsmith==0.13.0` / `langgraph==1.2.9`）。所以本节用的是 1.6.7（当前 latest），
> **属于"未锁定版本上的实测"** —— 选定 provider 版本后须复核一次。

### ② `record_duration_seconds` 无真实产出通道 ⇒ RUN-005 在 LC 侧形同虚设

**我方实测**：**1** 个定义、**1** 个调用点：

```
bank_obs_lc/callbacks.py:42:  self.recorder.record_duration_seconds(duration, model=kwargs.get("model"))
```

该调用点在 `on_llm_error` 内，第 41 行 `if duration is not None` 守门，取自 `kwargs.get("duration_seconds")`。

**上游实测**（直接解 `langchain-core==1.6.4` wheel）：

```
on_llm_error(self, error: BaseException, *, run_id: UUID, parent_run_id: UUID|None = None,
             tags: list[str]|None = None, **kwargs: Any) -> Any      # ← 无 duration_seconds
on_llm_end  (self, response: LLMResult, *, run_id: UUID, ...)         # ← 无 duration_seconds

duration_seconds 在 base.py 命中: 0
duration_seconds 在整个 1.6.4 wheel 命中: 0
（另测 langchain_openai 1.6.7 全包：同样命中 0）
```

⇒ LangChain **从不传** `duration_seconds` ⇒ 该分支在真实路径上**恒不触发**。
`gen_ai.client.operation.duration`（RUN-005）在 LC 侧**只有测试的合成调用**会产出：
`tests/test_contracts.py:103` 手写 `handler.on_llm_error(TimeoutError("slow"), duration_seconds=1.2, model="fake")`。
即 **`MET-03`（"LLM 抛错时 duration 仍入库"）在真机上会通过得没有意义**。

### ③ 顺带确认：整条指标链路从未运行过

- demo **没有 LLM**：`demo/credit-mall-langchain/chain_app.py` 是纯 `RunnableLambda` 序列；
  `graph_app.py` 内 `model|llm|Callback|Chat` **零命中**。
- `BankCallbackHandler` 全仓引用只在 **测试**（`tests/test_contracts.py`）与 **设计文档**（`57/58`）里，
  **没有任何装配点**。
- `58 §B` 设计写「挂 **6** 个钩子（`on_chat_model_start/on_llm_end/on_tool_start/on_tool_end/on_llm_error/on_tool_error`）」，
  实现里只有 **4** 个（缺 `on_chat_model_start` / `on_tool_start`）。

⇒ 结论 2/3 是**潜伏**而非现行故障；同时 `NEG-07` 的前提**没有真机证据**。

---

## 4. 未发现问题的部分（同为结论）

- **naive 时间列**：Dify 侧第二个陷阱在 LC 侧**无对应面**（不读 DB，`session_sink` 用 tz-aware UTC）。
- **`availability.present`**：已知不可得的指标固定 `NOT_IMPLEMENTED` / `value=None` / `display="-"`，不把 0 显示成有效值 —— 与 I-4 一致。
- **`cost` 通路**：模型不在价格表 → `WAITING_EXTERNAL` + 告警，不产 0。

---

## 5. 处置建议（需主人裁决）

| # | 事项 | 说明 |
|---|---|---|
| **A** | **裁决两侧口径**：`gen_ai.client.token.usage` 收到 0 时，过滤还是保留？ | 两侧现在相反且汇入同一链。**新增论据**：结论 2 说明 LC 侧现在**根本拿不到 token**（键名不匹配），所以"0 该不该过滤"在能拿到数据之前都是纸上问题 —— **建议先修 B，拿到真实数据再裁 A**。<br>**★2026-10-11 推翻（R-91）**：主人质疑后做**四线拉通取证**，本条的前提有两处不成立 —— ①「两侧相反」是**把来源的存储表示法误当成了分析口径**（Dify 的 0 是它自己 DB 的 `server_default=0` 约定，导出器把它**翻译回「未观测」**是适配器职责）；②「汇入同一链」只对**名字→ID 的映射**成立，**值**按 `sourceSeriesKey` 各自独立序列、独立累积基线（`SqlMetricQueryAdapter:384`），且 counter 的 `increment(0) ≡ 什么都不做`。**结论：伪冲突，无需裁决**。详见 `docs/reviews/observability/四框架缺数语义拉通分析-1011.md` |
| **B** | **修附带发现①**（键名归一）：在 `_usage()` 或 `record_usage()` 里同时接受 `prompt_tokens`/`completion_tokens`，并**按上游实际形状判**（`llm_output["token_usage"]` = 旧式；`message.usage_metadata` = 新式） | 这是**明确的缺陷修复**（恢复本来就要采的数据），不涉及语义裁决 ⇒ 可与 A 解耦、先做 |
| **C** | **修附带发现②**：为耗时补一条真实产出通道（如 `on_llm_start`/`on_llm_end` 打点自算，或改从 span 取） | 需先定"耗时从哪来"，属设计决策。**注意**：补通道前先定 0 语义（A），否则会把新的 0 灌进同一条链。**★2026-10-11 更新**：「耗时从哪来」**在设计里已有答案** —— `58 §A1` 第 65 行早已指定 `on_chat_model_start`→`on_llm_end` 计时（工具族同理走 `on_tool_start`→`on_tool_end`），故本条不构成新决策，**已按设计施工并真机验证**（见 §8）。0 语义担忧不成立：单调时钟不会产出 0，且 `record_duration_seconds` 本就跳过 `None` |
| **D** | 给 §3① 补一条**否定面**测试：`usage = {"prompt_tokens": 5, "completion_tokens": 7}` ⇒ 必须**产点**，不得记 `usage_missing` | 把"有数据却被记成缺数"钉死，防止回归 |
| **E** | **本轮不改代码**（除 D 外） | A/C 未裁决前改码，等于用一条未验证假设覆盖另一条。而 B/D 是可独立成立的缺陷修复 —— 建议**只做 B+D**。**★2026-10-11 限定**：该纪律的适用前提是「C 属未裁决」；经复核 **C 的通道在 `58 §A1` 已指定**，故 C 已按设计施工（§8）。**A（两侧 0 口径）仍未裁决，维持不改** —— 待 §8 的真机数据出来后再裁 |

---

## 6. 证据清单（可复算）

```bash
# ── 对象：adapters/langchain-py/（bank_obs_lc/ 为主源码，不含 tests）
grep -rn "or 0" bank_obs_lc/ | wc -l                                  # → 0
grep -rn "or 0" tests/ | wc -l                                        # → 0
grep -c "def record_duration_seconds" bank_obs_lc/metrics.py          # → 1
grep -rn "record_duration_seconds(" bank_obs_lc/ | grep -v "def " | wc -l   # → 1（callbacks.py:42）
grep -o "input_tokens\|output_tokens" bank_obs_lc/*.py | wc -l        # → 4
grep -o "prompt_tokens\|completion_tokens" bank_obs_lc/*.py | wc -l   # → 0
grep -rn "is None\|is not None" bank_obs_lc/metrics.py | wc -l        # → 5

# ── 上游取证（本机隔离 venv）
pip install langchain-core langchain-openai          # → langchain-core 1.6.6 / langchain-openai 1.6.7
pip download --no-deps langchain-core==1.6.4 -d /tmp/lc164     # → 取项目锁定版
python - <<'PY'   # 直接解 wheel 读 1.6.4 源码
import zipfile
z = zipfile.ZipFile('/tmp/lc164/langchain_core-1.6.4-py3-none-any.whl')
src = z.read('langchain_core/callbacks/base.py').decode()
i = src.find('def on_llm_error('); print(' '.join(src[i:i+260].split()))
print('duration_seconds:', sum(z.read(n).decode('utf-8','ignore').count('duration_seconds')
                               for n in z.namelist() if n.endswith('.py')))
PY
# → 签名无 duration_seconds；全包命中 0
grep -rn "duration_seconds" $SITE/langchain_openai | wc -l            # → 0（1.6.7）
grep -o "prompt_tokens"  $SITE/langchain_openai | wc -l               # → 16（1.6.7）
grep -o "completion_tokens" $SITE/langchain_openai | wc -l            # → 24
grep -o "input_tokens"   $SITE/langchain_openai | wc -l               # → 105
```

| 引用 | 位置 |
|---|---|
| NEG-07（"None 跳过；真 0 才产点"） | `docs/tests/observability/LangChain与LangGraph适配-测试用例-0922.md:207` |
| MET-06（"不产 0 值点"） | 同上 `:36` |
| MET-03（"duration 仍入库"） | 同上 `:33` |
| 行为锁定测试 | `adapters/langchain-py/tests/test_contracts.py:110,116` |
| 上游 `llm_output["token_usage"]` 构造 | `langchain_openai/chat_models/base.py:2105,2124`（1.6.7） |
| 上游旧式键名旁证 | `langchain_openai/chat_models/azure.py:170-176`（1.6.7） |
| 上游回调签名 | `langchain_core/callbacks/base.py`（**1.6.4** wheel 实测） |
| 设计称 6 钩子 | `docs/specs/observability/design/58-…-0922.md:60` |
| Dify 侧对照口径 | `docs/specs/observability/design/00-…-0922.md §2 R-66` |

---

## 7. 落地记录（2026-10-06，只实施 §5 的 B + D）

按 §5 E 的建议**只做 B+D**；A（两侧 0 口径）与 C（耗时通道）**维持不动**（未裁决前改码等于用假设覆盖假设）。

| 项 | 落地 | 位置 |
|---|---|---|
| **B** 键名归一 | `record_usage` 现同时接受 **`prompt_tokens`/`completion_tokens`**（OpenAI 原始键名）与 `input_tokens`/`output_tokens`（LangChain 归一键）；新增 `TOKEN_ALIASES` + `_token_value()`，按「归一键 → 上游原始键」取第一个非 `None` 值，**缺数仍不产 0** | `adapters/langchain-py/bank_obs_lc/metrics.py` |
| **D** 否定面测试 | `test_neg08_openai_legacy_token_keys_are_not_missing`：`{"prompt_tokens":5,"completion_tokens":7}` ⇒ 必须产点、`skipped == []`；并覆盖 `llm_output` **只有 `token_usage`** 的真实 ChatOpenAI 形状（新增 `_LegacyResponse` fixture） | `adapters/langchain-py/tests/test_contracts.py` |

**约束保持（不放宽既有语义）**：`test_met06`（无 usage ⇒ 记 `usage_missing`）与 `test_neg07`（真 0 ⇒ 产 0 点）**均未改动** ⇒ 本次修复不动 `NEG-07`/`MET-06` 的口径。

**证伪（旧规则复算）**：

```
OLD rule -> wrote=False | skipped=[{'reason': 'usage_missing'}]
NEW rule -> points=[('input', 5), ('output', 7)] | skipped=[]
⇒ 该测试在修复前必失败 ⇒ 是真否定面，不是恒绿
```

**实测**：`python adapters/langchain-py/tests/test_contracts.py` → **Ran 23 tests … OK**（原 22 + 新增 1）。

**边界（未变）**：本修复**不改变** `G-L1` 的 `BLOCKED`（`adapters/langchain-py/.venv` 仍空壳），
也不产出真机证据 —— 结论 2 仍是**潜伏缺陷**的修复，其在真机生效需先解封 `G-L1`。

---

## 8. 落地记录（2026-10-11，实施 §5 的 C）

`G-L1` 解封后（`.venv` 重建 + 按 `requirements.lock` 装齐三包），本轮实施 **C**，并顺带修掉**同一族的工具钩子缺陷**。

### 8.1 改了什么

| 通道 | 打点钩子（`58 §A1` 第 65 / 67 行指定） | 产出 |
|---|---|---|
| `RUN-005` | `on_chat_model_start` → `on_llm_end` / `on_llm_error` | `gen_ai.client.operation.duration`（秒） |
| `AGT-020` | `on_tool_start` → `on_tool_end` / `on_tool_error` | `gen_ai.tool.duration` |

实现要点（`adapters/langchain-py/bank_obs_lc/callbacks.py`）：

1. **自算**：用 `time.monotonic()` 按 `run_id` 配对 start/end，结束时取差值。上游不传 `duration_seconds`，所以这是唯一通道。
2. **显式关键字优先**：`duration_seconds=` 存在时不覆盖，保持既有调用方兼容（`test_met03` 不回归）。
3. **不配对的 start 不产点**：拿不到 start 就**不产出**（不编造、不用 0 顶替，I-4）。
4. **工具名**：`on_tool_start` 取 `serialized["name"]`；`on_tool_end` 则会自带 `name` 关键字。
5. **模型名取不到就丢弃标签**：由 `Recorder._add` 丢弃该标签 —— 不编造模型名。
6. **配对表有界**：`_PENDING_LIMIT = 1024`，回调丢失时不会无界增长。

### 8.2 真机证据（不是契约测试的自证）

```
langchain_core 1.6.4 全包 'duration_seconds' 命中数 → 0
on_chat_model_start.run_id == on_llm_end.run_id      → 是（同一 01a12a3f…）
GenericFakeChatModel.serialized keys                 → ['id','lc','name','repr','type']（无 kwargs）
@tool 的 on_tool_start.serialized                    → {'name': 'points_lookup', 'description': 'Look up points.'}
on_tool_end kwargs                                   → 含 run_id 与 name='points_lookup'
```

`duration_seconds` 的 0 命中已固化为**前提守卫用例**（`test_upstream_still_never_passes_duration_seconds`）：
上游一旦开始传该关键字，用例会红，提醒重新评审优先级，而不是静默出现两套数。

### 8.3 测试

| 层 | 用例 |
|---|---|
| 契约（`test_contracts.py`，+6） | `met16` start→end 产耗时；`met17` 异常路径产耗时；`met19` 显式关键字优先；`met20` 工具族命名耗时；`neg09` 无 start 不产点；`neg10` 关闭态不留状态 |
| 实机（`test_live_langgraph.py`，+4） | 前提守卫；真 chat 模型驱动耗时通道；真 `@tool` 驱动工具族；真 `LLMResult` 的 usage 形状可读 |

**实测**：`adapters/langchain-py/tests/` → **37 passed in 3.08s**（29 契约 + 8 实机）。

### 8.4 边界

- **A（两侧 0 口径）仍未裁决，本轮未改**。现在 LC 侧能拿到真实 token 了，A 可以基于真数据裁，而不是纸上推演。
- **工具族 `AGT-020/021/022` 仍是幽灵 ID**（目录 0 命中）⇒ 即使产点也落 `UNMAPPED` 台账。Dify 侧 `workflow_node_executions` 的工具族投影**因映射目标不存在而仍不实装**。
- 本轮标签均按 `58 §A1` 取向填写；**未新增任何目录项**（LC-Q1 不变）。
