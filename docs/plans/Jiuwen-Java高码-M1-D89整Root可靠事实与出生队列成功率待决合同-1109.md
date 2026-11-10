> **1109 D97 接续**。原登记核对和可证明的覆盖水位、A1 发送与平台 SQL 已接入本地候选，旧原件的 1 个出生缺口及未知覆盖保留。R 0f327ee7、A1 ad909bde、平台 530d1942，原 AOF 冷读经实际 A1 出箱和签名接收进入 Fresh H2 的串联结果为 TEST_ONLY。§5 第 4 步新候选原生待跑。[D97 核对与联测原件索引](../tests/observability/evidence/jiuwen-m1-d97-1109/review.json)

> **1109 裁决已生效**。用户选择「采用 B-COHORT-V1，开始本地实现和隔离验证」。§1 的 B-COHORT-V1 为实施合同，§6 的待决描述保留作历史。D96 先做 R 默认关闭的原 SDK/Source 见证、持久事实与有限核对。A1 发送、覆盖水位、平台 SQL/目录以及整链原生按 §5 顺序独立准出。当前 SQL 按原拒算合同运行。

# D89 整Root可靠事实与出生队列成功率：待决合同（1109）

状态：PROPOSED / WAITING_DECISION。依据D81 B“只有目录、来源与配对方案通过后才做完整实现；不先改一半writer/查询再补合同”。本文具体化重大选型，不是实施批准；R/S/Spec/A1/平台/目录及数据库均未改，新增接口/表/源/查询/原生全NOT_RUN。现行D87 AGT-002/REL-005拒算继续有效。

1110 外包收敛已定。外包完成 `b8d0f6b` 最终交接，后续由主线施工。旧工作树暂保留冻结件、数据库与仍被引用的原件。主线 `0e70b7b` 接入 P10 与 C11；P05 r18 采购证据仅按逐请求输入结算和离线验证签收。W 的业务 SSE `INTERRUPTED` 表示等待下一次输入，可与单次输入结算 `TURN_COMPLETED` 同时成立。D89 整 Root 取 Runtime 原 SDK typed Source、同 Root 和 epoch；已验原生窗口未覆盖 W 采购路径。主线只读 Workflow 没有该问题分支。该路径如后续进入主线，先建立同 Root/代次绑定，再定义状态投影和负控。[最终接收](../tests/observability/evidence/jiuwen-closure70-final-intake-1110.json)

## 1. 可审查的建议

建议选B-COHORT-V1：独立可靠生命周期事实平面，按出生时间窗口配对同一原SDK Root Task；所有出生Root均已可信终结且来源完整才计算AGT-002。任一等待/未结束/缺源/矛盾/未支持状态，整项NO_DATA，不显示0%。不增加公开COUNTER目录项，不把Task终态塞RUN-002，不改变AGT-001现有私有出生定义，不改变REL-005的全输入缺覆盖拒算。

此路线新增受控事实协议/持久表和可靠投递，不用采样OTel span、公开Task JSON、既有低基数计数的数值巧合证明配对。指标继续是查询派生值；metric_fact/H2既有数字真值与L0双路径约束保留，新内部事实表只承载配对依据。新SQL来源不代Prom完整协议，Prom仍P10 owner。

备选B-DEFER：保持D87现状，等产品/RAG、外包与Core源；AGT-002继续NO_DATA。它不新增可靠事实平面，也不会产生整Root成功率。不得把“按终态到达窗口计算 completed/(completed+failed)”静默当AGT-002：该算法改变已开始Run分母，若将来选择它须另定目录/定义，不是本方案。

## 2. Run身份与来源边界

RootKey严格为(systemKey,agentId,sourceOwner,originalSdkTaskId)，不含input、generation、业务operation、进程epoch或leaf。等待用户后新输入沿同Root，不能再开始一次。进程重启不新建RootKey；sourceOwner变化不自动接管旧Root。身份只在内部事实/关联库使用，绝不进metric标签。

D88实际SDK1.0.0.Final/当前R7b12c37e/真实Redis表征：INPUT_REQUIRED后沿同Task完成，body2/出生1/准入2；COMPLETED与FAILED后显式taskId sync/stream均被当前原SDK入口拒绝，body/出生/准入保持1。原AOF与Task读回一致。这只确定当前版本入口的终态/等待边界，不是完整B见证或所有版本保证；CANCELED/REJECTED未被此表征验证。

出生见证复用D76首次真实created/gen1/原SDK持久WORKING配对，保原Root开始writer owner；不另占执行claim或重做TaskStore装配。终态见证必须绑定同Root最后准入input/代次/私有Source引用，原SDK真正提交Task状态与原typed Root Source相符；COMPLETED+COMPLETED为success，FAILED+FAILED为failed。公开Task状态、文字、业务Demo回执、Span状态、session UI完成均不能铸造见证。原Root失败但Source缺失或两层矛盾时标UNKNOWN，不能由Task JSON补结果。

WAITING_INPUT/AUTH_REQUIRED/WORKING都未终结；断线、超时、观察器失败、进程停止不是terminal或cancel。V1不把未证CANCELED/REJECTED自动映射为失败；遇到未支持状态明确UNSUPPORTED并拒算。这里是SDK Root执行结束口径，不是转账资金或业务目标成功。

## 3. 事实与可靠性

拟冻结版本为SDK_ROOT_LIFECYCLE_FACT_V1；A1开关bank.root-lifecycle-facts.enabled和SQL开关observability.metrics.sdk-root-cohort-v1-enabled均默认false。私有配对/覆盖事实拟用独立obs_sdk_root_lifecycle_fact与obs_sdk_root_source_coverage表（不塞入metric标签），仅批准后在隔离Fresh H2候选以显式DDL实例化；共享库迁移不包含在本批准中。

R为私有见证及持久来源owner；A1只负责显式绑定/投递，不改业务决定或与现有三路writer争owner。原生事实最少含RootKey、kind(BIRTH/TERMINAL)、受控source版本、首次持久可证观测时刻、原SDK/Source引用及内容摘要；terminal另含末input引用/代次和typed outcome。保留首次冻结bytes，Task内部JSON对象顺序差异按已有严格内容比较合同处理，不归一真实值/数字词法/数组。

内部事实ID按kind+版本+RootKey稳定生成；出生/终态各唯一。相同事实精确重放幂等；同key不同状态/Source引用不覆盖，登记CONFLICT并让受影响查询NO_DATA。sender进程epoch/sequence是投递身份，不是Run身份。可靠outbox至少一次投递/接收端幂等，不承诺任意外部业务exactly-once，不重放body。

不从恢复时nanoTime、AOF时间差或公开Task timestamp重造原始计时。本合同不发整Root耗时。出生/终态时间是首次持久可信观测时间，原起点未知就标UNKNOWN，不补0或回填历史；D87旧任务不自动追认。SDK落盘与观测写出之间崩溃由原来源有界核对发现缺口；恢复只有能验证原私有出生/代次/Source时才补持久见证，否则记录缺口。不得为“覆盖完整”阻断/取消正常业务。

后端仅接收独立受控source身份/授权的闭schema事实，绑定实际冻结源/版本/角色/producer；普通ingest token、payload的trusted字段或任意public JSON不授予生命周期写权限。需原出生登记簿与事实账的范围对账/截止水位、连续投递/重启缺口及retention前提，不能靠start计数等于terminal计数自报完整。receiver故障/丢包/过期原件/未决双owner/无法证明全范围均NO_DATA。秘密只保受控引用。

## 4. SQL人口与跨桶的确定行为

给定已授权系统及查询[from,to)：cohort是出生可证观测时刻满足from≤bornAt<to的Root集合，可信终态也必须在to前已观测；截止时刻固定，不读取to及以后的终态冒历史结果。相邻窗口的边界出生不重复归属。先按RootKey配对，绝不按同桶/同agent/总数匹配。

仅当覆盖/水位证明完整、cohort非空，且其中每个Root在to前都有唯一可信支持终态时，返回successRootCount / cohortRootCount。全失败的完整已结cohort才是真实0%；零分母、未结束/等待、缺Source、冲突、未支持终态、未完成水位均NO_DATA。等待者不被解释为业务失败。

例（同一UTC时段）：A在10:01出生、10:06完成，B在10:08出生仍等待。[10:00,10:05)的A尚未可信终结，NO_DATA；[10:00,10:07)只有已结A，可得1/1；[10:00,10:10)包含未结B，仍NO_DATA。另一个同agent的C完成不能填A或B。不同系统先按授权范围各自配对，不借证；无单系统完整性时不拼成全范围绿。结果仍0..1，UI百分比；附可解释的等待/缺源状态，不暴露内部TaskID给普通指标用户。

源只适用于有明确B启用边界、正确版本/登记/持久观测的Root cohort。AGT-001现有OTLP计数可作对照，不能替内部已配对分母；两者按各自时间/聚合范围报告，不要求数值碰巧相等来授信。需同步79、00、目录source说明、用例和SQL适配；批准前不修改现行公式或counter。

## 5. 分步施工与必要门（全NOT_RUN）

1. R私有birth/terminal见证与可靠事实留存/缺口核对：默认不安装，source-version固定，错scope/第二owner拒绝；不能影响body/Source/SDK原返回。先组件覆盖真实SDK出生、等待、多输入、成功、失败、矛盾、迟到回调及崩溃窗口。
2. A1默认false的受控绑定/可靠outbox发送：旧R缺省/false不链接新API，true明确拒绝；出口503/重放/重启/双owner不重复事实、不重调业务。与请求/转人工/开始/query四路独立。
3. 后端闭schema/独立source授权、内部事实持久化与幂等/冲突、SQL出生cohort配对及NO_DATA保护。优先隔离Fresh H2验证；现有SchemaInitializer等他人dirty不接收，新增结构用独立受控DDL/配置，默认关闭无schema副作用，不自动迁共享库。
4. 当前闭包完整相关回归/旧ABI、按影响六银行、独立新候选和原生：同Root2输入只出生1/终态1；跨桶/异Task相等总数/部分缺源/等待/旧任务/失败0%/重放/出口故障/重启/错权限，逐Root原SDK/Source→可靠原件→库→API/页核对。UI不把NO_DATA渲染0，陈旧和覆盖未知保留；不签Prom、完整资金或外部Core smoke。

不把上述四步的局部绿拼成全B通过。内部表/接口名字与字段版本落实施前随本合同细化，不能改本节已决定的人口/时间/最终性行为。责任R/A1/后端属主线；P06/P10/THINK/Replay及真实产品/RAG原owner不拆分接管。

## 6. 需要的唯一重大决定

批准B-COHORT-V1后，允许按以上范围开始分步生产实现与隔离验证；它明确引入可靠事实平面并采用“出生cohort全部可信结清才显示成功率”的保守口径。不包括共享库迁移/现役升级/目录发布/push，也不包括用Source未知补0。若选B-DEFER，不实现B，保D87拒算和原缺源队列。
