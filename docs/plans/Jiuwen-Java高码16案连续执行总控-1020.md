# Jiuwen Java 高码 16 案 · 连续执行总控

> **2026-10-22现行接续：§11.12及审核§16为准，旧节点留历史。** 中断批已接管修补，四树ac367478/1113ee1c/e52853a10/2d3c72d；Runtime app727含7跳过、A1 70实际exit0。旧协议误判及缺invocation门已修，新业务验签/Task真持久化/resume仍未实现；不重做地基，也不预签D1或改变94。

> 2026-10-20；**本轮交付为方案，尚未授权本文件新增施工范围**。用户下发配套提示词后，才按本计划连续实施。本文集中调度既有消费、Workflow 及余案计划，不再按每个方法反复申请开工。

## 1. 目标、当前事实与交付边界

目标不是增加单测数量，而是把现有银行业务的「原手机 UI → Java 服务/工具 → 可靠事件及遥测 → 平台 API → Replay/三视图/指标」接完整，并逐案消减未决项。优先交付一条可验收的纵向链，不先把所有模块各做一半。

本轮用计数器实测：**94 = 77 PASS / 3 FAIL / 13 NOT_RUN / 1 SKIP**。未决为 16 条，不含 SCT-07。新修补、内部 CR/WF、P161 的 26 案、80 和 229 台账都不并入 94。

| 分线 | 原案（每个未决 ID 仅在本表出现一次） | 数量 | 最短闭环 |
|---|---|---|---|
| A 消费主链 | SCT-03、SCT-04、SCT-05、SCT-06、EVT-06 | 5 | 已有结果证据 → 真正终结 owner/A2A/根仲裁 → 可靠事实 → API/UI |
| B 原生图 | GRF-01、GRF-05、GRF-07、GRF-10、SCT-13 | 5 | 独立 Workflow、同一构建模型真实执行与导出 → OTLP/归档 → 两端页面 |
| C 共用补齐 | CAR-11、EVT-10、EVT-12、SCT-08、SCT-14、FE-11 | 6 | 升级、唯一 owner、Meter、思考摘要、可信交互、双栈卡片各自对账 |

**不得承诺“几个小时清零 16 条”。** 本计划提供首个约 6–8 小时的滚动执行窗口及后续队列；这是工作分配预算，不是性能指标或完成保证。若主链工作超出窗口，保留可续接的已提交断点，不以数量压力改判据。

### 1.1 最新修补怎样处理

**本小节表格及下段入口风险是1020起点快照；1022以§11.1为准，不再次按旧SHA/旧缺陷重启P0。**

| 项目 | 已观察到的状态 | 下一步，不重做已修补代码 |
|---|---|---|
| Core `9e97d9a8` | getter 注解归位；帧索引与执行序号分离 | 复核实际序列化不泄露；真实两批并行流的帧索引与证据身份分别正确 |
| Runtime `cfe79156` | 原因码对齐；嵌套 Map/List 快照；Profile 操作/字段/恢复关系分开 | 复核不可变性、JSON 值域、无客户端注入及恢复规则真正被消费 |
| 报告 Core32、Runtime15 | 属 AI-3 本批定向结果；旧31/12保留历史 | 按 XML 内容、实际退出及对应源码确认；本轮未独立重跑，不预签完整回归 |
| Task 0 | 四树检出、私有仓构建及依赖准入已完成 | 不再写“未批”；不写成业务回归完成 |
| Task 1 | 已有 GREEN 及返修，不再是“下一步 RED” | 只补漏测行为并准出，不重复创建四个类型 |
| 后续 | Task 2–9 未据此自动完成；Workflow 未建 | 用户下发本计划提示词后按依赖门执行 |

**新增的测试入口风险必须先修：** 当前 `baseline/run-baseline-acceptance.sh` 校验 `sut-artifacts/` 六包后又构建根 reactor；旧 `SutStack` 从 `target` 拼接另一版文件名；基线 POM 仍有旧分组表达式。因而“六包 SHA 正确”不能证明“本轮实际跑的就是六包”。这不是再次否定 CR-12 的既有用户裁决，而是新的可复跑配方尚未准入。

## 2. 权威、文件与冻结输入

先读 `00`，业务合同继续以《79-银行工具业务结果消费与跨A2A合同-1019》为准；本件负责执行顺序，新增能力见《79-Java高码连续收口补充合同-1020》，测试门见《Jiuwen-Java高码连续收口-测试矩阵-1020》。后两件当前为待授权增量，不自动改旧包范围。

以下路径均相对 `D:/GitHub/`：

| 树/职责 | 输入与边界 |
|---|---|
| 消费线 `closures/bank-result-consumer-1019/` | 1022核查 core `98f193e5`、runtime `beeaaaa9`、solution `6354c144d`、platform `7b97e6a`；开工复核完整 commit/tree 与 dirty，不把这张表当永远不变的运行状态 |
| Core 源祖先 | `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，`sourceVersion=0.1.16`；本线首次装入生产修改用 `0.1.17-obs-bank-consumer-1` |
| Runtime/solution 源祖先 | `5839b98cbc22c580b147d09b245abbbbdeefe7a4` / `7de1c14ebb3d43a6af7e9dec6f078af54cb7dc53`；增量提交单列，不用实验坐标伪装上游版本 |
| 原结果保留线 `closures/core-tool-result-1019/` | 冻结只读，不移动测试、不重建覆盖其证据，不将本线修补安装回其坐标 |
| Workflow `closures/bank-workflow-1019/` | 获准后从上述三份源祖先干净创建；Core 用未修改原版；自己的 repository，不借消费线 OpenJiuwen 二进制 |
| 平台集成 | 消费线 platform 为本批平台改动的单一施工树；Workflow 如有平台/UI差异，以明确 commit 合入该树统一测试，不能让两套后端轮流覆盖发布 |
| 原手机 UI | `mobile-ai-bank-ui/` 原有 WIP 保留；有修改需求则从已提交树新建隔离检出，先记录原 UI 的 HEAD/status，绝不打包未知未提交代码冒充冻结源码 |
| 最终回交 | 主仓保持 `dev-jiuwen`；闭包分支独立。本批只允许显式挑选本批已提交增量进入干净集成树，不在脏主仓批量提交、重置或复制 WIP |

构建前冻结 JDK/Maven、模块选择、实际 POM、effective POM/classpath 与 jar SHA。依赖 Core 的模块只能解析本线坐标；spec/app 无 Core 依赖不算遗漏。POM 必须提交属性引用，不用命令行覆盖掩盖字面量。

## 3. 连续执行队列与几个小时的安排

**1022调度补正：** 下列预算保留为最初安排，不意味着每次接续又从0–45分钟开始。当前从§11第一个未通过交付门续接；时间预算不构成人为停工点，也不保证几个小时清零。

### 3.1 首个窗口：优先形成真实可见主链

下列时段为相对预算；只做一套共享 Maven/服务变更，不并发争用编译输入。长构建等待期间可做不重叠的文档、夹具和只读核验，不同时安装两版同坐标。

| 时段预算 | 工作包 | 主要产出与退出点 |
|---|---|---|
| 0–45 分钟 | P0 输入/新修补/制品坐标/验收入口准入 | 当前 heads/状态清单；行为负控；六包实际路径/hash；修正分组；可运行的干跑。未达门不消耗模型 |
| 45–180 分钟 | A1 源侧纵向实现 | 消费计划 Task 2→3→4→5，按文件分段 RED/GREEN；先完整成功与真实失败，再完成 D6 两腿及恢复/并发负控 |
| 180–300 分钟 | A2 平台接收与 Replay | Task 6→7；接收先部署，源能力暂关闭；原 API/UI 可见、UNKNOWN/ACL/兼容负控通过后才灰度打开源 |
| 300–390 分钟 | A3 首次原生合批窗口 | Task 8；原 UI 成功、运行期真实失败、确认/取消；同步采 owner/日志/事实，逐门回写，不为凑绿重复问模型 |
| 余量及续接 | C 快速闭环或 B 独立实现 | 主链受模型/外门阻塞时做 Meter/THINK/双栈负控或 Workflow 无模型实现；不空等、不做重复全量 |

若 Task 2–5 实际超过预算，先完成并提交依赖段，再续后续段；不以时间到为由跳 Task 5 直接接回放。进入验收窗口前必须完成涉及模块的定向准出，不能部署半成品。

### 3.2 后续队列：不是每项再等一轮批准

用户下发配套提示词后，以下属于同一次有边界的实施授权；正常小缺陷可直接 RED/GREEN 修复并回写文档。

1. **A 主链 Task 2–9**，含本批补充合同的 Meter、思考摘要和可信交互的独立增量；后者不塞进冻结 Core 保留包。先让成功/真实失败/业务取消在原 Replay 可验证。
2. **C 共用项**：EVT-10 与首次主链原生窗口同采；FE-11 一次 8080/Spring 与 Jiuwen 双栈窗口；EVT-12/Meter 与 SCT-03 同源对账；SCT-08 与 SCT-14 各补明确的持久/交互链。
3. **B Workflow Task -1→8**：依赖构建→只读图实现→发布与归档→原生多意图→五案签收。若 A 等模型，先做 B 的无模型 RED/GREEN，不改 A 的闭包。
4. **CAR-11**：锁升级目标与三个目录 diff，先扫描，再独立验收树整目录替换，跑原 DeepAgent 阶段①；不拿 Workflow 作为升级验证。
5. **最终一次全量、独立审核与回交**：平台集成树、两个业务闭包及 UI 明确 manifest，逐案列结论。补审核缺陷后仅重跑影响面，最终同源码完整门保留。

一次授权不含真实金融交易、编造风控拒办规则、改变取消率/指标公式、改未知 WIP 或对外推送。重大合同/安全边界变化才询问；该分支挂起时继续其他独立任务。

## 4. 可直接施工的工作分解

### P0：新修补只复核一次，纠正验收入口

**文件责任：** 消费线 Core 的 `AgentCallbackContext`、`AbilityManager` 及现有 CrossBatch/RealPath 测试；Runtime spec 四类型及其合同测试。只补缺失行为，不再次重构类型。

- 验 `invocationId + executionOrdinal`：跨批唯一、重试新号、复制不改号、跨 invocation 不合并。真实流式并行帧仍按批内 index；已有模型返回 index 不被改写。
- getter 注解之外，加真实序列化 canary：证据不能经响应 DTO/上下文 JSON 泄露；内部槽不能由 JSON/metadata 注入。
- 嵌套 receipt 只接纳有界 JSON 值，合法 0 保留；可变非 JSON 对象、环、超深、非有限数拒绝，不以无限递归“深拷贝”。Profile 的恢复关系不能直接把历史失败变成功。
- 先提交坐标及依赖引用，再安装改后 Core。报告区分旧32/15与新增复核，不用旧报告给新 jar 签收。

**验收入口责任：** 只在消费线新增统一配方，不改冻结结果线/冻结六包。

- 新增 `baseline/run-baseline-acceptance.ps1` 为 Windows 主入口；参数为 `SutManifest`、`CaseGroups`、`ExcludedCaseGroups`、`VerifyOnly`。旧 `.sh` 可包装同一配方，禁用 `GROUPS` 作为业务变量。
- 在消费线 solution 的测试 harness 新增 manifest 选择能力，`SutStack` 按绝对路径启动**已校验的包**；找不到或 hash 不符直接失败，禁止回退到 `target`。同一提交 harness 跑两侧，不更改33例业务断言。
- 两侧均用已修正的 Maven 分组 POM；锁同一组33个方法 ID，manual单列。基线六包不重新打包；仅编译测试侧及必需依赖，不在这条路径执行根 reactor package。
- 启动前、实际 JVM 参数、服务 runtime-info/制品清单三点核对；一包缺失、多嵌套 Core、错版本、分组为空、错误模型/代理均先红后绿。
- 每轮独立报告目录，记录 start/end、退出码与只属于本轮的 XML。`--verify-only` 只签指纹，不签选组、启动或业务回归。

### A：消费主链，沿用已审详细文件表

详细文件根、方法及测试类沿用[五案消费计划](Jiuwen-五案消费独立增量-实施计划-1019.md) §2/§3 与 Task 2–9，不重开第二套实现。

| 阶段 | 准出核心 | 不得省略 |
|---|---|---|
| Task 2 | 原工具状态/确认轨 → 不可变操作投影 | `COMPLETED`/`TOOL_STATUS`/DEMO 同时具备；失败冲突、缺数值、未注册工具不成功 |
| Task 3 | 实际 Span 终结者结束前消费可信决策 | 最终导出 SpanData ERROR，不是结束后补属性；不重复造 LLM/tool Span |
| Task 4 | 真实 A2A 签名与绑定、Task 持久/查询/push 恢复 | 跨任务、旧回调、坏签名、未知版本均负控；不要把内存 evidence 搬到网络 |
| Task 5 | 唯一根仲裁接纳与 freeze/appendOnce | hosted/动态入口一致；入口单 owner，叶子无 Session Outbox；业务取消不变运行取消 |
| Task 6 | 版本限定接收、规范化幂等、UNKNOWN 零增 | 缺源和超限分开；旧无 Header 的 SEC-03 兼容不变；同ID异内容409 |
| Task 7 | 原受权 API/Replay 可重建业务投影 | DEMO/码来源同时可见；重启后仍在；复合身份/ACL/深链回归 |
| Task 8/9 | 原手机 UI、真实服务、对账与完整 fresh | 本地单测不能撤三FAIL；拒办缺源继续明确挂账 |

消费 `platform` 初始为 P161 已提交树；主仓脏工作区不是施工输入。若某 DTO/表/路径与下列补充设计不同，先记录实际基线并在同批改设计/测试，不把主仓的旧路径假设硬套进去。

### C：六项补充按最小依赖落地

| 包 | 可执行实施与文件责任 | 原案准出 |
|---|---|---|
| C1 owner | 在 `test/observability/` 新增5轮对账脚本，读实际 scope/调用身份和投前后 SQL；adapter 不写 LLM/tool Span | EVT-10；不能拿旧5轮的名字统计补签缺失的基线 |
| C2 Meter | `adapter/business-result/` 独立 Meter 绑定；精确映射及治理证据按补充合同§3，不由 Trace 派生 | EVT-12；SCT-03工具计数若缺目录门仍未满足 |
| C3 presentation | source root 捕获真实 THINK/正文时间；可选受治理摘要 → 可靠事实 → 原 Replay，按补充合同§4 | SCT-08；只跑网关THINK仍不够 |
| C4 interaction | 服务端 turn/card 绑定、兼容公共摄入模块的受信分支、复合归属、幂等、原UI真实点击，按补充合同§5 | SCT-14；客户端完成按钮不能生成银行业务成功 |
| C5 双栈 | 8080原Spring与Jiuwen同时就绪；两原UI读取同一份已版本化场景；比真实卡片DOM/响应 | FE-11；无同值样本时报告差异，不改单边金额迁就 |
| C6 升级 | 源锁、扫描、三个上游目录整体导出/替换；独立验收树跑阶段①并diff | CAR-11；不改只读upstream内容，不借新Workflow代签 |

### B：Workflow 独立施工，避免版本混线

按[Workflow实施计划](Jiuwen-Workflow原生图模式-实施计划-1019.md)逐任务落实。同一 `WorkflowPlan` 编译并导出，余额/理财只读，不含转账/购买。默认网关18410、Java18411、UI18477；DeepAgent18310不变。

图证据必须真实 run/node/交接 token。未收到节点为未知，不猜“未执行”；子图不冒第二个顶层。边界样本仅签 GRF-07，普通业务图不灌填充文字；先 OTLP、无预灌、归档持久化、owned重启授权回读都不可删。

## 5. 模型与测试的省时规则

1. **先离线功能确定性，再有限真模。** Core/类型/验证器/恢复/Schema/SQL/组件测试无需模型；quota失败后立即转这些任务。
2. 固定模型优先 `qwen3.7-flash-2026-07-15`，先一次廉价探测。用用户已批准备选时在新 run 写清模型；不购买配额、不扫大量模型。不把不同模型混成同一A/B。
3. 精确基线对照单列：先一组基线/实验33例；仅有实验侧新增差异才补第二组，**最多两组配对**，不靠反复重跑等绿。每侧六制品先核；实验侧应为最终冻结消费坐标。结果保留线的旧C5裁决保留，不拿它给新消费线直接准出。
4. 实际模型行为差异保留失败，按 case/模型/制品列发生次数；不能凭两次出现就断言统计稳定，也不把“未证明回归”写成“证明无回归”。确定性执行/身份/协议错误优先按代码缺陷处理。
5. 各Task只跑定向与依赖影响面；同一最终源码前端全量/build一次。最终模块全量/fresh一次，Maven串行；不每修一行都跑33例或全库。
6. 一次原生输入可共享 Trace/事实/指标/DOM原始证据，但每个原案有独立断言；不得一张截图连签多案。

## 6. 两次业务窗口与安全部署

**窗口一：DeepAgent+Spring双栈。** 先预检 owned平台及全部遥测目标，再起入口和所需叶子；以明确 Agent ID/目录卡片集合就绪，不只盯目录总数。按成功→5轮owner→确认/取消→思考/交互→失败注入→恢复→双栈卡片顺序，一次采证。端口8080用于原Spring业务，不新增第二套观测平台URL。

**窗口二：Workflow。** 固定独立闭包，依次余额图、理财子图、真模多意图、GRF-07边界。完成后统一平台三视图/Replay/日志回读。银行与Workflow的Core制品不能互换。

平台仍统一9090/8765、同一密码库。需要占用这些端口时：记录现有PID/命令行/启动配方和DB路径；备份共享库并保持原文件不改；停已识别相关服务，在相同端口挂本轮owned副本，结束恢复原配方。业务与遥测代理全部切到owned目标；源未就绪不写共享库。无法确认库归属或停止被策略拒绝时不绕过，改用明确隔离端口验证并将默认端口可用性单列。

不删除历史 session/trace，不清 `UNKNOWN` 来使守卫通过，不重置共享管理员口令。缺测试身份在owned库正常建测试账户；凭据只走密码库/环境，命令行、报告、截图均不得含秘密。

## 7. 真正需要用户协助的事项；其他不阻断全局

| 门 | 默认执行动作 | 仍需用户的情形 |
|---|---|---|
| 真实拒办/拒办分类 | SCT-05保留FAIL，先完成D6业务取消及其他15案的可做部分 | 用户提供真实规则/码/样本，或另行批准独立风控范围；不能自造拒办 |
| 工具计数目录ID | 检索现行目录/证据；有真实ID才映射，缺则提治理增量，source原生counter可先落地 | 不得分配幽灵ID或改公式；新增目录业务口径需批准，SCT-03该子门未闭合不能签 |
| 模型额度 | 一次预检、有限备选；无额度继续离线/前端/Workflow工具桩验证 | 所有获准模型都不可用时提供有效模型/额度；不代充值 |
| 新安全/字段合同冲突 | 本件补充合同获用户提示词批准后按范围执行 | 遇实际大方案冲突、秘密泄露/ACL或库归属不明时停该变更，提出最小决策题 |
| 独立审核 | 输出完整review packet，不以作者自审替代 | 无真正独立审阅者可用时明确 `AWAITING_INDEPENDENT_REVIEW`；不为此停其他测试 |

上述是“条件门”，不是说所有16条现在都不能做。尤其源消费、UI持久、Meter及交互都有我方可实施工作，不再统称“等上游”。

## 8. 进度、提交与验收产物

获准后创建 `tmp/test/jiuwen-java-continuous-<runId>/task_plan.md`、`findings.md`、`progress.md`；每个门和本地提交后更新，记录实际命令退出/新XML/制品路径，不写秘密。可复跑脚本进 `test/` 或 `scripts/`，当次输出只进tmp；报告仅精选证据入库。

必交付：闭包manifest（commit/tree/patch/坐标/依赖/outer及inner SHA）、新启动/停止/恢复说明、原UI验证步骤、逐案子门表、缺陷与剩余条件、完整fresh报告、独立审核包。每条PASS须有对应原案的来源/对账/API/DOM证据；只做部分就保留原状态并列已满足子门。

正式回写前执行以下计数，**本轮仅做文档时账本不变**：

```powershell
python -X utf8 test/observability/jiuwen_bank_case_ledger_count.py docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md --expect-total 94
```

## 9. 问题处理及跟踪记录

| 编号 | 问题 | 本计划处理 | 状态 |
|---|---|---|---|
| CP-01 | 原计划仍写Task0未批/Task1下一步RED | 新状态入口统一；旧段保留历史标记，不抹旧证据 | 本轮文档更正 |
| CP-02 | 五修补被误当整条业务已通 | 改为P0一次复核，后接Task2–9，正式16案不动 | 待实施 |
| CP-03 | 基线校验与实际启动不是同一套制品 | manifest直启、分组干跑、固定同harness；先修配方再用LLM | 待实施 |
| CP-04 | 模型对照反复占满会话 | 有限侧线，最多两配对；额度/抖动不挡独立开发 | 执行规则待授权 |
| CP-05 | Meter/THINK/可信漏斗只有方向，无法直接施工 | 补充合同及对应RED/原生矩阵；不扩原Core保留包 | 草案待授权 |
| CP-06 | 两闭包各改平台导致丢补丁或多URL | 单平台集成树，精确commit合入，统一端口/库/vault | 待实施 |
| CP-07 | 真拒办/目录口径/独立审核被混入本地完工数 | 条件门分账，不削判据、不假签，继续可做部分 | OPEN |

## 10. 本轮文档交付核验（2026-10-21）

- 16个未决ID在总表恰好覆盖一次，5+5+6；正式计数器实际退出0，仍77/3/13/1。
- 配套矩阵39个唯一CW子检查；它们是待执行检查，不增加94，也不表示已通过39例。
- 新文档相对链接核验无缺失；本批10份文档表格真缺陷0、敏感扫描命中0。
- 消费四树再次只读核验HEAD与§2相符，均无未提交改动。本批未在四树施工；主仓已有他方修改保留。
- 本轮没有运行Maven/LLM/服务/迁移/业务E2E，只交付文档。后续实施必须先收到用户下发提示词；实现后的业务结果以届时报告为准。

## 11. 1022完整收口：五个交付门，不再按单个方法停工

> **执行者：** 用户下发1022提示词后，按既有详细计划及 `superpowers:executing-plans` 连续实施。下面是合批调度，不新增业务协议、不改已审合同；每个交付门内仍先写行为RED、按子项GREEN并本地提交。作者自测与最终非实现者独立审核分开。

### 11.1 当前进展与必须纠正的判断

| 项 | 1022核实事实 | 正确状态 |
|---|---|---|
| 输入与R1 | 两侧严格角色/ZIP校验、必填inner/outer SHA已由solution `6354c144d`补齐；本轮缺外SHA/错inner声明均被拒绝 | 主要代码缺陷已修，不反复返工；最终源锁/元数据/新制品冻结仍待 |
| Task1/Task2 | 中立类型已有GREEN；A1现存50条；容器多attempt/预绑定改善保留，关态原确认已恢复，确认wrapper开始写capture | 新确认自造operation/枚举仍不合合同，测试失败source/成功码值仍错误；真实carrier/确认续接未准出，不能把写入即AVAILABLE签整链 |
| 请求registry/累积器 | 容器按operation+attempt、精确重复幂等/异内容异常；预绑定不覆盖，缺时仍new；现有编译类诊断两点改善成立 | 原小缺陷认可，不重做；可信请求/Task/env桥及完整身份恢复仍缺，不用“补缺”代受信生命周期 |
| 内核重试 | 41c2ee1a首次复用已修，组件9+真实入口4现存绿；retry换号仍在body，实际诊断第二before旧号/body新号 | 首次小项认可；P5未完整准出，必须在retry下一before前换号并同各消费者，registry跨invoke仍须完整身份 |
| 并行 | 已有barrier证明重叠、快慢工具和顺序双session；sink仍ArrayList，快慢测试未断言完成序 | 保留已测部分；补线程安全接收、受控反序及真实并发请求/Task恢复隔离，不用顺序两请求签隐私全过 |
| R6/S2 | 默认no-op已修；新3条真实非流式生产链；dispatch检查remoteFailure但只有compile；正式绑定仍new OtelRail()，终结仍读末端Map | Task3/D1未准出；缺真实服务策略绑定、抗改写/stream/force-finish/精准Span断言及S2两腿 |
| 后续 | 消费Task4–9、M/P/I、Workflow五案及六项共用余案未因上述单测自动完成 | 必须进入后续完整交付门 |

“ctx没有公开getSession”已被当前安装jar的javap否定；源码Lombok会生成该getter。不能因纯文本找不到方法就改成共享实例状态；也不能因有session就按裸sid缓存业务归属。

本轮正式94实测仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP；P161独立26行实测1 PASS/25 NOT_RUN。两本账不相加成新的正式分母。下面五门除正式16案，还覆盖P161未签控制、制品、回滚与交付门；80/229只做本批影响面回归，不自动承诺其全部外部门关闭。

末次核验：正式94计数器仍77/3/13/1；本轮没有重新逐项验P161或改其状态。上表已刷新至ea101/50节点，旧98/37及fbc/47分析在审核§9/10，最新见审核§11。D1不能计“6.5/7已完成”，也不能把确认打日志/部分开关签成“四项全完成”。

### 11.2 五个可验收交付门

| 门 | 合并范围及文件责任 | 准出，不是“又多几条单测” |
|---|---|---|
| D1 执行与观测真实链 | 原消费Task2/3及Task4请求载体前置；Core AbilityManager/AgentCallbackContext/ToolResultEvidenceCollector/Outputs/RailExecutor影响面；A1 registry/两rail/RealPath测试；S2 OtelRailBinding/SessionFilteredAgentRail/egress装饰器 | 统一执行身份、真实内部重试、原确认轨等待/恢复、并发隔离、source关闭、真实exporter及S2失败终结全部有行为证据 |
| D2 可靠业务纵向链 | 消费Task4→5→6→7；Runtime A2A编码/验签/Task恢复及原仲裁；solution实际ExtHandler/唯一根冻结；平台接收/查询/原Replay；三个叶子共享库装配 | 原始结果→受信A2A→唯一根终态→Outbox/Fact→API/DOM贯通；缺源/旧协议/UNKNOWN/ACL/重启守恒；不只做本地内存sink |
| D3 共用业务能力 | M/P/I补充合同、EVT10/12、SCT08/14、FE11、CAR11；原执行Meter、presentation、可信交互、原UI/场景/升级工具 | 指标owner/raw/fact/页面、THINK安全摘要持久回放、真实点击漏斗、8080双栈字典及独立升级场景分别闭环 |
| D4 Workflow原生图 | 独立Workflow计划Task-1至8，未改Core0.1.16及独立repo；单WorkflowPlan、真实只读工具、发布台账、图API与原UI | 五案分别有真实定义/节点边/顶层与子图身份/归档回读；边界样本只签GRF07；不从Span猜图 |
| D5 验收冻结与回交 | 消费Task8/9及Workflow最终门、P161-C01至C25补签、旧PASS影响面、fresh/性能/回退/独立审核/手册 | 新制品与源码一致、两次原生业务窗口、每案逐子门证据、完整fresh及非实现者审核、可重启/恢复的用户验收包 |

D1与D2之间不设“生命周期属于Task4所以不能改”的循环门；请求/Task载体可以前置实现，网络验签/根仲裁/接收仍按原依赖先后。D1中纯本地Span腿可先完成，但不以此跳过S2两腿或关闭Task3。

### 11.3 D1必须一次覆盖的控制

- [ ] 真实invoke/stream、多批、多工具；同toolCallId重新执行；真正onToolException发RetryRequest并确认工具body至少执行两次，不能只手工set或claim。Core采集、复制、A1/Meter/终结消费者使用同一个invocationId+executionOrdinal；retryAttempt可诊断但不替代合同身份。帧index不变。
- [ ] 父请求精确绑定；原final确认rail真实等待→新输入续接；operation/confirmation引用保持、turnId仍新建，内部invoke不误当新业务操作。缺绑定、迟到A/B/A、不同producer/task、清理后旧回调不回落到别人的registry。
- [ ] 真实并发用barrier/latch证明工具执行重叠、控制反序完成，使用线程安全测试接收器；再测同Agent不同sid/请求、失败与取消互不串、注册/释放生命周期。Core同sid活动任务拒绝原样，不用该测试实现并发或排队。
- [ ] OtelRail默认构造器保持旧行为；受信请求显式启用已审终结策略。消费已保留真实执行证据，不能读取可被友好rail改写的最后Map猜失败；最小控制决策不携带工具全文。
- [ ] 真实Agent/Tracer建立start/bind/end，最终exporter断言ERROR/end一次；force-finish不降级、成功/未启能力正控、真实并行/跨请求隔离。不能在测试里反射push state或手工recordFailure代此门。
- [ ] S2规划/派发/结果应用分开；Future正常返回但RemoteCallOutcome失败的dispatch必须结束前标错，已结束规划Span不补改；验签缺源本身不制造根失败。根HTTP终态仍由D2原仲裁消费。

### 11.4 正式16案逐案准出清单

本表只引用§1的原案清单，不增加编号。每行的状态、源样本、源码/制品、SQL/API/DOM/负控证据写入统一验收表，不接受只有总测试数。

| 原案 | 交付门 | 必须完整满足 |
|---|---|---|
| SCT-03 | D1/D2/D3/D5 | 真query_balance原COMPLETED/TOOL_STATUS/DEMO、治理后receipt、原UI和Replay、独立工具耗时及真实治理工具计数；目录缺口不代签 |
| SCT-04 | D1/D2/D5 | 先注册叶子再运行期停叶子，确有委托；TOOL/dispatch正确错误终态、真实非空码、日志、根TURN_FAILED及Replay ERROR |
| SCT-05 | D2/D3/D5 | D6取消标记/工具零执行可先完成；真实风控拒办码、回执及分类指标另须真源，缺源整行仍FAIL |
| SCT-06 | D1/D2/D5 | 真原UI确认/取消两条独立链，等待/续接/operation/执行次数及回放；completed轮能明确显示业务取消，缺真实时钟不假0 |
| EVT-06 | D1/D2/D5 | 真实失败码经过真实A2A、根仲裁和可靠事实，API/UI outcome=error，不由坏签名制造失败 |
| GRF-01 | D4/D5 | 一条真实业务Workflow、单顶层run、定义内联及真实路径/节点/边/子图归属 |
| GRF-05 | D4/D5 | 同计划导出节点/边/条件/子图及身份，不含模型名、prompt或秘密 |
| GRF-07 | D4/D5 | EXECUTABLE_BOUNDARY_FIXTURE真实编译执行，定义超过8192字符，先OTLP、无API预灌、持久行及owned重启授权全文/hash回读 |
| GRF-10 | D4/D5 | 真模型调用至少两个注册Workflow工具，真实顶层runs及复合页面，不拆父span冒两个run |
| SCT-13 | D4/D5 | 上述真实多意图定义/边/子图、动态运行视图和可靠回放同轮对账，缺定义不猜路径 |
| CAR-11 | D3/D5 | 单独case snapshot整目录升级、扫描/版权/双hash/三目录diff及原DeepAgent阶段①；不默换release_base或拿Workflow代升级回归 |
| EVT-10 | D3/D5 | 五轮同冻结制品，投递前SQL及投后scope/span delta与执行oracle对账；适配器不重复产LLM/Tool Span |
| EVT-12 | D3/D5 | 同一真实LLM执行的两路/不可得说明；唯一owner入metric_fact，桶/单位/temporality/页面可对账，不由Span数反算counter |
| SCT-08 | D3/D5 | 真THINK/正文与首字时序，可靠安全摘要、重启后API/Replay分段可见；正文不冒THINK，TTFT不可得不代总耗时 |
| SCT-14 | D3/D5 | 服务端绑定真实卡片展示/点击，DB并发幂等及复合ACL，漏斗/轮数/原UI点击逐步对账；点击不冒业务完成，缺步不假0 |
| FE-11 | D3/D5 | 8080 Spring及Jiuwen两原UI共读同版本场景，账户/产品原响应和DOM数字一致；不能改单边样本凑相等 |

### 11.5 冻结、原生窗口与P161补签

源实现用定向测试推进，D1完成后不必立刻重打六大包；D2/D3拟进入原生验证前，从最终已提交树一次clean构建消费制品并把六包移出target，生成真实build provenance。清单的commit/坐标/inner/outer/实际启动路径必须一致；独立ROLE_LOCK同批更新且仍禁止实验用基线。最终若源码再变只补影响面并更新该批manifest，不拿原旧hash签新功能。

先跑DeepAgent主窗口：真实成功及5轮owner→确认/取消→THINK/点击→运行期失败→恢复/重启→8080双栈。故障后恢复准确Agent卡片，再进行下一案。再跑Workflow独立窗口：真实余额、理财子图、多意图、GRF07边界；保留原DeepAgent入口。Trace树/瀑布/运行图、日志、Replay、指标均用同轮关联检查，不能只跑HTTP。

P161 C01至C25逐项补证回写独立26账本，不把“有组件绿”批量改PASS。C26已有35原生输入证据保留原来源与制品，不为文档整理重复35次LLM，也不拿旧制品给新代码自动签收；本次输入边界改动需对应的等待/确认/真实取消原UI回归，可共享本轮业务窗口，不另起相同窗口。

最终平台默认新时间戳fresh、上游已核实本线模块clean、前端完整测试/build，同一最终源码各完成一次；Maven/服务变更串行，JVM退出超时不得靠强杀后旧XML签过。统一平台最终集成用唯一SHA，Workflow后合入的共享变化要补DeepAgent影响面，不拼不同源码冒同轮。原日志/Span敏感字段也做source治理，不只检查新增receipt。性能按原案阈值及冷/热定义验证，休眠/卡顿样本不签性能，不擅改阈值/缓存或用热查询代冷端。形成非实现者独立审核包，缺真正独立审阅则状态明确保留，不以作者自审替代。

### 11.6 外部条件和连续推进规则

不能承诺16全清零：SCT05真实拒办/分类源、SCT03工具目录治理是否缺失、真模额度以及真正独立审阅各有条件门。可做部分先做完并留证；缺真实来源不编规则/码，缺治理先提目录增量，额度不足转无模型/Workflow/查询/UI工作，无外部审阅者先交packet。**不因一个门未满足就停止其他独立工作，也不为清零修改判据。**

首次执行即将D1–D5、16行、P161控制及其他Java相关OPEN映射到同一run进度表；本次范围外的80同sid/真实金融交易/Studio/客户Collector等外门单列，不静默漏掉或擅自扩大。只有新安全/协议/真实业务选择才请求裁决；一般小缺陷按已审合同直接RED/GREEN。同一交付门内按文件小提交，但不得每提交一个类便结束交付。

最终回交：源码提交清单、两线manifest/源码与制品证明、逐案子门与剩余条件、P161补签、完整回归/独立审核、原UI及统一观测入口的启停/登录/验证/恢复手册。主仓保持dev-jiuwen，不混其他AI的WIP，不自动推远端。本轮只是审核/计划/提示词更新，未实施这些代码或业务测试。

### 11.7 D1/D2剩余地基的具体施工顺序（1022末次补正）

本节补最短可施工路径，不替换原消费Task4–7，也不授权本轮审核会话实施。分三包交付：**地基/装配→签名可靠纵向链→D3/D4与D5统一验收**。每包先集中列行为RED，再小步GREEN与提交；不再为“需确认Session API”停工，也不先给平台直写一个临时投影。

**包一：受信capture、尝试与确认装配。** 文件责任为R1 `BusinessResultContext`及最小中立capture SPI，R3 `JiuwenCoreAgentHandler`现有protected扩展点，S2真实`JiuwenCoreAgentExtHandler`与既有handler装饰/绑定层，A1 accumulator/registry/两rail/AutoConfiguration，Core身份分配影响面。

1. RED `sameOperationDifferentAttemptsAreRetained`：同operation第1次失败、第2次成功，两条都在；精确重复只一条，相同operation+attempt不同内容冲突；summary不以首条/末条代可信恢复。修累积器operationId单键first-write-wins，外部条目按operation+attempt唯一；内部回调按invocationId+executionOrdinal去重。
2. RED `trustedCaptureSurvivesInvokeAndResume`：受信边界先建/恢复capture，ServeRequest业务槽与Agent rail读同一实例；内部invoke不重置、等待后下一输入保留operation/confirmation且新turn、Task恢复不重跑工具。活跃对象只进程内，中立接口不依赖Core/A1/SQLite，不从JSON/metadata重建，Task仅存受治理DTO/精确关联。保留现有不可变factory兼容。
3. Env已核实：`AgentSessionApi.getEnv(key)`或实际`BaseSession.config().getEnv(key)`；getState不是env。ReAct invoke/stream在BEFORE_INVOKE前已有session。复用ExtHandler现有requestSessionEnvs/super及受控增强；显式session条件加入本请求有效业务capture，不改基类默认false、不依赖OTel enabled，不丢原observability/hosted registrar。
4. RED `productionSingleArgumentRailReturnsThroughServeRequest`：必须走三叶子使用的单参rail而非测试外部sink；stream/non-stream均能从ServeRequest读回冻结投影，缺绑定不new兜底。新模式默认关，缺key/未具备receiver不开放外发；纯旧路径无变化。
5. RED `originalConfirmationIsObservedExactlyOnce`：共享装配真正包装原final确认delegate，不能只在List追加执行rail；一条等待→确认执行一次，另一条等待→取消零执行；operation/等待起点稳定、CONFIRMED不等成功、INTENT_CHANGED不等取消。wrapper与原delegate不重复注册，按真实priority验证；开关关闭后无新采集/投影/可靠外发。
6. RED执行身份与隔离：首attempt复用输入预分配号，真实内核retry在下次attempt的before/body边界换号；同一次before/body/after/保持器一致、跨invoke同ordinal不冲突；barrier并发、反序完成、迟到A/B/A、释放后旧回调和两个用户各自可见结果，测试sink线程安全。不改Core同sid拒绝。
7. 提交后A1/R1/R3/S2/Core定向合批GREEN；记录实际退出、新XML及方法，不重跑33例模型或每子项重打六包。未接Task持久化的两输入恢复子门明确挂D2，D1不提前总签。

**包二：按原Task4→5→6→7打通签名可靠链。** 第一条垂直样本选真实余额成功，但必须从Task冻结→签名A2A→Runtime验真→原根接纳→可靠事件→receiver→API/Replay经过全部边界；其后同包补失败、D6取消、等待、mixed/真实恢复、四种A2A承载和重启。不能把“先最短成功链”理解成绕过签名、根仲裁、owner或写前准入。

- 同包收口R6/S2：真实请求profile绑定终结策略，读已保留的精确执行证据而非可变末端Map；失败被友好改写仍ERROR，成功被rail合成失败不得误报。对实际Tool Span精确断言父链/次数/状态；停用必须非空；stream/force-finish/并发/重复end及S2 dispatch/结果应用都覆盖，源码缺腿不改用手造span。
- receiver与查询/UI先具备再开source外发；真实HTTP四承载、canonical/MAC/绑定、旧协议/UNKNOWN/ACL、并发幂等409和同库重启沿原细则。源关/receiver新旧组合须可回退，不删事实或改变银行结果。
- 业务取消不替运行取消/真实拒办；旧日志/Span旁路PII治理纳入本包，不只看新receipt。

**包三：独立能力和合批验收。** 沿§11.4逐案及原M/P/I、Workflow计划继续，无模型地基修补不阻止独立Workflow编译/定义测试、字典/场景/查询工作。进入业务窗口前统一clean构建/冻结，D5的原UI、观测UI、fresh、性能、P161补签、独立审核和手册一次安排。SCT05真拒办/分类、工具计数目录、额度、真正独立审阅缺条件时交材料清单并保留原状态，不承诺本地必清零。

### 11.8 六点返修后的准确接续，不把试改推断变成新前置

当前审核以过程记录§11为准；原§11.7包一顺序不变，仅补精确断点：

1. 容器修补保留；改`BusinessResultAccumulatorTest.attempt` helper，不能硬编码COMPLETED或将失败码当codeSource。断言真正FAILED/原失败码/TOOL_CODE与COMPLETED/COMPLETED/TOOL_STATUS两条；补真实callback冲突不被finally吞掉后仍称AVAILABLE的控制。
2. 受信carrier与确认sink/完整开关一起接：关闭时仍运行原ConfirmationRail而不装观察wrapper；开启时wrapper观察原delegate，写同一请求/Task capture，不通过ObservationSinks日志让平台恢复。现有预绑定不覆盖小修保留，但缺绑定不new可信状态；生产单参rail从ServeRequest回读。
3. **P5不按AI-3原“先给三个入口加预分配”执行。** 三个生产入口已有next分配，反射组件helper也每次传不同ordinal，但复用ctx且绕过prepared发布。先保存回退前试改diff，记录低级入口参数/ctx槽、before/body/after；首attempt按本次显式ordinal同步槽，内核retry在下一attempt before之前换号。不复用上一调用遗留槽，不删三条组件断言；同轮RealPath4绿反例保留。给RailExecutor最小受控attempt前置扩展时保留旧入口no-op。
4. 与R6/S2真实入口/stream/force-finish/精准Tool Span/隔离合批验证；按原D2纵向链继续，carrier不是“P6做完才做”的尾项。身份测试必须同时覆盖正常prepared生产路径和低级反射入口，不能只取其中三条。

本补正不改变源码祖先/协议/分母，不要求重跑33模型案或每个小提交重冻六包；方法名和测试数不代替业务结果。一般实现小缺陷按已审范围继续，大安全/协议选择才提问。

### 11.9 P5与L-01最新接续：已有装配不重造，retry-before和确认合同一起补

最新审核§12及[执行看板](Jiuwen-Java高码-遗留问题跟踪-1022.md)已纠正根因/归属；看板只是D1–D5的子项，不产生新分母，关闭保留提交/证据。

1. **保留首次复用/开关修补，补真retry时序。** 当前真实prepared+RetryRequest诊断出现before0/body0/after0/before0/body1/after1。身份在每attempt的before之前确定；首次预分配、retry换号、body及after沿用，Core保持/复制/A1/Meter/Span统一完整身份。补真实stream/non-stream时序断言，不仅9+4数量。
2. **确认条目按既有合同，不扩接收枚举。** 复用registry生成的operation/confirmation；CONFIRMED仅元信息待真实工具结果，取消用CANCELLED及CONFIRMATION_STATUS，无资金执行/成功receipt/运行取消；不再自造toolCallId加#confirm、attempt1、CONFIRMATION receiptKind/codeSource。测试失败用TOOL_CODE、成功用COMPLETED/TOOL_STATUS，不用OK。受信capture/Task/env前置依§11.7完成，不能按裸sid补。
3. **P6复用原S2 owner。** 先核OtelAgentHandlerDecorationAutoConfiguration/ExtHandler→OtelRailBinding→SessionFilteredAgentRail→OtelRail→OtelJsonAgentHandler；Core AgentSession已创建Tracer，OtelRail能读AgentSessionApi.getInner().tracer。缺的是受信请求策略及实际生效证据，不是零起点装配。补策略到既有binding，默认no-op/关态仍非空Tool Span；保留原Agent/registrar/hosted生命周期，不在叶子常驻加第二rail/provider。真实classpath/Bean/条件/请求身份和exporter才证明该应用已装，静态类存在不直接签运行。
4. **D2及总队列不漏。** 随后仍Task4→5→6→7；结果应用Tool Span与唯一根结算分开。D3/M/P/I/双栈/CAR11、D4Workflow五案、D5/P161补签/fresh/独立审核/手册均沿原队列；SCT03/05属于94，分别NOT_RUN/FAIL，不能放到P161条件门或一律记FAIL。

没有新增合同选型，不为本次已定位问题再开“Tracer从哪里来”的等待；原有API/实际装配均已给出。只因确有额外协议/安全选择时再提问，其他定向修补直接连续做。源码稳定前不反复重包或跑33例；本轮仍仅审核/计划，不实施上述源码。

### 11.10 八轮后统一接续：地基修正、两入口策略与实链一次闭环

以审核§13为当前事实，不按§11.9旧SHA重做已修部分。下一批在原包一内一次完成下列三段，无须逐方法再次询问；未通过不写D1准出。

1. **身份/受信载体/确认合同RED→GREEN。** attempt-start已让before/body/after读到新号，但Core保持器仍闭包捕获首轮ordinal，改为同attempt身份并测stream/non-stream的真实失败证据及复制。原RailExecutor本来会setRetryAttempt并递增局部attempt，撤“从未变化”结论；清pending不要推进执行次数，钩子不泄露JSON、不超出工具生命周期。capture补原server-only排除、JSON/metadata注入/日志canary控制；中立SPI由受信入口建或恢复，registry/accumulator/profile同源，实际请求session条件支持有效capture且不依赖OTel。缺源不new DEMO兜底。取消引用登记的合法业务attempt，不增资金工具执行计数，不发CONFIRMATION回执；确认元信息接入后续真实操作。失败投影分支也要补，不仅成功链。
2. **沿原S2双入口绑定当前实例/请求策略。** 普通装饰handler仍走旧bind默认false，必须与ExtHandler同验；hosted不得读legacy全局boolean作实例策略。宿主配置可作总门，但不能替代受信profile/原精确requestIdentity。保持原Agent/registrar/父Span/close及旧默认no-op，规则读已保留精确证据，不读友好改写后Map。两实例相反配置、不同系统/profile、并发与解绑后迟到回调一起验证。
3. **三层验证合批。** 先不启动完整Spring，程序化走真实ExtHandler/普通装饰handler公开query/streamQuery及原AgentSessionApi/Tracer/OtelAgentRegistrar/OtelJsonAgentHandler到InMemory exporter；不要手工bind绕开handler漏接。再小型配置上下文核默认/开/关和Bean条件/装饰器；最终原生Boot+手机UI仍在D5。准确匹配Tool Span/parent/count/status/end一次，关闭必须非空且不改变原异常ERROR；友好改写/反向伪失败/流式/force-finish/重试/并发及S2 dispatch/结果应用均有断言。

本地API无需再猜：OtelSdkFactory使用Core扩展的OtelTracerConfig，有三/四参createProvider；bindRequest属于OtelRuntimeSupport。只new SDK provider不等于框架handler已注册。保存同轮真实退出和新XML，之后原Task4→5→6→7及D3–D5队列不变。此补正不增加正式94或39CW编号、不授权本审核会话实施。

### 11.11 合批成果后的Task4→5接续，不以“只剩L03”缩减门

按审核§14及同一看板接续；Core P5采集身份、server-only槽、取消字段与FAILED投影已经修对，不再按§13旧缺陷重做。

1. **先保全恢复结果。** 现存registry/frozen仍只按ordinal；同capture跨两个invocation都从0开始，公开handler组件探针两次真实执行仅留一条。改内部key为invocationId+executionOrdinal，operationId+attempt外层合同不变；恢复不清旧登记，补同id重试/复制/迟到/原确认关联。
2. **同包补真实入口及装配。** A1现三条只是runnerSession后直接Agent调用，补公开query/streamQuery；单开business-result而三观测开关全关、应用自建ExtHandler及hosted需真实工厂接线控制。S2现九条仅普通装饰handler，补实际Ext/hosted，不拿getter代导出。
3. **一次强化Span断言。** retry精准对应第二次结构化失败，不用任一ERROR；保留before force-finish控制并补真实失败后的after force-finish不降级；并发用barrier/Future传播异常、确认退出及释放/迟到隔离，各请求精确Tool Span/父链/count/status；重复end和已有ERROR同验。
4. **继续原Task4→5→6→7。** L03与Task5内部resume同验合理，但先真实RemoteCallOutcome→mapper→应用写RED，不假定Core本地失败证据自然出现。dispatch旧修也补相应测试；签名/Task持久/四承载/唯一根/receiver-first/Replay仍按原合同。恢复结果未保全不冻结正式样本，其他无依赖工作不停。

本批已有日志26/4/63/18与BUILD SUCCESS只作相应模块证据；最终归档XML/实际退出/源指纹。L06 Core完成、L07字段组件完成不等完整D1完成；原94/26、D3–D5及真实条件门不变，不要求重新跑33例模型或逐修补重打六包。

**ac367478/54442e02/e52853a10/f15d83a之后的当前补充（审核§15）：** 上列恢复丢失/公开入口/弱Span断言已有修补，68/23/30/26各保其范围，不再重做。新mapper对旧COMPLETED+error也直接FAILED，先按原79合同补新旧模式/来源及MAC/Task绑定负控；旧decode不等新业务验签，纯旧语义若要全局改另裁决。当前snapshot/restore/resolution只验证内存映射；Task4终态前冻结/持久化、真实存储/重启和四承载必须同包，Task5再证原根接纳与Agent resume。生产缺完整invocation身份受控缺源，不回落空桶。原开放的hosted OTel-off、Task恢复、原确认跨输入/应用Tool Span继续做；这不是新增架构选型，不扩原分母。

### 11.12 执行器中断批已接管，后续回AI-3

本会话已按用户授权收尾四份WIP并补正测试，Runtime `1113ee1c`、platform `2d3c72d` 本地提交，Core/solution不变。RED分别2F/1F；A1全模块70/9XML/exit0，Runtime app727/120XML/exit0（含7条件跳过），详本批验证报告与审核§16。§11.11“先修旧COMPLETED误判/生产空桶”的施工已完成，不反复重做。

**下一包只按已有Task4→5纵向链推进：** 新codec/MAC及受信来源/profile → 终态前Task冻结持久化 → 真实存储重启与四承载 → 原根四接纳与Agent resume → receiver-first/Task6/7。旧error不替代验签、缺新能力不制造根失败、原真实异常独立保留；Task只存治理DTO。hosted OTel-off/原确认跨输入/恢复Span等在原测试门补证，D1仍未准出。

本批不跑原生模型、不重包六SUT、不改变manifest角色源锁；后续源码稳定后统一重建冻结。39CW、94/26/80/229分账及D3–D5不变，没有新增选型待批。

### 11.13 Task4/5签名与真实持久链继续实施（1022，进行中）

用户已再次明确本会话继续，不在§11.12历史“交回AI-3”处停止。原四棵消费检出不变，具体接口及SDK边界以79消费合同§13为准，按以下同一纵链推进：

1. JCS严格输入、独立服务对密钥/轮换、请求与响应MAC；保留基线兼容及缺源/拒收分层。
2. 原执行器冻结状态Message，SDK原TaskStore先持久再分发；真实HTTP/SSE/同步Task/push/查询，以及自有Redis进程重启后回读相同字节，不重跑工具。
3. 原父shadow在dispatch前保存服务端绑定；写失败不发送，恢复/迟到/冲突由同一验证器处理，装饰和hosted不能丢绑定。此项当前仍施工，不由第2项代签。
4. 接原Task5：capture快照/确认关系与部署profile恢复、原根四接纳、结果应用Tool Span及可靠freeze/appendOnce；receiver-first之后才开启Task6/7生产可选对象。

当次原始日志/实际退出/新XML在`tmp/test/jiuwen-task45-1022/`；临时计划、findings和progress可用于中断接续。最终统一fresh、源码提交/私有安装及独立审核后再写整门结论，不每个字段重包六SUT。39CW和正式94均未因本轮定向通过上调。

**1022恢复claim增量（不改变验收口径）：** `RemoteInvocationBatchCoordinator` 的callback应用已用原父shadow Task条件更新，解决两个协调器同时读取旧snapshot后覆盖不同已验签envelope的竞态；同一终态重投不重复提交continuation。根恢复claim持久写在shadow并通过TaskStore CAS互斥，服务端token绑定本次resume request；complete/abort校验owner，complete再以精确Task快照compare-and-delete，避免旧owner延迟删除新claim。共享TaskStore claim RED为41例中1F；后续陈旧删除RED为43例中1F，GREEN为协调器43/43及真实Redis替换/陈旧删除/重启9/9。Runtime app默认fresh full7已结束：126新XML、778 tests、0F/0E、4 skipped、exit0；full6的776/0/0/4仅为前序基线。

**仍OPEN的崩溃边界：** 持久claim落盘后、continuation提交前若进程退出，claim会保持且尚无outbox/租约恢复机制；不可宣称root continuation crash-safe。精确条件删除只保护新owner，不产生恢复投递。需要新增恢复投递与根Task幂等判据后再闭环，并补“claim前崩溃、claim后未提交、执行中恢复、重复投递、终态后重放”门。capture/profile/confirmation关系snapshot-restore、原根Agent恢复Tool Span、可靠freeze/appendOnce仍按79 §3.2/§4.3/§5待实证，任何一项不能由源Task Redis回读代签。证据与具体退出位见同目录`progress.md`及`root-claim-*`日志/XML；本增量不关闭94任何用例。

### 11.14 2026-10-23 T12/H2 隔离闭包收口

- Runtime `ef1b3565`：接通原仲裁 Deferred settlement、EXECUTED_SETTLEMENT_PENDING shadow、原 turn/envelope snapshot、appendOnce 回执校验、COMPLETED CAS 与精确删除；恢复 pending 只重试冻结事件。复审发现的冷恢复仲裁、多 batch shadow 交接、WAITING callback 分支已集中 RED→GREEN。
- Solution `c1559c5c3`：真实自有 Redis + SQLite Outbox 重启 fixture，五故障窗以及 WAITING ACK 丢失、callback 和新外部输入各自断言；clean full 621/0F/0E/4 skipped。
- Platform `ec41034`：真实 HTTP 与独立文件 H2 关闭/重开测试，85/85；重开后 canonical Fact 保持，等价重复 200、异内容 409、坏 token 401、未登记 owner 拒绝且 UNKNOWN 不增。
- Runtime 最终串行 fresh app reactor：811/0F/0E/4 skipped、131新XML、exit0；spec 80/0，common 84/0/2 skipped。被并发改写构建目录污染的中间轮次作废并保留日志，不用于签收。
- 状态边界：本机 Redis 停启与 SQLite/H2 文件重开不证明断电/fsync或跨库事务原子性；source发布、手机UI/模型五态、API/Replay、原生Tool Span、hosted OTel-off与跨输入确认仍分别待验。正式94不变77/3/13/1。
- 完整证据：《Jiuwen-T12与HTTP文件库重开-实施与验收报告-1023》及 `tmp/test/jiuwen-t12-h2-20261023/`。下一纵切片按余额业务签名 A2A→唯一根 appendOnce→receiver/Fact/API/原Replay，不能重建第二个Outbox。

### 11.15 2026-10-24 包B纵切片主体贯通，接续队列刷新

§11.14 末句"下一纵切片"已实施：Runtime `fb233d78`（失败候选/完成护栏/根聚合 verdict/码来源校验四提交）、solution `6a7fde983`、platform receiver/API/原 Replay 已贯通并过跨 JVM 隔离对账（5 输入含真实工具失败；Runtime fresh 828、前端 1014/1014、A1 82/82；桩模型路由不签 94）。详见看板 §十一与 1023 分批指令包B段；本节不重复列证据。

**接续队列（1024收口后刷新）：**

1. ~~**包B收口**~~ **已完成**：四条返修闭合、三树提交、独立审核收口（P0=0）、报告《Jiuwen业务结果纵切片-实施与验收报告-1024》。
2. **包C 六案**（CAR-11、EVT-10/12、SCT-08/14、FE-11 及 SCT-03 指标子门）：按《Jiuwen-包C基线与实施缺口审核-1023》§4 实缺口施工，旧 93 次执行不代新能力；另消 79 §13.13 的 P2×6 挂账（首项：REMOTE_ERROR_CODE 生产者，SCT-04 原生腿前置）。
3. **包D Workflow 五案**：闭包仍未建（closures/ 仅两目录），按 Workflow 计划从三份源祖先干净创建后走 Task-1→8。
4. **包E**：B/C 源码稳定后重建六 SUT（1023 审计 6/6 DIFF）再冻结，跑 DeepAgent 十一案与 Workflow 五图原生窗口；SCT-05 缺真实拒办源仍 FAIL。
5. **包F**：最终 fresh、独立审核、逐案对账与手册。

分账不变：94=77/3/13/1、P161 1/25、80/229 独立；条件门（真实拒办源、工具计数目录 ID、模型额度、独立审阅）单列，不为清零改判据。

### 11.16 2026-10-24 包E收口后的现行总方案与下发提示词

> **独立复核补正：本节下方“包B/C/D全部收口”仅为25cbb6d阶段总结，现以1024总方案§5、79原生图详设§14、原Core/Workflow测试§6及《Jiuwen-1024收口总方案与Workflow实现复核-1024》为准。** Workflow仍需统一OTLP/发布、持久执行正文重投、真实token因果/子run分流、条件分支与输入Replay身份，不能只做WF-04。下一队列W1→W2→W3，C1可独立推进，随后两线冻结与十一案/五图窗口；正式94仍77/3/13/1。

包B/C/D 全部收口、包E 实连+GRF-07 归档回读通过后的**现行总方案**与下一批下发提示词见《Jiuwen-Java高码-收口总方案与下发提示词-1024》：§2.1 WF-04 可落地方案（ReActAgent承载两Workflow工具+env注入真模）与 WF-04-A..E 用例、§2.2 五案回写前置（六SUT冻结）、§3 可复制下发提示词。看板 §11.10a-k 为过程记录断点入口。94 仍 77/3/13/1。
