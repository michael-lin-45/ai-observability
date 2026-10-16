# Jiuwen 已观测执行身份与循环／分支验证（有限包收口）

## 当前结论

按72 F2与topology-executions-1013完成OJ-TOPO-05有限包，仅此原案新增PASS，不新增编号。工具实测124 PASS /81 NOT_RUN /24 BLOCKED（OJ42/37/15，T082/44/9）；105未签=52本地+13本地依赖+22Studio后续+18真实外门，原92本地已闭40，目标外四账本判定SHA同。本报告不签Studio生产通道、真实总循环次数或整分支准出。最终独立整分支审核仍未完成。

当前制品默认fresh后端1191/1191、前端108文件925/925及build、平台浏览器7/7、原Swarm完整9/9、Java当前仓Demo UI整链7/7均exit0。616后端和245前端输入收尾SHA与启动冻结相同；49件精选（含manifest）SHA核实，秘密扫描0命中。证据入口：`evidence/jiuwen-executions-20261013/manifest.json`与`closure-summary.json`。

## 开发范围与发现

后端持久记录存在不同executionId，但BusinessRunVO只返回去重nodes和前驱edges，无法保留重复执行身份。前端未展示记录次数，循环分组只以裸nodeId命名，跨父或同父独立段冲突。

本次仅修改BusinessRunVO、BusinessRunAssembler、GraphRunView和tvdModel：增量只读executions列表（executionId/nodeId/predecessorNodeId/stepIndex），保旧字段；executionListComplete仍false。页面精确system/run/node下去重统计，明确“已观测执行×N”，title保执行ID及完整性未知说明。采样调用只标“本组已采集调用×N”。分组键含父身份、nodeId和首span身份。不得把时间/index/相邻展示节点推成因果边；不改摄入协议、表、SDK、权限或指标。

## 已实测与失败保留

- 前端red1四例3F/1P；增加同父独立段后red2五例4F/1P，均exit1。修复后四文件124/124、9.07秒、exit0，含既有推断边和业务证据回归。
- 后端首命令点属性未加引号，被PowerShell拆分，BUILD FAILURE但未执行测试，不算RED。red2默认fresh11例3F/0E/0skip，exit1，包含两assembler与实际机器写入→隔离H2→VIEWER查询反例。修复后默认fresh定向18/18、0F0E0skip、BUILD SUCCESS、exit0。
- 当前旧部署browser-red1在缺字段上触发matcher类型错误，不作为规范RED；增加明确字段合同后browser-red2真实1F、exit1、26615ms，八输入未改变。图API重投后SQL四条，HTTP缺executions。
- 修前全量108文件924/924、wrapper592773ms、构建25978ms只作阶段证据。显式自环修后最终108文件925/925、wrapper543439ms、构建23163ms均exit0，245输入SHA同；本轮AuthShell14通过不称先前偶发根因已修，React/router测试警告与大chunk构建警告保留。后端默认fresh全量target-20261012-201504为1191/1191、212 XML、0F0E0skip、531457ms、exit0，616输入收尾再核同；其后只修前端故复用本轮1191，不伪称又跑一次。
- 保库部署manual-20261013-042546独立status为READY7/7。正常停登记七进程、离线备份834199552字节、源/副本SHA一致：89AAB0B9D46DD985173EE46165450A87E20E63D5FB4C415F41EF5FCD1581809A。默认fresh启新后端，保留期0，无历史清理。启动wrapper后台管道退出未断言，READY及真实新字段另证。
- before/offline/deployed/final四检查历史604会话/1405轮内容SHA与topology-before一致，迁移COMPLETED，非合同隔离0。会话SHA为1f091260d95bb405604c2895eeec0acb2e9eb859e743211a0e5c7628b8ae2d09，轮SHA为7247072393d0730e9bb1db53cb3d9ba3cdc71937a37dfc684ef3242102017a5e。认证表真实登录/授权会变化，不作全表不变声明。

原件：`tmp/test/jiuwen-executions-20261013/`、`tmp/test/jiuwen-executions-*-red*.log`及green1日志。保留所有失败，不以重跑抹掉失败。

追加部署发现与复测：browser-green1七案6P/1F，layoutDefinitionGraph过滤显式自环；TOPO-EXEC-02组件red2六例1F/5P后最小左侧24px回边修复，定向125/125，最终全量925/build通过。browser-green2七案6P/1F，随机graphId含手机号样式，被既有治理改写，图绑定降级collected。已查看失败截图；正案改非敏感等熵纯字母标识、保存API并先核定义，最终green3七案7/7、71747ms、exit0、八输入SHA同。已目视最终画布：A已观测×2、自环可见、B/C同列且无兄弟边。TOPO-EXEC-03标识canonical/治理兼容与明确不可用原因仍OPEN，本轮不声称任意标识兼容，不关闭脱敏或放松绑定。

原应用修后回归：Java-final2七案7/7、167108ms、exit0（含两合成平台日志合同），当前仓Demo UI/原生HTTP/SSE/Collector日志/ACL另证；不是上游官方UI。Native-final2六通过、指标POST 401失败、后续runtime两案未跑，174781ms、exit1，完整保留。共享admin并行登录可能触发maximumSessions(3)淘汰；安全探针四次实际登录200后，最旧me=401/401001/AUTH_REQUIRED，其余200。因旧失败未保存响应体，不称历史唯一根因已证明。未改安全策略、未加自动401重登；串行Native-final3完整9/9、101376ms、exit0，源文件SHA同。

最终原生指标重核同栈首完整300秒窗口，991源点/88映射匹配/0失败；核单位/采样/桶/累计值及实际GET+batch。不是新采集第二窗、客户Collector或生产性能证明。已查看原Swarm聊天回复NATIVE_UI_OK和Java Demo UI回复/观测链接；应用流程真实，模型为本地确定性验证服务，不冒称真实银行交易或外部LLM效果。

卫生核验：四账本94/135/140/8基数及自洽检查通过，判定覆盖守卫10/10、剩余矩阵10/10、扫描器合同7/7，表格真缺陷0、git diff --check exit0（既有CRLF警告保留）。49件精选扫描exit0/0命中；另扫本包10个代码/测试/报告文件exit1/1命中，人工核实为StaticTopologyBindingHttpAcceptanceTest第40行的运行时UUID表达式，被token-assignment正则当字面秘密，非固定凭据，未修改源码/扫描器或压掉原结果。不是全仓秘密扫描签收。新增可复跑测试/报告/精选未被gitignore忽略，原件tmp/test被忽略。

## 方法与边界

后端（仓库根目录，PowerShell点属性完整引号）：

```powershell
./mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=BusinessRunExecutionsTest,StaticTopologyBindingHttpAcceptanceTest,GraphIngestRulesTest' '-Dtask1.evidenceRun=executions-manual' test
./mvnw.cmd -o -f observability/backend/pom.xml test
```

前端在`observability/frontend`运行：

```powershell
npm test -- --run src/components/trace-detail/__tests__/GraphRunView.executions.test.jsx src/components/trace-detail/__tests__/GraphRunView.business-evidence.test.jsx src/components/trace-detail/__tests__/GraphRunView.inference.test.jsx src/components/trace-detail/__tests__/tvdModel.test.js
npm test -- --maxWorkers=2 --minWorkers=1
npm run build
```

可复跑浏览器：`test/observability/e2e-jiuwen-executions.spec.mjs`，使用既有auth.setup运行时账号和机器凭据，不在报告/命令写密码。真实平台HTTP/SQL/浏览器使用显式合成loop/fork，不能冒称上游应用原生图完整性；原Swarm与Java当前仓Demo UI回归另证，Java UI并非上游官方前端。Studio遵守只起后端锁，不由本包签Studio生产DB/query/UI。

共享栈已READY时，依既有手工指南加载运行时账号/机器凭据与H2路径，再运行：

```powershell
npx.cmd playwright test test/observability/e2e-jiuwen-executions.spec.mjs test/observability/e2e-jiuwen-static-topology.spec.mjs test/observability/e2e-jiuwen-inferred-topology.spec.mjs --workers=1 --reporter=line --output tmp/test/jiuwen-executions-recheck
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -VerifyMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
```

三个浏览器入口串行执行，避免同一账号并发登录相互淘汰；不要求用户改变三会话策略。不启动Studio原前端。有限包源码审读和当前全量不代最终独立整分支审核。AuthShell旧偶发、TOPO-EXEC-03标识治理风险、TOPO06/TRACE05、洞察/真实依赖、冷端性能及真实外门仍开放。
