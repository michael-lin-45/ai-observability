# openJiuwen 七仓 AI 业务可观测整合测试方案

> 1004最新覆盖：后端899/899、173 XML，前端97文件816/816及build exit0；平台19/19含反馈安全与非空三视图/日志；原生Swarm原始前端构建/真实Gateway/AgentServer/本机模型回合2/2。完整矩阵、原生业务导出及生产门仍开放，94/135/SP8不增号、不整案签收。详见72 N.12及`jiuwen-feedback-trace-native-validation-20261004.md`。889/804/15及下方803等保留为历史轮次。

> 1004 OJD-60/61同ID子检查：方法见`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`。真实HTTP/DB验证反馈写范围、endTime不变及兼容回答表拒绝跨域；UI三元组/失败/禁用/晚到，非空Trace归属与三视图/无定义、精确日志均已执行。原生本机模型回合不代签receipt/Outbox/Collector；生产回答身份与跨系统回答表另验。

> 1004本轮最新：组件全量803/803及build通过，后端889/889、172 XML；重建旧物理schema＋真实应用启动＋二次幂等＋隔离恢复用例1/1已纳入（非客户旧库/非MySQL）。浏览器第9轮14通过1失败，撤权时序第10轮复跑中；运行脚本安全前置4/4。浏览器按逐轮独立库/端口/管理端口跑，SPA选择保留与整页重载默认策略分开，撤销选择用focus对账；幂等fixture允许duplicate ACK。scope拒呈现附客户端校验编号，不冒充服务端request_id；日志未知归属不猜。正式94/135/SP8不新增ID，不以组件通过代签E2E。

> 1004接续补测（72 N.11/R-54，不增正式ID）：Task4补NULL/空白旧行、首照/hash持久化、FAILED重入、跨系统query gate（未完成/灰度false/约束坏/隔离非空均403），单系统及对象详情/机器入口不误伤；H2旧库迁移与隔离恢复实跑，MySQL另门。Task5测试加载、focus/403撤权、范围元数据与晚到响应作为原附录子检查，模块全量和浏览器分证据，不以已执行763条代签未加载套件。

| 项 | 值 |
|---|---|
| 版本 | v1.17（2026-10-03，新增 §12 上游变更子检查（1003 影响评审承接；不新增正式ID）。v1.16 = L-8～10落地验收；不新增正式ID） |
| 历史版本说明 | v1.14（2026-09-30 按 `00` **R-42** 返工 Studio 一期后端轨 A 探针口径：源表按轨别分列（工作流轨读 `workflow_execution` 加 `workflow_execution_details`，**不读 `trace_detail`**）、轨 A `mode` 恒 0 被 I-7 全量拒收、工作流轨会话回放为 `WAITING_SOURCE`、sqlite schema fingerprint 表集合按轨别采集；**未增删用例 ID 与检查点**，专项基数仍 94 条、探针仍 8 个检查点） |
| 日期 | 2026-10-03 |
| 状态 | 按72 v1.20补测并保留1003上游影响评审。Task1后端已签收，最后805全绿及独立复审Approved；UI/其余包、上游子检查与原生业务E2E本包未执行。OJ-IDENT-01、TC-QRY-09完整签收仍未恢复，94/135/SP8未整体验收。 |
| 历史状态快照 | **Python 当前 JAR Trace/Replay 纵切片通过；Java develop Workflow Trace list/detail 浏览器切片通过；Java Runtime `.16` concurrency demo 业务请求→Trace + SessionEvent outbox→Replay API/UI 同 session 纵切片通过（HTTP 200、4 spans、outbox SENT）；Java 扩展 367 tests/5 skipped + package BUILD SUCCESS；本地 backend 无排除全量 652/652；指标单位/映射定向 31/31、skew/governance/rejection 定向 16/16；frontend full 672/672、skew UI 定向 17/17；日志 user/session H2 精确过滤合同 3/3 + 合成 OTLP→authenticated query API→现有 `/logs` UI E2E 1/1。producer system attribution/intent unknown、无 graph definition、不代表金融 receipt；system-scope ACL、五页面与 94/133 逐案验收尚未结束；逐案状态以同目录测试报告为准** |
| 被测设计 | `71` 总体 Spec v2.4 + `72` 详设 v1.20；B1以N.5–N.10为准，1003 裁决以 `00` R-51～R-53 / `71 §13` OJ-DD-16 为准 |
| 共享前置 | T0 测试方案/用例 **135** 条、16 组（P0 84/P1 50/P2 1）；133/P0 82为新增QRY-09/10前历史值 |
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
| L7 Studio 一期后端轨 A 探针 / 二期生产 | 一期仅原版 Studio 后端认证 API→安全只读 fixture→源 DB/评测同 ID，不启动 Studio 前端；二期 DB reader、workflow mode、可变行、PII、DSL→实走路径、查询/UI/ACL。**★0930（`00` R-42）**：「源 DB」要按轨写明——一期轨 A 跑的是 workflow，源表是 `workflow_execution` 加 `workflow_execution_details`，**不是 `trace_detail`**（`workflow_runner.py:335` 的 `save_trace_detail(...)` 是注释状态、异常路径 `:367`、`:374`、`:380` 与 `component_runner.py:188`、`:194` 传空列表 ⇒ 工作流执行不写 `trace_detail`）；「workflow mode」当前恒 0，二期要出生产口径须先有上游 `mode=1` 写入或改判据 | 探针证据独立于 OJ-STUDIO 生产逐案记录，不把 API 成功算原生前端 E2E；工作流轨会话回放为 `WAITING_SOURCE` 属**预期结果**，不判探针失败 |

---

## 3. 环境矩阵

| 环境 | 用途 | 必要条件 |
|---|---|---|
| E0 离线 fixture | CI 主轨 | 不依赖模型、确定性 |
| E1 Python high-code | OJ-PY | 遥测显式开启、采样 1.0、G-OTEL-1 通过 |
| E2 Java develop | OJ-JAVA | OTel extension 与 Boot/OTel 版本记录 |
| E3 lifecycle/terminal | OJ-LIFE | finance Rail + icbc SSE/receipt 为首批；另备 callback + MQ/receipt fixture |
| E4a Studio 本地后端探针 | 一期 G-STUDIO-PROBE | 原版后端 + SQLite/Chroma、本地只读 fixture、认证测试账号；无 Studio 前端进程、无 LLM key、无真实交易。**★0930（`00` R-42）**：轨 A 的源 DB 侧证据按 `workflow_execution`（`status`、`mode`、`duration`、`inputs`、`outputs`）加 `workflow_execution_details`（`parent_invoke_id`、`child_invokes_id`、`component_id`、`component_type`、`inputs`、`outputs`、`error`）取；`trace_detail` 对工作流轨零命中**不构成「上游没有节点级 span」的证据**（是我方读错表，不是缺事实） |
| E4b Studio 生产同构 DB | OJ-STUDIO 二期 | 只读账号、schema fingerprint、脱敏测试库、workflow 发布 mode 与可变行时序证据。**★0930（`00` R-42）**：fingerprint 的表集合**按轨别分别采集**——工作流轨 = `workflow_execution` 加 `workflow_execution_details`（sqlite 迁移集内已建），Agent 轨 = `trace_summary` 加 `trace_detail`（`trace_summary` 在 sqlite 迁移集内零命中、只能实测采集），不得拿 mysql 基准套 sqlite；「workflow 发布 mode」当前**无写入方**（列默认 0、执行目录内无赋值、summary 搬运处写 `mode=wf_exec.mode or 0`），上游补齐 `mode=1` 写入或改判据之前，该组不得签收工作流的生产口径正例，也不得用 Agent 正例代签 |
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
- 一期主计划 W0a（补测整改计划别名 W4a）的 **Studio 后端/API-only 无 LLM 轨 A 探针**独立记录认证导入、双分支执行、评测/源表稳定关联及失败证据；不构建或启动 Studio 前端（`vite dev` 也不运行）。这不改变 OJ-STUDIO 六条的二期生产范围；未施工的六条统一记 `未执行-二期范围`，不算通过、不进通过率分母。Studio 草案 JSON 须改用安全只读 fixture（若调 `/api/bank/chat` 则补 `sessionId`/鉴权/SSE 合同），不允许真实转账；mode=0 的 workflow 不计生产指标。**★0930（`00` R-42）**：轨 A 工作流样本 `mode` 恒 0 是**结构性事实**（`workflow_execution.mode` 列默认 0、`core/executor/workflow/` 内无一处给执行模式赋值、summary 搬运处 `trace_summary_repository.py:868` 写 `mode=wf_exec.mode or 0`），I-7 的 `mode==1` 闸门对该轨等于**全量拒收** ⇒ 探针全绿只代表「通道可得」、不代表「生产可度量」；工作流轨亦无会话键（`workflow_execution` 无 `conversation_id` 列、`trace_summary.inputs` 系 `wf_exec.inputs` 原样搬运，`:871`），**会话回放为 `WAITING_SOURCE` 属预期结果**，禁止改用 `trace_id` 或 `business_id` 猜（I-4、R-27）。探针只可标 `BACKEND_PROBE_PASS/FAIL/BLOCKED`，不得标“原生画布 UI E2E PASS”，也不得标成「生产可度量」或「会话回放已打通」；**不得因 `trace_detail` 查不到工作流节点就改判「结构树/瀑布/动态路径图技术上不可得」**——工作流轨载体是 `workflow_execution` 加 `workflow_execution_details`（见 §2 的 L7 行与测试用例第十一节的分轨读法）。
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
| Studio 一期前置探针 | 8 个检查点，独立于 OJ 94 条 | 原版后端/API-only/无 LLM 轨 A | G-STUDIO-PROBE；仅探针，不替代 G-STUDIO 或原生前端门。**★0930（`00` R-42）**：`SP-D`~`SP-G` 判据按轨取表——工作流轨看 `workflow_execution` 加 `workflow_execution_details` 的 `parent_invoke_id`、`child_invokes_id`、`component_type`（Agent 轨才看 `trace_detail`），轨 A 样本 `mode` 恒 0 不进生产口径、会话回放 `WAITING_SOURCE`，sqlite 的 schema fingerprint 表集合按轨别分别采集 |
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
6. 一期执行 G-STUDIO-PROBE 八个检查点（测试用例第十一节），即使全部通过也不签 OJ-STUDIO/原生前端（**★0930 `00` R-42**：判据按轨取表——工作流轨看 `workflow_execution` 加 `workflow_execution_details`、不看 `trace_detail`；全绿亦不等于「生产可度量」，轨 A `mode` 恒 0 被 I-7 拒收、会话回放为 `WAITING_SOURCE`）；二期单独执行 OJ-STUDIO，并重跑 TOPO/SEC/E2E 相关项。最终若宣称“所有 Jiuwen 原生前端 E2E 完成”，必须另补 Studio 前端真实操作，不能用本次后端选择豁免该结论门。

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

## 9. B1返工补测战役（2026-10-03；尚未执行）

实施排序遵循72 N.9与主计划0：Ra安全→Rb身份/旧库→Rc平台UI→B2原生业务。本节不是新增套件，附录检查点必须附在原OJ/T0用例的证据包里；正式94/135/SP8基数不变。任何必要子场景未通过不得整案PASS；历史正例保留且标适用范围。

环境至少含：绝对路径隔离新库、真实旧schema/unknown投影升级副本、A/B两系统与同系统P/Q双producer、同名sid/turn但差异user/IO/trace/token、单授/双授/零授账号。使用token数为10和999等差异夹具，不用相同值掩盖串扰；所有列表必须非空后才能做逐行归属断言。记录来源配置hash、目录、授权集合、DB事实/投影行号，凭据脱敏。

Ra：播种截止、新账号/撤权重启、Trace辅助IO、洞察overview/tab/refresh/cache/audit、REL-018fallback及history/trend、零scope403与拒绝审计。Rb：辅助stats/cache/Bridge写、可信来源冲突拒收、迁移unknown重建/追加/幂等/合法撞号重启、outbox重试身份、入站canonical一致、旧深链302与JSON兼容200、授权候选409和同形404。每项先建立失败测试，再修复与定向回归；同模块Maven不得并发争用同一build目录。

Rc：**我方平台前端**启动，viewerPage独立context显式截图/DOM/me/API证据，校准逐项菜单权限，不先断言管理组消失。共享scope覆盖总览/指标/会话/Trace三视图/日志/洞察；系统/账号切换、授权撤销、旧响应晚到、导航刷新与后退都验证。不启动Studio前端；其一期仅SP后端轨A。组件测试29条绿不能代替此浏览器战役。

证据分级：组件/仓储→真实HTTP+合成源报文→原版应用真实运行时→原生业务receipt/生产环境。`b1_multi_tenant_verification.py`属于第二级，不能写“原始Jiuwen应用E2E已通过”。客户Collector三信号、Finance真实交易receipt、生产StudioDB/query/UI和生产身份归属仍是独立门禁。最终运行手册须给原版服务启动、环境准备、用户步骤、用例ID、成功/失败oracle与证据位置。

本批回收OJ-IDENT-01整案PASS为BLOCKED、TC-QRY-09为NOT_RUN；05/06设计已定，仍待实现/复验。OJ-LOG-01/QRY-10已有协议切片暂保留，不能推出完整G-QUERY；任何反例应重开。账本汇总必须从明细重算，不留全空骨架统计。源码修改后的最终审核/重构另按用户安排实施。

## 10. L-8～10本期落地验证门（72 N.10；待执行）

不是再登记三项遗留：按主计划§0A任务实现并跑以下门。用例附录的B1-L8/L9/L10只是已有正式ID的子检查，不增基数；组件/HTTP/浏览器证据分别记录，不相互代签。

| 门 | 测试层与重点 | 关闭所需证据 |
|---|---|---|
| G-L8 系统范围消费 | me投影与批量指标scope后端合同；API includeMeta/normalizer单测；Context代际/取消/撤权单测；各页非空真实浏览器 | 授权全集、选单域、零授三态；全部业务请求正确收窄，meta未丢；大屏/指标/会话/Trace三视图/日志/洞察均可辨归属。账号/系统切换、撤权、旧请求晚到、登录后深链均不闪旧数据、不跨域；范围不一致拒呈现 |
| G-L9 Bridge单一投影 | 旧POST诊断权限/CSRF真实HTTP、来源绑定服务测试、可靠ingest并发与重启、事实/投影DB对账 | 旧flat map拒绝且零写；canonical兼容请求与machine events共用事实/投影，无裸upsert；A/B/P/Q同id不串，重试/重复不增turn/token，序列冲突409。人类和机器入口权限不可互换，拒绝审计可归因 |
| G-L10 菜单/路由/API | 干净库固定角色oracle、独立viewerPage主体、明确逐项菜单断言、直达URL/刷新、API读写/CSRF/审计与账号切换 | 已授权展示配置保留，不要求组整体消失；所有禁止项不可见/不可达，禁止API真实403且DB零变更。仅脚本错误则修脚本并复跑；产品缺陷必须同批修复后复跑，不能只判“观感”就关闭 |

证据矩阵：每个浏览器scenario绑定actor、me权限与system集合、fixture身份、选中范围、实际URL、请求参数、applied_systems、DB前后值、DOM/截图；截图必须取该actor的page。负例至少包括零授权、部分授权、越权参数、未知对象与他域对象同形404、重复事件、同序列不同事件、受限诊断写、机器token访问人类POST、撤权与退出后的晚到响应。洞察scoped接口/缓存由Ra先收口，否则L8洞察集成不通过。

L10以“功能权限”和“数据scope”两组独立负例验证：单授VIEWER仍应拒管理API，零scope的查询拒绝不能证明角色路由正确；禁止项oracle固定列举，不调用产品filter函数计算期望。AUTH-E2E-003/004/010各检查独立留证，避免serial首红让其他负例未执行。新库、已有库角色定义一致且不重定义角色。

执行命令、文件与依赖见主计划§0A；运行时UI凭据、machine token仅环境变量，日志脱敏。本批不创建生产实现或执行这些业务用例，G-L8/9/10均**未关闭**；正式账本不因方案完善变PASS。完整验收还受Ra/Rb/G-QUERY/G-T0及真实上游业务门约束。

## 11. 第一包接续执行记录（1003；覆盖旧“仅方案未开工”的执行状态）

仅Task1：B1-R01/R02/R04/R11及B1-L8-01/02的后端子场景，不包含L8客户端/Context/UI，亦不代签整案。补充断言为producer与登记资源冲突不借会话事实、Satisfaction复合turn读取、保留可靠辅助指标、部分token缺证据不填0、目录WAITING旧fact短路与STALE/source_states保留、scope受控失败审计。真实HTTP用随机端口Tomcat及隔离H2，最终无排除full及独立审核后才签本包。

fc5869f无排除789全绿后独立审核发现四Important，当前返修中。补真实SQL A鲜/B旧及B无points/全集WAITING的逐系统状态、Satisfaction空日/未评价日null、Trace缺注册resource不借事实与授权快照后新增B不泄露的RED。末轮命令/退出码/XML/HTTP及scoped复核统一见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第一包收口验证报告-1003.md`。正式94/135/SP8基数不变，完整G-L8/G-L9/G-L10与原生业务生产门仍开放。

Round1定向34、full798/0/0/0、157XML、真实HTTP24/3/9均已核；限定复审F2/F3/F4已修，F1仍有governed percent全非法/部分非法和空结果归一化丢状态。Round2同ID补三个主查询/真实SQL守卫，系统身份完整且非法数据不标FRESH；不得以798代签修正后代码，最后full/HTTP及限定复审后才关闭本包。

空结果归一化另测已有map中FRESH→NO_DATA、其他WAITING_*与STALE/NO_DATA保留及现有strongest总状态，无map旧合同不变。有效RED7/7失败零错误，后续必须分别取得GREEN/full/真实HTTP及复审，不能以测试设置错误作RED。

以上返修阶段文字保留历史，当前Task1已签收：最后7eeb703，定向35、full805/0/0/0、exit0，158XML，真实HTTP24/3/12；四Important全部独立ADDRESSED，Spec Compliance/Code Quality Approved，无新增重要回归。其他Task与G-L8/G-L9/G-L10完整UI/生产验收仍未跑；仅B1-R01/R02/R04/R11及L8-01/02后端子场景收口，不增加正式ID或改变整案账本。

同批入口清点发现Alert配置响应混合求值运行态，增加四路径detached投影及原实体/DB不变断言。修补前full安全取消，保留TERMINATED证据，不把wrapper退出0或部分XML当完整通过；修正后才跑最终无排除full。纯配置、业务数据及混合响应分别分类，不能仅凭名称判断。

## 12. 上游变更子检查（1003 影响评审承接；不新增正式 ID）

评审《jiuwen七仓变更影响分析 1003.md》的四条口径变动已全部采信并同批落文（`00` R-37/R-42 补注 + R-51～R-53、`71 v2.4` OJ-DD-16、`72 v1.20` OJD-52～55）。本节子检查**附在原 OJ/SP 用例证据包里**，不新增 94/135/SP8 正式 ID、不独立计 PASS；正式用例的既有判据不因本节改写。可执行断言明细见测试用例《附录：上游变更子检查（1003）》。

| 子检查 | 绑定 | 断言 | 层 |
|---|---|---|---|
| OJ-JAVA-07 上游引用刷新 | OJ-JAVA-07 | 判据引用钉 930@308d7bbf 实测（`OtelRail.java` 实例字段 rootSpan，OJD-52 显式挂账）；并发 ≥2 sibling、root 父子链互不交叉，禁止串行冒充 | L5 |
| OJ-PY 方案 B 直发探针 | OJ-PY-01、OJ-PY-04 | 上游官方 `otlp_codec.py` JSON 直发 `/v1/traces` 可达即记探针证据；认证/部分失败/重试/三信号一致性未端到端证实前不切默认（方案 A 仍为默认） | L2/L3 |
| OJ-BOM DRIFTED | OJ-BOM-01、OJ-BOM-05 | BOM 生成器修复后输出远端 tip 与 `DRIFTED` 标记；SDK 判版双处（pyproject=0.1.16 + 远端 tag=v0.1.19）；Java 版本披露与 `.16/930` 基线一致 | L0 |
| SP 探针基线 | SP-A～SP-H | 一期探针仍钉 `agent-studio@develop@ba3826e`；BOM 增记 `studio-2.0-1030@c78f5e7b` 状态行（零 `trace_summary`、原生 OTel；只跟踪不施工，触发重估条件见 OJD-53）；R-42 分轨读法判据仅适用 0.1.x 低码线 | L7 |

以上为1003历史待执行状态；BOM工具已具备远端tip/DRIFTED，七仓再取证未签；其余判定不因工具实现升级PASS。Java交付基线不变（OJ-DD-14）。

## 1004原生对账补测（OJ-PY/OJ-LIFE/OJ-E2E子证据，不增正式ID）

按72 N.13与执行合同从原UI真实发送无工具/无交易请求；机器凭据只环境，独立H2/Swarm工作区。真实Rail注册、source SQLite读取、平台事实表15字段、trusted system、session/turn、同trace/API、原Replay/树瀑布/无图/日志页面逐层核对。丢ACK代理必须先真实向平台交付再回503，重试同event获得duplicate且不双投影；不得fake成功ACK。首轮预热注册遗漏新Agent记OJD-62，先上游行为RED再修复复跑；不关预热规避反例。现有局部899/816/19不是本批新全量结果。完整账本仍94/135/SP8，逐案补映射。
