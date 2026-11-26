# Trace详情状态一致性修复（2026-11-27）

任务 `OBS-4SIG / TRACE-FAILED-STATUS-01`，平台A2负责。当前结论：**私有源码、定向测试与打包通过；运行装载、认证HTTP和修后实页均NOT_RUN**。本项不修改既有账户/产品业务原件，不新增银行、模型或ingest输入，不扩大正式OBS-4SIG签收。

## 生产修复

原E65失败轮次：session `s29380df12a6d`，trace `8ed643d07f2ba0028d5abf72cf0b6d0c`。使用A4已保存的 `E:/worktree/1101/agent4/product-capture-1127-01/platform-readback.json`，SHA `5C3EC867672D4D5C5767B5662A6F2AA53E5A3D181E9779BF0073988783D0DDD9`，以及原 `platform-failed-trace.png`。原HTTP响应保留在私有目录，只归档过滤后的状态字段与原件SHA，不复制模型内容。

| 层 | 原字段或行为 | 定位结论 |
| --- | --- | --- |
| 实际根Span | 无父 `workflow.input`，ID `a5a5bd4ab3d0adde`，statusCode=ERROR，61742ms。 | 本案技术失败的决定性来源；不是仅从选中子图推导整Trace失败。 |
| 排序首项 | collectedSpans首项为L0-DomainRouter，ID `0df217bf7531da57`，statusCode=UNSET。 | 先返回的Span不等于Trace根。 |
| 图与L2 | L2-WEALTH_INTERPRET及graph.run均ERROR；图Span `aa266cd9db3715b5` 为60082ms，原页显示失败/60.08s。 | 与根ERROR一致。模型Span自身为UNSET，不能补写成模型ERROR。 |
| RAG子调用 | POST /internal/bank/product-knowledge 的http.response.status_code=200。 | 只证明该子调用的协议结果，不能覆盖外层workflow.input失败。读取Trace的HTTP成功也不等于被读Trace成功。 |
| 原平台详情 | statusCode=OK、status=🟢正常；businessStatus=UNKNOWN、source=WAITING_SOURCE。 | 技术状态取错；业务状态缺源仍独立保留，不用此次修复猜补。 |
| 原平台源码 | assembleTraceDetail使用chainSpans首项的状态，UNSET归一为OK；列表已使用resolveTraceStatus。 | 详情与列表的状态政策分叉。 |
| 原页面 | TraceDetailDrawer.jsx:596直接显示trace.statusCode；截图为“技术状态OK”。 | UI忠实显示了错误DTO，此次不改前端。 |

最小私有差分只改 `TraceQueryService.assembleTraceDetail`：详情同列表复用现有 `resolveTraceStatus(spans)`。保留既有根Span、HTTP和已恢复客户端重试判据，不新增“图业务失败就把技术状态置ERROR”的规则，不修改原Span，也不改变列表过滤、SDK或银行端。

本次源基线为已冻结D813路由候选，生产源SHA `C46B5AC4C671BA74C22A335EA402871F27FF684485B14A7D8F0D343964EC0724`。不是现役0DB源的独立直贴补丁；完整接线顺序为先收已冻结12路径路由/产品UI源，再叠加本次基于D813的3路径增量。原D813和12路径交付保持原字节，现役canonical未apply。

## 测试与证据补强

新增7项：实际根非排序首项且ERROR、根ERROR优先于子调用恢复、恢复重试仍OK、业务失败属性不冒充技术错误、图业务outcome不冒充技术错误、根HTTP503优先、未恢复技术错误保留原列表政策。另复用既有43项列表投影/筛选与瀑布回归，**最终50/50通过**，package实际退出0。

实际原件的过滤夹具通过真实生产方法投影，原头部OK变为ERROR，原L0仍UNSET、实际根仍ERROR。该夹具只复用状态、父子关系和必要HTTP属性；实体测试时间是确定性的测试构造，不冒充原始Span纳秒时间或新入站证据。投影结果见精选清单中的 `status-projection.json`。

首测试运行50项中5个ERROR：合成状态用例缺少业务router，列表依既有政策不生成条目，测试误对null取值。修正测试夹具补充router后复验通过；生产列表政策未改。首失败日志/退出1和最终日志/退出0同时保留。首只读检查脚本对原businessRuns=null按数组遍历失败，已修检查器；不影响原HTTP或生产代码。

实际命令与退出记录见原件清单的 `run-tests-01.ps1.txt`、`run-tests-02.ps1.txt` 和各次exit JSON。使用独立输出 `tmp/test/agent2-trace-failed-status-1127/build-01`；依赖先真实复制到本项私有m2目录，再离线构建，没有向默认M2安装/写入本轮制品。

冻结[交付清单](../../../tmp/test/agent2-trace-failed-status-1127/delivery-01/manifest.json)：新JAR SHA `5BCF3831D5AFA1916C2B2EDCD23D58C600AD92522514AF3B2FAC6E2DE12777F6`，相对D813只差TraceQueryService及其$1两个class，两者逐字节等于已测输出；依赖和资源没有额外差异。增量patch SHA `BD3CF30EF127C620BD45F85F93D6C98B47C19D12256FE798D4DAEA1DC80AFD95`，3路径为1生产源、1测试类、1过滤夹具，对原私有D813源静态apply-check退出0，未apply。没有重新启动任何JAR。

[精选原件清单](../../tests/observability/evidence/trace-failed-status-1127/manifest.json)按源文件原字节归档；完整HTTP和原截图仅保留受控路径/SHA引用。

另按A1要求准备[完整接收清单](../../../tmp/test/agent2-trace-failed-status-1127/full-intake-01/manifest.json)：以当前canonical的0DB对应源码为起点，原12路径与本3路径按同一TraceQueryService去重，合为**14路径、3份生产源**，逐份保存before原字节/规范化SHA及after SHA。完整patch SHA `AF79BFFF5E06770B239CB03130CD857869086FA2CA481620EF581D401AB36066`，对当前canonical静态apply-check退出0，未apply。它直接面向canonical；未来接收此完整patch时不能再重复应用旧12路径或D813增量。最终制品仍为后端5BCF和前端 `3386392EE05526B19DD2EE62D048A93788544D3DFFAB222B17ED0EFB44730CF9`，文件汇编没有重跑50/159测试，也不增加其已证范围。

## 正式案净变化

| 门 | 状态 | 范围 |
| --- | --- | --- |
| 原件→状态代码定位 | PASS | 同一8ed Trace已有无父根ERROR，详情首Span取值错误可解释原OK。 |
| 私有源码定向回归 | PASS | 50/50；不扩写为运行验收。 |
| 私有实际包及差分核对 | PASS | package0，D813上的两个class差分；未启动包。 |
| 新包认证HTTP/页面 | NOT_RUN | 不新开服务或浏览器，不用现役替代被拒的私有浏览器动作。 |
| 现役装载与修后实页 | NOT_RUN | 尚未排装载；原失败页不回填、不替换。 |
| OBS-4SIG正式父案 | PARTIAL | 本次不改变完整观测准出状态。 |

本项没有遇到新的审批拒绝；此前路由单元“启动新私有Vite19665绑定API19590并做完整App浏览器联验”被自动审批返回blocked by policy，未提供具体原因/审批ID。A1已持有原件并协调该具体动作的用户重试授权，本项未重试。后续由A1接收本差额并统一安排实际运行验证，不预先承诺共享装载。
