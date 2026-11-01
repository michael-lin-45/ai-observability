# R37外部Coding Agent：独立分支回归补门任务书

你承担约20%的辅助覆盖任务E01–E03，主线负责生产、服务、候选与正式验收。此文件下发给你用于开始该分包；仅更新提示词的会话不启动代码任务。本任务书是具体分工，不是所有Agent的永久运行规范。

## 1. 最新仓库、工作树与启动来源

- 仓库主发布远端`github-self`：`https://github.com/michael-lin-45/mobile-ai-bank-demo.git`。旧origin/GitCode保留；本包不推任何远端。
- 你的唯一工作树：`D:/GitHub/closures/r37-external-coverage-1101`；分支：`codex/r37-external-coverage-1101`。
- 主线只读对照位置：`D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101`；主线分支：`codex/jiuwen-mainline-1101`。不能去旧1025工作树、主目录dev或其它closure源树施工。
- 两个Agent共享仓库和起点，不共写分支/工作树。稳定集成来源为`101dba686fe0ab8f2fddf27f2db8bf740cea8ec5`，共同交接提交唯一取自`D:/GitHub/closures/r37-external-coverage-1101-readiness-integrated-v2.json`的`startCommit`。
- 旧起点51ffeaed、旧v1 readiness中的1025主线路径和cache状态仅为历史，不再作为本包启动来源。本次提示词提交后由主控把尚未开工的外部分支快进到共同交接提交并create-only生成v2记录，v1不覆盖。
- 开工先读本树AGENTS§5/6、00当前相关摘要、R37移交§3/6/7及本任务书；旧文档中的位置/起点字段以本任务书与v2替代。通用约定不扩大下方四文件权限。
- 首次开工必须核实际cwd/branch/HEAD/status与v2匹配，HEAD等于startCommit且tracked worktree clean；后续自己的提交必须从该起点延伸，只包含本包四文件。若readiness缺失/不符或已有不明修改，只报告并暂停受影响项，不自行merge/rebase/cherry-pick/reset或另猜checkout。主线HEAD后来前进不要求你跟着换基线。
- 你不是代码库唯一工作者；不覆盖、回退、移动或整理他人内容。主线持有服务/DB/端口，外部不得触碰；共用Git对象库不等于共享工作文件、index或可写依赖仓。

## 2. 四文件所有权与任务顺序

你只拥有以下四文件，不追加“顺手修复”的生产、构建或全局文档文件：

1. `test/observability/jiuwen_trace_recovery_window_test.py`（E02修改）。
2. `test/observability/jiuwen_recovery_window_restart_test.py`（E03新增）。
3. `observability/backend/src/test/java/com/observability/service/TraceRootFactBindingFailurePropagationTest.java`（E01新增）。
4. `docs/tests/observability/Jiuwen-Java高码-外部分包回归补门报告-1101.md`（新增报告和case matrix）。

顺序E02→E03→E01，每项小步提交并记录实际HEAD。生产当前基本行为正确，任务是补覆盖，首跑绿合法；不要为虚构RED改生产。真实失败先区分夹具/产品，保留最小复现并交主线；不删断言凑绿，也不由fixture先HOLD/return或伪造业务幂等/决策证明生产保护。

### E02：完整descriptor的精确负控

从完整合法12字段outer descriptor建正控，深复制每次只改一个字段：schemaVersion=true、false、1.0、字符串、null逐项拒绝；profileId/systemKey/entryProfileId分别错值和非文本。文件入口变异后重算descriptor SHA，不能因旧hash或少字段先拒绝而伪称精确类型覆盖。全部负控不spawn，完整合法对象仍过。不得修改生产overlay或放宽原validator。

### E03：原restart保留实际overlay生成结果

从实际installed M35 recovery overlay为Root、transfer、其它角色产生command/env，写synthetic owned记录，再调用原`run-jiuwen-native-window.perform_control restart`，仅用fake Process/spawn捕获。分别断言Root恢复域、transfer-only money、统一Redis、清理继承后的环境与生成结果完全保持；一次spawn、无重复flag/全局污染、controller.__file__/money loader不变。原restart复用已经生成的command/env，不会重新prepare_launch；不得为错误测试改成重跑prepare。M38 backend Popen每次重施受信绑定属于另一个合同，不混签。

### E01：真实公开读取链异常传播

自有H2仓储和真实TraceQueryService，经公开`findTraceDetailForRead`依次注入directory.systems、producer映射、fact查询、turn查询四故障，断言异常传播，不能返回UNKNOWN/WAITING_SOURCE成功对象。补健康、合法缺源及未授权在绑定读取前截止对照；区分启动期统一TRACE_ROOT_FACT_BINDING_INVALID包装与运行期库异常。不要调用私有方法代替公开入口、不添加生产测试开关、不用live DB。不复用会被别的测试AfterAll删除的静态profile文件。

## 3. 验证范围与资源隔离

- Python只跑这两个目标族，临时合成制品/fake Process，不跑原生栈或整个test目录。源码和执行模块路径须来自本树/声明的只读冻结输入，不隐式import旧工作树版本。
- Java只跑E01及`TraceRootFactBindingTest`、`TraceRootFactBindingConfigurationTest`。迭代定向，稳定后一次本包默认fresh时间戳目标验收；不跑整个后台、Runtime或六SUT，不默认重打候选。
- 专属Maven仓：`D:/GitHub/closures/r37-external-coverage-1101-cache/repository`；专属临时目录：`D:/GitHub/closures/r37-external-coverage-1101-temp`；Maven输出仍位于本外部工作树的tmp/test。v2的cacheCopied=false表示Java尚无完整依赖复制证明，即使目录存在也不冒已就绪。
- 已验证可读缓存来源为`D:/GitHub/closures/jiuwen-branch-integration-1101/repository`，只读使用其内容真复制到自己的专属仓，并保存源/目标/复制真实exit及完整性回执。不hardlink、不写共享M2、不install、不改settings或global env。原readiness不可覆盖；复制完成另建本包回执。本包可先做Python，Java前再复制，不因等缓存反复重做Python。

下面是从你的工作树根执行的目标入口；Java须先满足专属缓存前置：

```powershell
& 'C:/Python312/python.exe' -m unittest discover -s test/observability -p jiuwen_trace_recovery_window_test.py
& 'C:/Python312/python.exe' -m unittest discover -s test/observability -p jiuwen_recovery_window_restart_test.py
& 'D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd' -o -f observability/backend/pom.xml '-Dmaven.repo.local=D:/GitHub/closures/r37-external-coverage-1101-cache/repository' '-Dtest=TraceRootFactBindingTest,TraceRootFactBindingConfigurationTest,TraceRootFactBindingFailurePropagationTest' test
```

按本机实际已验证Python入口执行并记录版本/路径；Windows显式UTF-8，真实exit而非尾行。不得以固定build目录结果作为本包最终fresh验收。只有真实失败、源/依赖变更、未排除影响或原门要求才扩大相关回归，并说明理由；失败Full不拼旧Full。

## 4. 禁止事项、交付与停止点

禁止启动LLM/原生栈/collector/UI、资金输入、触碰live H2/Redis/Outbox/Core pending、重建/激活candidate，禁止修改manifest/role-lock/profile/指标目录。M36独立Runtime不属于本包。禁止改00、79、AGENTS、总计划、遗留表和正式94。当前正式口径85/2/6/1、AGT-020 WAITING_SOURCE仅为交接快照，外部无权据测试绿回写。

无需先返回审批式七要素清单；在自己的工作日志记单元/来源/失败判据/回归/准出后继续已授权任务。记录真实命令、actual exit、原XML、case verdict、源前后SHA、skip及阶段时间。当次原件放本树tmp/test，只有允许的专题报告写精选矩阵；非阻断Minor逐ID登记，不无限插新模块。受限B、Root绑定、计数目录已有批准，不重复请示，也不据此获得本包外生产权限。

完成后只提交四个授权文件，报告三个门各自覆盖与未完成、发现的生产问题、测试补强及完整commit列表。正式案净变化固定为无权改，不把三包或JUnit数量写成三案关闭。交主线review和组合验证；不自行合并/变基/挑拣主线、不推任何远端。全部三项交付后停止，不擅自接P01或其它功能包；缺资源/所有权只停冲突项，不kill未知进程。
