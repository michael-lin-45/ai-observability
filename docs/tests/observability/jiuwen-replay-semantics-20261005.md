# Jiuwen 回放语义补测整改记录（2026-10-05）

## 范围与状态

dev-jiuwen@9349d43，保留其他作者分页/kind与中断时加入的nullable/取消修正；用户确认重叠修改已停止。本包合同见`docs/plans/jiuwen-resume-20261004/replay-semantics-design.md`和72 N.14。不是R00全业务矩阵、Java/Studio、Finance或生产门验收。

当前限定回放语义包已完成S1–S6：后端936/936、177 XML，前端98文件828/828及build均exit0；新版原UI第2轮1/1 exit0，13件精选证据与五张截图已核。不是R00/Task7整包或正式94/135/SP8签收。后端独立H2事实→投影→查询及Trace首次14例6F/0E exit1；前端4例3F exit1。已有nullable、指定取消/会话取消和部分总量首次已绿，属于保留实现核验，不冒记本包先RED的成果。

## 已定位与实现

- 缺源NULL贯穿事实投影、列表/详情和normalizer，0保留；explicit NULL不再由legacy 0覆盖。总tokens不拆成真实input/output，无拆分来源旧字段NULL；身份隔离用例改查tokens，仍断言10/7/999，不削弱身份守恒。
- 原生可靠tokens无来源时不借采样span补成999；Demo legacy遥测补量保兼容，不能推广为可靠事件总量。
- 回放模型读实际gen_ai.response.model优先request.model，合法otel.events数组不影响；foreign L0名称不当模型，未观测first token不以span起始差冒充TTFT。
- Trace token解析复用混合JSON属性；解析后的第二层DTO过滤还漏掉全0，扩大定向1F复现后去掉正数门，保全0与全无不同。
- 实际回放原组件显示缺数，真实0 token在header与AI回复均保留。
- 扩大检查确认Demo遥测补量没有来源标记且跨系统traceId碰撞会混入他域999。新增10例4F/0E exit1，按合同补tokenSource与同system过滤；无turn存量实测0仍保留，来源名字不等于可靠性证明。

## RED与中间回归（日志不覆盖）

当次目录`tmp/test/jiuwen-replay-semantics-20261005/`。

| 日志 | 实测结果 | 处置 |
|---|---|---|
| backend-red.log | 14例6F/0E exit1 | 实际模型/foreign L0与TTFT、可靠/遥测补量、aggregate拆分及Trace数组/全0 |
| frontend-red.log | 4例3F exit1 | NULL旧alias、0 token隐藏、缺耗时无提示 |
| backend-green.log | 编译失败exit1，JsonNode/attributeMapper导入漏项 | 补导入，失败留存，不算有效RED |
| backend-green2.log | 40例1F/3E exit1 | DTO全0过滤与旧aggregate-as-input断言；按新合同修，仍验原身份数值 |
| frontend-green.log | 4文件25/25 exit0 | 本包及既有归属/反馈/normalizers，不代签全量 |
| frontend-full.log | 97文件通过/1失败，825通过/1超时，exit1 | MetricDictionaryPage的new metric draft/edit immutable测试15秒超时；独立探针及全量有限worker复跑，未排除或放宽timeout |
| backend-green3.log | 40/40 exit0，BUILD SUCCESS | 初版扩大定向通过；后续来源补正仍须复跑 |
| frontend-dictionary.log | 独立4/4 exit0 | 超时未独立复现，不能据此代签全量 |
| backend-source-red.log | 10例4F/0E exit1 | 来源标记缺失、Demo跨系统trace碰撞；修后扩大定向待收拢 |
| backend-source-green.log | 42/42 exit0，BUILD SUCCESS | 来源、碰撞、会话/Trace/摄入/迁移扩大定向 |
| frontend-full2.log | 98文件826/826 exit0 | 有限2 worker无排除/无放宽timeout，原超时用例6.5秒通过；这是summary补正前的快照 |
| frontend-summary-red.log | 5例1F/4通过 exit1 | legacy summary的0覆盖canonical NULL，弹窗footer会展示假0 |
| frontend-summary-green.log | 4文件28/28 exit0 | summary来源优先级修正，保metadata与仅summary的旧载荷；最终全量需再跑 |
| frontend-full3.log | 98文件828/828 exit0 | 最终summary补正快照，无排除/无放宽timeout |
| frontend-build.log | build exit0，21.35秒 | 大于500kB的既有chunk告警保留 |
| backend-full.log | 933例1F/0E/0跳过 exit1 | SystemScopeHttpContractTest真实token-cost无参数查询时间窗略超24小时；不是本轮nullable断言，可复現产品小缺陷 |
| backend-window-red.log | 3例0F/1E exit1 | 真实目录校验历史to/缺from会倒置；默认两次now问题依时钟精度偶现，HTTP全量已有反例；显式越界仍拒绝 |
| backend-window-green.log | 16/16 exit0，BUILD SUCCESS | 真实目录、原HTTP授权与来源查询，未改原断言 |
| backend-full2.log | 936/936、0F/0E/0跳过，177 XML，BUILD SUCCESS、exit0 | 无排除最终快照，target-20261005-054552；包括保留其他作者在途成果，不全部算本包新增 |
| native-run1.log | Chromium1例失败、exit1，run=20261005-135336-a395060b | source/facts/ACK/nullable/真实model API及Trace已过；UI精确定位漏掉现有“🧠 ”前缀，截图/DOM均显示模型。仅修定位器，新库完整重跑，不改产品/业务oracle |
| native-run2.log | Chromium1/1 exit0、40.4秒，run=20261005-140144-9c2f86da | 原始Swarm UI全链，模型/缺数页面及原守恒断言全部通过；单用例34.2秒 |

最终回归、原UI与精选证据已追加。新增子检查不增94/135/SP8正式ID，也不按单测数量改整案PASS。

## 最终原生结果与证据

session=`web_1a10aaa3313_76b6b46557fc`，trace=`27dc93a89e0ae16611bfa3b6a2e5d2e6`，system=`native-jiuwen`，producer=`native-jiuwen-e2e`。原聊天框真实发送并收到NATIVE_UI_OK，原Rail SQLite两个source事件与平台两事实全部15字段/可信system一致，start/complete同turn、sequence1/2；真实202后丢ACK503，重投duplicate200，事实/投影不增。收敛后Trace7 span、业务waterfall4、模型GEN_AI1、OTHER3、同trace日志2；无graph definition不猜图。缺token/轮次耗时/TTFT NULL、tokenSource WAITING_SOURCE、真实model native-local-model；原Replay header/回复/footer显示缺数且无伪规则模式。session event interval991ms、原UI任务6.03s、Trace E2E6.82s不是同一个阶段口径，不据数值不等判链路失败，也不据此签R11完整指标对账。

精选目录：[13件证据与说明](evidence/jiuwen-replay-semantics-20261005/README.md)，8 JSON和5张原页面PNG均保留、五张已查看。原UI首轮FAIL及其DB/workspace保留，新轮另库，不覆盖旧报告/截图。当前SDK导入core-overlay2，实际module/APIs留native-core-provenance；上游源码和wheel hash见下方前置。

全量缺陷处置：TokenCostService受保护scopedResult原默认from、to分别取Instant.now，目录上限24小时导致毫秒溢出；只传历史to时from仍按今天倒推。已按同一to倒推缺from，显式时间和目录上限不变、原授权HTTP断言不改，新增三个真实目录检查及原HTTP/来源定向再跑。该小修不复活legacy metric双写或静态费用表。

## 修改归属与局部自查

本包主要新增：SessionService的tokens聚合读合同/tokenSource/真实model与缺TTFT、TraceQueryService的混合token与明确0、TokenCostService默认窗口、normalizers的NULL/summary优先级、原SessionDetailModal的0/缺数可见及对应H2/Trace/组件/原UI断言。既有SessionMaterializer nullable/取消、SessionService候选分页、Trace跨框架kind、前端其它页面与他框架在途成果均保留，不把全部dirty diff归为本包开发，也不据全量增量数宣称都由本包新增。

局部自查核对了复合身份读取、同system span过滤、NULL和0、聚合/分项来源、summary-only兼容与原反馈写状态；只做有行为证据的小修，不提交未归属的其他改动。这不是R19整包独立代码评审。源码另见取消后更高sequence的TURN_COMPLETED可覆盖turn/session终态，未在本包复现冲突矩阵；后续须定义并测终态冲突与同事件幂等，不能从当前正常取消单测宣称所有迟到/恢复场景正确。

## 中断恢复后的收尾检查

恢复时仍为dev-jiuwen，未切分支/提交/推送；没有重新跑已经结束的全量或重启原生服务。重新读取最终日志与177个XML，确认936例0失败/错误/跳过、前端98文件828例、build及原UI1/1的最终摘要与记录一致。证据检查实际8 JSON可解析、5 PNG及README/报告存在；通用扫描16文件0命中，11个本轮端口均无监听。运行器只停自有树，库、workspace及所有失败日志保留。00 §1/§2/§3/§6、72 N.14、执行计划、测试方案/子用例和去重清单同批同步；最终表格/账本/diff检查另见下方结果，不由先前检查代签文档改后状态。

文档改后收尾检查：`python scripts/observability/table_pipe_audit.py`真缺陷0、`python test/observability/acceptance_ledger.py --check`确认OJ94/T0135/SP8/LC140自洽，`git diff --check`无空白错误（仅保留LF→CRLF警告），均exit0。账本自洽不是用例实际PASS。最后追加本条后再次跑上述三项并保存final-*日志，限定S6收尾不代签R00全矩阵或R19独立审核。

## 仍需后续

本包可复跑前置：Windows PowerShell7、Java17/Maven、已安装前端依赖、Swarm `.venv`/原前端依赖、仓内Collector可执行文件。以dev-jiuwen及本文实际SDK源码/产物为基线；当前core=8089b291d、隔离wheel SHA256=c1d000a7e332937644f1879573fc066acefd6e641f67fb0d9aa5b47909ee3e54，只用core-overlay2验收，不覆盖共享venv。重新构建/解包的准确方法参见[源合同报告§4](jiuwen-native-source-contract-20261005.md)，必须使用新的tmp/test目录并核hash。

平台与原生服务联起入口（执行人将管理员用户名/口令设为进程环境变量，不写文件；本轮机器token由运行器生成）：

```powershell
$env:JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-resume-20261005/core-overlay2'
# 先在当前进程配置OBS_E2E_ADMIN_USERNAME和OBS_E2E_ADMIN_PASSWORD，不落盘。
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766 -NativeReconciliation
```

运行器创建独立H2和Swarm workspace，启动平台后端19091/前端18766、原AgentServer19301/Gateway19302/Web19303/原前端18767、确定性模型19310、真实丢ACK代理19311和Collector19318/19320。端口占用拒绝，不杀既有服务；结束只停自己创建的进程树，保留库/失败轮次。浏览器实际在原Swarm聊天框发送无工具无交易请求，经真实WebSocket收到回复后核SQLite source、平台15字段及trusted system、同turn/trace/可靠投递去重，再打开平台原回放、结构树/业务瀑布、Run View和日志页核对。新增NULL/模型/缺数断言不替代旧守恒断言；本地模型只验证链路，不证明金融业务终态。

独立回归命令：在observability/backend运行`mvn test`；在observability/frontend运行`npm test -- --reporter=default --maxWorkers=2 --minWorkers=1`及`npm run build`。同模块Maven串行，无用例排除、无放宽超时。日志每轮独立保存，必须核exit和XML/实际测试摘要，不以空stdout签通过。这只是当前Swarm载体的复跑交付，不宣称Java/Studio/Finance全部启动手册已完成。

原UI真实失败/取消、进程重启、sample0与工具/多Agent；旧库false0投影须基于原始事实重建，不通过读操作偷偷改库；执行智能体/路由层级的Demo名称假定、TTFT真实来源、多模型回合呈现及Trace token分项nullable仍需单独审视。当前本机确定性模型只验证链路，不证明真实金融receipt/模型质量/客户Collector/ACL/TLS。
