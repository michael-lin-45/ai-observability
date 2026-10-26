# 两阶段测试与根服务装配复核（1026）

本次核新提交/源码、完整日志与当前进程白名单参数，不改生产、不启停服务、不追加模型调用、不重跑已有全量。82/4/7/1保持。现行补正为本报告、接力计划§11、补测§11；上次§10的安全/准出要求不撤。

## 1. 可以认可的增量

- Runtime新测试966a570c走正确两阶段：第一次INPUT_REQUIRED/WAITING_INPUT，第二次确认投给remote-transfer，Caller第二次ConnectException；根Handler请求带ok=false/REMOTE_UNAVAILABLE。该调用和失败映射的局部链条已证，撤销旧错误RED是正确处理。
- 8f0effb8与4449cd93分别撤销reset与catch；本轮核Runtime相对872a192d在service主源码无差异。回退不改失败合同，是合理收敛；保留原历史记录。
- b3fee7130确实新增真实InputTurnBoundaryFactory/Outbox双turn和开关负控，较原单capture测试实质增强；按边界级证据保留。
- UI01a380f已提交businessResultCode的string/null合同及terminal类型，消除了码集合/nullable漂移。与gateway保持单一形状校验，UI类型本身不作业务验真/授权。
- 两份完整日志确有BUILD SUCCESS：runtime Tests run845/0F/0E/4skip；ext641/0F/0E/7skip。正确表述是运行总数845、641（内含跳过），不是分别845、641个实际通过。

## 2. 仍须纠正的结论与计划

### C28-01 / P1：“只差根enabled”被当前运行证据反驳

只读核18200监听进程PID31116：已经带bank.business-result.enabled=true、projection-enabled=true、bank.business-terminal.enabled=true及A2A business-result.enabled/sender-enabled=true。启动器同样已配置这些参数。

正在运行的root jar为consumer-profile-freeze-1026/sut-artifacts/bank-intent-agent-runtime-0.1.2.jar，外层SHA为1285c55e63cba0baa661f25215e66035b28295b9355432ffd6f5a8114c5a452f。ZIP内既有business-result适配jar，也有其BusinessResultAutoConfiguration imports；ext jar也有BankBusinessResultCaptureAutoConfiguration imports。

这些不证明运行时factory一定已绑定，但足以说明不能以“缺命令行开关”锁定修点。历史sxferR轮需核对应PID/制品/参数，不能拿旧API缺对象推断当前参数缺失。下一步应核实际factory Bean数/类型、实际根Handler类型/绑定factory是否为空、原入口和续接请求capture/context/scope/required profile，以及聚合后与根冻结前的投影/失败候选。只记录存在性、身份和受控码，不暴露凭据/业务体。

### C28-02 / P1：新的编排测试只证明原始失败结果到达，不能免除Runtime所有嫌疑

confirmResumeTransportFailureResumesRootWithFailureResult只调用streamQuery，AgentHandler与Caller均mock；第二次Handler直接返回root-answer。测试没有部署capture、真实ExtHandler/IntentRoutingRail、根FAILED/Outbox断言，也没有同步query腿。因此可以关闭“流式编排器把确认投错成员/丢失原始失败结果”的局部疑点，不能由此宣称整个Runtime无缺陷或定位到Demo配置。

VerifiedBusinessResultAggregationTest的isQuarantined=false有效，但该测试手工设置member FAILED/resultCategory/dispatchOperationId，是独立聚合器组件测试；不能代替确认续接实际产生并携带Context的整链。

真实Handler整链不必限定只能原生窗口：模型桩、真实Handler/原rail、原请求边界、已登记Caller与真实Outbox可在JVM确定性验证；原手机UI再作发布验收。同步query和stream两腿均须明确覆盖，不能以同源代码推断第二腿。

### C28-03 / P2：M4已增强，但迟到事件发生在B冻结之后

实际新测试顺序：A冻结并append，B观察9次后也freeze并append，之后才向A旧observer发迟到delta/body。它证明两个已冻结turn和Outbox基本隔离，不是“A冻结、B仍活动时A迟到”的竞争窗口；公开Handler双turn也未验。报告如实保留公开链未测是正确纪律。

补一个可控barrier：B活动但未freeze时向A旧observer发迟到事件，再结束B；断B计数仍9、A canonical字节/Outbox不变、独立turnId/sequence/sid、零原文。优先接真实Handler；至少用真实原边界observer验证活动窗口，再合并原生正样本独立审核SCT08，不追加无关模型/TTFT门。

### C28-04 / P2：全量日志有效，“fresh冻结完成”应分层

两个命令都是原target上的单模块test，未clean或新输出目录；ext日志明确main/test都Nothing to compile。保留845与641的全量运行证据，但它们不构成“全量重新编译”的fresh保证，也不覆盖各自4/7跳过门。

Runtime主源diff为空可支持当前新Runtime变更仅测试/回退后的代码等价，不代表六包全部依赖、A1、ext、启动器和实际平台均一致。只加测试不要求机械重打六包；如主源码和依赖字节无变可形成等价矩阵复用旧包，别谎称“新冻结”。最终相关生产变更后一次clean/新目录、真实exit/XML及必要外部门即可，无需现在再反复全量。

source-lock-rv26把legacy closure/platform007541ce列platform，但A1与实际backend来自integration角色，必须明确两者不同用途。当前Runtime HEAD已f8baaf7d，源锁仍966a570c：新增只是测试，但也应补签收时间与影响范围。UI commit加两个文件hash只覆盖该契约补丁，不能覆盖整棵dirty UI实际运行产物。角色清单应补A1源提交+内嵌hash、ext/runtime内嵌hash、gateway/launcher、UI实际patch范围或隔离构建树、backend真实artifact/source/database。不能用旧harness/legacy平台源替代这些角色。

### C28-05 / P1：尾句翻账对象错误

确认后停叶子失败链首先对应EVT-06/SCT-04；SCT-04还须精确Tool Span ERROR及Trace/Replay原判据。SCT-05仍需真实拒办/分类源，该场景不能代签。SCT-06还需真实结构化CANCELLED、确认等待及对应恢复判据，不能一次停叶测试通过即翻。82/4/7/1逐行按原判据回写。

## 3. 下一包的可执行顺序

1. 不先重启改开关。对当前根启动装配做不含业务数据的存在性取证：Bean/factory→实际Handler→外部确认→内部续接→聚合→冻结。用可控测试记录第一处capture/scope/context/失败候选丢失点。
2. 同步query与stream真实ExtHandler/原rail确定性链，开态根FAILED/同码/单Outbox，关态保持旧合同；若前述轻量编排已绿，继续上移装配层而非伪造另一个红。只在证实的装配/传递点修复。
3. 同批补原pending取消和M4活动B迟到，独立核对应案；不从话术合成取消、不改词表/T12/取消率。
4. 有生产变化后一次相关fresh/角色字节矩阵/新不可变制品，再原UI集中验普通与确认停机、取消、恢复、Replay；既有错误证据保留。
5. EVT06/SCT04、SCT06、SCT05分别判；继续M3/M5/M6/F，不把局部缺源变全局等待。

本次只读证据：docs/tests/observability/evidence/jiuwen-two-stage-review-1026/root-process.json；全量日志只读核验，不重复执行。端口/PID均为本次观察时刻，不是后续启停授权标识。
