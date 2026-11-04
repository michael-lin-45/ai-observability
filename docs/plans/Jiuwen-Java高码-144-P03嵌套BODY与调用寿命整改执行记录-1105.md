# 144 P03 嵌套BODY与调用寿命整改执行记录

当前限定结论：源码、组件及当前银行合同PASS。最终审查后完整fresh394项零失败/错误/跳过、actual0；银行39项及六矩阵PASS。完整P03、新候选/native与资金未签，142 A/B待裁决。下文“进行中/执行中”为过程快照，以本段及最终报告为准。

## 独立单元与七要素

1. 问题ID：144，P03完整BODY的嵌套进入前、合法异线程与调用寿命直接子单元；既有phase、异常隔离等子门复用，不重做P02或143来源审计。
2. 责任层：W A1观察身份与Core调用边界适配。只观察原BankTools body，不改业务决定、确认、资金许可、返回值或原Throwable；不改Core/upstream、R/S生产及外包UI/gateway。
3. 当前源：W c57a988745f31ba233e895f60d05a4f5c75a3295；R1c5b80639645301553a811ff3ad3cf8c96f27b80、Sff114c92fdeff01f0fbd3de5fc6ff764718f884f、Coreac36747815034ea49af25e66f4887544a9be3696。依赖取141B私仓受控真实复制，冻结源及当前实际class/JAR首尾核验，不写原仓或默认M2。
4. 可失败判据：实际Core确认轨的outer before→inner真实执行→outer body，分别绑定原sid/call/op/attempt；缺relay子调用不能偷外层身份，包含同Session不同实际Core owner；嵌套失败与提前结束不漏旧身份。调用内显式携带观察Map到worker且等待其真实返回时可保原身份；调用结束后的旧Map不得给新执行铸造身份或计入原调用。RETURN/THREW/UNKNOWN及原结果/Throwable不变，记录器故障不改业务。
5. 直接回归：新真实Core嵌套/worker/lifetime目标，现存NativeBody相关旧族；稳定后完整A1同源fresh。若生产改变，按A1真实依赖补当前银行query/stream/取消及必要矩阵，逐门记录实际范围，不把目标绿扩签完整P03。
6. 原生准出：本单元停在源码/组件及按影响确定的银行合同。新完整候选及原生仍须后续独立绑定源/加载/身份，不借141/142旧manifest/native；不在本单元启动资金或旧pending。
7. 停止点：实际负控/正控、必要最小修复及同源验证报告。完整P03/native、142用户等待协议A/B、资金和正式案不因此关闭；正式94及AGT-020不变。

## 设计与风险

现有NativeBodyObservation为单ThreadLocal relay：新relay先clear，body取走后finally再次全clear，ObservedConfirmationRail.after亦全clear；这可能覆盖或删除尚未进入body的外层relay。尚未拿新目标证实，先写能判红用例，不把源码风险当已修缺陷。

仅改成栈不充分：缺relay的内层body可能消费仍live的外层。拟在目标证实后采用owner/真实Core执行边界匹配，再保存嵌套未消费项；候选匹配项包括真实owner引用、invocation/ordinal、当前实际Session与所钉Core的railed执行层级及body调用位置。直接函数调用或before阶段不能仅凭相同Session消费relay；无法证明归属时UNKNOWN，不新增Core钩子或猜测。

Core实际invokeTool通过SessionContextHolder绑定真实Session，railedExecuteSingleToolCall/railedExecuteStreamSingleToolCall发布真实ordinal并在finally清除attempt钩子。它们只作为本轮源锁的只读证据；需用真实执行测试核方法/层级适用性，不能凭名字宣称可用。所有身份读取异常须被观察层吞并且不改变原执行。后续Core变化需重新验证此适配，不承诺任意上游版本。

显式异线程范围只限原观察调用仍active、内部Map对象由该调用传给worker并等到原BankTools返回的情况。没有来源的新worker仍UNKNOWN，不用InheritableThreadLocal或线程池残留推断来源；调用已结束的Map不再是当前观察能力。若真实现有源无法证明某种owner，不以换栈/丢断言补绿，记录缺口后保持UNKNOWN。

## 候选目标与准出

- 144-B01：两次真实Core确认，外层before后触发内层完整调用，两个原body各一次、身份各自匹配。
- 144-B02：内层没有确认relay，含不同Session和同Session不同ctx；内层UNKNOWN，外层原身份不被偷用或清除。
- 144-B03：内层before/after失败或body异常，原返回/异常语义守恒，外层及后续调用无残留污染。
- 144-B04：真实Core原观察调用内worker执行原BankTools，父调用等待结果，原身份及真实body线程可独立核对。
- 144-B05：父调用已结束后复用旧观察Map，无陈旧身份或原调用计数；独立的新worker缺relay仍UNKNOWN。
- 144-B06：现有phase、锚定、失败隔离、清退和capture身份负控回归；首跑绿合法，失败原件保留，不拼Full。

fixture仅注入嵌套/故障、计数和核原件，确认由原ConfirmationRail处理明确测试输入，不mock确认或资金许可。新用例不计正式94；JUnit方法数以实际XML为准。

## 文件、资源与准备

允许W的NativeBodyObservation、ObservedConfirmationRail及其BODY测试、144计划/测试报告/精选和00/79指针；不暂存用户规则/.cursor/.gitattributes/模型配置及外包未提交文件。新自有构建根C:/Jiuwen/builds/p03-144-1105，源码快照/私仓/target/temp create-only；D空闲约1.9 GB、C约12.3 GB，使用C盘避免复制和输出耗尽D，不清理旧候选/DB。模块实际POM没有参数化输出目录，快照内用native target及clean test，不传无效-D构建目录。

本单元可独立于142选型推进；新大方案/必要来源缺口才对齐。无并行Agent/worktree、无远端push、无自动合并。定位/文档未连续计时，后续命令分别记录实际墙钟/exit；CPU/计费未知。

## 目标与直接回归实际回执

首个7项真实Core目标actual1、6F/0E/0SKIP，旧源码快照及私仓/原仓首尾稳定；外层丢失、缺relay偷用、结束后旧Map计数及线程位置覆盖分别保留原XML，6项失败不等于6个缺陷。修复后同7项actual0。再补同Session不同owner正控、before直接函数调用负控及包装器先读参后真body正控，现六族相关clean33项0F/E/SKIP、actual0。三新增项首跑绿不造RED。

最小修复为：保留未消费的owner relay，但消费必须匹配当前实际Core body位置、执行层级、Session引用及真实owner的invocation/ordinal/lifetime；裸函数或before阶段不借身份，after只清自己owner。观察Map在原调用finally封闭并同锁排除晚到读；合法调用内worker可携私有观察能力，记录真实source/body线程编号。不用InheritableThreadLocal，不改Core字段或业务结果/许可。

完整A1同源fresh进行中，不预签；生产及测试输入期间保持不动。随后新A1闭包按原SDK query/stream/取消及六矩阵核对，R/S/Core未变门复用。新候选/native/完整P03与资金仍未签。

## 完整fresh与制品差异核对

完整A1 clean install实际0/387.844秒，48 XML共394项，0F/E/SKIP；sourceStable、原私仓稳定且自有资源离场，写入仅本轮C私仓的A1坐标。当前银行clean test39项通过，六矩阵执行中。

初始限定类差分探针actual1拦下两个额外装配类变化，随后独立javap及常量池核对：6个观察行为相关类变化（含新增CoreSite），两个装配类仅patt数字temp调试变量名不同，源码归一化一致、常量池其余项/类体字节一致，变动项不用于String/Class常量；其他类字节相同。旧源码Git LF与本轮工作副本CRLF差异保留，不把二者SHA写成一致；无POM语义变化。详细差分和Source/Class/JAR绑定原件位于C:/Jiuwen/builds/p03-144-1105/evidence。


## 收尾审查与必要复跑理由

银行39项及六矩阵均PASS，完整驱动actual0，716.984秒，自有资源全部离场；源/依赖/驱动/辅助及probe首尾稳定。银行source/target/classes的72个main类逐字节与已安装A1 JAR一致，未把私仓JAR存在当作进程加载证明，实际加载来源另核ready证据。

故障用例原先只核内层body零次及owner钩子清除，未独立计数before/after注入回调。尝试从该方法XML取两个异常marker，before marker未出现（after异常可覆盖前异常输出），该辅助检查actual1，不能用整份日志其他同名marker补证明。现仅给此方法两个注入回调加独立AtomicInteger及各一次断言，生产未改；最终完整fresh clean test在全新final-reviewed-a1快照重跑，禁止只用旧Full加新目标拼签。不install、不替换银行已经验证的JAR。银行所选6测试类和全部生产/资源/POM未变；全量输入差异仅未选中的NativeBodyNestedOwnershipTest，复用银行门需另核main类、所选测试class及源/依赖一致。


## 最终回执与停止点

最终完整A1 clean test actual0，514.625秒，48 XML共394项、0F/E/SKIP；sourceStable、原私仓稳定，本轮私仓零变化，全部自有资源离场。完整当前生产及测试输入独立通过，不拼前次Full。银行所选六测试族及其15个class文件、72个生产class均与最终fresh字节一致；全源码差异仅未选中的Nested测试独立计数断言，因此复用本轮银行39及六矩阵，不复用旧候选结果。

报告：docs/tests/observability/Jiuwen-Java高码-P03嵌套BODY与调用寿命整改报告-1105.md；精选证据：evidence/jiuwen-p03-body-144-1105。当前独立单元收官，下一单元沿P03原规定的新候选/native准出定点接续；旧snapshot当前attempt=1不外推after投影，也不把该范围声明另造为强制门；142仍等待明确A/B，资金NOT_RUN，不发旧pending。P04/P11/P12及143缺来源保持各自未闭状态。

收尾证据封存：原始RED XML自带断言/日志尾空白使staged diff检查actual2。未修剪或改写原件，精选XML改gzip原字节封存并核解压SHA，扫描仍包含两份未压缩原件；随后重跑交付文件检查。原有R64指标列说明的一处秘密扫描误报已核与HEAD原行相同，本次精确豁免单独记录，不修改历史正文。
