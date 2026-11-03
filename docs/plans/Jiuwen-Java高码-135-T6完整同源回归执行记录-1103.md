# 135 T6完整同源回归执行记录（1103）

状态：限定收官；按119 T6第2/3步执行，当前不签候选或原生。

七要素：问题135/P02；责任层为Runtime恢复适配、Solution透明层及银行合同；W实际HEAD 8000b24431e2455d3a4d8e348eb5ac0b50e3c857，生产接收0d3b5f9，R63be299、S0ce0e55、Core ac367478，三源现场clean；实际依赖以本轮私仓逐文件SHA为准。可失败判据：所有展开后的必要类均真实执行，Maven真实exit0、零failure/error，SKIP逐项核定，源/依赖/快照一致，class/JAR来源对应且自有资源离场；银行六场需各自完整持久原件，任何必要场失败则本轮总门未过。直接回归为119 §9旧/新并集、116最终旧P02合同及130–134相关装配/关闭扩展，S17族、当前银行SDK六族及网络六矩阵。原生准出继续独立候选/B118-044后半，不借组件或HTTP转签。停止点为135报告和源码/组件/当前银行合同。

允许文件/资源：本执行记录、必要P02 runner/证据与现行索引/设计/用例进度回写；create-only源码快照与fresh native target，独占输出及真实复制私仓。保留AGENTS.md与.cursor/rules/pwsh-coreutils.mdc原字节，不暂存。默认M2、外包私仓、现役Redis/数据及历史manifest只读，不新worktree/Agent，不push。

复用：134已闭对象顺序修复及原始失败记录；R/Core源码未变，S ext源码未变。必要重跑理由：119完整并集从未执行；S必须跟当前R闭包重新验证；A1/S银行装配接收后原134输入不同，核加载模块并用当前A1重新执行银行合同与六矩阵。独立记录S intent装配与银行driver的实际边界，不能声称driver加载了未加载的S intent配置。

定位起止及命令/exit以本轮JSON时间为准；此前定位没有连续timer，耗时未知；CPU/计费未知。正式账本保持94=85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。

## 问题处理及跟踪记录

- 接手HEAD比用户给定交付HEAD多一笔8000b24文档提交；祖先关系及差分核实后保留，不退回。
- 现行工具已核pwsh7.6.5、Standard参数模式及profile管道实际结果2；磁盘C约8.7GB、D约61.6GB空闲为接手快照，不执行清理。
- 执行脚本与清单、阶段结果在tmp/test/p02-t6-135-1103及其指向的独占原件目录，收官后提升精选证据。

- 清单已固定103类；唯一历史不存在名为TerminalDeliveryCallbackBindingTest，排除且不计数。R/Core零源差；S只有intent装配两件变化，ext零差。当前依赖28个共享R/S/Core JAR与接收时相同，S intent七项原门的92源与5202依赖首尾原件现场复核可复用，原件不改。
- 为满足实际加载来源与隐式fixture首尾绑定，仅补BankJoint只读来源列表四类，以及driver起止/auxiliary/probe SHA终核；无生产语义改动。本轮银行六合同/六网络场景将完整覆盖这些工具变化，不扩大到已闭UI/后台或全项目。

- 定位工具记录：PowerShell未展开传给rg的目录通配、一次嵌套here-string入口失败，均改为精确路径/单层脚本入口；secret_scan不支持--help，读实际入口后按现行参数执行。一次旁路XML读取因Windows长路径报FileNotFound，改用extended path读取；原测试runner已使用extended path，未重跑或改测试结果。这些是工具定位错误，不计产品FAIL或伪造目标RED。

- Runtime最终1562项、0F/E/4条件SKIP、Maven与外层actual0。实际103个源码选择族，对应103个XML容器、104个testcase classname；DefaultAgentReadinessIntegrationTest的两项测试在两个JUnit @Nested子类，按原外层源码族归属核非零，不把它们算新增选择类。汇总器原严格classname等值判据在旁路检查发现不适用，执行银行前修正归属并保存原始XML，不重跑或改变测试结果。

- S首次完整17类116项：0FAIL/1ERROR/0SKIP，Maven/外层actual1、242.987718秒，源6424/依赖5202稳定。HostedTrajectoryRedisTest在SAVE处报ERR；原Memurai日志指临时RDB创建失败，实际路径265字符。AfterEach的SHUTDOWN也因SAVE失败留下自有PID26508；按已采集PID+birth+命令SHA及可执行文件重核后terminate并wait，实际exit15，未碰未知PID或现役服务。
- 同一Memurai4.1.2的独占路径对照：265字符SAVE=-ERR，107字符SAVE=+OK，两自有Popen均exit0。只缩短新S快照落点为s2，源码/依赖/断言和完整17族不改，重跑整个S Full，不拼首次115绿加定向绿；Runtime同源门已闭且输入未变，不重跑。诊断首个目录创建也触发Windows长路径限制，改为extended path在新create-only诊断目录重做，未覆盖首次原件。

- S短路径最终完整17类116项actual0、0F/E/SKIP，306.415572秒；6424源/5202依赖稳定，ownedAlive为空。来源汇总器第一次给已有extended path再次加前缀，在银行启动前FileNotFound，外层actual1/0.64秒；修正access入口保留原失败回执，仅重试来源核验，不重跑R/S测试。

## 135追加施工：worker遗漏的原字节比较

银行当前完整六矩阵实际5 PASS/1 FAIL，driver actual1；AOF报BANK_AUTO_ROOT_NOT_COMPLETED，Work HOLD/SOURCE，真实Leaf COMPLETED、DEMO body一次，Root仍INPUT_REQUIRED/Core pending。原件不改、不重发确认。两个独立只读JVM在AOF真实副本上均Source FOUND、源身份相等、原Task双读bytes相等、现行strictPayloadContentEqual=true；只是重新序列化对象顺序异同。原AOF前后SHA稳定，探针不claim或解除HOLD。

根因定位：DurablePushDeliveryWorker.tick发前检查仍Arrays.equals(refreeze.payload, frozen.payload)；134只修codec/journal两处，遗漏worker。责任Runtime本地来源判断；不归因S、模型、Redis数据迁移或银行body。最小设计：worker改用134既有samePayloadContent，保原SourceRef、源双读/ACK/current-head、config、lease/fence、冻结bytes/ID/SHA/MAC/时间、真实值/类型/数组/数字词法拒绝不变；不修复旧HOLD记录。

允许新增修改R两个文件：DurablePushDeliveryWorker.java与DurablePushHttpDeliveryTest.java。目标负控沿真实Redis ACK/config/work、公开worker tick、实际HTTP/Root接纳原件：只注入已观察的对象成员排列表示，原生产下须HTTP0/HOLD而正控期望完整送达；修后必须发首次持久原bytes，合法Receipt/原Root proof，并确认Source/journal原件不改；真实内容改变仍拒绝。不是fixture自行放行业务。

验证与停止点：目标RED→修后目标及直接worker/journal/codec合同→生产稳定后重新完整103源码族同源fresh，不能拼旧1562绿；新R受控私仓install与class字节绑定，必要S17族跟新闭包fresh；当前银行六族/六网络矩阵完整新跑。只重跑真实受新R影响的门，不重做UI/后台/原生。旧S ERROR和当前AOF FAIL原样保留；最终源码/组件和银行合同报告后停止，候选/native独立。原Runtime63be299完整绿仅签旧源，追加生产修复后不作新源完整门。

- worker目标首跑2项：真实正控FAIL，消息HOLD_SOURCE_APPLIED、HTTP0/delivered0；另1 ERROR来自新增负控夹具假定可选metadata对象必存在，非产品问题。已只把负控改为注入合法新增metadata内容差异，并将worker唯一生产判断复用既有samePayloadContent；不改冻结编码/ID/bytes/SHA/MAC/时限，也不解除当前或历史HOLD。直接完整worker合同随后覆盖两新增用例及原所有worker负控，稳定后重新完整103源族fresh。

- 后续核清：新增负控两次ERROR均为同一result.task层级误读（首次读result.metadata为空，补到result后又违反闭schema），不是两个产品问题。修正到Task层并用真实callbackTask解码核合法后，完整worker55项0F/E/SKIP、actual0。新源完整103源码族1564项=1560 PASS/4条件SKIP，0F/E、actual0；R两个文件限定提交f2222959896e59dfaf0dda63d391662c6b675ba3，已测860工作字节在提交后未变。

## 135最终收官

135源码/组件与当前银行合同限定收官：修复worker遗漏的对象顺序原bytes误判，Rf2222959896e59dfaf0dda63d391662c6b675ba3（1生产件/1测试件），S0ce0e55/Core ac367478不改；最终新源Runtime103源码族1564项（1560 PASS/4 SKIP）、S17类116项、S intent装配7项及银行6类39项，零F/E、actual0；新R闭包银行六矩阵全部PASS、driver actual0。旧AOF五绿一红、S首次ERROR及fixture错误原件保留，不拼失败Full。源/依赖/class/JAR/加载来源/起止/资源终核齐；候选/native/B118-044后半NOT_RUN，正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。

唯一下一步：独立候选单元先实例化批准用例与profile、必需/依赖/辅助进程、launcher选择参数和完整冻结集合，再按原必要门推进受限转账确认/取消及native；本轮停止，不自动建候选或启动资金窗口。
