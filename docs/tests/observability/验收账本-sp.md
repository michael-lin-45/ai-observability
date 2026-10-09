# 验收账本 · Studio 一期后端轨 A 探针（不作生产准出）（8 条 / 1 组）

> **本文件由 `test/observability/acceptance_ledger.py` 生成骨架，判定列由逐案执行时填写。**
>
> **判定只允许 4 个值**：`BACKEND_PROBE_PASS` / `BACKEND_PROBE_FAIL` / `BLOCKED` / `NOT_RUN`。其中 `BLOCKED` 必须填「阻断原因」与「解除条件」；**范围内必需项不得以 `SKIP`/`BLOCKED` 冲抵 `PASS` 数**（依据：补测整改计划 §2、测试报告 §5）。
>
> 用例来源：`docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md`；**ID 不重编号**（现行基数 8 条 / 1 组）。

## 0. 逐组进度

| 组 | 条数 | BACKEND_PROBE_PASS | BACKEND_PROBE_FAIL | BLOCKED | NOT_RUN | 未填 |
|---|---:|---:|---:|---:|---:|---:|
| `SP` | 8 | 8 | 0 | 0 | 0 | 0 |
| **合计** | **8** | 8 | 0 | 0 | 0 | 0 |

## 1. 逐案明细

| # | 用例 ID | 组 | 优先级 | 判定 | 证据指针 | 命令/复现 | 缺陷 | 阻断原因 | 解除条件 | 复测时间 |
|---:|---|---|---|---|---|---|---|---|---|---|
| 1 | `SP-A` | `SP` | — | BACKEND_PROBE_PASS | 隔离 SQLite+Chroma 启动原版后端；`health`={status:healthy, service:Jiuwen Agent Studio Backend, version:1.0.0}；`frontend_started=false`、`llm_used=false`（探针不启前端、不做构建）；`resource_peak`={scope:process_tree_rss, interval_ms:200, sample_count:271, sample_error_count:0, peak_rss_bytes:371785728 约 354.5MiB}；`owned_pid` 终态已回收。制品 `tmp/test/studio-run22-1006/manifest.json` | `python test/observability/studio_track_a_e2e.py --out tmp/test/studio-run22-1006 --reviewed-file <上游 10 个 dirty 文件逐一>`（须先把 `uv` 注入 PATH；冷启动窗口可用 `STUDIO_TRACK_A_STARTUP_TIMEOUT_SECONDS` 覆盖） |  |  |  | 2026-10-07 |
| 2 | `SP-B` | `SP` | — | BACKEND_PROBE_PASS | 认证 multipart 导入正例返回 workflow_id+version；canvas 回读新 node ID 与导出件旧 ID `isdisjoint`；三负例各被拒且可辨——未认证 http 401、缺 `space_id` http 422、畸形 DSL 严格校验 http 200/code 400（未静默放行） | 同 SP-A |  |  |  | 2026-10-07 |
| 3 | `SP-C` | `SP` | — | BACKEND_PROBE_PASS | **fixture 基址登记**：`http://127.0.0.1:61973`（run22 实测；OS 分配空闲 loopback 端口，`start_fixture(port=0)`；仅 POST）；归属**我方本地只读 fixture** `test/observability/studio_track_a_fixture.py`——白名单 127.0.0.1 且排除 3000/5173/8000/8080/9090，响应恒 `transaction_executed=false`、`synthetic=true`，无真实转账/客户副作用/密钥明文；fixture 实收 `/review`、`/balance`、`/unavailable`、`/slow`；三类失败各自终态 error、`error_code=203007`、节点级 error 保留（非 2xx、超时 1s 对 2s 慢响应、坏 URL） | 同 SP-A |  |  |  | 2026-10-07 |
| 4 | `SP-D` | `SP` | — | BACKEND_PROBE_PASS | 真分支输入 amount=99999 ⇒ fixture 实收 `/review`；`workflow_execution.status=finish`、`mode=0`、`duration=46`；`workflow_execution_details` 恰 1 条 `status=finish` 的 HTTP 节点（工作流轨按表取值，不查 `trace_detail`） | 同 SP-A |  |  |  | 2026-10-07 |
| 5 | `SP-E` | `SP` | — | BACKEND_PROBE_PASS | 假分支输入 amount=1 ⇒ fixture 实收 `/balance`（未触发 review 分支）；`status=finish`、`mode=0`、`duration=207`；与 SP-D 实走路径的区分依据为 details 实走子边，非节点存在性 | 同 SP-A |  |  |  | 2026-10-07 |
| 6 | `SP-F` | `SP` | — | BACKEND_PROBE_PASS | 评测用 `PatternType.ROUTING=0`；`metrics`={total_results:1, passed:1, success_rate:1.0, task_pass_rate:1.0} 且结果已持久化；结果 `trace_id` **唯一命中**同 workflow_id/version 的源 `workflow_execution`（status=finish、mode=0），命中数=1 | 同 SP-A |  |  |  | 2026-10-07 |
| 7 | `SP-G` | `SP` | — | BACKEND_PROBE_PASS | `schema_fingerprints`（dialect=sqlite）按**轨别**分基准：workflow 轨=`workflow_execution`+`workflow_execution_details`（sha256 `d07c3998d7139e78…`）、agent 轨=`trace_summary`+`trace_detail`（sha256 `c925b50dd13a8d22…`）；**方言已入 key**；两次独立 run（run20/run22）指纹**逐位一致**、可复现；sqlite 实测建表（`trace_summary` 靠 main.py 硬编码 create_all、迁移零命中）不误报 `SOURCE_SCHEMA_DRIFT`；工作流轨 `mode` 恒 0 属结构性事实 | 同 SP-A |  |  |  | 2026-10-07 |
| 8 | `SP-H` | `SP` | — | BACKEND_PROBE_PASS | ①**SSE 客户端断连**：HTTP 节点指向 2s 的 `/slow`（节点 timeout=30，schema 上限 300），待 fixture 已收请求、运行在飞时断开——客户端读得 **1344 字节**后中断且未收到 `TRACK_A_TERMINAL`；后端存活；该次运行不落 `workflow_execution` 行（`recorded_execution_rows:0`）；失败留**可复测日志**（`backend.log` 含 `Workflow execution starting: conversation_id=sse_disconnect_probe`）。②**重复请求不伪造成功**：同流重跑落**独立行** id=6、`trace_id=cc3e8656…`、`status=finish`、duration=2029，与断连尝试的 trace 不同。③**执行态错误鉴权**：缺 token 与坏 token 各一次，均 http **401** 且不建任何执行行。④错误节点输出见 SP-C 三类失败。fixture 恒 `transaction_executed=false`，无交易 receipt | 同 SP-A |  |  |  | 2026-10-07 |
