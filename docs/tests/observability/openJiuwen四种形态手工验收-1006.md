# OpenJiuwen 四种形态：手工验收步骤（2026-10-06）

## 1009 Java日志包最新增量

**当前先不要重跑启停：** 他方将标准/手工脚本改共用主库与补账号，未经本轮验证；验收后平台前后端退出，旧pointer READY实际5/7。先确认启停归属/库合同再操作，不把以下历史READY/旧隔离库账号验证代签主库，勿按旧命令直接改主库。本轮保所有源码修改/证据，不覆盖他方工作。五页只验范围/查询、洞察七Tab加载与同快照；总览全卡内容/诊断遮挡仍须补验。

中断后的当前交接栈为manual-20261009-150731（READY7/7），始终以manual-current.json实时身份为准。原Swarm及四角色末次5/5，五页面/七Tab最终1/1；报告§7记首次5s等待失败和真实计时、最后可见/DOM同快照复验。洞察首次14s与REL-001降级WARN是性能/查询待整改，不能从功能通过推为性能或指标质量正常。

N.28/R-85执行边界日志已限定验：新原入口111652六例、sample0 111937一例；下方“logs仍0”是前包历史。准备、完整install/repack与运行命令见[日志验证报告§6](jiuwen-java-native-logs-20261009.md)。复跑用verify-jiuwen-java-demo.ps1的ActiveCancellation/CaptureLogs及另一轮CaptureLogs/SampleZero，自动真实打开当前本地Demo页，不称官方上游Java前端；四模块SHA先拒旧包。runner自有19304/19312/19321/19323结束清理，正常18766/18767/19091不停止；勿同时操作这些验收端口。通用日志仍默认关，仅Demo显式开，sample0真实Trace404/可靠Replay有正文不造span；不代签直接日志跳session、原生并行/崩溃或生产门。账号/token仍只读ignored本机文件，不贴聊天。

## 1009 原取消包入口增量（历史；当前交接以最新增量及指针为准）

本机无需重装。normal当前为manual-20261009-021116，始终以tmp/test/jiuwen-task6/manual-current.json指针为准；8765平台与18767原Swarm界面保持运行。新backend原Swarm正常+四角色5/5、五页七Tab1/1。账号只从本机ignored文件读取，不发聊天或入库。

Java活动Task取消、可靠事件/平台终态、同session先后两Task隔离及正常HTTP/SSE/页面最终5/5；最新构建/安装与双SHA、完整复跑命令见[1009报告](jiuwen-java-reliable-cancel-20261009.md)§5/§6。测试JVM退出问题已按测试loopback限定修复；Java logs仍0，无上游图定义，不伪造日志/动态图。历史“无产品界面”指原上游：当前本地仓已有新增余额Demo页，本轮真实打开、发送并点击canonical平台回放，不称官方原Java前端。Studio后端轨A锁定不变。

建议先执行status核现存7进程；执行验收runner时不要并行启停，它会临时启动19304 Java和19312受控模型，结束只停身份核实的两进程，正常栈不受影响。因此跑完19304不可访问是预期，不是手工入口启动失败。

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -ActiveCancellation
```

源码变更先app install、extension install，再Demo forceCreation package；三条具体命令以1009报告§6为准，不能省略启动前的内嵌制品守卫。手工保持Java进程另按下方启停节操作；验收脚本与手工服务不能争用19304/19312。正式150 NOT_RUN/24 BLOCKED未因此完成。

## 1008 当前验证增量（优先于下方历史运行状态）

Java最新取消协议/制品复验见[专项报告](jiuwen-java-cancel-route-20261008.md)：原Demo HTTP/SSE与取消负例3/3；不是活跃业务取消通过。源码变化后须先app package、app install，再Demo forceCreation package，启动器同时核app与extension内嵌散列。app最终682中675通过/7跳过，退出30秒告警保留；可靠取消与真实日志/图不签。普通package曾装旧app，不能省略制品核验。normal运行指针不变，Java验收19304已按身份停止。

来源身份守卫后的最新normal运行目录为manual-20261008-214257（实际使用manual-current.json指针，勿绑定旧目录）。原UI/四角色5/5、五页七Tab1/1，新原始指标973源点/79匹配/0失败及真实HTTP拒收1/1；后端982/982。准备/命令/限制见[来源身份守卫报告](jiuwen-source-identity-guard-20261008.md)§3；旧四包962保历史，不需要用户重装环境。

正常栈已恢复并保留运行，四角色/原Swarm对账5/5、页面1/1；failure/cancel/sample0各1/1，Java最新原HTTP/SSE2/2且512掩码摘要同文，限定指标双跑及平台矩阵24/24已取证。完整步骤/构建/SHA守门与未完成门见[四包报告](jiuwen-fourpack-acceptance-20261008.md)。请显式使用本轮覆盖层，不升级共享Swarm环境：

```powershell
$env:JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-native-exception-20261005/core-overlay3'
```

本轮采指标时在restart命令加`-CaptureMetrics`；失败/取消/sample0分别restart该Scenario后运行`verify-jiuwen-manual-stack.ps1 -Scenario <同名>`，它不会自行重启。Java源码更新后先扩展root install与Demo forceCreation package，再用`verify-jiuwen-java-demo.ps1`核SHA/健康/真实业务，结束只清其自有19304，正常栈不受影响。不要将Java日志0/无图定义、Studio后端SP8或账本全部填写解释为生产/完整验收成功。

手机银行界面 `mobile-ai-bank-ui` 只连接 Spring AI。Jiuwen 验收不打开它。观测平台后端和界面是共用程序，所以平台上的改动需要用原来的 Spring AI 业务再看一眼，避免会话、缺数和权限显示被带偏。这不是把 Jiuwen 接到手机银行上。

四种形态里，当前能亲手点完业务的是 Swarm。Python 高码的可观测挂在同一次 Swarm 进程里的 `bank_obs` 上，没有第二套手机界面。Studio 这一期只核后端，不开 Studio 画布。Java 高码没有产品界面，用接口发一条请求。演示主配置现在会装饰默认处理器并上报会话事件；没有上报口令时进程会在启动时失败，而不是悄悄不留会话。

观测平台口令存在本机固定库里。明文只在 `tmp/test/jiuwen-manual-durable/accounts.local.txt`，不要抄进仓库或聊天。

## 0. 共用准备

1. 安装并使用 PowerShell 7。开始菜单里选「PowerShell 7」，不要用蓝色的 Windows PowerShell 5。
   在窗口里先执行 `cd D:\GitHub\mobile-ai-bank-demo`，后面的相对路径命令都从这个目录运行。
2. 确认本机已有：
   - `D:\GitHub\jiuwenswarm\.venv\Scripts\python.exe`
   - `D:\GitHub\mobile-ai-bank-demo\observability\otelcol-contrib.exe`
   - `mvn`、`npm`、`java` 可在这个窗口里执行
3. 不用再设登录环境变量。观测账号存在固定库 `tmp/test/jiuwen-manual-durable`。空库第一次启动时，脚本会写入 4 个账号，并把明文口令放到同目录的 `accounts.local.txt`。这个目录不进入 git。之后重启沿用库里的口令，登录后不用改密。

   需要查看时用记事本打开 `D:\GitHub\mobile-ai-bank-demo\tmp\test\jiuwen-manual-durable\accounts.local.txt`，只在自己电脑看。不要发口令截图、Cookie或token到聊天。该机制仅供本机loopback验收，不是生产账号发放。

   原 Swarm 安装包没有 `TODO_GENERATION_TOKEN_SESSION_KEY`。不设置变量时，重启脚本使用本机已经验过的覆盖层 `tmp/test/native-user-rerun/core-overlay`，不会改 Swarm 的 `.venv`。要换别的覆盖层时，在同一窗口显式设置：

```powershell
$env:JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/mobile-ai-bank-demo/tmp/test/native-user-rerun/core-overlay'
$env:JIUWEN_NATIVE_DIAGNOSTICS='false'
```

目录不存在时停住，按《openJiuwen本地复跑手册-1005》§2.1用新目录构建/解包；不要靠删除旧环境或放宽Windows安全策略解决。

4. 启动并留下手工栈。它不停止 8080、5173 上的 Spring AI；观测平台与标准栈同端口（9090/9092/8765），两栈互斥。Swarm 工作区每轮换新目录，账号库不换。

   先查记录（不会启动服务/重置口令）：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
```

`STOPPED`只说明没有本脚本记录，不证明端口全空。若启动提示端口占用且没有记录，先把报错端口告诉验收方，不手工结束所有Java/Python进程。`identity mismatch`表示记录与活进程不匹配；脚本保留记录、不执行部分停止，请让验收方核PID/时间/路径，不能删记录绕过。`phase=STARTING`表示曾中断/尚未就绪，不算启动成功。

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario normal
```

成功时窗口会打印两个地址，进程继续留着。另开一个窗口做停止，不要关掉这个启动窗口后再猜进程还在；停止命令读的是记录文件，不依赖这个窗口：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action stop
```

失败时看当轮 `tmp/test/jiuwen-task6/manual-日期时间/` 里的 `obs-backend.err.log`、`native-prepare.log`。端口已被占用时脚本会停下来，不会去关别人的程序。

每次 restart 会换一块新的 Swarm 工作区，观测账号库保持不变。上一轮已经进平台的会话还在这个库里。Swarm 里要重新打开页面再发一句，会话 ID 是新的。

## 1. Swarm 原界面，也是当前 Python 高码的实际入口

Python 高码适配器 `adapters/openjiuwen-python/bank_obs` 由这个 Swarm 进程加载。你在 Swarm 里发出的对话，就是高码轨写出来的会话事实。不需要再开手机银行。

### 1.1 正常一轮

1. 浏览器打开脚本打印的 Swarm 地址：`http://127.0.0.1:18767/`
2. 等到页面底部出现输入框。若顶部有连接失败提示，等它消失再输入。不要刷新很多次。
3. 在输入框贴上这一句，然后按 Enter：

```text
Please reply with the local verification phrase. Do not use tools or perform transactions.
```

4. 等到回复里出现 `NATIVE_UI_OK`。这是本机确定性模型的固定回答，用来对账，不是银行业务结果。
5. 浏览器按 F12，打开网络或 WebSocket 帧，找到 `session_id`。它形如 `web_` 加一段字母数字。把这串完整 ID 复制下来。页面上看不到单独的「复制会话号」按钮时，以 WebSocket 里的 `session_id` 为准。

### 1.2 到观测平台核对同一笔

1. 另开一个浏览器页，打开 `http://127.0.0.1:8765/`
2. 用 `accounts.local.txt` 里的 `jiuwen-admin` 登录。另外三个账号是 `jiuwen-operator`、`jiuwen-viewer`、`jiuwen-auditor`，分别对应运维、只读和审计。后三个只能看已经授权的系统。超级管理员可以看全部。
3. 顶栏找到名为「系统范围」的下拉框，选 `native-jiuwen`。当前选择框显示系统键，不是展示名称 `Native Jiuwen local acceptance`。手机银行那个 `mbank-demo` 只在复核 Spring AI 时使用。
4. 左侧点「会话回放」。在列表里找刚才的会话 ID。行上的系统应是 `native-jiuwen`，生产者应是 `native-jiuwen-e2e`。
5. 点开该行，弹出标题为「会话回放」的窗口。看这一轮的输入和 `NATIVE_UI_OK`。没有 token 或没有耗时的格子应显示缺数，不要把 0 当成已经测到。
6. 左侧点「链路追踪」。用会话或 Trace 找到同一 ID。有树可以展开。没有图定义时页面保持「无图」，不要按 span 先后猜拓扑。
7. 左侧点「日志查询」。在 `session.id` 输入框贴上同一个会话 ID，点「查询」。只应出现这一笔的日志。
8. 左侧再看「总览大屏」「指标全景」和「AI 洞察」。AI 洞察里有七个 Tab：智能诊断、准确率分析、Agent 性能、Token 用量、外部调用、业务转化漏斗、用户满意度。这些是窗口聚合页：选相同系统和时间窗、核目录及来源，不要求每页直接出现会话ID，也不要求聚合TTFT等于单条Trace耗时。缺来源应保持等待，不能把空卡片当成0；真实遥测有值也不能冒充可靠业务总量。浏览器较窄时可点Tab左侧图标/文字或使用右侧更多菜单；漏斗中心点击曾一次未激活，见1008报告，不冒签窄屏全部交互。

### 1.2A 可复跑的一键验证（1008新增）

保持手工栈READY，暂时不要并行stop/restart。在本仓PowerShell7窗口执行：

```powershell
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1
```

脚本在内存读取本机账号，先核7个自有进程，再用真实浏览器验证四角色登录/登出、原Swarm正常对话、SQLite源事件与H2事实、Replay/Trace/日志，以及五页面和七洞察Tab。不会重置密码或首次改密、不会发银行交易。结束后服务仍保留。输出必须同时有第一组`5 passed`、第二组`1 passed`且命令退出码0；只见部分通过或无输出不算整包通过。证据在当轮manual目录的`browser-时间/`。

只想检查四角色、不触发新回合时：

```powershell
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -LoginOnly
```

本机明文账号文件、Cookie、ingest token和网络trace均不要分享。精选证据与当前范围见《Jiuwen新版入口与页面矩阵验证报告-1008》。这套正常回合不代签Finance receipt、Java整链、指标双跑、生产Studio或客户Collector。

### 1.3 失败一轮

1. 在观测平台退出登录即可，栈先停掉再换场景。停止命令见上文。
2. 在 `D:\GitHub\mobile-ai-bank-demo` 执行：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario failure
```

3. 观测平台仍用原来的 `jiuwen-admin` 登录。换场景不会清空账号。
4. Swarm 页面重新打开 `http://127.0.0.1:18767/`，发送与正常轮同一句英文。
5. 页面上应出现 `LOCAL_DEPENDENCY_FAILURE`。复制新的 `session_id`。
6. 观测平台会话回放里，这一笔的状态应是失败，而不是完成。不要沿用上一轮的会话 ID。

### 1.4 取消一轮

1. 再重启为取消场景：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario cancel
```

2. 观测平台若还开着，刷新即可，不用重新改密。打开 Swarm。
3. 发送同一句英文。模型会故意停住。等输入框右侧的发送按钮变成方块（悬停提示为停止）后再点它。不要在发送后立刻点。
4. 对话应停下来。复制这个新会话 ID。
5. 观测平台里这一笔应为已取消。若模型一直不停、按钮也不变方块，在浏览器另开 `http://127.0.0.1:19310/release` 放开模型，然后把现象记下来，不要改判为成功。

### 1.5 采样为 0

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario sample0
```

再登录、再发同一句，应仍看到 `NATIVE_UI_OK`。观测平台里会话回放还在，链路追踪和日志应为空。采样为 0 只丢掉遥测，不丢掉会话事实。

进程重启不用手点。那一段由验收脚本按已记录的进程去做，避免误关别的 Java 进程。

## 2. Python 高码，单独还有什么要做

没有第二个可启动的手机银行。`mobile-ai-bank-ui` 的 `.env` 固定把 `/api/bank/chat` 转到 `127.0.0.1:8080`，那个端口是 Spring AI。高码迁到这个手机界面仍是方案，仓库里没有这条已接通的运行路径。

因此 Python 高码的手工部分就是第 1 节。做完后把正常、失败、取消三个会话 ID 发回来即可。不要为了高码再去点手机银行。

## 3. Studio 低码

这一期不构建、不打开 Studio 前端，也不在画布上点运行。依赖已经在 2026-10-06 装完，目录是 `tmp/test/studio-pip-20261005/backend/.venv`。不需要再执行安装脚本。

你这边没有按钮要按。后续探针由验收方用这个已装好的环境跑后端。若安装目录被删，再按 `docs/tests/observability/Studio轨A-手动安装与接力-1005.md` 第 1 节重装，装完把终端最后 20 行发回来。不要同时开两个安装，不要改系统安全策略。

1007更新：SP-A–H八检查点已全部BACKEND_PROBE_PASS；独立run19及既有run22/run23均14项。无需为这8项再手工装依赖或起Studio前端。生产接入另门，不把探针的mode=0当生产mode=1。

生产库、只读账号和真实 `mode=1` 仍不在本机，这部分保持做不了，不要用调试库代替。

## 4. Java 高码

Java 演示页面和接口在同一个进程。服务在 `D:\GitHub\agent-runtime-java`，启动类 `com.openjiuwen.service.demo.DemoAgentApplication`，端口 8090。浏览器打开 `http://127.0.0.1:8090/`，默认问题是「查余额」。未设置模型环境变量时使用本地余额夹具，不访问真实账户。

1. 先确认 8090 没被别的程序占用。
2. 在该仓库执行已记录的三条测试，确认构建本身是好的：

```text
mvn -pl service/agent-service-demo -am "-Dtest=DemoAgentApplicationTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl service/agent-service-demo "-Dtest=DemoMcpToolCallEndToEndTest" test
mvn -pl service/agent-service-demo/example/a2a "-Dtest=ExpenseReviewWorkflowTest" test
```

3. 要手工打一条请求并在观测平台留下会话时，先确认手工栈已启动，再在该仓库读取本机口令并启动。口令文件只在本机，下一次手工栈重启才会写出；不要把口令贴进聊天或仓库。

```powershell
$env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN = (Get-Content -LiteralPath 'D:\GitHub\mobile-ai-bank-demo\tmp\test\jiuwen-manual-durable\ingest.local.txt' | Select-Object -Last 1).Trim()
mvn -pl service/agent-service-demo spring-boot:run
```

4. 另开窗口：

```powershell
Invoke-RestMethod -Uri 'http://127.0.0.1:8090/health'
$body = @'
{"conversation_id":"manual-java-readonly-1007","message":"Say hello only. Do not invoke tools or perform transactions.","stream":false}
'@
Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8090/v1/query' -ContentType 'application/json' -Body $body
```

字段来自实际 DemoAgentApplicationTest：`conversation_id`、`message`、`stream`。浏览器打开 `http://127.0.0.1:8090/` 发送「查余额」，回复里应有 1280.50，页面给出同一会话号的平台链接。系统范围选 `java-jiuwen`。这条高码没有图定义，动态路径图显示「无图定义」。

这条演示用的是装饰后的 `OtelJiuwenCoreAgentHandler`。会话事件带掩码后的问答摘要和耗时，同时把 span 发到手工栈 Collector `19318`。平台系统范围选 `java-jiuwen`。测试配置不导入这份开关。Java 整链在这次带正文和 span 的请求被平台收下之前不能签。

## 4.1 原始 JiuwenSwarm.exe

`C:\Program Files\JiuwenSwarm\jiuwenswarm.exe` 用安装包自带的 Python，数据目录是 `C:\Users\Administrator\.jiuwenswarm`。双击时没有验收脚本设置的环境变量。这份用户配置原来没有 `telemetry`，所以官方遥测默认关闭，不会往 Collector 送 span。安装包里的 `openjiuwen` 没有 `DeepAgentRail`，验收用的 `bank_obs` 无法装进这个进程，因此双击也不能产生带问答正文的会话事件。

验收脚本启动的是仓库里的 Swarm 源码，并换了独立数据目录、覆盖了 core、打开了 `bank_obs` 和环境变量。那不是这个 exe。

已安装的 `C:\Program Files\JiuwenSwarm\jiuwenswarm.exe` 包内没有 `load_telemetry_config`，也没有 `DeepAgentRail`。改 `~\.jiuwenswarm\config\config.yaml` 的 `telemetry` 再双击，不会向 Collector 导出 span，也不会在平台留下会话。2026-10-08 19:13 桌面进程已按该配置启动，19:15 本地会话 `web_1a11b396882_9381a094bbb3` 收到「你好」，平台会话列表仍为空。会话回放要等能加载 `bank_obs` 的源码栈。

## 5. 顺手复核 Spring AI 时才打开手机银行

只在要确认共用观测平台没有弄坏原来的业务时做。与第 1 节的 Jiuwen 栈可以同时开。

1. 在 `D:\GitHub\mobile-ai-bank-demo` 用原来的全栈脚本重启 Spring AI 那五件（Collector、Prometheus、观测后端 9090、主应用 8080、观测界面 8765）：

```powershell
pwsh -NoProfile -File observability/scripts/restart-observability-stack.ps1
```

2. 另开窗口启动手机界面：

```powershell
cd D:\GitHub\mobile-ai-bank-ui
npm run dev
```

3. 浏览器打开 `http://127.0.0.1:5173/`。在对话里提交一笔真实业务，不要只打开一张卡片。
4. 打开 `http://127.0.0.1:8765/`，系统范围选手机银行 Demo（`mbank-demo`），按会话找到这一笔。
5. 把这个会话 ID 发回来。它不能用来给 Jiuwen 或 Swarm 签字。

模型密钥仍来自被忽略的 `config/application-local.yml`。没有这份文件时，手机对话起不来。

## 6. 需要你提前准备的外部条件（本机模拟不能代替）

| 门 | 你先准备什么 | 完成到哪一步再交给验收方 |
|---|---|---|
| Finance真实receipt/SSE（R01） | 经批准的金融沙箱地址、可执行额度/测试收款对象、失败与取消场景、凭据的本地配置路径；不能提供生产真实资金账户作替代 | 先确认这是沙箱并明确允许的操作，再由验收方给原UI逐步点击步骤；目前不凭空给“转账按钮”操作。回传脱敏receipt编号、session/trace、时间；不发密码或完整卡号 |
| 客户Collector（R07） | 可控测试部署、Collector版本/配置文件路径、三信号出口/认证的本地配置、修改与重启窗口 | 提供脱敏配置与允许窗口，验收方先核配置再跑PII/采样/重试。不要先重启客户常驻服务 |
| 生产等价身份/ACL/TLS（R08） | 测试域名与HTTPS代理、本机安全凭据入口、至少两个系统和受限测试角色、明确的producer归属 | 验收方给授撤权/404零写/CSRF及basename矩阵；你仅在测试账号操作，不删除旧生产授权 |
| Studio后续生产轨（R06） | 源DB方言/版本、只读账号、审批过的四表profile与可信system/producer映射、mode=1真实执行及稳定conversation_id来源 | 只读验证schema/实际数据后才能接reader/query/UI；缺会话键保持WAITING_SOURCE，不用traceId代造 |

当前可先做第0–1节Swarm本机手工体验，失败/取消/sample0分轮运行。发回：场景、时间、sessionId、systemKey、producer、脱敏现象/截图及日志目录即可。不要为了外部门安装额外生产组件、删除DB或修改系统安全策略。

**本手工启动入口的最新范围**：1007安全回归17/17及语法通过；当时19091/18766已有服务、归属尚未确认，所以新版本整栈启动/持续登录/原UI点击与正常停止端口释放尚未重验。原自动化Swarm成功子矩阵保留，不能代签这段新增启动入口。详见《Jiuwen手工入口安全与Studio状态同步验证报告-1007》。

**1007收尾探活：**现存旧入口手工栈已找到记录且status为7/7存活，日志`manual-20261007-190212`。观测`http://127.0.0.1:18766/obs/`、Swarm`http://127.0.0.1:18767/`与后端健康均HTTP200，服务保留；可以先直接打开两页按§1体验，不必为“安装”重复启动。旧格式phase空不当作新READY，HTTP200不代表登录/同业务已验。后续新入口启停验收时先确认无人使用，不能同时启动第二套同端口栈。
