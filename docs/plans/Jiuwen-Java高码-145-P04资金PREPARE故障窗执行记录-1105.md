# 145 P04资金PREPARE真实故障窗

当前规则2026-11-05.r2。问题为R37-T04/P04中尚未被CONSUME两窗覆盖的PREPARE运输失败；W基线26b8ef7，R1c5b8063/Sff114c92/Coreac367478不变，复用144已合格完整A1/私仓，核实际class/JAR/源/hash后使用，不因Python覆盖补强重建A1。责任为测试/证据，先不改生产。

可失败判据：原SDK初始输入触发原BankMoneyExecutionPolicy.waiting→原Store.PREPARE；仅money专用连接经TCP代理。before未转发且无许可；after权威EVAL ACK1已到代理、客户端丢reply，留下原PREPARED/TTL=-1，不能称CONSUMED/成功。两窗query/stream都必须原Task FAILED、BANK_MONEY_STORE_UNAVAILABLE/retryable=false、恰一失败事实、无业务成功操作、同实例健康计数body0；网络恢复后原终态Task不能重开或修改许可。健康对照原初始等待后明确测试确认，许可CONSUMED及原body1。

先固定P04差分：旧PGA并发/CONSUMED重启和PG-B崩溃门、R36-MF01至07、R37读断连/CONSUME写两窗保留各自历史范围；不重开它们、不拿它们签新候选。PREPARE运输双窗尚缺。Root统一库失联/联合崩溃、新候选/native及SCT06仍OPEN，142来源A/B仍待裁决。

允许修改test/observability下money写代理与对应测试、新PREPARE HTTP驱动/目标及本记录/报告/00/79/总用例。只启本轮独占Redis/叶测试JVM/代理，不启现役或完整原生。输出C:/Jiuwen/builds/p04-145-1105，依赖C:/Jiuwen/builds/p03-144-1105/repository只读，模块final-reviewed-a1来源绑定；不install、不写默认M2或原私仓。现测C空闲9.23 GB、D1.76 GB，不清理旧数据。

fixture只注真实transport断连、独立计数和读原件，不伪造ACK/判决/许可。代理在专属连接先真实PING健康，再按本轮sid仅拦实际PREPARE；绑定由原wire观测、再与SDK Task/sid及权威记录对照，不能把wire身份冒独立registry快照。脚本严格抽自实际Java文本块。

直接回归为代理全部旧负控+新PREPARE负控、当前SDK query/stream四故障及健康。无Java生产/依赖变化则复用144完整fresh，fresh javac原Java HTTP fixture并核加载；不无理由重跑394或六矩阵。收官停源码/测试组件与当前owned叶合同，完整候选/native/真实资金/正式94不签。正式85/2/6/1及AGT020 WAITING_SOURCE不变，无Agent/worktree/push/自动合并。


## 实际回执与停止点

代理相关26项actual0/3.094秒；完整PREPARE五案actual0/156.812秒，四故障单FAILED/body0，before无许可、after原PREPARED永久保留，健康确认body1/CONSUMED。Java源/class/8399私仓文件首尾稳定，复用144资格，不新增A1 full/install。

独立冷审计首轮actual1为误读SDK Gson外层task，未算产品失败；第一副本单独退出值未留不补猜，末核其PID9124不存在。按实际封装修正后另建v2五副本，DB/WAL/SHM事件bytes、AOF许可与SDK原Task冷读全部通过，原件SHA守恒、原/副本资源离场。受控Redis/JVM stop实际1分账，不冒自然0。

最终报告为docs/tests/observability/Jiuwen-Java高码-P04资金PREPARE故障窗报告-1105.md，精选evidence/jiuwen-p04-prepare-145-1105。145仅测试与证据补强收官，生产修复0/正式净变化0；P04 Root统一库失联/联合故障、新候选/native及142来源A/B/资金仍未闭。用户规则/.cursor/配置/外包改动保留不暂存，不推远端。
