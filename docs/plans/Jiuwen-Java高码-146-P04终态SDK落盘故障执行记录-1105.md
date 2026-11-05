# 146 P04终态SDK落盘故障

规则2026-11-05.r2；基线W567f3b3，R1c5b8063/Sff114c92/Coreac367478，原用户改动不暂存。M18输入前失联、M28选定八窗、M29双Root/三崩溃均已闭原组件门，不重做。本轮只补M28明确排除的早期SDK终态持久化窗，不替142选择A/B。

责任为测试载体/证据。真实SDK终态队列已封存FAILED后，对原SdkTerminalFencedTaskStore.WRITE的RuntimeRedisClient.eval注入before（不调原EVAL）或after（原EVAL真实返回成功再丢ACK）；不mock准入/结果、不写SDKTask或journal代恢复。原Root/叶/SQLite/Redis/SDK/TerminalDeliveryPipeline均生产实现，确定性模型桩；初始正常等待后停本案叶，新明确测试确认只用于触发真实REMOTE失败，资金body必须0，原PREPARED不变。

可失败判据：before故障期间原Task不得冒FAILED已持久化，必须有同task/sid/input/generation的生产封存FAILED及工作/诊断，不能只有孤儿WORKING；after须独立读原Task确已FAILED，ACK丢失不冒未写。解除注入只允许原SDK/生产恢复loop重放封存终态，最终原Task FAILED、原journal ACKNOWLEDGED且同source/event/digest，body0、PREPARED/原WAITING守恒，不需要新业务输入。HTTP超时/断流仅诊断，不当取消/完成/回滚。健康对照不注故障且同真实远端失败；query/stream两窗加健康共五案。

允许mainline BankJointRecoveryProcess测试载体、新Python驱动/判据测试及本记录/报告/00/79/总用例；生产A1/R/S/Core不改。新载体fresh javac到C:/Jiuwen/builds/p04-146-1105，CP复用144合格A1/私仓，72生产类/源/依赖首尾核；不install、无效构建目录参数或默认M2写入。只启自有Redis/Root/叶，固定独占数据与随机监听，无新Agent/worktree/原生/旧pending/远端push。

设计分档4：原SDK写者及生产private journal不变，fixture仅拦真实I/O/计数/原件。必要回归为新早期故障+健康、直接判据负控及默认关闭保证。纯测试载体改变不重复394或六矩阵；当前候选/原生和正式94不由本轮关闭，Root统一Redis/Core部署边界仍单独核原候选。停止点为五案及来源/加载/退出/冷回读报告；生产问题若出现按真实层归因，不放宽状态门。


## 实际回执与问题跟踪

前三首目标actual1分别为SDK JsonUtil包名、旧加载检查器不允许144合格复用目录、漏原callback-loopback JVM参数。首wrapper还尝试重复创建actual-exit文件，旧真实exit未覆盖。修为确切API/限定类源与原配置，且必须正常等待后按原Task显式arm，避免初始错误冒目标。首before-query随后actual0；加强私有marker/checksum/类型后完整五案独立actual0/295.047秒，单元6实际0/0.344秒，五冷副本审计0/5.766秒；不拼早期目标。生产源码/72类/8399私仓稳定。

SDK耐久恢复五案PASS；146-SDK-02/04的客户端stream实际WORKING/部分帧后EOF、无终态，仍FAIL-OPEN。query故障-32603作诊断，healthy-query客户端FAILED。后台恢复不能代客户端交付，不能因总driver0抹掉该缺口。

最终报告《P04终态SDK落盘故障报告-1105》及evidence/jiuwen-p04-sdk-write-146-1105。下一唯一施工点为两故障stream的SDK错误传播/响应关闭顺序；旧M18/M28/M29、145及144已闭范围不重做。142 A/B、候选/native/资金及正式94均不改签，无生产补丁、install或远端push。
