# Jiuwen Java高码：Task3三批与SCT-04影响复核

日期：2026-10-27，Asia/Singapore。范围：核对用户所列三批报告、W至982efc7、Runtime至622e205d、Solution8866746a1、原65项N9及R32签收证据。本轮只读源码/日志/SQLite与更新审核文件，没有改生产代码、重启服务或重跑整包。

## 1. 结论及现行账本

**R32基线的SCT-04 PASS保留；Task3新候选的SCT-04影响回归尚未补齐。SCT-06暂不能接受整案PASS。** 00索引和正式94原行仍为85 PASS、2 FAIL、6 NOT_RUN、1 SKIP，本轮实数94行、无重复编号；982efc7只改了计划与测试方案，没有改正式SCT-06原行和00索引。因此“正式已86/1/6/1”既缺准出证据，也与实际账本不符。

本报告补正Task3首批报告§7.3/§8及计划末尾的签收推断；保留原过程文字作为历史，不追认变更判据。原16仍闭8余8，F仍未做。

## 2. 已证成果应当保留

1. R32已撤c4手工Span改写，原实例ObservationProfile配置、原ordinal/Evidence机制、精确CAS与写入者代次锚点有代码及clean回归；原生四trace Tool数量、ERROR/OK、父链、Trace和Replay证据俱在。Task3没有改Core/Solution，不能把SCT-04重新说成“仍待同一个修点”。
2. `BankConfirmationRecoveryProcessTest`归档XML为6/0F/0E/0skip，两个独立JVM实际使用PersistenceCheckpointer；真实原确认轨、Ext、资金body装饰计数与SQLite Outbox是有效的组件/进程证据，不要求为本来可用的路径捏造生产RED。
3. 本轮只读检查实际P层Outbox：确认末轮AVAILABLE、COMPLETED/TOOL_STATUS/CONFIRMED；取消末轮AVAILABLE、CANCELLED/CONFIRMATION_STATUS/CANCELLED，原WAITING_USER保留。这比“REJECTED观察非空”的间接证据更强，后续应固化为自动化字段断言。
4. 实际原生出箱`cf10-cancel2`末轮同样有CANCELLED/CONFIRMATION_STATUS，`cf10-confirm`末轮有COMPLETED/TOOL_STATUS/CONFIRMED。结构化取消在当前窗口已可见，不能再误判为“只有取消话术”。但这不等于原Replay已经展示，也不等于跨JVM原生恢复已验。
5. 修正错误producer、Java argfile及旧后端产物问题是必要的夹具/部署纠错；不应将这些失败记成业务RED，也不应以换sid掩盖原失败会话。

## 3. Findings

| 编号 | 级别 | 发现及证据 | 处理要求 |
|---|---|---|---|
| R33-01 | P1 | Runtime622新增等待后只更新shadow，`rawBatch`仍绑定等待前Task；随后用旧rawBatch restore，却把新shadow赋给shadowVersion。源码resume第529–560行直接可见新旧混用；等待前preparedCaptureFingerprint检查也未重做 | 仅允许同一批次/输入/owner的receipt-only推进；代次变化、删影或replacement应受控拒绝或从完整新快照重新验证，不得把新Task锚点授给旧batch |
| R33-02 | P1 | 等待助手第89之后的返回逻辑接受“非空Task但无ROOT_SETTLEMENT”，没有重新核isBatchShadow、context、批次、claim等。不能据此宣称“仍只凭有效receipt放行”；622仅改单个生产文件，没有新增确定性测试 | 见§5八项目标回归。不得仅用一次原生连发成功证明围栏不变，不放宽digest，也不提前回执 |
| R33-03 | P1 | CF10原生部署仍in_memory；未在原pending后停应用并恢复。直调网关不能记成浏览器原UI，H2文字查询不等于原Replay行为。原N9-CF10明确要求原UI等待/确认/取消/恢复与原Replay | 给实际组合根及相关叶端部署持久checkpoint，沿同sid/pending恢复，实际操作原UI与Replay后签；原生恢复不可由分离的P层测试代偿 |
| R33-04 | P1 | CF05/06新Redis测试手工seed已决CONFIRMED/CANCELLED快照和COMPLETED member，Handler是mock；只检查snapshot Map传到query及一次调用，没有真实BankBusinessResultCaptureFactory.restore，也没有恢复后才决策/执行 | 保留为Redis传输子证据；补真实工厂、checkpoint和待确认Task协同的跨进程恢复及执行计数，不得以两段局部成功组合签整链 |
| R33-05 | P1 | CF07映射“claim重启后不能再claim”不等于资金body已进入后过lease；CF08映射binding/envelope不重派不等于副作用提交未ACK。R32 RootSettlementOutboxRestartTest覆盖的是根结算freeze/append/receipt/删影，不能自动覆盖资金工具副作用窗口 | 按原CF07/08注入真实body进入、DEMO marker已提交未ACK，读独立持久计数；歧义执行应保claim待裁决，不自动重跑 |
| R33-06 | P2 | CF02要求同进程受控clock、同operation及真实非0等待值；现sameProcess测试只断body=1和pending清除，缺少clock推进和等待值断言。CF04 registry缺源单测不能替代CF02 | 补受控clock正常等待、起点缺失/倒退负控；跨进程缺源null保持合法，不伪造0或拿1200ms seed当测量 |
| R33-07 | P2 | 计划/测试方案写86且CF01–10全闭；正式账本/00/详设仍85及原判据。新release-cf10六jar均无Windows只读属性，本轮未见新runtime之后的精确Tool四trace或相关fresh报告 | 撤回提前签收说明，维持85；按验证后一次源锁/生成式冻结并做SCT-04影响回归，不拿旧R32 clean给新Runtime背书 |

R33-01/02是源码可构造的安全性/版本一致性缺口，本轮没有执行资金重复或跨owner攻击复现，不能写成“已实测重复转账”。需要确定性barrier/条件存储测试证明并修复，随后再作结论。

## 4. 对三批的分层判定

| 批次 | 可接受的结果 | 不接受的扩张 |
|---|---|---|
| 第一批 | 真实SQLite checkpoint双JVM与原确认轨六测试、资金body确认一次/取消零次、完成后不重做 | 本地无委派进程不能代真实Task/Redis/签名A2A全部恢复；REJECTED本身不能代完整业务对象出箱断言 |
| 第二批 | 真实Redis停启及快照到续接request；引用既有CF04和部分根结算/CAS测试 | 预置已决快照加mock Handler不能关闭CF05/06全部；不得把claim/binding测试映射成CF07/08的真实资金副作用门 |
| 第三批 | 日志显示上一输入receipt落盘晚于新输入；新候选连发成功；出箱有结构化确认/取消；错误后端被纠正 | receipt写入竞态不是Core checkpoint持久化完成竞态的同一证明；一次连发成功不关闭竞态。未重启恢复、未浏览器回放，不能签CF10/SCT-06 |

日志22:04:55.803失败与22:04:55.805 WRITE支持检查“前轮结算尚未完成”的方向，但全局WRITE日志不含turn/event版本，不能仅靠相邻2ms断定所有因果关系。用相同输入身份和受控barrier取证，不增加业务正文日志。

取消过程被客户端断连污染后换sid，只能作为新的取消正控；旧`cf10-cancel`会话仍需单独检查终态、输入结算及重试，不得写成已恢复原失败会话。新的UNSUPPORTED_SCHEMA六事件202重投，也不代R32挂账的历史两500/INVALID_ACK原event复投工单。

## 5. 下一批冻结的施工与测试顺序

先补以下测试，再决定622是修正为同代次有界重读，还是改成明确的前输入完成握手。两者不得更改原两阶段持久合同；不采用“睡2秒总能好”的假设。对同一shadow的一次有效读取同时生成待恢复batch及围栏锚点；等待期间每次变化必须验证。

| 用例 | 可复跑安排 | 判定 |
|---|---|---|
| R33-W01 | 精确停在新输入guard，前输入CAS写同turn的有效receipt后放行 | 正常续接一次，batch与锚点同源，receipt字段全验 |
| R33-W02 | receipt不来、错误digest、错误event/sequence分别控制 | 超时或受控拒绝，Caller/Agent/body均零进入，不造receipt |
| R33-W03 | 等待期间同key换新batch/输入/claim/owner或context | 旧请求拒绝，不恢复旧rawBatch、不把新锚点借给旧写 |
| R33-W04 | 等待期间删shadow或替换为无settlement的Task | 按明确无shadow/失效语义处理；不能以字段消失代持久成功 |
| R33-W05 | 等待期间中断线程、TaskStore读取失败/阻塞边界 | 中断状态保留、受控失败、无额外执行，等待时间与资源上界可核 |
| R33-W06 | 两个独立coordinator同时等同一receipt，随后并发续接 | 原准入/一次性executionId和CAS仍只允许合法执行，不重复资金body |
| R33-W07 | 真实公开query与stream连发等待/确认/取消 | 两腿保原waiting、每输入一次结算；有限等候不堵死receipt完成所需执行器 |
| R33-W08 | 新Runtime下普通/确认后停叶及成功反向 | 精确Tool数量、状态、trace/父链，dispatch及其他Span不污染；原Trace/Replay正常。作为SCT-04影响回归，不重做旧定位 |

然后补CF02受控等待，以及CF05–08真实统一恢复夹具：待确认由原轨生成；持久Core/Task/capture、真实工厂恢复；独立持久marker证明body/副作用次数；同sid继续确认或取消；旧轮冻结不可变；EXECUTING歧义受控待裁决。

最后使用同一候选、已登记producer与正确backend/collector进行CF10原UI+原Replay。凭据401先查本批`native/admin.local.json`的测试账号和实际库身份，不重置历史账号，也不将SQL当UI替代。backend按已核artifact SHA/source锁选择，不按“最新时间戳”猜版本。配置部署变化同步设计、生成新release与清单，避免手改/复用旧包覆盖。

目标通过后才做相关层clean/fresh并登记skip，形成新候选源锁；必要的原生回归齐后再逐案签SCT-06、更新正式原行与00，复算94。SCT-05仍是局部来源门，M3/M5/CAR可以按依赖独立推进，下一步不是转去SCT-05等待而跳过未闭Task3。

## 6. 审核证据与边界

本轮可核依据：R32已入库`native-span-oracles.log`四trace；Task3归档surefire XML六条；真实P层confirm/cancel SQLite Outbox；R32 native目录现有Outbox中两个cf10会话结构化末轮；Runtime622提交diff；Redis测试源码及既有R/S故障测试；正式94原行逐行复算。

仅输出受控业务状态、固定测试sid、源码位置与计数，没有导出收款人/金额、推理原文、凭据或服务对密钥。本轮没有宣称重新运行六条、Redis两条或整包fresh，也没有验证当前服务健康。

审核期间W又出现62e800f与35f0380的M3提交，且共享计划被重复追加（包含本轮刚写的R33段）。本轮不回退他方提交，不继续整理共享计划；新增M3代码不在本次审核范围。上述正式94统计按实际用例原行复算，不依赖共享计划内的累计叙述。
