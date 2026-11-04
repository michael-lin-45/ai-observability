# 141 Source-v2 候选与隔离原生执行记录

## 独立单元与七要素

- 分档5：接续140-A T6的新完整候选及隔离原生门；已有A、隔离H2与模型授权继续有效，不新增资金权限。按当前AGENTS managed-rules 2026-11-05.r2/source-sha256 c6c17bfd027d8e3e073ddd370ccf4db946712ca7ffecbb6a2a5a695a592b6a12及docs/agents/src/06、07执行，未提交的用户规则不宣称已落地commit。
- ID/责任层：141；部署工具、Runtime/Solution装载、同turn来源及平台采集合同。R/S/Core生产本单元先只读，真实缺口按原授权修复并重新核受影响门；不接管外包UI/gateway。
- 源与实际依赖：W开工63d11ff47dcaf964c3fc67981b15ef4cf91374e6，分支codex/jiuwen-mainline-1101；R1c5b80639645301553a811ff3ad3cf8c96f27b80，S36e0f38269d4967ab755ccf1effe6e617d386ad1，Core ac36747815034ea49af25e66f4887544a9be3696。复用140-A同源完整fresh及银行B原件，逐源、XML、JAR核验后才复用；新freeze保留实际编译来源c7288ed4，不把文档HEAD记成编译HEAD。
- 可失败判据：显式Source-v2在Root实际装载且durable私有host满足；新输入技术等待不冻结TURN_WAITING_USER，保留原producer/session/turn/绝对期限；短诊断预算到期只诊断，Task/Root不假取消/完成/回滚，直到真实结算；最终原turn唯一Source Outbox事件且H2精确event_id/session/producer匹配，Root/Leaf及Work/receipt原件一致；缺失、错误状态、额外同turn事件、DEAD均判失败。
- 直接回归：部署schema3启用/旧schema1及2保持、未知值/预算/环境及命令覆盖负控；新候选完整冻结、实际内嵌与关键class来源。未变的140-A Full不机械重复。
- 原生准出：新独立H2、Redis数据、SQLite Outbox、日志与测试身份；从完整freeze启动，模型SenseNova显式绑定local配置，资金六角色false。真实新只读理财输入，记录初流、私有Root诊断、最终Task/Work/ACK/Outbox/H2与结束hash；只按自有PID/birth清退，保留真实exit。
- 停止点：141限定候选及Source-v2无资金原生报告；资金确认/取消、P11升级回退及其它P02/P03/P04/P12/P08/P13继续独立单元。正式94不变：85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期。

## 用例、集合、允许输入及必要重跑

沿139现有用例定义复用C01/C02/B01/B02/A01/N01至N05，新增141-N06只核Source-v2私有诊断与最终唯一结算，139旧执行不签新配置。部署profile新增schema3、BUSINESS_ARTIFACTS_V2及DELAY_REMOTE_FINAL_V2，只有Root启用input-turns来源新模式；短诊断预算1000ms用于本轮可观测到期，非执行截止。公有字段、日志文案与INPUT_REQUIRED均不能作为选择等待或终态的oracle；只观察私有typed持久Root与真实终态原件。若真实运行未覆盖到诊断窗，明确NOT_RUN该子项，不拼其它输入。

验收服务六角色intent、balance、transfer、wealth-advisor、wealth-purchase、general-assistant；必需平台后端、collector、两UI，依赖gateway，辅助reranker、Redis与supervisor；沿139的17端点预检，未知owner不停止。debit/credit未纳入本题不代表项目排除。六fat JAR、support/launcher/config、两UI和运行依赖完整真实复制，create-only拒覆盖。单轮只读问题“帮我推荐适合稳健型客户的理财产品。”，全新context/message，不操作旧pending。

短源码/输出根D:/GitHub/closures/j141-1105；运行tmp/test/p02-source-native-141-1105，候选tmp/test/releases/jiuwen-p02-141-1105/release。允许修改本轮计划/报告/精选证据、主线部署工具及其相关测试、00/79/119现行指针。默认M2、外包私仓、旧manifest/候选/历史或现役数据不写；不新worktree/Agent，不push/自动合并。

140-A五个完整Java阶段、当前银行六矩阵已闭且源/依赖未变，核原件后直接复用其fresh输出；只因新运行配置创建新release，无理由不重编。136平台/UI制品沿原证书重核；用户改动application.yml的生成模型配置仅由local受控引用和运行环境绑定，记录原编译来源及实际覆盖，不覆盖/暂存用户文件。若发现其它影响本题的字节差异，按实际影响处理，不伪称全树不变。

## 执行/问题跟踪

开工实际cwd/branch/HEAD/status已核；140-A闭门保留，尚未冻结141或启动原生。当前规则已由单体迁至docs/agents/src，按新入口读取，不覆盖规则文件。发现部署工具尚无Source-v2显式profile，先补schema3与覆盖拒绝，再实际冻结。生成模型local配置已见SenseNova占位值；RAG保留已可用qwen，不切备用、不迁移向量。计时记录真实分段墙钟，CPU/计费未知。

部署工具实现：public_profile schema3显式绑定归档v2、Source-v2与正毫秒诊断预算（最大24小时），只有Root输出新来源属性；环境及CLI不能覆写这两项，旧schema1/2不启用。模型名按显式参数、MODEL_NAME、local合并配置解析，移除固定旧qwen默认。三个相关工具suite本次实际exit0，墙钟38.813秒，完整stdout/命令/源SHA与资源离场见tmp/test/p02-source-native-141-1105/evidence/tools；未执行Java重编或原生。
