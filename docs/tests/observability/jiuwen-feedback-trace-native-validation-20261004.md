# Jiuwen 反馈写安全、非空链路日志与原生入口验证（2026-10-04）

范围：dev-jiuwen 当前在途代码；未提交、推送或合并，未切换上游分支。按用户要求先反馈安全，再非空 Trace/日志与原生应用。正式 OJ94/T0135/SP8 不新增编号、不按回归数代签。

## 1. 已完成及证据边界

- OJD-60 限定整改通过：控制台严格 DTO + 当前授权 + 复合身份事务写；旧裸 sid 仅授权内唯一时写，多命中409、未知/他域404零写；只改评分/原因，不改业务 endTime。public/mobile 保既有 Demo 展示凭据兼容，不接受自报系统；非 Demo、身份碰撞、多 hash、无展示凭据拒绝。旧回答表没有复合身份，因此拒绝非 Demo 回答级接入而非悄悄降级会话评价。
- 前端按三元组记评价；缺身份/disabled 真禁用，失败显示可重试且不标已提交，切换/关闭/卸载不接纳旧回调。真实浏览器点反馈，失败注入只在客户端测试层；重试与越权/撤权均走真实后端并回读 DB。
- OJD-61：非空实跑发现 TraceDetailVO 无 system 字段，前端合法详情被防护拦截。补存储 span 的实际 systemKeys 集合，单系统额外给 systemKey；多系统不伪称首行归属。服务端仍要求所有实际系统可读，前端逐项校验当前范围，不放宽权限。与 Session 的可信 producer 补全分开，无 Session 也可看 Trace。
- 平台非空三视图及日志通过：已登记 A/B 服务名的合成 OTLP，真实摄入、查询和浏览器，无响应 mock。三层结构与3根时间条、定义 answer/未执行 fallback 均核；另核2个非空 Agent span 无图定义明确提示且不画猜测图。日志精确 user/session 只出 A 正例，近似 ID/错用户/错会话/B 同号均不漏；B 显式请求403，双授权合并/收窄有归属。
- 原生 Swarm 原始前端已构建、实际打开、连真实 Gateway/AgentServer，并经 UI 发送无工具/无交易指令，收到本机确定性模型文本及实际 chat.final。没有 mock UI/WS/runtime。**模型是本机测试依赖，不是真实 LLM；尚未证明这次原生 turn 的 Rail/Outbox→观测平台导出，更不是 Finance 交易 receipt。**
- Studio 仍遵守仅后端轨 A，不构建、不启动其前端。预检尚有配置/依赖/数据库前提，未签 BACKEND_PROBE_PASS 或生产接线。

## 2. 当前运行结果（不跨轮累加）

| 检查 | 结果 | 当次证据（tmp/test/jiuwen-resume-20261004） |
|---|---|---|
| 反馈真实 HTTP RED | 6例5F、0E，exit1 | feedback-http-red.log |
| 反馈 UI RED | 8F、0E，exit1 | feedback-ui-red.log |
| 反馈定向 GREEN | 后端27/27、UI33/33，exit0 | feedback-target-green2.log、feedback-ui-regression-target2.log |
| 反馈首次全量前端 | 814例2F，exit1；不签通过 | feedback-frontend-full1.log |
| 反馈低并发全量复测 | 97文件814/814，exit0 | feedback-frontend-full2.log |
| 反馈全量后端 | 897/897、0F/0E/0skip、exit0 | feedback-backend-full.log |
| 反馈实际浏览器 | 16/16、exit0 | feedback-browser-run1.log |
| 非空平台首轮 | 16PASS/3FAIL、exit1 | nonempty-browser-run1.log |
| Trace 元数据 RED | 后端10例2F/0E，UI3例2F，exit1 | trace-attribution-red.log、trace-ui-red.log |
| Trace 元数据定向 GREEN | 后端16/16、UI14/14，exit0 | trace-attribution-green.log、trace-ui-green.log |
| 最后全量后端 | 899/899、0F/0E/0skip、173 XML，exit0 | trace-backend-full.log；target-20261004-135630 |
| 最后全量前端 | 97文件816/816，exit0 | trace-frontend-full.log |
| 最后构建 | exit0、40.13s；仍有大chunk警告 | trace-frontend-build.log |
| 非空平台第二轮 | 19/19、exit0 | nonempty-browser-run2.log；独立库20261004-215106-3c1d826a |
| 非空平台最终截图轮 | 19/19、exit0；截图显式落盘并逐张查看 | nonempty-browser-run3.log；独立库20261004-220439-a6b18978 |
| 原生 Swarm 构建 | tsc + Vite exit0、25.10s | native-swarm-build1.log；native-swarm-dist |
| 原生 Swarm 浏览器 | 最新2/2、exit0，无skip；完成原生引导后无遮挡截图 | native-browser5.log；native-browser5下截图及脱敏终态元数据 |
| Studio 环境预检 | 输出3个前提PASS、5个BLOCKED、4个NOT_RUN；不是8项探针通过 | studio-preflight.log、tmp/test/studio-probe/preflight.20261004T215135.json |
| 最终静态检查 | XML汇总899/0/0/0、173份；表格真缺陷0；diff检查及限定文本秘密扫描exit0 | final-checks.ps1实际执行；秘密扫描仅报告/精选文本/新增可复跑测试，不代表全仓安全审核 |

首轮前端问题：AppLayout 测试把 DOM 出现等同于 passive effect 已执行，补 waitFor 仍断言相同精确挂载次数；TokenCost 等待在高并发负载下超时，未改产品或削弱数据断言，低并发定向及无排除全量再绿。首轮日志 E2E 误要求消息不带现有模块前缀，按真实完整展示文本校正；排除/精确计数 oracle 不变。

最终 whitespace 检查第一次错误地关闭仓库 autocrlf，使现有 CRLF 被当尾空白大量报错；未因此批量重写用户文件，改回仓库换行处理并显式认可 cr-at-eol 后 diff 检查 exit0。编码/换行策略不属于本包功能修改。

原生过程失败保留：模型端口19305实际为上游 Web HTTP 自动端口，首次模型启动失败；未停止未知服务，换19310。原生二次后端启动遇自有旧实例仍占19301，失败；校验 Python shim/实际父子进程后只结束自有进程树再启动。原生首次 turn 断言误要求 chat.final 含正文，源码实际允许流式 delta 后发空 final，改为“可见助手文本 + 同轮终态事件/非空session”两项并列，不用文本冒充银行终态。

截图复核再抓到首次模型引导异步覆盖聊天页：仅在发送前检查遮罩可能过早通过。native-browser4 的终态后零遮罩断言有效见红（1PASS/1FAIL、exit1）；测试通过原生“更多→我知道了→工作”完成引导，只写隔离工作区的引导开关，不保存或改模型配置，不隐藏 DOM。native-browser5 2/2 exit0，终态后零遮罩及助手文本再次确认。

精选证据及来源说明见 [截图索引](evidence/jiuwen-feedback-trace-native-20261004/README.md)：结构树/瀑布、定义图、无定义提示、精确日志均为 synthetic-platform；原生截图为真实 Swarm UI + 本机模型回合。两类证据不可互相替代。

## 3. 可复跑方法

### 平台（新库）

PowerShell7，在仓库根设置进程内 OBS_E2E_ADMIN_USERNAME 与强密码 OBS_E2E_ADMIN_PASSWORD，然后：

```powershell
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766
```

runner 新建独立 H2，确认迁移 COMPLETED 后登记 A/B，真实引导及一次改密，独立 machine token；管理端口0，业务端口均 loopback。端口已占用即失败，不结束现有服务。运行三份 Playwright spec 共19条，结束只清理本次服务，DB/日志不删。含结构树、瀑布、图定义/无定义、精确日志、菜单/路由/API、安全反馈、撤权、晚到、身份及 Bridge。

```powershell
cd observability/backend
mvn -B test
cd ../frontend
npm test -- --maxWorkers=2 --minWorkers=1 --reporter=default
npm run build
```

### 原生 Swarm（限定 smoke）

本轮四元组：jiuwenswarm @ dev-stable @ f38d72ba17，浅仓；实际 .venv 的 openjiuwen 0.1.16 从 site-packages 加载，不是自动加载旁边 agent-core checkout（c7e844b5f）。没有 fetch、升级/重建共享 .venv，也没有改上游源码；最后 git status 仍 clean。不得称作 finance/icbc_shanghai 分支或七仓全量验收。

隔离目录是 tmp/test/jiuwen-resume-20261004/native-workspace。由原生启动生成模板，config/.env 中仅将模型设为本机19310及无秘密 dummy key。不可复用个人主目录或生产配置；该目录不提交。实际启动参数及操作：

1. 启动本机只读模型依赖：python test/observability/fixtures/native_model_server.py --port 19310。
2. 设置 JIUWENSWARM_DATA_DIR 指向隔离目录、JIUWENSWARM_ROOT 同目录、JIUWENSWARM_CLI_PORTS=1、JIUWENSWARM_EDITION=personal；AGENT_PORT=19301、GATEWAY_PORT=19302、WEB_PORT=19303、FRONTEND_PORT=18767。模型 API_BASE=http://127.0.0.1:19310/v1、MODEL_NAME=native-local-model、MODEL_PROVIDER=OpenAI，dummy key 不是认证证据。
3. 用 D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe -m jiuwenswarm.app，确认 AgentServer/Gateway/WS 真监听。Web HTTP 自动值是 WEB_PORT+2=19305；若覆盖须使用 GATEWAY_WEB_HTTP_PORT，不是 WEB_HTTP_PORT。
4. 在原始 jiuwenswarm/channels/web/frontend 设置相同 JIUWENSWARM_ROOT/FRONTEND_PORT/WEB_PORT，npm run dev -- --host 127.0.0.1。predev/prebuild 的 agent-data.json 输出仅允许进入隔离工作区，禁止回落写上游 resources。
5. 本轮原生 build 使用 npm run build -- --outDir 指向 tmp/test/jiuwen-resume-20261004/native-swarm-dist，没有覆盖上游 dist。
6. 进程中设置 JIUWEN_NATIVE_UI_URL=http://127.0.0.1:18767、JIUWEN_LOCAL_MODEL_URL=http://127.0.0.1:19310/health，在我方仓根跑下面命令。测试实际 config.get→RPC应答、页面无断连/JS异常，再由原生编辑器发送无工具/无交易指令，核助手文本和带session的 chat.final。首次引导如出现，按原生“更多→我知道了→工作”完成；测试回合结束还要确认无引导遮罩。只操作隔离工作区。

```powershell
npx playwright test --config playwright.config.mjs test/observability/e2e-native-jiuwenswarm.spec.mjs --workers=1 --output tmp/test/native-swarm-browser
```

当前命令的前提为隔离工作区已经初始化、上述进程已启动；它不是自动安装/全生命周期七仓 runner。不要通过这个 smoke 将 OJ-PY/Finance/Collector 升级 PASS。

## 4. 待完成与风险

1. 原生 Swarm 的真实工具/业务终态、Rail可靠事件→outbox重试→平台Trace/Replay/日志串联尚待补；本轮 native-turn-boundary.json 明示 bankReceipt=false、platformExportVerified=false。
2. finance/icbc_shanghai 真交易 receipt/SSE、Java 上游缺图定义边界及并发 sibling、Studio 轨A启动/DB快照/查询适配；后两者不得从 span 顺序或 traceId 猜图/会话。Studio 生产 DB 与模式准入/身份来源仍是独立门。
3. 客户 Collector G-OTEL-1、生产身份/跨系统 ACL、MySQL 旧库与TLS外部门未闭；本轮 A/B synthetic 没有提供这些环境证据。
4. 反馈采用事务内当前授权检查，不声明并发撤权与事务提交之间线性化/行锁保证。匿名 answer_presented 不是生产用户身份；跨系统回答表迁移尚未实现。
5. 94/135/SP8 逐案映射、全功能矩阵与整包独立代码审核/重构未完成。自检不等于独立安全评审；按当前执行约定不创建子代理。

没有手工删除 DB、没有真实银行写操作；运行期原生 SDK 自动清理其过期临时锁库，属于 SDK 启动副作用，不是我方手工删除业务数据。中断后的自有进程应按进程来源验证后清理，不按端口盲杀。

本轮结束已核对父子命令行，清理自有 Swarm、原生 Vite 及模型 fixture 进程；19301/19302/19303/19305/18767/19310 无剩余监听。平台 runner 已自行退出清理；所有 DB/工作区/日志保留，不影响其他服务。
