# P02 持久push施工计划核对记录（119，1103）

结论：118设计经主人“继续下一步”进入119接口/分步计划；本轮不重复请批Redis方向或118。119计划交付待核对，全部实施checkbox未勾选，44族仍NOT_RUN。未运行产品测试、构建、install、HTTP或任何业务进程；没有源码修复/新候选/native/正式转签。

## 1. 实际来源及范围

W起点b611387c5717171575c829365c8340df39e2399a，branch codex/jiuwen-mainline-1101；R72c34f9d34b549a47e2797deb51fa5d3574da196、S e56c9daed9160c9903d71fbaaa962afb823af15b、Core ac36747815034ea49af25e66f4887544a9be3696，开始均clean。W用户AGENTS预存修改保留，不暂存/纳入本包检查；外部R107任务、现役资源/旧pending及默认M2未动。

现场来源见[start-heads.json](../tests/observability/evidence/r37-p02-push-plan-1103/start-heads.json)。本次读取32个实际源码/POM/测试载体入口，逐文件字节SHA、repo/HEAD及Root修改位置在[source-inventory.json](../tests/observability/evidence/r37-p02-push-plan-1103/source-inventory.json)。这不是32个缺陷/测试，也不是全仓/全依赖快照；本轮没有产品运行，不能把它冒成测试前后证据。

实际Maven入口仅读116 runtime-install/solution-fresh-final/bank-sdk-fresh-final和117 sender-receiver-fresh的command.json，不执行历史命令。主线实际候选prepare会新建worktree，本轮及后续本施工包均不得自动调用；新候选/native留下一独立单元按原必要门实例化。

## 2. 核对发现与处置

| 来源/问题 | 计划/用例处理 | 证据层与剩余 |
| --- | --- | --- |
| 原SDK processed在sender后；旧恢复noop push | T3非阻塞候选+独立ACK源有界发现，纯读核验不调用写ACK方法 | 复用118实际SDK时序；新实现NOT_RUN |
| Root并非只有callback写shadow，CAS/结算/successor/失败恢复/删除会影响保留 | T2盘点全部Root读写，单键私有envelope及真实ShadowVersion；未导出/未持久消费dispatch均pin | 新存储能力尚未实现；不能签生产已保护 |
| 公有Task metadata不能携受信proof；SDK写者不可被新队列替代 | 新PinnedRootTaskStoreView/真实S能力视图，SDK仍解包原delegate；新Root namespace与旧数据隔离 | 不改原SDK Task格式、Core或旧manifest |
| B118-002“一侧未开”易误导成远端在线准入 | T5角色SENDER/RECEIVER/BOTH及本地cap/受控协议声明；远端离线不挡Leaf启动，真实旧peer响应HOLD | 设计/用例澄清，原503恢复判据保持 |
| Root无push请求与异步SDK输入、后续continuation | T3允许明确opt-out角色，真实call/context及原CAS交接；新generation需新票据 | 不靠ThreadLocal/最近task/metadata旗标 |
| 生产A2ARemoteAgentClient从call.metadata构造callback id/url/token | T3真实客户端新模式用受控callbackFor，SDK config.id映射configVersion，旧模式不暗改 | 防测试Main独有能力；新mode仍NOT_RUN |
| R/S/独立银行实际POM未声明平台构建目录参数 | T6 create-only时间戳源码快照、保父POM/资源、同字节输入与native clean test；不伪-D或覆盖现役target | fresh/artifact/native分别，不把组件快照当冻结release |

接口已细化受控服务对/key引用、前置配置绑定、只读源资格、work lease/fence、Root envelope/receipt及生命周期。记录定义包含类型/身份与UNKNOWN分类，游标有界且实例绑定；验证产物私有构造，不新增Core witness。保留deadline/attempt先耗尽即EXPIRED、配额未知保守占用和HTTP已发不可撤回限制，不夸最终送达或任意exactly-once。

## 3. 计划自查与交付

计划为[接口与分步施工计划](../plans/Jiuwen-Java高码-P02持久push接口与分步施工计划-1103.md)，T1–T6按同一主线顺序执行，任务间紧密协议不外拆，不新Agent。自查逐项覆盖118§1–10及44族，真实旧测试文件名已核（S RunTree测试独立核），主责映射不漏项；未来新增类/driver明确标拟新增，不称既有入口。

Review Focus五项分别落T1身份哈希、T3/T5无push/远端离线、T3跨线程与原输入、T2所有Root写者、T2/T4已接纳未调度。T6规定最终同源fresh与真实银行矩阵；B118-044制品/native部分未省略，按下一独立候选单元原门执行，本包不能签完整P02。计划正文每步给测试/接口/文件/命令/准出；构造缺类的编译失败不计生产负控。

| 生产问题修复 | 测试与证据补强 | 正式案净变化 |
| --- | --- | --- |
| 0；R/S/Core/W产品及测试代码只读 | 接口/六任务计划、44族覆盖映射、对应设计/用例澄清、只读来源清单 | 0；85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE |

117自动原发送PASS、失败重投/Leaf重启两个FAIL-OPEN及三场actual1均保留；不借119文档检查签产品PASS。原SKIP/NOT_RUN不改；P01仍仅原M38候选/配置/输入。当前产品/native NOT_RUN，不另造产品FAIL；遇实现能力不满足时须真实FAIL/BLOCKED，不删必要门。

## 4. 本轮文档检查与停止点

只做编号/映射/文件名/链接、默认表格列数、限定秘密扫描及diff检查；索引原Dify历史赋值沿118精确单条豁免，禁止通配。首轮13文件文档检查真实结果：table_pipe_audit exit0、零真缺陷、3.508秒；secret_scan exit0、零未豁免、精确单条豁免一次/异常0、5.307秒；限定diff check exit0、1.633秒。44族连续唯一、T1–T6主责覆盖无遗漏/重复，实施checkbox勾选0，32个源文件首尾字节不变、R/S/Core HEAD与clean保持，用户AGENTS字节保持。完整argv/退出码/耗时及初次覆盖核对见[首轮检查原件](../tests/observability/evidence/r37-p02-push-plan-1103/documentation-checks.json)。

本段补记、检查原件入库及任务选择器明确后，对最终14文件再做文档/映射/真实旧测试名和选择器展开检查，最终原件保存在W/tmp/test/p02-push-plan-119-1103/final-documentation-checks.json；首轮原件不覆盖。重验理由仅为上述文档合同/元数据变化，没有产品/依赖变化，不跑产品测试。源码盘点/写作未逐段计时，耗时未知，不猜CPU/计费。

停止点：119计划交付待核对；唯一下一步是确认后由当前主线执行T1目标正负控及最小协议实现。该次核对来自writing-plans技能的“wait for that review before implementation”，不是重批118/Redis，也不要求重开工作树或另选执行方法。未新增任何产品验收门、未推动候选或现役操作。
