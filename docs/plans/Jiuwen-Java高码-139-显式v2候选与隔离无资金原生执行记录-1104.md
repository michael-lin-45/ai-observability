# 139 显式 v2 候选与隔离无资金原生执行记录

## 独立施工单元

- 问题 ID：139，接续 137 长流归档超限与注册后来源采集未验；138 源码/组件门已闭。
- 责任层：Runtime 归档合同的部署、银行装配与平台采集验收。外包 UI/gateway 功能不接管。
- 来源：W 7abe54961c08998f4b71a7204143ca5eff666ee8；R cf789aec443cb7e42ecd87e6a346307e51776196；S 13030d858547decaf55580f33380f7188e614cf3；Core ac36747815034ea49af25e66f4887544a9be3696。开工已核实际目录、分支、HEAD/status；用户规则及外包审查未暂存项保留。
- 可失败目标：六 SUT 的 spec/common/agentcore/app/ext/Core/A1 内嵌来源逐项对应当前合格闭包；显式 BUSINESS_ARTIFACTS_V2 实际加载；新只读长流的过程可交付、终态完整业务 BODY 与未知数据保留，Root/Leaf 可查询终态、可信过程槽 CLOSED，真实 Work/回执原件不因 128 KiB 被 HOLD；新 H2 先注册，真实新输入的来源事件可在平台持久层核对。HTTP 200 或计数相等不能代替上述判据。
- 直接回归：版本配置默认兼容/显式启用/非法值与覆盖负控；重建 bank-common、A1 及现行六 SUT，使用实际 POM、create-only 源快照和 fresh 输出，根隐式 fixture 全量补齐；原生前验证完整冻结及实际 JVM 类来源。
- 原生准出：新 release 完整集合从冻结目录启动，独立数据库/Redis 数据/来源 outbox/日志；真实新只读输入，记录起止/命令/exit/PID birth/端点/Task/Work/ACK/采集原件与结束哈希，最后自有资源离场。出现 FAIL 保留原件，不能用另一输入拼签。
- 停止点：139 新候选及隔离无资金原生报告；资金确认/取消、其它 P02/T6 恢复及 P03/P04/P11/P12/P08/P13 各自后续单元。正式 94 不据此自动改签，AGT-020 仍 WAITING_SOURCE。

## 允许输入、复用和必要重跑

允许 W 的受控部署工具、工具回归、当轮计划/报告/精选证据及 00/79/119 当前索引记录；R/S/Core 生产只读。新短构建目录 D:/GitHub/closures/j139-1104，运行证据 tmp/test/p02-native-139-1104，候选 tmp/test/releases/jiuwen-p02-139-1104/release。私有 repository 真实复制 138 已核闭包；默认 M2、原缓存、旧 manifest、现役数据不写。

复用 138 的完整 R 2431 项与 S 914 项原执行及同源制品，须重核 source-before/after、actual-exit、XML、class/JAR 和依赖来源；不重跑该已闭 Full。R 变更影响银行 fat JAR，故 bank-common/A1/六 SUT 完整 fresh 必须重跑。复用 136 已合格且字节未变的后端、UI、Node 和辅助制品，保留原证书/构建锁，不能把本轮文档 HEAD 记成其编译来源。新冻结含 spec，补足旧关键依赖清单缺口。

## 用例、profile 与完整集合

用例为 137 同题的新身份只读理财咨询：“帮我推荐适合稳健型客户的理财产品。”，显式 v2、durable ROOT/SDK_ONLY、六角色全部 money-execution.enabled=false。验收集合 intent、balance、transfer、wealth-advisor、wealth-purchase、general-assistant；POM 中 debit/credit 不因此宣称已验收。

必需服务六 SUT、平台后端、两 UI、OTel collector、复用批准的 Runtime Redis 工具；依赖服务 gateway；辅助进程 reranker 及受控 supervisor。完整冻结六 fat JAR、所有 support/launcher/config、两 UI 与其运行依赖；实际清单以核验回执为准。17 端点启动前重核，未知/他人进程不停止。数据库使用主人已批准的全新隔离 H2，不搬历史事实，不改旧认证；新库注册 system/producer/六 alias 在本轮真实输入前完成。

## 执行与问题记录

2026-11-04：开工 W HEAD/status 已重核；尚未构建或启动 139。138/136 原件只读。磁盘空间和端点将在复制/启动前重核；墙钟分段实际记录，CPU/计费未知。无新 Agent、worktree、远端操作或外包自动合并。


## 最终回执与遗留

139限定收官：显式v2完整候选B及一场全新只读原生通过；common35/A1 382/六SUT64和最终工具78项actual0，复用已闭138 R/S及136未变平台。B manifest 36caa3176e5d4c6d324812644d46b6055ac35399aee3041740a01ba82f53e314；六fat JAR、41关键内嵌/实际加载绑定、851全部内嵌依赖位置、71 XML、完整BODY四次读回，冻结目录无新增/丢失/漂移。native-05 driver0/465.750秒，Root/Leaf均COMPLETED、归档13335/11217字节且CLOSED，Work DELIVERED、ACK原件及注册后新来源精确ID持久化通过；13自有进程/17端点离场。A–D失败及首次后验失败保留，不拼签；source事件当前仅TURN_WAITING_USER，不签异步平台终态或资金。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。唯一下一步140：先核异步Root完成后的平台终态来源合同与同身份原件，资金确认/取消另单元，先核版本/profile/op/attempt/钱/Core；不碰旧pending。

详139测试报告与evidence/jiuwen-p02-139-1104；各失败阶段原件/时间保留，未重做135/136/138闭门。源编译W486052c，部署工具d1e668c，与最初接手HEAD分记。
