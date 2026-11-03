# P03 BODY观察整改执行记录（1102）

> **1103总体复核（134之后，仅文档）**：总体进展、P01–P14余项、外包实际交付与需讨论方案，以[总体进展与遗留方案复核](Jiuwen-Java高码-总体进展与遗留方案复核-1103.md)为当前摘要。P02已到134，135完整旧/新同源fresh及必要S新依赖回归仍待执行，候选/native另门；外部半量已有代码及返工，尚未主线接收。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE。下方按日期保留的107暂停、早期待选型、外包“未施工/全部完成”等只描述历史时点，不能覆盖本摘要；本轮未改生产、未执行135或合并外包。

## 独立单元与七要素

- 问题ID：P03，先做原BODY的RETURN/THREW与完整capture来源子门；责任层为业务适配观察，不改资金准入或SDK生命周期。
- 来源：W 012767c5dd1d5c84a2fc25064437448e436099f2；A1 business-result当前源，Core ac367478、M38私有依赖闭包。P02 Runtime a1a609c1未打包/安装，本轮不得声称组合了该新Runtime。
- 可失败目标：真实BankTools进入后正常返回/抛出分别在同一原BODY记录附phase=RETURN/THREW；每次进入仍只有一条BODY行/一个计数。原返回对象、原RuntimeException/Error身份不变；缺来源仍UNKNOWN。完整capture的op/attempt必须等于生产registry原值，恢复后来自原snapshot而非测试自造身份。
- 直接回归：新增目标及既有Composition、FailureIsolation、RelayCleanup、PreEntryLifetime、capture snapshot；稳定后本A1实际默认clean test。只有源码变动触发该模块fresh，不重建六包或重跑未变M38。
- 原生准出：新A1须后续新冻结候选与原UI/HTTP完整门；组件不会签P03整体、C04或SCT06。
- 停止点：本明确子门完成后记实际缺口；嵌套进入前身份槽覆盖需准确真实负控和生命周期设计，不能只换栈便称支持所有嵌套。异线程无合法来源保持UNKNOWN，只有该线程自身真实Core确认才可提供身份。
- 允许范围：A1观察类、相关新目标测试；79/测试/00/P03记录与报告；自有D盘输出。upstream/Core不改、外部四文件不动，无共享M2/install/服务启动/历史输入。
- 可复用：M13记录失败隔离、M17进入后清理、M24进入前寿命子门。新增源后只做直接回归及A1 fresh；旧原生只绑定旧包。
- 资源：顺序复用自有P02私仓 D:/GitHub/closures/r37-p02-sdk-durability-1102/repository，只读依赖、构建不install；实际前后指纹记录。本轮无并发Maven写者。
- 阻塞：P02大选型仍待用户答复；P03完整嵌套与新候选原生仍OPEN，不把本单元视为完整方案。

## 设计及问题处理

开始只读核查时间：2026-11-02，阶段耗时仅按工具回执记录，不将此前无连续记录的间隔算CPU/测试。
单个ThreadLocal槽可被同线程嵌套before覆盖/after清理；该问题目前仅源码风险，尚未真实目标确证，不能称已修。合法当前路径的跨线程确认应在各自真实Core callback建立relay；禁止复制测试手填的Core onToolAttemptStart来冒正控。

## 三栏

生产问题修复：尚未实施。测试与证据补强：尚未执行。正式案净变化：0；85/2/6/1及AGT020 WAITING_SOURCE保持。

## 1102限定子门收官（前文“尚未”均为开工时点）

生产仅同一BODY行追加phase，源码5增2删，无准入/返回/异常对象变化。目标7/7F→直接六族26绿；完整A1默认clean355/0F/0E/0skip、actual0、227.463s。一次review 0C/1I/0M：P03-OBS-I01线程oracle自报选择期望，补原事件副本交换负控7/1F后修，最终六族clean26绿/actual0、34.691s。完整355绑定review前测试源；最终26绑定补强后测试源，生产main/5202私仓相同，按纯测试补强不再次完整跑。其他阶段22.595/30.907/19.203s分别在原result，无记录间隔/CPU/计费未知。

完整与最终87个Java/POM输入各自稳定；168个owned PID+birth结束重核均离场，5个PID复用未操作。24精选+INDEX、详细source/class SHA、两测试源SHA/原命令/exit见P03报告。源码/组件子门完成，无artifact/native/正式案变化。嵌套进入前风险尚未目标验证，不声称已修；完整P03仍OPEN。P02大选型仍待答复，未新增schema或迁移历史Task。

## 1103总体核对：当前仍缺的设计

限定phase/capture子门已完成，完整嵌套与合法异线程身份生命周期、新候选原生仍OPEN。单槽嵌套属于尚未目标证实的源码风险，先补真实入口/原事件负控和栈清理设计，不宣称已修。文中“P02大选型待答复”仅1102历史，Runtime Redis方案已经批准并实施至134，无需再次请示。当前本轮只更新文档，不施工P03。
