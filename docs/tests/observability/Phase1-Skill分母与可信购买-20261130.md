# Phase 1 Skill 分母与可信购买复验

2026-11-30（JST），隔离候选 R11a 装载源码 `fd1404d`，手机 `f373e8e`。三个 Java 制品路径与 SHA、8 个进程、账务和平台输入副本随启动留档。正向窗 21:45–21:55，缺文件窗 21:50–21:55，各自使用独立数据库与采集进程。平台 91 项通过、Spring AI 27 项通过及 2 项跳过、Jiuwen 19 项通过，Prometheus 规则测试通过。[打包命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/builds/obs-parity-phase1-1130-r11a/commands.json) · [正向实际装载](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/processes.json) · [缺文件实际装载](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-missing-skill/processes.json)

## 生产修复

- `AGT-018` 用业务实际进入确认 Skill 时的 `ai.skill.execution.started.total` 作分母，成功终态作分子。两套 OTLP 映射和 SQL 查询已接入真实开始，Prometheus 规则用同一口径。
- `AGT-019` 优先用真实注册加载尝试。Spring AI 记录中英文实际读取结果，中英文加载各计一次。兼容载体仍使用失败数除以失败数与执行数之和。两个私有 H2 操作数只提供治理查询。两份隔离 ACTIVE 字典均从 `2026-10-31.2` 发布为 `2026-10-31.3`，认证回读只变化 `AGT-018/019` 两项，其余 95 项一致。[字典发布原件](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/dictionary-summary.json)
- 可信购买按同系统、生产者、会话和产品查找唯一的近期可信点击，沿用其 flow/card/search/exposure。银行实际接受办理才写 started，实际结构化模拟订单受理才写 completed。平台验签、限制签发方归属、校验 24 小时窗口并去重。浏览器现有卡能力在新入口获得 HTTP 400，四次均拒收。原匿名上报继续隔离，本轮见 202 和 429。

## 测试与证据

| 核查项 | Jiuwen Java | Spring AI |
| --- | --- | --- |
| 正向 `AGT-018` | 成功 1、实际开始 1，`100%` | 成功 2、实际开始 2，`100%` |
| `AGT-019` 有效目录 | 兼容口径 `0/1`，本购买 Skill 为内置执行逻辑 | 真实加载 `0/2`，`0%` |
| `AGT-019` 空目录 | 该窗 `NO_DATA` | 真实加载失败 `2/2`，`100%`，H2 标签 `result=error` |
| `BUS-012` | 1 笔受理 / 2 笔可信启动，`50%` | 1 笔受理 / 2 笔可信启动，`50%` |
| `BUS-018` | 2 笔可信启动 | 2 笔可信启动 |

双栈手机共 4 条购买路径，均达到预设终点。每栈一笔完成、一笔停在办理中。四条流的 14 条事实与手机及 Session 精确对账，Jiuwen 关联 canonical turn，Spring AI 关联所属 turn 的 attempt。观察员权限回归 20/20，实际下钻 `AGT-002`，浏览器写请求 0。平台组件覆盖无点击、伪造、跨系统、跨会话、跨产品、重复开始与完成。[手机回执与执行命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/commands.json) · [14 条可信事实](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/trusted-flow-cold.log) · [办理回合关联](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/trusted-flow-turn-correlation.json) · [技能计数原件](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/skill-source-cold.log) · [缺文件治理查询](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-missing-skill/governed-spring.json) · [权限回归](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/rbac.json)

末次业务动作后约 125 秒，首次正向读取脚本因模块文件名导入失败，保留退出码 1。随后对同一候选的原 H2 做只读冷核，再由同一平台 JAR 装载校验后的数据库副本，重查原窗口的认证 API，退出 0。结果不混入缺文件窗。缺文件窗的在线查询、停止和冷读均退出 0。两套候选及回读实例已关闭。[正向认证重查](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/query-readback-status.json) · [重查原件](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-purchase-skill/verified-summary.json) · [缺文件命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r11a-missing-skill/commands.json)

## 正式案状态

本次签收 `BUS-012` 模拟购买和 `P09-A13` 的购买四步子门。Phase 1 及 `OBS-TRUSTED-EVENT-01` 仍为 `PARTIAL`。可信登录用户 ID、`P09-C11` 正式会话归属、`D89` 整 Root 队列分母和 `BUS-020` 实际办结各沿原合同。当前购买上报是有界同步重试与平台持久去重，缺发端持久 outbox 的故障补投实证。Spring AI 确认 Skill 时长 `AGT-017` 本窗 `NO_DATA`。
