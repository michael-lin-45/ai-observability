# Jiuwen Java高码：R32收官与接力

日期：2026-10-27，Asia/Singapore。用户要求在最近的独立完整条目结束后停工，留待另一AGENT接力。本批已完成SCT-04，不启动Task3。

## 1. 当前正式状态

**94案：85 PASS、2 FAIL、6 NOT_RUN、1 SKIP。原16项已闭8、剩8。** 本批只将SCT-04由FAIL转PASS；P1是额外缺陷，不计入94。总体尚未关闭，F终局尚未执行。

| 剩余项 | 当前状态 | 接续门 |
|---|---|---|
| SCT-06 | FAIL | Task3真实Core checkpoint跨JVM、同一等待任务确认/取消恢复、结构化取消与不重复执行 |
| SCT-05 | FAIL | 真实拒办规则与分类来源；局部等源，不阻其他包 |
| SCT-03 | NOT_RUN | 目录ID与真实工具计数/耗时唯一owner，按原判据验页面 |
| EVT-10、EVT-12 | NOT_RUN | 源端Span/Meter两路owner、重复注册负控与五轮增量对账 |
| SCT-14、FE-11 | NOT_RUN | 可信产卡binding、点击漏斗、同数据双栈原UI |
| CAR-11 | NOT_RUN | 完整候选目录私有stage/扫描/升级差分/真实回退 |
| SCT-07 | SKIP | 维持原条件，不改判据 |
| F终局 | 未执行 | 最终适用fresh、独立审核、源码制品追溯、启停回退及94复算 |

当前权威入口：[00索引](../specs/observability/design/00-现行口径与作废条款索引-0922.md)、[79详设](../specs/observability/design/79-Jiuwen剩余九案收口-开发详细设计-1027.md)、[测试方案](../tests/observability/Jiuwen-Java高码-剩余九案收口-测试方案与用例-1027.md)、[分包计划](Jiuwen-Java高码-剩余九案-分包实施计划-1027.md)。历史R31/R32待办由各文件末尾实施断点及本批报告补正，不再从历史“唯一修点”重启定位。

## 2. 本批已交付，不重做

- Ext在原handler实例上装配默认ObservationProfile，保留显式关闭和hosted隔离；撤去c4手工置Span状态补丁。真实原轨query/stream按现有ordinal/Evidence得到ERROR。
- 已存在shadow改精确CAS，receipt-only变化有界重试；补写入者代次锚点，拒绝旧输入覆盖新输入。两类确定性交错RED均已GREEN，独立审核发现的问题已修。
- Runtime最终clean：866总数、0F/0E、4skip；Solution Ext最终clean：676总数、0F/0E、4skip。跳过项见报告，不算执行通过。
- 新六包独立只读release、生成式清单、实际fat jar冷SQLite通过；备份/发布脚本8/8。历史Outbox一致性重封存37事件，新原生封存8事件。
- 原手机UI确认停叶、普通停叶、余额成功对照和真实非流式query均验收；8输入事件各一条且SENT，等待轮保留。四trace精确Tool数量/状态/父链均通过；原Trace与Replay已取证，SCT-04签PASS。

详见[本批验收报告](../tests/observability/Jiuwen-Java高码-R32修复与SCT04原生验收-1027.md)及其精选JSON、Span oracle日志和截图。没有改主仓AI洞察、UI源文件或历史库账号。

## 3. 源锁与现场

| 角色 | 路径/提交 |
|---|---|
| W施工树 | `C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo`；本文件随最终文档提交，以git HEAD为准 |
| Core | `D:/GitHub/closures/bank-result-consumer-1019/core`，ac367478 |
| Runtime | `D:/GitHub/closures/bank-result-consumer-1019/runtime`，bceb4185 |
| Solution开发树 | `D:/GitHub/closures/bank-result-consumer-1019/solution`，8866746a1；另有他方示例WIP，必须保留 |
| Solution干净构建树 | `D:/GitHub/closures/r32/solution`，8866746a1 |
| 私有Maven仓库 | `D:/GitHub/closures/bank-result-consumer-1019/repository` |

以下路径相对W施工树：

- 当前六包及清单：`tmp/test/jiuwen-r32-repair-1027/release-r32/`。不要覆盖运行包，不从target边运行边重建。
- 当前数据/服务记录：`tmp/test/jiuwen-r32-repair-1027/native/`，先核`owned-processes.json`和命令行，再启停已确认的本批进程。
- 全量日志、RED/GREEN、原始响应、封存及进度：`tmp/test/jiuwen-r32-repair-1027/`。这是ignored证据，不保证随git克隆迁移；跨机器交接需另行安全转移。
- Solution原WIP备份：该目录下`preexisting-solution-wip.patch`，SHA256为`d27c4983f5b6e307ad0568cc1ef13bbd6f0c5605a6c1e7e7f9d10867934b6df5`。不reset/stash/提交此WIP。
- 新测试管理员凭据只在`native/admin.local.json`；签名部署配置及密钥也仅在ignored现场。不得打印或提交，历史账号不重置，现有ingest token不轮换。

停工前13口均已恢复：18099、18200–18205、18310、18478、9090、4317/4318、8765。运行新release与本批独立H2库；此为最后探活快照，接力后须重验就绪与产物身份，不能只凭端口OPEN认定配置正确。已有六角色启动器提供完整部署环境，避免另写复制密钥的单叶启动逻辑。

## 4. 明确未关闭的技术条目

1. 首次不存在shadow的跨实例原子创建仍沿用原逻辑；本次CAS修复只覆盖已存在shadow，不能宣称完整crash-safe执行。
2. 真实Core checkpoint跨JVM恢复，以及checkpoint未完成时立即下一输入的生产窗口，留Task3。测试夹具等待真实完成信号不等于生产问题已关闭。
3. 历史两条HTTP500与INVALID_INGEST_ACK须取原eventId、原内容复投及重启重读，分别定性；当前8条标准ACK成功不代关历史工单。ACK与OTLP分通道。
4. Trace根HTTP技术OK/业务缺源与Tool失败、Replay业务失败的展示差异保留核对；不以子Span或平台业务投影反写原Span。本批不扩签SCT-15。
5. SCT-05来源、SCT-03目录选择均为局部门，不升级为全局停工。

## 5. 可直接下发的短提示词

> 接续R32，从Task3开工。先读00、R32验收报告、79详设和剩余分包计划；SCT-04已签，94=85/2/6/1，不重做。源码R=bceb4185、S=8866746a1；核release-r32及native/owned-processes后使用现有窗口，勿覆盖运行包，保留Solution示例WIP与主仓AI洞察改动。优先实现并验证真实Core checkpoint跨JVM的同一等待任务确认/取消恢复：先RED，再最小修复，逐项验身份、结构化CANCELLED、Outbox回执及资金工具不重复执行，齐备才签SCT-06。首次shadow创建原子性、历史ACK/500同ID复投单列；M3/M5/CAR按独立门继续。同步详设、测试、源锁和账本；P1不计94，不用换sid代恢复，不凭少量成功或WRITE日志关闭竞态。

恢复环境或某局部门未就绪时，先定位本批首个退出原因；可以推进不依赖它的用例与模块，不反复重打六包替代诊断。总体交付仍以逐案证据和F终局为准。
