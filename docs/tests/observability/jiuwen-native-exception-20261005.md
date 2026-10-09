# Jiuwen 原生异常、取消、零采样及恢复验证（2026-10-05）

状态：限定E1–E5已收口，失败、取消列表、零采样及限定真实重启四个原UI场景均通过；本报告只签已列证据，不签 R00、Task7 或正式 OJ94/T0135/SP8 全部完成。继续 dev-jiuwen，未提交/推送；其他作者在途代码保留。

## 1. 范围与现行合同

按 00、72 N.14 与 `docs/plans/jiuwen-resume-20261004/native-exception-design.md`。原始 Swarm 前端、Gateway、AgentServer、SDK Rail、SQLite outbox、本机 Collector、实际平台独立 H2 与认证浏览器均运行；只用本机模型替代外部依赖，不做真实交易，不补发合成事件冒充来源。

取消只保护同 turn，不丢冲突事实，不冻结新 turn。可靠事件与采样遥测分开；缺源不补 0，无 graph definition 不猜动态路径。实际重启须源未 ACK、旧自有进程退出、新 PID、同 outbox/body 重投及平台去重，不用对象重建代签。

## 2. 已完成验证

| 验证 | 结果 | 证据（tmp/test/jiuwen-native-exception-20261005 下） |
|---|---|---|
| 取消冲突真实 H2 RED | 17 例，5F/0E，exit1；另两新判据初始已绿，如实分开 | backend-red.log |
| 会话/身份扩大定向 | 33/33，exit0 | backend-green.log |
| H2 存储时间精度探针 | 首轮缺 create-drop 1E；修测试装配后 1/1，exit0 | precision-probe.log |
| 最终后端无排除全量 | 944/944，178 XML，0F/0E/0跳过，BUILD SUCCESS，exit0 | backend-full3.log；target-20261005-092639/surefire-reports |
| 本机模型协议 | 6/6，exit0；真实 HTTP 500、阻塞/释放、预热后 arm | model-arm-green.log |
| 持续扣 ACK 与释放代理 | RED 2 例 1F/1E；GREEN 2/2，exit0 | proxy-red.log、proxy-green.log |
| 运行器安全前置 | 6/6，exit0；非法目录/JDBC/采样/凭据先拒绝 | runner-restart-green.log |
| 实际 task-loop handler 终态 | RED 23 例 2F/21通过，error-only 与 abort 被假完成；修后 adapter 全目录 34/34，exit0，4 弃用警告 | adapter-round-red.log、adapter-round-green.log |
| Core stream 另一入口 | 5 例 2F→扩大模块 73/73，exit0；不是原生实际入口的代签 | core-red.log、core-green.log |
| 原始 UI 最终失败链 | 1/1，exit0；source2=facts2，turn failed，同 trace7/瀑布4/日志2 | native-failure-run4.log；run 20261005-174814-c4f0a587 |
| 取消/未知列表标签 | RED8例4F/4通过；扩大两文件13/13，exit0 | frontend-status-red.log、frontend-status-green.log |
| 前端无排除全量与构建 | 99文件836/836，exit0；build33.20秒，exit0 | frontend-full.log、frontend-build.log |
| H2 聚合测试读取器 | 3例2F→3/3，exit0；不丢真实0，旧事实过滤不变 | h2-reader-red.log、h2-reader-green.log |
| 原始 UI 零采样链 | 1/1，exit0；source2=facts2，completed，独立库span0、日志0 | native-sample0.log；run 20261005-180301-6742c246 |
| 原始 UI 取消最新列表判据 | 1/1，exit0；source2=facts2，cancelled，同trace7/瀑布4/日志2，原列表已取消而非正常 | native-cancel.log；run 20261005-181612-1e235887 |
| 原始 UI 未ACK真实进程恢复 | 1/1，exit0；旧PID10048退出、新PID28528，同body最终SENT2、facts2/session1/turn1、Trace7/瀑布4/日志2且原span集保留 | native-restart.log及native-restart-playwright.log；run 20261005-182032-70b100f4 |
| 原始 UI 最终失败最新脚本复验 | 1/1，exit0；source2=facts2、failed、同trace7/瀑布4/精确日志2，五张原页面已看 | native-failure-final.log；run 20261005-182537-c62f642d |

前端 828/828 与 build 属前一回放包历史证据，本包最新99文件836/836与build exit0；新增取消列表已取原UI证据，不能再说本包没改生产前端。Core 全仓 pytest **未通过收集**：缺 botocore、psycopg2、jiuwen_memory、elasticsearch，4 errors/6 skipped/37 warnings，exit1（core-full.log）；未排除相关类或改共享环境来宣称全量绿。

## 3. 失败轮次与根因纠正

原生 failure 的 run1=151929-c345af57、run2=154310-58ce9198、run3=171614-e7a6b661 均原 UI 显示实际模型 500，却 source 写 TURN_COMPLETED。它们保留，不以单测绿抹掉。先补 answer.result_type，再补 controller_output/task_failed 的 stream 归一，均不足以修此真实入口。

仅记录类/路径/结果键的测试探针 run=20261005-173802-4bb95ddf：实际 agent 来自新 overlay3，但 AFTER_INVOKE.result 只有 error 键，无 result_type/exception、无 stream 归一调用。Core run_one_round 直接等 TaskLoopEventHandler.wait_completion，失败产 error-only，on_abort 产 aborted。按实际版本合同在本地 Rail 识别恰一 error 键非空文本，aborted/cancelled 为取消，其余失败；正常 answer 或含业务 error 附加字段不改变终态。真实 SDK handler→生命周期→SQLite 两反例先红后绿，原 UI run4 再通过，未改上游 UI 协议。

后端 full1/full2 各 943 例 1F，失败类分别 SessionServiceSystemScopeTest 与 SessionIdentityIsolationReadTest，不能写成同一授权失败。H2 实存 .123456700 变 .123457，位于纳秒查询上界的测试行可被舍入到窗外。仅将身份/ACL fixture 放在过去 60 秒的原窗口内，保独立精度探针、谓词及所有隔离断言；full3 全绿。并未扩大权限或查询窗口。

## 4. 原生结果与剩余门

失败链 sid=`web_1a10b7934a9_624d6e94fd4f`，trace=`6ac7a65fd2a1e15bc38c8c37102dfc63`：实际 UI 错误、本轮 input、TURN_FAILED、平台 error/failed、两条日志同 trace/系统、ACK 首次实际202后源503再duplicate200。Replay 的业务 error 文本未作为输出补写，只有实际已提供字段；错误内容详情/大 payload 另补合同，不以状态绿声称完整错误正文回放。

取消首轮run=20261005-175233-7fd70284，1/1、exit0，sid=web_1a10b7cfffa_48b694c2de53，source2=facts2、cancelled、trace7/瀑布4/同trace日志2。但截图列表仍正常，故只签事件/详情，不签新增列表判据；补StatusBadge后另轮复验。

sample0首轮run=20261005-175625-204e5250，exit1。到可靠事件/事实及投影阶段均过，后续COUNT读取TypeError；测试parseH2List默认只留event_id，丢掉真实聚合结果，不能将[]视为0。新增零计数/两基数反例3例2F→3/3，聚合查询显式关闭event_id过滤、旧事实默认过滤不变。原UI复跑结果待补；真实重启也使用此读取器，不凭空修改生产采样配置。用户原 UI 停止、source→fact→Replay/Trace/日志及重启同 body 去重均是必须判据。

sample0复验run=20261005-180301-6742c246，1/1 exit0，sid=web_1a10b8817da_9b1473eca15c：有效sample_rate=0，整独立库spans=0（不只过滤目标system，以免把UNKNOWN漏发隐藏）、日志0，两可靠事件=两事实，completed及缺model/TTFT。上段“复跑待补”保历史，由此替代；不是把无Trace当业务失败，也不是模型质量/交易证明。

## 5. 产物与复跑

最新失败复验sid=`web_1a10b9b6bed_d1d7d07921cf`，trace=`181e911b702d726ca8e8e69ae9685c3d`，按最新脚本精确核TURN_STARTED/TURN_FAILED日志、应用system/session筛选、同trace。与取消181612、sample0180301、restart182032四个场景，分别提升14/15/11/19件，共59件精选证据到 [本包证据](evidence/jiuwen-native-exception-20261005/)；未提升raw服务日志/配置/凭据。报告加59件扫描60文件零命中、exit0；前面的run4与失败轮留作历史不覆盖。准备/启动/原UI步骤与断言见 [复跑手册](openJiuwen本地复跑手册-1005.md)。

重启首跑run=20261005-180816-1b8c438d综合例exit1：旧PID17080确已退出，新PID16440，原未ACK事件body/producer/sequence守恒、SENT2、事实2/session1/turn1与回放均通过；但Trace只有五个agent/model span，gateway父78422eb83efbe02e未落库，45秒检查失败。不是outbox恢复失败，不把首跑改签PASS。实际停树可丢内存批量遥测；限定复验先保持ACK扣住、等待实际Trace父链闭合，保存集合后再重启，并核原集合保留，无force flush或手补事件。不能据此称任意崩溃遥测无损。

界面复核遗留（R13）：技术Trace根HTTP200可标“已完成”，同时业务turn failed；必须分开解释两种状态，后续加业务提示而非把每个失败尝试都污染根。零采样Trace上下文ID存在不等于span可查询，缺Trace/部分父链的实际页面降级仍需专项验收。失败业务错误正文未提供完整payload合同，不能以状态已验冒签完整错误回放。

Swarm=`dev-stable@78e16175`，Core 源码=`dev-stable@8089b291` 加本轮 stream 补正。实际 wheel SHA256=`12b2ab126796c3ff915feea577b5ea551607ee620bc9a573308031f2c8871e4d`；只隔离到本仓 tmp/test 的 core-overlay3，不升级共享 .venv，不覆盖旧 overlay2 或他作者 uv.lock。

入口为 `scripts/observability/run-b1-task6.ps1 -NativeReconciliation -NativeScenario failure`，后端19091、平台前端18766；native UI18767，Agent19301/Gateway19302/Web19303，模型19310/代理19311/Collector19318与19320、19305。凭据只环境注入。后续场景 cancel/sample0/restart 用同入口，各轮自动独立库/workspace；本轮产物在 tmp/test/jiuwen-task6，各旧轮不删除。完整方法同 `openJiuwen本地复跑手册-1005.md`，精选证据待矩阵结果与扫描后提升。

## 6. 交付边界

最终卫生检查：11个本轮监听端口全部释放；实际178份TEST XML汇总944例、0F/0E/0skip；table_pipe_audit真缺陷0、OJ94/T0135/SP8/LC140账本自洽检查exit0（自洽不是全案PASS）；报告+手册+59件证据共61文件秘密扫描0命中、exit0；git diff --check exit0，仅现有LF/CRLF提示；分支仍dev-jiuwen。重复检查入口与输出为当轮 `tmp/test/jiuwen-native-exception-20261005/final-checks.ps1` / `final-checks.log`。未清理旧库、未提交推送。

原生重启复验sid=`web_1a10b96bb1a_bd471caf7098`，trace=`37dcb61e604cd3d90a4750d6d95b9a6a`：旧启动10:22:20.4750382Z，新启动10:23:42.9476667Z，同workspace/outbox。开始行在重启前PENDING/IN_FLIGHT，开始ACK代理此前每次真实转发、持续对源503；重启后同event收到duplicate200、source200。所有原span ID重启前后相同；原UI旧回答NATIVE_UI_OK重新可读，回放及两精确日志实际可查。五张原页面已查看，动态路径保持无图定义、不猜。

本包作者限定自查：取消吸收保护位于turn投影而非删冲突事实；未知列表不回退completed；Rail仅按结构化最终结果/明确版本化error-only合同判终态，内层模型尝试不代判；runner只接受sid请求，核自己创建的进程身份再停树，不接受PID/命令、不改共享队列；Core已装环境/他作者uv.lock未改。未做fresh-context整包独立评审，R19不因此关闭。

主要改动（不是把全部dirty diff归给本包）：本地 `SessionMaterializer.java` 的取消冲突保护、`SessionTable.jsx` 的取消/未知标签、`bank_obs/rail.py` 的最终结果判定，以及对应真实SDK/Jpa/组件反例；模型/ACK夹具、原UI异常spec和自有重启runner、H2聚合读器。上游Core修改 `openjiuwen/harness/deep_agent.py`、`tests/unit_tests/harness/test_deep_agent.py`、`docs/en/2.Development Guide/API Docs/openjiuwen.harness/rails/rails.md` 和 `docs/zh/2.开发指南/API文档/openjiuwen.harness/rails/rails.md`，只覆盖stream入口补正；Swarm应用前端无需生产修改。他作者uv.lock及测试产生的未跟踪缓存均保留，不纳入提交。

本机依赖失败不等于真实 Finance receipt；本机 Collector 不代签客户 G-OTEL-1；未知真实用户归属继续 unknown，不猜 user/producer。Java、Studio 后端轨A、目录指标双跑、工具/多Agent/有状态 Rail、历史 false0 重建、正式逐案账本及整包独立审核仍各自开放。未提交/推送。
