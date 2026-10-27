# Jiuwen Java高码：R32修复与SCT-04原生验收

日期：2026-10-27，Asia/Singapore。实施依据：00索引、79剩余九案详设§11.3/11.4、R32补门与分包计划。用户先授权避开AI洞察冲突施工，随后明确其他任务已停止，可独占启停资源。

## 1. 判定与范围

**SCT-04按原判据转PASS。正式94复算为85 PASS、2 FAIL、6 NOT_RUN、1 SKIP；原16闭8余8。** 本次增加的正式PASS仅SCT-04，P1不纳入94。SCT-05/06仍FAIL，CAR-11、EVT-10/12、SCT-03/14、FE-11仍NOT_RUN，F总体准出仍未完成。

P1方面，已确定性复现并修复两处shadow竞态：回执CAS成功后被普通旧写覆盖，以及旧批次将已推进的新输入误认作自己的写入基线。真实条件存储交错、Redis/SQLite故障恢复和本批原生窗口均通过。该结论不包含首次不存在shadow的跨实例原子创建、不明资金副作用重放或Task3真实Core checkpoint跨JVM恢复，不能扩成任意crash-safe根执行保证。

## 2. 资源与源码隔离

初始主仓有AI洞察后端安全、建库、前端与启停脚本改动；本批没有覆盖它们，没有清其工作树。先在Jiuwen专用Runtime/Solution闭包进行JVM测试，每次仅一个Maven构建。用户授权独占后，才创建自有新库与原生窗口。

Solution原有同名示例应用WIP保全为ignored patch，前后SHA相同。发布构建使用单独干净检出`D:/GitHub/closures/r32/solution`，指向8866746a1；Runtime/Core及私有repository按已核目标关联。没有为凑干净状态reset、stash或提交他方WIP。Maven安装仅写Jiuwen闭包私有repository，不安装到用户全局仓库。

旧1027/1028候选和旧封存原样保留。新release在本工作树`tmp/test/jiuwen-r32-repair-1027/release-r32/`，实际运行六包为独立复制、只读属性，清单由脚本生成。先停完本批核实身份的PID，才恢复六角色；没有凭端口直接杀未知进程。

## 3. 修复与提交

| 层 | 提交 | 改动及依据 |
|---|---|---|
| W | a092137 | 定向撤回bf0只读upstream错误接线；恢复后实际根源javac成功，未向上游属性类新增getter |
| S | 0ee7dda13 | Ext原实例接收部署默认ObservationProfile，不重包装；显式false、LEGACY、null优先，hosted策略独立 |
| S | 0f191aa0f | 独立撤回c4手工置Span状态；原有ordinal/Evidence机制在真实续接路径仍导出正确ERROR |
| S | 8866746a1 | 流式夹具等待真实checkpoint写完；Redis/SQLite新增receipt CAS失败并逐故障位参数化 |
| R | b7ce9f82 | 已存在shadow由普通save改为精确CAS；仅receipt变化允许有界重试，其他变化围栏 |
| R | bceb4185 | 独立审核后补shadowVersion写入者锚点，拒绝在首次读取前已经推进的新输入/owner；合法resume从已验证旧Task推进 |

shadowVersion只在服务端内存批次存在，来自register/resume/callback已验证Task，成功写入后更新，不进入wire或持久化协议。没有提前伪造receipt、放宽digest/claim、按业务投影在平台反写Span或新增第二套Outbox。

运维脚本新增：`scripts/observability/backup-jiuwen-outbox.py`做只读一致性备份、表/行数/摘要核验；`freeze-jiuwen-consumer-release.py`验证六包内嵌依赖、只创建新release与兼容清单，并设置只读属性。测试与真实运行均验证复制独立性、旧目录拒绝和原地改写拒绝。

## 4. RED、GREEN和fresh

| 检查 | 实际结果 | 层级与限制 |
|---|---|---|
| Ext装配首个RED | 9总数、4失败 | 部署开启后Ext策略仍false，失败先于生产修改 |
| Ext装配/意图/capture/导出定向 | 52总数、0F/0E/0skip | 真实Ext、原意图初始化、query/stream及实例门与宿主门八组合 |
| receipt覆盖RED | 3总数、1失败 | 旧读暂停、peer写receipt成功、放旧写后receipt消失 |
| 复核新增先推进输入RED | 7总数、1失败 | 新输入在旧写首次读之前已落盘，旧写仍能覆盖；补锚点后通过 |
| Runtime最终clean全量 | 866总数、0F/0E、4skip、exit0 | 862实际执行；启用自有Redis随机端口，XML数以精选JSON实计 |
| Solution Ext最终clean全量 | 676总数、0F/0E、4skip、exit0 | 672实际执行；使用最终Runtime jar，已撤c4 |
| Redis/SQLite持久恢复定向 | 25总数、0F/0E/0skip | 含7个持久恢复用例、Ext装配10与真实A2A轨8；最终全量再次覆盖 |
| 备份/发布脚本 | 8/8，exit0 | WAL、未提交事务、缺表、拒覆盖、独立副本、内嵌陈旧依赖等控制 |
| 新六包 | 6/6 clean package成功 | 此步跳过demo测试，不记成新增测试PASS；app/ext与私有仓库逐字节核验 |
| 新根fat jar冷SQLite | exit0 | 类加载、建表、插入和getLong=1，实际内嵌SQLite版本记录在日志 |
| 后端 | 新输出package成功 | 本批未改后端源码，package跳过测试，不称后端全量fresh |

Runtime四跳过是JDK17下虚拟线程容量用例。Solution四跳过是配置平台E2E一条及SkillHub外部门三条。跳过项未改成PASS；本批另有实际平台原生验收，不能说其覆盖所有外部门。

独立审核发现了“先推进新输入、后旧写第一次读”的Important，本批补RED并修复后重跑上述Runtime/Solution clean全量。首次Ext clean出现一次异步checkpoint尚未完成就续接的夹具失败；保留日志，改为等待真实postAgentExecute完成信号，没有sleep、手工造checkpoint或放宽Span断言。该测试修正不代签Task3即时续接窗口。

## 5. 原生四组验收

同一新release、真实模型、原根意图轨与叶确认轨、真实根Outbox、自有新H2库和实际Collector；没有模型桩、预置capture或手调失败归约。新库使用本批测试管理员走正常bootstrap与改密API，未重置历史账号；登记本载体系统与producer后才投递事件。

| 场景 | sid | 真实结果 |
|---|---|---|
| 原手机UI确认后停transfer | s15d73cf354b0 | 前两轮INTERRUPTED，第三轮CHUNK后ERROR，无COMPLETE；Fact为waiting_user、waiting_user、failed |
| 真实非流式query确认后停transfer | r32-query | 200中断、200确认中断、500 AGENT_EXECUTION_FAILED；不是INPUT_SETTLEMENT_PENDING，Fact同样三轮 |
| 原手机UI余额成功对照 | se5d20bdb50e3 | COMPLETE一次，根completed，query_balance为DEMO查询成功；委托及叶Tool均OK |
| 原手机UI普通余额停机 | s1c0a448f10ce | 运行期停已登记balance后调用，ERROR且COMPLETE为0；根failed |

共8条输入事件全部SENT、attempt=1，逐输入恰好一个事件；前两轮等待未被吞并。三条失败末轮均AVAILABLE，操作FAILED、REMOTE_UNAVAILABLE、REMOTE_ERROR_CODE，不含成功回执。确认负控是在叶已停止后输入“确认”，没有资金工具可执行；未实施真实资金动作。

原生工具oracle逐trace用只读SQL验证：精确一条结果应用`tool.a2a_delegate`、正确chain父节点及HTTP SERVER直系祖父、dispatch失败、其他chain/LLM不被污染。结果：

| 场景 | traceId | Tool Span | Tool状态 |
|---|---|---|---|
| stream确认停叶 | 4ac24d9728d62a5c6e0765663ed9affb | 41e2af90b6fe6c35 | ERROR |
| query确认停叶 | 60130df777482186fed4f336edec1145 | 70ac28d1d64042a3 | ERROR |
| 余额成功 | 320537d5bf08a60d6495b7edb860c472 | b66a1efd8619bb68 | OK |
| 普通余额停机 | 4dc7d5927e9f0524c3afc0d7c9c77681 | 23a55e9141f7288e | ERROR |

原观测台经正常登录查看原会话Replay：三轮分别等待、等待、已失败，明确显示DEMO、REMOTE_UNAVAILABLE及REMOTE_ERROR_CODE。由本轮链接进入原Trace，委托Tool显示失败，属性展示本次`ok=false`、原码与ConnectException。日志腿已按原批准拆到SCT-15；本批不扩签该案。

Trace顶部“业务终态缺源/技术状态OK”属于原Trace根HTTP/业务来源口径，列表及Tool失败、Replay业务失败均可见；没有以子Span反写businessStatus。这一展示差异保留作UI口径后续核对，不改变本次精确Tool状态及Replay已失败的原判据。

## 6. 制品、数据及精选证据

新release baseline：Core ac367478、Runtime bceb4185、Solution 8866746a1。Core内嵌SHA仍为已锁8b3028f0前缀，六角色运行副本hash在四组运行后全部不变，原地写打开均被拒绝。完整内嵌SHA、后端实际artifact/hash、backend源子树、UI实际src全树摘要和dirty标记、脚本hash及测试skip明细见精选JSON。UI未由本批改动，不以本批摘要代FE-11整树签收。

历史Outbox一致性重封存可重开读到37事件、20个序号行；新原生出箱一致性封存为8事件、4个序号行。均核对表、计数及行摘要，旧无表封存不被覆盖或追认。

精选证据位于[evidence/jiuwen-r32-repair-1027](evidence/jiuwen-r32-repair-1027)：`repair-summary.json`、`native-span-oracles.log`、Trace与Replay截图。完整构建、RED/GREEN及原始响应保留在`tmp/test/jiuwen-r32-repair-1027/`。测试管理员凭据、服务对密钥、数据库及推理原文不提升入库。

## 7. 过程错误与遗留

本批构建初次误用全局Maven仓库，随后核明并改用闭包私有仓库；PowerShell未引用的-D参数、Windows长路径读取以及冷探针未编译类，均保留失败日志，未当成业务RED。SQLite测试首次用Connection事务上下文而未及时close导致Windows清理报错，改为显式closing后通过。query夹具首次误发camelCase conversationId，被真实入口400拒绝；修为已声明conversation_id，400原响应保留，未算入三输入事实。

创建复制配置的单叶重启辅助脚本曾被自动审批拒绝、未给具体原因，该命令未执行；后续使用已有受信六角色启动器，未再复制签名密钥处理逻辑。最终六角色全部恢复，backend/collector/gateway/两UI保持运行；以本批owned-processes及最终探活为准，后续退出不得凭本报告假定仍在线。

仍OPEN：首次shadow创建原子性、Task3真实Core checkpoint跨JVM恢复及即时续接、原两条HTTP500与INVALID_INGEST_ACK历史事件的同ID复投、其余八正式案和F。新窗口8条标准ACK一次成功，只证明当前部署正常，不关闭历史事件工单。

下一步从Task3恢复门继续；M3、可信卡片/双栈与CAR升级可按局部门并行准备。SCT-05真实拒办源及SCT-03目录选择仍局部等待，不阻塞其他包。

## 8. 本批停工与交接检查

按用户额度安排，本批在SCT-04独立收官后停止，不启动Task3。接续入口为[收官与接力提示词](../../plans/Jiuwen-Java高码-R32收官与接力提示词-1027.md)。提交前表格体检0真缺陷、diff空白检查通过；本批18个变更文件凭据扫描有4处历史未改行命中，逐行与HEAD相同，本批新增命中0，不称全文件零命中。Solution原示例WIP摘要与备份一致，Runtime/Core及独立Solution构建树保持干净。
