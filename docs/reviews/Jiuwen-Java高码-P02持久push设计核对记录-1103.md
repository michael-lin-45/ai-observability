# P02 持久push设计核对记录（118，1103）

本单元为设计与用例交付，状态待完整评审。主人本轮明确选择复用Runtime Redis，选择不扩为新协议、原子能力及参数profile已批准。未启动新Agent或并行实现；按本轮不新增Agent边界，由当前主线自行核对来源与合同，不冒称独立评审已通过。

## 1. 来源与只读核验

W为D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101，codex/jiuwen-mainline-1101，起点e052276b9edddc9c3541b90b9b2f9394e41f8ab5。R为D:/GitHub/closures/r37-sp-runtime-1030的72c34f9d34b549a47e2797deb51fa5d3574da196；S e56c9daed9160c9903d71fbaaa962afb823af15b；Core ac36747815034ea49af25e66f4887544a9be3696。本轮R/S/Core只读，开始均clean。用户AGENTS.md预存修改保留，不暂存、不纳入本次文档检查范围。

开工状态、javap实际argv/exit及制品SHA，和明确标识为摘录的时序原件索引，入库于[118来源证据](../tests/observability/evidence/r37-p02-push-design-1103/source-provenance.json)及同目录start-heads.json、sdk-order-excerpt.txt。完整javap原件在W/tmp/test/p02-push-design-118-1103/sdk-processor-javap.txt；本次是新的只读检查，不补造117历史测试取证。

实际SDK jar为本线私仓a2a-java-sdk-server-common的1.0.0.Final，SHA256如下，不凭版本号猜时序：

```text
4f59299ae0cdc047b01aa734d9fae830b8f2e1f6a875a3e84837daad47f829d1
```

实际只读命令（argv和Windows路径原样另存JSON），真实exit0；未运行javac/Maven或启动JVM业务服务：

```powershell
& 'C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/javap.exe' -p -c -classpath 'D:/GitHub/closures/r37-p02-sdk-durability-1102/repository/org/a2aproject/sdk/a2a-java-sdk-server-common/1.0.0.Final/a2a-java-sdk-server-common-1.0.0.Final.jar' org.a2aproject.sdk.server.events.MainEventBusProcessor
```

processEvent实际bytecode顺序为61 updateTaskStore、246 sendPushNotification、373 onEventProcessed（异常路径另有437回调）。结合本版Runtime的createEventProcessor回调及默认同步路径，sender不能在调用内等后续ACK。TerminalDeliveryRecoveryDispatcher当前noop push不提供网络恢复；TerminalDeliveryCommitVerifier.verifyAndAcknowledge会写ACK，不得让新push worker把它当纯读接口。RuntimeRedisClient的eval、scanPage、guardClose是可选能力，复用实例不等于所有实现已支持；新模式必须明确校验。

## 2. 设计核对发现与处置

| 发现 | 设计处置 | 当前状态 |
| --- | --- | --- |
| sender同步等ACK会与SDK后续回调互锁 | 非阻塞候选登记，托管worker只读确认源 | 设计已写，生产未实现 |
| Task写入后、sender调用前可崩溃；只持久配置不覆盖 | 配置先于body，独立有限分页发现已ACK终态 | 设计已写，生产未实现 |
| 普通Redis去重会把RECEIVED假签接纳 | 真实Root shadow CAS内APPLIED/dispatch-needed/pin，导出回执确认后才ACK | 设计已写，原子能力未实现 |
| CAS后调度前崩溃，现有已COMPLETED成员不会再submit | APPLIED原件重复/启动恢复调度，真正Core claim仍控制body | 设计已写，生产未实现 |
| shadow删除/TTL可丢接纳证明；单task配额不能保证realm上限 | copy-before-delete及所有写路径保留pin；realm原子票据与保守跨键读回 | 必须在施工计划盘点实际全部写者，当前不签可施工 |
| 新握手可能错误覆盖旧业务MAC合同 | 传输认证与业务投影分离，显式双方启用，旧Task控制结论不暗改 | 新wire/profile为待批准建议 |
| 历史35绿/SDK ACK会被扩大为可靠交付 | 117 actual1和两个FAIL-OPEN保留，44族全NOT_RUN | 证据边界保留 |

设计建议明确新wire字段、HMAC输入编码、重复/未知提交、身份/配额/保留、域隔离与关闭顺序。没有把单键CAS推广为跨slot事务，没有把Root业务完成当回执来源，没有以fixture构造许可/接纳证明。参数为评审样例，不冒称已经批准SLA。后续具体Java签名和逐文件写者盘点属于批准后施工计划；若无法保证pin或必须改变原子/wire边界，应回改设计，不得降实现凑绿。

## 3. 本轮交付和未执行项

[独立开发设计](../specs/observability/design/79-P02持久push投递-开发设计-1103.md)与[测试方案与用例](../tests/observability/Jiuwen-Java高码-P02持久push投递-测试方案与用例-1103.md)配套，B118-001至044按实际文本核为44个唯一连续设计族，各族NOT_RUN。显式分支后续分别展开；不算44次测试、44个修复或44个新增正式案。79主件§11.30.118、测试主件§39.118、00索引§1/2/3/5/6、P02进度与两份交接同步。

| 生产问题修复 | 测试与证据补强 | 正式案净变化 |
| --- | --- | --- |
| 0；Runtime/Solution/Core均只读 | 设计、44个未执行用例族及本版SDK只读时序来源；不称产品测试PASS | 0；85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE |

117自动原发送子门PASS、503恢复/Leaf重启两子门FAIL-OPEN及三场actual1原样保留。118产品测试/新候选/native为NOT_RUN，未新增本单元产品FAIL或将未实施项签PASS；历史SKIP不改。未install、未写默认M2或外部R107缓存、未触现役资源/旧pending、未激活/修改旧M38 manifest、未推远端。P01只复用原M38候选/配置/输入。

## 4. 文档准出与耗时

文档检查限定为实际编号/链接、表格列数、秘密扫描和本包diff检查；不运行Maven/网络/native。00索引的一个既有Dify历史赋值沿用117精确单项豁免及指纹，不增通配豁免，文件见118来源证据同目录secret-scan-waivers.tsv；用户AGENTS不在本包扫描/暂存范围。

首轮文档检查：默认table_pipe_audit真实exit0、零真缺陷、1.576秒；本包13文件secret_scan真实exit0、零未豁免，既有精确单条命中豁免一次、异常0、2.132秒；限定git diff --check真实exit0、0.413秒。44族编号连续唯一、各NOT_RUN，新文档链接存在，实际SDK jar SHA与只读来源一致。完整argv、实际exit及耗时见[文档检查原件](../tests/observability/evidence/r37-p02-push-design-1103/documentation-checks.json)，该记录是本段补记前的首轮，不能冒称已扫描其自身。

补本段及检查原件入库后，提交前对最终14文件做限定复核；末次自查又明确deliveryId完整元组包含agent/owner/route/epoch，并补B118-022身份冲突判据，因此对这些最终文档再复核，真实回执保存在W/tmp/test/p02-push-design-118-1103/post-identity-documentation-checks.json；此前final-documentation-checks.json及原日志保留不覆盖。重验理由为文档合同/检查元数据变化，无生产源/依赖变化，不重复产品测试。结束前只读核对W/R/S/Core HEAD均同起点，R/S/Core仍clean、用户AGENTS字节SHA未变、暂存区原为空。最终提交SHA以Git回执为准，不在正文自引用。只读定位及设计过程没有逐段计时，实际耗时未知；不猜CPU/计费。javap exit0为只读工具成功，不是产品测试结果。

唯一下一步：请评审118完整设计，尤其Root原子保留能力、新握手及参数profile。通过后才细化接口/分步施工计划；不重复询问已选Redis方向，也不自动启动生产施工或新Agent。停止依据为AGENTS§1与117既定“设计对齐后再施工”的接续边界。
