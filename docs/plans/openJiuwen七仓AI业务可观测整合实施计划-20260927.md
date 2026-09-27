# openJiuwen 七仓 AI 业务可观测整合实施计划

| 项 | 值 |
|---|---|
| 版本 | v1.3 |
| 日期 | 2026-09-27 |
| 状态 | **2026-09-27 已授权施工；Python 扩展包/provider loader、profile/SPI/本地核心 E2E 首批切片已验证；真实业务流与全量验收继续进行** |
| 总体 Spec | `docs/specs/observability/design/71-openJiuwen七仓AI业务可观测整合-总体设计-0927.md` |
| 详细设计 | `docs/specs/observability/design/72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md` |
| 测试 | `docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试方案-0927.md` + 同名测试用例 |

> 本计划把现有双框架计划中 OpenJiuwen 的工作收敛为一条可施工主线。LangChain/LangGraph 仍按 `57/58` 在下一期执行；本期只落实对它们有价值的共享预留，不提前建设其 adapter。

---

## 1. 交付策略

- **先证据、再底座、后 adapter、最后页面验收**。
- 平台前中后台尽量不动：采集/埋点/profile 承担主要适配；本地只做六项 P0 正确性修正。
- 每个阶段采用 RED → GREEN；上阶段硬门未过，不进入下一阶段。
- Studio 路线 A 排二期；一期只能显示 `NOT_IMPLEMENTED`，不得借空值或 0 假装完成。
- 上游 PR 与本地交付解耦：本地兼容先完成，上游标准化并行推进但不阻塞一期。
- Rail/SSE 不作为应用专用公共方案：公共施工单元是 Lifecycle Source、Terminal Outcome、Outcome Profile，finance/icbc 只是首批验收 Profile。
- Langfuse/Tempo 只按可选 Trace Sink 施工：先镜像、健康、脱敏和深链；本地保持权威，联邦查询不进入本计划。

---

## 2. 工作分解

### W0 · 基线与证据冻结（3–5 pd）

| 任务 | 产物 | 验收 |
|---|---|---|
| W0-1 七仓四元组刷新 | Compatibility BOM | repo/ref/commit/version/depth 齐全 |
| W0-2 schema/属性/指标快照 | source manifests | 可复跑生成，hash 入证据 |
| W0-3 21 指标 disposition | metric manifest | 21/21 唯一归类；错误映射 0 |
| W0-4 兼容矩阵 | flavor × version × profile | 未支持组合可读失败 |

硬门 `G-BOM`：四元组、schema hash、21/21 disposition 全齐；浅克隆边界显式记录。

### W1 · 共享 T0 收口（41–58 pd，一期）

沿用 `55/56` 当前一期口径，**不包含**已排二期的 Studio 路线 A 6–9 pd：

- 多系统隔离与 `system_key` 五档判定；
- semantic mapping/profile 与准入台账；
- PII 档④、6 个工具同义键、62 键归档；
- 容量/单点失败/时钟异常；
- G-OTEL-1、P12/P13 接口预留。

硬门 `G-T0`：T0 专项 P0 全绿，G1/G2/G-OTEL-1 通过；未做项逐条标阻塞。

### W2 · 共享查询正确性（8–12 pd，一期）

| 任务 | 范围 |
|---|---|
| W2-1 semantic span kind | trace 列表、结构树、瀑布统一归一 |
| W2-2 复合会话身份 | materializer、repository、API、deep link |
| W2-3 日志过滤 | system/user/session/trace predicate |
| W2-4 topology 查询 | `GraphTopologyPort/Store` 接入 trace detail |
| W2-5 API 系统隔离 | trace/session/log 与 metric 行为一致 |
| W2-6 掩码配置单源 | 多 Collector 配置与 Java/Studio 策略同源 |

硬门 `G-QUERY`：构造跨系统同 session/trace/log 样本，零串数；OpenJiuwen agent/tool span 可从列表进入三视图。

### W3 · Python 高码 OJ-PY（18–26 pd，一期）

- `bank_obs` 扩展包与 provider/rail 接入；
- Python flavor profile；
- Session/业务结果可靠事件；
- trajectory/context 可靠事实出口；
- audit logs 关联；
- 对方 e2e 21 指标清单与我方 disposition 双端对账。

硬门 `G-PY`：一次真实/确定性业务流在五页面可关联；回放与终态不受 trace sampling 影响。

### W4 · Java develop OJ-JAVA（12–18 pd，一期）

- OTel extension + Spring 装配；
- Java profile、会话/轮次/usage alias；
- usage 去重、内容策略、运维指标分域；
- Python/Java canonical contract 对账。

硬门 `G-JAVA`：同语义 fixture 的 Python/Java 查询结果等价；无 usage 双计。

### W5 · 公共 Lifecycle/Terminal 能力 OJ-LIFE（14–22 pd，一期）

- 框架无关 `LifecycleSourceAdapter`、`TerminalOutcomeAdapter`、`OutcomeProfile` 与 `ContextCarrierPort`；
- finance `AgentRail` 与 icbc SSE/receipt 作为首批 source/outcome Profile；
- trace context 传播与业务 receipt 对账；
- runtime-java 入站字段治理沉淀为通用 terminal adapter 安全合同；
- 第二组 callback + MQ/receipt fixture，证明公共模块不依赖 finance/icbc 类型；
- 凭据/IP 配置卫生门。

硬门 `G-LIFE`：公共模块零 finance/icbc DTO 依赖；最终 receipt/terminal、lifecycle、会话事实三方一致；失败与重试可解释；第二组 fixture 无需修改 canonical contract。

### W5B · 可选 Langfuse/Tempo Trace Sink（6–10 pd，可选一期增强）

- Collector fan-out：本地权威 exporter + Tempo + Langfuse OTLP/HTTP；
- `ExternalTraceSinkRegistry`、版本化 `TraceSinkProjection`、Secret 引用；
- 独立 queue/retry/circuit breaker、投递台账、backlog/drop/last-success；
- fan-out 前 PII 治理与租户/system allowlist；
- Provider 状态、采样/保留提示与外部深链；
- 不建设联邦查询，不把 Tempo metrics-generator/Langfuse score 自动并入 governed metrics。

硬门 `G-SINK`：关闭时零外部调用；外部故障时本地摄入/查询完整；外发无明文 PII/secret；属性版本漂移能停单 sink 并留台账。未选择本增强时逐项记 `未执行-可选能力未启用`，不计入一期核心通过率。

### W6 · 前端复用验收（5–8 pd，一期）

不新建页面，只补：

- capability status/reason/evidence；
- 系统过滤与复合 deep link；
- 结构树未知类型、瀑布排除原因、路径图真值/降级；
- 指标/低码缺失状态；
- AI 洞察 evidence readiness。
- external sink Provider/健康/深链（仅 W5B 启用时显示；关闭时不占据主流程）。

硬门 `G-UI`：既有五页面真实浏览器 E2E；旧手机银行流程回归不退化。

### W7 · Studio 路线 A（6–9 pd + 测试，二期）

- schema fingerprint 与游标读取；
- summary/detail 原子投影；
- `mode==1`、status 分类；
- 第二 ingest 通道独立 PII 测试；
- component/source/loop 拓扑投影。

硬门 `G-STUDIO`：TC-MODE、TC-LCSEC 与本专项 OJ-STUDIO/OJ-TOPO 全绿。未开工前不计一期完成率。

### W8 · AI 洞察 OpenJiuwen 证据面（10–16 pd，可与 W5 后半并行）

- governed metric snapshot；
- trajectory/context/audit/business evidence ports；
- quality flags 与 evidence gate；
- 规则先行 + LLM 白名单解释 + rule-only fallback；
- audit hash 与只读边界。

硬门 `G-INSIGHT`：缺证据不下业务结论；模型不可用仍返回规则结果；0 次业务写操作。

---

## 3. 依赖与关键路径

```text
W0 → W1 → W2 → W3 ─┬→ W4 → W5 → W6
                    ├────────→ W5B（可选）→ W6
                    └────────→ W8
W1 + W2 ─────────────────────→ W7 (Phase 2)
```

- W0/W1 是所有路线前置。
- W3 与 W4 的 fixture/契约可并行准备，但集成须等 W2。
- W5 依赖 W4 的 Java contract，不依赖 Studio。
- W5B 依赖 W1 的统一脱敏/身份合同和 W2 的 canonical trace，不依赖 W5 的金融 Profile。
- W8 至少需要 W3 的可靠事实与合法 metric disposition。

---

## 4. 里程碑与估算

| 里程碑 | 包含 | 估算 |
|---|---|---|
| M0 可施工基线 | W0 | 3–5 pd |
| M1 共享底座可接入 | W1+W2 | 49–70 pd |
| M2 Python 高码可演示 | W3 | 18–26 pd |
| M3 Java + 公共生命周期/终态能力完成 | W4+W5 | 26–40 pd |
| M4 一期产品验收 | W6 + 一期全量回归 | 5–8 pd + 测试执行 |
| M4B 第三方 Trace 镜像（可选） | W5B + OJ-SINK | 6–10 pd + 条件测试执行 |
| M5 低码二期 | W7 | 6–9 pd + 测试执行 |
| M6 洞察增强 | W8 | 10–16 pd |

一期核心工程估算（不含独立测试执行与环境等待）：**101–149 pd**；选择 W5B 后增加 **6–10 pd**，即 **107–159 pd**。其中 W1 是共享 T0，不能再次计入其他框架预算。估算为设计级区间，W0 BOM 刷新和 RED 用例落地后再形成承诺值。

---

## 5. 本地与上游工作流

### 5.1 本地必须完成

- canonical lifecycle/terminal SPI、adapter/profile/reliable fact client；
- 六项 P0 查询/隔离修正；
- 目录 disposition、拒收台账、PII、状态模型；
- 五页面复用与 E2E；
- AI 洞察 evidence contract。
- 选择 W5B 时的 external sink registry/projection/ledger/deep-link 与故障隔离。

### 5.2 建议上游共建

- Python/Java 统一 semconv、会话/turn/usage alias 双写与版本声明；
- Studio 稳定 trace export API/CDC 与 logs；
- exporter health/drop counters、文档化 signal matrix；
- Rail/callback 等生命周期 source adapter 与稳定 schema/version；业务 Outcome Profile 仍由业务应用维护；
- 无秘密配置样例、默认安全部署。

上游贡献必须带独立用例和兼容期；本地不得删除旧 alias 直到支持窗口结束。

---

## 6. 测试与证据计划

| 层 | 套件 | 要求 |
|---|---|---|
| 共享治理 | T0 133 条/16 组 | 当期 P0 全绿 |
| OpenJiuwen 七仓 | 新专项 92 条/15 组 | 一期排除 Studio；未选择 W5B 时排除 OJ-SINK，均逐条记未执行 |
| 旧系统回归 | 既有 backend/frontend/E2E | 无退化 |
| 真实环境 | G-OTEL、Python、Java、Finance | 记录配置、commit、trace/session、截图与报告 |

每阶段报告写入 `docs/tests/observability/`；原始输出进 `tmp/test/`，精选证据再提升入库。无输出不能判通过，必须记录 exit code、测试总数和产物路径。

---

## 7. 发布与回滚

1. 所有 schema/profile 先影子校验；
2. adapter 按 system/flavor feature flag 灰度；
3. query 修正以兼容响应字段上线；
4. 发现串数、PII、语义错配立即关闭对应 flavor ingest，不关闭整个平台；
5. 回滚后保留 rejection/quarantine 与原始证据；
6. 不删除历史表、不重算旧指标，除非另有经批准的数据修复方案。

---

## 8. 开工前批准清单

- [x] `71/72` 与本计划通过主人评审；
- [x] 明确收到“按照方案，启动开发、测试和E2E验证”；
- [x] 当前脏工作树的归属与施工基线已复核；保留所有不相关在途改动；
- [ ] W0 BOM 刷新完成；
- [ ] T0 在途实现/测试状态核定（后端最新全量 Maven 579/579 通过；共享 133 条专项用例战役未结束）；
- [ ] RBAC/G-SEC 对系统切换与 API 影响已闭环；
- [x] 一期按 `71/72` 包含 W8 AI 洞察 evidence contract；
- [ ] 是否选择 W5B Langfuse/Tempo 可选 Trace Sink，以及部署形态/Secret/数据出域边界；

---

## 9. 问题处理及跟踪记录

| ID | 事项 | 处理 | 状态 |
|---|---|---|---|
| OJP-1 | 旧双框架计划估算与七仓范围不完全一致 | 本计划成为 OpenJiuwen 主计划；旧计划保留跨框架顺序参考 | 已处理 |
| OJP-2 | Studio 技术可行但期次已排后 | W7 明确二期；一期状态不得假亮 | 已处理 |
| OJP-3 | AI 洞察仍在开发 | 只增加 evidence contract，不绕过当前 governed read 架构 | 已处理 |
| OJP-4 | 生产代码存在在途修改 | 当前只交文档；施工前重新盘点与分块 | 开工门 |
| OJP-5 | Rail+SSE 原写法绑定 finance/icbc | 提升为 Lifecycle Source + Terminal Outcome + Outcome Profile；两应用仅作首批验证 | 已处理 |
| OJP-6 | Langfuse/Tempo 并行支持的范围不清 | 定为可选 W5B：镜像/健康/深链；本地权威、联邦查询不入本计划 | 已处理 |
