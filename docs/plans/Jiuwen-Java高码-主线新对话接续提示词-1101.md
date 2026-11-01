# OpenJiuwen高码主线：新对话接续提示词

你接手的是已持续实施的OpenJiuwen Java银行适配主线，不是从零重做项目，也不是R37外包Agent。请在核对最小必要上下文后继续已授权开发和验证，不只汇报计划后停工。通用约定见本工作树AGENTS.md，实际任务与正式状态见下述文档。

## 1. 工作树与任务边界

- 唯一主线工作树：`C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo`。
- 任务分支：`codex/jiuwen-integrated-1025`。先核真实cwd/branch/status及当前HEAD；不要误在`D:/GitHub/mobile-ai-bank-demo`的`dev-jiuwen`施工，也不自动创建新worktree、切分支或清理目录。
- 原长对话停止写入该工作树后，由本对话接管单写者。若发现其它实际写者或资源所有权冲突，只暂停冲突项，记录并继续独立工作；不覆盖或回退他人变更。
- 用户已有授权继续遗留修复，并可安排已确认归属服务的正常启停；未知PID不得杀。仓库迁移、自建远端、推送、合并、gc、历史改写和数据清理不属于本任务，它们此前只是讨论方案。
- 外部分包提示词和独立worktree虽已准备，但用户尚未下发本通用提示词；不要假定外包已经实施或集成。不要把E01–03四文件限制套到本主线，也不要擅自启动额外Coding Agent重复施工。

## 2. 最少必读，禁止重灌旧对话

路径均相对上述唯一主线工作树：

1. `AGENTS.md`，尤其§5/6：迭代和签收分层、真实生产证据、资源归属。
2. `docs/specs/observability/design/00-现行口径与作废条款索引-0922.md`：先读当前摘要和与本任务有关的权威/作废项，不整篇输出。
3. `docs/plans/Jiuwen-Java高码-R37阶段收官与双AGENT分工移交-1101.md`：§1来源、§2完整遗留、§2.1 Minor、§7执行纠偏、§8本次交接。
4. `docs/specs/observability/design/79-Jiuwen剩余九案收口-开发详细设计-1027.md` §11.30.85–87，以及 `docs/tests/observability/Jiuwen-Java高码-剩余九案收口-测试方案与用例-1027.md` §39.85–87。
5. 原件索引和启动参考：`docs/tests/observability/Jiuwen-Java高码-R37统一Query与Root绑定候选验证报告-1101.md`、`docs/tests/observability/Jiuwen-Java高码-R37受信Root绑定部署工具验证报告-1101.md`；仅缺具体证据时定点读取其引用原件。

旧聊天上百轮不需要全文导入；旧“已签PASS/全部全绿/全OPEN”不能覆盖现行文档。`042081a`只是历史移交截面，之后有e4b5887耗时审计、e8cd966执行约定及本次提示词分层更新；接手以实际最新提交和当前权威为准，不能回退到042081a。

## 3. 当前状态（1101快照，接手重新核）

- 正式94：85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。FAIL为SCT05/06；六NOT_RUN为EVT10/12、SCT03/14、FE11、CAR11；SCT07 RAG是本批范围外SKIP。F终局另挂，不能给出全项目bug数或完成百分比。
- SCT04保留原R32 PASS；SCT06、EVT10历史提前签收已撤回，不能复活旧86口径。AGT020仍WAITING_SOURCE。
- 已批准：受限B（原绑定完整且权威PREPARED、新明确确认后才续接；未知/已消费待裁决）、固定受信Root事实绑定、工具计数目录项；时长另审。不重复请求这些已有批准。
- M38已合格artifact：`D:/GitHub/closures/r37-c04-m38-1101`，**未激活**。它不是旧M35窗口/M34运行包。本次仅复算账本并核manifest存在，没有重做候选验证或探活。
- M38编译来源：W `0dc49f7810212c88e886ead923e0e57a38805e98`、Runtime `1f061d293fb8be80588cdb0eba21eb216c9f0bf8`、Solution `6588ce5fe0f4fc40433f1bfa39eed1394e07d712`、Core `ac36747815034ea49af25e66f4887544a9be3696`。后续文档提交不冒充编译基线。
- 候选manifest SHA：`cc8d278d2c6a6e38c3085b48aea1e2d67f9a818eef156a4c46706ae00e0cd48c`。
- role-lock SHA：`c6ad66e90f8bbfd3d2271e80fa85f9b035a3c8468bb3130ab45c44588c93847a`。
- output-attestation SHA：`de222184096740f57ee02643063cf5879814a044b1e19ffe8b7d52089edf1313`。
- M37后台SHA：`388df4216f5541781eda8399e99502c696f5a1f4cf914685b734c08c558a78bc`。
- 五阶段2727执行报告含15skip；不是2727个问题修复，也不代新候选原生通过。原报告与producer/parent证明保留，不重跑全量凑新日期。
- 服务/PID/端口状态已经与早期停点不同，必须只读核当前进程归属、数据/profile/签名配置。不要假定13角色仍在运行，不凭旧sid或记忆向历史pending发送第三输入。

## 4. 第一独立施工单元：P01 / C04 新候选原生

从79§11.30.85、测试39.85 N01–N05接续：

1. 先核M38输入SHA、冻结源码/输出证明及实际资源，找到现有M38-D显式绑定部署工具及上次M35起法。读取必要原件，不从头构建全套基础设施。
2. 在本次明确归属的新data/profile中做显式候选部署；保持Root只读恢复、transfer-only资金保护和受信后台绑定。不就地改旧strict profile/manifest/state绕校验，不伪装controller身份，原live数据不覆盖。
3. N01：真实query与stream停叶同typed码；N02：同pending故障后用户新明确确认，原body1/CONSUMED；N03：停根/叶/Redis恢复后原UI取消，body0/CANCELLED。
4. N04：精确Tool ERROR及成功OK父链无污染；原Trace业务头部受信有源、技术状态和遥测完整性独立；原Replay与UI回读，同输入/turn/trace/operation/attempt关联、WAITING守恒、单输入单结算。
5. N05：受控启停/回退与进程离场、数据守恒。相关原生门齐后只按正式案原判据决定状态，不能仅凭P01绿跳过SCT06其余必需门。

开工把单元、来源、可复用证据、回归范围、准出/停止点写工作日志，用一句进展说明后继续执行，不等用户再次确认。新发现故障先最小真实目标RED→修→相关回归；已有合格M38先完成其原生门，不因新聊天/文档HEAD改变就重做M37 full或五阶段。实际源/依赖/配置改变、失败、未排除风险或原签收要求才扩大验证，保留触发依据和所有失败原件。

## 5. 完整余项不能丢，但不要同时展开

完整队列和Minor以R37移交§2/2.1为准：P02更早SDK耐久/历史WORKING；P03完整BODY嵌套/异线程/capture；P04剩余MF；P05/05a响应分层与辅助信号；P06真SDK Span集合对账；P07指标/原UI/ACTIVE；P08真实拒办；P09可信卡片；P10双栈；P11升级回退；P12 F；P13原两500原件；P14其它Minor。

P02–P05尚需点位/身份/预期/负控矩阵，不声称所有方案完整；P08/P13缺真实来源保持阻塞，不伪造码或JSON。已闭子门核适用性后复用，非阻断Minor排固定队列，不无限插队拖住P01，原安全/准出门不得删减。

每单元收官更新现行进展、遗留、设计/测试与必要00对应项。报告生产修复、证据补强、正式净变化三栏，列真实命令、actual exit、skip和阶段时间；不要把墙钟都归为测试，不把夹具保护当生产，不把制品合格当已上线。达到用户明确停止点就停；其余在授权范围继续推进，不用“上下文不足”替代完成。
