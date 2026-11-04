# 142 用户等待来源共同身份与负控候选用例

本件是142新增来源合同A/B共用的设计准备，关联142待裁决方案的“共同身份与负控”。当前W a19b593、R1c5b8063、Sff114c92、Coreac367478，未变生产源。候选接口尚未冻结，以下全部NOT_RUN；不重命名142旧失败，不计入正式94，不以文档检查代替执行。编号为本执行单元的候选场景，不是新增正式案或预定JUnit执行总数。

## 测试前提与oracle

真实生产公开入口负责执行；fixture仅注入故障、独立计数、读取原件。正控必须同时持有生产typed等待原件、实际SDK/执行关联、Root原期待与Source身份、持久接纳/Outbox/receipt；资金场景另取原许可及body证据。公有响应、Map、提示、日志、HTTP200、实例类型、SID相等或单一摘要都不能独立作授权oracle。

方案A的传输通知和方案B的同域读取只替换证据取得方式，不能降低共同判断条件。两个方案特有的协议/存储测试在选型后补充，不能仅跑本表即签完整实现。

## 候选矩阵

| ID | 输入或故障 | 可失败判据与必须核对的原件 | 状态 |
|---|---|---|---|
| 142-W01 | 原生流式Core真实ask_user | 私有typed等待在归一化成Map前保留，关联实际SDK执行；Root原输入恰一WAITING_USER，无业务body | NOT_RUN |
| 142-W02 | 同步query真实ask_user | 与W01相同私有权限链，QueryResponse公开result不能作为替代；完整公开BODY保留 | NOT_RUN |
| 142-W03 | 原确认门真实用户等待 | 原toolCall/operation/attempt及PREPARED binding守恒；等待通知或reader不创建/消费许可，不进入body | NOT_RUN |
| 142-W04 | 普通业务Map仿同类型、字段和提示文案 | 无生产typed见证及执行关联时不生成私有授权、接纳或Source结算；原件无改动 | NOT_RUN |
| 142-W05 | 仅公开SDK INPUT_REQUIRED与相同SID | 快速初始响应和异步晚到两分支都需完整私有等待关联；无关联仍拒绝，不因状态值或HTTP200授予权限 | NOT_RUN |
| 142-W06 | 公开AUTH_REQUIRED、Map内自称用户等待 | 不当成受信用户等待，不生成等待Source或资金决定；原状态守恒 | NOT_RUN |
| 142-W07 | JSON仿私有Java类型或借可信过程帧标记 | 反序列化不铸造私有权限，CoreProgressQueryChunk不充当用户等待见证 | NOT_RUN |
| 142-W08 | typed中断属于远程委托、故障HOLD或取消 | 不因存在ToolInterruptionState就归为用户等待；实际受信工具与中断来源不符时拒绝 | NOT_RUN |
| 142-W09 | 实际Core等待关联其它SDK Task | Task不匹配即拒绝，同SID和相同文本也不能通过；持久期待与Core均不变 | NOT_RUN |
| 142-W10 | SDK context、agent或服务域不匹配 | 每个身份分量分别变异后均拒绝，不做跨会话/跨agent最近值匹配 | NOT_RUN |
| 142-W11 | 固定peer、realm、部署epoch或配置版本错误 | 不接纳旧部署或其它peer的证据；认证通过也不能覆盖域/版本不匹配 | NOT_RUN |
| 142-W12 | Root parent、batch、member或dispatch错配 | 各分量分别变异均拒绝，不能由传入字段重新建立Root期待 | NOT_RUN |
| 142-W13 | Source producer、session或turn错配 | 各分量分别拒绝；原created_at/diagnostic_at、Source pin与恢复引用不变 | NOT_RUN |
| 142-W14 | 执行owner被围栏、Core版本过期或伪造代次 | 不接纳失效执行；没有可信代次时诊断而不从时间戳推断身份 | NOT_RUN |
| 142-W15 | 旧等待晚于新终态或较新用户输入到达 | 旧证据不能覆写新状态或替新输入结算；旧已冻结事实保持字节 | NOT_RUN |
| 142-W16 | Core已持久、私有等待关联尚未持久时崩溃 | Root无等待结算；重启只核原Core及执行关联，不重跑body造证明 | NOT_RUN |
| 142-W17 | 等待原件已保存而对应SDK提交失败/未知 | 不提前送达或接纳为有效用户等待；保留诊断及原引用，提交后读回也须同身份 | NOT_RUN |
| 142-W18 | 等待证据早于Root初始Task绑定到达 | 未建立完整Root期待前不结算；后续只能核同一原件并一次接纳，不猜Leaf task | NOT_RUN |
| 142-W19 | 重复送达/重复读取、丢回执及Root冷启 | 原接纳及Source事件/序号/receipt唯一，重试不改payload，不以多次执行累计成一个通过 | NOT_RUN |
| 142-W20 | Root已接纳、Source Outbox写入前故障 | 同私有期待重启恢复，未提交Source不释放pin；最终原turn唯一冻结与持久Outbox | NOT_RUN |
| 142-W21 | Source已提交、receipt或pin更新失败 | 读取原提交并补同一receipt，不新建事件/用户轮；没有匹配receipt不得解Source pin | NOT_RUN |
| 142-W22 | 两次真实用户输入形成不同等待/执行代次 | 各输入按自身持久身份唯一结算，原等待事实不覆写，旧证据不能代新输入 | NOT_RUN |
| 142-W23 | 超时、断流、投递/读取预算耗尽 | 只新增原诊断，Source身份与绝对期限不变、pending仍可定位，无取消/完成/回滚 | NOT_RUN |
| 142-W24 | 未结算Source与新输入/多owner竞争 | 当前owner/期待CAS正确围栏，失败方不删pending或消费许可；按实际原合同裁决，不由fixture先HOLD | NOT_RUN |
| 142-W25 | S透明层及ordinary/hosted装配 | 两入口的私有能力真实透传；显式启用而能力缺失/opaque或歧义装配须拒绝准入，不冒默认可用 | NOT_RUN |
| 142-W26 | 原v1终态、query/stream/取消与完整BODY回归 | 原终态白名单、归档v2、未知嵌套BODY及128 KiB合同不变；取消仍需原ACK/Task证据 | NOT_RUN |
| 142-W27 | 默认关闭、旧profile及未知新版本 | 默认与旧模式保持原合同；新模式显式启用，未知版本/冲突配置拒启动，不静默回落减证据 | NOT_RUN |
| 142-W28 | 新完整候选与全新隔离原生双腿 | 先复现并关闭SUBMITTED→真实ask_user来源过渡，再两输入PREPARED、确认故障恢复及取消冷启；实际UI/SDK/Source/H2/body/许可分层核，不拼签142旧输入 | NOT_RUN |

## 实施后的验证范围与停止点

选型与接口冻结之后，先跑目标正负控及直接模块，稳定后按实际R/S生产改动展开旧/新去重fresh集合、必要银行SDK与完整六矩阵。不是预先规定“只需28个测试”；每个场景的参数分支和所需生产入口都必须真实展开，历史总数不能作为目标数量。

新制品与新运行配置须新完整freeze及独立H2/Redis/Outbox，源码/依赖/class/JAR/配置/完整命令/真实exit/XML/起止和自有资源离场按原合同绑定。旧142 sid只作原件核对，不发资金后续输入。当前文档检查仅证明本表完整性；生产、组件、制品、原生及正式案均未因此新增PASS。
