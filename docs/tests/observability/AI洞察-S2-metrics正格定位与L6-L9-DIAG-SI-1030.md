# AI 洞察 S2 窗口 · metrics 正格定位 + DIAG/SI/L6-L9 实跑（1030 三轮）

- 时间：2026-10-30 11:24–12:10（GMT+8）
- 工作区：`D:\GitHub\mobile-ai-bank-demo`
- 本轮入口：上一轮遗留「metrics-pos FAIL 只记 reasonType 无法定位」→ 继续推进
- 结论摘要：**九格 9/9 PASS（并修掉了误判根因）、DIAG 34 PASS/0 FAIL/2 NOT_RUN、SI 41/41 PASS、L6/L8/L9 PASS、L7 FAIL（历史死信）**；UI / INIT / 聚合 仍 NOT_RUN

---

## 0. 一句话结论

上一轮 `metrics-pos` 的 FAIL **不是产品缺陷，是我的 producer 载荷单位写错**；而它之所以当时"看不出原因"，是产品侧把"单位不可换算"记成了 `NAME_MISMATCH`。两处都已修好并被 A/B 证明。

---

## 1. 关键定位过程（可复现）

### 1.1 先补可观测性，再谈判断

`OtlpParserService.rejectGovernedPoint` 原来只打异常类名：

```java
log.warn("[OtlpParser] Dropped governed metric point metric={}, reasonType={}",
        metricName, cause.getClass().getSimpleName());   // 只有 IllegalArgumentException
```

而 `MetricRejectionLedger` 已持久化 `reasonOf(cause)` 到 `obs_metric_rejection`，但 `reasonOf` 对未分类异常统一兜底成 `NAME_MISMATCH`。两者叠加 = 完全看不到是哪一道校验。

修法（`ObservabilityBackend`，两处）：

1. 日志补 `reason` 与 `message`：
   ```java
   log.warn("[OtlpParser] Dropped governed metric point metric={}, reason={}, reasonType={}, message={}",
           metricName, reasonOf(cause), cause.getClass().getSimpleName(),
           message == null ? "" : message.substring(0, Math.min(message.length(), 300)));
   ```
2. `reasonOf` 增加独立分类 `UNIT_MISMATCH`（匹配 `source unit`），不再落进 `NAME_MISMATCH` 兜底。

### 1.2 真正的原因

新日志一次命中：

```
[OtlpParser] Dropped governed metric point metric=gen_ai.client.token.usage,
reason=UNIT_MISMATCH, reasonType=IllegalArgumentException,
message=Metric source unit cannot be normalized to catalog unit
```

`BackendMetricCatalog.unitScale` 只允许两个方向：

- `source == target` → 1.0
- `COUNTER` 且 `target == "1"` 且 `source` 形如 `{token}` → 1.0（UCUM 无量纲注解）

而 RUN-011 的目录单位是 `{token}`，我的 producer 发的是 `unit: "1"` → 反向换算，必然抛异常。

**结论：producer 载荷错误（测试件缺陷），产品行为正确。**

### 1.3 修 producer

- `build_payload(..., metric_unit='{token}')`，新增 `--metric-unit`（默认 `{token}`）。
- 顺带修一个**判据造假风险**：正格原来用「该 metric_id 总数 >=1」，历史行会让人误判为落库。改为**增量**，且让 SQL 自己算增量：
  ```sql
  SELECT COUNT(*) - <投递前基线> AS CNT FROM metric_fact WHERE metric_id = 'RUN-011'
  ```
  输出即增量，`rawCount` 与 SQL 输出一致，不另造数。

### 1.4 A/B 证明（同一后端、同一库）

| 轮次 | 单位 | metrics 正格读数 | 总判定 | 退出码 |
|---|---|---|---|---|
| A（`ng1030h`） | `{token}` | `rawCount=1`（基线 2） | **PASS=9 FAIL=0** | 0 |
| B（`ng1030i`，故意错） | `1` | `rawCount=0` | **PASS=8 FAIL=1**（`metrics-pos / pos-not-landed`） | 1 |

B 轮同时把 `UNIT_MISMATCH` 记进账本（`count_value=1`），证明新分类生效、且该载荷确实被丢弃。

**九格最终证据**：`tmp/test/h127-1030/ab-pos-cells.json` + `ab-pos-cells-verdict.json`（runId `ng1030h`）
所用后端 jar：`tmp/test/maven-targets/stack-incremental/observability-backend/observability-backend-0.1.0-SNAPSHOT.jar`
sha256 `c675bc7463a936b310485d840da1d7ebe90e063a05a0246064306f83a5a3028d`

---

## 2. DIAG（AIC-DIAG-01..07）

驱动：`tmp/test/h127/window_p_driver.py`（依赖外部已就绪的 19090/19092，`wait_backend` 定义了但 main 未调用 —— 见 §6 F-4'）

- 故障轮：`diag06-fault-round.py` 9 条全 PASS（`verdict=PASS`）
- 探针轮：`probe_diag.py` → **passed=34 failed=0 notRun=2**
  - `AIC-DIAG-07 agent-metrics-identity`：NOT_RUN（需真实 RootBank agent/Micrometer 构建，R2）
  - `AIC-DIAG-07 micrometer-sdk-identity`：NOT_RUN（同上）
- 驱动退出码 1 是"总体 verdict=NOT_RUN"的表达，**不是断言失败**（`fails=[]`）

证据：`tmp/test/h127/diagwin/evidence/diag-probe-result.json`、`tmp/test/h127-1030/diag-window-p-final.log`

---

## 3. SI（AUTH + ING）

驱动：`tmp/test/h127/window_si_driver.py`

第一轮 **全部 10061 连接被拒并崩在 `SYS_B=None`** —— 原因是该驱动"前置 19090/19092 空闲"指**由外部起后端**，它自己只发 HTTP，不启动后端（`wait_backend` 从未被调用）。

改用「全新库 `siwin` + `--no-seed-ops`」起窗口后端（保留 bootstrap 首次改密路径）后：

**41/41 PASS，退出码 0**，覆盖：
- AUTH-01 首登 → AUTH-02 强改密/旧会话 401/重登/设置/自授范围/overview 可用/标志清除
- AUTH-04 角色与账号矩阵（U-N 403、U-0 403、U-A 200、U-AB 200、U-OP 动作 A 200 / B 403）
- AUTH-05 越查 B=403、AUTH-06 无授权 403、AUTH-07 伪造 systemKey 403、AUTH-09 无会话 401
- ING-01 三信号 200、ING-03 受治理样本与 gauge+delta、ING-04 查询链（canonical/FRESH/非空点）、ING-05 坏载荷 400/未注册 200/未知指标入账本

证据：`tmp/test/h127/window-si.json`、`tmp/test/h127-1030/si-window-final2.log`

---

## 4. L6–L9 观测层（本轮真跑，含银行应用）

主人指示"银行应用没运行，你自己启动啊" → 已启动银行应用（8080，带 OTel javaagent，OTLP → collector 14318）。

### L6 银行日志 flush —— **PASS**

- 真实业务两轮对话：`查一下我的账户余额` → `COMPLETED`（返回总资产/可用余额/持仓）；`介绍一下稳健型理财产品` → `INTERRUPTED`（追问投资期限）
- 落库：`logs` 表 `service_name='mobile-ai-bank-agent'` **613 行**；`spans` 同服务 **344 行**

### L7 会话 outbox —— **FAIL（不掩盖）**

银行侧 SQLite `session_outbox`（`data/memory-20260827.db`）：

| 状态 | 条数 |
|---|---|
| SENT | 2003 |
| **DEAD** | **115** |
| PENDING | 0 |
| SENDING | 0 |

- 115 条 DEAD **全部是历史积压**：按日 2026-08-27(2) / 09-07(5) / 09-09(3) / 09-10(1) / 09-11(26) / 09-12(1) / 09-13(17) / 09-14(2) / 10-20(53) / 10-21(1) / 10-23(4)
- 错误码：`SESSION_EVENT_REJECTED` 82（样本 summary 全是 `delivery rejected with status 401`）、`TRANSPORT_EXCEPTION` 28、`SESSION_EVENT_RETRYABLE` 3、`SCHEMA_INVALID_LEGACY` 2
- **今日新增 DEAD = 0**；今日 4 条会话事实全部 SENT（观测库 `session_fact_events=4`）
- 根因线索：`ObservabilityProperties.Session.backendUrl` 默认 `http://127.0.0.1:9090`（R126-04 已记录该回落行为）。银行若不带 `--observability.session.backend-url`，所有会话事件打到 9090 被拒 → 重试至 10 次 → DEAD（401 类）
- 严格判据 `DEAD/PENDING/SENDING=0` **不成立**，故判 FAIL；清理历史死信需单独授权（本轮不动数据）

### L8 collector 导出链 —— **PASS**

`http://127.0.0.1:18887/metrics`（collector self-telemetry）：

- 探针前基线 `otelcol_exporter_sent_spans=1`，投一条真实 span 后 **2**（增量证明导出真的发生）
- 银行流量后 `otelcol_exporter_sent_spans{exporter="otlp_http/json_backend",server_port="19090"} = 115`
- `otelcol_exporter_queue_size` 三 pipeline 全 **0**
- 失败计数器 `send_failed_spans` / `enqueue_failed_spans` **从未创建**（该族仅在失败时注册）→ 证据里显式记入 `absentCounters`，不静默当 0

### L9 指标目录 → 事实 → 查询 —— **PASS**

- `GET /api/v1/metrics/catalog`：命中 RUN-011，`canonicalName=gen_ai.client.token.usage`
- `POST /api/v1/metrics/query/batch`：`code=0`、`points=1`
- 库内：`metric_fact` RUN-011 **2 行**

**重要前置（否则必假红）**：`metric.query-source` 默认 `prometheus`，没起 Prometheus 时查询返回
`status=UNAVAILABLE, points=[]`，即使 `metric_fact` 有数据。必须 `OBS_METRIC_QUERY_SOURCE=sql`。
这就是"缺数 vs 真 0"家族的又一处来源。

证据：`tmp/test/h127-1030/cp-layers-l6-l9.json`（含各文件 sha256 与 jsonPointer）、`l8-evidence.json`、`l9-evidence-sql.json`、`l7-outbox-counts.json`

---

## 5. 仍未做（逐条给原因，不含糊）

| 门 | 状态 | 原因 / 解除条件 |
|---|---|---|
| UI 七 Tab / 四态 / 刷新 / 晚到 / 退出 | **NOT_RUN** | spec 指向 `http://127.0.0.1:18765` 且读 `tmp/test/h127/ui-creds.json`；本轮未起前端、账号矩阵与后端库不匹配 |
| INIT 门 | **NOT_RUN** | 本轮未执行；需按原门正式跑（会重置证据目录） |
| DIAG-07 两条身份腿 | **NOT_RUN** | 需真实 RootBank agent/Micrometer 构建（R2），探针不能替代 |
| 九格 → `leg_aggregator` 聚合 | **NOT_RUN** | 各门 leg-results 尚未按 typed evidence 合同成批产出；不喂半成品 |
| L7 判定 | **FAIL** | 银行侧 115 条历史 DEAD；清账需主人单独授权 |

---

## 6. 本轮顺带查实的产品/工程事实（都已复现，建议入库）

1. **`unitScale` 单向换算**：只允许 `{token}→1`，不允许 `1→{token}`；RUN-011 目录单位是 `{token}`，因此生产端必须发 `{token}`。
2. **`reasonOf` 兜底会误标**：凡是未被 `contains` 命中的异常一律 `NAME_MISMATCH`，已补 `UNIT_MISMATCH`；其余仍有兜底风险，建议后续收敛为「未知原因」单列而不是复用 NAME_MISMATCH。
3. **`metric.query-source` 默认 prometheus**：无 Prometheus 时 governed 查询 `UNAVAILABLE`，与"真缺数"外观相同。判读前先看 `OBS_METRIC_QUERY_SOURCE`。
4. **银行会话桥默认回落 9090**：不带 `--observability.session.backend-url` 时事件全打 9090，最终 10 次重试后 DEAD（这正是 115 条历史死信的成因画像）。
5. **窗口/驱动类脚本不启后端**：`window_p_driver` / `window_si_driver` 都只等待、不启动；`window_si_driver.wait_backend` 定义但从未调用（已在 §2/§3 说明）。→ F-4 的 `window-backend-launch.py` 就是补这个口子。
6. **`probe_diag.build_traces` 返回三元组**（payload, traceId, spanId），直接投递会被序列化成 JSON 数组，collector 报 `ReadObject: expect { or ,` 400。
7. **窗口后端需同时具备**：`MANAGEMENT_SECURITY_*`（管理口 Basic 独立凭据，不查用户库）+ `OBS_INGEST_TOKEN`（不注入则 fail-closed 全 401）。两者已在 launcher 内固定。

---

## 7. 本轮代码/脚本变更清单

| 文件 | 变更 | 验证 |
|---|---|---|
| `observability/backend/.../OtlpParserService.java` | dropped 日志补 `reason`+`message`；`reasonOf` 增 `UNIT_MISMATCH` | 新日志实测出现完整 message；B 轮账本出现 `UNIT_MISMATCH` |
| `test/observability/ai-insight-closure/nine_grid_producer.py` | 单位参数化（默认 `{token}`）；正格改**增量**判据（SQL 自算增量） | A/B：9/9 vs 8/9，退出码 0 vs 1 |
| `test/observability/ai-insight-closure/l8-collector-export-probe.py` | 新增：collector 导出链观测（基线+增量、absent 计数器显式记录） | 实跑 PASS，sent 1→2 |
| `test/observability/ai-insight-closure/l9-observability-probe.py` | 新增：目录→查询→事实三件套观测，缺一件即 BLOCKED | 实跑 PASS（catalog/query/fact 全中） |

未改动：冻结 release、历史证据、`authwin` 库、任何远程。

---

## 8. 服务启停与账本

- 窗口后端：`tmp/test/h127/window-backend/pid-ledger.jsonl`（append-only，start/stop 成对；本轮 stop 全部 `actualExit=0`）
- collector：`col-console-launch/stop.py`，`collector-l8.exit=0`（优雅退出）
- 银行应用：`tmp/test/h127-1030/bank-app-l6.log` / `bank-app-l7.log`
- 收尾复核：8080 / 19090 / 19092 / 14317 / 14318 / 18887 / 19564 / 19565 **全部 CLOSED**

---

## 9. 下一轮建议（按依赖顺序）

1. **L7 清账决策**：115 条历史 DEAD 是"清"还是"留证后归档"，需主人拍板；同时给银行默认 backend-url 加"非 19090 拒绝启动"的护栏（R126-04 已有类似要求）。
2. **UI 门**：起前端 18765 + 对齐 `ui-creds.json` 与后端库（建议直接用 `siwin`，它已有 mbank-demo / credit-mall-lc 与完整账号矩阵）。
3. **INIT 门**：单独窗口跑，避免与其他证据目录互踩。
4. **聚合**：把九格 / DIAG / SI 的 leg-results 按 typed evidence 合同补齐后调 `leg_aggregator.py aggregate`（v5）。
