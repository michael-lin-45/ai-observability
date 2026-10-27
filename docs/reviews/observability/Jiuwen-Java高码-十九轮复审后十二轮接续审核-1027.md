# Jiuwen Java高码：十九轮复审后十二轮接续审核

日期：2026-10-27，时区Asia/Singapore。审查入口为00索引、十九轮复审RV31与79剩余九案详设；本件补充RV32，不替换正式94判据。审查源码：W bf0a16f、Runtime b11bd7d2、Solution 7d4e50cd1。Solution示例IntentAgentApplication另有未提交修改，已保留，不能算在该HEAD内。

## 1. 总体判断

**本批没有关闭P1或SCT-04，不能按第十二轮“所有修复已进制品，只差稳定窗口”继续。** 需要先处理编译、制品和封存三个明确失败，再做既定的确定性补测。现有架构无需重选，PREPARED→本地appendOnce→receipt确认→清理顺序保持，Core证据机制不重造。

正式表本次重新计数仍为94：84 PASS、3 FAIL、6 NOT_RUN、1 SKIP。P1是附加缺陷，不得把它转换成正式PASS并从某个正式FAIL扣除；85/2/6/1作废。正式未闭9案：SCT-04/05/06保持FAIL，CAR-11、EVT-10/12、SCT-03/14、FE-11保持NOT_RUN。原16闭7余9，F另有总体准出门。已签五图、EVT-06、SCT-08和原有效证据保留。

## 2. 本次实证与边界

精选记录：[audit-summary.json](../../tests/observability/evidence/jiuwen-12round-followup-review-1027/audit-summary.json)。完整诊断日志在`tmp/test/jiuwen-12round-followup-review-1027/`。本次未改生产代码、未启动/停止服务、未投递业务事件、未清理临时文件或修改系统记忆。

执行了三组隔离检查：当前IntentAgentApplication拷到短测试路径，用既有A1依赖classpath编译；从真实候选提取Ext，在隔离上下文检验Handler类型；真实HttpSessionEventTransport解析器的声明合同正反控制。另只读核对原/封存SQLite表与计数、两个候选目录、源码diff及监听情况。这里的javac不是全模块fresh，ACK探针不是实际HTTP→DB；发现不因缺这些整案证据而改称已修。

### RV32-01：bf0a16f当前不能编译，且改动位置违反upstream只读约定（P1）

提交只改了W的`demo/mobile-bank-jiuwen-java/upstream/.../IntentAgentApplication.java`，不是Solution ext。它调用`properties.getBusinessTerminalEnabled()`；BankDemoRuntimeProperties无该方法/字段，且其配置前缀是bank.demo，原终结开关属于另一个部署属性。

使用同一依赖classpath，bf0之前源码编译exit0、当前源码编译exit1，唯一错误为：

```text
cannot find symbol: method getBusinessTerminalEnabled()
location: variable properties of type BankDemoRuntimeProperties
```

因此不能接受“bf0a16f已随六包上线”。修复不能是继续向只读上游属性类加getter；须保全该补丁后定向撤回，回到adapter/Solution受信组合根接线。Solution/common/example的同名修改当前未提交，也没有对应编译证据，不得丢弃他方WIP。

### RV32-02：源码已回退包装回归，候选仍带坏版本（P1）

Solution HEAD 7d4e50cd1确已回退535bcaffa，精确类分支恢复；相对86471487e的已提交主代码差异仍只有c4的33行，没有对应新增测试。

但磁盘1027 manifest仍标solution=535bcaffa；根包内Ext前缀9fc68db075bf17ed。提取该真实Ext做javap，仍是instanceof后创建OtelJiuwenCoreAgentHandler。隔离上下文真实重现：名为ext的bean变成通用包装，强制按Ext读取时抛ClassCastException。此探针证明类型/实例身份被替换；原生intent_match不可用是另一条有效现象，不能仅凭本探针声称已测全套意图生命周期。

根包IntentAgentApplication.class不包含新getter调用；1028 release也是旧c4包，Ext前缀32bf165cb78de70e。两份候选都不能代表“当前源码与全部修复”。不要先起旧候选再靠现象判断回退是否有效。

### RV32-03：封存的出箱副本没有事件表（P1，证据保全失败）

封存root-outbox.db主文件4096字节，现有WAL为0，sqlite_master无业务表；quick_check虽为ok，也不能证明备份有效。原root-outbox.db主文件同为4096字节，但WAL约1.76MB，可读到session_event_outbox与sequence表，出箱37行。

这说明目前封存不能支撑所声称的出箱回放。不能仅复制WAL模式下的主文件；后续使用数据库一致性备份，或在干净关闭并确认checkpoint后复制，且必须验证表、行数、event摘要与原库对账。不得清理原WAL来“整理现场”。本次未补写或覆盖旧封存。

### RV32-04：WRITE是单次CAS成功，不是P1完整关闭证明（P1）

当前原日志中有WRITE 6次、NO_SHADOW 7次、INPUT_SETTLEMENT_PENDING字符串12次及NoClassDefFoundError 3次；这是聚合快照，不是12个独立失败，也不能直接归因到某个turn。ACK诊断没有本次turn/event关联，无法从“某时出现WRITE、另一时ERROR”推断同一回执被覆盖。

同样，NO_SHADOW只说明当次读取没找到符合条件的shadow，不足以单独证明一定是completeResume已成功清理。三轮中2次WRITE和终轮NO_SHADOW可作为这次冒烟成功证据，不能代替append前后故障、ACK丢失、CAS失败、跨协调器恢复与不重跑Agent。

Runtime自十九轮复审以来没有新提交或目标回归。P1保持OPEN；1702的必要性和充分性仍待有/无补丁对照。b11是诊断，不是新的功能修复。

### RV32-05：所谓“一行复制receipt”修点在代码中早已存在（P1诊断错误）

preserveRootSettlement在同batch且同input身份时已经复制ROOT_SETTLEMENT、ROOT_RECEIPT、CORE_RESUME_CLAIM及continuation。persistShadow会读取旧Task再合并；persistShadowIfCurrent使用CAS。第八轮“新shadow从不含receipt所以覆盖”的根因结论应撤回。

这不等于证明所有并发都安全：persistShadow的get/merge/save仍有非原子区间，synchronized(this)不约束另一协调器/另一写入通道。需要在实际读取旧shadow后、写入前放barrier，令另一方ack CAS成功，再释放写入，判定receipt与执行身份是否保留或旧写被拒绝。未跑该测试前，两行WRITE日志不能证明覆盖竞争；也不能无条件跨turn复制旧receipt。

### RV32-06：instanceof补丁违反了“原实例原地配置”，c4也未获得新证据（P1）

535不是给Ext设置profile，而是重新构造通用Handler，丢掉原子类身份及Ext专有入口/初始化。第十一轮回退正确，但应先以类型、初始化和意图工具测试固化回归，而不是再交给原生模型发现。实例profile为false属于实例侧门关闭，不能写成已证明宿主静态总门为false。

c4仍在A2A before阶段读取OTel稍后创建的工具槽，RV31的回调顺序问题没有被本批推翻；无c4旧Ext原轨query/stream能导出ERROR的对照继续有效。不能把它列作“Span已修只待环境”。下一批优先证明真实部署策略；撤无必要c4须单独对照，不再增加Core采集或平台反写。

### RV32-07：INVALID_INGEST_ACK未定性，不能预先要求改后端合同（P1待查）

只读root-outbox-rv27.db确有2行PENDING/INVALID_INGEST_ACK。当前后端SessionEventHttpResponses的ACCEPTED/DUPLICATE响应字段与Solution客户端parseReceipt的期望一致：code、data.event_id、data.ingest_status。

本次真实客户端解析器探针：声明的ACCEPTED与DUPLICATE均通过，eventId不匹配被判RETRYABLE。它只排除“源码双方必然不兼容”，不证明实际部署后端响应正确。

需要核实际endpoint/状态/Content-Type/部署hash、受控响应字段与expectedId是否匹配，分别检查Fact/Inbox是否已入库。无效ACK可能发生在事件已提交之后，不能由PENDING推出平台零事件；HTTP500与2xx无效ACK是不同故障，不合并关闭。禁止把期望改成“任意2xx成功”。

会话Outbox与OTLP是两个投递通道；INVALID_INGEST_ACK可能影响turn关联与Replay，但不能直接推出spans无法入库。Collector/backend traces响应须单查；Span可按源traceId先独立检验，再补turn关联。

### RV32-08：空间、硬链接与target运行建议有错误（P2）

fat jar是单次产物大的原因之一，不是所有空间占用的唯一原因。反复全六包构建、无限保留target/冻结、数据库副本与日志没有保留策略也是原因；H2不因每次重启天然新增一份库。原报告数量是当时测量，不作为当前磁盘容量证明。

直接跑target只省掉额外冻结副本，不会让每轮重建920MB变0；更不能说它“最安全”。进程运行时不得清理或覆盖其文件，P1/SCT04调试同样如此。需要长驻的诊断窗口也必须使用稳定路径。

本次在自有小文件验证：硬链接源被原地写入，两路径同时改变；源被新文件替换，旧链接仍保留旧文件，不会因替换自动失效。普通构建输出不适合直接硬链作不可变冻结；最终验收保留六角色和各自来源，不能只冻根包。未来可另设计内容寻址只读依赖库，不能在本批临时改发布模型。

### RV32-09：窗口退出原因仍未证，端口状态不能代替进程监督（P2）

“转账叶必须依赖supervisor”“后台管理系统必然回收”是两种未经同一份进程退出证据证明的解释。部署环境可以由可复跑启动配方提供；supervisor不是不可替代的业务依赖。

需要分角色记录启动参数白名单、环境变量存在性而非值、子PID、退出码/信号、stderr及readiness。supervisor退出1不能算稳定运行；只重启六包不读transfer错误会继续循环。本次只读探测相关12个端口均未监听，没有服务被本次审核启动或杀掉。

## 3. 十二轮逐批核定

| 轮 | 可保留 | 不当结论与补门 |
|---|---|---|
| 1 | create-only目录和旧日志保留方向正确 | 封存DB无事件表；冷探针未跑不能说首步完成/非阻塞；只冻根或硬链建议不成立 |
| 2 | WRITE证明当次ack成功；保留INVALID_ACK现象 | P1不能仅此关闭；85/2/6/1错误；target最安全/重建0MB错误；未抓响应就归后端不成立 |
| 3 | 环境未就绪应停止正式签收 | 重复P1已关而缺故障矩阵；退出原因未证 |
| 4 | 不在缺叶情况下签SCT04正确 | “所有修复均已验证”不成立；完整环境可由启动配方提供 |
| 5 | supervisor可恢复部署环境 | 不必因独立启动失败就整栈重启；读首个失败日志并记录退出码 |
| 6 | 18202关闭与未完成如实保留 | diagack两轮不证明间歇问题已关闭；“代码提交”等于“代码正确”错误 |
| 7 | 再现pending后重新打开问题正确 | b11已存在不能反复先重打一轮日志；SCT05/06仍FAIL，不是NOT_RUN |
| 8 | WRITE后检查持久状态的方向有用 | 未关联同一turn就推覆盖；receipt已在preserve中，不能预定一行修 |
| 9 | 主动核源码撤回缺字段论正确 | 又用一次三轮成功关闭P1；仍未读现场实例有效策略，Tool OK不是策略live证明；WRITE计数自相矛盾 |
| 10 | 确认Ext默认策略差异 | instanceof扩大包装范围违反RV31；未补类型/生命周期RED就compile发布 |
| 11 | 回退535正确，实际源码已回退 | 应补回归；直接改只读upstream不是可接受的替代方案 |
| 12 | SCT04未签保留 | bf0不能编译且不在候选；候选仍含535；“全部修复已入制品”与源码及字节证据冲突 |

## 4. 修订后的最小实施方案

### 4.1 先恢复可构建、可恢复的基线

定向保全并撤回W bf0a16f的upstream改动，保留Solution未提交同名WIP，不用reset清树。上游本次新增差异必须归零并核VENDOR；不顺手覆盖其他历史差异。检查源码全编译成功后再产fat jar。

封存改用SQLite一致性备份并验证表、计数与事件摘要。新release以新ID只建一次；暂不重建六包来猜回调。当前两份候选都是历史对象，不改其内容。禁止运行target同时clean/package；诊断与验收只在证据强度上分层，不免除稳定文件规则。

### 4.2 策略接线保持Ext原实例，不重新包装

在Solution adapter沿用现有Environment读取bank.business-terminal.enabled及ObservationProfile，不给BankDemoRuntimeProperties新增不属于它的配置，不改上游应用。普通基类保留原精确类装饰路径；Ext新增独立的原地默认策略设置分支，返回同一bean，capture/agent/registrar/managed配置均不重建。

**内部API设计**：Ext保留现有setObservationProfile，将显式调用记录为已配置；新增applyDefaultObservationProfile(profile)仅在未显式设置时生效。默认未配置为LEGACY；显式false/LEGACY/null按关闭处理，不能被部署默认true覆盖。hostedObservationProfile保持独立，不由普通默认写入。最终仍是实例策略AND宿主总门，OTel关闭不应因本次绑定创建provider或rail。

配置生命周期要求：自动装配阶段可重复调用默认设置但不覆盖显式设置；实现应同步保护显式标记与profile更新，不能依赖检查后赋值竞态。不要仅以profile当前等于LEGACY判断“未设置”，否则显式关闭无法保留。此为adapter内部配置能力，不增加请求/JSON/协议槽。

### 4.3 P1用确定性事务边界测试关闭

保留现有PREPARED与digest/claim门。一次性补：本地append前失败、append后ACK丢失、receipt CAS失败、旧owner、同一shadow的get/merge/save受控交错、跨进程恢复；同一冻结event只append一次，恢复不执行Agent。并记录本次review_run、turn/event关联摘要与布尔门，不能继续靠全文件WRITE计数判因果。

只有确认receipt被真实写入丢失才修对应写入原子性；字段已保留不代表原子性已证。1702与c4分别做A/B回归，无独立必要性则独立回退；不把二者绑定成一套不可撤补丁。

### 4.4 ACK独立取证，先不改合同

核发送方实际endpoint、token配置存在性/一致性、真实backend产物、HTTP状态与受控ACK字段；不打印凭据或业务原文。按同一eventId检查Inbox/Fact；同内容重投应DUPLICATE，异内容409。两条旧500另取原栈及原事件，不能并案后抹去。OTLP单独验接收与源trace，最后再验turn/Trace/Replay关联。

### 4.5 最后一次新产物集中验收

先通过本节目标回归、真实根intent_match装配与query/stream，不调用真实模型作编译/类型探针。随后相关模块新输出fresh、六包新release、启动器生成契约清单，不手工修manifest。源码HEAD、实际A1、内嵌app/ext/关键class/hash、库及启动进程必须对应；反编译或类指纹应证明不含535包装且含最终正确策略接线。

原生前两轮确认路径、停叶失败、成功对照、query/stream、每输入唯一结算、精确当前Tool ERROR及父链、原Trace/Replay齐备后才能签SCT04。SCT06活动恢复、M3、可信卡片/双栈、CAR升级分别并行准备；G-M01/G-R01仍局部，最后F。

## 5. 后续短指令

> 按RV32先恢复可编译且不改upstream的基线，保全Solution未提交WIP。不要启动含535包装或未含最终源码的旧候选。先补Ext同实例默认策略/显式关闭/hosted优先级及intent_match回归，再补真实协调器append/ACK/CAS/跨实例写入故障矩阵，分别对照1702与c4。保持PREPARED→本地appendOnce→真实receipt确认；不伪造ACK、不按任意2xx成功。修复封存SQLite一致性验证和不可变发布门。通过目标回归后只做一次必要fresh/六包新release与原生Tool ERROR/Trace/Replay签收；P1不进入94计数，其余八案与F按独立门继续。

## 6. 本批验证记录

同classpath上游原根源编译exit0，bf0源编译exit1；候选Ext类型反证exit1；ACK解析控制compile/run均exit0。另有本地硬链接原地写/替换语义控制通过；无模型/共享HTTP/生产服务调用。Markdown表格体检0真缺陷、diff空白检查通过、此次扫描所覆盖6个新增或专项文件零命中；未宣称所有历史文档零命中。ID复算为N9 65、R31 13、R32 12，各组唯一；94仍84/3/6/1。

这些结果用于审核和限定修点，不是SCT04、P1或正式模块fresh的PASS。被证实失败的源码与旧候选未在本次审核中改写，后续施工须从Task2-R0开始。
