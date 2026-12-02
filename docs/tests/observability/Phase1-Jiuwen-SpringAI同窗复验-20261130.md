# Jiuwen Java 与 Spring AI Phase 1 同窗复验

2026-11-30（JST），Phase 1 截至本轮为 **PARTIAL**。R6 以源码 `4e71da7572d71733d23395fd841b64fcd379a96c` 冻结制品，两个隔离手机入口使用同一 UI 检出 `f373e8e`、演示数据副本、Qwen 聊天和当前共享向量知识配置。主场景 18:41:56–18:45:13，指标统一按 18:40–18:50、5 分钟步长查询。工作区基线和三个工作包的原件见交付索引。

## 生产修复

- Spring AI 在真实回合终态发射 `ai.request.outcome.total`，覆盖成功、取消、错误等归类并保留生产者身份。R6 原始采集与平台的 `REL-003/006` 对应。Spring AI 确认前的模拟转账执行已被拦截。
- 两栈服务端为推荐产品签发短期业务事件绑定。平台按 system/producer 验签，匹配同身份已持久化的曝光后接收点击，同事件重复投递返回幂等回执。匿名 `202` 留在隔离入口，原有点赞/点踩继续走既有通道。
- AI 洞察简化首屏和顶栏，区分无来源、陈旧和低样本，修正 `BUS-002` 及 token 指标取值表达。规则使用已有目录和来源。`BUS-015` 保持 `WAITING_SOURCE`。

## 测试和证据补强

### R6 手机场景和同轮查询

| 场景 | Jiuwen Java | Spring AI |
| --- | --- | --- |
| 余额 | 85,300.50 元 | 85,300.50 元 |
| 理财推荐 | 真实推荐及签名卡曝光 | 真实推荐及签名卡曝光 |
| 推荐后模拟购买 | HTF-WJ、10,000 元、账户尾号 1234，返回模拟订单 | 触发确认后回到预览，未得到订单终态。另一次完整输入复验读回 `cancelled` 与截图，驱动退出 1 |
| 产品解读 | 519066，真实向量 HIT，来源 `product:519066`，有检索与重排 span | 同产品和知识来源，真实向量 HIT，有检索与重排 span |
| 确认后模拟转账 | 500 元，确认前 0 次执行、确认后 1 次 | 500 元，确认前 0 次执行、确认后 1 次 |

两栈分别有 9 个可用同轮标识，18/18 Session 和 18/18 Trace 对应。在实际查询条件下，Jiuwen 有 10 条精确日志和 13 条完整 `businessRuns`。Spring AI 按 traceId 可查询 285 条日志，附加 system/session/turn/trace 精确过滤后为零。Spring AI 有实际节点 span，未取到完整业务执行图结构。[同轮读回](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/scenario-summary.json) · [Spring 购买晚到状态](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6-purchase-explicit/late-session-readback.json)

### R6 指标、事件和权限

- ACTIVE 目录 `2026-10-31.2` 的 54 项 `AVAILABLE` 中，Jiuwen 32 项 `FRESH`、Spring AI 25 项，共同 23 项、仅 Jiuwen 9 项、仅 Spring AI 2 项、两栈均未出数 20 项。540 行场景证据中 2 项 `PASS`、2 项 `PARTIAL`、14 项 `NOT_TRIGGERED`、30 项 `WAITING_SOURCE`、492 项 `NOT_CAPTURED`。矩阵列保留窗口状态和场景证据口径。双栈真 RAG 调用了检索和重排。该窗 `RUN-006/007` 在 Spring AI 有值、Jiuwen 未采到相应指标样本。`AGT-016~020`、`QLT-024` 仍缺已确认的 Spring AI 等价来源，`REL-015` 未出数。原始终态计数器可核生产者，所查样本没有通用的 `agent_id` 切片证明。[540 行矩阵](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/metrics/assessed-scenario-matrix.csv) · [指标窗口原件](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/metrics)
- R6 两栈从实际购买卡产生可信曝光及点击，两组均 HTTP 200，重复发送返回 `replay:true`。主场景的 7 个浏览器事件 ID 都在停栈后用 H2 冷读精确命中。平台定向测试 58 通过，覆盖伪造、跨系统、重复投递和持久化配对。该证据覆盖 `BUS-017` 的本轮已采来源。[浏览器回执](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/trusted-event-browser-receipts.json) · [H2 冷读摘要](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/trusted-event-cold-summary.json)
- R6 装载态 P1 为 20/20。查看者可打开 AI 洞察并下钻 `AGT-002`。浏览器请求为 GET 及只读批量查询 POST，写接口调用 0。覆盖撤权、越权范围、跨系统对象和展示配置写权限。[权限回归](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/rbac.json) · [下钻请求](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/rbac-viewer-network.json) · [下钻实页](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/viewer-drill.png)

### 命令、制品和装载

R6 的构建命令、工作目录和实际退出码已保存。候选预检和启动 0，五场景驱动累计 9 次退出 0、Spring AI 购买退出 1，整轮退出 1。同轮读回、指标查询和 P1 驱动分别退出 0。启动记录包含八个进程的实际路径和装载信息。结束时已停止自有实例，原 H2、SQLite 和制品摘要核对一致。

[R6 构建命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/builds/obs-parity-phase1-1130-r6/commands.json) · [R6 冻结清单](evidence/obs-parity-phase1-1130-r6/obs-parity-phase1-1130-r6-artifact-freeze.json) · [运行命令和退出码](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/steps.json) · [装载信息](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/processes.json) · [隔离关闭复核](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r6/closeout.json)

### R7 签发边界复验

R6 的 Jiuwen 产品解读卡携带推荐绑定。R7 源码 `d0386daa6302c61a1b180daf778fd6ce351e0530` 将签发限定在 `WEALTH_FILTER` 和 `WEALTH_RECOMMEND`，并移除非适用产品行上游附带的绑定。Spring AI 定向测试 20 通过、2 跳过（隔离 RAG fixture 未配置），Jiuwen 16 通过。候选预检、启动、两栈各自的推荐和解读、同轮读回均退出 0。两栈推荐共 3 条签名行、3 条 HTTP 200 曝光，H2 冷读 3/3。Jiuwen 解读产品行无签名，Spring 解读返回正文，两栈解读均无可信曝光。R7 首次 P1 为 19/20，viewer 无可点下钻目标。稍后同制品复验为 20/20，实际下钻且写请求为 0。R7 未执行五场景整案和 54 项联合指标重测。

[R7 定向原件](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r7-card-boundary/card-boundary.json) · [R7 冷读](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r7-card-boundary/trusted-event-cold-summary.json) · [P1 首轮](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r7-card-boundary/rbac.json) · [P1 复验](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r7-card-boundary/p1-recheck/rbac.json) · [R7 冻结清单](evidence/obs-parity-phase1-1130-r7/obs-parity-phase1-1130-r7-artifact-freeze.json) · [R7 装载](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r7-card-boundary/processes.json)

## 正式案净变化

Phase 1 有 9/10 个场景×框架业务终态已观察到。Spring AI 购买恢复、同轮日志标签和执行图结构仍待关闭。R5 的模拟订单受理后，同一流以 `UPSTREAM_ERROR` 结束，记录含 `MissingCheckpointException`。R6 主场景和追加确认都未取得成功终态，两轮证据各自保留。

`P09-C11` 会话所有权、`P09-A13` 四步关联及 `D89` 整 Root 分母仍待业务事实覆盖。AI 洞察的绝对时间窗下钻及测试系统归类仍待处理。历史 `OBS-AUTH-01` 23/23 `PASS` 沿既有专项结论保留，正式案净新增通过 0。

[三个工作包及回退入口](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/HANDOFF.md)
