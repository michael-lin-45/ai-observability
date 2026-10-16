# Jiuwen 三视图逐案补验收（2026-10-12）

状态：本包限定通过；只新增签收OJ-TRACE-01/02/03/06及OJ-TOPO-02，其他原案不代签。正式启动基线113 PASS/92 NOT_RUN/24 BLOCKED，末次118 PASS/87 NOT_RUN/24 BLOCKED，229基数不变。设计与逐案子检查见72 F1/F2及[计划](../../plans/jiuwen-resume-20261004/trace-views-1012.md)。以下“待/进行中”均为历史阶段记录，以末次结果为准。

## 缺陷与验证过程

| 缺陷 | 根因及最小整改 | 已取证 |
|---|---|---|
| TRACE-VIEW-01 | TVD公共other徽章仍OTHER，改中文类型未识别，内部枚举不变 | 组件RED与02合计2F/55P，首定向172/172 |
| TRACE-VIEW-02 | collected调用森林缺业务动态图WAITING_SOURCE提示 | 不造兄弟/START/END/回放；真实定义图反控制无缺源提示 |
| TRACE-VIEW-03 | buildSpanTree无根只取first，有根也丢缺父孤儿 | 真实浏览器SQL2条而tree1条；后端4反例4F，修后定向29/29，新全量待 |
| TRACE-VIEW-04 | collected画布临时span丢duration，节点0ms而Inspector100ms | 截图实见；SVG正/零/负/缺四反例3F/1P，修后5文件191/191，末次全量待 |

首前端全量106文件910/910、879.825秒，build57.495秒exit0；243个src/config/package输入启动冻结且未变。它发生在04修复之前，仅阶段证据，不能代末次。后端默认fresh有效RED4F/0E/0skip；定向29/29、03:59、exit0。两Maven误并发但独立时间戳目录，后续串行；PS首次未引号逗号-Dtest解析失败宿主exit0不计成功，修后重跑另取报告。

首浏览器3例2P/1F（48.2秒）保存在tmp/test/jiuwen-traceviews-20261012/browser，不覆盖失败。合同夹具不是原生业务或客户Collector。当前开发没有删除或修写历史事实；后续正常停启、离线备份、部署前后历史摘要及原Swarm问答须另取证。

## 完整签收条件

- OJ-TRACE-01：四类来源span全部保结构、列表检索，业务根100ms与详情同值；team未知仍保留，不猜新kind。
- OJ-TRACE-02/03：仅工具名语义键正确TOOL与瀑布，未知类型中文徽章并保留原节点，SQL/API/UI前后不改事实。
- OJ-TRACE-06：控制部分导出siblings，缺父提示PARTIAL，不补伪父/步骤成功、无缺源图回放；不冒称实际随机采样可靠性或遥测无损。
- OJ-TOPO-02：无图定义的agent序列只展示原父调用森林、显式WAITING_SOURCE，兄弟无顺序边/无START/END/无执行回放。真实定义反例不显示缺源。
- 原Swarm原前端正常问答：源持久事实/重试/平台逐字段对账及非空结构、瀑布和调用森林，未知中文提示和父边完整；仍为本机确定性模型与Collector。
- 全量、build、保库部署及新运行浏览器齐全后才签相应原案。TRACE04/05和其余拓扑、性能/依赖/最终独立整包审核仍另门，不因本包通过代签。

## 末次结果与证据

| 门 | 实测结果 | 边界 |
|---|---|---|
| 后端默认fresh全量 | target-20261012-143143，1177/1177、209 XML，0F/0E/0skip，Maven及wrapper exit0，672.490秒 | 613输入启动冻结且SHA未变；四个建树反例均通过 |
| 前端无排除全量及build | 106文件914/914，Vitest791.97秒；build43.536秒，均exit0 | 243个src/config/package输入冻结未变，不冒称整仓输入均冻结 |
| 真实浏览器平台合同 | 4/4、40.1秒、exit0 | 四类来源、唯一工具键、未知徽章、无定义森林、缺父不完整；900宽截图实际检查 |
| 原Swarm UI及共享页面 | 四角色/原问答可靠对账5/5，页面七洞察Tab1/1、34.0秒，runner exit0 | 2源事件=2平台事实，ACK重试去重；7 span、4瀑布、3未知节点保留；无图定义不猜路径 |
| Java当前仓Demo UI/HTTP/SSE/日志 | 7/7、约1.2分钟、runner exit0 | 含2条平台日志合同；HTTP/SSE各1源=1事实、各3 span/2日志；UI源=事实1；日志源/SQL/API各2且撤权清旧 |
| 保库部署 | manual-20261012-224546，实际READY7/7；统一9090/8765，原Swarm18767 | 正常停旧自有栈，离线H2关闭后备份SHA一致，默认全量新制品启动；启动wrapper后台管道未返回，不冒称其exit0 |
| 历史守恒 | 部署前、离线、部署后、Swarm后、Java后五次604旧会话/1405旧轮次内容SHA相同 | 新验证追加7会话/7轮；末次864/1695、432035 span、861日志、2172事实。迁移COMPLETED，非合同异常隔离0 |

精选[manifest](evidence/jiuwen-traceviews-20261012/manifest.json)列36件证据及SHA，加manifest共37件；[closure-summary](evidence/jiuwen-traceviews-20261012/closure-summary.json)、[部署证明](evidence/jiuwen-traceviews-20261012/deployment-proof.json)包含完整数值和来源。备份834199552字节，SHA256 `26fccf8aacdbc5afab8e3a0c94d986b0d63163e4607a88a9b746a41b39af4e26`。凭据、数据库、完整JUnit认证属性只在本机，不入精选。

末次卫生门：36项manifest逐文件重算SHA一致，37件精选+本报告/计划共39文件secret_scan零命中；表格审计真缺陷0，四账本自洽检查通过、非目标判定SHA与施工前相同，账本工具20测试及168子检查通过；git diff --check exit0（仅既有LF/CRLF提示）。这些是本包工具/卫生门，不替代整包独立审核。

首后端full虽1177绿但输入字节SHA变化，wrapper exit1拒签；最终另目录冻结重跑才准出。证据整理脚本第一次语法错误未执行复制，修正后真实exit0；secret_scan初次2命中为本报告运行时环境变量赋值语句，不含口令，已改Set-Item表达并复扫。原始RED、首浏览器2P/1F、修前910全量、被拒full均保留，不覆盖失败。

正式账本为OJ37 PASS/42 NOT_RUN/15 BLOCKED，T081/45/9，合计118/87/24；111未签=58本地+13本地依赖+22Studio后续+18外门。原92本地已闭34、余58；24 BLOCKED并非全外部（18外部+6Studio）。非目标判定守恒检查覆盖OJ/T0/LC/SP四账本。本包不代TRACE04/05、其余拓扑/时钟、冷端性能、真实依赖、最终独立整包审核；TC-MAPE-01仍待用户澄清，不静默改判。

Java这里是原始Java运行链配本地新增Demo UI，不是上游官方Java前端；原Swarm才是上游原前端。本轮全部使用本机确定性LLM和本机Collector，未验证Finance银行receipt、客户Collector、Studio生产或生产SLO。后端SpanNodeVO历史缺失duration归零仍另门，本包仅修collected适配丢值，不虚称所有来源NULL合同已闭。

源码/运行/合同/正式逐案/整包审核分轨。下一步按既定顺序补Trace时钟与其余拓扑、洞察/真实依赖，再做冷端性能、冻结与独立整包审核。

## 本包手工复跑准备

从仓库根打开一个新的PowerShell 7窗口；只使用已启动的统一9090/8765栈，先只读检查，不清库、不删除lock、不改密码：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
```

必须显示READY且alive=7/7；若不是，不执行下方测试，按四形态手工验收指南处理。合同测试只追加带明确contract名称的新Trace，不修改历史记录。原Swarm对账另用以下已有runner（实际原前端18767问答、本机模型19310、可靠事件/平台对账及共享页面）：

```powershell
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1
```

Java回归使用既有辅助服务runner；它会检查19304等专用端口和制品，再启动当前仓Demo/本机Collector，运行后清理自有辅助进程，不清共享数据库。请勿同时手工占用该端口：

```powershell
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
```

应见7测试全通过并输出`java-original-<时间>`证据目录。该UI为本地新增Demo页，不是上游官方前端；若任何测试失败，保留目录，不以已有历史结果覆盖。

四条平台合同spec需要同一READY栈的本机凭据和H2 jar。下列操作只在本机新窗口内读取密码库，不打印口令，也不保存storageState；运行完成关闭该窗口。不要把账号/口令文件或完整环境变量复制给AI或提交Git：

```powershell
$state = Get-Content -Raw tmp/test/jiuwen-task6/manual-current.json | ConvertFrom-Json
if ($state.phase -ne 'READY') { throw '需要READY栈' }
$account = Get-Content tmp/test/jiuwen-manual-durable/accounts.local.txt |
  Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
$parts = $account.Trim() -split '\s+'
if ($parts.Count -ne 3) { throw '本机账号记录不完整，请勿重置密码' }
$env:OBS_E2E_ADMIN_USERNAME = $parts[0]
Set-Item -Path Env:OBS_E2E_ADMIN_PASSWORD -Value $parts[2]
$env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
$env:OBS_UI_BASE_URL = $state.observabilityUi
Set-Item -Path Env:OBS_E2E_INGEST_TOKEN -Value ((Get-Content tmp/test/jiuwen-manual-durable/ingest.local.txt |
  Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Last 1).Trim())
$env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' |
  Sort-Object FullName -Descending | Select-Object -First 1).FullName
$env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:D:/GitHub/mobile-ai-bank-demo/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
$runOut = 'tmp/test/jiuwen-traceviews-manual-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8)
try {
  npx.cmd playwright test test/observability/e2e-jiuwen-trace-views.spec.mjs --workers=1 --reporter=line --output $runOut
  if ($LASTEXITCODE -ne 0) { throw '合同测试失败，保留输出目录排查，不按成功签收' }
} finally {
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD,Env:OBS_E2E_INGEST_TOKEN -ErrorAction SilentlyContinue
}
```

结果检查：四条测试必须全部通过；各测试输出有SQL/API合同JSON和页面截图。`trace-all-kinds`是四种来源结构保留及100ms一致性，`trace-kind`是工具名唯一语义及未知类型，`trace-no-definition`是原父边/无伪路径与900宽页面，`trace-partial`是缺父不完整降级。它们不是四次原生业务，不能代签Finance receipt、客户Collector、Studio生产UI或生产SLO。
