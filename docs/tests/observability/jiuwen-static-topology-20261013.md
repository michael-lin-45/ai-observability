# Jiuwen 静态拓扑精确绑定验证报告（1013，有限包完成）

本包仅新签OJ-TOPO-01/03。四账本核验后正式 **122 PASS/83 NOT_RUN/24 BLOCKED**（OJ40/39/15、T082/44/9），107未签=54本地+13本地依赖+22Studio后续+18外门；原92本地已闭38。非目标四账本人工判定SHA全部守恒。设计见72 F2及topology-binding-1013。合成静态API/Run/OTLP是平台合同，不能代原生Jiuwen图定义；原Swarm与Java当前仓Demo UI整链已另跑通过。以下“待/执行中/120-85-24”均保留为过程历史，以本节最终结论为准。

## 最终结果与证据

有效RED red4：真实HTTP8例1F/0E/0skip、exit1；v1精确绑定且v2存在、span无定义，顶层graphDefinition错误为null。修复只在TraceQueryService复用已查得精确topology行补顶层只读投影，不改原span、查询ACL或前端生产代码。

- 默认fresh定向35/35；无排除全量1188/1188、211 XML、0F/0E/0skip、485010ms、Maven/wrapper exit0。615源/配置输入启动前冻结、末次SHA未变。前端243生产输入同前包914/build，只复用而非本轮重跑。
- 保库新栈manual-20261013-015126 READY7/7。离线备份834199552字节，源/备份SHA双核；before/offline/deployed/final四检查604历史会话/1405轮内容摘要一致。auth登录数据会变化，不声称全部身份表内容SHA不变。无清库、删锁、历史追改。
- 部署浏览器4/4、33.6s、exit0：旧v1而非latest v2、无原正文回填；候选UNKNOWN与实走OBSERVED证据字段、提示及computed CSS颜色有别，截图已实际查看。无绑定/错graph降级、多run不任选定义、跨系统机器发布403。
- 原Swarm四角色登录/可靠源事件对账5/5，五页/七洞察Tab1/1，原生指标完整5m双跑1/1，部署指标合同2/2；合计9/9、wrapper exit0。源窗口2026-10-12T17:54:25.170Z至17:59:25.170Z，760源点、58已映射匹配、0失败；未映射或缺源族单列，不造0、不宣称760点全部映射。原UI参考Trace7 span、瀑布4、事实2、日志2，ACK重试去重通过。
- Java当前仓演示UI/HTTP/SSE/实际Collector日志与ACL及取消路由，连同两个合成平台日志合同共7/7、wrapper exit0。该UI是仓内新增演示入口，非上游官方Java前端；原Swarm用本机确定性模型、本机Collector，不代真实银行receipt或客户Collector。

精选：[manifest](evidence/jiuwen-topology-20261013/manifest.json)含33项SHA、加manifest共34文件，复制后逐项核SHA，秘密扫描34文件0命中。完整JUnit及DB/密码库仅留本机tmp/test，未入精选。原始日志位于tmp/test/jiuwen-topology-20261013；原生和Java确切目录见closure-summary。源码限定作者复核已做，不替代最终独立整分支审核。

末次实际查看两原应用精选截图：Swarm原聊天页已显示NATIVE_UI_OK，Java当前仓余额演示页显示同回复及平台会话链接，并明确无上游图只显示已采集调用；没有将UI发出/静态卡片状态当终态，也不以本轮响应时长签冷端性能。

Ruling 1：仅单系统唯一Run且system/graph/run/revision/contentHash全匹配才补静态图，合法内联仍优先；代价是无法精确绑定的旧行仍WAITING_SOURCE，不为可见性猜版本。Ruling 2：多Run保R-86复合布局，本包不要求强制collected；代价是推断关系、循环/回放仍须TOPO04/05独立验收。

## 设计与根因核验

TraceQueryService的graphDefinition只读取span正文/ref，graph_topology精确绑定仅用于businessRuns节点集合；纯静态绑定画布接线缺口待有效RED。拟只复用同次精确绑定，不查latest/全局hash、不改原span正文。单系统唯一run、span graph身份、revision/canonical hash/定义身份需全部匹配。多run/缺绑定保WAITING_SOURCE，内联快照兼容不变。

## 执行记录（历史，最终状态以上节为准）

red1测试编译错误（JsonNode无put）和red2八个fixture登记缺必填时间错误不计产品RED，原件保留。后续真实HTTP/SQL、默认fresh全量/输入冻结、保库备份/摘要、浏览器与原生回归结果待写。

red3八案及browser-red2四案403为图摄入缺OBS_INGEST_SYSTEMS，安全拒绝正确；测试显式只授一个随机系统后，red4默认fresh8例1F/0E/0skip、exit1，唯一有效产品失败为v1静态绑定详情null。最小修复已写，定向GREEN待。browser-red四案fetch status用法错误另列。前端243生产输入SHA与前包914/build全同，只复用、不宣称新跑。

green1默认fresh定向35/35、0F/0E/0skip、exit0（StaticTopology8、TraceGraphSpanProjection20、GraphIngestRules7），Maven01:46。无排除默认全量已启动、615输入SHA冻结，正式判定仍不变。四账本check、工具10+10及表格真缺陷0通过，不将这些工具测试充当业务准出。

默认全量末次：target-20261012-174102，1188/1188、211 XML、0F/0E/0skip，wrapper/Maven exit0，485010ms；615源/配置输入启动前冻结后无变化。原始完整JUnit含随机认证属性，只留tmp/test；精选只保存计数摘要、专项受治理HTTP/SQL及SHA，不提升完整XML。前面“全量已启动”为阶段历史。保库新manual015126启动中，备份834199552字节、SHA FAE8CB5B02E7FCBF5936A54E323CB11E0F641F606BEF743E460D097A8FA78C1F，经源/备份双比对；before/offline旧604会话/1405轮内容摘要相同，最终部署/原生/浏览器未签。

部署与浏览器：manual-20261013-015126实际READY7/7，readiness200/UP；deployed历史摘要仍同。browser-final **4/4、33.6s、exit0**：精确旧v1、无原span正文/ref、外system403、无绑定/错graph降级、多run不任选图，以及OBSERVED/UNKNOWN字段、证据ID、提示、实际CSS颜色均通过。静态v1截图已目视，三节点与深浅边可见，候选C标未知，不标未执行；不是原生上游定义图证据。原Swarm/Java回归尚在进行，正式120/85/24不预改。部署wrapper可能因子进程输出管道保持运行，不冒称wrapper已exit0；独立状态/readiness/历史检查及当前实测为部署依据。

## 复跑方法（不打印凭据）

默认fresh后端合同命令：

```powershell
./mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=StaticTopologyBindingHttpAcceptanceTest,TraceGraphSpanProjectionTest,GraphIngestRulesTest' test
./mvnw.cmd -o -f observability/backend/pom.xml test
```

第一条预期35项，第二条以本次实际全量报告为准；固定构建目录不得签收。浏览器使用入库`test/observability/e2e-jiuwen-static-topology.spec.mjs`，按`jiuwen-clock-mixed-20261013.md`末节从本机固定密码库配置运行时账号、ingest及只读JDBC环境，再用全新output目录执行：

```powershell
npx.cmd playwright test test/observability/e2e-jiuwen-static-topology.spec.mjs --workers=1 --reporter=line --output tmp/test/static-topology-manual-unique
```

需实际READY7/7、backend进程启动时显式`OBS_INGEST_SYSTEMS`仅含`native-jiuwen`，否则图发布正确返回403，不能把这个403修成无鉴权接口。该scope是图发布机器权限，不是人类读取授权；调用方在独立PowerShell设置后按现有保库启动方法启栈，退出窗口即不再影响其他启动，不写进账号文件。本包不修改通用空scope默认或自动授予其他系统。此spec预期4项，包含v1/v2、精确绑定、原SQL不变及外系统403；多run只核不选静态定义、无虚假OBSERVED，不代loop/推断边准出。

原应用另用既有两个verify入口：`verify-jiuwen-manual-stack.ps1 -VerifyMetrics`（原Swarm UI及原生完整窗口指标）和`verify-jiuwen-java-demo.ps1 -CaptureLogs`（Java当前仓演示UI及HTTP/SSE/日志）。具体源事件/事实/页面证据及边界在最终结果节记录；不能用平台合成图测试代替原应用。

## 未关闭边界（现行）

本包不代TOPO04/05/06、TRACE05 flavor值格式解析、历史负metric_fact读防御、Token零观察、真实依赖、冷端性能或最终独立整分支审核。暂无提交/推送/合并。

最终卫生：四账本check、10+10账本工具测试、表格管道体检真缺陷0、精选SHA及diff-check均exit0；615后端冻结输入、4浏览器输入末次SHA仍同。34文件精选秘密扫描0命中。扩展源码/文档扫描两处分别人工确认：新增测试第40行随机UUID初始化表达式被宽规则认作值，00既有变更记录的Dify token列名映射被认作赋值；均非固定秘密，不修改代码/旧文字以绕过规则、不放宽扫描器，扩展扫描不冒称自动零命中。系统Python没有pytest，失败exit1；改用这两测试文件既有直接执行入口，分别10/10、10/10、exit0，无安装/环境改写。另记录一次Windows rg路径72通配符错误，改目录搜索，不影响业务证据。下一包按上述未关闭边界取真实反例，不批量顺延PASS。
