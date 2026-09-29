# openJiuwen 与 LangChain 可观测补测/整改计划（待授权实施）

> 输入：2026-09-29 差距审核、`design/00`、`71/72`、`55/56`、`57/58`、2026-09-28 专项测试报告。本文件是可执行排期/门禁，**本轮不修改生产代码、不跑补测、不签收、不提交**。正式实施须先完成设计与测试用例同步；口径变更同批更新 `00 §§1/2/3/6`。原有页面及结构树、瀑布、动态路径优先复用；新增逻辑尽量落源端 adapter/producer，服务端只补身份/授权/正确性等不可省的共享边界。

## 0. 启动条件与统一证据账本

1. 冻结主仓 `dev-jiuwen` 与七仓各自 `repo/ref/full SHA/version/schema fingerprint`，记录浅克隆证据不足；保留现有未提交改动并逐文件归属，不夹带其它任务。Java 三仓仅本地提交的用户约束继续有效。
2. 先裁决空 `systemKey` 语义、Finance receipt 权威源、Studio workflow 发布 `mode`/可变行与只读 DB、客户 Collector 权限、LangChain LC-Q1～Q4；无法提供的外部前提记录 BLOCKED/WAITING，不用 mock 改写通过结论。安全凭据先轮换再启动 Finance 原应用。Java 当前锁 `0.1.3/.16/930`，`.17` 独立做 artifact provenance + API 兼容迁移，不与当前验收混装。
3. 创建可重复的用例账本（入库于 `docs/tests/observability/`）：一 ID 一行，至少含范围/优先级、代码版本、环境、输入 fixture 或真实业务 ID、命令与 exit code、原始结果/截图路径、预期逐项断言、PASS/FAIL/BLOCKED/NOT_RUN/SKIP、缺陷号、复测时间。一次性原始产物放 `tmp/test/`，报告点名的精选证据提升至 `docs/tests/.../evidence/`。用例 ID 不重新编号：**OJ 94/15**（专项基数 `92→94`，见 `00 R-40`；含 `OJ-JAVA-07/08`），T0 133/16，LC 140/14。
4. 每个整改包遵循先 RED（复现缺陷/缺口）→同步设计/用例→GREEN（最小实现）→受影响回归→真实浏览器/环境证据→独立代码审查。没有失败证据或正式上游真值时不得靠推断实现。

## 1. 工作包与先后关系

| 顺序/门 | 责任落点与最小改动 | RED 与补测重点 | 完成判据 |
|---|---|---|---|
| W0 基线/安全 | 主仓、七仓只读定版；Finance 上游配置 owner 处理字面凭据；更新 00/71/72/55/56 冲突裁决 | BOM-01..06；安全扫描仅输出文件/规则不泄露值；清点已有被测页面与服务 | 可复现 BOM 与独立环境；凭据已撤销/改 Secret；未审批口径不施工 |
| W1 复合身份 | 平台 Session 实体/事实/turn/inbox/仓储/物化/桥接、索引/迁移、URL/深链；源端只供稳定 producer/system | 两系统相同 `session_id`、相同 traceId、乱序/重启、历史库迁移/二次迁移、旧链接唯一/冲突 | `(system_key,producer,session_id)` 全链隔离；409/选择页不随机开；无历史数据损失；OJ-IDENT/SESSION、T0 SYS/STO/QRY/REG 相应 ID PASS |
| W2 系统授权 | 服务端 user→visible system 集、授权决策与审计；各查询 port 加强制 system predicate；前端仅展示有权项 | 未授权 systemKey、空值、跨系统同 ID 深链、分页 total、侧信道、六类查询 API 与 UI | OJ-LOG-01/OJ-SEC-03、TC-QRY/UI/REG 全负例 PASS；无权请求不能靠前端隐藏或客户端参数绕过 |
| W3 Finance 终态 | `agent-core-java@finance` Rail source、`agent-runtime-java@icbc_shanghai` 权威非生产交易服务/SSE receipt 合同；主仓通用 Outcome Profile、outbox/ledger | 缺状态/缺 receipt、conversation_end/HTTP200 假成功、失败→重试→成功、重复/断线/重启、PII/密钥 | 原生 `/gh` 一笔非生产交易的上游 receipt、可靠 event、平台事实/指标/页面同 ID 对账；第二 callback+MQ fixture 无 finance 专用分支；OJ-LIFE/E2E/SEC PASS |
| W4a Studio 一期后端轨 A 探针（主计划 W0a；用户已确认） | 只起原版 Studio 后端，不构建或启动 Studio 前端/`vite dev`；本地安全只读 fixture、无 LLM DSL 修正/认证 multipart 导入、后端 API 双分支执行、评测与源 DB 取证；不启用平台生产 reader | `/api/bank/chat` 缺 `sessionId`、`space_id`/ID 重生、正反条件分支实际路径、评测与源 trace 同 ID、workflow mode/SSE 断连、启动与资源峰值 | 后端 API→真实源 summary/detail→评测稳定关联，八个 SP 检查点逐项留证；失败记 FAIL/BLOCKED；不签原生 Studio 前端、生产 OJ-STUDIO/动态路径，不触发真实交易 |
| W4b Studio 二期生产 | 只读源连接、按方言批准 schema、可变行 pending 复访、长 ID 无损映射；版本化 DSL→实走路径；平台 canonical 查询投影/UI/ACL；必要时源仓修 workflow 发布 mode | `start/running→finish/error` 同 ID 更新、detail 晚到、schema drift、mode 0/2、ID >64、断连/重启、PII 双通道、图版本错配、未走分支 | 生产同构 DB 与原生 Studio UI 发已发布 mode=1 workflow；平台树/瀑布/动态路径/回放/指标按真实能力显示；OJ-STUDIO 与 T0 MODE/LCSEC 逐 ID PASS |
| W5 Collector/G-OTEL | 客户 EE 渲染 ConfigMap 与可替换三信号配置；本地 preflight 脚本保留为前置 | logs-only、单信号端点分叉、配置漂移、禁用开关、真实 trace+metric+log 探针 | `otelcol validate`、ConfigMap 检查、源端 effective endpoints、平台 Trace/指标可见四证合一；GATE-01..09 逐案 PASS；不开闸不启用 `OTEL_ENABLED` |
| W6 原生 E2E 与页面 | 原版 JiuwenSwarm、Finance `/gh`、Studio（W4 时）、Java Runtime 原服务；本地观测台复用现有五页面 | JiuwenSwarm evolution rail mismatch 在隔离工作区复现并定位；同业务 session/trace/fact/metric/log 关联；旧手机银行并行；窄屏/深链/返回来源 | 每种已纳入范围的原生前端真实点击→后台终态→观测台 API/UI 有同一 correlation；树/瀑布保留；有图显示实走路径、无图显示 `WAITING_SOURCE`；OJ-E2E 与 T0 UI/REG 逐案留证 |
| W7 LangChain 二期 | `adapters/langchain-py`、credit-mall demo、共享 kind/拓扑/Collector profile；LC-Q 未批复项先不实现 | 本地 SDK graph/reducer/HITL/SES-02、fake 与真模双轨、OTLP 三信号、系统归属、PII、五页面 | 140 条按批准范围逐案；缺业务 session 拒发+告警、不得生成公共 UNKNOWN；未批复 RAG/目录项保持未执行且不造数 |
| W8 AI 洞察/可选 Sink | 只读 fact-ref evidence adapter；Tempo/Langfuse 仅批准启用时再接 fan-out | WAITING_SOURCE/样本不足、LLM 降级、证据白名单/零业务写；Sink 超时/出域 PII/深链/重复 | OJ-INSIGHT 逐案 PASS；Sink 关闭则 OJ-SINK 六条明确 NOT_RUN，不计 PASS；若宣称支持则六条 PASS |
| W9 独立审查/重构/交付 | 全新增代码与设计、测试账本、启动手册 | 资源泄漏/并发/幂等/安全/迁移回滚、未提交代码与旧回归差异 | 审查缺陷关闭，受影响回归 + 当前全量 + 原生 E2E 重跑；测试报告逐 ID 可复核后再交启动/验证手册与提交 |

W1/W2 是跨系统安全前置；不得在未过 W2 时开放多系统页面。W4a 与 W0 并行，不以**后端探针**替代 W4b 或原版 Studio 前端验收；W3 依赖上游 receipt，W4b 依赖 Studio DB/时序与发布 mode，W5 依赖客户部署环境；三者可并行准备但不能以 fixture 宣告生产签收。W6 的其他已纳入原生前端仍必须真实点击，不以 curl/合成 OTLP 替代；Studio 本次明确延后前端门，不因此声称“七仓原生前端 E2E 全部完成”。W7 仅在二期方案裁决后扩大范围；不阻塞已授权一期问题的修复。

## 2. 补测矩阵与证据层级

| 组合 | 最低执行面 | 不足以通过的替代证据 |
|---|---|---|
| OJ **94** 条/15 组 | BOM、IDENT、METRIC、TRACE、TOPO、SESSION、LOG、PY、JAVA、LIFE、STUDIO、SEC、INSIGHT、E2E、SINK 逐 ID | 652 Maven 测试、一个 Java 4-span、合成日志页、H2 Studio 合同不等于整组 |
| T0 133 条/16 组 | SYS/FP/MAPE/MAPV/ADM/SEC/STO/QRY/UI/REG/KEY/CODE/MODE/SKEW/LCSEC/GATE；重点补 96 指标双跑 CSV、24 组 PII、三信号现场门 | 组件全绿、ConfigMap 静态检查、只有 OTLP traces 不等于 T0 |
| LC 140 条/14 组 | 先锁定 SDK 载体测试，后 Collector→平台→浏览器；fake 轨不判 token，真模轨判 usage/时延；未批复条目保持未执行 | 离线 AST/port 22 条与本地 graph 运行不等于二期整体验收 |
| 原生 UI 场景 | 原前端 URL/版本、步骤录屏或截图、网络请求、源端 event/receipt、Collector/平台入库、五页面同 ID | 手工插一条数据库行、纯 API 调用、`conversation_end`、HTTP 200 |
| 生产/客户门 | 权限最小化、脱敏样本、真实渲染配置、受控非生产金融交易、Studio 只读账号、回滚演练 | 使用真实生产转账、使用密钥明文或把“环境不可用”记 PASS |

一条 case 可复用同一运行产物，但必须逐项断言；失败/阻塞项保留输入、诊断与明确 owner。所有页面显示数字须追溯到 `metric_fact`/可靠事实及目录 ID；缺失为 `WAITING_*`/`NOT_IMPLEMENTED`，不填 0。对 Run View：有版本化 graph definition 才合并实走边；只有 span 顺序时明确 `WAITING_SOURCE`，结构树和瀑布仍可保留。

## 3. 具体验证顺序与准出

1. **本地零外部依赖门**：先补 TC-KEY/CODE/SKEW、OJ-IDENT/TOPO-02、Studio 可变行、Finance 假成功等 RED 用例；修复后定向 GREEN，再做主仓 Maven/Vitest/Python 与 Java 三仓各自编译/测试。命令必须保存退出码与报告路径，不能以无输出作通过。
2. **隔离集成门**：启动当前平台 backend/Collector/frontend 与 OpenJiuwen Python/Java 原服务；每条业务记录统一 `system_key/producer/session_id/trace_id/operation_id/receipt_ref`（有则记录、无则显式缺失），对账 API、DB、浏览器。合成探针只用于负例/通道验证。
3. **原生浏览器门与 Studio 特例**：先稳定 JiuwenSwarm 的 rail 配置冲突并复验原聊天；并行做 W4a Studio **后端/API-only 轨 A**，不启动其前端；再 Finance `/gh` 安全交易。Studio W4b 在只读 DB/发布 mode/DSL 版本合同获批后做平台五页面及另行原版 Studio 前端验证。各场景重启/断线/重复负例与旧手机银行并行回归。截图只提升少量脱敏证据。
4. **客户环境门**：G-OTEL-1 在目标 EE 环境实际通过才允许宣告生产数据通路；缺环境单独 BLOCKED，明确所需输入，不影响本地可执行案例推进。
5. **报告准出**：逐案台账中当期所有 P0 为 PASS；P1/P2 有单独缺陷与风险裁决；任何 **94**/133/140 “全量完成”措辞仅在各自所有 ID 有最终结果且无未执行/阻塞必需项时使用。Studio/Sink/LC 范围外项分别呈现，不并入通过率。
6. **重构/交付门**：在最终版本上再做独立代码审核（安全、复合身份、数据迁移、投影正确性、异常吞没、性能/容量、密钥/PII），改完重跑受影响与全量套件；然后更新设计“问题处理及跟踪记录”、测试方案/用例、测试报告、原生前端启动与验证手册。未达到外部前提时仅交可复测清单，不声称全部验证完成。

## 4. 回滚和不越界约束

- W1 会话身份迁移采用先补列/兼容读写/验证冲突/切新唯一约束/清旧约束的分步方案；双系统同名真实数据出现后不可简单回滚到裸 `session_id` 唯一键。迁移与回滚 SQL 须在历史备份上演练。
- Studio reader 默认关闭；schema drift、权限不足、可变行未获批时停采并显式健康状态，不写源库，不把 `running` 计为 success。外部 ID 不截断。
- Finance 没有权威 receipt 时保持 `UNKNOWN_TERMINAL`，失败与重试分开，任何 Agent 文案/SSE 包装不提升为业务成功。
- Collector/Tempo/Langfuse 外发默认关闭；先通过脱敏和网络审批，再开 canary。主平台可靠事实与本地查询不依赖可选 Sink。
- 任何新增问题先记 71/72 或 57/58 的“问题处理及跟踪记录”并扩展用例；涉及“以谁为准”时同步 00。遵循用户的 Java 三仓只本地提交决定，本计划不授权推送。
