# 142 受限转账确认／取消执行记录

## 独立单元与七要素

1. 问题 ID：142，接续141限定收官与119 T6资金后半；分档5。旧M38资金结果不签当前候选，不向任何历史pending输入。
2. 责任层：W部署接线与当前银行业务协议原生验证；沿用已批准Root-only受限恢复、transfer-only资金许可及140-A Source-v2，未新增外部真实资金能力。
3. 当前源：W开工923d2cbc7a92301539bbf2e329ffb9942bd11c98；R1c5b80639645301553a811ff3ad3cf8c96f27b80、Sff114c92fdeff01f0fbd3de5fc6ff764718f884f、Coreac36747815034ea49af25e66f4887544a9be3696。待本轮现场核源及依赖首尾。141B manifest 3e7e7fcc9c5948d7ad6385837ed668fac378f30f4e18bf88a551fab786f503d1仅为同字节Java/UI/support来源，旧profile不可用于资金。
4. 可失败判据：显式新profile与独立SHA绑定money profile缺一即拒绝；旧schema1–3组合仍拒绝。仅Root开restricted-recovery/original-wait且money=false；仅transfer money=true，六角色共享本轮独立Redis/AOF always。实际pending须严格关联session/Root与Leaf Task/toolCall/operation/attempt、Core原件、PREPARED原binding/TTL及body0；公有字段、日志文案及任意INPUT_REQUIRED不能授权确认。确认后原body恰1与CONSUMED，取消后body0与CANCELLED；原WAITING事件字节不变，每次真实输入唯一结算。超时/断流仅诊断，不假取消、完成或回滚；未知副作用停止并保留原件。
5. 回归：部署profile及controller/money/recovery直接工具正负控；Java未变按141/140-A已闭同源门复用，不机械重编。新配置必须另冻结完整候选并走verify-only、实际进程/类加载及原生双腿，不能把旧Full拼新运行。
6. 原生准出：全新隔离H2、Redis AOF、SQLite Outbox、日志、测试身份；固定受控生成模型SenseNova，RAG维持当前配置。完整六SUT、平台后端、collector、gateway、两UI；辅助reranker/Redis/supervisor另列。17端点预检、所有者PID/birth、完整命令与受控秘密引用、制品及关键内嵌依赖SHA、真实exit/起止/资源离场；按原UI合同验证确认/取消及对应Tool/Trace/Replay，HTTP/API只能签自身层。数据不写freeze。
7. 停止点：本轮受限DEMO转账合同及当前Source/平台投影报告；不签真实外部资金exactly-once、P11完整升级回退、P03/P04余项或P12。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE、目录发布延期。

## 允许输入、资源及复用

允许本轮W部署工具及直接测试、计划／报告／精选证据与00/79/119指针；必要小缺陷先记录后按影响最小修复。R/S/Core若需改变先明确实际问题与扩测理由。保留全部用户AGENTS/.cursor/.gitattributes/YAML及外包未提交文件，不暂存。默认M2、外包私仓、旧manifest、旧库、旧pending及未知服务不写；不新worktree/Agent、不自动合并或push。

部署schema4只组合既有明确合同，固定BANK_PREPARED_V1、BUSINESS_ARTIFACTS_V2与DELAY_REMOTE_FINAL_V2；新增realm/key环境命名空间，原schema1–3保持原字节语义。money仍使用原闭形schema1，绑定新manifest/role-lock/实际controller SHA，不由durable profile授予许可；Root只读原许可，许可PREPARED由生产原确认轨创建，fixture不造许可或业务决定。恢复/restart每次维持同受控命令和环境。

2026-11-05现场磁盘C空闲14,264,283,136字节，D空闲2,077,261,824字节。因D不足以安全容纳完整新副本及运行余量，本轮freeze位置例外选C:/Jiuwen/releases/jiuwen-p02-142-1105/release，真实独立copy、create-only、只读保护；manifest另存W的docs/tests/observability/evidence/jiuwen-money-142-1105。运行仍用W/tmp/test/p02-money-142-1105；不清理旧候选、构建、证据或数据库，不用链接。

## 测试设计与跟踪

- 142-D01：schema4合法组合及六角色实际属性；旧profile配money、新profile缺money、未知字段/模式、非transfer角色、命令/env别名覆盖均能判红，异常不回显秘密。
- 142-D02：loader绑定manifest/role-lock/controller及restart保持；verify-only不创建DB或子进程。现有money/recovery工具合同一并回归。
- 142-N01：实际冻结/加载、模型配置、注册和新H2认证；所有资金开关与恢复角色符合声明。
- 142-N02：新确认腿两输入原PREPARED；受控叶故障后原身份/许可/body与冻结WAITING守恒；恢复后同pending新明确确认，独立body1/CONSUMED及唯一新结算。
- 142-N03：新取消腿两输入原PREPARED；Root/Leaf及自有Redis冷启，原件身份/许可守恒；新明确取消后body0/CANCELLED、无receipt、唯一新结算。
- 142-N04：原UI、精确Tool/Trace/Replay与Source/H2同身份结果，终止后原件hash及自有资源离场。未实际运行的门写NOT_RUN，不由工具层或API代签UI。

开工：cwd/branch/HEAD/status已核，旧profile互斥是预期保护，不是允许删除的阻碍。尚未改生产、建新候选、开服务或发送资金输入。定位、目标、回归、freeze/native和文档分别记录实际墙钟，CPU/计费未知。

## 直接工具验证

R/S/Core现场HEAD与计划一致且工作树clean。七族直接工具共63项、零F/E/skip，unittest 1.931秒，真实子进程actual0/2.437秒，owned清退错误及遗留均0；源码首尾稳定。新profile六角色及原no-money组合拒绝、资金三SHA/transfer-only、别名覆盖和既有恢复/restart均覆盖。原件tmp/test/p02-money-142-1105/tools。尚未建候选/开服务/资金输入。
