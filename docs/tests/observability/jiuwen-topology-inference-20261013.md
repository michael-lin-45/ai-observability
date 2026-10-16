# Jiuwen 推断边与回放证据验证报告（1013，有限包完成）

仅新签OJ-TOPO-04，设计72 F2及topology-inference-1013。四账本check、目标外判定SHA守恒及只读生成后，正式 **123 PASS/82 NOT_RUN/24 BLOCKED**（OJ41/38/15、T082/44/9），106未签=53本地+13本地依赖+22Studio后续+18外门；原92本地已闭39。多Run R-86复合布局保留，推断连线不能当业务因果证据或事实回放。TOPO05循环/并行完整准出、06Studio、TRACE05、洞察/依赖/性能及最终独立审核仍另包。下方“执行中/待/122-83-24”均为阶段历史，以本节最终结果为准。

## 最终准出

- 有效组件5例4F/1P、浏览器2F后最小单文件修复，定向23/23。末次无排除前端107文件919/919、Vitest454.91秒、wrapper458295ms，build23353ms，均exit0；244输入启动前冻结、与首轮失败输入完全相同且末次SHA守恒。首full918P/1F保留，原样AuthShell14/14及第二全量全绿仅支持末次准出，偶发登录等待风险仍未定根因，不称已修；生产认证未改。
- 最终冻结浏览器6/6、105827ms、exit0，七输入SHA守恒；推断虚线/提示实际截图核验，200个连续采样无无证据业务边runedge，SQL原parent/属性未改。合成平台合同不冒称原生上游图定义。
- 原Swarm9/9、Java当前仓Demo UI/HTTP/SSE/日志7/7均wrapper exit0；实际查看两原应用截图。原生指标是重新核对同一栈首个300秒已关闭窗口，760源点/58已映射匹配/0失败，非新采第二窗。未映射/缺源族不造0，确定性本机模型/Collector不代银行receipt或客户Collector。
- 后端本包未改；615源/config输入与前包默认fresh1188/211 XML全量相同，明确复用、不是本轮重跑。现有manual015126 READY7/7，未重启/新部署backend或新备份；inference-before/final均与前包topology-before的604历史会话/1405轮内容摘要一致，非contract隔离0。不声称auth登录表内容SHA不变。
- 精选[manifest](evidence/jiuwen-inference-20261013/manifest.json)含33项SHA，加自身34文件；复制后SHA逐项核实、秘密扫描34文件0命中。四账本check、工具10+10及秘密扫描器7合同通过；表格真缺陷0、diff-check exit0（现有CRLF警告保留）。新生产/测试/报告五文件另扫0命中。完整全量日志、本机密码库和DB仅留tmp/test，不提升精选。

原始证据根tmp/test/jiuwen-inference-20261013，精确原应用目录及冻结摘要见closure-summary.json；unit RED/GREEN原件位于tmp/test/jiuwen-inference-red1.log、red2.log及green1.log。作者限定源码复核不代最终独立整分支审核，无提交/推送/合并。

Ruling 1：仅收TOPO04，TOPO05另包区分采样重复与完整执行循环；成本是循环/并行仍未签，不用本案证明布局完备。Ruling 2：AuthShell首full偶发失败后不改认证/不放宽断言，原样定向及冻结全量完整复跑；成本是重复全量时间且偶发风险仍登记，不能宣称根因已修。

## 有效失败与根因

组件red2五例4F/1P、exit1：复合连线UNKNOWN而非INFERRED；推断/静态UNKNOWN/外Run借证据三类均会在回放中获得runedge；明确同Run evidenceIds正控制通过。生产根因：复合展示序连线无推断标签，buildReplaySteps按相邻节点选边不检业务证据。

red1末帧断言使三反例假绿及正控制假红，不算完整产品RED：applyLit每步清掉上一runedge，末帧看不到过程中出现。red2改每100ms收集全10秒过程中实际DOM高亮，非放宽断言。原件保留。真实摄入/SQL/API/浏览器red1两案2F、exit1、38281ms：UNKNOWN非INFERRED，回放42条无证据边高亮采样；完整浏览器RED结束后才修改生产代码。

## 本轮实测细节（含过程历史）

生产只改GraphRunView：复合/降级展示序连接显式INFERRED、虚线与推断提示；渲染和回放共用同system/run非空业务证据门。静态候选仍UNKNOWN，原parent仍COLLECTED_PARENT，跨Run同node证明不能借用。定向GREEN三文件23/23、exit0。

最终冻结源码browser-green2：新推断两案加静态绑定四案共6/6、105827ms、wrapper exit0，七项输入SHA无变化。green1期间等价filter整理，虽6/6也不作为最终冻结证据。实际查看inferred-composite.png：两个图簇与三条业务展示连线均可见虚线，工具栏“虚线为推断展示关系，不计事实路径”和“观测回放”可见，1280宽未遮挡；START/END为装饰箭头，未宣称所有箭头都是业务事实或均虚线。连续50ms浏览器采样10秒无无证据业务边runedge，SQL原parent/属性不变；这是平台合成合同，不是原生上游图定义。

同manual015126原Swarm本轮9/9、Java当前仓Demo UI及HTTP/SSE/日志7/7，两个wrapper均已确认exit0。原Swarm9项含四角色/可靠对账5、页面七Tab1、原生指标1及部署指标合同2；Java7项含两个合成平台日志合同。原生使用本机确定性模型/Collector；Java UI为本仓新增演示入口而非上游官方UI。不代Finance真实receipt、客户Collector、冷端性能或独立整分支审核。

指标是本轮重新查询/SQL核对同一栈首个已完成窗口：2026-10-12T17:54:25.170Z至17:59:25.170Z，300秒、760源点、58已映射匹配、0失败；脚本明确从capture最早已知点选窗，本轮30.6秒复验不宣称新采了第二个5分钟窗口。其余源族按原状态保留，不把760全部算映射通过。

实际目视本轮两原应用截图：Swarm原聊天页与Java本仓余额演示页都显示NATIVE_UI_OK，Java页会话链接及“无上游图只显示已采集调用”说明可见。Swarm截图左侧会话图标仍呈转圈，本案终态依据可靠源/平台事实对账，而非据该图标宣称原前端所有加载状态均已收敛；未把演示固定回复当真实银行receipt。

## 限定作者源码复核

本包作者独立于写码步骤复读最终GraphRunView及两新增测试：复合连边仅加展示元数据，不改原parent/SQL；共用businessEdgeProofIds先拒不同图span owner，再按system/run或原definitionRef.spanId定位运行，只接同端点OBSERVED及非空字符串证据。渲染与回放调用同一函数，无旁路按节点调用判定业务边；静态UNKNOWN及不同run反例、同run正控制都有连续DOM测试。卫星调用动画不当业务data-edge证明，START/END装饰箭头不计业务边。

这只是本包作者限定复核，不是最终独立整分支审核。TOPO05里硬编码loopCount=1及并行/重复执行完整性尚未关闭；不得以本包采样span数量充当完整循环次数。未新增backend部署/备份，也未修改任何客户环境。

后续05摸底事实（非已开发）：GraphRunExecution保不同executionId、nodeId和stepIndex；BusinessRunAssembler将它们去重为node集合，NodeState只含nodeId/state且external始终executionListComplete=false。复合布局按inners排布，定义/复合画布多处loopCount固定1。因此仍需分清已观测重复执行数与完整业务循环次数、保原node/execution身份，并验证并行分支不强画串行；本包INFERRED语义修复不代该项。

## 原准出清单（历史，已按最终节核对）

最小前端修复、定向绿、完整无排除前端回归/build、后端615输入SHA复用核验、实际浏览器/原应用整链、历史604/1405内容摘要守恒、秘密扫描/精选SHA/表格/非目标账本守恒和作者限定复核后，仅本原案核签。后端不改，不清库或删锁。

## 复跑入口

前端：`npm.cmd test -- src/components/trace-detail/__tests__/GraphRunView.inference.test.jsx`，随后`npm.cmd test`及`npm.cmd run build`。浏览器使用入库`test/observability/e2e-jiuwen-inferred-topology.spec.mjs`；账号/机器凭据按静态拓扑报告从固定本机密码库只注入运行时，禁止打印或保存到精选。原Swarm和Java用既有verify入口，不用合成平台图代原生图。

前端命令的工作目录为`D:\GitHub\mobile-ai-bank-demo\observability\frontend`，无排除全量使用`npm.cmd test -- --maxWorkers=2 --minWorkers=1`，不是只跑新增文件。浏览器/原应用命令工作目录为仓库根；保当前READY栈，不为本案重建库：

```powershell
npx.cmd playwright test test/observability/e2e-jiuwen-inferred-topology.spec.mjs test/observability/e2e-jiuwen-static-topology.spec.mjs --workers=1 --reporter=line --output tmp/test/inferred-manual-unique
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -VerifyMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
```

第一个命令先按静态拓扑报告准备运行时环境（包含固定账号、机器token和只读H2连接），凭据不得写进命令行或文档；预期6项。两个verify入口各自行读取本机密码库，预期9/7项；指标脚本始终选当前栈首个已完整关闭的5m源窗，需新窗口另作独立采集，不能只换输出目录称新窗口。上述均不是冷端性能命令。

## 过程问题

Windows rg文件路径通配符错误改目录过滤；两次旧前端runner目录猜测不存在，按已有frontend-reuse指针定位traceviews真实目录，不算成功读取。所有原测试失败保留tmp/test。

前端full第一轮107文件918P/1F、786161ms、exit1，244输入SHA守恒，未执行build。唯一失败AuthShell.integration的“me 401 renders the login page only, without shell/sidebar/page flash”在默认findByText短等待下未见登录页，截获anonymous shell与空main；该用例是renderAt兼容入口，真实AuthRoot匿名门用例通过。检查AuthProvider→RequireAuth/Navigate→AppLayout登录分支，未改代码原样定向14/14、26.59秒、exit0未复现。不能以定向通过代全量或断言已修产品；另新目录冻结源码完整复跑，首轮红保留。若末次绿仅说明末次准出，本偶发风险仍记录，不放宽认证边界、不删测试/增加自动重试或等待掩盖。
