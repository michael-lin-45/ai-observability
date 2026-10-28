# Jiuwen Java 高码 — 遗留问题跟踪（1022）

**十二轮复审现行见§十二：取消/活动恢复不得预签，M2-R1修复二落点未成立；M4主链有效，正式82/4/7/1不变。**

**1026交接当前：原16项闭5、余11；94=82/4/7/1，EVT06由未跑转原生FAIL。七个收口包、最新源码/制品差异和银行停态，以1026接力计划/测试件为准；原§11阶段记录不覆盖该断点。**

**1025末次五图收口**：GRF-01/05/07/10、SCT-13已正式PASS，94实测82/3/8/1。当前平台fa20815、公共隔离和三元组全文接口完成、六消费SUT已冻结；后续11案与F按1024总方案§5.6，旧§10/§11状态保留历史，不重开已证基础。报告：Jiuwen-Workflow执行发布修复与原生实连-1025 §12。

> **1025现行断点**：继续1024总方案§5.5及《Jiuwen-Workflow执行发布修复与原生实连-1025》。W1/W2/W3源码修复、原手机UI同模型多意图/单余额、平台API/三视图/Replay与GRF-07空命名空间及真实重启回读已有本批证据。消费与Workflow统一平台集成，1024前端测试全绿。匿名公共埋点空归属500的兼容策略待裁决，字段证据值/徽标一致性正在C1定向返修；正式94仍77/3/13/1。下方1022早期树号/OPEN判断保留为过程，不代表当前全部未施工。

> 按最新审核§16、总控§11.12及本页§八接续。**保留状态、解决提交及证据，关闭不删除；旧判断加历史标记。** §七“执行器阻断/代码待验证”为历史，本批已由用户授权接管；不重做Core/槽/字段/恢复键，也不将修补当作Task4/5全通。
> 当前四树ac367478/1113ee1c/e52853a10/2d3c72d。本批Runtime app 727含7条件跳过、A1 70实际退出0；签名/来源正控、真实Task持久化及resume继续OPEN，D1不预签。

## 一、D1 未完成项

### L-01 P6：已有S2请求绑定，新增业务终结策略及实际生效待验（OPEN）

- **现状**：S2 `common/agent-runtime-ext-java/.../middleware/otel/OtelRailBinding.java:111/117`明确注册new OtelRail；ExtHandler和普通handler的自动装饰均有请求bind/close链。Core原生AgentSession构造创建Tracer，OtelRail会拆AgentSessionApi.getInner().tracer；无需先改Runtime构造合同。
- **部分进展**：solution f66fe4eca补boolean重载、配置和deactivate清零，四个静态开关测试只覆盖getter，不等生产装配通过。
- **缺口**：普通装饰handler仍调旧bind固定false；ExtHandler的hosted分支反从全局静态开关取策略。必须核实例/受信请求profile，不能总开关代profile；实际classpath/Bean/身份/注册exporter另验。Core仍读末端可变Map，抗友好/伪失败改写门未过。
- **实施**：复用OtelAgentHandlerDecorationAutoConfiguration或实际ExtHandler→OtelRailBinding→SessionFilteredAgentRail→OtelRail→OtelJsonAgentHandler，受信实例/请求profile绑定策略；普通及hosted同验，不在叶子常驻加第二rail/provider。默认旧行为不变。
- **判据**：实际AgentSessionApi/原生Tracer及注册处理器经stream/non-stream导出精确Tool Span；停用也非空，开启失败ERROR/成功不误报，父链/次数/释放正确。
- **历史作废**：初版“Core/文档之外完全无OtelRail、需在叶子新建生产装配”来自只查Runtime/examples及忽略文件造成的范围遗漏，以审核§12.2为准。

### L-02 P6：流式 / force-finish / 精确 Tool Span / 并发隔离未覆盖

- 现有 3 条生产链用例只覆盖非流式的成功/失败/停用。
- 待补：stream 路径、force-finish 不降级、已有 ERROR 不被覆写、重复 end 只一次、
  精确断言本次 Tool Span 的 identity/parent/次数/status、跨请求隔离。

### L-03 P6：S2 结果应用腿

- dispatch 腿已修（Future 正常完成但 `remoteFailure` 非空时标错）。
- **结果应用腿**未改：应核真实RemoteInvocationBatchMapper/内部resume的应用阶段Tool Span，在end前消费真实受信失败；不能补改已end规划Span。根状态由D2 Task5原仲裁处理，不在P6绕过它直接改根。
- 且 dispatch 改动**只有编译证据**，无单测。

## 二、D2 未开始项

### L-04 受信 capture 通道（ServeRequest → env → rail）

- **部分进展**：bc045ac1新增ServeRequest槽及env put，0b5ce95/d2d5459补env读取和手工BaseSession的isSameAs；尚不是入口端到端。
- **P1**：槽只有transient无JSON/日志排除，现编译类组件探针可序列化/反序列化/进入toString；setter在受查Java源码只有定义，无生产创建。base/Ext/普通装饰handler显式session条件均未因capture开启，SDK关可靠采集不能保证。
- **待办**：中立server-only SPI由受信入口建/恢复，registry/accumulator/profile同源；补JSON/metadata及日志负控；有效capture加入受控session条件并保留super env/registrar。单参生产rail缺绑定不new，内部invoke/等待Task恢复及并发隔离完整验证。
- **注意**：不全局改 `JiuwenCoreAgentHandler.useRequestScopedSession` 的默认false；不是修改BaseSession。该项是D1/D2共同地基，不等待L-01至L-03全部签完才做。

### L-05 三叶子其余 D2 项

A2A 签名 + 统一 codec、Runtime 四条接纳路径、平台 receiver（准入/1.1 能力/幂等 409）、
旧日志脱敏、原 API/Replay 显示 — 全部未开始。

### L-06 P5：before新号已修，但保持器仍记首轮号（OPEN）

- 历史41c2ee1a为before旧号/body新号；743fcf6c已补attempt-start，before/body/after变成0/0/0、1/1/1，成果保留。
- **新实证**：Core采集仍用闭包常量executionOrdinal=ordinal，CURRENT_ORDINAL=1而CAPTURED_ORDINAL=0。补同一次RetryRequest的保持器/复制身份及stream断言，不仅before不重复；原retry计数由执行器负责，不在consume清pending额外推进。

### L-07 确认三元组已改，attempt/回执及恢复仍未准出（OPEN）

- de09c0a的自造ID/三元组已经6bddb7f/d9af451修补；但注册未执行时attemptOf返回0，receiptKind仍CONFIRMATION，现测试没有断言这两字段。
- 复用server registry的operation/confirmation及合法业务attempt，不为取消冒一次工具执行；取消无成功receipt，不扩白名单。CONFIRMED/等待耗时冻结到后续实际成功/失败操作，不能只诊断日志；原确认两次输入/重放/恢复都验。
- d850947字段位置修补保留，但正控制值改为FAILED/原码/TOOL_CODE及COMPLETED/COMPLETED/TOOL_STATUS，不用OK/错误source凑绿。与L-04同包。
- A1真实ok=false目前empty，真实失败投影另补，不能以成功纵切片代全结果消费。

## 三、原案条件门（不阻断其他工作）

### D-01 正式94内的 SCT-05 / SCT-03 条件门

缺真实拒办/分类源的SCT-05保持FAIL；缺工具治理计数等完整子门的SCT-03保持NOT_RUN，不编造规则/ID。两条不是P161专项；P16126独立补签，不相加或误改状态。

## 四、全局余项不能遗漏

| 总控门 | 状态及入口 |
|---|---|
| D3 共用能力 | M/P/I、EVT10/12、THINK/可信交互、8080双栈FE11及CAR11升级仍按总控§11.4/对应合同，不因本表只列D1/D2而消失 |
| D4 Workflow | 独立闭包与五图案仍按已审Workflow计划；未真跑保持NOT_RUN，不借DeepAgent Span推图 |
| D5 交付 | 新制品来源冻结、原生整案、P161独立补签、fresh/性能/回退/独立审核及手册，全部保留原门 |

原正式账本本轮实测94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP；P161未在本轮重签，旧1/25节点只作其原账本记录。这里只列工作，不额外增加用例分母。

## 变更记录

| 日期 | 变更 |
|---|---|
| 2026-10-22 | 建立；登记 L-01..L-05、D-01 |
| 2026-10-22复核 | L01无生产装配作废，补准确S2/Tracer路径；P5未完整准出补L06，新确认合同偏差补L07；纠正94/P161归属并补D3–D5全局引用，关闭项保留证据不删除 |
| 2026-10-22八轮复核 | 按743/bc045/f66/d2d保留进展；L06仍证据旧号，L04增加server-only及真入口缺口，L07补attempt0/非法receipt，L01补普通叶子漏接/hosted全局策略；三层验证及同批接续见总控11.10，不预签原案 |

## 五、1022 本批（§13.2–§13.6）执行结果

本节保留AI-3本批报告快照；下列CLOSED是其当时判断，**独立复核以§六为准**。测试8条随后补为9条，最终合批18；不是仅凭修改本表就把旧8改作新9通过。

> 四树新提交：core `76b10914`、runtime `a8937fca`、solution `0b6ade25e`、platform `3c9086a`，均 0 dirty。
> 证据日志在闭包 `evidence/`：`p5-core-test.log`、`p5-core-regression.log`、`r1-capture-test.log`、`a1-test2.log`、`s2-real-test2.log`、`s2-profile-test.log`、`s2-assembly-test2.log`、`s2-final-batch.log`。

| 项 | 本批结论 | 关键证据 |
|---|---|---|
| L-06 P5 身份 | **CLOSED**：body/采集/复制读本轮已发布序号；清 pending 不自增 attempt；钩子限工具生命周期且不进序列化 | 新类 3 条（stream/non-stream/序列化）；证据序号=1 且 before/after=0,1；Core 证据回归 26/26 绿 |
| L-04 受信 capture | **CLOSED（D1 范围）**：中立 SPI + 受信工厂；槽补 JSON/toString/equals 排除；入口创建/恢复并强制请求级 session（不看 OTel）；rail 单参回读，缺绑定不 new | runtime 4/4；A1 真实 handler→session→单参 rail→请求回读 3/3（stream/non-stream/无工厂） |
| L-07 确认与失败 | **CLOSED**：登记即第 1 次尝试（不冒执行计数）；取消无 CONFIRMATION 回执；CONFIRMED/等待随真实结果带出；真实 ok=false 投影 FAILED/TOOL_CODE | A1 63/63 绿（原 55 + 8） |
| L-01 双入口策略 | **CLOSED**：普通装饰 handler 改用实例 profile（不再走旧四参 false）；hosted 按实例 profile，不读全局静态；宿主总门仅作 AND；装饰继承 capture 工厂 | 实例策略 6/6；配置上下文 3/3（默认/开/关）；真实 handler→exporter 8/8 |
| L-02 Span 覆盖 | **CLOSED**：stream/non-stream、开关、友好改写、伪失败、force-finish、重试、两实例相反配置并发，均断言精确 Tool Span 身份/父链/次数/状态；关闭态非空 | 真实链路 8/8；M2 起全程未手工 bind |
| L-03 结果应用腿 | **仍 OPEN（D1 唯一剩余）**：dispatch 腿沿用旧修；应用腿现由“保留证据”规则自然覆盖真实工具出口，但**尚无 Task5 resume 链上的真实验证**，不预签 | 需 Task5 恢复链样本后再签 |

**D1 判定：未准出。** 五项地基与合同已按 §13.2–§13.6 完成并有真实链路证据；仅 L-03 的结果应用腿缺 resume 链验证，按“正式用例只凭完整证据改状态”保留未签。下一步按总控 §11.10 接 Task4→5（L-03 随 Task5 补签）。

## 六、1022 本批独立复核后的当前状态

| 项 | 当前结论 | 下一步/保留成果 |
|---|---|---|
| L-06 | Core修补完成 | probe实际CURRENT=CAPTURED=1，首/重试before/body/after与retry计数一致，26回归日志保留；A1恢复键问题归L04，不倒回Core重修 |
| L-04 | PARTIAL，恢复及公开入口仍OPEN | 中立SPI/槽安全/请求session/单参rail已有；同capture恢复两次公开query真实执行仅保留一条，须完整invocationId+ordinal。现3条测试只runnerSession后直接Agent调用；补公开入口及三观测关态独立装配 |
| L-07 | 字段/失败投影组件完成，恢复门在D2 | attempt/空回执/CONFIRMED/FAILED分支认可；原确认跨输入等待与执行/恢复仍需真实轨，不用测试DecisionRail代银行原轨 |
| L-01 | PARTIAL，Ext/hosted实链仍OPEN | 普通装饰handler漏传已修、实例策略存在；9条导出只普通handler，6条实例测试主要getter；补Ext/hosted公开入口和实际装配。宿主AND总门不等完全不读静态 |
| L-02 | OPEN，已有流式等部分成果保留 | retry任一ERROR会被首轮异常满足；before跳过body不代失败后force-finish；并发需barrier/异常汇总/退出及释放控制；按审核14.4一次补强 |
| L-03 | OPEN，随Task5验证合理 | 不假定“保留证据自然覆盖”；真实RemoteCallOutcome→mapper→resume先RED，dispatch旧修也补相应导出证据；根仲裁不另造 |

下一批按总控11.11合并以上补门及原Task4→5，不逐方法停问，也不因编号先后互等。之后receiver-first及Task6/7、D3–D5继续；正式94不因这些模块计数变化。详审核§14；本次组件探针非原生整案或完整fresh。

## 七、1022 第二批（Task4→5 接续，审核§14/总控§11.11）

> 四树新提交：core `ac367478`、runtime `bb2de6ca`+`54442e02`、solution `e52853a10`、platform `f15d83a`，均 0 dirty。
> 证据：`a1-test3.log`(68)、`s2-batch3.log`(23=12+6+5)、`l03-red.log`(1 FAIL)、`l03-green2.log`(29)、`p5-core-regression2.log`。

| 项 | 结论 | 证据/边界 |
|---|---|---|
| L-04 恢复身份 | **部分完成**：registry/frozen 改为 `invocationId\|ordinal`，业务合同仍 operationId+attempt；同 capture 跨两次 invoke（各自 ordinal 从 0）两条都保留 | 公开 query/streamQuery 回读 2 条；无工厂不造 capture；registry 4 条 |
| L-04 装配 | **部分完成**：单开 `bank.business-result`、三观测开关全关时，handler 不被装饰但仍拿到受信工厂；应用自建 handler 同 BPP 接线 | 配置上下文 2 条（开/关）；hosted OTel-off 的真实装配路径未验，保留 OPEN |
| L-01 双入口导出 | **部分完成**：普通装饰 handler 之外，真实 `JiuwenCoreAgentExtHandler` 与 hosted ExtHandler 公开 query 均导出精确 ERROR Tool Span | 真实链路 12 条；hosted OTel-off 组合仍未签 |
| L-02 Span 断言 | **基本完成**：retry 用 outputs 中的 REMOTE_UNAVAILABLE 精确锁定第二次结构化失败 Span；真实失败后 after force-finish 仍 ERROR 且单 Span；barrier+Future 并发、异常传播、线程退出、每请求 1 Span 与父链 | 重复 end 未新增断言，沿用既有判据，故不整项 CLOSED |
| L-03 结果应用 | **部分完成（mapper 腿已 RED→GREEN）**：`COMPLETED` 终态携带受信 failure descriptor 原被当成功；RED 实测 `expected FAILED but was COMPLETED`，修后 mapper 29/29 | 真实 `RemoteCallOutcome→mapper` 已证；`snapshot→restore→resume` 结果仍为 ok=false/原码/remoteError（30/30）；Agent 侧 resume 的 Tool Span 仍须 Task5 链补签，不假定自然覆盖 |
| L-06 P5 | **完成**（沿用 76b10914） | Core 回归 26/26 |
| L-07 确认 | **字段/组件完成**；原确认跨输入恢复门归 D2 | 不随本批关闭 |

**判定：五项不全部关闭，D1 仍未准出。** 剩余：L-03 的 resume 阶段 Tool Span、L-04 的 Task 恢复完整身份、L-01 的 hosted OTel-off 真实装配；L-07 跨输入恢复属 D2。下一步按 §11.11 进 Task4 统一 codec/签名、Task5 Task 持久化与唯一根结算，receiver-first 后接 Task6/7。

### 本批复核补充（审核§15，当前）

- 恢复probe实际两次公开handler执行/两条保留，原A1漏结果已修；68/23/30/26日志及L03预期RED已核，保留进展。
- **L03来源/兼容门OPEN**：callbackOutcome/client仍可把旧error metadata解码成remoteFailure；无新扩展的COMPLETED Task实测被新mapper改FAILED。旧decode不等新业务验签，补能力/来源/旧模式负控，不默认改变纯旧语义；真实传输/原失败独立保留。
- “mapper持久化腿已证”改称“内存snapshot/restore/resolution映射通过”；真实TaskStore写入/进程重启、四承载同字节和Agent resume仍待。终态前冻结/持久化是原Task4门，不待四承载先签后再补。
- 当前开放为L01/L03/L04/L07四项，而非三项；L02重复end等原未证子门仍留原测试件。按原Task4→5→receiver-first/Task6/7继续，不扩大分母或重做地基；缺invocation生产不回落空桶。

### 本批处置（§15.2–§15.3，代码已改、待验证）

| 处置 | 内容 | 状态 |
|---|---|---|
| 回退过宽规则 | `RemoteInvocationBatchMapper.applyOutcome` 的 `COMPLETED + 任意 remoteFailure → FAILED` 已回退；纯旧 COMPLETED 保持原语义，旧 `openjiuwen.error` 描述符不被消费成新业务失败 | 已改，待编译 |
| 负控 | 原 `completedStateWithTrustedFailureDescriptorIsStillFailure` 改为 `legacyCompletedErrorMetadataKeepsCompletedSemantics`：COMPLETED、`member.remoteFailure=null`、结果仍为原字符串 | 已改，待跑 |
| 原失败独立 | `restoredBatchKeepsRealFailureForResume` 改用真实 `TASK_STATE_FAILED` 终态，只证明快照/恢复映射不丢失败 | 已改，待跑 |
| 完整身份收紧 | A1 生产路径缺 `invocationId` 时受控跳过，不再用空串 legacy 桶；`BankConfirmationContractTest` 改显式 sink 走组件重载 | 已改，待跑 |
| 口径 | snapshot/restore 只称“映射通过”，不签磁盘 Task 持久化/重启/Agent resume | 已改文档 |

**阻塞：本批未能编译、跑测、提交。** 会话内 Bash / PowerShell / Grep 全部返回 `SandboxError 0xFFFFF826`（center 规则快照不可用，fail-closed），命令执行与 git 均不可用。上述改动仅经静态核对，恢复执行器后必须先跑：`RemoteInvocationBatchMapperTest`（30 条应全部转绿，负控为 COMPLETED）、A1 全量（68），再提交四树。

**下一步（执行器恢复后）**：统一 codec/MAC 与来源 profile → 终态前 Task 冻结持久化、真实存储重启、四承载 → 原根结算 + Agent resume → receiver-first 及 Task6/7 事实/API/Replay。新来源正控（签名/绑定/版本）在 codec 落地后才可写，不能拿旧 metadata 代签。

## 八、1022 中断批接管收尾（当前）

§七最后“代码已改、待验证/未提交/执行器阻断”为历史：本批保留其WIP完成修补与测试，本地提交Runtime `1113ee1c`、platform `2d3c72d`；Core/solution未改。

| 项目 | 结论 | 证据及后续 |
|---|---|---|
| 纯旧COMPLETED误判 | 本批CLOSED | 真实callback旧metadata负控及原FAILED/等待/异常控制；RED2F→Runtime app727含7跳过，exit0 |
| 缺invocation生产兜底 | 本批CLOSED | RED1F→A1全量70，exit0；拒绝不消费attempt；补齐后首条1、重复不增 |
| 确认测试空sink | 本批CLOSED | 保持生产单参rail，调用内核分配器后同capture回读；不以测试重载放宽生产 |
| 新来源/MAC/profile正控 | OPEN，Task4 | 本批未实现；旧decoder不等验签，未验真metadata负控不代密码学验证 |
| Task持久/四承载/唯一根/Agent resume | OPEN，Task4/5 | 内存映射仍不代真实存储重启，结果应用Tool Span按原链补证 |
| L01/L03/L04/L07及L02原子门 | 保留原OPEN范围 | hosted OTel-off、结果应用Span、Task完整身份、原确认跨输入、重复end等按原测试件，不随本批关闭 |

原始日志/XML/退出位于 `tmp/test/jiuwen-consumer-takeover-1022/`；正式报告为《Jiuwen-Task4前置兼容与身份修补-验证报告-1022》。没有重新跑33模型、启停服务或改共享库，94仍77/3/13/1。后续按Task4→5→receiver-first/Task6/7交回AI-3，不重复修本批。

## 九、1022 Task4/5继续实施（进行中）

§八“交回AI-3”为当时交接建议；用户后续已授权本会话继续实际施工。原地基不重做，正式94仍77/3/13/1，不据以下组件或集成数关闭原生案。

| 子门 | 当前状态 | 证据边界/后续 |
|---|---|---|
| JCS/MAC/服务对及冻结 | 定向已绿，完整fresh待做 | 独立黄金HMAC、轮换/吊销、重复/冲突、可选null、SDK包装及不可变快照；保留失败日志 |
| 源端原Task四承载与Redis重启 | 定向真实集成已绿 | 原HTTP/SSE/查询、官方SDK流/非流、真实push接收时Redis已有同快照；Redis进程及应用上下文重建不重跑工具，不冒完整JVM崩溃恢复 |
| 父shadow当前绑定及恢复 | 部分实施，真实Redis定向通过；Runtime app fresh full7通过 | binding先持久再dispatch，失败零dispatch；callback同TaskStore条件更新，冲突签名不能覆盖已冻结结果；complete用精确快照compare-and-delete阻止旧owner删除新claim；fresh full7为126新XML/778 tests/0F/0E/4 skipped/exit0，但不签根崩溃恢复 |
| 原根恢复claim | 部分实施，crash recovery仍OPEN | READY_TO_RESUME claim持久在父shadow并CAS互斥；Redis重启后新协调器不重复claim，owner abort才释放，complete以精确Task快照条件删除。claim落盘到continuation提交之间若进程退出仍可能卡住，未实现outbox/租约恢复 |
| 原根四接纳/Agent resume/确认恢复 | OPEN，Task5 | Source Task回读和root claim互斥不能代原根实际恢复；capture/profile/confirmation snapshot-restore、Tool Span、可靠freeze/appendOnce及hosted OTel-off仍逐项验 |
| receiver/API/Replay及原生案 | OPEN，后续Task6–9 | 先receiver后source灰度；共享历史库与正式分母不变 |

当前日志、JSON退出、精选新XML及断点统一在`tmp/test/jiuwen-task45-1022/`；最终报告后回填精确提交和整包结论，不用临时WIP SHA冻结六包。

### 1022 TaskStore callback/root-claim增量

- RED：`root-claim-shared-store-red-1022`，41 tests、1 failure；两协调器共享TaskStore时都成功claim同一READY_TO_RESUME根任务。
- GREEN：`root-claim-redis-final-1022`，54 tests、0 failure/error/skip、exit 0；包括真实Redis进程重启后阻止第二协调器重复claim、无token abort无效、owner abort后允许重试。
- stale-owner delete RED：`resume-delete-race-red-1022`，43 tests中1F，复现旧owner延迟complete删除replacement claim；GREEN `resume-delete-race-green-1022`协调器43/43，真实Redis `resume-delete-redis-green2-1022` 9/9，覆盖精确快照删除、旧快照不能删replacement及重启后的存留。
- `runtime-app-fresh-full7-1022`为包含compare-and-delete修复的干净全量，exit 0、126新XML、778 tests/0F/0E/4 skipped；full6 776 tests及full5 774 tests均只作前序基线。
- 崩溃后续跑未闭合：持久claim和continuation调用不是事务，暂无outbox/lease/fencing或根执行幂等恢复。capture/profile/confirmation恢复及Agent resume Tool Span、freeze/appendOnce同为OPEN；正式94仍77/3/13/1。

## 十、1022 Task4/5交接续跑（进行中）

- **WIP保全**：交接四树 core `ac367478` / runtime `1113ee1c` / solution `e52853a10` / platform `2d3c72d`；runtime 32项（7个新主类+测试）、solution 2项均原样保留，先备份 `evidence/wip-1022/`（tracked patch + untracked tar）再审核，未清理、未重检出。
- **复核并提交**：runtime `8cc81064`（JCS/HMAC/服务对、源Task四承载、父shadow绑定、claim CAS+精确删除、early callback合并+配套测试）、solution `0361dd3fb`（装饰器转发 binding）；core/platform 未改。定向 `wip-verify-6`：91 tests / 0F / 0E / 12 skipped / exit0；solution 12/12 / 0F0E。12 skipped 为 Redis/外部依赖门，**不替代 full7 真实 Redis 证据**，也不据此新增原案 PASS。
- **① 根续跑恢复设计（先行）**：新增 `docs/plans/Jiuwen-Task5根续跑可恢复投递与幂等设计-1022.md` §1–§13。要点：记录与 claim 一次 CAS 写入父 shadow；`continuationId=parentTaskId:batchId`；租约+attempt/owner 围栏；四崩溃窗口；T5-R1..R12 故障用例；WORKING 不自动重跑、ABANDONED 保留 claim、仅超时清 claim 不构成恢复。
- **① 增量 1（已提交 runtime `50954ec5`）**：`ResumeContinuation` 记录/状态机、claim+记录原子写入、`beginContinuationDelivery` 在 stream/non-stream 入口前强制 PENDING→IN_FLIGHT、orphan claim 只告警不清理；abort 删记录、完成保留 COMPLETED 到 shadow 删除。测试 `ResumeContinuationTest` 4/4、协调器 45/45、orchestrator 恢复链 35/35。
- **① 增量 2（已提交 runtime `db86b490`）**：有界扫描+单条恢复；PENDING 首次投递沿用原 token，过期 IN_FLIGHT 以 attempt+1 接管；终态父 Task 只收尾、WORKING 不重投且超时 ABANDONED 保留 claim、COMPLETED 记录只删 shadow；完成前先冻结记录；可选 30s 扫描。恢复链 88/88（clean test）。
- **② capture 持久化（已提交 runtime `25201d47`、platform `1010848`）**：ServeRequest server-only 快照槽、SPI 默认 snapshot/restore、handler 经受信工厂恢复、batch 快照携带 capture；registry 不持久化 nanoTime、profile 只从部署注入。快照 2/2、A1 72/72、batch/mapper/resume 114/114。
- **RV-F01~F05 整改（runtime `ca157d20`/`86b455a7`/`de7967c4`，platform `e6462a7`）**：恢复请求走 server-only admission 不再二次 claim；陈旧 owner 先校验后写；恢复只认本 agent shadow+父 Task+context+batch；resume builder 与 batch 快照保留 capture/快照，restore 失败不新建空 capture；快照/admission 排除 JSON/toString/equals；快照加 version/白名单/重复拒绝/long 等待。测试：119（协调器/恢复/mapper）、spec 5、A1 73。
- **RV-F01 二轮真修（runtime `1da0d2fb`）**：恢复器自产 `remoteToolResults`，builder 转交 admission；生产恢复器贯穿公开 query/stream，Agent 恰好一次。**RV-T03** 入口前重校验，陈旧 admission Agent 0 次。
- **RV-T11 根子项（runtime `34531ffc`）**：真实 Redis 停启后重建根恢复器，shadow/capture 回读并经公开入口执行一次；Redis CAS 改短锁+语义比较。源 Task 3/3 + 根重启 1/1。
- **RV-F08（P1，已修 runtime `355937fe`/`efc1bd8e`）**：短锁替代原子 CAS 会让旧快照覆盖并发 save。现改为缓存 get 返回的**原始字节**，CAS/删除由原 Lua 脚本比较这些字节；双 store 真实 Redis 测试覆盖 CAS对save、CAS对CAS、删除对save。6/6 Redis 测试通过。跨 store 兜底已改为单次 GET：同一份 raw 解析校验并交 Lua。
- **RV-T03（已补 runtime `355937fe`/`efc1bd8e`）**：continuation 新增 EXECUTING，Agent 前原子认领；一旦 EXECUTING，租约过期不接管不重投，超时 ABANDONED 保留 claim；测试证明过期租约无法接管执行中记录；EXECUTING 不再直接放行，CAS 写入一次性 executionId，第二协调器同身份取不到许可。
- **RV-T11 根子项（`464f5d09`）**：真实 Redis 重启携带非空 operation/confirmation/frozen/accumulator，经公开入口执行一次。原确认跨输入、真实 Agent Tool Span、hosted OTel-off 仍 OPEN。
- **RV-T12 PARTIAL（回执链路已通，收尾门未接）**：runtime `69710560` + solution `ea3518a56` 已实现 `finishDurably` 返回 `appendOnce` 的 eventId/sequence，`RootInputInvocation` 写入 server-only 回执；1/1 + 13/13。**仍缺**：coordinator 以回执为 COMPLETED/删 shadow 前提、completeResume 移到 finish 之后、冻结/append/ACK/COMPLETED/删 shadow 五故障位。不签 PASS。
- **本轮实测**：Runtime app fresh `runtime-fresh-full-rv9` exit0、801 tests、0F/0E、4 skipped；源 Task 真实 Redis 重启 3/3；四树干净 core `ac367478`/runtime `efc1bd8e`/solution `ea3518a56`/platform `e6462a7`。
- **同步**：00 索引 §1/§6、79 §13.10、看板 §十；正式 94 仍 77/3/13/1。
- **下一步**：按 T5-R1/R9 结构 RED → 记录 codec/shadow CAS → 投递状态机 → 恢复器与负控；② capture/profile/confirmation 恢复；③ 原根四接纳/Agent resume/freeze/appendOnce；④ receiver-first 与 Task6/7。


- **包B receiver-first 基线（2026-10-23）**：platform backend `SessionInputTurnContractTest`/`SessionReplaySemanticsTest`/`SessionEventIngestServiceTest` **59/59 绿**（在线补依赖后 `b-receiver-baseline-online.log`），覆盖 schema 版本隔离、eventId 幂等、同 ID 冲突、Replay 语义。**纵切片未接**：真实余额→签名A2A→唯一根 freeze/appendOnce→Outbox→平台事实→API→原 Replay 仍 NOT_RUN；其唯一根结算依赖包A T12（回执/原 turn/清理门未完成），标 **BLOCKED（依赖A-T12）**。源 Task 签名 A2A 四承载 3/3 已在前轮通过。

- **包C 基线核验（2026-10-23，已按审核 C-R01~R04 纠正）**：三批执行共 **98 次**，`LegacyMetricDualRunAcceptanceTest` 5 条重复，去重 **93 条**；均为旧组件回归，不构成本轮新能力。**CAR-11 仍 NOT_RUN**：`MetricCatalogContentDiff/ReleaseGate/Semantics` 是指标目录治理，不是 Jiuwen 业务载体整目录升级，不能作 CAR-11 依据。**EVT-10/12 仍缺源端验证**：平台 Span 投影只证读侧，LegacyDualRun 是旧/新 parser 差分，不是 Jiuwen tracerotel 与原生 Meter 两路源产出。**SCT-03/漏斗**：ToolStats mock 统计与 emptyWindow 不能代真实工具边界/卡片漏斗。M/P/I 实际缺口见《Jiuwen-包C基线与实施缺口审核-1023》§4。

- **包E 冻结前审计（2026-10-23，未启服务、未重建SUT）**：现有 `baseline/sut-manifest.json` 结构校验 PASS（6/6、6 distinct paths；`validate_sut_manifest.py --role baseline`），但 manifest 记录 Core `0a57fff1…`（0.1.16 基线），当前本线 Core 为 `0319839790…`（0.1.17-obs-tool-result-1）；六个既有 fat jar 的内嵌 Core 全部 `0a57fff1…`，与当前 Core **6/6 DIFF**（`evidence/sut-manifest-current-audit.json`，退出1）。因此**不能冻结、不能当作实际运行制品**。E 标 **BLOCKED（源码未稳定：A-T12/B/C 未闭环 + 六 SUT 需重建）**；原手机UI、观测台、8080 双栈、十一案、五图均未启动。

- **包B 新接收能力（platform `e2b7500`）**：新增 `BusinessResultProjectionValidator`，嵌套 `business_result` 仅在 input schema 1.1 接纳；AVAILABLE 要求 scope+至少一条带 codeSource 的操作，WAITING_SOURCE 要求受控 reason 且零操作；未知字段/>20 操作/receipt 深度>4/节点>256/字符串>512 拒绝。validator 4/4 + P161 契约 59/59。**未接**：API/UI/原 Replay 消费、source 开启、真实纵切片；T12 仍 PARTIAL。

- **BR-R01~04 修正（platform `6320db0`）**：wire 改为 `schema_version=1`+snake_case+外层 `business_result_state/reason`；16 条、24KiB 对象、64KiB 事件、id128/code64；操作完整性与 `(operation_id,attempt)` 唯一；WAITING_SOURCE 允许已验证部分结果；receipt 白名单+有限数；嵌套递归脱敏与十进制规范化。validator 7/7、旧兼容 66/66。**未做**：真实 HTTP 摄入/Fact 重读/幂等409/UNKNOWN零新增/ACL；T12、API、Replay、source 均未接。

### 2026-10-23 本会话接手包：T12 结算与 HTTP 文件 H2

| 门 | 当前结果 | 仍未签的边界 |
|---|---|---|
| A-T12 根结算 | **实现并通过隔离集成回归**：Runtime `ef1b3565`；冻结 envelope/原 turn 与 owner 绑定在原 shadow；appendOnce 回执后才 COMPLETED/精确删除；恢复只重试相同事件 | 未冻结前不承诺零丢失；不声称 TaskStore 与 Outbox 原子提交，也不证明突然断电/磁盘 fsync |
| Deferred / 多 batch / WAITING | 冷恢复仲裁、同输入多批 CAS 交接、WAITING 保存/ACK 丢失恢复、callback 沿用旧 turn、新输入新 turn均进入生产公开入口测试 | 正式银行 UI 与真实模型交互仍待原生整链 |
| T12 故障注入 | 自有 Redis 与 SQLite Outbox 重建对象，五个窗口逐一恢复；Solution `c1559c5c3`，clean full 621 tests/0F/0E/4 skipped | 这是组件/集成证据，不修改正式 94 状态 |
| HTTP + 文件 H2 | Platform `ec41034`，真实 HTTP 两个应用上下文关闭/重开同一独立文件，85/85；Fact、200幂等、409冲突、401、未登记拒绝、UNKNOWN 0 | 不代表所有 API/ACL/旧协议矩阵、平台 UI/Replay 或源端发布 |
| Runtime 回归 | `ef1b3565` clean serial full：app 811 tests/0F/0E/4 skipped；spec 80；common 84/2 skipped；Maven exit 0 | skipped 不计通过；各套件范围见验收报告 |
| 正式 94 | **仍为 77/3/13/1** | SCT-04/05/06 仍 FAIL；13 NOT_RUN 仍在原生整案逐条通过前保持原状态 |

证据与具体测试时间戳见《Jiuwen-T12与HTTP文件库重开-实施与验收报告-1023》，原始日志位于 `tmp/test/jiuwen-t12-h2-20261023/`。下一步是把此闭包接到余额业务签名 A2A→唯一根结算→平台事实/API/Replay 纵切片，再按各案补 Tool Span、hosted OTel-off、跨输入确认及手机 UI；六 SUT 制品要按当前提交重建后才能冻结。

## 十一、2026-10-24 包B业务结果纵切片：主体已通，剩审核返修与收口（当前）

> **1024独立复核最新指针：** 本节后续“包C/D全部建成、只剩WF-04、GRF-01/05判据齐”按新复核收窄。已登记RV24-01..08，详《Jiuwen-1024收口总方案与Workflow实现复核-1024》：Workflow OTLP开启绕过图发布、journal无执行正文不能恢复、相邻列表造前驱及父子混run、条件/风险分支缺失、输入session/turn/trace与可靠Replay未接；这些仍OPEN。W1/W2优先、W3随后，C1未完生产接线/原生门继续；按1024总方案§5和原测试§6准出。已有成功路径、T12、纵切片及GRF-07归档证据保留；正式94复算77/3/13/1。

> 覆盖上方 §十"包B receiver-first 基线"中"纵切片未接、BLOCKED 依赖A-T12"的旧状态；T12 已于 1023 收口，纵切片主体已于本批贯通。**上一节末句"下一步是接到纵切片"自本节起视为已完成入口。**

### 11.1 已完成（含未提交部分）

- **Runtime 4 提交**：`3161c4a2`（中立失败候选 SPI/隔离护栏）、`3cdab5f8`（受信批量结果携带+handler 完成护栏：阻塞/流式 A2A 不再把真实失败签成 COMPLETED）、`7731ffe9`（验真结果聚合进唯一根结算与 A2A verdict，含多批次保留与恢复去重）、`fb233d78`（业务码来源 provenance 与 required 回执语义校验）。
- **Solution 1 提交**：`6a7fde983`（治理业务投影编码进原 durable input settlement；pom 增 `business-result:0.1.2` 依赖在途未提交）。
- **Platform 21 文件在途未提交**：receiver validator 扩展、`SessionService` businessResult 查询 API、前端 `normalizers/SessionReplay/SessionDetailModal` 消费与新增 `SessionBusinessResult.jsx`、新测试（语义契约/查询/HTTP 源）；adapter `business-result` 增 `BankBusinessSettlementPolicy` 及配套。
- **本批修复的缺陷**：成功余额缺数值、确认取消码可混成成功码、配置开关未接工厂（A1 校验/接线 40/40）；四条根结算路径（阻塞 A2A、流式 A2A、普通、延迟）真实失败被签 COMPLETED；A1 summary"实际成功重试返回空"；部分结果夹具缺成功回执。
- **跨 JVM 真实对账（VSL-07 确定性腿）**：5 输入（流/非流成功、流/非流真实工具失败、旧叶子缺扩展）经真实 ReActAgent 公开 handler、真实 SDK loopback HTTP/SSE、签名服务对、原 `A2AEnabledServeOrchestrator` 根、真实 SQLite Outbox+ACK、独立后端 JVM 真实 HTTP 摄入文件 H2、cookie/CSRF 授权与拒权 viewer、复合 API；关闭重开事实守恒、幂等重投、UNKNOWN 零新增。**模型路由为确定性桩**，不签任何 94 原案。
- **回归**：Runtime 完整 fresh 828 tests/0F/0E/4 skipped（首跑 1 例线程容量超时失败记录保留，重跑全绿）；前端全量 116 files/1014 tests+build exit0；A1 全模块 82/82；S2 全模块 632/0F/0E/7 skipped（**条件重启测试仍需显式补跑**，skip 不计通过）。
- 证据：`tmp/test/jiuwen-business-result-20261023/`（progress/findings/source-vertical/`vertical-http-full.log` 等）。

### 11.2 审核返修（四条，已全部闭合；终态见《Jiuwen业务结果纵切片-实施与验收报告-1024》）

| 项 | 现象 | 终态 |
|---|---|---|
| 坏 MAC 真实传输对账（第六条跨进程） | 旧证据中代理 404、叶子零执行——真根因是 SDK 剥尾斜杠 POST `/a2a` 而代理只注册 `/a2a/`（此前"漏转认证头"定性不成立，头转发一并修复保真） | **CLOSED**：`dc29e7e` 双上下文+全头转发；6/6 场景闭合，叶子 6 次真实执行、MAC 真实篡改、`SIGNATURE_INVALID` 落账 |
| 快照恢复后等待原因退化 | 恢复后丢失 `SIGNATURE_INVALID` 退化为通用原因 | **CLOSED**：`abf94966` verdict 持久化+服务端工厂重建 |
| 独立受信本地失败被丢弃 | 缺 remote member 时失败候选被丢 | **CLOSED 并经审核 P1-1 推广**：`c29dac87`——远端拒绝/隔离/合并冲突均不压制本地受信失败候选，合并冲突退 local-only |
| 授权查询数值保型 | 已治理大数值余额被二次遮罩成字符串 | **CLOSED**：`dc29e7e` 查询透传已治理事实，Number 保型 |

### 11.3 收口结果（2026-10-24 完成）

1. 四条返修 GREEN + 定向回归 ✓；S2 条件重启带 Redis 3/3 ✓。
2. 提交完成：runtime `abf94966`+`c29dac87`、solution `e18e4fe90`、platform `dc29e7e`（21 文件）；四树 0 dirty。
3. 独立整包审核已收口：P0=0，P1-1 已修，P2-3 已对齐，余 6 项挂账 79 §13.13。
4. 报告已出：《Jiuwen业务结果纵切片-实施与验收报告-1024》。
5. 终态回归：spec 87/87、app 全量（Redis）829/0F/0E/4、adapter 83/0F/0E/1 门控跳过、backend 选组+跨进程 87/87、前端 1015/1015+build。正式 94 复算 77/3/13/1 不变。

### 11.5 增量：P2-1（REMOTE_ERROR_CODE 生产者）已消（1024 同日）

runtime `3a76e138` + platform `c82644f`：`BusinessResultCapture` 可选 `scope()`（老 capture 不变）；传输失败成员（FAILED+REMOTE_*+已登记操作）合成 `REMOTE_ERROR_CODE` 操作，required 远端失败不再友好 COMPLETED；无 scope 部署保持 NO_EXTENSION（负控）。纵切片第七场景 `source-transport-down`（死端口=运行期停用）：事件 FAILED、合成操作经根结算/Outbox/HTTP/H2 重开/授权 API，叶子零执行、UNKNOWN 零增、7 事实守恒。app 全量（Redis）831/0F/0E/4、adapter 84/0F/0E、backend 选组 87/87。79 §13.13 挂账第 1 条已划销；SCT-04 原生腿（真实停服窗口+真模）仍留包E。

### 11.6 包C·M线确定性核心落地（1024）

platform `acd1da8`+`379efac`：`NativeExecutionMeter` SPI（beginLlm/toolExecuted/exporting）、无状态 rail 绑内核真实钩子（invocationId+ordinal 幂等、取消未执行不计数、LLM 恰好一次/异常 FAILED、不伪造 firstOutput）、`OtelNativeExecutionMeter`（`bank.jiuwen.llm.execution.duration` RUN-005 桶 + `bank.jiuwen.tool.execution.count` 无属性待目录治理；采样 0 不关闭；SDK 关经 exporting() 如实上报）、默认关装配 `bank.native-execution-meter.enabled`。`NativeExecutionMeterTest` 5/5、adapter 全量 89/0F/0E/1 门控跳过。**未完成**：~~语义映射登记~~（已登记 RUN-005，platform `caa60d2`，含唯一 owner 口径与工具计数不登记负控）、工具计数目录门（SC-06）、EVT-12 双跑差分腿、原生窗口采证；SCT-03 指标子门不签。

### 11.7 包C·P线（SCT-08 THINK 安全摘要）确定性纵切落地（1024）

solution `1e576606a` + platform `aac09cd`：`TurnPresentationCapture`（server-only、仅认真实 reasoning 分块、固定事实摘要不落原文、单调时钟 THINK/BODY 次序、恢复轮不重造）+ `TurnPresentationFreeze`（第二个嵌套治理例外，快照重建逐字段校验）；平台 `TurnPresentationValidator`（闭合字段/摘要白名单/32 段/整数偏移/8KiB）接入摄入白名单（仅 1.1）与 canonicalizer；复合 API 透出 `presentation`（非法持久化降级 null）；前端 `normalizePresentation`+`SessionPresentation`（标注"安全摘要，非完整推理原文"，BODY 不冒 THINK）。**纵切片第 8 场景 `source-think-local-stream`**：真实 reasoning 分块→根边界→Outbox→HTTP→文件 H2→授权 API 全链，原文零持久化、8 事实重开守恒、UNKNOWN 0。S2 全量 637/0F/0E/7 门控、backend 选组 103/103、前端 1019/1019+build、adapter 89/0F。**边界**：非流式无分块 reasoning 钩子→无 presentation（负控在案）；TTFT 流式腿已可观测、真模/原 UI 腿留包E；SCT-08 原生腿不因本批签收。

### 11.8 包C·I线（SCT-14 受信交互绑定）确定性腿落地（1024）

platform `8e60d15`：A1 `TrustedInteractionIssuer`（`OBS_INTERACTION_BINDING_V1.` 固定前缀 + base64url 载荷段 HMAC-SHA256、有界 TTL、逐次 nonce，仅在服务端真实产卡时签发）与平台 `BoundInteractionService`/`BoundBusinessEventController` 闭环：严格重复键 JSON/闭合字段/整数时间±30s/仅 shown/clicked 映射既有卡片事件类型；稳定 eventId=SHA-256(nonce+action)，重放同回执、同 ID 异内容 409（真 H2 唯一约束）；`business_events` 增可空 `system_key`/`producer` + 复合索引（旧行不自动认领）；端点默认关（`observability.bound-interaction.enabled`，密钥 base64 来自配置/密码库），启用期间 permitAll+CSRF 豁免。`BoundInteractionContractTest` 5/5、`TrustedInteractionIssuerTest` 2/2、受影响面 49/49、adapter 91/0F/0E/1 门控。**未完成**：手机 UI 真实点击/gateway 转发接线、漏斗查询按授权 system/producer 过滤腿（§5.3）、迁移回退演练、SCT-14 原生腿——均留后续/包E。

### 11.9 包C·FE-11 与 EVT-10 确定性腿落地（1024）

**FE-11**（主仓 `618a961`）：版本化双栈场景 `test/observability/jiuwen_dual_stack_scenario.json`（canonical sha256，权威=Spring 种子沈砚账/产品子集；jiuwen_leg 记录 upstream 现值）+ 三腿差分 `test/observability/jiuwen_dual_stack_diff.py`：UI 字典↔Spring 种子↔场景 20 项逐字段一致、Jiuwen 分歧记录与 upstream 现值一致（分歧如实报告不改单边：余额 85300.50 vs 12800.50、理财产品名无交集），正路径 exit 0/缺失腿 exit 1。**剩余**：UI 仓组件测试（仓内有他方 WIP，需隔离检出）、8080+Jiuwen 真实 DOM 双栈窗口（包E）。

### 11.10k 包E 收口状态与 WF-04 精确挂账（1024）

**五案证据索引**（`tmp/test/jiuwen-workflow-native-1024/five-case-evidence-index.json`）：GRF-01/05/07 的全部子门证据已齐（真机 UI+平台 H2 三表+OTLP 归档+重启回读），GRF-10/SCT-13 各差一条精确腿。**WF-04 精确挂账**：不是"缺凭据"——真实 endpoint/key 已在主仓 `config/application-local.yml`（注入方式=环境变量，绝不写入报告/evidence）——而是**缺实现**：需要 ReActAgent(0.1.16) 承载两个 Workflow 工具（内部 invoke 两 plan）+真实模型（qwen3.7-flash-2026-07-15 优先），一句多意图→两个顶层 invoke。这是下一批第一项。**P1-6 处置**：revision 由 API 分配已在实连中验证正确（topology 响应可见），代码回填需 transport 返回 body 的契约变更，挂包E尾不阻塞。五案正式回写继续等待六 SUT 冻结+窗口签收批次（纪律不变）。

### 11.10j 包E·GRF-07 OTLP 归档腿与重启回读通过（1024）

platform `92d6c6a`：`ObservedGraphTracer`（真实 SdkTracerProvider→Collector 4317；chat 每轮包 GRAPH_RUN span，graph.definition 属性全文不截断）+ `Grf07OtlpArchiveIT`（`grf07.otlp.enabled` 门控：边界样本同构建器真实编译+真实执行+真实导出）。**实连验证**：9547 字符定义经平台自身 `GraphDefinitionArchive` 路径落 `graph_topology` 全文；owned backend 重启后经 linyanqing 授权登录 trace-detail API 回读**全文一致**——CJK 字面存活、emoji 完整转义代理对（无半码点/无替换符/无孤立代理）、EXECUTABLE_BOUNDARY_FIXTURE 标记在位（`grf07-archive-evidence.json`）。**环境处置（授权）**：`obs_system_producer`+`resource_service_names` 登记 workflow 服务名（此前 span system_key=UNKNOWN）；backend 重启 3 次中 1 次 INDEX 竞争失败已恢复。**遗留**：WF-04 真模腿、publisher revision 回填+退避（P1-6）、六 SUT 冻结。GRF-07 的"先 OTLP、无 API 预灌、持久行、重启授权回读"判据已闭环（探针行记录照旧）。

### 11.10i 包E·平台集成实连打通（1024）

owned 观测平台栈就绪（9090 backend/8765 frontend/4317 Collector；backend 重启带 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java`——库登记本已 ACTIVE）。**P1-1 接线完成**（platform `64f6232`）：chat 请求走 observed 编译→真实节点证据+一次性 token→journal 冻结（真实 finishedAt+实际条目数）→topology+run 发布到平台图 API；成功/异常双路径 release 全部 run 桶；失败 run 不落账（无真实证据不伪造）。**实连验证**（platform `e3009e8` 修 source 白名单后）：真实 chat（12800.5 CNY）→ 平台 H2 `graph_topology`（revision=2）+ `graph_run_binding`（wfrun-3f52211c…, total_steps=3, finished_at 冻结）+ `graph_run_execution`（start→query-balance→end 前驱链完整）→ 本地 journal **PUBLISHED**。**遗留**：①探针行 probe-verify 留在共享 H2（与历史 GRF-probe 行同级）；②GRF-07 OTLP 归档腿（workflow-bank 挂 OTel SDK→4317）与授权回读、WF-04 真模腿仍待后续/包E 尾；③publisher revision 回填与退避循环（P1-6）在实连中 revision 已由 API 分配（topology 响应可见），代码回填留包E尾。

### 11.10h 包D·Task 8 独立审核与返修收口（1024）

模块最终回归 23/23、前端 1000/1000+build、网关合同 PASS（task8-*.log）。**独立只读审核**（非实现者子代理，9 提交全量）结论"需修后交付"：P0×1、P1×6、P2×8。**当场返修**（platform `a99fa63`）：P0-1 平台 409 恒为真实内容冲突（同内容重放走 200）→ 撤 PUBLISHED_EXISTING，落 **CONFLICT 待人工**状态、保 runId、绝不计交付；P1-2 台账幂等键加 runId（同图版本第二 run 独立落账）；P1-3 子图 runId 掺 UUID（并行 run 不再共桶）；P1-5 publish 入口断言 plan/entry 一致（PLAN_ENTRY_MISMATCH）。**挂账包E**：P1-1 chat→observed→journal→publish 集成接线；P1-4 排他汇合（条件边模型）；P1-6 revision 取 API 响应+退避重试循环；P2-1..8（会话ID缓存/网关流式/线程池/sink非空校验/UTF-8字节断言/死代码清理/连通性校验/owned预检脚本）。**五案状态**：GRF-01/05/10、SCT-13、GRF-07 保持 NOT_RUN——确定性腿+真机 UI 链路证据已齐，正式回写待包E 平台集成腿（OTLP 归档、Publisher→9090 实连、GRF-07 授权回读）与 WF-04 真模腿。

### 11.10g 包D·Task 7 原生手机 UI 实链验证通过（1024，用户指令①执行）

platform 闭包线 `c30078f`+`77604f9`：Java 服务 chat 端点接真实两图（服务端固定路由：余额→BALANCE、理财→WEALTH、其余显式 OUT_OF_SCOPE，绝不回落 DeepAgent），SSE 严格按原 UI 解析格式（data:{json}+[DONE]）；**真机验证**（mobile-ai-bank-ui@3ffd3ab 只读运行、vite 18477→网关 18410→Java 18411，用户在浏览器实际操作）：
- 余额：徽标 mobile-bank-jiuwen-java，回复 bank.balance.readonly.v1 **12800.5 CNY**（真实 BankTools），CHUNK×1/COMPLETE×1；
- 理财：bank.wealth.recommend.v1 **稳盈90天（R2，2.8%）/进取180天（R3，3.6%）**（真实子图执行）；
- 越界："该能力不在只读 Workflow 模式范围内"+OUT_OF_SCOPE 显式拒绝（RED 先抓到文案进错 SSE 字段）；
- 截图存证 tmp/test/jiuwen-workflow-native-1024/。

**遗留问题（挂账）**：①理财输出同一推荐重复三次——render 深度遍历收集了 recommend-wealth/catalog-recommend（子图真实第二次执行）/catalog-end 三处真实输出，显示冗余待 dedup，业务行为本身正确；②UI 首次加载徽标"归属未确认"——首因是 Git Bash MSYS 路径转换改写 VITE_API_PATH 环境值（环境问题非产品缺陷，MSYS_NO_PATHCONV=1 已解）；③vite dev 会向 /obs-api 代理业务埋点，观测平台 9090 未起时报 proxy error，不影响本次聊天链路（包E 起全栈后消除）。

### 11.10f 包D·Task 6 Trace UI 祖先分类修正落地（1024）

platform 闭包线 `eb151e1`：`parseGraphDefinition` 保留节点可选 `childGraphId`；新增共享分类器 `resolveGraphRunAttachment`（每 GRAPH_RUN 恰分类一次：无图祖先=顶层，否则嵌套；spawning node 先取真实链上首个 node 祖先，内核把子图内联在父 GRAPH span 下时用父图自身定义的 childGraphId 解析——仅定义元数据，不成边、不升顶层，缺父链不猜）；`spawningGraphNode`/`nestedGraphRunsOf` 统一重路由。RED 先抓到"内联子图丢 spawning node"。`tvdModel.childGraph.test` 5/5（含两独立 root 分流），前端全量 1000/1000 + build exit 0。Task 7（原手机 UI 原生实链）为下一入口——按用户指令用 mobile-ai-bank-ui 真机验证（账号 linyanqing 已备，网关 18410/Java 18411/UI 18477，冲突时最高优先级处置）。

### 11.10e 包D·Task 5 发布台账与 GRF-07 边界样本落地（1024）

platform 闭包线 `94d698f`（模块 23/23）：`GraphEvidenceJournal`（自有 SQLite 台账，独立于 P161 Outbox；freeze 先于任何发布冻结真实 finishedAt 与实际条目数且永不改写；(graphId,hash) 幂等）；`GraphPublisher`（topology→run 两跳；证据不完整绝不发 final；200/201 ACK；409 保原 runId= PUBLISHED_EXISTING；401/403/400/422 隔离不重试；网络/5xx 计 attempts 保持 PENDING；重启后从台账续投）。GRF-07 确定性腿：同一 plan 构建器生成 50 节点审计链、真实编译执行、`sample_origin=EXECUTABLE_BOUNDARY_FIXTURE`、规范定义 >8192 字符、CJK 字面存活、emoji 为完整代理对（无半码点/无 U+FFFD）、不与业务图共 id、业务图全部 ≤8192 且无标记。**待包E**：边界样本先走真实 OTLP+owned 平台重启授权回读（WF-12 平台腿）、Trace UI（Task 6）、原生 UI（Task 7）。五案仍 NOT_RUN。

### 11.10d 包D·Task 4 节点交接证据落地（1024）

platform 闭包线 `2b6ffe7`（模块 17/17）：`WorkflowRunScope` 全服务端身份（run/parent/system/producer/session/turn/trace，child 保 parentage 不成第二顶层）；`EdgeTransferRegistry` 每出边一枚一次性 token，仅精确 (run,from,to,token) 四元组可领、恰一次——伪造/重放/跨run/错边/缺失全部记 unknown 不造边；`ObservedWorkflowNode` 包真实组件 executable：领取真实经 Core 数据映射到达的 token、对入参深剥离保留键（模板引用会带整上游输出）、成功后向副本输出附出边 token、成败均记证据；end 映射丢键 ⇒ token 不达导出结果/SSE/日志。`WorkflowExecutionEvidenceTest` 5/5（含 8 线程单胜者）。Core 语义补充钉子：ComponentComposable 无 invoke，须经 toExecutable()→ComponentExecutable.invoke。Task 5（发布台账+GRF-07）为下一入口；五案仍 NOT_RUN。

### 11.10c 包D·Task 2/3 单一计划同构与两图真实工具落地（1024）

platform 闭包线 `28387b4`+`a73855b`：不可变 WorkflowPlan（仅业务结构）+ 规范导出（键排序/数组保序/SHA-256 无 run 身份/canary 负控）+ 编译器（每 run 新 Core 实例；重复ID/未知边目标/环/并行join/陈旧快照五类拒绝）。余额图真实调用 BankTools.balance（12800.5 CNY）；理财图真实调用 recommend_wealth 且子图 bank.wealth.catalog.v1 真实执行（稳盈90天/R2/2.8%）；PLAN_NOT_SUPPORTED 显式拒绝。模块 12/12。Core 语义钉子已记 manifest（start 根字段发布/子图嵌套命名空间 ${inputs.x}/前缀取数）。Task 4（节点交接证据+运行身份）为下一入口；五案仍 NOT_RUN。

### 11.10b 包D·Task 1 workflow-bank 模块/网关合同落地（1024）

platform 闭包线提交 `1795d23`（workflow-bank 模块，Boot 4 独立 18411 + stdlib 网关 18410）：固定服务端身份（mode=WORKFLOW_BANK_READ_ONLY、producer=mobile-bank-jiuwen-java-workflow、system_key 徽标与原 UI fetchRuntimeSystemKey 逐字对齐、闭包指纹配置化）；伪 mode/system/producer/runId 一律忽略；未登记 owner → 拒绝就绪且 chat 503（不发事件/图）；无原 DeepAgent 入口、干净关闭；网关纯透传不判身份、503 原样、不收命令行凭据。模块 `WorkflowBankRuntimeInfoTest` 4/4、网关合同 PASS（RED 抓两真实缺陷：绑定端口打印、测试上游接线）。Task 2（单一不可变计划同构编译执行/导出）为下一入口；五案仍 NOT_RUN。

### 11.10a 包D·Workflow 闭包 Task 0/0.5 完成（1024）

`closures/bank-workflow-1019/` 已建：四树干净 pinned 检出（core 308d7bb 原版 0.1.16 / runtime 5839b98 / solution 7de1c14+POM属性化 98cb45619 / platform=主仓 71247e2）+ 独立私有仓 + manifest。依赖闭包六腿全部构建通过（Core 4088 测试[环境类失败已档]、runtime 723、adapters-agentcore 197、core-ext 三模块、runtime-ext 588、bank-demo-common 34，全 0F）；教训：单模块 -f 脱离 reactor 会解析远端旧制品，adapters-agentcore 须显式 -pl 安装。Task 1（workflow-bank 模块/网关/runtime-info 合同）为下一入口。五案仍 NOT_RUN。

### 11.10 包C·CAR-11 升级案例核验（1024，零增量裁决）

独立验收 worktree 对 agent-solution@origin/common tip `089822db3`（release_base `c2b801fac` 的 fast-forward 后代，间隔 947 提交）整目录重跑快照七闸门：130 文件、字节级双导出一致、版权 82/82、凭据/IP 扫描 0 命中，全过。**载体三 demo 子树源文件零增零删零改、pom 版本配对不变**——漂移无载体增量。裁决：release_base 维持不换版；阶段①编译回归由字节恒等蕴含。VENDOR.md §0 与 `tmp/test/jiuwen-car11-20261024/parity-report.json` 在案。CAR-11 原生腿（真模型档B回归）无可验证增量，随包E窗口终验即可。

**EVT-10**（platform `007541c`）：`Evt10SpanOwnershipFiveRoundTest` 五轮真实公开 handler oracle——`tool.query_balance` Span 数=真实执行数（5）、`llm.LLM`=模型调用数（10），适配器 business-result/meter 双 rail 挂与不挂导出 Span 多重集全等（不重复产、不跨轮累积）；adapter 全量 92/0F/0E/1 门控。**剩余**：平台侧五轮投前/投后 scope/span delta 对账（需 owned 栈，包E 原生窗口）。

### 11.4 包B剩余边界

原生手机 UI 五态、真实模型、传输停用失败（SCT-04 原生腿）、跨输入确认恢复、hosted OTel-off 组合、`SEC-03` 旧路径正控回归、8080 双栈（FE-11 属包C）均未在本批覆盖；六 SUT 仍需按最终源码重建后才可冻结（1023 审计 6/6 DIFF 依旧）。

- **1026 接力首包进度（施工树 jiuwen-integrated-1025，7dfd53d→2bd12bf）**：停机 stream 负控入正式 HTTP 纵切片（9 场景，含流式停机）；A1 全量 93/0F0E 装私有仓；六 SUT clean 重打并冻结 `consumer-profile-freeze-1026`（Core `8b3028…` 6/6 MATCH，内嵌 A1 `6a665c…`）；新 backend（含 BR receiver）替换 9090 后 Outbox 全 SENT；gateway 修补上游 error→UI ERROR 同码（`2bd12bf`）；原 UI 停叶失败链 ERROR=REMOTE_UNAVAILABLE/COMPLETE=0、Fact/API status=error；balance 叶子真实重启后原 UI 成功链恢复（COMPLETE）。EVT-10 平台读侧五轮 oracle：每轮恒 2 trace（root+leaf），adapter 零增量/owner 负控未签。发现并修复：9090 旧 jar、Git Bash 路径转换破坏 VITE_API_PATH、launcher 子进程需本会话 supervisor 常驻。

- **1026 M4 源→Fact（solution acab8e65e/46ca7ea2）**：`InputTurns.presentationCapture` 受信开关（默认关）接入五参 factory；`TurnPresentationCapture` 识别真实 `llm_reasoning.payload.content`（单测 6/6，不落原文）；launcher 根开启 presentation-capture；六 SUT 重打并更新 `consumer-profile-freeze-1026`（manifest 指向冻结目录，solutionCommit `46ca7ea2`，校验 PASS）。原生 UI 轮 `s61c36483bcec`：Outbox SENT，presentation={THINK@1998ms+BODY@11800ms, truncated=true, think_events=71}，THINK 先于 BODY，原文未落。**更正：API/原观测台回放本就消费 presentation** —— turn VO `presentation` 走 `TurnPresentationValidator` 治理透传；前端 `SessionReplay→SessionPresentation`+`normalizePresentation` 已在位。原生取证 `s61c36483bcec`：回放页 THINK 段（已收到独立思考事件）与「正文首字」可见，`internal reasoning` 原文零泄漏（`m4-think-replay-dom.txt/.png`，`replay_think_probe.mjs`）。

- **SCT-08 原生正/负控（1026 凌晨窗口）**：正控 `s61c36483bcec`（有 THINK）回放页 THINK 段+正文首字可见、原文零泄漏；负控 `sd193edb9c579`（presentation 缺失的旧轮）回放页**无任何 THINK 文案**、不因无 THINK 而伪装，turn 正常显示。探针：`replay_think_probe.mjs` / `replay_no_think_probe.mjs`。仍缺：跨 turn 迟到 THINK 注入负控与真实时序复验窗口；不预签整案。

- **M2 确认跨输入/等待轮（1026 凌晨窗口，原生 GUI 链）**：`sxfer92956331` 三输入会话——①"我想转账"→INTERRUPTED 追问；②补"转给张三 500 元"→INTERRUPTED 确认（「请确认是否向张三转账500元。」）；③"确认"→真实 execute_transfer，UI COMPLETE「转账已成功执行…张三…500元」。Outbox 3 事件全 SENT：2×WAITING_USER + 1×COMPLETED，业务对象 summary=COMPLETED、operations=[execute_transfer, CONFIRMED, DEMO_SIMULATION_RESULT, amount=500/CNY/transferId=TR-DEMO-0001]；Fact/API turn3 businessResultState=AVAILABLE + 完整 operations/receipt。**确认未被当交易成功预写、等待轮独立事件、receipt 演示单号非唯一凭据**。wire/API 证据：`m2-transfer-{ask,detail,confirm}-wire.txt`、`m2-transfer-session-api.json`。

- **M2 业务取消轮（同会话第4输入）**：已成功转账后再发"取消转账"→UI COMPLETE「已成功完成，无法取消…」，Outbox TURN_COMPLETED 但 `business_result` 省略、API `businessResultState=WAITING_SOURCE/NO_EXTENSION`——**未把取消伪装成交易成功、也未伪造 CANCELLED 操作**。按 79 §7.1，业务取消轮应是**确认前**取消（confirmationDecision=CANCELLED）；"对已完成交易请求取消"被拒办属正确语义。**确认前取消轮已取证**（`sxfer292956623` 三步：追问→确认中断→字面"取消"）：UI「转账已取消」、Outbox TURN_COMPLETED、`business_result` 省略（WAITING_SOURCE/NO_EXTENSION），**无伪造 CANCELLED 操作、无执行**。按 79 §7.1，取消决策属确认交互语义，当前 source 未把 CANCELLED 记为 business 操作——这是 source 侧行为，不是平台缺陷；若需要 CANCELLED 结构化条目，属 source profile 增强（待裁决，不阻塞 M2 平台侧判据）。

- **⚠ 新发现 M2-R1（1026 凌晨，需修补）**：**确认后**执行前 transfer 叶子停机（`sxfer392956818` 第3输入"确认"）→ UI 只得安全 CHUNK「当前服务暂时不可用」+ **COMPLETE（假完成）**；Outbox `TURN_COMPLETED` 且 **无 business_result**（无 REMOTE_UNAVAILABLE）。对比：非确认路径叶子停机（balance stop-leaf）是 UI ERROR/Outbox FAILED+REMOTE_UNAVAILABLE。根因已定位（源码级）：非确认路径 a2a_delegate 工具**抛异常**→`VerifiedBusinessResultAggregation.remoteFailureProjection` 在 batch 完成时向 root capture 合成 FAILED/REMOTE_UNAVAILABLE/REMOTE_ERROR_CODE 操作→boundary settle 抛 `AgentExecutionException`→root FAILED→上游 error 事件→UI ERROR。**确认路径**：rail `IntentRoutingRail.afterToolCall` 把 `{ok:false}` envelope 转成 forceFinish 友好回答并**先于** batch 聚合 settle——root 先 COMPLETED，聚合落库时轮已冻结，业务对象与 error 事件都来不及。200fd14 策略本身两条路径都覆盖，缺的是**时序**。**未签**；两个修复选项（待裁决）：**A**（改动小、语义变）intent-suite rail 对 required 远端失败不再 forceFinish 回答，改为抛执行异常——复用既有 batch聚合/settle/ERROR 链，UI 从友好文案变为 ERROR 同码（正是 EVT-06 要求）；需同步调整 intent-suite 既有断言。**B**（保持文案）rail 保持回答但延迟 settle 等聚合落地——要动冻结时序，违反"先冻结后 appendOnce"简单性，不建议。证据：`m2-restart-{ask,confirmask,leafdown-confirm}-wire.txt`。

- **⚠ M2-R1 修复尝试一未生效（runtime `77e78a86`，如实记录）**：在 `finishBatchIfSettled` 的 settlement-failure catch 中补 `VerifiedBusinessResultAggregation.apply(batch)`（协调器+mapper 87/87 绿，已提交并重打六包冻结）——原生复跑「确认后停叶」仍 `TURN_COMPLETED/NO_EXTENSION`（`sxferR92958427`）。**修正根因**：resume 路径的 transport 失败**不进 batch member FAILED/settlement-exception 链**——委托调用方直接把 `{ok:false,code:REMOTE_UNAVAILABLE}` envelope 作为工具结果返回给 rail（成员状态未落到 FAILED），所以 resolution()/settlement-failure 两处聚合都看不到它。**正确落点**：bankdemo `ObservedConfirmationRail.afterToolCall` 增加「a2a_delegate 结果为 {ok:false} 且 code=REMOTE_* → 记 FAILED/REMOTE_ERROR_CODE 操作」分支（与既有 CANCELLED 分支同构，复用 registry.operationIdOf/attemptOf，不自造身份）；intent-suite 不动（无 bankdemo 依赖）。下一批实施。


## 十二、1026十二轮复审现行（纠正上方过程结论）

以《Jiuwen-Java高码-十二轮实施复审-1026》RV26-01..09和接力计划§9为准。本节覆盖11.10后续“取消可选/PASS、M2只剩重启、ObservedConfirmationRail.afterToolCall为已锁定正确落点、77e无害、A/B待用户二选一”等表述，原文保留为历史判断。

- M1普通停机已原生通过子门，确认续接停机仍假完成，SCT04/EVT06保持FAIL。77e catch聚合未修实际故障；当前mapper正常resolution本已先apply，须追真实桥及请求身份，不能继续凭Map推时序。
- M2确认与两等待事实有效；确认等待ms实际null、确认前取消无结构量、活动Task恢复未跑。CANCELLED是既定要求不是可选增强，原确认rail已有精确post-state；不新增词表、不从回答推取消。对已完成操作请求取消不等于真实风控拒办。
- 不准在叶子ObservedConfirmationRail按ok=false/REMOTE前缀直接写REMOTE_ERROR_CODE；其只有before确认路径且不拥有根dispatch身份。先真实路径RED，再在既有受信Runtime/solution桥携带Outcome/本机dispatch失败，进入已有Context与根仲裁。
- gateway新增分支畸形failure/code会抛异常，outcomeReason越过原受控枚举，UI businessResultCode类型也未对齐；需代码与负控，不以17组旧测试绿代新契约。
- M4源→Fact/API/Replay正样本保留，补capture-on plain-body及双turn迟到/freeze不变式后独立审SCT08，不无限等M2。
- EVT10 JSON有五成功sid，还混入--out等两零行；保成功子样本，修oracle，源span/owner/Meter仍未签。93项15XML存在，但所引日志MAVEN_EXIT为空，退出证据不全。
- 当前manifest六包hash一致，但缺当前A1 platformCommit，用旧007541ce harness代锁不合格。后台实际b0944c0f/PID12692来自target，非旧fa20815；当前源/不可变制品/数据源关系待锁，不能凭旧清单称完整冻结。
- 当前只读端口：transfer18202未监听，其他五Java/平台/Collector/gateway/UI监听；Workflow三口未监听。supervisor仅保持父进程，不具备已验证的自动重启/崩溃恢复。复审不改生产代码、不停服务，保留launcher WIP。

正式94仍82 PASS/4 FAIL/7 NOT_RUN/1 SKIP；原16闭5余11。M3/M5/M6/F继续，真实拒办与目录仅阻塞各自子门。新增12项复审用例记录在1026补测件§9，不增加正式分母。

- **RV26-04 已修（worktree `d7f18ca`）**：gateway `{type:error}` 分支按类型校验放行真实码（`[A-Z][A-Z0-9_]{0,63}`→`businessResultCode`）；畸形/缺失降级受控 `UPSTREAM_ERROR` 不携带码、不外泄原文；`outcomeReason` 回归前端受控枚举（不再外泄 raw code）；done 后重复终态继续抑制。合同测试新增 12b-12e 五组负控（真实码透传/五种畸形/重复终态/空文案）全绿；UI `chat.ts` `businessResultCode` 联合类型同步放宽。**运行中 18310 gateway 仍是旧进程**，集中原生窗口前需重启加载。下一项：§9.1-2 确认续接失败确定性 RED（真实 ExtHandler/原 rail/SDK+模型桩，边界记录后定桥接修法）。

- **RV26-02/03 确定性 RED 已落（runtime test `confirmResumeTransportFailureSynthesizesRemoteFailureOp`）**：真实 coordinator + 模型桩 + `BusinessResultCapture` mock（scope=DEMO, a2a_delegate required），首次 dispatch→INPUT_REQUIRED→resume→`ConnectException`→`resolution()` 完成。断言 `context.projection().isAvailable()` **false**（期望 true）：聚合 context 存在但 `remoteFailureProjection` 返回了 WAITING_SOURCE——说明 `transportFailure` 三条件（member.state==FAILED / resultCategory 非空 / dispatchOperationId 非空）至少一个在 resume 路径上未满足。**这就是边界证据**：需要进一步看 `state.finishInvocation` 的 callback 时序是否导致 `applyOutcome` 在 `finishBatchIfSettled`→`resolution`→`aggregation` 之后才执行，或者 `ConnectException` 走了不同于预期 的 `member.fail` 路径。RED 日志 `m2r1-red-test4.log`；测试已提交（worktree 未推送）。下一批：按此证据定位精确时序/条件，修正后 GREEN→A1 全量→冻结→原生复验。

- **M2-R1 根因第一层已修（runtime `553ab387`）**：`registerBatch` 重新注册 batch 用于 resume 时未重置 `batch.isResolved=false`——首次 dispatch 结束后 isResolved=true → `finishInvocation` 中 `shouldApplyOutcome=!isResolved=false` → `applyOutcome` 被跳过 → member 不到 FAILED → 聚合返回 WAITING_SOURCE。**必要但不充分**：加入修复后 RED 仍失败（`projection.isAvailable()` 仍 false），说明 resume 路径还有第二个条件阻止 op 落入 context——需用边界日志（member.state/resultCategory/dispatchOperationId 在聚合时的值）定位。RED 测试与 isResolved 修复均已提交（`475b5c92`/`553ab387`）。

- **M4 跨 turn 迟到 THINK 负控已落（solution `0931b53c9`）**：`TurnPresentationCaptureTest.lateThinkAfterFreezeIsIgnoredAndDoesNotMutateTheFrozenPresentation`——freeze 后 `observeChunk` 返回 false、`bodyObserved` 无操作、`freeze` 幂等返回 null、原 frozen presentation 不可变。7/7 绿。M4 capture 级负控全部闭合（plain-body 已有 + late-THINK 新增）。

- **M2-R1 RED 精确化（runtime `b864f3eb`）**：RED 测试断言目标从 `original` 改为 `resume.getBusinessResultContext()`——resume 路径 `batchMapper.restore(rawBatch, resume, ...)` 创建新 batch 且 `batch.request = resume`。**仍 RED**，但根因进一步收窄：`coordinator.resume()` 入口的 metadata guard（`runtime.remoteToolResults` + `runtime.remoteBatchId` 同时存在→`Optional.empty()`）使 confirm 路径**不走 coordinator.resume()**——实际确认续接走 orchestrator 的 `tryResumePending` → `buildBatchResumeRequest` → `agentHandler.query` 链，在 handler 内部触发 coordinator。**下一批需要**：①用 orchestrator 级测试（`A2AEnabledServeOrchestratorTest` 模式）替代 coordinator 级 RED，或 ②找到 confirm 路径绕过 metadata guard 的正确入口。isResolved 修复（`553ab387`）保留：它修复了 batch 重复注册场景下的独立缺陷。

- **orchestrator 级 RED 前置分析（1026 下午）**：`BankBusinessResultHttpVerticalTest` 现有 `source-transport-down` 是非确认路径（首次 dispatch 即失败）；confirm 路径需要叶子桩新增 INPUT_REQUIRED 响应模式（当前只有 COMPLETED），且 resume 时切换到已死 leaf 卡。这是独立施工块（叶子桩改造 + 新场景 + 边界记录），作为下一批首项。当前 coordinator 级 RED（`b864f3eb`）+ gateway 加固（`d7f18ca`）+ isResolved 修复（`553ab387`）+ M4 负控（`0931b53c9`）均已提交，树干净。

- **§9.1-5 `77e78a86` catch 评估**：该 catch 在 `resolveSettledBatch` 抛非聚合异常时（如 `persistShadow` 存储失败）作为聚合的最后机会。当前无已证实的触发场景（confirm 路径不走 coordinator.resume，非确认路径走 resolution 不走 catch）。**决定保留作为防御性措施**（聚合幂等：`acceptVerified` 按 batchId 替换，二次调用不腐蚀），待 M2-R1 orchestrator RED 修复后如有证明则补测试，如确认不需要则分提交撤去。不阻塞其他包。

- **M2-R1 RED 三项修正后仍 RED（runtime 未提交新 head，测试文件待提交）**：修正 ①shadow task ID（加 `shadow:test-agent:` 前缀）②resume metadata 去掉 `remoteToolResults`/`remoteBatchId`（绕过 metadata guard）③加 `messages` 使 `lastUserQuery()` 返回确认文本。仍 RED：`context.projection().isAvailable()` false。**说明 metadata guard 不是唯一障碍**——即使绕过 guard 进入 `resumeWaitingBatch`，聚合仍返回 WAITING_SOURCE。剩余候选：①`resumeWaitingBatch` 内 `state.registerBatch` 可能返回 false（batch 已在 activeByParent 中）→ `REMOTE_BATCH_ALREADY_ACTIVE` 异常 → future failed → `.join()` 抛异常而非正常返回 → 但测试失败在 isAvailable 断言而非 join 异常，说明 resume 正常返回了 resolution → ②aggregation 确实运行了但 `remoteFailureProjection` 的 transportFailure 门未满足 → 需在测试中打印 member.state/resultCategory 确认。**BLOCKED**：需 IDE 断点或在测试内注入 mock Member 来捕获中间状态，纯静态分析已到极限。

- **M2-R1 标记 BLOCKED（需 orchestrator 级测试，runtime `26f4d427`）**：coordinator 级 RED 经三轮修正（shadow ID/metadata guard/store.save 覆写）仍 RED——根因是 **confirm 路径不走 `coordinator.resume()`**（metadata guard + 调用链不同），而 orchestrator 级测试需要叶子桩新增 INPUT_REQUIRED 响应模式 + 动态切换 leaf 存活状态。**BLOCKED 解除条件**：叶子桩改造完成 + vertical test 新增 `source-confirm-transport-down` 场景。当前已有成果保留：gateway 加固（`d7f18ca`）、isResolved 修复（`553ab387`，独立缺陷）、coordinator RED 测试框架（`26f4d427`）。

- **§9.1-4 取消定位结论（源码级）**：intent-suite 无取消词表/关键字短路机制。确认走根 LLM→a2a_delegate 工具调用（intentId+confirmationId），取消预期走同一工具的 `{status:CANCELLED}` post-state→`ObservedConfirmationRail.observe()` REJECTED→CANCELLED。**测试中"取消"被根 LLM 当普通对话回答**（未调用工具）→ 无 `{status:CANCELLED}` post-state → 无 CANCELLED 条目。这是**模型行为 vs 代码设计**问题：rail 机制正确，模型未走它。修法选项：①在确认中断后、根 LLM 前加关键字检测（新代码）②调整 prompt 使模型对"取消"调用工具的取消动作。**待主人裁决**，不阻塞其他包。


## 十三、十三轮接续复审现行（覆盖上方新过程推断）

以《十三轮接续复审》R27-01..08、1026计划§10/补测§10为准。当前实树runtime26f4d427、solution0931b53c9、施工树1731421；报告a56/23c/553等均为历史引用。

- M2-R1仍OPEN/实施中，不是需要IDE/新批复的外部BLOCKED。本轮重跑失败在1108行claimCoreResume，1124行projection尚未执行；先INPUT_REQUIRED/WAITING_INPUT应先投外部确认，再申请根续跑。不得放宽生产guard。
- tryResumePending和syncResumePending都直接调用coordinator.resume；已有remoteToolResults的内部根请求跳过不等于确认路径从不调resume。
- restore产生new batch，isResolved不持久化默认false；reset不能先签独立缺陷已修。77e catch仍无独立故障测试，均须证明或分提交撤去。
- 原BankInterruptRails含NEGATIVE和精确CANCELLED，不改词表/不新增根关键字审批；恢复原pending路由/capture才是排查重点。取消结构量仍必需，不能称已PASS或可选增强。
- gateway契约修补有效、本轮exit0，但UI类型仍WIP且码集合/null约定未全闭。M4本轮7/7只算单capture，双turn公开观察器隔离仍OPEN；主链原生正样本保留。
- M3/M5/M6/F待办不变；服务端口只算监听。正式94复算82/4/7/1，原16闭5余11，本批不改案状态。


## 2026-10-26 RV26 第十四轮：M2 两输入收口 + M4 双 turn 隔离 + 业务码契约

### 1) M2-R1：撤销上一轮的“确定性 RED”

上一轮在 `RemoteInvocationBatchCoordinatorTest` 里构造的 RED 有两处硬伤，**结论作废**：

- 该 fixture 让测试先去 `claimCoreResume()` 再投确认，**两阶段顺序倒置**（真实顺序是先
  把确认交给 INPUT_REQUIRED 成员，成员产出结果后根才 READY_TO_RESUME）；
- 它断言的 `context` 来自 `resume.getBusinessResultContext()`，而真实链路里聚合写的是
  协调器持有的批次请求，不是测试手搓的那个 request。

改为按 §10.1-2 在 `A2AEnabledServeOrchestratorTest` 造**两次真实外部输入**：
`confirmResumeTransportFailureResumesRootWithFailureResult`。第一轮 `a2a_delegate`
返回 INPUT_REQUIRED，第二轮“确认”由 `resumeWaitingBatch` 投给同一成员、Caller 抛
`ConnectException`。断言与实测（`evidence/m2r1-orch-red4.log`）：

| 边界 | 实测 |
| --- | --- |
| Caller 次数 | 2 |
| 第二次 call 的 taskId / agentName | `remote-transfer` / `transfer-agent`（是续跑不是新派发） |
| 第二次 call 的 message | `确认` |
| 成员状态流转 | `RUNNING` → `FAILED`（`resultCategory=REMOTE_UNAVAILABLE`） |
| 根续跑拿到的结果 | `{ok=false, code=REMOTE_UNAVAILABLE, remoteAgentId=transfer-agent}` |
| shadow 首轮 | `WAITING_INPUT`，成员 `INPUT_REQUIRED` |

**结论：runtime 层“确认续跑传输失败被静默吞成 COMPLETED”不成立**，该缺陷只在
`resolution()` 不执行时才会出现，而正常结算路径 `resolution()` 必然执行
（`RemoteInvocationBatchMapper.resolution()` 第一行就是
`VerifiedBusinessResultAggregation.apply(batch)`）。原“M2-R1 根因”判断不成立。

### 2) 两处“保险性修复”按 §10.1-6 分别回退（各自带对照）

| 提交 | 内容 | 对照实验 | 结论 |
| --- | --- | --- | --- |
| `553ab387` | `registerBatch` 里重置 `batch.isResolved=false` | 回退后同一用例照样绿，成员照样 FAILED | 无路径二次注册同一对象（`restore()` 每次新建，默认 false）⇒ **回退**（`8f0effb8`） |
| `77e78a86` | 结算抛异常时补一次聚合 | 正常路径 `resolution()` 已聚合并把失败结果交给根 | 仅“shadow 持久化本身失败”才可达，此时批次状态不可信、不应用内存数据伪造 FAILED ⇒ **回退**（`4449cd93`） |

回退后回归：`A2AEnabledServeOrchestratorTest` + `RemoteInvocationBatchCoordinatorTest`
**88 通过 / 0 失败 / 1 跳过**（`evidence/m2r1-regress-both.log`）。被跳过的
协调器级 fixture 已**删除**（不是留 `@Disabled`），避免用永久跳过冒充覆盖。

### 3) M4：双 turn 隔离（真边界 + 真 Outbox）

新增 `SessionInputBoundaryTest.dualTurnPresentationStaysIsolatedOnTheSameSession`：
同一 session 两个真 turn，A 只观测 1 个 `llm_reasoning` delta，B 观测 9 个；A 冻结后
再补发迟到 delta 与 body。断言：A 保持 `truncated=false` 且无 `think_events`，B 为
`truncated=true / think_events=9`（共享累加器会让 A 变成 10），A 的冻结快照逐字节不变，
两条事件都 COMPLETED 且都不含推理原文。

同批 `plainBodyTurnCapturesBodyOnlyAndOffStateCapturesNothing`：纯正文轮只有 BODY 段、
无 THINK；capture 关闭时投影里**没有** `presentation` 字段。

`SessionInputBoundaryTest` 17 + `TurnPresentationCaptureTest` 7 = **24 通过 / 0 失败**
（`evidence/m4-dual-turn2.log`）。这补齐了上一轮“7/7 只证明单 capture 冻结后忽略迟到事件”
的缺口。

### 4) 业务码契约（gateway 是唯一校验点）

前端把 `businessResultCode` 写成 8 值闭合枚举，与真实契约冲突：gateway 只放行
`^[A-Z][A-Z0-9_]{0,63}$` 并**透传**上游真实码，运行时能产出 `REMOTE_PROTOCOL_ERROR`、
上游能产出 `BANK_UNAVAILABLE`，且未通过校验时下发的是 `null`（字段仍存在）。

改为 `string | null` 并在注释里列出已知码，`TerminalEvent` 同步接受 `null`。
UI 仓库提交 `01a380f`，`tsc -p tsconfig.json --noEmit` 干净，
`businessFlowTracking.test.ts` 2/2 绿。**前端不再维护第二份白名单。**

### 5) 本轮新增的 NOT_RUN（阻塞条件写明）

| 项 | 状态 | 解除条件 |
| --- | --- | --- |
| M2 真实 Handler / 原 `ObservedConfirmationRail` 整链（确认后叶端掉线） | NOT_RUN | 需原生窗口：根服务真实 ReActAgent + 真 rail，先确认再杀叶端；单元层已由 §1 覆盖到 resume 请求边界 |
| 取消公开入口负控（原 `BankInterruptRails`） | NOT_RUN | 同上；`BankConfirmationContractTest` / `BankConfirmationDecisionTest` 已在 rail 层证明 CANCELLED 条目不冒记执行 |
| M4 公开链路（真观测 + API turn + 原 Replay） | NOT_RUN | 同上；`InputTurnBoundaryFactory` 层已双 turn 隔离 |


### 6) M2-R1 原生复现已存在：缺陷在 **Demo 适配层**，不在 runtime

本轮回头检索窗口产物，发现前几轮已经跑过这个场景，
证据在 `consumer-native-1026/`：

| 文件 | 内容 |
| --- | --- |
| `m2r1-sid.txt` | `sxferR92958427` |
| `m2r1-ask-wire.txt` | 轮1 「我想转账」→ THINK 流 |
| `m2r1-confirmask-wire.txt` | 轮2 → `INTERRUPTED 请确认是否向赵六转账100元。` |
| `m2r1-leafdown-confirm-wire.txt` | 轮3（叶端已停）→ `CHUNK 当前服务暂时不可用，请稍后重试。` + **`COMPLETE`** |

平台 API 侧同一会话三轮的投影（`m2r1-session-api.json`，本轮重新拉取）：

```
1  我想转账      waiting_user  WAITING_SOURCE / NO_EXTENSION  businessResult=null
2  转给赵六 100 元  waiting_user  WAITING_SOURCE / NO_EXTENSION  businessResult=null
3  确认            completed     WAITING_SOURCE / NO_EXTENSION  businessResult=null
   aiMessage = “当前服务暂时不可用，请稍后重试。”
```

**这就是 M2-R1 的确定性原生复现**：用户确认后叶端不可用，根就该失败，
实际却以友好文案 + `COMPLETED` 收尾，且投影连一条 `REMOTE_ERROR_CODE` 操作都没有。

与上一节并不矛盾，两层结论各自成立：

- **runtime 层 PASS**：确认续跑传输失败时，根续跑请求确实拿到
  `{ok=false, code=REMOTE_UNAVAILABLE}`（§1 的两输入用例）；
- **Demo 适配层 FAIL**：同一事实在真实根服务上没有变成 `FAILED`。

### 7) 下一步的精确切入点（已排除的假设已写死）

`VerifiedBusinessResultAggregation.remoteFailureProjection` 的四个前置条件里，
`dispatchOperationId` 已排除（`RemoteInvocationBatch.Member` 构造时就是随机 UUID，
快照也会持久化），`resultCategory` 已由用户可见文案反证非空。
剩下两个待证：

1. `batch.request.getBusinessResultCapture()` 是否在**确认轮**与结算轮为同一对象（`scope` 为空则
   `apply` 直接退化为 `NO_EXTENSION`，正好就是观测到的值）；
2. `apply` 写入的 `BusinessResultContext` 是否就是 `Boundary.freeze` 读的那个 request。

最小验证用例（下一步先做这个，不要直接改业务代码）：在 `RemoteInvocationBatchCoordinatorTest`
造**首次派发即传输失败**的已注册批次（携带报 `scope()` 的真实 capture），
断言 `coordinator.resume(...)`/首次 `execute(...)` 结束后该 request 的 `getBusinessResultContext()`
含 `FAILED / REMOTE_UNAVAILABLE / REMOTE_ERROR_CODE` 操作。若该用例绿，错在 Demo 连线；
若红，错在 runtime 写入对象，就地修。

记账：本轮**不改** 82/4/7/1，M2 相关项仍按原案证据回写；
`SCT-05/SCT-06` 的状态不因本节而变化，直到修复并在真实根服务上重跑确认停机场景。


### 8) 丢失边界已定位：根服务的请求**没挂业务捕获**，`apply` 直接空转

两个假设逐一排除：

1. `dispatchOperationId` / `resultCategory` 非空 —— 前者在 `Member` 构造时就是随机 UUID，
   后者由用户可见文案反证；
2. 合成操作被扩展编解码隔离（quarantine）—— 本轮给
   `VerifiedBusinessResultAggregationTest` 补了 `isQuarantined()==false` 断言，10/10 绿（`f8baaf7d`）。

剩下一条，且能解释全部观测：`VerifiedBusinessResultAggregation.apply` 的首行开关

```java
boolean enabled = request.getBusinessResultCapture() != null || request.getBusinessResultContext() != null
        || batch.members.stream().anyMatch(m -> m.businessResult != null || !m.businessResultBinding.isEmpty());
if (!enabled) return;
```

叶端在确认轮已经挂掉，因此批次成员**既无验签结果、也无绑定**；若请求上也没有 capture，
`apply` 就不会写入任何东西 ⇒ 投影保持 `WAITING_SOURCE / NO_EXTENSION`，`BusinessResultFailures.candidate`
因 `capture == null` 直接返回 null ⇒ 根保持 `COMPLETED` ⇒ 前端只剩友好文案。与原生证据逐字对得上。

而 capture 的装配只有一个入口：

```java
// BankBusinessResultCaptureAutoConfiguration
@ConditionalOnProperty(name = "bank.business-result.enabled", havingValue = "true")
… handler.setBusinessResultCaptureFactory(captureFactory.getIfAvailable());
```

即：**根服务未开 `bank.business-result.enabled=true` 时，请求永远没有本地捕获**。成功轮之所以能出
`execute_transfer CONFIRMED`，是因为那条投影来自**叶端签名扩展**，不是本地捕获；
而传输失败天生没有扩展，两个通道同时为空。

### 9) 下一步（锁死，不再重新定位）

1. 根服务启动参数加 `--bank.business-result.enabled=true`（与 `bank.business-result.scope`）；
2. 用真实根服务重跑 `sxferR92958427` 同形场景（先确认、再停转账叶），
   断言：第三轮 `status=FAILED`、`business_result_state=AVAILABLE`、含
   `REMOTE_UNAVAILABLE` + `REMOTE_ERROR_CODE`、UI `ERROR` **且无 `COMPLETE`**、无资金执行；
3. 通过后再按原案证据回写 `SCT-05/SCT-06`，不提前动 82/4/7/1。

注意：这一步**不需要**重建六包（runtime 主源相对冻结基线
`872a192d` 为空 diff，已核），也不需要改任何业务代码。


## 十四、两阶段测试与根装配复核现行

流式编排两输入966a有效，8f0/4449撤销reset/catch合理；结论只到同pending transport失败结果到达mock根Handler，真实业务根失败尚未闭。当前root18200已带enabled/projection-enabled=true且jar内有A1/imports，不锁定“缺开关”。沿factory/实际Handler/续接capture/context/冻结前候选查第一丢失边界，详1026计划§11。

M4 b3fee增强为边界/Outbox双turn；实际A迟到在B也冻结后，活动B及公开Handler双turn仍补测。UI01a类型修补有效；845/641完整运行保留但不是clean fresh。源锁需区分legacy007541ce与integration A1/backend。停叶复验先映射EVT06/SCT04，不代签SCT05拒办或SCT06取消等待恢复；正式82/4/7/1不变。


## 2026-10-26 RV26 第十五轮：接受 C28-01..05，撤回“只差根开关”结论

### 1) 撤回（自我纠正）

上一节§8 的推断——“根服务未开 `bank.business-result.enabled`”——**被运行事实否定**：
18200/PID 31116 已带 `bank.business-result.enabled=true`、
`projection-enabled=true`、`bank.business-terminal.enabled=true`、A2A 侧 `enabled/sender-enabled=true`。
该推断作废，不得作为修点。

同时上一节§1 的措辞收窄：两输入编排用例只证明“确认投给原远端 Task、
失败结果到达根续跑请求”，**不能推广为 Runtime 整体无缺陷**——Handler 与 Caller 均为 mock，
无真实 capture、无根终态、无 Outbox、无同步 query 腿。

### 2) 当前下一步（按§11，不重复加开关）

核**实际装配**而不是配置：factory Bean 数/类型 → 实际根 Handler 类型与
`getBusinessResultCaptureFactory()` 是否为空 → 入口请求与续接请求的
capture/context/scope/required profile → 聚合后与冻结前的投影/失败候选。
只记录存在性/身份/受控码。

已排除的假设（本轮静态核实）：

| 假设 | 结论 |
| --- | --- |
| 运行 jar 不含合成失败操作的代码 | 否：`3a76e138` 是冻结基线 `872a192d` 的祖先 |
| 批次持有的是请求副本（导致 capture 丢失） | 否：`RemoteInvocationBatchMapper.parse` 直接持有传入的 `request` 对象 |
| 合成操作被扩展编解码隔离 | 否：本轮补 `isQuarantined()==false` 断言，10/10 绿（`f8baaf7d`） |

剩下唯一待证点：根 Handler 实例上 `businessResultCaptureFactory` 是否为空
（为空则 `resolveBusinessResultCapture` 永远返回 null，`apply` 的 `enabled` 始终为 false）。
需在不含业务数据的可控测试里把它读出来，而不是重启根服务。

### 3) 记账对象纠正

停叶失败链首先对应 **EVT-06 / SCT-04**；SCT-04 还需精确 Tool Span ERROR 与
Trace/Replay 原判据。**SCT-05** 仍需真实拒办/分类源；**SCT-06** 仍需结构化 CANCELLED、
确认等待及对应恢复证据。两项均**不能由一次停叶测试代签**。
82/4/7/1 未变。

### 4) 其余受控项

- M4 待补：**A 已冻结、B 仍活动未冻结**时向 A 旧 observer 发迟到事件；
  另需公开 Handler 双 turn 路由。现有用例的迟到事件发生在 B 也冻结之后。
- `fresh` 层级：845/641 是**原 target 上的单模块运行**（ext 日志明确 main/test Nothing to compile），
  不等于 clean 重编译，也不覆盖 4/7 跳过项。
- 角色源锁：`007541ce` 是 legacy closure/platform，**A1 与实际 backend 来自 integration 角色**，
  两者不可互代；需分角色并记录内嵌 hash。UI 两个文件 hash 只锁契约补丁，
  不代表整棵 dirty UI 的实际运行产物。


## 2026-10-26 RV26 第十六轮：装配取证结果（两层同载 + 真实 ExtHandler）

### 1) 修正取证夹具

新增 `BankRootAssemblyForensicsTest`（提交 `3a58bd6`）：

- 同时加载 **A1 提供层** `BusinessResultAutoConfiguration` 与
  **ext 绑定层** `BankBusinessResultCaptureAutoConfiguration`；
- 使用真实根入口 `JiuwenCoreAgentExtHandler`；
- **不预设 factory**，缺绑定会直接暂露。

结果（集成测试 1/1 绿，`evidence/assembly-forensics-1.log`）：

| 断言 | 实测 |
| --- | --- |
| `getBeansOfType(BusinessResultCaptureFactory)` | 1 个，类型 `BankBusinessResultCaptureFactory` |
| `handler.getBusinessResultCaptureFactory()` | 与上面同一实例（`isSameAs`） |
| 真实 `query()` 后 `request.getBusinessResultCapture()` | 非空，`scope() == "DEMO"` |
| `request.getBusinessResultContext()` | `null`（handler 不自造已验证上下文） |

**结论：factory 提供、绑定、请求级 capture 三段均成立**，不是本次确认失败丢失点。
上一轮§2 “只差根开关”与本轮推测的“factory 为空”均已排除。

### 2) 撤回“只剩唯一未证点”

仍需逐边界验证（不能从已排除项反推“剩下都好”）：

1. **内部续接请求**（`buildBatchResumeRequest` 产物）是否带 capture/context；
2. **聚合写入对象**是否就是冻结时读的那个 request；
3. **成员实际状态**（FAILED？类目？验签结果？绑定？），而非靠友好文案反推；
4. **冻结前失败候选**：`BusinessResultFailures.candidate` 在真实 capture + 真实投影下是否非空；
5. **委派形态**：根侧 `intent_match` 经 `BankIntentFunctions` 返回
   `InvokeToolAction("a2a_delegate")`，而根侧**未注册 `BusinessResultRail`**（仅叶端注册）；
   这条差异需在真实链上确认它是否就是缺失操作的原因。

### 3) 下一步（按§11 不变）

真实链用模型桩 + 真实 `JiuwenCoreAgentExtHandler` + 原根 rail（`BankToolAuditRail`/
`IntentOnlyToolVisibilityRail`/`TaskPlanningRail`/`BankPlanProgressRail`）+ 原叶端确认轨，
**query 与 stream 两腿**各跑一次确认后停叶；断根 FAILED、同码、
**本次输入只结算一次**（不吞此前的 WAITING_USER 事件）。
定位到第一丢失边界后只修那一处。


## 2026-10-26 RV26 第十七轮：首个丢失边界已证并修复（轮次信号）

### 1) 丢失边界（代码级已证）

`streamQuery`/`query` 的顺序是：`prepareTask(request)` → `tryResumePending`（协调器结算批次并聚合）
→ 才轮到 `agentHandler.streamQuery`。而受信 capture 原来只在 `runnerSession()`（Handler 运行时）
创建，`VerifiedBusinessResultAggregation.apply` 的首行 `enabled` 又要求请求已带 capture。

于是**纯续接轮**（确认后叶端已挂）的顺序是：聚合先跑、capture 还没有 ⇒
`enabled=false` ⇒ 零操作 ⇒ 投影停在 `WAITING_SOURCE/NO_EXTENSION` ⇒ 候选为空 ⇒ 根 `COMPLETED`。
这与原生 `sxferR92958427` 第三轮完全一致。首次派发失败（`source-transport-down`）不犯这个错，
因为那轮 Handler 已经跑过、capture 已存在。

### 2) 修复（只改这一处）

`JiuwenCoreAgentHandler` 重写 `prepareTask`：轮次开始就 `resolveBusinessResultCapture(request)`（幂等：
已有或恢复的 capture 优先），然后调基类默认实现。query 与 stream 两腿都经 `prepareTask`（
编排器 263/334 行），所以两腿同时覆盖。未改归约、未改 rail、未给根补新记录。

### 3) 证据

| 用例 | 结果 |
| --- | --- |
| `JiuwenCoreAgentHandlerCapturePrepareTest`（新） | 修复前 **RED**（`capture-prepare-red.log`），修复后 **GREEN**（`capture-prepare-green.log`） |
| `confirmResumeTransportFailureResumesRootWithFailureResult`（扩展） | 新增断言全绿：聚合 context 落在**入口请求**上、操作为 `FAILED/REMOTE_UNAVAILABLE/REMOTE_ERROR_CODE`、冻结前候选非空、`apply(COMPLETED)` ⇒ **FAILED**（`m2-chain-green.log`） |
| 回归 | Handler 三类 40/0；编排+协调+聚合 **97/0** |

### 4) 边界声明（不超报）

本轮 GREEN 覆盖：真实 `JiuwenCoreAgentExtHandler`与两层自动配置（装配取证）、
真实协调器的两次外部输入与真实进程容器（聚合→context→候选→根 FAILED）。
**尚未覆盖**：`BankDemoAgentFactory`/`HarnessFactory` 真实 DeepAgent 动态委派整链（需模型桩注入）、
原生窗口重跑、Outbox 单次结算断言。

### 5) 下一步（不动当前窗口）

已重打 `bank-intent-agent-runtime-0.1.2.jar`（16:44，153,664,959 字节）。下一轮：用 18210 端口
另起一个根（独立 outbox/workspace）+ 18311 网关，对着同一批叶子跑“先确认、再停转账叶”，
断第三轮 `FAILED` + 同码 + 单次结算（保留前轮 WAITING_USER）；不影响当前 18200 窗口。


## 2026-10-26 RV26 第十八轮：原生重跑证实——prepareTask 修复不覆盖这条路

### 1) 隔离窗口（不动 18200）

- 新根：重建的 `bank-intent-agent-runtime-0.1.2.jar`，端口 18210，独立
  `root-outbox-rv26.db` 与工作目录；内嵌 adapter 类已核含 `prepareTask`。
- 新网关：18311 → 18210。

### 2) 实测（叶端停机）

| 轮 | 输入 | 结果 |
| --- | --- | --- |
| 1 | 我想转账 | THINK 流 + `INTERRUPTED 请问您想转账给谁？…` |
| 2 | 转给赵六 100 元 | `INTERRUPTED 请确认是否向赵六转账100元。` |
| 3 | 确认（转账叶 18202 已停） | `CHUNK 当前服务暂时不可用…` + **`COMPLETE`** |

**与修复前完全一致**。故 `prepareTask` 修复对这条原生链**无效**。

### 3) 原因（结构性）

根侧 `intent_match` 返回 `InvokeToolAction("a2a_delegate")`，由 **`A2ADelegateRail`**
（`agent-service-adapters-agentcore-ext`）在 Agent 内部**同步**执行远程调用；失败时它自己
组织友好文案返回给模型，模型正常结束。**这条路不产生 a2a_delegate 中断**，
因此：无批次 ⇒ 无 `VerifiedBusinessResultAggregation` ⇒ 无 FAILED 操作 ⇒ 无失败候选 ⇒ 根 `COMPLETED`。

之前的 `source-transport-down` 之所以能 FAILED，是因为那个垂直测试用的是**提供中断的
router 桩**，走的是编排器分支，不是真实 rail 分支。

### 4) 下一步（唯一）

在 `A2ADelegateRail` 失败分支上，把远程失败记为受信操作（`FAILED` +
`REMOTE_*` 真实码 + `REMOTE_ERROR_CODE`）写入 request 的 capture，使
`BusinessResultFailures.candidate` 非空 ⇒ 根 FAILED。同步补单元测试，重建后在 18210 重跑同一场景。
`prepareTask` 修复保留（它对批次中断路径仍有效且有 RED/GREEN），但不再当作本事例的修点。

窗口复原：18202 已重启（需 `C://Python312//python.exe` + jdk PATH）；18210/18311 为本轮临时实例。


### 5) 第十八轮补：根日志把丢失点再收窄一层

`rv26-root/root.log` 实测（不是推断）：

```
Orchestrator streamQuery START            × 5        # 编排器确实在链路上
Remote invocation state                   × 8        # 协调器确实跑了批次
A2ADelegateRail - created interrupt toolCallId=call_… agentName=transfer-agent
A2ADelegateRail - rejected resumed invocation        # 恢复不经 rail，符合设计
BANK_DEMO_TOOL_RESULT tool=a2a_delegate
  result={ok=false, code=REMOTE_UNAVAILABLE, message=ConnectException, remoteAgentId=transfer-agent}
```

结论修正：**运行时确实把 `{ok=false, code=REMOTE_UNAVAILABLE}` 交回给了根 Agent**（与单元结果一致），
但根侧的投影仍为 `WAITING_SOURCE/NO_EXTENSION`。因此丢失发生在**协调器结果与根冻结之间**，
不在传输、不在 rail 拒绝、也不在页面展示。下一层待证两点：

1. 这个应用里 `prepareTask` 是否真被调到（该应用的 handler bean 是 `JiuwenCoreAgentExtHandler`，但仍需确认编排器拿到的是同一个实例）；
2. 聚合时\u6210员状态是否真为 `FAILED`（若被记为 `COMPLETED` + 带 `{ok=false}` 结果，
   `remoteFailureProjection` 的 `state==FAILED` 前提不成立，也会得到 `NO_EXTENSION`）。

两点都可用一行受控日志在下一轮定量，不需要再猜。


## 十五、prepareTask三轮复核现行

第一轮efc只改基类，真实Ext覆盖prepareTask且不super，singleton直接返回；本轮只读源码+独立JVM已复现base capture=true、Ext=false/预期断言exit1。新编排测试预set capture并手动归约，不能证明生命周期准备和根Outbox。第二轮“同步rail无批次/唯一修点是rail失败分支”作废；第三轮中断/协调器证据有效但须同轮身份相关。

按接力计划/补测§12：真实Ext prepare RED→复用幂等准备并保token/忙拒/异常释放→真实工厂/原rail query+stream→生产聚合/候选/冻结/单Outbox→必要fresh/新冻结/18210原UI与Span/Replay。M4、原pending取消继续；82/4/7/1不变。18210与18200共享叶子，停叶不可称原窗口完全不受影响。


## 2026-10-26 RV26 第十九轮：Ext 入口修复后**原生整链 GREEN**

### 1) 定位纠正（采纳复核）

`efc8a6b7` 只改了父类 `JiuwenCoreAgentHandler.prepareTask`，而真实入口
`JiuwenCoreAgentExtHandler` **自己覆盖了 prepareTask 且从不调父类**（单例直接 return）。所以父类修复
在生产路径上不生效——这解释了“父类测试绿、包内有新方法、原生仍 COMPLETE”。

同时记录两处口径纠正：

- 编排测试手工设 capture 并直接调 `BusinessResultFailures.apply`，只证“已有 capture 时可用”，
  不证生产生命周期与根 Outbox；
- `A2ADelegateRail` 的 `reject(resumeInput)` 是把远端结果交回工具链，**不是业务拒办**，
  不应在那里按 raw Map 新造受信失败操作。

### 2) 修复（`17d1bc8b0`）

`JiuwenCoreAgentExtHandler.prepareTask` 在**所有分支**先 `resolveTaskCapture(request)`（幂等：
已有 capture / 已有快照恢复依旧优先；快照被拒时只记 warn，不阻断入口），
并**保留 busy 拒绝、token 所有权、异常资源释放**。

证据（`JiuwenCoreAgentExtHandlerPrepareTaskCaptureTest`，覆盖 singleton / managed / restored-snapshot）：
无修复 **RED 3/3**（`ext-prepare-red.log`），有修复 **GREEN 3/3**（`ext-prepare-green3.log`）。

### 3) 原生重跑（新 jar，18210 + 18311，不动 18200）

| 轮 | 输入 | UI SSE | 平台记录 |
| --- | --- | --- | --- |
| 1 | 我想转账 | `INTERRUPTED 请问您想转账给谁？…` | `waiting_user` |
| 2 | 转给赵六 100 元 | `INTERRUPTED 请确认是否向赵六转账100元。` | `waiting_user` |
| 3 | 确认（转账叶 18202 已停） | `CHUNK` + **`ERROR`**，`businessResultCode=REMOTE_UNAVAILABLE`，`outcome=error`，**无 `COMPLETE`** | **`failed`**，`AVAILABLE`，操作 `FAILED / REMOTE_UNAVAILABLE / REMOTE_ERROR_CODE` |

满足本事例判据：根 FAILED、真实码、UI 不再假 COMPLETE、**每个输入只结算一次**（三轮三条），
前两轮 `WAITING_USER` 完整保留。

### 4) 待办

- 本轮未做：批次快照在 prepareTask 后回灌的负控、真实链的**query 腿**、M4 活动双 turn、原 pending 取消。
- 窗口：18200–18205 全开（18202 已恢复）；18210/18311 为本轮临时实例。
- 账本仍 82/4/7/1；本事例按 EVT-06/SCT-04（仍需精确 Tool Span ERROR 与 Trace/Replay）。


## 2026-10-26 RV26 第二十轮：恢复顺序负控 + **查询腿原生 GREEN**

### 1) 恢复顺序负控（提交 `09612068`）

`VerifiedBusinessResultAggregationTest.earlyCaptureDoesNotMaskTheRestoredBatchContext`：
轮次开始已准备 capture（携带 `CANCELLED` 确认操作），之后才回灌批次快照
（带 `verifiedBusinessContext`）。断言：合并后**两边操作都在**（`CANCELLED` + `REMOTE_ERROR_CODE`），
且 `BusinessResultFailures.candidate` 仍非空——即提前创建 capture 不会遮住原确认/恢复状态。
`VerifiedBusinessResultAggregationTest` **11/11 绿**。

（具体数据说明：首次写的假策略恒返 null，断言自身失效；修正为按 `REMOTE_ERROR_CODE` 识别后才真正校验“是否被遮住”。）

### 2) 查询腿原生（同一个新 jar，18210，直接 POST `/query`，不经网关）

| 轮 | 输入 | HTTP | 平台事件 |
| --- | --- | --- | --- |
| 1 | 我想转账 | 200，`_interrupt` 询问收款人 | `waiting_user` |
| 2 | 转给赵六 100 元 | 200，同一 `toolCallId` 的确认 `_interrupt` | `waiting_user` |
| 3 | 确认（叶端已停） | **500**（非流式失败面） | **`failed`**，`AVAILABLE`，`FAILED / REMOTE_UNAVAILABLE / REMOTE_ERROR_CODE` |

与流式腿一致：根 FAILED、真实码、每输入一条事件，前两轮 `WAITING_USER` 保留。
非流式路径下失败轮以 HTTP 500 表达（而非 SSE `ERROR`）；应用展现走网关流式腿，不影响 UI 契约。

### 3) 待办

- M4“A 已冻结、B 未冻结”barrier 与公开 Handler 双 turn；原 pending 取消；
- 一次必要 fresh + 角色源锁（A1/backend/ext/runtime/UI/gateway/launcher）+ 原 UI 集中验；
- SCT-04 仍需精确 Tool Span ERROR 与 Trace/Replay；账本仍 82/4/7/1。

窗口：18200–18205 全开（18202 已恢复）。


## 2026-10-26 RV26 第二十一轮：M4 活动期 barrier 绿；原取消原生实测暴露新缺口

### 1) M4“A 已冻结、B 未冻结”（提交 `f1ed1ec0f`）

`lateEventOnAFrozenTurnDuringAnActiveTurnStaysOutOfBoth`：A 冻结并 append 后，B 仍在流（**未冻结**），
此时向 A 旧 observer 发迟到 delta 与 body；断言 A 快照逐字节不变、B 仍计 9 次
（不变 10）、A `truncated=false`、两条事件无推理原文。`SessionInputBoundaryTest` **18/18 绿**。

### 2) 原 pending 取消原生（sid `rv26c1`，叶端在线）

| 轮 | 输入 | UI SSE | 平台记录 |
| --- | --- | --- | --- |
| 1 | 我想转账 | `INTERRUPTED` 问收款人 | `waiting_user` |
| 2 | 转给赵六 100 元 | `INTERRUPTED` 请确认 | `waiting_user` |
| 3 | 取消 | `CHUNK×3` + `COMPLETE`，文案“您的转账操作已取消…” | `completed`，`WAITING_SOURCE`，**无任何操作** |

已满足：
- **零资金执行**：叶端日志确认收到该轮（taskId … conversationId=rv26c1），但无任何转账工具执行记录；
- 根以 `COMPLETED` 收尾，未发运行时取消（无 `CANCELLED` 事件）。

**未满足（SCT-06 不能签）**：平台投影里**没有** `CANCELLED` 操作、也没有
`CONFIRMATION_STATUS` 码源。取消确实到了叶端的确认轨（rail 层单元测试已证 CANCELLED 条目），
但该条目**没有传到根的投影**。下一步只查一件事：叶端取消是否因“无成功回执”
而不发签名扩展，以及根在无扩展时是否应从 rail 本地补一条 CANCELLED。

### 3) 待办

- 修上述取消链并在 18210 重跑 rv26c1；之后一次 fresh + 角色源锁 + 原 UI 验收；
- SCT-04 仍缺 Tool Span ERROR 与 Trace/Replay；账本仍 82/4/7/1。


### 取消缺口的进一步定位（静态）

编解码**支持**取消：`BusinessResultExtensionCodec.OUTCOMES` 含 `CANCELLED`；
且 `CODE_SOURCES` 含 `CONFIRMATION_STATUS`，并要求 `outcome==CANCELLED && code==CANCELLED`；
`BusinessResultProjectionEncoder` 同样支持（含 `confirmation_decision` 的 `CONFIRMED/CANCELLED`）。

所以缺口**不在契约层**，而在叶端是否发出该扩展：取消条目无成功回执（合同允许空回执），需查
`BusinessResultRail` / `BusinessResultTaskTransport` 在“只有 CANCELLED 条目”时是否仍把扩展挂到返回的 Task 上。
若不挂，根就只能得到 `WAITING_SOURCE`——这就是本次原生 `rv26c1` 的观测。

- 叶端扩展挂载点已定位：`BusinessResultTaskTransport` 第 104 行——有 capture 就用它的 `projection()`，
  否则固定 `waitingSource("NO_EXTENSION")`。因此取消轮得到 `WAITING_SOURCE` 说明：
  **叶端确认轨写入 CANCELLED 的那个 capture，与这个 request 上的 capture 不是同一个**（或轮次
  未建 capture）。下一步只需在叶端打一行身份日志（`capture@hash`）对齐两边即可定案。


## 十六、Ext后七轮取消出口复审现行

17d Ext修补原生query/stream失败正证据保留，已只读核rv26b1/rv26q1各3条SENT、2等待+1失败同码。M4 f1ed活动交错有效；正式仍82/4/7/1。

本轮实测新P1：真实ObservedConfirmationRail构造取消entry的confirmationDecision=REJECTED，codec只收CONFIRMED/CANCELLED，真实encode拒绝；仅映射CANCELLED同投影成功。组件原断言REJECTED掩盖跨模块不一致。先修适配输出/registry恢复口径，走签名Task及根验签，不扩wire白名单、不根侧猜取消。

第七轮“A2A直调Handler无prepare/确认轨在runnerSession前拦截”与源码冲突；暂停该入口补capture提案。冻结是每Execution，不跨输入复用，禁止重冻。096恢复11项只证手工capture+verifiedContext，不代真实captureSnapshot延后回灌恢复。按计划/补测§13一体收出口/恢复、M4公开链与SCT04 Span/Replay，再一次必要fresh冻结原生验收，新sid保旧失败。

- 操作纪律：临时根 18210 / 临时网关 18311 靠本会话后台任务托管，**任务结束或空闲即被回收**（实测退码 127/15）。
  因此下一次不再单独预热：把「启根 → 跑三轮 → 断言 → 停根」写成**一个**后台任务，
  避免空闲被收。主窗口 18200–18205（supervisor 常驻）不受影响，已复核 6/6 OPEN。


## 十六·补（2026-10-27 23:50，接手复核）：取消出口 P1 已由 8f66819 修复并在冻结窗口与正式主窗口双绿

接手时十六节停在「先修适配输出」；复核提交脉络与产物后确认该 P1 **已修复并双窗口原生验收通过**，本节补记现状：

### 1) 修复本体（此前已提交，未及回写本节）

- `mobile-ai-bank-demo`（codex worktree，branch `codex/jiuwen-integrated-1025`）提交 `8f66819`
  「fix(jiuwen): project rejected confirmations as signed CANCELLED business results」（10-26 20:56）：
  `ObservedConfirmationRail` 在落 registry 与取消 entry 前把观测词 REJECTED 归一为 wire 词 CANCELLED
  （`businessDecision = REJECTED ? CANCEL_STATUS : CONFIRMED ? CONFIRMED.name() : null`，INTENT_CHANGED 不落），
  与 `BusinessResultExtensionCodec` 确认决定白名单 `CONFIRMED/CANCELLED` 对齐；不扩 wire 白名单、不根侧猜取消。
- 组件测试同步改断言（`BankConfirmationDecisionTest`：entry.confirmationDecision==CANCELLED、
  registry==CANCELLED、恢复口径==CANCELLED；sink Observation 保留观测词 REJECTED）。
  接手后在旧线（closures/platform）做 RED→修复→GREEN 的独立复核：139/139 绿（codex worktree 新线）；
  旧线证据已还原，不保留分叉修改。
- runtime 侧钉死契约（本轮新增，`closures/.../runtime` = `closures/r32/runtime`）：
  `BusinessResultExtensionSemanticTest` 新增 2 用例——
  ① 精确取消 entry（CANCELLED/CANCELLED/CONFIRMATION_STATUS + decision=CANCELLED）encode/decode round-trip 通过；
  ② `REJECTED`/`INTENT_CHANGED` 观测词上 wire 必须 encode 拒绝（防白名单反向扩大）。该测试类 6/6 绿；
  同批回归 `BusinessResultTaskTransportTest` 9/9、`BusinessResultA2aContractTest` 13/13
  （签名 Task + 根验签链 + quarantine 路径）。

### 2) 冻结窗口原生验收（此前已跑，未及回写；产物在 tmp/test/jiuwen-cancel-closure-1026/）

- 冻结 `freeze/sut-manifest-experiment.json`（00:18，platform=d945b88 已含 8f66819）；
  `frozen-native-summary.json`（00:34）sid=`cx1027cancel2`：轮1/2 `WAITING_USER/SENT/WAITING_SOURCE` 零操作，
  轮3 `COMPLETED/SENT/AVAILABLE` + `CANCELLED/CANCELLED/CONFIRMATION_STATUS/confirmation_decision=CANCELLED`
  （execute_transfer，服务端 op 身份）；`frozen-cancel-final.sse`（00:23）第三轮「您的转账操作已取消」+ COMPLETE。
- **十六节「本轮实测 REJECTED」定性更正**：该现象来自 20:53 构建的 transfer 叶 jar 内嵌的**旧 business-result
  class**（修复文件先落盘后提交，jar 构建 20:53 早于提交 20:56 的判断不成立——经反编译核对，
  现行 repo 内 0.1.2 jar 与旧 transfer jar 内嵌 class 字节一致且**均含** 8f66819 归一逻辑
  （javap 可见三元归一 + ifnull 保护）。即实测对象应为更早构建的组件基线；以冻结窗口与主窗口双绿为准。

### 3) 正式主窗口（cf10 release，账本 82/4/7/1 载体）原生复验（本轮新增，sid=`cx1027main3`）

主窗口 18200（intent 根，release-cf10 jar）+ transfer 叶 18202 常驻；`main_window_cancel_verify.py` 三轮
POST `/v1/query`（流式，零 error）。四面证据：

| 面 | 轮1 我想转账 | 轮2 转给赵六100元 | 轮3 取消 |
| --- | --- | --- | --- |
| SSE（main-r*.sse） | 无 error，询问收款人 | 无 error，请确认 | 无 error，「转账操作已取消」 |
| UI 回放（main-replay-dom.txt） | 等待用户补充 | 等待用户补充 | 已完成 |
| API 呈现（main-session-api.json） | waiting_user | waiting_user | completed |
| **Outbox 投影（root-outbox.db ro）** | WAITING_SOURCE 零操作 | WAITING_SOURCE 零操作 | **AVAILABLE + CANCELLED/CANCELLED/CONFIRMATION_STATUS/dec=CANCELLED** |

产物：`main-native-summary.json`（verdict=MAIN_WINDOW_NATIVE_GREEN）、`main-r1/r2/r3.sse`、
`main-session-api.json`、`main-replay-dom.txt`。UI 登录用 `native/admin.local.json` 的 r32review
（accounts.local.txt 的 jiuwen-admin 在 r32 库中无效）。

### 4) 由此更新的挂账

- ~~取消出口 wire 词汇~~ **已闭**；正式账本口径待下一轮批量验收刷新（本轮未重跑全账本）。
- 二十轮/二十一节其余待办不变：SCT-04 精确 Tool Span ERROR 与 Trace/Replay、M4 公开 Handler 双 turn、
  一次必要 fresh + 角色源锁 + 原 UI 集中验收。


## 十七、R33 复核响应第一批（2026-10-28 凌晨，runtime `13369085`）

对照《Task3三批与SCT04影响复核-1027》施工顺序，第一批完成：

### 1) R33-01/02 修复（runtime `13369085`，等待后同代次重验）

`RemoteInvocationBatchCoordinator.resume` 的 bounded receipt wait：等待返回后**从 refreshed shadow 重读 batch 并做同代次校验**（batchId + inputBoundary 的 turn/producer/session，与 `preserveRootSettlement` 的 `sameInputIdentity` 同一判据）。三态受控拒绝：
- `INPUT_SETTLEMENT_PENDING`：超时 / 删影（原有语义保留）；
- `INPUT_SETTLEMENT_SUPERSEDED`：等待期间换代（新输入/新 owner 接管影子）——旧请求拒绝，不恢复旧 rawBatch、不借新锚点；
- `INPUT_SETTLEMENT_SHADOW_LOST`：Task 存活但 settlement 字段消失——失效语义，永不读作成功。
batch 与围栏锚点自此**同源**（同一 shadow 的一次有效读取同时生成待恢复 batch 与锚点）。不改两阶段合同、不放宽 digest、无「睡 2 秒总能好」假设。

### 2) R33-W01..W06 确定性回归（`RootSettlementReceiptWaitTest`，7 用例全绿）

| 用例 | 判定 |
| --- | --- |
| W01 同代次 receipt 等待中落地 | 放行、恰好一次合法 dispatch、receipt 字段全验 |
| W02 receipt 不来 | 2s 超时 `INPUT_SETTLEMENT_PENDING`、零 dispatch |
| W03 等待期间同 key 换新 batch/输入 | 旧请求 `INPUT_SETTLEMENT_SUPERSEDED` 拒绝、peer 影子逐字节不变、零 dispatch（**R33-01 实证**） |
| W04 等待期间 settlement 字段消失 | `INPUT_SETTLEMENT_SHADOW_LOST` 拒绝、零 dispatch（**R33-02 实证**） |
| W04b 等待期间删影 | 保持 `INPUT_SETTLEMENT_PENDING` 受控拒绝 |
| W05 等待期间线程中断 | 立即受控结束（耗时 ≪2s 窗口）、零 dispatch；中断标志以「提前受控结束」观测断言（线程终止后 `isInterrupted` 恒 false，不可直接断言） |
| W06 双 coordinator 等同一 receipt | 各自恰好一次 dispatch；shadow 写 CAS 恰好放行一个结算、另一个 `REMOTE_BATCH_SHADOW_FENCED` 受控失败（无静默双写） |

回归：结算测试族（Coordinator 45 + ShadowRace 6 + Persistence 5 + Mapper 等）全绿。

### 3) W07/W08 处置

- W07（真实 query/stream 连发）的**等待语义已由 W01+W06 覆盖**（receipt 完成所需执行器不被 waiter 阻塞：W01 的 ACK 在等待窗口内完成）；集成层编排测试（A2AEnabledServeOrchestrator 三轮 + finishDurably 窗口注入）因与 runtime 内部 claim/删影时序深度耦合、夹具脆弱，**不作为判定证据保留**；原生连发回归并入 W08 的原生批次（主窗口 cx1027main3 三轮已证该链路）。
- W08（新 Runtime 精确 Tool/Trace/Replay 影响回归）：**六包重建进行中**（runtime 三提交 622e205d/e673bf4f/13369085），完成后按一次源锁生成新 release 清单，再跑原生四 trace 与原 Replay，齐备后才逐案签 SCT-06（账本维持 85/2/6/1 不动）。


## 十八、R33-W08 原生影响回归（2026-10-28 凌晨，R33 候选窗口）

**候选窗口**：六包 `release-r33`（runtime 13369085 / solution 4188af648 / core ac367478 / platform 007541c，四源 clean，SHA 清单 `r33-freeze/sut-manifest-r33.json` + `release-r33/sut-manifest-r33.json`）经 launcher 全部校验（role/module/SHA/内嵌 core-ext-app）后原生起栈，六 agent 18200-18205 + gateway 18310 + backend 9090（schema-1.1 jar，库仍 r32 native db，账号 r32review）+ collector 4318 + UI 8765/18478。

### 精确 Tool Span 三腿（复用 R32 `NativeToolSpanOracle`，不重做旧定位）

| case | 轮次 | oracle | 投影 |
| --- | --- | --- | --- |
| r33tool-ok1（普通查询成功） | 1 轮 | **PASS** tool OK spans=12 | — |
| r33tool-ok2（确认成功、叶在线） | 3 轮 | **PASS** tool OK spans=9 | WAITING×2 零操作 → AVAILABLE + `COMPLETED/COMPLETED/TOOL_STATUS/CONFIRMED` |
| r33tool-err2（确认后停叶） | 3 轮 | **PASS** tool ERROR spans=8 | WAITING×2 零操作 → FAILED / REMOTE_UNAVAILABLE |

oracle 断言：恰一个 `tool.a2a_delegate` 且终态正确、父为 chain.*、chain 父为 SERVER、恰一次 `sub_agent.dispatch` 且状态一致、其余 chain/LLM 无 ERROR 污染。
教训：oracle 必须在 span 全部落库后执行（批次内立刻跑会因 span 未齐假红）。

### Trace/Replay

- r33tool-ok3（新 backend 下重跑普通腿）：oracle PASS、outbox delivery=**SENT**、UI 会话 API 200 `completed`（8765/r32review）。
- 部署插曲：supervisor 首次拉起的主仓旧 backend 把 schemaVersion=1.1 事件全部隔离（delivery=DEAD）——与 R32「误用主仓旧源码构建 backend」同因；换 R32 实测 jar（maven-targets target-20261027-091201）后 SENT。r32/solution 为独立旧克隆（非 junction），launcher 的 closure-root 必须指向 `closures/bank-result-consumer-1019`。
- 传输小坑：本会话 bash 后台任务的子进程随任务结束被回收 → launcher 必须与 `while true; do sleep 30` 合并为一个常驻后台任务。

### SCT-06 重签前置清点

- W01-W06 确定性回归 ✅（§十七）；W08 原生影响回归 ✅（本节）；候选源锁 ✅（§十七）。
- 剩余：CF05-08 真实统一恢复夹具（第 2 步）、持久化部署同 sid 原 UI 重启恢复（第 3 步）。齐备后逐案签 SCT-06 并复算 94。


## 十九、R33 第二批：CF02/07/08 真实故障门（2026-10-28 早晨，platform `86553d5`）

对照审核第 2 步，P 层资金故障门在 `BankConfirmationRecoveryProcess`（双 JVM + SQLite 真实 checkpoint + 计数装饰器）上补齐：

### 1) N9-CF02 受控 clock（组件级 + 进程级）

- 组件级（BankConfirmationDecisionTest 新增 2 例）：**预置 500ms 前的等待起点** → rail 实测 `waitMs ≥ 400`（真实时钟推进，非 0 非 seed）；**负控：等待起点倒退 1h** → `waitMs=null`（绝不伪造 0 或负值）。
- 进程级（sameProcess）：interrupt 与 resolution 是两个请求，等待起点不跨请求存活——`waitMs=null-or->0` 为合法跨请求形状（0 仍被禁止）。

### 2) N9-CF07 body 进入后硬崩（歧义保 claim，不自动重跑）

新注入 `--crash-after-body`（BODY_ENTER 落盘后 `halt(9)`）：第二 JVM 确认轮硬崩（exit 9，CRASH_INJECT body_entered）；第三 JVM `--phase=recover` 只开 checkpoint 不发输入——断言 **`CLAIM_HELD_PENDING_VERDICT`**：interruption 仍 pending、`bodyEntersTotal=1`（恰好一次）、`sideEffectCommitsTotal=0`。歧义执行保持 EXECUTING 待裁决，不自动重跑。

### 3) N9-CF08 副作用提交后硬崩（DEMO marker 重放，零重入）

新注入 `--crash-after-commit`（SIDE_EFFECT_COMMIT 落盘后 halt(9)）：下一 JVM 重试确认轮——**计数器装饰读取独立持久 marker**（BODY_ENTER/SIDE_EFFECT_COMMIT 行数配对）→ **`BODY_REPLAY` 重放**（依已提交标记返回，不重进资金 body）：断言 `bodyEnters=0`、`sideEffectCommits=0`、`bodyReplays=1`、interruption 清除、outbox 两行（原 WAITING 事实 + TURN_COMPLETED）。确认 gate 接受 `once` 或 `replay` 两条受控完成路径。**该用例先红后绿：原先的恢复重试会第二次进入资金 body（重入风险），marker 幂等重放是本轮补上的语义。**

### 4) 回归与提交

business-result 全模块 **143/143 绿**（含 8 条双 JVM 进程用例 + 13 条确认决策组件用例）。platform 仓提交 `86553d5`。

### 5) 剩余（第 2、3 步收尾）

- CF05/06 的 **Redis Task + 真实 capture 工厂协同腿**（当前 Redis 测试仍为快照传递子证据）；
- 持久化部署同 sid 原 UI 重启恢复（第 3 步）；
- 齐备后逐案签 SCT-06、复算 94。


## 二十、R33 第三批：CF05/06 Redis 协同腿（2026-10-28 早晨，platform `a824c29`）

对照审核 R33-04 的补证要求，`BankConfirmationShadowRestartTest` 新增**未决协同腿**：

### 用例：未决 Task 经真实工厂跨重启恢复，恢复后才决策并恰好执行一次

1. **Runtime-A**：真实 `BankBusinessResultCaptureFactory.create` 产出**未决 capture**（registry 已登记 operation、**无决策、无 frozen、无 accumulator 条目**），快照以真实 encode 形状进 shadow metadata；batch=`WAITING_INPUT`、member=`INPUT_REQUIRED`（未决语义）。
2. **真实 redis-server 重启**（save + shutdown + 复起，数据经 RDB 存活）。
3. **Runtime-B**：确认输入经真实 `coordinator.resume` 恢复 → dispatch 到叶端 → **叶端从持久 Redis shadow 读取快照 → 真实 `factory.restore` → 此刻才 `recordConfirmation("CONFIRMED")`** → 执行计数恰好一次。
4. **第二次确认输入不再到达叶端**（幂等：恢复后的批次不再派发）。

断言：restore 后 operationId 守恒、决策为恢复后记录（seed 中不存在）、`attempt=1`、leafCalls=1→1。

### 判定口径

- 原 CF05/06 两例（已决快照传递）保留为 **Redis 传输子证据**；
- 本协同腿补上**真实工厂 restore + 恢复后才决策 + 执行计数**三要素，**CF05/06 的「两段局部成功」缺口闭合**；
- 加上 §十九 的 CF02/07/08，**审核第 2 步的 P 层真实恢复夹具全部落地**。

### 回归与提交

business-result **144/144 绿**。platform 仓提交 `a824c29`。

### 剩余

仅第 3 步：**持久化部署**（checkpointer=sqlite 持久化接入真实窗口）同 sid 原 UI 重启恢复 + 原 Replay，齐备后逐案签 SCT-06、复算 94。


## 二十一、R33 第四批：持久化部署同 sid 原 UI 重启恢复（2026-10-28 上午）

对照审核第 3 步，redis 持久化部署 + 同 sid 原 UI 重启恢复完成：

### 1) 持久化部署（单一开关）

`--openjiuwen.service.middleware.checkpointer.type=redis` + redis 端点属性（16380 专用实例）同时持久化 **Core checkpointer（RunnerConfig）与 A2A TaskStore（影子/回执/claim）**（`A2AAutoConfiguration:160` + `MiddlewareAdaptersAutoConfiguration` 自动装配链）。六 agent 以 R33 候选冻结包（release-r33，SHA 校验链 launcher）+ 持久化选项起栈；变体脚本 `start-consumer-r33p.py`、`restart-root-transfer-r33p.py`（根+叶单重启）。

### 2) 同 sid 原 UI 重启恢复（确认腿 = 全绿）

原手机 UI（18478 vite → gateway 18310 → root /query）驱动：轮1「我想转账」→ 轮2「转给赵六100元」（等待确认，outbox WAITING_USER/WAITING_SOURCE）→ **kill root+transfer → 同参重启** → UI 会话对话框切回同 sid（`sf53bbaf702f4`）→ 轮3「确认」→ **「转账已成功执行，收款人为赵六，金额为100元」**，outbox 投影 COMPLETED。

### 3) 取消腿（业务/结算/投影全绿 + 一个观测面发现）

同流程（sid `s98289fe1039f`，一步式「帮我转100元给赵六」→ 等待确认 → 重启 → 「取消」）：

- **叶端恢复并真实取消**（batch COMPLETED，tool result「好的，已为您取消转账」）；
- **结算完成**：outbox seq2 = `COMPLETED/AVAILABLE + CANCELLED/CANCELLED/CONFIRMATION_STATUS/dec=CANCELLED` **SENT**，seq3 事件 SENT——持久化恢复后取消的落账与 ACK 全通；
- **原 Replay**：obs UI API 双会话 200——确认腿 3 轮（waiting×2→completed）、取消腿 3 轮（waiting→completed→completed）；
- ⚠️ **观测面发现（待办）**：取消恢复轮的根 ReAct 最终应答 chunk（08:30:35 LLM 完成）未达手机 UI（界面停在「已深度思考」）；业务/投影/Replay 均正确，属恢复轮应答 chunk 的 SSE 转发缺口，下一批修。另：恢复轮叶端冷恢复（redis 会话重建+LLM）约 9.5s，根 LLM 约 6.8s，测试脚本稳定窗需 ≥25s，否则提前断 SSE 会让 finish 以「无已确认根结果」跳过结算（既有语义：客户端中断不落账）。

### 4) 部署脚本坑位（复现必读）

launcher 的 `IDS` 必须用 **A2A agent 名**（`intent-bank-router`/`transfer-agent`/…），不是 manifest 模块键——`outgoing_peers` 以 agent 名为键，错名 → `BUSINESS_RESULT_PEER_NOT_REGISTERED` → 每轮 `REMOTE_UNAVAILABLE`；secrets 文件键名随 IDS，换 IDS 必须重生成；SESSION_EVENT 环境变量名 `OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN`；后台任务内子进程必须与 `while true; do sleep 30` 合并常驻，且内嵌 `&` 会被外层退出回收。

### 5) 审核四步进度

1. ✅ R33-W01~W06 确定性测试 + R33-01/02 修复（13369085）
2. ✅ CF02/05/06/07/08 真实恢复夹具（platform 86553d5、a824c29）
3. ✅ **持久化部署同 sid 原 UI 重启恢复 + 确认/取消 + 原 Replay**（本节）
4. ✅ W08 精确 Tool/Trace/Replay 影响回归（§十八）

**四步齐备，SCT-06 可逐案重签、账本 94 待复算。** 新挂账：恢复轮应答 chunk 的 UI 转发缺口（本节 3）。


## 二十二、SCT-06 重签与账本复算（2026-10-28 上午，worktree `dd2bd9f`）

审核四步补证齐备，79 详设 §11.6 准出逐项闭合（对照表见 worktree 79 详设新增 §11.7），**SCT-06 逐案重签 PASS**：

| 审核四步 | 证据 | 状态 |
| --- | --- | --- |
| 1. 622 围栏修复 + 确定性回归 | runtime `13369085`（同源重读+同代次校验，三态受控拒绝）+ `RootSettlementReceiptWaitTest` 7 用例 | ✅ |
| 2. 真实恢复夹具 | CF02 受控 clock、CF07 歧义保 claim、CF08 marker 幂等重放（`86553d5`）、CF05/06 Redis 协同腿（`a824c29`） | ✅ |
| 3. 持久化部署原 UI 重启恢复 | §二十一：redis checkpointer 单开关、确认腿全绿、取消腿 CANCELLED 投影 SENT、原 Replay 双会话 200 + **Redis 重启腿**（BGSAVE→kill→RDB 重启→60 键恢复+agent blobs 存活+窗口健康） | ✅ |
| 4. 新 Runtime 影响回归 | §十八 W08：三腿 oracle PASS + delivery=SENT + Replay | ✅ |

**正式账本复算：94 = 86 PASS / 1 FAIL / 6 NOT_RUN / 1 SKIP**（SCT-06 出列转 PASS；余 SCT-05 FAIL 单挂——真实拒办来源缺，独立门不以本批代签；NOT_RUN = EVT-10/12、SCT-03/14、FE-11、CAR-11；SKIP = SCT-07）。本次 86 与历史 Task3 撤签的 86 数字相同但证据集不同——本轮含 13369085 围栏修复、全部真实故障门、持久化部署原 UI 双腿与影响回归，00 索引已注明区别。

更新位置（worktree `dd2bd9f`）：79 详设 §11.7（重签对照表）、测试方案 §15（N9-CF01..10 证据映射）、分包计划断点行、00 索引现行段。主仓 §二十一/§二十二为过程证据与重签记录。

**新单列挂账**：恢复轮根 ReAct 最终应答 chunk 未达手机 UI（业务/结算/Replay 全对，观测面 SSE 转发缺口）。


### §二十二补一：恢复轮应答挂账定性修正（2026-10-28 上午，worktree `99b9a38`）

「恢复轮应答 chunk 未达手机 UI」经复现**重新定性**：

- 复现腿（API 驱动、同链路：一步确认 ask → kill root+transfer → 持久化重启 → 「取消」）：根应答 **「您的转账已取消。」**、outbox `COMPLETED/AVAILABLE + CANCELLED/CANCELLED/CANCELLED` **SENT**——链路全绿；
- 原取消腿 UI 实际收到 **CHUNK×1 / COMPLETE×1 / 674字**——不存在 SSE 转发缺口，只是该 674 字内容是「未匹配到可执行的银行业务或本地能力，请补充说明。」；
- **定性**：qwen3.7-flash 对该次恢复上下文的**一次应答波动**（thinking 把「取消」误解为待路由新请求、忽略工具结果「好的，已为您取消转账」按 fallback 措辞拒答）。同链路在确认腿（Leg A「转账已成功执行…100元」）与复现取消腿均正确总结，非确定性缺陷，不作 runtime 缺陷单列；观测记录保留（sid `s98289fe1039f` vs 复现 `r33p-cancel-repro`）。


## 二十三、EVT-10 五轮 oracle 全绿；EVT-12 记录 BLOCKED（2026-10-28 上午，worktree `9bebb51`）

### EVT-10（N9-ME-02 span 侧）：五轮原生 oracle PASS

R33 持久化窗口上五次有效原生请求（普通对话/查余额/转账 ask/理财/再查余额），投前基线 spans=426，逐轮增量 +12/+4/+12/+12，**每 trace 结构 oracle 全过**：

- **无时间重叠的同边界同名 span**（adapter 同边界新增=0）——根路由 chain 的「派发前路由/派发后总结」两段为时间串行的合法阶段，oracle 以 start_time 区间重叠判定真重复（首版按同父同名直接判重曾误报，已修正）；
- llm span 全部挂 chain 父（ReAct 每迭代一个为原生形状）；
- SERVER 入口每服务恰一、`sub_agent.dispatch`/`tool.a2a_delegate` 恰一；
- LLM/Tool 唯一原生 owner（tracerotel）成立。

证据：`tmp/test/jiuwen-cancel-closure-1026/evt10-five-rounds/evt10-five-rounds.json`（五轮全量 span 导出+判定）。

### EVT-12（N9-ME-03）：BLOCKED——meter OTLP 导出链路未实现

实测 `metric_fact`/`metrics_agg` 全空；全闭包源码无 `SdkMeterProvider/PeriodicMetricReader`——六 agent 只建 TracerProvider，meter rail（`OtelNativeExecutionMeter`，RUN-005 桶）无 Meter 可注入，`exporting()` 如实报关。**解除条件**：适配层新增 MeterProvider + PeriodicMetricReader + OTLP metrics exporter（六包重建 + W08/持久化影响回归），再做「同调用仅一 owner 入 metric_fact」对账。诚实缺数语义当前成立。

SCT-03 的 TOOL 子 span 唯一性与耗时独立已由 EVT-10 oracle 覆盖；计数目录子门仍挂 G-M01（待批准）。NOT_RUN 六案剩 EVT-12（BLOCKED 如上）、SCT-03（G-M01）、SCT-14（M4 批）、FE-11、CAR-11。


## 二十四、两个单列挂账闭环（2026-10-28 上午，runtime `57eccdcb`）

R32 遗留的两个 OPEN 单列项本轮闭合：

### 1) 首次 shadow 创建原子性（CLOSED）

缺口实证：`persistShadow` 首次创建走 get→save（TOCTOU），双实例并发首次创建同一 parentTaskId 的 shadow 时后写覆盖先写（compareAndSet 需要 expected 快照，覆盖不了 absent 场景）。修复：

- `ConditionalTaskStore` 新增 `compareAndSetNew(replacement)`（不存在才原子创建）；
- `RedisTaskStore`：单条 Lua `EXISTS→SETEX`（带 TTL）实现；`WriteThrottlingTaskStore` 委托实现；
- coordinator 首次创建分支走 CAS-new，败者 `REMOTE_BATCH_SHADOW_FENCED` 受控拒绝，不采纳/不覆盖胜者基线；非 Conditional store 走 synchronized get+save 兜底。

确定性回归 `RootSettlementFirstCreateTest`：双 coordinator 经共享 conditional store 并发首建——恰一胜出、败者 FENCED、store 内 shadow 携带胜者 batchId、胜者 shadowVersion 与存储一致。结算族回归（Coordinator/ShadownRace/Persistence/ReceiptWait/WriteThrottling）零失败。

### 2) 历史 ACK/500 同 ID 复投（CLOSED，backend 幂等实测）

root-outbox 现存 14 条 DEAD（历史 HTTP500 / INVALID_INGEST_ACK）。同 ID 逐条重 POST `/api/v1/sessions/events`：

- 6 条返回 `SESSION_EVENT_DUPLICATE`（backend 早已收下——INVALID_INGEST_ACK 场景的镜像：backend 已入、outbox 未见 ACK）；
- 1 条（r33tool-ok1 seq1——R32 时代 schema-1.1 被旧 backend 拒绝的那轮）**首投 `SESSION_EVENT_ACCEPTED`**（HTTP500 事件复投成功）；同 ID 再投 → `SESSION_EVENT_DUPLICATE`；
- 同 (producer, eventId) 复投回执稳定一致、inbox/fact 不双计（`existsByProducerAndEventId` → `duplicate()`，同序列异内容 CONFLICT）。

幂等语义由 backend `SessionEventIngestService` 既有实现保证，本轮以历史 DEAD 事件实测闭环。outbox 侧 14 条 DEAD 的自动重投属部署运维动作（重投 API 可用），不构成本挂账的剩余缺口。
