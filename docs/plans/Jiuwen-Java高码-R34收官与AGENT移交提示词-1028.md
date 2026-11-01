# R34 Runtime独立条目收官与AGENT移交

日期：2026-10-28，Asia/Singapore。用户因5H额度将耗尽，明确要求“最近独立完整条目收官后停工，更新进度/遗留/设计并移交”。本AGENT完成下述Runtime子条目后停止，不启动A04、R35生产修复、新构建或服务操作。

## 1. 已完成，接手不要重做

- Runtime提交 **9c14da038a3f636c9dc28aebc4717e3e342e0f69**，基线57eccdcb的首次创建CAS保留，Runtime工作树干净。
- receipt等待后完整准入字段比较；capture父Task等待后重核；指纹仅排除ROOT_RECEIPT，避免合法回执预取后落盘引起误拒；原event/digest/sequence门不放宽。
- pending成员QUEUED精确CAS先于任何submit/prepare/call；失败移除本实例batch；写成功但确认丢失保留不明预约，不自动重派。
- 旧INPUT_REQUIRED/AUTH_REQUIRED回调不能撤销预约；夹WORKING/FAILED、已有binding但真实验签NO_EXTENSION均有负控。当前callOutcome及已验证新代次、终态callback恢复保留。这里是协调器/SPI准入，不承诺任意外部资金exactly-once。
- 单次独立只读复核发现1项Important，已按RED→GREEN返工；没有再次调审查者或把作者验证说成复核批准。
- **最终app clean：900总数，896实际执行，0失败、0错误、4跳过，exit0；核心31/0/0/0。** 4skip为JDK17虚拟线程能力项，非Redis跳过。7分8秒。实际退出码/测试前后源码SHA一致；不是把中间目标成功与失败全量拼接。
- **未install、未package六SUT、未换正在运行的jar、未写业务库或重投事件。** `clean test`后target不代表已有可运行app jar；本AGENT未向私仓安装9c14制品，接手须核实际依赖。下一人不能拿旧release签9c14。

报告：[R34续接准入与回调围栏修复报告](../tests/observability/Jiuwen-Java高码-R34续接准入与回调围栏修复报告-1028.md)。精选证据：[source/exit/counts/失败过程](../tests/observability/evidence/jiuwen-r34-repair-1028/summary.json)。原始日志、ledger、退出码侧文件在W的`tmp/test/jiuwen-r34-repair-1028/`，保留，不清理。这是ignored现场，不保证随git克隆转移；同机接手直接续用，跨机须安全转移证据与本地配置。

## 2. 正式状态，禁止提前翻账

原94表已命令复算：**85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP**。

| 项 | 状态 | 下一步 |
|---|---|---|
| SCT04 | 原R32 PASS保留 | 新Runtime候选仍需其自身精确Tool/Trace/Replay影响回归 |
| SCT06 | FAIL | A04策略、真实生产副作用/执行许可、同pending联合恢复、原UI/Replay与固定候选准出 |
| SCT05 | FAIL，来源局部门 | 真实拒办/分类来源提案；不自造规则/码，不冒充指标ID批准 |
| EVT10 | NOT_RUN | R35-E严格时间/完整性/唯一owner oracle及五轮；旧44条起点全0不能签 |
| EVT12 | NOT_RUN，生产实现OPEN | R35-M真实MeterProvider/reader/exporter/receiver/Fact/Query链；Bean非null不等于exporting |
| SCT03 | NOT_RUN，目录局部门 | 工具/Skill分层不变；G-M01的AGT018/019已占用，先退回规范重提，不请求批准冲突编号 |
| SCT14、FE11、CAR11 | NOT_RUN | 分别可信卡片漏斗、同数据双栈、完整升级/回退；THINK属于已签SCT08 |
| SCT07 | SKIP | 维持原条件 |
| F终局 | NOT_RUN | 所有适用门与分角色来源、最终独立审核/启停回退齐备后再做 |

R34 Runtime本子条目闭合不等于A01真实银行body或全部A/B/C已闭；没有生产幂等/提交查询能力时，保claim待裁决，禁止在src/test装饰器中造重放成功回执充生产修复。

## 3. 三批R35已先审完落文档，尚未生产施工

W **28f63d3** 已提交《新增三批专项审核与修复计划-R35》，00/79§11.10/测试§18/分包计划同步；18门均NOT_RUN。不要将其与R34编号或测试数合并。

| 组 | 发现与计划 |
|---|---|
| E01..05 | 五轮44条_start全0，原重叠检查被跳过；先严格时间、非空/完整读取、可信trace关联、源owner与重复负控，再原生五轮 |
| C01..04 | 保留R57 CAS-new，实现已入库；补强制双空读、真实Redis两独立客户端、TTL/索引/故障、旧接口兼容及候选证据，不再重复写同一原语 |
| A01..04 | R35只读快照14条DEAD均UNSUPPORTED_SCHEMA，与原两HTTP500/INVALID_ACK分账。原两ID未定位仍OPEN；receiver手工POST接受/重复不等于source SENT。原retryPending不取DEAD，先设计受控requeue，经原worker精确ACK后才SENT，禁止直接SQL改SENT |
| M01..05 | 生产Meter管道尚未装配，是真实可开发OPEN，不是外部批准BLOCKED；默认关/缺源、单位桶、生命周期、唯一owner和真实OTLP全链，目录未批部分准确挂账 |

R34另有meter双scope findFirst漏检及实例/开关负控；G-M01附件编号与现80 Hosted Egress重号需要规范处理，不能覆盖原80。跨回合异常先对齐request/turn/trace/DOM，不用一次新sid绿判“模型波动已排除”。

## 4. 源码、环境与资源边界

| 角色 | 当前路径/锁定 |
|---|---|
| W施工树 | `C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo`，分支codex/jiuwen-integrated-1025；以本交接同批文档提交为准 |
| Runtime | `D:/GitHub/closures/bank-result-consumer-1019/runtime`，9c14da03，clean |
| Solution活跃源码 | `D:/GitHub/closures/bank-result-consumer-1019/solution`，4188af648；未在本条目修改。该提交的上游显式profile/getter是A04待处理项，不能当作已获批准的接线 |
| Core | `D:/GitHub/closures/bank-result-consumer-1019/core`，ac367478 |
| 旧干净Solution构建树 | `D:/GitHub/closures/r32/solution`，8866746a1；独立旧worktree，不是活跃Solution的junction |
| 私仓 | `D:/GitHub/closures/bank-result-consumer-1019/repository`；禁止用全局M2替代 |
| Java/Maven/Python | JDK17目录`C:/Program Files/Java/jdk-17`；Maven目录`D:/Program Files/apache-maven-3.9.16`；Python目录`C:/Python312` |
| 自有测试Redis | 可执行文件`C:/Program Files/Redis/redis-server.exe`；目标用例随机端口，结束自行停；不清共享16380 |

`closures/r32`的core/runtime/repository是组合视图，但solution是独立旧线，逐角色核，不再推断“全是junction”。主仓`D:/GitHub/mobile-ai-bank-demo`含他方AI洞察等改动，本条目未动，接手不要reset/stash/吞提交。

原生现场沿W的`tmp/test/jiuwen-r32-repair-1027/native/`及R33持久化部署记录查真实启动来源/PID。源码9c14不是已运行制品；端口监听不能证明候选字节或readiness。交接前2026-10-28T11:16:24.196182+08:00只做TCP快照，14/14监听；详`tmp/test/jiuwen-r34-repair-1028/handoff-snapshot.json`；状态随时可能变化，先复核，不凭旧“13口OPEN”。本AGENT未新起长驻进程，测试进程均结束；原服务不为额度停工而清理。

签名配置、ingest token和管理员凭据仅在ignored现场，读取时只记存在性/身份，不输出或提交。恢复原pending保留旧keyId/密钥映射、Redis/Outbox/WAL，不删除重建。备份用一致性方式核表/摘要，不能只复制主DB文件。启停仅按已核PID和所属release，禁用端口字符串宽匹配杀进程。

## 5. 下一AGENT从哪里开始

1. 读本件、00索引、79§11.8–11.11、R34/R35审核、分包计划及当前遗留表。核W/R/S状态，保留他方变更；不再从旧553/reset、77e catch、c4手写Span或“再加开关”重新猜根因。
2. **下一独立项优先R34-A04**：对4188做源码/真实组合根对照，按原已批准adapter方案保持Ext同实例、原意图工具初始化；不改只读upstream补getter凑编译。保留显式false/LEGACY/null、hosted隔离、实例AND宿主及相反开关。先能失败的真实装配/原轨query+stream测试，再最小撤回或规范adapter变体，核实际出口，而不是通用包装或手设profile的fixture。
3. 然后R34-B真实生产资金body/执行许可、同pending Core/Redis/Task/capture联合恢复：确认和取消都走原轨；旧test marker只可计数/注故障，不能提供生产没有的幂等策略。任意Throwable、没有再调用query、键数或健康不能代恢复门。
4. R35按E/C（不动原生）→A清单/客户端恢复→M生产管道的独立队列推进；局部等批准不升级成全局等待。若切换条目，先写各自ledger，不混算。
5. 源码稳定后一次必要相关fresh与生成式不可变release，逐角色内嵌hash/真实PID/backend artifact和库/UI来源锁定，再原UI query/stream连发与同sid联合重启确认/取消、精确Tool、原Trace/Replay。齐备才改正式原行及00；P1不加进94。

## 6. 可复制给下一AGENT的提示词

```text
请接手继续修复Jiuwen Java银行验收问题。先读：
C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo/docs/plans/Jiuwen-Java高码-R34收官与AGENT移交提示词-1028.md
再读该件链接的00索引、79详设§11.8–11.11、R34/R35审核、测试方案和分包计划。

上一AGENT已按用户要求完成独立Runtime条目后停工。Runtime=9c14da03，源码树干净；最终app clean900总数、896执行、0F/0E、4skip、exit0，核心31/0/0/0，有退出码与测试前后SHA侧文件。已修receipt-only/父Task复核、合法receipt预取竞争、远端调用前CAS、旧/未验证等待回调重开入口；不要重做这些定位或以旧日志推翻新来源。尚未install、未重打六SUT、未换运行包。

正式94原表仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，SCT04旧R32 PASS保留，SCT06仍FAIL，不能用本次组件绿提前翻账。三批新增R35审核/问题/方案/18子门已经先提交W28f63d3，尚未生产施工；分别跟踪，不混号。

下一项优先R34-A04：活跃Solution4188af648改了上游示例并显式profile默认true，须对照撤回或合规adapter接线，真实组合根/原轨query+stream验证显式关闭、hosted隔离和AND门。随后真实银行资金body/执行许可及同pending Core+Redis+Task+capture恢复，不能拿test marker/新造回执或mock里的确认代生产证据。R35-E/C可在独立资源推进，原两500与当前14个UNSUPPORTED_SCHEMA DEAD分账，不能手工改SENT。

使用既有W施工树和D:/GitHub/closures/bank-result-consumer-1019四仓及私仓；r32/solution是独立旧worktree，勿误认junction。用户允许自行启停所需服务，但先核实际PID/release和当前占用，保留签名旧keys、Redis、Outbox/WAL和他方WIP，不动主仓AI洞察改动，不覆盖运行jar。按设计→测试→最小修复→目标验证→必要fresh/原UI证据→正式回写顺序持续实施；完成一项记录退出码、源锁及遗留。总体尚未关闭，额度停工不代表技术BLOCKED。
```
