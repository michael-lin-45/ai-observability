# Jiuwen Core兼容基线比选与闭包源锁定（1019）

1019用户审阅后确认：完整Core308d7bb原0.1.16、Runtime5839b98、solution7de1c14三元组获确认；结果保留实验坐标仍0.1.17-obs-tool-result-1、manifest写明base0.1.16，Workflow用未改0.1.16。不抽f9fc268会话别名文件、不带未提交OtelRail、不装回默认M2。该确认仅允许完善实施计划模块清单和RED/GREEN安排；没有创建检出/构建安装许可，SOURCE_LOCKED_BUILD_PENDING不变。

用户已授权先比选完整已提交Core基线，再重新冻结闭包。本次选择完整`930@308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，Runtime仍`5839b98`、solution仍`7de1c14`。固定的是整棵已提交源码树，没有抽文件、使用OTel WIP或创建施工目录。机器清单见[evidence源锁](evidence/jiuwen-core-baseline-1019/source-lock.json)。

状态为SOURCE_LOCKED_BUILD_PENDING：已消除上一轮已知源码API冲突并固定可审计输入，尚未执行此精确三元组的构建/回归，不能把静态检查称为“完整兼容验收通过”。此前“基线选择需用户再裁决”已由本轮比选授权替代；后续只剩明确的构建与原生验证门，不再为同一选择重复询问。

## 1. 三个完整候选的比较

读取git archive中的已提交Java源码，只检查选定Runtime/app/spec/adapters的242份main源、solution相关ext与银行示例的262份main源。共抽取120个Core/harness/extensions显式import，在候选Core模块内核类型可达；另核确认轨、ReAct、工具执行、task-loop及Workflow关键调用。静态import检查不代替方法重载/泛型/链接和运行兼容。

| 完整候选 | Core源码版本 | 确认轨四API | 所需import缺失 | 选择 |
|---|---|---|---|---|
| f9fc26896046bbc9a8fb3e033202af574550e18b | 0.1.17 | 全缺 | 5 | 排除，保留历史审查证据 |
| 已抓取develop tip 99ba70c93c6e9e198897b5e727d550a9003d99b4 | 0.1.17 | 全缺 | 5 | 排除，不能因时间较新就替换 |
| origin/930 308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31 | 0.1.16 | 全部存在 | 0 | 选为两线完整源码base，等待精确组合构建 |

五个缺失类型为KvCacheReleaseRequest、旧包RerankerConfig、Session、AskUserRequest和PermissionCheckResult；均是当前消费者显式引用，不仅是确认轨一个类的问题。两个develop候选都有同类断层。930的完整Core模块1701份main源保留这些API。

本地otelrail-root-per-context分支也指向同一308d7bb，并非额外提交；930-otel检出中OtelRail仍是未提交修改，排除。引用名只用于溯源，锁定以完整commit/tree为准，不使用可移动的origin/930名字启动构建。

## 2. 冻结清单与版本语义

| 输入 | 完整commit | tree | 源码版本 |
|---|---|---|---|
| Core | 308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31 | 6fc40187fd3287619f99c06aebb55a0404607dba | 0.1.16 |
| Runtime | 5839b98cbc22c580b147d09b245abbbbdeefe7a4 | 9dcb21dd20109df106340aa162ccaa6adb92180b | 0.1.3 |
| solution | 7de1c14ebb3d43a6af7e9dec6f078af54cb7dc53 | cf6449fecc58af9c476157e451a971ee3668e044 | 0.1.2 |

结果保留线维持用户已批准的新实验坐标`0.1.17-obs-tool-result-1`；manifest必须明确其源码base是930原0.1.16，这个自定义版本名不表示来自上游0.1.17。修复件不安装成原0.1.16。

Workflow线采用未修改的930原`0.1.16`，不将它伪装成0.1.17，不带结果保留补丁。两条repository路径继续独立，默认M2及既有银行/80/P161仓不动。Runtime/solution默认Core本来就是0.1.16，Workflow线不为“对齐”制造无意义改动；solution runtime-ext中硬编码版本仍须改已有属性引用并提交。结果线的实际版本属性改为新实验坐标。

旧“Workflow使用未改Core0.1.17”及f9fc268准入在本轮源锁下作废；其余最小字段、只读业务、真实图、权限和取消边界保持。闭包创建/修改/构建不在本轮发生，后续实现commit及制品SHA届时另锁，不能拿base SHA冒充实现产物。

## 3. 不能只换SHA的接口补正

- 930的实际执行结果是公开record `AbilityManager.ToolExecutionEntry(Object result, ToolMessage toolMessage)`；不是develop的ExecutionResult。内部collector末参随真实类型更正，ToolResultEvidence最小字段和外部只读carrier接口不变。
- 非流式采集在railedExecuteSingleToolCall的真实executeSingleToolCall返回处及可信_skip_tool分支；流式还需覆盖railedExecuteStreamSingleToolCall中streamSingleToolCall的真实合并结果及skip分支。均在AFTER_TOOL_CALL改写前冻结真实结果，不把插件后写Map当原始事实。
- 子context由buildToolCallbackContext构造；本base在builder里带iteration/maxIterations，不是先调用initializeLoop。collector在该构造完成后绑定，不新增重置父状态动作。
- ReAct/DeepAgent/Executor/handler结果复制及OutputSchema路径继续全部覆盖；RailExecutor.execute的重试/force-finish控制不修改。旧develop的executeAfterBeforeToolCall/skippedResult定位只保留历史，不作为新施工位置。
- Workflow真实setStartComp/addWorkflowComp/addConnection/addConditionalConnection/setEndComp及invoke均存在；仍须新闭包实际编译执行来验证schema映射、排他汇合和子图。

## 4. 观测差异及证据使用限制

f9fc268带有develop上的会话alias双写补丁；930并不自动拥有这些改动。不得抽这几个文件拼入本次base，也不带OtelRail脏补丁。新Workflow图包装器显式带canonical session/run身份；原DeepAgent/LLM/工具是否完整归属仍以Runtime/ext真实桥和原生测试为准，缺失记缺源，不恢复未批准的下划线身份关联。

80号1016报告曾使用干净308d7bb Core构建并做hosted整链，但配套Runtime/solution是当时另外的dirty快照。因此它只能佐证本Core曾可构建，不能代替5839b98/7de1c14的C1至C5、CR12、原银行94案或本次Workflow五案。

## 5. 后续准入

在已授权实施阶段创建两套独立干净检出、提交最小POM/实现变更后，按各自Maven私有仓执行编译和测试。先核effective POM/非零测试选择，再核依赖树及classpath；发生API/链接不匹配就记录具体符号，不能复用旧jar掩盖。构建完成才能把状态更新为BUILD_VERIFIED；原生业务与UI证据另取得后才改正式用例行。

本轮静态探针实际退出0，未运行Maven或服务。正式94保持77 PASS/3 FAIL/13 NOT_RUN/1 SKIP。

## 6. 本轮交付检查

- 三仓commit/tree/POM SHA与git对象逐项核对均MATCH，源锁JSON可解析；没有构建或制品SHA被冒写。
- 余16案补充计划实测16行且16个唯一原编号；正式计数器exit0，仍94=77/3/13/1。
- 表格列数审计exit0，真缺陷0；本轮九份重点源锁/设计/计划/测试件秘密扫描0命中，git diff --check退出0。00的历史扫描命中不计入本轮九文件零命中声明。
- Core/Workflow实现及CR/WF功能检查未执行；源锁匹配、文档通过均不签原生功能PASS。
