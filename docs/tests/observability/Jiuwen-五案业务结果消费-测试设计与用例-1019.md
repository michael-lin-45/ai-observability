# Jiuwen五案业务结果消费：测试设计与用例（1019）

状态：**合同裁决已确认，配套测试设计已按裁决同步；1020补BR-01至BR-05五组P0子检查；全部未执行**，不是测试报告。仅细化原SCT-03/04/05/06、EVT-06的子检查；不增加94分母，不进入P161的26、CR/WF或80账本。正式仍94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP；SCT-04/05/06继续FAIL，SCT-03/EVT-06继续NOT_RUN。

依据：[业务结果消费与跨A2A合同](../../specs/observability/design/79-银行工具业务结果消费与跨A2A合同-1019.md)，特别是§3来源、§4验真、§5根仲裁、§6源Span终结、§7接收兼容及§12本轮裁决。已确认的是合同与源锁，不是实施授权。

## 1. 执行准备和测试层级

- 源基线使用Core308d7bb、Runtime5839b98、solution7de1c14；平台能力基线使用已提交p161-obs9103b785，不以主树旧1.0代新接收器。实际施工后重新冻结实现commit、POM、私有仓、制品SHA与classpath。
- 最小Core结果保留、消费增量、Workflow独立。源保留CR12仍按原设计执行，不因本件增加成功结果字段或跨A2A；本件只测试显式消费能力。
- 先为已存在缺陷写行为RED，再从提交树构建最小实现并GREEN；依赖缺失/编译失败不代功能RED。终态用真实可导出的SpanData和实际数据库/API核验，不只断言setStatus曾被调用。
- 定向层可用原生工具/真实ConfirmationRail和受控HTTP/A2A故障服务；原生验收必须有真实支持tool-call模型、原手机UI和原观测UI。模型夹具不签原生业务源、真拒办或真实金融receipt。
- 只用owned库/服务对/凭据。执行前确认完整采集URL及原手机UI埋点代理，拦截非owned目标；不清共享库、不改ACL、不复制settings/秘密到闭包。
- 原生证据最小包：接纳输入身份、真实工具/确认决定、签名验证结果、Task状态/恢复、源owner Outbox、平台Inbox/Fact/API、同轮Trace/日志/Meter与两UI截图。签名秘密、原始账号/姓名及无治理响应不提升入库。

## 2. SCT-03：成功工具整链子检查

| 子检查 | 真实触发/负控制 | 必须断言 |
|---|---|---|
| 成功源 | 实际执行BankTools.balance，经受控adapter读取真实返回 | 余额/币种与源逐值一致，resultCode=原COMPLETED、codeSource=TOOL_STATUS、scope=DEMO；不是默认SUCCESS或银行回执码 |
| 非成功源 | 无工具调用，模型回答/用户metadata含status=COMPLETED和余额 | 不产生可信业务结果；不得以同名字段或精确输出文本恢复 |
| 缺字段/异常值 | query_balance真实返回缺status、非法balance或缺currency；合法0余额另做正控 | 非法结果不造成功码/回执；有效0不是缺数。工具原返回不被消费层重写 |
| 成功矛盾/未注册 | 真实结果同时ok=false与status=COMPLETED；相同返回来自未注册工具 | 两者均不产生成功投影；不改BankTools、不编SUCCESS，SCT-03必须有真实query_balance原状态 |
| 稳定身份 | 真实一次操作经多个内存复制/流终帧及远端Task查询 | 业务操作身份稳定，一输入一可靠结算；固定演示单号不能碰撞成同一操作 |
| 原生性能归属 | 真模型调余额，记录LLM/TOOL原生Span与Meter | TOOL耗时独立，参数摘要已治理，原owner不重复建Span；工具计数与实际调用一致，不按Span数反推 |
| 可靠/页面闭环 | 完成轮写新可选投影，owned重启并实际打开原观测回放及Trace | 源/Outbox/Inbox/Fact/API/DOM同复合身份同turn；DEMO回执可见、码来源可见，不依赖热内存 |

## 3. SCT-04与EVT-06：失败传播子检查

这两个原案可复用同一次真实失败输入的原始证据，但必须分别核对SCT-04的Trace/日志/Replay及EVT-06的真实码/outcome=error。不能只签一个HTTP错误或把无委托轮当失败轮。

| 子检查 | 真实触发/负控制 | 必须断言 |
|---|---|---|
| 运行期真实停叶子 | 先启动并登记balance-agent，再启动入口，确认card/工具后停叶子；原手机UI查余额 | 实际a2a_delegate/dispatch发生，Runtime产生真实REMOTE_UNAVAILABLE等非空码，根真正收口，不以没加载工具代替 |
| 精确失败字段 | 真实工具返回Boolean.FALSE及code；另跑字符串false、空code、模型/metadata假失败 | 仅真实合法字段成为消费源；缺码不造REMOTE_FAILED/SUCCESS/ACCEPTED，用户JSON不改执行结论 |
| Span最后状态 | 友好回复force-finish，正常after回调仍发生 | 从本次实际导出的Tool SpanData看到ERROR及受控码，end一次，后续OK不能覆盖；不只验证早期setStatus |
| 三阶段区分 | 原生中断→真实网络派发→结果应用 | 最初已结束规划Span不被补改；真实执行/结果应用TOOL有ERROR，实际dispatch错误存在，不能只有规划假ERROR |
| 实际owner | 开启银行OtelRail绑定，agentteams支路不并开；再次调用after/异常回调 | 正确OtelAgentHandler消费，其他请求/LLM Span不被污染，不新增重复Tool/LLM Span |
| 根真实失败 | required操作终态失败，最后业务输出后进入原失败仲裁 | 流式不先COMPLETE后ERROR；非流式走同一结构化失败路径，根accepted FAILED后只写一个TURN_FAILED |
| 平台不代判 | 伪造带错误话术或Span属性但根仍completed的旧样本 | 读侧不把它改成可靠ERROR；正式失败样本须由新source已结算失败来证明修复 |
| API与日志 | 本次真实失败同轮受权查询 | API outcome=error、页面ERROR、业务码与源一致，日志原因码可对账且无原参数/异常敏感正文 |
| 不因任意子失败判根失败 | optional失败而required成功；同operation真实失败后成功重试；一成一败required失败 | 前两种按真实根结果保留成功但失败尝试Span仍ERROR；后一种根FAILED、summary=MIXED、两项保留，不挑最后成功覆盖 |
| 不伪恢复 | 模型说“已恢复”；不同operation成功但无受信恢复关系 | 不消除原required失败；缺关联显示缺源，不以话术/相邻时间恢复 |
| 根竞争 | 等待、运行时取消、失败投递/正常结束竞争，含A2A延迟接纳 | 原仲裁先接纳结果有效；晚到候选不改已冻结事实。失败投递未接纳不冒称已写ERROR，不增加第二终态 |

## 4. SCT-05与SCT-06：拒办、确认、业务取消子检查

| 子检查 | 真实触发/负控制 | 必须断言 |
|---|---|---|
| 等待→确认 | 原手机UI触发原Demo转账确认，原词表字面确认；真实ConfirmationRail approve | 真实等待和新输入轮可回放；确认标记CONFIRMED来自决定，不从文本；资金工具真实只执行一次，执行结果另列DEMO |
| 等待→取消 | 另会话同流程，原rail真实reject得到CANCELLED | 资金工具执行0次；业务outcome=CANCELLED及CONFIRMATION_STATUS；轮可completed，DOM明确“业务已取消/未执行”，不显示交易完成 |
| 话术负控 | 普通回答或无确认任务的输入含“取消/请稍候/确认” | 不产生确认、等待、业务取消或运行时取消事实；不新造CANCELLED_BY_USER、TURN_CANCELLED |
| 真词表兼容 | 使用原rail实际接受/继续询问的不同输入；子类只观察super返回决定 | 不扩词表、不另做关键字取消；“确认执行”等原本继续追问的行为不因消费层改变 |
| 真实等待时间 | 保存服务端确认创建/解决时刻，等待后确认；另做丢时刻和时钟异常 | 同一确认引用可对账；有真实等待显示真实非零值，缺源不填0，异常不显示负值；不拿本次新输入执行时长代整个等待 |
| 工具取消不升根取消 | 同轮取消一个业务操作而另一真实只读操作成功 | 保留两项/MIXED，根按原仲裁；无TYPE_CANCEL、无SESSION_CANCELLED、旧运行时取消率不增加 |
| 真拒办独立腿 | 受信规则/工具真实返回拒办码，非D6取消、非模型回复 | 拒办真实码、失败/中断与受权回放成立；分类展示真值不借取消计数。没有该源则子门待源，不准整行PASS |
| 指标分类独立门 | 对照实际目录/原始Meter与受治理查询 | 已有治理才签原指标判据；没有业务拒办/取消分类定义显示WAITING_SOURCE，不篡改旧运行时取消率和公式 |

SCT-05拒办源/分类指标按合同BC-06/BC-07继续挂账；用户明确本期不改拒办子判据。自动化夹具可以验证协议和渲染，不能假装提供真实风控判定。SCT-06的演示确认/取消可独立施工，但不能由它代签SCT-05全案，两案真机复跑前仍FAIL。

## 4.1 BR-01至BR-05补充子检查（1020，先红后绿）

以下五组是本轮新增的**P0子检查**，不新增94分母，不替代原SCT行；每组必须先写RED，再进入实现。BR-06至BR-12为P1后续，不阻塞本轮Task 0评审。

| 编号 | 场景 | 必须断言 |
|---|---|---|
| BR-01 确认轨包装 | approve、reject、intent-change、继续追问四种输入；首次决定和settled-decision重放各一次 | 资金工具执行次数分别为1、0、0、0；只有reject(CANCELLED)生成业务取消；intent-change不生成CANCELLED；重放不重复条目；`RejectResult`为Map和String两种形态都不误判；**测试必须打在真实`ConfirmationRail`实例上，包装器持有原rail、不另抄确认词表；假rail只可做负控，不能签BR-01** |
| BR-02 根接纳优先级 | 按合同§5七条顺序逐条覆盖：原仲裁优先、`RootInputInvocation.finish`不被`executionOutcome()`覆盖、`DeferredSettlement.accept`消费业务候选、`A2AAgentExecutor`阻塞/流式转失败、waiting优先、真实取消优先、无confirmed root不结算 | 业务FAILED不被COMPLETED覆盖；waiting与真实取消优先；无confirmed root不结算；不先COMPLETE后ERROR |
| BR-03 操作身份与合并 | 确认+执行、reject、approve+工具失败、同工具两次调用、重试attempt、重启恢复 | 确认+执行合并为一条；reject单条CANCELLED；approve+失败保留CONFIRMED+FAILED；同工具两次不合并；attempt递增且唯一；客户端operationId/toolCallId被忽略；重启缺源不造成功 |
| BR-04 A2A验签与规范化 | 嵌套键序、数组序、`1.0`与`1`、`-0.0`、NFC/NFD、重复键、NaN/Infinity、超深/超长；坏MAC/错key/未知版本/旧绑定；签名正文与TaskState矛盾 | 只有当前服务对+当前绑定+规范字节一致才Verified；坏MAC/错key/未知版本/旧绑定全部WAITING_SOURCE；签名与TaskState矛盾拒收；密钥不出现在仓库/日志/命令行 |
| BR-05 平台嵌套投影 | receipt字符串含secret/PII；嵌套键换序；16/17操作；24KiB/64KiB边界；100条批量中一条超大 | 递归脱敏无绕过；嵌套键换序同ID幂等、值变409；超限拒收/隔离且不产生UNKNOWN；一条超大不静默丢其他事件 |

## 5. 五案共用安全、可靠性与兼容矩阵

以下是上述原案的共用子检查，不设另一套正式编号；多参数组合可以一次测试进程完成。

| 子检查 | 覆盖组合 | 必须断言 |
|---|---|---|
| 真实A2A字节链 | streaming/non-streaming、Task终态事件/同步Task/push/查询恢复 | 统一编解码，经过真实HTTP/A2A序列化后业务结果仍在；只传TextPart或普通Map不能恢复 |
| 服务对验真 | 正确MAC；坏MAC、错keyId、未知schema、伪造caller/source、旧delegationId、旧响应无扩展 | 只有当前已认证服务对与当前实际派发绑定可进入Verified；所有未验真/缺扩展业务投影WAITING_SOURCE且无正文恢复、无UNKNOWN新增；根状态不能仅因验签失败变FAILED |
| 缺源持久与部分结果 | 坏签名或无扩展完成轮；一项真实验证成功、另一项未验真；重启后查询 | 只存本机受控state/reason和已验证条目；API/DOM保持WAITING_SOURCE并明示不完整，不补全轮成功码，不采信未验真码/金额；真实工具/传输失败仍按原根仲裁 |
| 跨scope隔离 | 同sid不同task、同toolCallId不同系统、晚到旧回调、用户伪metadata | 只匹配当前受信服务端绑定，不查最近任务补归属，跨系统拒收，普通ACL不扩大 |
| 叶子无双写 | 入口owner；直连叶子owner分别启动 | 前者叶子Session Outbox未创建，只有Task状态投影；后者恰一结算，内部resume/callback/查询不open |
| 开关/采样 | 源采样1/0、OTel SDK开启/关闭，可靠模式保持 | 真实业务结算和轮数守恒，采样0不丢事实，SDK关闭不误关业务投影；没有Trace不造Trace |
| 幂等/冲突 | 同ID同对象换键顺序；同ID业务结果变值；1.0/1.1两序重投；并发重复 | 精确64hex；规范化相同幂等、内容不同409，新对象不能绕过比较；同一输入不覆盖终态 |
| UNKNOWN守门 | 新1.1合法等待/拒收/隔离、未登记source、坏扩展、带Header旧根取消 | sessions UNKNOWN计数不增加；守卫开启、同库重启可用；不把隔离内容materialize成会话 |
| 旧兼容 | 无Header旧1.0未登记producer、新1.1无投影、带Header旧根取消 | SEC-03旧202/UNKNOWN规则不改；普通1.1校验不放松；运行取消仍原1.0事件，绝不附新对象或再发1.1终态 |
| 新投影写前治理 | receipt白名单、超深/未知字段、秘密/账号/姓名、无穷数字、超限操作/字节 | 新对象限域可校验，其他字段仍标量；非法拒收无UNKNOWN，无秘密提升证据库，正常0/金额精度守恒 |
| 持久与重启 | 已冻结Task业务结果、owner appendOnce、投递ACK丢失/重启、重查Task | 同一冻结结果与绑定可重放，不重新执行银行工具；先持久前不宣称零丢失；查询不得写回制造事实 |
| receiver-first/回滚 | 旧receiver422/202隔离、新receiver、新读侧、旧source回退 | 不把拒收当SENT，不删新字段重发同ID；保留DEAD/原字节，旧事实不重写，新对象不被旧UI渲染成交易成功 |

## 6. 验收编排、报告与原案签回

1. 功能RED/GREEN按依赖顺序集中跑：Core保留→源Span消费→A2A安全/恢复→根结算/投影→API/UI。先排除环境错误，再证明行为反例；不每行重复全量Maven。
2. 真实窗口同时采余额成功、实际停叶子失败、确认、业务取消；真拒办有来源才加入。场景按固定唯一sid/task/turn对齐，失败注入后恢复叶子并核card，避免后续用例失去工具前置。
3. 先完成逐操作/逐输入对账，再打开两UI验证；同一套成功、失败、确认、取消证据可以支撑不同原案，但每个子门必须指出对应证据，不能用组件绿代原生腿。
4. 最后平台与被改模块默认fresh完整回归、实际命令退出/新XML、原UI回归及整包独立审核；若主机休眠/暂停，失败保留、相关时长不用于性能签收。
5. 测试报告按原五案逐行列PASS/FAIL/NOT_RUN、未满足子门及证据引用；94计数器复算。未取得真实拒办或分类来源时明确未签，不能以合同已完成把77/3/13/1上调。

历史初稿执行结果：**0项执行、0项新增PASS**；此句不再描述1022当前施工。正式94状态不变，后续实际执行证据见§7及本轮测试报告，不将测试合同或定向组件绿作为原生整案PASS。

## 7. 1022 Task4/5实施补充断言与证据分层

在原A2A安全/恢复、持久重启和根状态检查表内补以下断言，不另增94或39CW编号：

- SDK Message包装先展开，实际正文和Part顺序不同必须使requestDigest不同；输入缺Parts不得签空摘要。新请求的SDK生成Task ID不误当resume ID，真实续接仍绑定原Task。
- 可选null在MAC前统一省略；经SDK TaskStore/HTTP/push/query后字节规范化结果一致，不修签名、不重新执行工具。原始业务0仍为数值0。
- 互签互验外有独立HMAC黄金向量；验真对象嵌套修改不能改变保存的快照，字符串attempt不作为合法数字。
- 未知字段/超限/冲突的隔离结果没有投影、不造第六缺源原因，不经异常变成原Task FAILED；无扩展/坏MAC/绑定/版本/语义错误仍各用已批五原因。
- 官方客户端真流/非流、真实HTTP push、Task查询与原SDK存储管线同测；push收到终态时查询原TaskStore已含相同冻结扩展。
- 原父shadow写当前服务端binding早于dispatch；写失败远端调用数为0。重启独占Redis并新建coordinator后，合法回调不重新调用远端，旧绑定/跨Task/重复异内容不得覆盖当前已收内容。
- 分开标记源TaskStore重启、父shadow恢复、原根四接纳、Agent resume精确Tool Span、原确认跨输入及最终可靠事件/API/UI；任一前层通过不自动关闭后一层。
- 根resume claim增加共享TaskStore双协调器单赢家、真实Redis重启后owner token守卫、无owner abort不得释放及owner abort可重试；这些是恢复子门，不增加正式94分母。
- complete删除claim前必须对读到的精确父shadow Task做compare-and-delete；注入“旧owner读取后，新owner替换claim，旧owner延迟complete”的竞态，断言replacement仍存在且旧owner不能删除。真实Redis验证匹配快照可删、CAS替换后旧快照删除返回false，并检查context索引和replacement保持一致。
- 故障注入分别覆盖claim写入前、claim已持久但continuation未提交、continuation执行中、完成后重复投递。当前永久claim只能通过“不得双执行”，不能通过“可恢复继续”；要签恢复还需outbox/租约与fencing以及稳定根resume幂等证据。
- capture持久快照覆盖operation registry身份与attempt、确认引用/决定、冻结业务条目及受信profile标识；新进程必须由部署trusted factory恢复profile与活跃capture。`System.nanoTime`值不得序列化或跨进程比较，等待恢复只用持久可信时间并拒绝缺失/倒退。

当次执行取`tmp/test/jiuwen-task45-1022/`中真实退出JSON和新XML，未完的父shadow/Task5及原生腿保持OPEN。定向迭代证据保留，最终完整fresh另记。
