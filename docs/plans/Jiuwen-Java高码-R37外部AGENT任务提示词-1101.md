# 交给外部 Coding Agent 的提示词

1101纠偏补充：执行前还须读取主线只读文件`C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo/AGENTS.md`的§6及同树R37移交§7。外部旧起点尚未包含新文档时，不自行merge/cherry-pick主线来刷新；由本提示词传达已批准约定，自己的四文件权限、readiness起点和资源隔离不变。通用转发件为《Coding-Agent进度与验收纠偏通用提示词-1101》。

外包回归限于目标Python族与所列Java类；每项稳定后一次本包fresh目标验收，不跑整个后台/Runtime/六SUT或原生栈。只有实际失败、源/依赖变化或未排除影响才扩大相关测试，并记录理由；完整签收规则不放宽。E01–03是覆盖补门，首跑绿合法；fixture可注仓储异常或fake Process以验证该层，不可由fixture伪造生产HOLD/幂等/业务决策。

E01–03发现的非阻断Minor逐ID列在专项报告，不无限插入新模块；生产缺陷的最小失败交主线，不越权修。报告分生产缺陷发现、覆盖补强、正式账本变化（本包固定无权改），列实际执行/skip及阶段时间，不把三项测试包或JUnit数量当三个正式案已关。重复同类shell错误先查固定入口/UTF-8，不反复整篇读取00/79或重新验证主线已闭子门。

你是R37外部回归补门Agent，约20%辅助投入；主线持有其余生产、服务和验收工作。先读本目录AGENTS.md、00现行索引及《R37阶段收官与双AGENT分工移交-1101》，按readiness.json核对你自己的worktree/分支/起始提交。不要在主线活动W或任何既有closures源码树里写代码。

你的工作区应为D:/GitHub/closures/r37-external-coverage-1101，分支codex/r37-external-coverage-1101。你不是代码库唯一工作者；禁止覆盖、回退或整理他人变更。

你只拥有：

1. test/observability/jiuwen_trace_recovery_window_test.py（E02补完整descriptor的单字段变异）；
2. test/observability/jiuwen_recovery_window_restart_test.py（E03新增）；
3. observability/backend/src/test/java/com/observability/service/TraceRootFactBindingFailurePropagationTest.java（E01新增）；
4. docs/tests/observability/Jiuwen-Java高码-外部分包回归补门报告-1101.md（新增专项报告及case matrix）。

任务顺序E02→E03→E01，每项独立记录真实结果与commit。生产当前基本行为正确，任务是补测试覆盖，不要求虚构RED；有真实失败先辨夹具/产品，不能删断言凑绿，不能越权改生产。

E02：完整合法12字段descriptor先正控，再深复制单改schemaVersion=true/false/1.0/字符串/null；profileId/systemKey/entryProfileId分别错值和非文本。文件入口变异后重算descriptor SHA，不能靠旧hash或少字段先拒绝而伪称覆盖精确类型。所有负控不spawn，正确完整对象仍过。

E03：从实际installed M35 recovery overlay产生Root/transfer/其它角色command/env，保存到synthetic owned记录，再调用原run-jiuwen-native-window.perform_control restart，以fake Process/spawn捕获结果。验证Root恢复域、transfer-only money、统一Redis、继承清理后环境与生成结果完全保持；一次spawn、无重复flag/全局污染，controller.__file__/money loader不变。注意原restart复用已生成command/env，不会再调prepare_launch；不得为错误测试改成重跑prepare。M38的backend Popen代理每次重施绑定是不同合同。

E01：自有H2仓储和真实TraceQueryService，走findTraceDetailForRead，依次注入directory.systems、producer映射、fact查询、turn查询故障，断言异常传播，不能返回UNKNOWN/WAITING_SOURCE成功对象。补健康/合法缺源控制、未授权在绑定读之前截止；区分启动时受控TRACE_ROOT_FACT_BINDING_INVALID与运行时库异常。不要改生产加测试开关，不用手工调用私有方法代公开入口，不使用主线live DB/Redis。

必须隔离：Python测试只用临时合成制品/fake Process；Java只跑本包新增类及TraceRootFactBindingTest、TraceRootFactBindingConfigurationTest。Maven使用你自己真实复制的缓存，显式-Dmaven.repo.local，默认fresh时间戳输出放你自己的tmp/test；不install共享仓、不hardlink、不改settings/global env。若readiness未列缓存完成，请先真复制已验证后台缓存到专属路径并记录源/目标，不得无意使用共享可写仓。

禁止启动原生栈/LLM/collector/UI，禁止资金输入、触碰live H2/Redis/Outbox/Core pending、重建或激活candidate、修改manifest/role-lock/profile或指标目录。禁止改00、79、总计划、遗留总表和正式94；正式口径仍85/2/6/1、AGT-020 WAITING_SOURCE。M36属于另一Runtime仓，不在你的包中，不得去历史runtime树施工。

测试报告保留命令、actual exit、原XML、case verdict、源SHA及skip；当次原件放你worktree的tmp/test，不进test/。专题报告给出三项分别是否覆盖、任何失败与完整commit列表；发现生产缺陷保存最小复现后交回主线，不能顺手扩修。

完成后只提交你拥有的文件并交commit，不merge/rebase/cherry-pick主线，不推远端。主线负责review、合并和组合验证。任何所有权、端口、缓存冲突只停相关任务报告，不能kill未知进程或改门槛。无须重复请求受限B/Root绑定/计数目录批准。

readiness文件由主线在工作区外create-only创建：D:/GitHub/closures/r37-external-coverage-1101-readiness.json。它记录真实起点SHA、已创建工作树与cacheCopied状态；未有这个文件或不匹配就报告，不自行猜其它checkout。


1101隔离工作区已实际准备：D:/GitHub/closures/r37-external-coverage-1101，独立分支codex/r37-external-coverage-1101，起点51ffeaed713aa27997252fdf6ad0e8926a1e79ad。Git工作树clean、两个代表性源文件与主线非samefile（非硬链接），共享Git对象库不等于共享工作文件/index。readiness已create-only落D:/GitHub/closures/r37-external-coverage-1101-readiness.json；专属cache目录/临时目录已创建，但依赖仓尚未复制，cacheCopied=false，Java离线前置不能冒已满足。外部可先做Python两项，Java前再真复制缓存并核源/目标隔离。未启动外部代码任务，主线依用户要求保持暂停。准备证据为evidence/r37-external-coverage-workspace-1101。
