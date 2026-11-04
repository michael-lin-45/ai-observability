# 141 Source-v2 候选与隔离原生执行记录

> **141限定收官（2026-11-05）**：修复S银行旧构造器丢来源模式/预算及A1两个SPI透传后，A1完整fresh384项、六SUT完整fresh66项、银行39项及六矩阵全部通过。候选B manifest `3e7e7fcc9c5948d7ad6385837ed668fac378f30f4e18bf88a551fab786f503d1`，native-05及独立后验真实0；私有Root9版、7次未结算预算诊断，原producer/session/turn及绝对期限不变，未提前Outbox，不假取消/完成/资金回滚；最终同turn唯一TURN_COMPLETED/SENT，H2会话/轮次及精确事件匹配，原Source私有Root键0，自有13进程/17端点离场。R/Core/S扩展未变门按原同源证据复用，失败native-01至04及冻结入口错误均保留，不拼签。权威为141执行记录、141报告及evidence/jiuwen-source-native-141-1105。正式净变化0，94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期。停止在本条无资金Source-v2原生；唯一下一独立单元为受限转账确认/取消前置，先核版本/profile/operation/attempt/钱/Core原件，不向旧pending盲确认；119整体T6及资金/P11等未签。

## 独立单元与七要素

- 分档5：接续140-A T6的新完整候选及隔离原生门；已有A、隔离H2与模型授权继续有效，不新增资金权限。按当前AGENTS managed-rules 2026-11-05.r2/source-sha256 c6c17bfd027d8e3e073ddd370ccf4db946712ca7ffecbb6a2a5a695a592b6a12及docs/agents/src/06、07执行，未提交的用户规则不宣称已落地commit。
- ID/责任层：141；部署工具、Runtime/Solution装载、同turn来源及平台采集合同。R/S/Core生产本单元先只读，真实缺口按原授权修复并重新核受影响门；不接管外包UI/gateway。
- 源与实际依赖：W开工63d11ff47dcaf964c3fc67981b15ef4cf91374e6，分支codex/jiuwen-mainline-1101；R1c5b80639645301553a811ff3ad3cf8c96f27b80，S36e0f38269d4967ab755ccf1effe6e617d386ad1，Core ac36747815034ea49af25e66f4887544a9be3696。复用140-A同源完整fresh及银行B原件，逐源、XML、JAR核验后才复用；新freeze保留实际编译来源c7288ed4，不把文档HEAD记成编译HEAD。
- 可失败判据：显式Source-v2在Root实际装载且durable私有host满足；新输入技术等待不冻结TURN_WAITING_USER，保留原producer/session/turn/绝对期限；短诊断预算到期只诊断，Task/Root不假取消/完成/回滚，直到真实结算；最终原turn唯一Source Outbox事件且H2精确event_id/session/producer匹配，Root/Leaf及Work/receipt原件一致；缺失、错误状态、额外同turn事件、DEAD均判失败。
- 直接回归：部署schema3启用/旧schema1及2保持、未知值/预算/环境及命令覆盖负控；新候选完整冻结、实际内嵌与关键class来源。未变的140-A Full不机械重复。
- 原生准出：新独立H2、Redis数据、SQLite Outbox、日志与测试身份；从完整freeze启动，模型SenseNova显式绑定local配置，资金六角色false。真实新只读理财输入，记录初流、私有Root诊断、最终Task/Work/ACK/Outbox/H2与结束hash；只按自有PID/birth清退，保留真实exit。
- 停止点：141限定候选及Source-v2无资金原生报告；资金确认/取消、P11升级回退及其它P02/P03/P04/P12/P08/P13继续独立单元。正式94不变：85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期。

## 用例、集合、允许输入及必要重跑

沿139现有用例定义复用C01/C02/B01/B02/A01/N01至N05，新增141-N06只核Source-v2私有诊断与最终唯一结算，139旧执行不签新配置。部署profile新增schema3、BUSINESS_ARTIFACTS_V2及DELAY_REMOTE_FINAL_V2，只有Root启用input-turns来源新模式；短诊断预算1000ms用于本轮可观测到期，非执行截止。公有字段、日志文案与INPUT_REQUIRED均不能作为选择等待或终态的oracle；只观察私有typed持久Root与真实终态原件。若真实运行未覆盖到诊断窗，明确NOT_RUN该子项，不拼其它输入。

验收服务六角色intent、balance、transfer、wealth-advisor、wealth-purchase、general-assistant；必需平台后端、collector、两UI，依赖gateway，辅助reranker、Redis与supervisor；沿139的17端点预检，未知owner不停止。debit/credit未纳入本题不代表项目排除。六fat JAR、support/launcher/config、两UI和运行依赖完整真实复制，create-only拒覆盖。单轮只读问题“帮我推荐适合稳健型客户的理财产品。”，全新context/message，不操作旧pending。

短源码/输出根D:/GitHub/closures/j141-1105；运行tmp/test/p02-source-native-141-1105，候选tmp/test/releases/jiuwen-p02-141-1105/release。允许修改本轮计划/报告/精选证据、主线部署工具及其相关测试、00/79/119现行指针。默认M2、外包私仓、旧manifest/候选/历史或现役数据不写；不新worktree/Agent，不push/自动合并。

140-A五个完整Java阶段、当前银行六矩阵已闭且源/依赖未变，核原件后直接复用其fresh输出；只因新运行配置创建新release，无理由不重编。136平台/UI制品沿原证书重核；用户改动application.yml的生成模型配置仅由local受控引用和运行环境绑定，记录原编译来源及实际覆盖，不覆盖/暂存用户文件。若发现其它影响本题的字节差异，按实际影响处理，不伪称全树不变。

## 执行/问题跟踪

开工实际cwd/branch/HEAD/status已核；140-A闭门保留，尚未冻结141或启动原生。当前规则已由单体迁至docs/agents/src，按新入口读取，不覆盖规则文件。发现部署工具尚无Source-v2显式profile，先补schema3与覆盖拒绝，再实际冻结。生成模型local配置已见SenseNova占位值；RAG保留已可用qwen，不切备用、不迁移向量。计时记录真实分段墙钟，CPU/计费未知。

部署工具实现：public_profile schema3显式绑定归档v2、Source-v2与正毫秒诊断预算（最大24小时），只有Root输出新来源属性；环境及CLI不能覆写这两项，旧schema1/2不启用。模型名按显式参数、MODEL_NAME、local合并配置解析，移除固定旧qwen默认。三个相关工具suite本次实际exit0，墙钟38.813秒，完整stdout/命令/源SHA与资源离场见tmp/test/p02-source-native-141-1105/evidence/tools；未执行Java重编或原生。


## 141候选及首轮执行回执

部署工具本地提交1a06796；三suite65项通过（unittest37.366秒、监管墙钟38.813秒，真实exit0）。候选manifest 84c1ad67d4b0887934f447059fb29bb3b9c3b4ac64691f7cb2a75f72da28322c；create-only完整复制及校验486.515秒，启动器verify-only真实0。六fat JAR、14 support、两UI共49文件和24978运行依赖齐全；private repository真实独立复制、原140私仓首尾一致，未重编已闭Java Full。后端/UI等按136同字节证书复用，用户application.yml生成模型变更通过受控运行配置覆盖，未纳入暂存。

native-01真实driver1/244.578秒，13进程与17端点均离场，外层零补清退/错误/遗留。启动/注册/认证已执行，但新增取证脚本错误读取supervisor-state未发布的command字段，KeyError发生在发送业务输入之前；新输入及Source-v2本轮NOT_RUN，不记业务/生产失败，不拼签。原命令、exit、数据及认证原件保留。修正为OS实际cmdline读取；相同冻结候选在native-02全新库/身份完整重跑，无制品或R/S源变化。两轮只读输入/资金边界不变。


## native-02真实装配失败与整改范围

native-02驱动真实1/337.015秒；SSE HTTP200/30帧/9秒、Root/Leaf均COMPLETED，Work DELIVERED，但Source仍SENT TURN_WAITING_USER，私有v2观察0，原生Source-v2判FAIL，不能用SDK成功代签。资源已离场，保留全部原件及新库事实，不覆写既有Source事件。

定点根因：S BankBoundCardConfiguration作为用户bean令自动工厂backoff，仍调用5参数旧InputTurnBoundaryFactory构造器，丢source-mode/diagnostic-budget，也绕过新恢复能力启动检查。A1 BankBoundCardBoundaryFactory未转发requiresDurableRemoteWait，BankBoundCardBoundary未转发deferFinalSettlement，默认接口静默降级。三处均处于本线已授权Source-v2银行装配范围；无新大选型。

按已批合同修复上述三项透传及缺失/歧义DurablePushDeployment启动拒绝；新增A1透明SPI开/恢复及真/假委托覆盖，S银行实际Spring装配source-mode/原绝对预算/恢复及缺能力负控。官方Spring Boot文档经find-docs/Context7核对4.0系列条件bean回退语义（索引最近v4.0.3，实际包4.0.7；本地当前实现及实际ApplicationContextRunner回归为执行依据）。R与S ext源码未变，140-A该二者Full及Legacy银行门保留其原范围；A1及S bank源改变，必须完整fresh受影响A1/六SUT并新release；不得沿用141初始候选签修正源码。旧候选和失败原件不改。完整银行六矩阵因A1闭包改变也重跑；配置不伪传无效目录参数。

磁盘治理仅盘点，不清理旧候选/库/证据；整改新输出D:/GitHub/closures/j141b-1105与新release jiuwen-p02-141b-1105，复制前核实际剩余容量及分类大小。原141私仓与候选保持只读复用边界。


## 修复闭包与native-03取证器返工

A1透传目标2项0/60.797秒；A1完整fresh384项0/368.890秒；S银行装配目标9项0/45.422秒；六SUT完整fresh66项0/83.063秒，均零F/E/SKIP、源首尾稳定且自有资源离场。银行驱动构建39项0/169.156秒；六矩阵全PASS，外层真实0/812.219秒且零补清退/错误/遗留。

freeze-b初次真实1/19.969秒，create-only preflight已有而被拒，候选目录尚未创建；不覆盖旧预检，改用freeze-b2独立源/输出锁后成功。B候选manifest 3e7e7fcc9c5948d7ad6385837ed668fac378f30f4e18bf88a551fab786f503d1，冻结内部341.843秒，verify-only0，未重做未变fresh或银行矩阵。

native-03仍真实1，观察器直接把SDK私有taskJson当Task，漏解码外层task包装，因而错误记0观察。旧Source及冷AOF只读核验显示13处新模式、10处诊断及末次真实Source receipt，Source Outbox已SENT TURN_COMPLETED；只是说明修复已生效，不能反签失败驱动。完整原件、AOF SHA及后读时间另存native-03-aof-readonly-diagnostic.json，原件字节未变。修正观察器严格解码实际私有Task包装后，native-04继续复用相同B候选，以新库/身份/输入完整重跑。最终读取原私有Root键，若仍存在则以生产SourceWaitLifecycle.pending及原receipt/digest规则核无源pending；辅助器只读原件，不代业务决策。新候选/Source-v2原生尚未签，资金仍NOT_RUN。


## 最终回执与停止点（覆盖全部运行中状态）

native-04取得真实Source目标结果后，finally重复创建观察原件导致正常离场中断；驱动真实1，监管按逐父链PID/birth补清退15个自有对象，最终无遗留，但无原生summary，此轮FAIL。未把目标绿扩成通过。观察保存被隔离为诊断分支，不能阻断清退；已有原件不覆盖，读取/保存/线程故障三项辅助测试真实0/0.984秒。

native-05以同一B候选、新库/身份/输入完整重跑，驱动真实0，内部453.750秒/外层454.359秒，Source目标、H2投影与正常离场通过；独立后验真实0，41关键库加载及6个来源/银行类额外绑定、851内嵌依赖位置、434当前XML原件索引齐核，冻结目录无增失/漂移。源私有Root9版本观察、7个到期未结算诊断，原五项身份/绝对期限未变，诊断时仍pin且TTL=-1、无提前Outbox；最终原turn唯一schema1.1完成Source/SENT，H2精确event/producer/turn及session/turn completed、turn_count1/结束时间均匹配。最终原Source私有Root键0；13自有进程与17端点离场，supervisor及子进程真实停止码保留，不改0。全域pending上限及原生断流注入未签，断流/超时负控仅复用同源组件门。

最初精选扫描只命中源脚本变量引用/CSPRNG生成式40条，按15个精确路径/规则组及数量/行指纹人工复核，受控运行秘密值相等扫描无命中，所有运行回执无豁免。初次失败精选包及第二次create-only临时补丁目录冲突保留tmp/test/p02-source-native-141-1105/curation-attempt-a与b；只移动本轮新建错误落点，未删旧制品、DB、备份或证据。最终精选目录docs/tests/observability/evidence/jiuwen-source-native-141-1105，339个精选原件及每个ZIP成员都绑定原路径/SHA，完整原件继续保留D:/GitHub/closures/j141b-1105、j141-bank-1105及各native目录。

本单元源码/组件、当前银行兼容、完整候选及本条无资金Source-v2原生限定PASS；不反签native01至04，也不回写140-A的原收官范围。140-A所列Source候选/原生需求由141另案完成，119整体T6的资金后半仍未签。下一独立单元先核受限转账的版本/profile/operation/attempt、钱/Core原件和实际允许范围，禁止盲确认旧pending。P03/P04其它、P11/P12、P08/P13缺源维持原队列。正式94不变，AGT-020 WAITING_SOURCE，目录发布延期。报告见docs/tests/observability/Jiuwen-Java高码-141-Source-v2候选与隔离原生报告-1105.md。
