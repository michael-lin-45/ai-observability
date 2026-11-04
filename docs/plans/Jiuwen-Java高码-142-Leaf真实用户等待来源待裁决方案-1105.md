# 142 Leaf真实用户等待的来源缺口与待裁决方案

## 已确认的问题与边界

142新schema4的受限部署已通过63项直接工具测试，完整新freeze及verify-only通过，实际进程为Root-only受限恢复、transfer-only资金、Source-v2。Java仍为141合格字节；这不是默认M2、旧M38许可或旧候选加载漂移。

首个原手机输入“我想转账”，新sid `s56bfbf570ea2`。HTTP200仅返回CHUNK与单INTERRUPTED，问题为Remote callback pending；没有发送收款金额或后续确认／取消。独立只读Core解码证实：Root为实际ToolInterruptionState/a2a_delegate，Leaf为实际ToolInterruptionState/ask_user，私有context的_interrupt_kind也分别为a2a_delegate与ask_user。Leaf实际SDK Task `e3c309fc-b799-432f-b455-c10d92f413a5` 已等待收款人；公有Task或提示文案没有被用作Source授权。

Root持久原件仍绑定原producer/session/turn/batch/member/dispatch/Leaf Task，其技术等待观察态精确为TASK_STATE_SUBMITTED（开工 commentary 的WORKING只是处理中概述，以此原件纠正）。Source turn `85704ffe-6d40-46c0-aab3-cce7e61a805e`、batch `6cc47b55-79ea-4235-a6ab-b168dd1ca5b6`，原绝对created/diagnostic时刻不变、Root TTL=-1、诊断为WAIT_BUDGET_EXCEEDED/RETAIN_ORIGINAL_ROOT；未生成settlement/receipt及匹配Outbox。没有资金许可，原body观察0；不签body/cancel的资金准出。

代码链已核：A2ARemoteAgentClient在有callback时设returnImmediately(true)，接到SUBMITTED后完成初始future并保存私有技术等待；当前ConfirmedPushSource只接COMPLETED/FAILED，PushProtocolCodec亦拒绝其它状态。Leaf随后真实ask_user不在当前终态投递合同中，Root没有经持久协议学习这次用户等待的路径。不能通过删除Source pin、把超时改为等待事件、允许任意INPUT_REQUIRED、重复用户输入、读取提示文字或给旧fact补字段修补。

当前窗口已请求自有资源退出，原Root/Core/AOF/H2及证据保留；停止进程不表示业务取消、完成或回滚。正式94、AGT-020和141已闭无资金完成路径不变。142用户等待/资金准出FAIL-OPEN或NOT_RUN，不反签为PASS。

## 需要裁决的新合同（不是重新裁决140来源方案A）

两方案均继续140-A的延迟唯一最终结算，区别是如何让Root获得Leaf真实用户等待的私有来源。仅SID相等或SDK INPUT_REQUIRED不充分；当前只读解码不能冒充已具备Core等待与SDK Task/dispatch的完整持久关联，所选方案必须补齐并验证这条关联。

| 方案 | 施工范围与代价 | 必须完成的准出 |
|---|---|---|
| A：版本化持久用户等待通知（推荐） | 在现有R/S受控投递链旁增加独立显式通知种类；Leaf只在生产Core返回真实typed用户中断并关联实际SDK Task/执行身份时生成持久原件。沿固定peer/密钥/ACK/Root fence投递；现有v1终态包保持只接原终态，不把用户等待伪装成终态。可覆盖普通及hosted，协议改动较大 | 原Root实际接纳持久私有凭证后，原用户输入唯一WAITING_USER结算，保留原业务等待/恢复引用，后续新用户输入各有独立结算；重启/丢回执/重复/乱序/跨身份/伪公有字段都可判红，原终态和完整资金双腿回归 |
| B：仅银行同域私有Core只读协调 | 沿当前共享Runtime Redis与银行只读reader，为Root增加受控、分页、有预算的Leaf typed等待读取能力及持久Core→SDK/dispatch关联；原协议不增加非终态通知。明确限制为本银行同域部署，不能签跨域或通用SDK闭包 | 与A相同的身份、唯一结算、保留原等待及故障负控；另须拒不同域/不支持reader/opaque装配、验证读取不刷新TTL或改Core，并明确未覆盖通用部署 |

推荐A的理由：用户等待属于远端执行生命周期；在Leaf产生私有typed来源并经已有受控投递链送达，可避免将通用Root Source依赖于银行Core内部存储格式。其范围比142部署接线大，涉及新增版本化R/S合同，因此按用户“新大选型才对齐”规则先裁决，不直接改R/S生产或放宽终态协议。

## 两条硬约束与负控

1. 权限和判断只来自生产私有typed状态、实际SDK/执行身份及其持久关联；通知JSON中的等待字段、公有metadata、日志、相同提示文案、任意INPUT_REQUIRED/AUTH_REQUIRED都不能自行构造权限。错误system/peer/realm/epoch/parent/context/task/batch/member/dispatch/Source turn、旧Core版本、重复或伪造owner、非用户typed中断必须拒绝；存在的既有测试首跑绿合法，不造RED。
2. 等待没有业务期限；超时、断流、来源不确定只进原持久诊断，绝不生成取消/完成/资金回滚。原created_at/diagnostic_at、Root pin、Source身份和业务恢复引用不变；超时后重启必须仍可定位和继续协调，不能删除pending了事。资金许可必须仍由原确认轨创建，通知/reader不写许可、不执行body。

## 施工与测试顺序

裁决后先细化新增私有类型、持久身份与通知或读取接口，以及Source/Root CAS的交互；更新79/00及用例，再执行目标正负控。必要R/S同源fresh、实际银行query/stream/取消与新闭包矩阵按真实改动确定；新完整候选使用全新身份与库，先验证本次SUBMITTED→typed ask_user过渡，再两输入PREPARED、确认故障恢复及取消冷启。原142失败、现有141资格及旧manifest不改；不把任何失败Full或定向绿拼签。

不得复用本次未终结sid盲发确认；保留其原件供只读核对。重新施工测试优先用新的隔离数据和身份，不迁移旧事实、不重置旧认证、不接管外包UI/gateway/P09功能、不新Agent/worktree、不push。
