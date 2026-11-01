# Jiuwen Core与Workflow方案统一审核（1019）

后续现行：用户已授权比选兼容Core并重冻源锁，完整选择930308d7bb，Runtime/solution不变。详《Jiuwen-Core兼容基线比选与闭包源锁定-1019》及其source-lock.json；下文R-01“输入选择待裁决”是初审阶段，现已转为SOURCE_LOCKED_BUILD_PENDING，不将历史问题删去。余16案覆盖已由同日补充计划细化，五条消费合同仍需补齐。

本次审核覆盖Core结果保留合同、接口签名、独立闭包、Workflow详设、两份实施计划、CR/WF测试设计，以及现行94案的范围映射。已对照固定提交与本机平台/UI源码核验；仅修文档，没有创建闭包、改生产代码、编译、安装或启停服务。

结论：最小证据、独立闭包、只读Workflow和G-07边界方向保留。发现12项可影响施工或签收的缺口，已将相应设计/计划/测试补正；其中R-01的源码输入冲突仍需裁决，现有固定组合不能直接承诺进入完整银行/Workflow构建。本批新增CR/WF功能检查均未执行，正式账本不变。

## 1. 审核输入与证据

- 平台：`D:/GitHub/mobile-ai-bank-demo`，`dev-jiuwen`，本轮起点`86eb44c`；原有多批文档/精选证据修改保留。
- Core：`f9fc26896046bbc9a8fb3e033202af574550e18b`，仅使用git show/git grep/git ls-tree读取已提交树。
- Runtime：`5839b98cbc22c580b147d09b245abbbbdeefe7a4`；solution：`7de1c14ebb3d43a6af7e9dec6f078af54cb7dc53`，同样只读固定提交。
- 原手机UI：真实目录`D:/GitHub/mobile-ai-bank-ui`，HEAD `3ffd3ab`；已有未提交修改保留。本轮未运行或改其源码。
- 原Core016独立检出：HEAD `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，状态干净，仅用于核对候选API；不是获准替代基线。

关键源码证据：

1. Core固定树`core/src/main/java/com/openjiuwen/harness/rails/interrupt/BaseInterruptRail.java`第22行声明类，第35行只有旧beforeToolCall(CallbackContext)钩子；完整文件及继承链没有resolveInterrupt及approve/reject/interrupt辅助API。solution固定树`common/example/bank-intent-acceptance-demo/bank-demo-common/src/main/java/com/openjiuwen/example/bankintent/agent/BankInterruptRails.java`第43、86行覆写resolveInterrupt，第100行调用reject返回CANCELLED。存在直接源码API不匹配；未编译，不量化全部错误或猜测二进制兼容。
2. Core真实DeepAgent、TaskLoopEventHandler、CoreTaskLoopEventExecutor均在`com/openjiuwen/harness`，不在`com/openjiuwen/core/harness`。Executor的castMap、processing/completion DataFrame和iteration结果复制在handler前，单修末端不能补回已丢carrier。
3. 三个固定仓根目录均没有mvnw/mvnw.cmd。本机Get-Command定位到`D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd`；未运行Maven。solution的acceptance-tests POM默认example.acceptance.skip为true，example-acceptance profile才启用。
4. UI的src/lib/api.ts按chat后缀生成runtime-info并只读取system_key；vite.config.ts将obs-api代理写死到9090。只切业务后端目标无法隔离前端埋点。
5. 平台GraphIngestController.RunRequest采用systemKey/graphId/runId/contentHash及finishedAt/totalSteps/executions；ExecutionInput只有executionId/nodeId/predecessorNodeId/index。IngestSystemGuard校验机器allowedSystems和已登记system，没有producer参数/逐producer校验。
6. 平台OtlpParserService以Java String长度8192判断图定义归档；GraphDefinitionArchive有静态内存缓存，GraphTopologyDefinitionSink负责持久写入。只从热缓存或提前API发布的定义回读，不足以证明OTLP持久归档。

## 2. 问题处理及跟踪

| 编号 | 级别 | 发现 | 本批处理及剩余状态 |
|---|---|---|---|
| R-01 | P1 | 固定Core缺银行确认轨需要的基类API；BankTools所在bank-demo-common整体也受影响 | 将两线准入改为显式阻断，补正原“只是可能不兼容”说法；固定SHA不变，兼容基线或独立兼容修复范围待裁决 |
| R-02 | P1 | Core施工路径含不存在的core.harness包，并漏掉更早Executor复制 | 改为真实harness路径，增加Executor结果复制范围及CR-11公开整链；不改调度/网络协议 |
| R-03 | P1 | 计划依赖不存在的Wrapper，C5默认全跳测可能假绿 | 冻结本机Maven、显式POM/私有仓/fresh；C5显式profile、非零选中用例及XML，外部manual独立登记 |
| R-04 | P2 | “先提交再构建”和“绿后提交”不一致，新API缺失编译失败混入功能RED | RED/GREEN各先提交再执行，合同编译RED与公开行为功能RED分开；getter补序列化忽略与canary |
| R-05 | P1 | Workflow直接开始新模块RED，但私有仓尚无依赖；又隐含等待patched Core | 新增本线独立依赖构建0.5任务，使用未改Core，分别安装必要Runtime/ext/bank-common；两线制品不交叉 |
| R-06 | P1 | 图包含互斥支到end汇合，却拒绝所有多前驱 | 明确允许排他汇合、禁止并行join；固定Core已有映射示例，实测需证明未选支null、无token和执行事实；本期不造重复节点边 |
| R-07 | P1 | 手机仓路径错误、runtime-info字段错用systemKey、三视图被放进银行UI验 | 正名mobile-ai-bank-ui，锁定完整路由和system_key；业务卡片与观测台三视图分别留证并关联Trace/session |
| R-08 | P1 | 原UI遥测代理固定9090，owned业务测试仍可能写共享库 | 新增自有临时代理配置/全外发目标预检，原脏源码保持；配置未覆盖则拒发，不在共享端点做写探测 |
| R-09 | P1 | WF-13承诺图端点拒绝未登记producer，现有协议无此能力 | 分开核图API的system scope和可信启动owner登记/可靠1.1门；不为此擅自扩后端协议，旧SEC-03兼容保持 |
| R-10 | P1 | G-07定义预发布与内存缓存可能掩盖OTLP丢失/未持久化 | 用全新namespace先OTLP后API，核workflow_snapshot持久行及ref，owned平台重启后授权全文/hash回读；原许可仍仅GRF-07压力腿 |
| R-11 | P2 | plan实例生命周期、canonical细则、ACK与执行结束时间未锁死 | 启动冻结plan、每run新执行实例；数组不重排、golden向量、API revision；finishedAt来源封账冻结，ACK仅决定发布时机；错误分级重试 |
| R-12 | P1 | 两份计划易被误认为覆盖全部余16条，Core保留并未建立A2A消费 | 增加下表范围和依赖；三FAIL仍需后续消费合同/原生实跑，其他八NOT_RUN按原案推进，不改94分母 |

以上“已补正”只表示文档问题已处理，不表示相应代码或功能已实现。

## 3. 固定输入阻断的处理建议

推荐先只读比选API完整的已提交Core树，提交具体候选、相对固定输入的差异、Runtime/solution调用符号及版本清单后再裁决基线。已有干净016线的308d7bb包含resolveInterrupt声明，可作比选输入，但未核所有符号、未构建，不能直接认定其兼容或把它冒充0.1.17。

另一选择是保留f9fc268，再独立设计和审阅BaseInterruptRail兼容修复；这会超出本包“只保留已有结构化结果”的范围，不建议直接塞入结果保留补丁。两种选择都保留独立私有仓和真实新坐标，不混旧jar、不从脏工作区取文件。当前只登记选项，未自行替换用户批准SHA。

## 4. 与原16条待办的关系

正式剩余为3 FAIL加13 NOT_RUN，共16条；SCT-07的SKIP不计入。以下是现有94行的分组，不另设正式编号。

| 范围 | 原用例 | 本轮两份计划如何覆盖 |
|---|---|---|
| Workflow原生图5条 | GRF-01、GRF-05、GRF-07、GRF-10、SCT-13 | 输入门解决后直接实施；G-07边界样本仅用于GRF-07，其他四条要求两张普通只读业务图及真实模型/原UI |
| Core前置对应3 FAIL | SCT-04、SCT-05、SCT-06 | 只完成结果保留前提；消费者如何在已批准边界内得到并使用证据仍需独立合同。跨A2A不在本包，不能凭Core单测改PASS |
| 完整升级回归1条 | CAR-11 | 仍需按正式载体整目录快照升级和阶段①原生回归；新Workflow独立示例不能代替旧银行升级证据 |
| 失败消费/工具整链2条 | EVT-06、SCT-03 | 真实业务码、Span ERROR/工具耗时、Replay和工具计数链路；Core保留可提供前置但不自动完成消费与平台对账 |
| Span及指标owner2条 | EVT-10、EVT-12 | 在原DeepAgent载体核适配层LLM/工具不重复及指标双源不双计；Workflow适配器拥有GRAPH_RUN/NODE不是原EVT-10零适配span判据的替代验收 |
| 思考流/漏斗2条 | SCT-08、SCT-14 | 继续原生THINK/CHUNK/TTFT原因、回放及卡片交互漏斗/事件/页面对账，按现行字段缺数分层 |
| 双栈卡片1条 | FE-11 | 原两栈共用同一账户/产品夹具数字逐项比对；不得修改业务工具数字来迁就前端字典 |

分组5+3+1+2+2+2+1=16。其余八NOT_RUN未被这两份计划直接承接，仍需原生银行遥测/UI与升级的合批验收包。建议实施时先解决公共输入门，再分别冻结两线制品；已冻结制品上的原生输入一次采证覆盖多个适用原案，只有代码/输入变化或失败才重跑相关回归，最终保留一次整包fresh和独立审核。

## 5. 文档验证与限制

- 表格列数审计退出0，真缺陷0；正式台账计数器退出0，94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP。FAIL仍SCT-04/05/06，SKIP仍SCT-07。
- CR检查12条、WF检查16条，未增加正式编号；八份核心审阅文件中的六个本地Markdown链接均存在。
- 初审时十份相关文档秘密扫描0命中；00索引单扫有一个已存在的掩码token-assignment命中，当时第1653行不在新增/替换区间，未列为初审零命中。后续加文档导致行号变化不改变该历史记录，原值未输出、未加宽泛豁免。
- git diff --check退出0，只有既有LF转CRLF提示；本次没有运行Maven、功能测试或服务。红绿测试、制品兼容和原生五案全部仍是将来的验证任务。

源码核验是静态审查，不等于构建或功能验收。共享库、默认M2、原服务与七仓工作区均未修改；所有新检查沿用原CR/WF编号，不进入94或26分母。初审R-01后续已按授权换锁完整930源码，当前精确组合构建/原生门仍待验，不给“已完整兼容通过”的结论。
