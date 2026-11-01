# P01 / C04 新候选原生整改执行记录（1102）

## 本轮独立施工单元

- 问题：P01，接续79§11.30.85与测试39.85 N01–N05；责任层为业务协议、框架适配与共享平台分别取证。
- 开始：首个已记录时钟为2026-11-02 02:00:21（Asia/Singapore）；此前精确起点未知，不估算CPU或计费。
- 当前来源：工作树 `D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101`，分支 `codex/jiuwen-mainline-1101`，接手HEAD `1cd9cba57cd3449f2ddb2df361a096b797d64d14`，初始工作树干净；与v2共同起点相同。
- 候选：`D:/GitHub/closures/r37-c04-m38-1101`，编译W `0dc49f7`、Runtime `1f061d29`、Solution `6588ce5`、Core `ac367478`。manifest、role-lock、output-attestation及实际依赖逐项待本轮重核，不把当前文档HEAD作为编译pin。
- 可失败判据：N01真实query/stream停叶typed同码；N02原pending新明确确认后原body=1、CONSUMED；N03停根/叶/Redis恢复后原UI取消，body=0、CANCELLED；N04精确Tool父链、受信Trace业务来源与独立完整性、原Replay/UI及身份/WAITING/单输入单结算；N05受控启停/回退、实际进程离场与原数据守恒。任一缺原件即未闭，不以工具绿代原生。
- 直接回归：先M38冻结输入/输出/启动合同适用性与合并差异，再本轮独立data/profile的N01–N05；不为换会话重复M37 full或M38五阶段。
- 原生准出：沿用79§11.30.85、测试39.85及SCT06其余必要门；P01通过不自动转签SCT06。
- 停止点：每个独立门记录后继续已授权队列；缺外部来源、不可逆动作或新的大方案选型才停相应项。不得改旧manifest/profile/state绕验证。
- 允许：主线生产整改、主线设计/测试/账本、独立候选/原生资源协调；已存在M38闭包与M35起法只读核验。外部四文件留给外部，不另启动Agent，不自动合并或推送。
- 可复用：M38 artifact资格、M38-D工具、M38-B01后台预检，须先核源/候选适用性；旧PID/端口/pending不复用。
- 必要重跑理由：N01–N05在M38未执行；Git合并后台有真实源差异需先逐项分析，不能把合并验证冒旧包原生证据。
- 阻塞：待核，缺失如实分列；P08/P13既有缺源不补造。

## 进度与原件

2026-11-02 02:00:21：交接、队列、N01–N05、部署入口已读；尚未启动服务、构建或发送业务输入。当前正式账本仍按交接85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，未在本轮复算或更签。

## 三栏结果（随实测更新）

- 生产问题修复：无Java生产修改；本轮启动endpoint来源错位已操作整改。
- 测试与证据补强：P01 N01–N05在本M38候选上通过。
- 正式案净变化：0；P01子门通过，不扩签C04完整门/SCT06。

2026-11-02 02:12:10：M38原15制品、478 UI锁定文件、三仓源锁及producer历史匹配，真实launcher与部署verify-only均exit0；13实际进程与flag已核。原UI首个输入遇模型endpoint403，未生成pending/permit/body。后续原件发现同sid共两次真实POST、两条TURN_FAILED/SENT；第二次请求发起者尚未归因，不宣称一输入重复结算。

用户质疑后核实：--workspace虽为新树，沿用M35的--vault仍指主目录，其旧默认endpoint与新树不同；模型来自冻结launcher默认qwen3.7-flash。保持同凭据/模型仅换新树endpoint的真实诊断请求200且有文本。先前“模型不可用”的推断撤回，定位为启动配置来源错位。记录runtime-configuration-second，不改旧manifest/profile/receipt或共享配置。13角色通过原控制协议stop并留真实exit=1，supervisor经PID+birth核后终止；02:12:10同data/profile恢复，以显式MODEL_API_BASE取当前工作树配置。候选、资金/恢复范围不变。下一从新sid执行N01–N05，不拿前次失败与新腿拼签收。

读取器失败留档：首次javac argfile反斜杠转义exit2；第二次通配classpath未展开exit1；检查入口/参数后改正斜杠与显式classpath，第三次exit0。均为取证工具入口问题，无生产修复数。

2026-11-02 02:18：N01真实query HTTP500与stream HTTP200/error完整failure同码REMOTE_UNAVAILABLE、numericCode=null、isRetryable=false。原UI故障确认另为一个输入；两个原WAITING SHA、原capture与PREPARED owner/binding不变，body0。停叶期间为验证两种原HTTP序列化又发两次明确确认，合计三个失败输入，均单独保留，不冒成一次。恢复新明确确认后同operation/toolCall/attempt、body1、CONSUMED、六输入六SENT；原UI成功已读回。N03已停Root/transfer再重启Redis，18个Redis DUMP散列前后一致，原pending/许可/WAITING与body0守恒；同UI取消已发出，终态待核。

模型轮换授权（本轮用户明确）：仅额度不足时按qwen3.5-flash-2026-02-23、qwen3.6-flash、qwen3.6-flash-2026-04-16、qwen3.7-plus-2026-05-26、qwen-plus-2025-12-01次序轮换并记实际模型。当前qwen3.7-flash-2026-07-15可用，未轮换。

N05执行口径：退回已冻结M34基线，再恢复同一M38候选及本轮data/profile。M34原冻结launcher verify-only实际0、15制品与UI锁匹配，使用新rollback/native与源M35冷库真实复制，不运行历史pending、不发业务输入。M38原数据保留，回切后以同session终态许可与Outbox原件核守恒。此为P01部署回退，不代CAR11升级/数据迁移/外部门。当前M38及旧M35原数据分离，不将M38数据交给旧后台作无授权迁移。

2026-11-02 02:27：N01–N05本M38子门已全部实证；基线回退无业务输入且sourceOutbox0；回切后两个sid原facts/permit/body相等。三个整窗退出回执各13实际角色和supervisor均离场，端点释放，原M35库/候选15制品/478 UI锁首尾SHA守恒。完整原件保留，精选28件+INDEX提升。无Java生产修改，正式净变化0，94计数器actual0仍85/2/6/1。下一P02先细化真实故障/唯一写者/持久边界矩阵；不重建或复跑P01凑日期。
