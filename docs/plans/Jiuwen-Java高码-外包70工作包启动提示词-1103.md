# 外包70工作包：新任务启动提示词（1103）

直接在新聊天使用本文件。**现行安排：复用旧外包W/S/U工作树目录，不新建工作树或文件夹；R先只读，不预建外包R树。** 在旧目录使用新的70包分支，保留旧分支和原交付。新分支/新基线准备须先保全未提交成果、核运行引用，再进行；本轮只更新安排，尚未切换。你接手剩余完整模块约70%工程容量，分工不变。

## 最少必读与核源

依次定点读AGENTS.md §5/§6、00文首及本次134.2索引、《外包半量审查接收与重新分工-1103》的结论/失败/未闭矩阵、《集成后70与30任务重分配-1103》§1–4、本件。实际源及准备状态看本轮integration-source-lock.json、preparation-receipt.json；不要灌入十一轮全文或遍历所有历史报告。

复用W：D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102，准备后的新分支codex/jiuwen-closure70-1103。
复用S：D:/GitHub/closures/r37-observation-solution-1102，准备后的新分支codex/jiuwen-closure70-solution-1103。
复用U：D:/GitHub/worktrees/mobile-ai-bank-ui-observation-1102，准备后的新分支codex/jiuwen-closure70-ui-1103。
R：D:/GitHub/closures/r37-sp-runtime-1030只读核源；M36真正进入独立测试修改单元时再评估隔离，不默认准备第四个工作树，也不在主线R写外包测试。

W生产基线0d3b5f9b1794386fe7473334a070e62187bd7d41，S 0ce0e55ede8a63d61cc81be29a22b00f2145f107，U a62187c61de41743b73fe9dd460559f0af61ddb9，R63be299d375ac7ef2151d40161ec59608da2e313，Core ac36747815034ea49af25e66f4887544a9be3696只读。准备文档提交可在W基线上，不当作新编译版本。先核cwd/branch/HEAD/祖先/dirty和实际源码SHA；三个旧目录已存在，不重复建；旧分支交付保持，只有本包独立分支准备完成后才开始70包施工。不要直接沿旧分支旧基线继续，也不写主线树。

## 完整责任与禁止越界

你完整拥有P06/P07（含H-M9与真实原GenAI owner→Fact/查询/原UI）、P09整条可信卡片、P10整条同数据双栈、P05/P05a完整响应/辅助信号协议，以及重分工计划列明的工具Minor。不得只做比较器或只报HTTP200就收官；每项逐门给PASS/FAIL-OPEN/BLOCKED/NOT_RUN/SKIP。

主线独占P02执行恢复/SDK/资金/唯一Root结算、P03 BODY身份、P04执行故障、P11/P12与正式总账。R只允许本包既定M36测试等覆盖，不改生产执行；Core/upstream只读。P05消费已有Root结果，不以观测回调授执行；确需新执行侧接口时交最小契约/负控需求，不能跨分支直接改主线文件。S/W有独立文件所有权；双方同文件先顺序交接，不能各做半条协议。

00/79/总用例/正式账本由主线单写，你只交专项修订稿和commit。不得自动合并、发布、推远端、翻目录ACTIVE、迁现役Redis、清目录或操作旧pending。

## 第一独立单元

先完成P06原生driver资源合同整改：旧run-p06-five-rounds.ps1和start-p06-span-layers.ps1因按端口kill/删旧输出没有接收。不要复制后立即运行。

先写七要素和具体设计/用例：新run目录create-only，已存在即拒绝；只停止本轮实际启动并持有的PID+birth/Popen，拒绝未知端口所有者；保留所有原件，检查在写/删之前。对预占端口、目录冲突、进程启动失败及清理首错均有能判红的负控。实现后只跑直接工具合同，稳定后再列原生窗口完整服务/依赖/辅助进程、配置/profile、端口/DB和冻结集合，获得既有用例范围内的自有窗口再跑。

本次接收的Python已修额外/重复预期session、缺spanId、下游run/trace漂移、双栈共同缺值/同错和重复产品。不要重新制造这些bug，先读新用例及来源；真实变化才重跑相关集。历史两份五轮分别25与18条，各自新工具复算PASS，但同名17件不同，不拼候选，也不以原件目录存在代加载版本。

## 后续准出与现行决定

- P07原owner仍缺reader/exporter原件。native-jiuwen数据、观察meter或被拒日志都不代原owner；核本运行SDK/JAR/Bean/配置/instrument/单位/桶/count/sum及Fact，同调用唯一入。调用ID不加metric标签。AGT-020发布延期，保持WAITING_SOURCE；计数已批、时长另审。
- P09接收端现在启用时必须配置keyId对应trusted issuer system-key/producer，缺映射/空弱key启动拒绝；wire仍V1。新窗口不能沿旧key-only配置。账户/交易卡不进BUS-017；BUS-017精确session/search/exposure/card，但50%可见比例仍缺源，不宣称整指标已闭。拒收kind/属性词表不擅扩，历史UNKNOWN保留。
- 余额卡刷新已有源/合同和页面行为记录；旧页面token缺失，shown/clicked均0，不能签绑定漏斗。新候选验证真实绑定和浏览器clicked，办理/确认/成功/取消各独立。长流首次展示token有效期需补真实生命周期设计和负控，不以拉长TTL掩盖。
- P10把原栈和Jiuwen栈实际接入同版本fixture，再留两侧API/DOM；演示12800不等于fixture12345.67。原8080启动入口存在，先核profile/依赖/独立端口，不声称端口空就是阻塞，也不kill他人5173。
- P05/P05a一个owner负责整条响应和时间线；同turn/request/trace绑定模型完成、Root裁定、网关/UI到达渲染、辅助完成/取消fallback，定义时间源与误差，EOF不能代完成信号。
- H-M9是非累积OTLP桶，各桶和=count；0.25合法[0,1,0]。5xx只释放UI去重键，不是自动重试或保证送达。

新包私仓/输出使用既有缓存父目录下的独立子区D:/GitHub/closures/r37-observation-1102-cache/closure70-1103。旧依赖闭包和旧证据只读保留，不原地覆盖升级。本轮集成仓只读供真实复制，复制状态按准备回执；默认M2禁止写，复用U的现有依赖须先核lock/版本/目录实际对应；未校验不称新包可跑，不为换分支无理由重装。冻结必须在运行前完成完整集合与源/内嵌依赖绑定，从冻结目录启动；旧事后库存manifest不追认旧窗口。

每完整模块先设计/测试再施工；已有批准不重问，新大口径/缺来源才对齐。给固定提交、允许差分、源/依赖/命令/实际exit/时间/XML及加载证据，三栏报告；本包无权改85 PASS/2 FAIL/6 NOT_RUN/1 SKIP。第一独立单元收官交证据后再按重分工计划顺序继续，不因等目录发布空转。

## 新任务启动时复用旧目录的准备步骤

本节取代此前四条worktree add命令，**不要执行旧建树命令**。

1. 核三树git-dir/common-dir、branch/HEAD/status及实际运行引用；W/S/U已是独立linked worktree，不再创建工作树。
2. 当前核查：W旧分支codex/jiuwen-observation-closure-1102，HEAD f393fc4，有两份未提交进度/移交文档；S旧分支codex/jiuwen-observation-solution-1102，HEAD b48a90a且clean；U旧分支codex/jiuwen-observation-ui-1102，HEAD e1b446f且clean。均为快照，接手重核。
3. W两文档先做真实副本、完整diff及SHA绑定。优先由拥有这些改动的原外包Agent在旧分支做仅涉及这两文档的独立交付提交；归属不清时只保全并报告，不代为提交、stash、清除或回退。不git add -A。
4. 确认旧目录无未解决dirty阻挡、无会受切换影响的运行引用后，在同一目录创建新的70包分支并切至上述本包源锁。不得reset旧分支、重写历史、自动merge旧外包或把旧源码带入新基线。新建分支不等于新建工作树。
5. 旧报告/制品引用要与原源码/运行区分；需要保留旧文件时真实复制到受控留档，不能把磁盘mtime或目录名当原件版本证明。不能为了切换停未知PID。
6. W源码基线为0d3b5f9，随后任务文档可从integration主线只读获取或按指定纯文档提交同步；不得为取得文档随意合入其它生产。S用0ce0e55、U用a62187c；各完整SHA见前文源锁。
7. 源、依赖及现有node_modules校验后，登记三树的新branch/HEAD/status、资源与准备回执。新输出/私仓在旧缓存父目录内独立子区，保留旧闭包；不是原地覆盖旧依赖。
8. R先只读；实际进入M36时再决定是否需要测试隔离。不能因为计划列了R便提前建树或借主线R施工。

本轮没有执行上述分支切换；当前状态是“三处旧目录可复用，新包基线尚未准备完成”。第一施工单元和70/30模块分工保持不变。

本轮源锁/准备回执绝对目录：`D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101/docs/tests/observability/evidence/jiuwen-halfpack-integration-1103/`。`integration-source-lock.json`固定代码基线；`preparation-receipt.json`保留上轮未创建新树/新缓存的历史事实；当前复用安排与核查以《外包70旧工作区复用核对-1103》及本节为准。完整计划和审查报告也从integration主线只读访问。
