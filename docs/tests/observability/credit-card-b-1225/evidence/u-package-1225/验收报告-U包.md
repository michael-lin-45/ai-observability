# U 包验收报告 · 独立信用卡展示端与三模式适配网关

- 独立本地仓库：`D:\cc\credit-card-agent-demo-ui`（分支 `main`，初始提交 `4f88dd0159cb94f75a9b3b509329cf4fab68bb6b`，54 文件；无远端、未推送）
- 关联基线：`service-app-demo` `codex/card-a` `3baacbac528f39af554d803de6713bce12af9505`（未改动、工作区干净）
- 实测后端栈：`D:\cc\run-card-b`（`127.0.0.1:29600–29630`；远端 ES/Embedding/Rec 当前不可达，使用本地桩 `29630`＋真实 SenseNova LLM＋真实意图中控＋真实四域 JAR＋真实平台/Collector/Prometheus）
- 报告日期：2026-12-26（UTC 窗口 `2026-12-25T18:23:28Z..18:43:28Z`）

## 1. 验收汇总（U01–U08）

| 用例 | 状态 | 核心实测结果 | 证据 |
|---|---|---|---|
| U01 | PASS | 独立仓执行 `npm ci --prefer-offline`（171 包）、`npm run lint`、`npm test`（5/5）、`npm run build`（55 模块、0 `.map`）、`unittest`（3/3）均退出 0；无兄弟仓代码依赖 | `D:\cc\credit-card-agent-demo-ui` |
| U02 | PASS | `offline`（`29644/29645`）8 轮（四域＋余额＋空结果＋异常＋取消）全部通过；合成数据横幅可见；0 反馈按钮、0 上报请求、0 禁用 URL；`localStorage` 仅 `cc_demo_locale`、`cc_demo_session_id` | [u-offline.json](u-offline.json)、[u02-offline-chat.png](u02-offline-chat.png)、[u02-offline-modal.png](u02-offline-modal.png) |
| U03 | PASS | `intent`（`29646/29647`→`29611`）6 轮真实请求（权益、本地优惠、营销、逛商城、手输咖啡杯、积分余额）通过；仅中控横幅可见；0 反馈按钮、0 观测/账户请求 | [u-intent.json](u-intent.json)、[u03-intent-only.png](u03-intent-only.png) |
| U04 | PARTIAL | `observe`（`29648/29649`→`29611/29600/29608`）实测 `LOCAL_DEAL` 一轮（`sfe7960c7bb84` / `7e3a57abc809ba72f54fc38302f2ad44`）：`presented_ack=1`、`presented_emitted=1`、卡片 3/3 曝光 1 点击、反馈 HTTP 200、`pending=0`、平台会话 `turnCount=1/completed`、`QLT-021=2.0`、`QLT-022=0.0`、`QLT-023=1.0`、`QLT-031=1.0`、`BUS-017=0.25` 全部 `FRESH`。未在独立网关重跑完整 6 轮 X01＋A05＋四域 F01 组合（主链已在 `run-card-b-1225` 通过），独立网关本身不直发 OTEL Trace/图 | [u-observe.json](u-observe.json)、[u04-observe-mode.png](u04-observe-mode.png) |
| U05 | PASS | `tests/test_gateway_modes.py` 3/3 通过：SSE 拆帧、非法 Origin 403、伪造事件 403、孤儿点击 409、观测端宕机不吞业务答复、有界 `pending` 队列；并在 `observer.py` 启用 SQLite WAL＋`busy_timeout=5000`＋DB `RLock` 修复并发突发写锁竞争 | `D:\cc\credit-card-agent-demo-ui\tests\test_gateway_modes.py` |
| U06 | PASS | 0 `.map` 文件；已忽略 `node_modules`/`dist`/`.local-data`/`*.db`/`*.log`/`.env`/`*.tsbuildinfo`；`secret_scan.py` 扫描 55 文件 0 真实密钥（8 处为预期的环境变量名/占位值/字段名：`OBS_INGEST_TOKEN`、`obs_ingest_token`、`user_id_token`、`test-token-not-real`）；`PROVENANCE.md`/`README.md`/`config.ts` 仅文档与注释提及原仓名；`web/package-lock.json` 根字段保留 `ai-mobile-bank-ui` | 本报告 |
| U07 | PARTIAL | `service-app-demo`（`3baacba`）未改动且工作区干净（前序 `vitest` 33 文件 256/256 通过）；本轮未单独拉起原 Spring AI / Jiuwen Java 双栈运行实测（同 `X03`） | `git status` |
| U08 | NOT_RUN | 未获远端 GitCode 建仓与推送授权，仅完成本地仓库提交 | — |

## 2. 本轮问题定位与修复

- **现象**：首次 `U04` 实测 `POST /api/bank/answer-feedback` 返回 HTTP `404`（`card_answers.presented_ack=0`、卡片位置 0 `impressed=0`，`delivery.db` 写入时间间隔达 1.9–2.4 秒）。
- **根因**：`gateway/observer.py` 使用默认 SQLite `journal_mode=DELETE` 且仅对投递线程加锁，浏览器并发上报 `mbank_answer_presented` / 卡片曝光 / 推荐问曝光与后台投递线程发生写锁竞争；另初版 `_insert_business` 缺少 `system_key`/`agent`/`trace_id`（已于前序修复）。
- **修复**：在 [observer.py](file:///D:/cc/credit-card-agent-demo-ui/gateway/observer.py) 为 SQLite 连接启用 `PRAGMA journal_mode=WAL`、`PRAGMA busy_timeout=5000`、`PRAGMA synchronous=NORMAL` 并使用独立 `self._db_lock` 串行化短事务（不跨 HTTP 持锁）。复跑 `U04` 后请求间隔降至 15–30 ms，`answer-feedback` 返回 HTTP `200`，`pendingRemaining=0`。
- **仓库卫生**：将 `*.tsbuildinfo` 加入 `.gitignore` 并从根提交移除 `web/tsconfig.tsbuildinfo`。

## 3. 边界与口径说明

- `QLT-021=2.0`、`BUS-017=0.25`（2 点击 / 8 曝光）包含同一时间窗内前序诊断实跑产生的数据（`task-454` 2 曝光 0 点击、`task-498` 3 曝光 1 点击 1 赞、`U04` 3 曝光 1 点击 1 赞），数值与后端 SQL/Prometheus 完全闭合。
- 远端 ES 与 Embedding/Rec 服务当前不可达，本次实时验证沿用 `D:\cc\run-card-b` 本地桩 `29630`＋真实 SenseNova LLM；远端服务恢复后建议补跑真实外部服务回归。
- `D:\cc\run-card-b`（`29600–29630`）仍保留运行，便于复核。
