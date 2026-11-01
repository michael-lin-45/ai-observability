# P02 SDK投递与耐久整改执行记录（1102）

## 独立单元及边界

- 问题ID：P02，沿用R37移交§2；责任层为Runtime框架适配，SDK原行为同版本对照另记，未归因模型或银行业务。
- 来源：W `a5db847`（含P01收官与证据）；Runtime `D:/GitHub/closures/r37-sp-runtime-1030`、分支 `codex/r37-sp-restricted-recovery`、HEAD `1f061d293fb8be80588cdb0eba21eb216c9f0bf8`，现场clean。P01原M38制品仍只读，不把本次新Runtime源码套给它。
- 当前依赖：POM A2A SDK `1.0.0.Final`、Runtime `0.1.3`、JDK17；精确SDK server-common原jar与javap原件在主线 `tmp/test/p02-1102/`。构建输入以实际私仓与命令清单为准，不写默认M2或M38冻结私仓。
- 本首单元目标：先完成enqueue之前、SDK终态持久化之前、持久化后分发故障、历史WORKING的准确矩阵及真实目标复现。可失败判据是同Task的原SDK结果、原持久状态和结算顺序，而非queue=0、内存get绿或fixture自行HOLD。
- 直接回归：A2AAgentExecutor的query/stream及现有cancel补偿、A2AStreamSettlementOrderTest、ResilientMainEventBusProcessor与真实事件处理；只按实际缺口新增精确目标。不先跑全Runtime或六SUT。
- 原生准出：组件不能代原公开HTTP/Redis/Root事实及SCT06门；源/依赖变化后的最终fresh与后续新候选按原合同执行，M38结果只绑定原包。
- 停止点：先闭最小明确子门；新的持久化所有权/重放协议等大选择必须另对齐。历史WORKING只读分类，不暗含迁移/删除/强写Task或发历史输入许可。
- 允许文件/资源：主线79/测试/00/P02记录；Runtime本单元相关类及新测试（不动demo/upstream快照）；自有输出、D盘私有仓和临时目录。外部四文件不动，无额外Agent、无未知进程清理。
- 可复用：M28已闭的两个冻结结算窗和P01 N01–N05，不重开。必要扩测触发只认生产/依赖变动、真实失败、未排除风险或原门。
- 阻塞：历史迁移不在已授权范围；持久化前故障当前只有源码链与同版SDK字节码证据，尚无本轮真实目标RED，不先称已修。

## 已查明的精确链

Runtime `A2AAgentExecutor.executeAdmitted`先submit/startWork，再装RootInputInvocation.defer；当前accept在原AgentEmitter终态方法返回后、SDK实际TaskStore持久化前。SDK `MainEventBusProcessor.processEvent`先updateTaskStore，成功才分发原事件，存储异常改为InternalError分发，回调得到的也是该InternalError，最终释放MainQueue信号量。因此queue空或onEventProcessed任意事件都不是原终态耐久证明。`WriteThrottlingTaskStore.save`先放latest内存缓存，再调用delegate；失败时内存get也可能不代表Redis。

已有取消入队失败专用补偿使用同授权queue上的新AgentEmitter，不新增TaskStore写者；不能直接认为FAILED/COMPLETED/WAITING等其它入队失败也已被覆盖。下一先精确复现这一最小差异，是否需要生产改动由真实结果决定。

## 三栏状态

- 生产问题修复：Runtime缓存子门已修，commit a1a609c1；通用SDK耐久仍FAIL-OPEN。
- 测试与证据补强：最终五族fresh30/0F/0E/0skip；同加载class的SDK/Redis健康0、故障3。
- 正式案净变化：0；P02 OPEN，正式94沿用本轮已复算85/2/6/1。

2026-11-02 首目标原件：同M38原SDK/生产processor/WriteThrottlingTaskStore/自有Redis，healthy-second Java actual0；reject-terminal-first Java actual3、外层PowerShell工具exit1。真实原Task仍WORKING，缓存FAILED，client InternalError，原terminal save尝试1，Redis原字节首尾相同，fixture补终态/重投均0。不是已修复。healthy-first Java原目标0，但驱动在Windows Redis SHUTDOWN断连reset处exit1，未作健康签收；修驱动只接受reset后仍核持有进程实际退出，再新目录重跑健康通过，旧失败不覆盖。

新增最小子门：P02缓存假终态。目标是delegate save抛错时不把失败写入的terminal/interrupted候选留在latest，不让TaskStateProvider假报final或list悄悄flush该失败终态；保留先前合法coalesced状态，不能回退并发的新值。这是原write-through合同的小修，不引入重试/新SDK状态写者或历史迁移。先在现有WriteThrottlingTaskStoreTest补故障与并发负控，观察RED，再最小修；直接回归原cache/CAS/cleanup相关测试，稳定后本模块同源fresh。更早耐久投递本体仍OPEN，缓存修复不代其闭合。

Runtime已经是独立linked worktree，沿用本分支，不新建主线工作树。默认target是可重建开发输出，当前无进程从该target运行，M38制品/编译闭包均在独立冻结目录；本次只用新私仓和D盘temp，不把默认target结果冒冻结候选。

缓存子门首轮目标：14方法/4F/0E/0skip、Maven actual1、67.097s，sourceStable=true，原XML已独立保存。生产未改前已复现，新增并发覆盖首跑绿合法。

方案纠偏（写生产前）：上段“恢复先前coalesced值”作为草案作废。save抛错也可能是“后端已写成功、回执丢失”，恢复旧Working缓存会遮蔽真实终态。最小方案改为仅撤销本次失败候选的cache项并使下一次写重新到期，后续get从原delegate读取；不回滚backend、不重试终态、不动并发更新的新项。故障期间未耐久partial artifacts不承诺守恒，原异常继续原样传播。增加写已应用后抛错的独立读取负控及失败后下次写不得沿旧节流时间跳过的负控；成功路径原artifact合并/节流合同不变。

缓存修复目标16/0F/0E/0skip、actual0、38.874s；第一相关fresh含五族29/0F/0E/0skip、actual0、80.855s，源首尾一致。独立只读review一次：0C/1I/0M。P02-CACHE-I01为并发list先抓到临时terminal、原save失败撤销后list仍会再写；正在加入确定性交错RED，不以29绿覆盖该缺口，修后重新同范围fresh。小修选择list仅flush可节流非关键状态，critical从不合法coalesced，因此不准list重投；不引入全局锁或新写者。无二次review，Important按单pass修验。

最终缓存回执：P02-CACHE-I01真实17方法1F/actual1/27.197s后，list只flush非关键状态；最终同范围clean30/0F/0E/0skip、actual0、28.052s。当前SDK/Redis组件显式加载该class，healthy Java0/driver0；故障Java3/driver3（外层PowerShell1），cache与Redis均WORKING，原终态保存尝试1、无fixture重投；完整P02不签绿。全部自有Redis实际exit0。Runtime两文件提交a1a609c1cd322c16a1e44cfb509878258526eb2d，编译源与提交Git blob仅行尾归一化差异，原raw双SHA分列。

已完成缓存源码/组件单元，不package或激活新版本。下一79§11.30.90为新的耐久恢复权威选型（待选择），不擅自加日志schema或迁移历史WORKING；可继续P03等不依赖该选择的只读细化。完整原件根D:/GitHub/closures/r37-p02-sdk-durability-1102，精选INDEX已提升。
