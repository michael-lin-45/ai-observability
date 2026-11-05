# 147 P04故障SSE诊断交付

规则2026-11-05.r2，W a897f390，R基线1c5b80639645301553a811ff3ad3cf8c96f27b80，Sff114c92/Coreac367478不改。146的SDK耐久恢复资格及原五案保留，两个故障stream客户面FAIL-OPEN；只修Runtime A2aJsonRpcController桥接层错误传播，不改Core/SDK/Source140/142新协议/Task/许可，也不接管外包gateway/UI。

可失败判据：已开始的SSE在publisher onError或subscribe同步throw时，连接可写则最后恰一既有jsonrpc事件承载同原request id的标准-32603诊断，message固定Internal error，不透出异常文本、Task FAILED/CANCELLED或资金结论。原已交付成功帧原样且有序，正常onComplete不加error；重复/竞态/迟到信号不追加第二终态。断连无法写入时只诊断和本响应资源清理，不声称错误帧送达或取消业务。超时/EOF不用于完成/回滚。

根因定点：146原日志SDK DefaultRequestHandler已onError，Runtime subscriber却只completeWithError；Spring在HTTP响应已提交后不能靠它给SSE补错误帧。按find-docs查询Spring7.0.5官方文档（最邻近可取版本），本轮实际7.0.8类以私仓及运行核验为准，不升级。官方说明IOException由容器收尾，应用不额外completeWithError；保持不可写连接限制。

责任层Runtime HTTP/SSE适配，允许R的A2aJsonRpcController及直接目标测试，W147计划/报告/00/79/总用例、146驱动仅加精确wire断言所需变化；R/S/Core源码HEAD/状态先核，R本次自有局部变更独占。新构建C:/Jiuwen/builds/p04-147-1105，create-only源码快照和父144私仓真实复制到新私仓；不写父仓或默认M2、不传无效构建目录。R实际POM默认target，目标/相关及最终必要fresh写新快照；涉及实际Jar装载须合格后写本轮私仓App制品再用146真实五案核同源加载/钱/Core及冷读，不冒旧Full+新定向绿。旧M18/M28/M29及144/145无关门不为凑数重跑。

先桥接层可判红HTTP测试，再最小修复；必要相关回归为controller/协议/SSE/原SDK队列、最终同源所需reactor fresh及当前银行两故障stream/健康/query五案。依赖变化仅App，S/Core原资格按实际hash复用，不新候选或原生。停止点为源码/组件及当前银行故障合同报告，正式94/AGT020和142 A/B、资金门不转签。无新Agent/worktree、远端push/自动合并/旧pending/数据迁移；用户规则与配置/外包改动不暂存。耗时按实际命令墙钟，定位/CPU/计费未知。


## 目标与直接回归过程

原5目标4F/0E/0skip、actual1/126.109秒，正常完成对照PASS。修复只在SSE桥接输出标准诊断帧，保SDK类型错误码（未知/内部错误-32603，其他既有A2A码不丢）；固定对外消息，不透异常正文/data。新typed用例第一编译因TaskNotFoundError实际双参构造不符失败，已据编译器/现有API修正；随后66相关中65PASS、数字ID断言1F（原协议将7表为7.0，数值及JSON类型相同），未算新生产故障，改按数值+JSON类型严核，不弱化string/number区分。更大数字精度非本轮准出。新增双线程onError竞争负控，最终7目标随最终fresh全量验证，不拼65绿签新源。

本次正式组件fresh选App实际POM整模块clean package，直接使用已合格且源码未变的Spec/Common私仓JAR；不为App局部修改重跑Spec/Common整模块。新App实际JAR完整通过后仅install-file写新私仓App坐标，不写未变Spec/Common，保证银行使用的闭包等于该App构建输入。由于App闭包真实变化且SSE桥接同时用于正常/失败/取消，必须用新App跑146五案、银行39及完整六矩阵；旧结果只作对照，不拼签。所有构建用新源码快照/native target，不沿用开发输出。


## 审查纠正与最终Full重跑理由

独立当前编译类计数探针实测local onNext request/serialization失败后响应subscription.cancel=0，暴露本次修复引入的清理遗漏。第一探针wrapper因编译/运行共用actual-exit路径而报create-only冲突，原stdout保留；另目录重跑实际exit1、cancel=0，才作有效RED。不以日志自述替代计数，也不把Flow响应清理当业务CancelTask。已补原清理到本地异常finally并增加第8个目标。

因此受控终止已知不可用于最终签收的改前App Full：只终止经父Python/命令行/PID+birth证明归属的Maven JVM，保留监督者回收其已记录子孙，actual1/824.438秒、无资源遗留，不能拼签。部分XML931中另1F/1E是命令漏传既有jiuwen.config.unsupported.redis.executable负控实物，非新SSE生产故障也不归咎中止；最终重跑补实际旧Redis二进制，仍复用Runtime Redis正控，不换存储方案。

最终源8目标稳定后，在全新final-runtime-v2按App实际POM完整clean package，不沿用旧Full/旧target；其后才安装新App和真实银行回归。原Full、设施失败和资源探针均留原件，最终必须独立全绿（原JDK17条件skip逐项保留）。


运行绑定补充：W测试载体ready清单增加实际A2aJsonRpcController类，以JAR/类SHA加请求wire证明加载新桥接。146驱动的CP取自module surefire真实输出，不能把旧C144模块CP硬说成新私仓；先用新App闭包完整执行银行39/六矩阵，得到新A1 source模块和真实新CP，再用该模块跑147五案。A1生产未变，main类逐字节与144资格比较，测试载体新字段只读来源不作业务决策。源码/依赖变化绑定实际结果，不伪传仓储参数替换旧CP。

新增驱动参数仅用于选择新银行39模块真实存在的surefire XML（原146完整模块默认路径保留）。拒绝模块reports目录之外的XML，并将实际路径/SHA纳入输入前后校验；不复制或伪造旧测试XML。新39套件没有原144 Full的RecoveryProcessTest XML，不能盲用旧硬编码路径。

第二个Full在会话恢复时只有82份XML、1189次执行、0F/0E/4skip，监督会话丢失且无actual-exit/result，实际退出码未知，原因未知；不能签Full。原件与中断回执保留，最终改在全新final-runtime-v3完整重跑相同稳定源和相同闭包/参数，独立监督保存真实退出。没有将部分XML拼签。

## 147组件门当前回执（2026-11-05T01:50:04.732767+00:00）

最终v3 App actual0/1514.172秒，194份XML计2042次执行、0F/0E/4skip；8个新增目标全部通过，394个App class与JAR逐SHA一致，差异仅controller及其新旧内部类。4skip均VirtualThreadSupport.isSupported()假设在实际JDK17未满足，原XML正文TestAbortedException保留（message属性为空，不能据此省略原因）。源码/私仓/父144私仓稳定，资源离场。R已本地提交618b525b405cd93b0b320f47dd1ffe811702aa0c，源字节等最终快照；只App jar及该坐标两元数据写147私仓。银行SDK39完整fresh实际0/130.422秒，0F/E/skip。完整六矩阵仍在运行，503/叶冷/Root冷已PASS；未据此预签六矩阵、五案或原生。C:/Jiuwen/builds/p04-147-1105/evidence与p04-147-bank-1105保留原件；当前独立监督顺序执行后续门，未推远端。

## 147最终限定回执

147限定回执：R 618b525b405cd93b0b320f47dd1ffe811702aa0c；App完整fresh 2042次、0F/0E/4条件skip、actual0；8目标及Python10通过，新App实物装载的SDK39/六矩阵和故障五案/五冷读全部通过。146-SDK-02/04仅新闭包可写SSE标准关联诊断PASS，原146 EOF FAIL-OPEN保留历史；不冒Task终态/资金/原生，正式94净变化0。详《P04故障SSE诊断整改报告-1105》及jiuwen-p04-sse-diagnostic-147-1105证据。

前述施工状态及中断过程保留历史，以本节和报告最终v3同源完整回执为准；65相关通过及931或1189次部分执行不拼签。当前独立监督与已记录资源已离场。定位/文档及CPU/计费未记录者未知。
