# Phase 1 购买故障补投与 Spring Skill 耗时复验

## 生产修复

- 双栈在实际业务接受开始、实际模拟订单受理时，将事实分别写入本地 outbox。发送器在收到并持久化开始回执后发送完成。接收按签名的原始时间匹配点击和 24 小时归因窗口。凭据仅在签发、验签服务进程使用。
- Spring AI 确认 Skill 在真实开始与正常结束之间记录 `ai.skill.execution.duration`。计时标记绑定同一发送组件生命周期，重启前的单调时钟值不计。使用现行 `AGT-017` 目录的毫秒口径。

## 测试与证据补强

### 双栈购买故障补投 R12

R12 装载 `02780fa`，两栈各在接收端返回 503 时走完整手机购买。恢复前见四个待投递事实，`BUS-012` 在两个系统均为 `NO_DATA`。接收恢复后，故障探针分别丢弃一次平台已持久化的完成回执。双栈重试均返回 `replay=true`，H2 冷读每栈仅四条绑定事实。发生时间逐条等于发送端原时间，重新查询原窗口均为 `1/1`。

首次恢复查询发生在故障期间查询后的约 3.4 秒，命中投影适配器 5 秒快照。使用同一冻结平台和原 H2 校验副本重查同窗口，退出 0，原库校验和未变化。两个银行组件均通过同目录重新打开并依序投递的测试。实栈演练覆盖接收故障、丢回执与重放，组件重开与整银行进程故障分别记证。

平台定向 92 项通过，Jiuwen 20 项通过，Spring AI 28 项通过及 2 项既定跳过。[构建命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/builds/obs-parity-phase1-1130-r12/commands.json) · [隔离装载](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r12-purchase-outage/processes.json) · [故障与恢复命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r12-purchase-outage/commands.json) · [重放、冷读与治理查询结果](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r12-purchase-outage/verified-recovery.json)

### Spring AI Skill 耗时 R13a

候选实际装载 `116a502`。手机完成模拟购买，确认 Skill 产生两条毫秒 DELTA。H2 冷读分别为 `14379.92 ms`、`10768.71 ms`，治理查询 `AGT-017` 为 `FRESH`。Prometheus 导出标签为 `system_key=mbank-demo`、`service_name=mobile-ai-bank-agent`、`skill_name=fund_purchase_confirmation`。精确样本以原始累积导出及 H2 增量对账。首次 R13 构建因测试的 registry 关闭写法编译失败，修正后 R13a Spring 29 项通过、2 项既定跳过。隔离装载、手机、查询、冷读和收栈均退出 0。[治理查询](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r13a-spring-skill-duration/governed-spring.json) · [H2 原件](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/live-r13a-spring-skill-duration/skill-source-cold.log)

### D89 与 C11

- D89 当前源码定向 30/30 通过，覆盖出生队列、终态配对、来源覆盖及系统隔离。整 Root 原生同 epoch 的出生、终态与覆盖水位仍待验证。[D89 定向命令](E:/worktree/1101/agent-main/obs-parity-phase1-1130/delivery/d89-current-platform-regression/commands.json)
- C11/SCT-14 的冻结运行链仍缺。1119 Workflow Bank 实际候选没有装载 C11 调用者验证和持久归属接线。1101 可查到验证器、归属与访问组件，执行侧历史工单记载接线停放。需要获准的网关和银行候选，以及本人、他人和失效凭据的受控配置引用。

## 正式案净变化

购买发送端故障补投子门通过。Phase 1 及 OBS-TRUSTED-EVENT-01 维持 PARTIAL。C11 与 D89 原生门继续开放，可信登录主体、快捷问题、主动停止双证与实际办结沿各自合同。
