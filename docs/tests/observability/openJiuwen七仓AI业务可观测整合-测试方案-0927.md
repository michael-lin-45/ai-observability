# openJiuwen 七仓 AI 业务可观测整合测试方案

| 项 | 值 |
|---|---|
| 版本 | v1.13（2026-09-29 OJ-JAVA 扩 2 条：并发父链与 I-13 装饰边界；专项基数 92→94） |
| 日期 | 2026-09-28 |
| 状态 | **Python 当前 JAR Trace/Replay 纵切片通过；Java develop Workflow Trace list/detail 浏览器切片通过；Java Runtime `.16` concurrency demo 业务请求→Trace + SessionEvent outbox→Replay API/UI 同 session 纵切片通过（HTTP 200、4 spans、outbox SENT）；Java 扩展 367 tests/5 skipped + package BUILD SUCCESS；本地 backend 无排除全量 652/652；指标单位/映射定向 31/31、skew/governance/rejection 定向 16/16；frontend full 672/672、skew UI 定向 17/17；日志 user/session H2 精确过滤合同 3/3 + 合成 OTLP→authenticated query API→现有 `/logs` UI E2E 1/1。producer system attribution/intent unknown、无 graph definition、不代表金融 receipt；system-scope ACL、五页面与 94/133 逐案验收尚未结束；逐案状态以同目录测试报告为准** |
| 被测设计 | `71` 总体 Spec v2.1 + `72` 详设 v1.14 |
| 共享前置 | T0 测试方案/用例 133 条、16 组（P0 82/P1 50/P2 1） |
| 专项用例 | 同目录 `openJiuwen七仓AI业务可观测整合-测试用例-0927.md`，**94 条/15 组（P0 64/P1 30）** |

---

## 1. 测试目标

验证七仓四种接入路线在不重建观测台的前提下：

- 能正确进入总览、指标、回放、链路三视图、日志和洞察证据面；
- 跨系统、跨语言、跨版本不串数、不重计、不猜语义；
- 缺能力时给出准确状态与原因；
- 回放、业务、审计与洞察证据不依赖采样 trace；
- PII、权限、版本漂移和部分失败可控。
- Lifecycle/Terminal 公共模块不绑定 finance/icbc，第二套 source/outcome 实现无需修改 canonical contract；
- 可选 Langfuse/Tempo sink 关闭时零外发、故障时不影响本地权威链、外发前完成脱敏且来源差异可见。

旧 `手机银行助手迁移openJiuwen-观测测试用例-0921.md` 的 99 条仍是历史 Python 迁移资产；本套件成为七仓整合的现行专项验收入口。可复用脚本应迁入新分组，**统计时不得把旧 99 条与新 94 条重复相加**。

---

## 2. 测试层次

| 层 | 范围 | 证据 |
|---|---|---|
| L0 静态 | BOM、schema、profile、manifest、规则单源 | hash、校验日志 |
| L1 单元 | alias/kind/unit/disposition/masking | 测试报告 |
| L2 adapter contract | 四路线原始 fixture → canonical contract | golden files |
| L3 backend integration | ingest → store → query | DB/API 响应 |
| L4 frontend contract | 页面状态、筛选、三视图 | Vitest/组件截图 |
| L5 E2E | Python/Java/Finance/旧系统 | 浏览器、trace/session/receipt |
| L6 故障 | 采样、乱序、队列、schema drift、部分失败 | 台账/告警/恢复证据 |
| L7 Studio 一期后端轨 A 探针 / 二期生产 | 一期仅原版 Studio 后端认证 API→安全只读 fixture→源 DB/评测同 ID，不启动 Studio 前端；二期 DB reader、workflow mode、可变行、PII、DSL→实走路径、查询/UI/ACL | 探针证据独立于 OJ-STUDIO 生产逐案记录，不把 API 成功算原生前端 E2E |

---

## 3. 环境矩阵

| 环境 | 用途 | 必要条件 |
|---|---|---|
| E0 离线 fixture | CI 主轨 | 不依赖模型、确定性 |
| E1 Python high-code | OJ-PY | 遥测显式开启、采样 1.0、G-OTEL-1 通过 |
| E2 Java develop | OJ-JAVA | OTel extension 与 Boot/OTel 版本记录 |
| E3 lifecycle/terminal | OJ-LIFE | finance Rail + icbc SSE/receipt 为首批；另备 callback + MQ/receipt fixture |
| E4a Studio 本地后端探针 | 一期 G-STUDIO-PROBE | 原版后端 + SQLite/Chroma、本地只读 fixture、认证测试账号；无 Studio 前端进程、无 LLM key、无真实交易 |
| E4b Studio 生产同构 DB | OJ-STUDIO 二期 | 只读账号、schema fingerprint、脱敏测试库、workflow 发布 mode 与可变行时序证据 |
| E5 旧手机银行 | 回归 | 与改造前同一基线数据 |
| E6 external sink | OJ-SINK 条件执行 | Collector fan-out fixture；真实 Langfuse/Tempo 环境只作补充证据，Secret 不落盘 |

每份报告写明 repo/ref/commit/version/fetch depth、profile hash、catalog version、masking policy version。

---

## 4. 数据设计

### 4.1 关联数据

- 两个系统使用相同 `session_id`、相同业务用户别名和可控 trace 前缀，验证复合隔离；
- Python/Java 使用等价 agent/llm/tool/team fixture；
- 一次成功、一次失败后重试成功、一次中断、一次超时；
- 图包含顺序、分支、并行、loop；没有图定义的对照组。

### 4.2 治理数据

- 21 个上游 metric 全量清单；
- 2 条已知错误映射、11 条未映射、单位秒/毫秒、usage 双写；
- 4 类 PII × 全入口/6 同义键；
- 普通正文、订单号、时间戳反向样本；
- 未知版本、未知 system code、冲突会话 alias、schema drift。

### 4.3 可靠事实数据

- Session/Turn/Business terminal/Audit/Evaluation；
- trajectory v2 的 sequence/epoch/event_id；
- context commit/compaction 因果链；
- trace sampling=0 的对照，证明回放与业务终态仍完整。

---

## 5. 通过与阻塞规则

- P0 失败：阶段不通过，不得以降级解释放行。
- P1 失败：须有 owner、期限、风险接受；涉及串数/PII/权限时自动升 P0。
- 一期主计划 W0a（补测整改计划别名 W4a）的 **Studio 后端/API-only 无 LLM 轨 A 探针**独立记录认证导入、双分支执行、评测/源表稳定关联及失败证据；不构建或启动 Studio 前端（`vite dev` 也不运行）。这不改变 OJ-STUDIO 六条的二期生产范围；未施工的六条统一记 `未执行-二期范围`，不算通过、不进通过率分母。Studio 草案 JSON 须改用安全只读 fixture（若调 `/api/bank/chat` 则补 `sessionId`/鉴权/SSE 合同），不允许真实转账；mode=0 的 workflow 不计生产指标。探针只可标 `BACKEND_PROBE_PASS/FAIL/BLOCKED`，不得标“原生画布 UI E2E PASS”。
- 未选择 external sink 增强时，OJ-SINK 6 条统一记 `未执行-可选能力未启用`，不算通过、不进一期核心通过率分母；一旦声明支持则全部纳入准出。
- 外部环境不可用记 `BLOCKED_ENV`，保留失败证据，不可改成通过。
- `WAITING_SOURCE` 与 `NOT_IMPLEMENTED` 必须按原因断言，不能互换。
- 测试必须记录 exit code、总数、失败数、报告与原始产物路径。

---

## 6. 覆盖矩阵

| 用例组 | 条数 | 主要覆盖 | 门 |
|---|---:|---|---|
| OJ-BOM | 6 | 四元组、版本、schema | G-BOM |
| OJ-IDENT | 6 | 系统/flavor/会话复合身份 | G-T0/G-QUERY |
| OJ-METRIC | 6 | 21 disposition、单位、去重 | G-PY/G-JAVA |
| OJ-TRACE | 6 | 列表、结构树、瀑布、时钟 | G-QUERY |
| OJ-TOPO | 6 | 图定义、实走路径、降级 | G-QUERY/G-STUDIO |
| OJ-SESSION | 6 | 可靠回放、轨迹、上下文 | G-PY |
| OJ-LOG | 6 | 审计日志、过滤、缺失状态 | G-QUERY |
| OJ-PY | 6 | Python 高码全链 | G-PY |
| OJ-JAVA | 8 | Java develop（含 07 并发父链、08 I-13 装饰边界） | G-JAVA |
| OJ-LIFE | 6 | 公共 lifecycle source / terminal outcome / Profile | G-LIFE |
| Studio 一期前置探针 | 8 个检查点，独立于 OJ 94 条 | 原版后端/API-only/无 LLM 轨 A | G-STUDIO-PROBE；仅探针，不替代 G-STUDIO 或原生前端门 |
| OJ-STUDIO | 6 | DB route A | G-STUDIO（二期） |
| OJ-SEC | 6 | PII/RBAC/秘密/反向 | G-SEC |
| OJ-INSIGHT | 6 | 证据门、fallback、只读 | G-INSIGHT |
| OJ-E2E | 8 | 五页面与旧系统回归；合成 OTLP 三视图与生命周期会话回放 | G-UI |
| OJ-SINK | 6 | Langfuse/Tempo fan-out、脱敏、故障隔离、深链 | G-SINK（条件） |
| **合计** | **94** | P0/P1 以用例清单实测为准（本轮实测 P0 64 / P1 30） | — |

---

## 7. 执行顺序

1. OJ-BOM → OJ-IDENT → OJ-SEC；
2. OJ-METRIC/TRACE/TOPO/SESSION/LOG；
3. OJ-PY → OJ-JAVA → OJ-LIFE；
4. 选择 external sink 时执行 OJ-SINK；
5. OJ-INSIGHT → OJ-E2E；
6. 一期执行 G-STUDIO-PROBE 八个检查点（测试用例第十一节），即使全部通过也不签 OJ-STUDIO/原生前端；二期单独执行 OJ-STUDIO，并重跑 TOPO/SEC/E2E 相关项。最终若宣称“所有 Jiuwen 原生前端 E2E 完成”，必须另补 Studio 前端真实操作，不能用本次后端选择豁免该结论门。

共享 T0 P0 未全绿时，只允许跑 fixture 级 RED，不得给专项集成结论。

---

## 8. 报告模板要求

- 基线与四元组；
- 计划/实际执行条数，按 P0/P1 和组统计；
- 未执行/阻塞逐 ID；
- G-BOM/G-T0/G-QUERY/G-PY/G-JAVA/G-LIFE/G-UI/G-STUDIO/G-INSIGHT/G-SINK 判定；
- 关键证据：manifest、API、DB 对账、浏览器截图、receipt、采样对照；
- 缺陷与返工记录；
- DEMO/生产边界；
- 结论不得把未执行项写成通过。
