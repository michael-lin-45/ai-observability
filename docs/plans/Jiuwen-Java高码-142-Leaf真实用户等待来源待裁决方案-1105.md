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

## 2026-11-05 接续细化：两案共同的身份与负控（设计草案，未选型）

接续实际W HEAD为a19b59345f39cf9f5985f3767efa83f8aed5dce2；R/S仍为前述源锁且clean。用户本次“继续未完成的任务”用于推进可独立准备工作；未把它记录成A或B的明确选择。当前只更新共同设计和候选用例，不改R/S/Core生产、不启动服务或新候选、不读取旧pending发起恢复，不重跑已闭141/142子门。档4设计准备所需七要素沿142执行记录：责任层为来源协议设计，判据为下述持久身份与负控完整性，原生门本轮不适用，停止在两案可审查接口与测试矩阵。

### 共同缺口及实际代码落点

本次定点核查没有重新审全仓。R路径均相对r37-sp-runtime-1030：

- `service/agent-service-adapters/agent-service-adapters-agentcore/.../JiuwenCoreAgentHandler.java:385–392`：流式分支先归一化为Map并发出普通QueryChunk。`447–464`：queryViaStreaming亦将归一化Map打包成普通QueryResponse。`621–640`只组织交互Map，不产生私有用户等待权限。
- `service/agent-service-app/.../controller/a2a/A2AAgentExecutor.java:553–563`及`613–618`：两条入口按普通中断Map生成SDK INPUT_REQUIRED。它们是现有呈现合同；新来源不能把这两个Map检查直接提升为私有证据，也不应借本轮删除旧客户端的呈现能力。
- `service/agent-service-spec/.../dto/QueryResponse.java:19–41`的现行公开数据只有result/conversation_id；CoreProgressQueryChunk只证明可信过程帧，不能复用为用户等待凭证。不能凭“是某个Java子类”就跳过实际Core状态、执行身份和持久核验。
- `service/agent-service-app/.../controller/a2a/push/ConfirmedPushSource.java`及原终态codec继续只接原COMPLETED/FAILED来源。本次没有把INPUT_REQUIRED加入该白名单。`orchestrator/TechnicalCallbackWait.java`仍只从私有Root恢复，不能由新公有请求构造。

这些定位证明了应补证的位置，不证明新的用户等待合同已实现。原路径检索中两处目录猜测不存在，随后通过rg --files核定实际路径；未把缺文件报错当产品负控。

### 共同的身份分层（字段为语义清单，候选类型名未冻结）

| 层 | 必须保存和核验的身份 | 来源及禁止替代 |
|---|---|---|
| Leaf实际执行 | 固定服务域、agent、部署epoch、SDK task/context、实际execution/owner、执行代次、受信工具注册版本 | 只从生产SDK准入与Core执行作用域建立；请求metadata里的runtime.parentTaskId、任意UUID或同SID不能自行授予身份 |
| Leaf私有等待 | 实际typed Core用户中断、原toolCall、等待代次、对应执行绑定版本及Core持久版本/摘要 | typed状态须来自真实Core执行及受信工具注册；_interrupt_kind字符串、公开Map、Task状态或摘要本身均不充分。ask_user与远程委托、故障HOLD、取消请求分开；确认门还须维持原资金保护 |
| Root期待 | Root域/epoch、parent、batch、member、dispatch、原Leaf task/context、期待版本/owner fence | 取Root私有期待和实际初始SDK响应，不能从新通知携带的Root字段反建期待。Leaf无需伪造它尚不知道的Root Source信息 |
| Root来源 | 原producer/session/turn、created_at/diagnostic_at、待结算Source版本、已冻结事件与receipt | 由Root私有来源记录关联到前述期待；公有输入的turnId不能覆盖。旧事实不补写，后续真实用户输入使用自身新turn |

Core持久版本或摘要只用于核同一原件，不能证明业务权限；认证通知也只证明传输来源，不能代替完整私有身份链。不得以Redis中“存在同SID的ask_user”认定它属于当前SDK Task或当前dispatch。实际执行身份与等待代次需要单独持久关联，不能由时间接近推断。

### 共同的候选接口与状态规则

接口以下列职责为准；最终Java类型、序列化闭形、存储键和版本要在用户选择后按实际POM/装配冻结，本节不声明接口已存在：

1. **生产私有等待采集器**：接收实际Core执行作用域与真实typed中断，产出服务内见证；普通Map或公开query/stream结果不能调用“升级权限”分支。必须分别覆盖streamQuery、同步query及实际ordinary/hosted入口，不能只修一个响应类。
2. **持久执行关联存储**：将见证关联到实际SDK task/context与执行owner/代次。Core已保存但见证未保存、见证已保存但SDK输入提交失败，两类中间态都不能对Root宣称用户等待；恢复只重新核原件，不重跑业务body来补证明。
3. **Root等待接纳器**：只接受经过方案A认证/持久送达或方案B受控私有读取后得到的内部证据，复核当前期待、owner fence与Source身份再CAS。初始SUBMITTED响应尚未建立完整Leaf Task关联时不能提前接纳；可以保存待核原件，但不能先写WAITING_USER。
4. **唯一来源结算适配**：真实用户等待成立后，原输入仅一次WAITING_USER结算，沿既有freeze/receipt/Outbox幂等链；保存原业务等待及恢复引用。Source结算完成后可以释放这一输入的Source pin，但这不等于删除仍待用户决定的业务pending，也不等于资金取消。未取得匹配receipt前必须继续保留Source pin。
5. **诊断与重启协调**：来源缺失、owner冲突、超时、断流、提交结果不确定都保持原Source和绝对诊断期限，不变为取消/完成/回滚。没有业务等待上限；分页、轮询或投递预算只限制单次工作资源，不能成为业务终态条件。

通知/读取与真实新用户输入竞争时，以当前持久期待和执行代次裁决。旧等待证据不能覆盖较新终态或替较新用户输入生成来源；已结算的旧WAITING_USER事件保持原字节。若出现无法核定的冲突，留诊断并保留恢复引用，不选“较近的一条”或自动消费许可。

初始SDK响应若已经是INPUT_REQUIRED，也必须过同一私有来源门；不能保留“快速响应就直接写WAITING_USER、只有晚到通知才核私有来源”的快捷路径。公开响应可以按旧合同呈现，但显式新来源模式只有在完整私有等待证据成立后才能结算。相同规则适用于同步query和stream，不以是否碰到SUBMITTED来决定证据强弱。

### 不变的范围与待冻结事项

共同测试矩阵在 `docs/tests/observability/Jiuwen-Java高码-142-用户等待来源共同身份与负控候选用例-1105.md`。所有候选项当前NOT_RUN，不计入正式94，也不把142的63工具项或11解码器用例改称新来源通过。

可独立准备：本节、两入口落点、共同身份清单、失败判据与测试映射。必须等待选型：R/S新类型/接口、协议或reader范围、生产存储/装配实现及其测试。只能整理证据：旧142失败、已停AOF/Core/Root引用、既有源与制品资格；不得重开旧窗口验证新实现。

A若获选，还必须冻结通知种类/版本、请求及回执闭形、持久重投/去重、非终态与原终态的先后裁决；不能把SDK INPUT_REQUIRED简单塞进v1包。B若获选，还必须冻结只读能力、同域白名单、Core→SDK关联读取格式、版本兼容与TTL不刷新判据；不能由Root直接猜所有Leaf私有键。本轮均未替用户作此选择。
