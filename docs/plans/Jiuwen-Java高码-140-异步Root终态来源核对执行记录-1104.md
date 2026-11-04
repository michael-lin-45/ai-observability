# 140 异步 Root 终态来源核对执行记录

## 施工单元与七要素

- 问题 ID：140，接续139 native-05同身份SDK Task已完成、平台只有TURN_WAITING_USER的未签边界。
- 责任层：Runtime根结算与Solution输入轮/来源适配；先区分已有合同、真实实现缺口和采集窗口，不归因模型或框架。
- 当前源：W 6b452105c72e7e650cc58644b76ce0d70cfcd5f0，codex/jiuwen-mainline-1101；R cf789aec443cb7e42ecd87e6a346307e51776196；S 13030d858547decaf55580f33380f7188e614cf3；Core ac36747815034ea49af25e66f4887544a9be3696。已实核分支/HEAD/status，R/S/Core干净。候选沿139b，manifest 36caa3176e5d4c6d324812644d46b6055ac35399aee3041740a01ba82f53e314。
- 可失败判据：以原合同确定外部用户轮和内部callback的身份/冻结边界；把139单一context的原始SSE、Task、持久Work/ACK、边界snapshot、SQLite事件与H2事实对齐，不能把Root Task完成反推已存在平台完成事件。若已有合同要求终态来源，须给出真实公开入口可复现的缺口；若没有此合同或需变更不可变事件/身份协议，明确缺口并给可审查方案，不擅改历史事实。
- 直接回归：优先只读现行139原件、P161/119及RootSettlement/InputTurn相关实现和既有测试；需要补验证时仅在新的自有输出/私仓执行定点测试。扩测写清源码/依赖/失败或原门理由，不重做135/136/138/139已闭子门。
- 原生准出：若未改生产且只裁定来源合同，使用已绑定139原件，不新建候选或启栈；若落实原合同内修复，按真实影响完成新源fresh及新候选/隔离新输入原生，资金窗口仍独立。旧pending、旧库、原manifest不写。
- 停止点：140来源合同与根因报告、必要修复/覆盖及明确下一步；新的大协议选择或缺必要来源才对齐。正式94及AGT-020不自动改签。

## 允许文件/资源、复用与阻塞

初步允许W当轮计划、来源诊断/测试/精选证据和00/79/119/总用例/交接同步；R/S/Core只读追踪。源码修复仅在根因和现行合同明确后登记具体文件，不接管外包UI/gateway。主线仍单写，不起Agent、不新worktree、不推远端、不自动合并。临时诊断放tmp/test/p02-source-140-1104；保留139原件，只读开SQLite；H2仅在核无持有进程后冷态IFEXISTS读取，不搬历史事实或重置认证。

139候选、所有源码/组件/银行门先核适用性后复用；本轮不因文档HEAD变化重建。2026-11-04实测C盘空闲16.272 GiB、D盘5.366 GiB；未获清理授权，不删除任何产物或数据库。需要大规模复制前重核空间。

## 环境及阶段记录

按主人2026-11-04新版规则，已逐条核pwsh/ls/sort/find第一来源；pwsh 7.6.5，Coreutils首位均为Program Files/coreutils/bin。Validate-PwshCoreutils.ps1新会话actual0：12个global Function、转发定义、UTF-8、精确管道3及Unicode均通过，无安装/升级或profile改动。后续每次coreutils命令先显式加载运行中profile。

用户AGENTS.md当前SHA 0d42f9afeb44d7cdb43f6dd35c5ff91fa99c8ce49a1d9469909a850f869e2179；.cursor/rules/pwsh-coreutils.mdc当前SHA b36bf59e91a1fa9dbe951b9d4466139eacd9b1237bb8de221f757a6232601b11。以本轮收到的新规则为准，不覆盖、不暂存。

定位开始：先核InputTurnBoundaryFactory的单次冻结和INTERNAL_CALLBACK身份、实际Root结算路径及既有RootSettlementOutboxRestart测试；尚未判定需要生产修改。各执行段以真实回执记录起止/exit，CPU及计费未知。


## 定位结论与待裁决停止点

140只读合同核对完成、生产方案待主人裁决：139同context初流INPUT_REQUIRED、后续Root/Leaf Task COMPLETED；源1.1等待事件SENT/attempt1，H2会话和轮次均waiting_user。冻结事件ID按producer/session/turn确定，内部callback保留旧事件；当前同源S已执行8项RootSettlementOutboxRestart测试明确内部callback不发新完成。因此不是重投遗漏，不能覆写旧事实或伪造第二用户轮。技术等待与真实用户等待的来源边界需新显式合同；推荐A延迟唯一最终输入结算，B为独立Root生命周期来源。140最终只读审计actual0/4.312秒，两库SHA及139manifest未变，四关键类来源绑定通过；首轮审计误判system-out actual1保留。未改R/S/Core/银行生产，未重跑Full、建候选或开业务服务，资金NOT_RUN。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。唯一下一步是主人选择140方案后冻结细化接口与实施范围；不重问Redis/H2/138归档选择，不碰旧pending。

证据：docs/tests/observability/evidence/jiuwen-source-140-1104；140方案和方案与报告。大方向未选择前，保留当前默认及原事实，不以修bug名义改变单输入冻结/跨callback生命周期。
