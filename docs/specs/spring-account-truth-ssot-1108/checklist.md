# 验收清单 — Spring 侧账户真源加固（1108）

- [x] 显式路径三来源及失效文件不回退已有组件覆盖，优先级见下方。
- [x] 自动发现命中时打 `WARN` 并标记 `AUTO_DISCOVERED`（含「不得用于正式双栈」提示）
- [x] Spring 启动回执含绝对路径、SHA、source 与 origin。后续窗口已见 COMMAND_LINE，单独运行已见 ENVIRONMENT_VARIABLE。
- [x] `scripts/wealth/db_helper.py` 与 Java 同一配置键：实测 Python 与 Java 解析到同一绝对路径、同一 sha256（`ae0532…727f5`）
- [x] 驱动级只读打开：`open_mode=1`（`SQLITE_OPEN_READONLY`）；实测 `INSERT` 抛 `[SQLITE_READONLY] Attempt to write a readonly database`
- [x] `current/forAccount/activeAccounts` 的 SQL 均显式带 `customer_id = ?`，无客户条件不具备可用代码路径
- [x] `ACC_SHEN_01` 停用或缺失时不回退到 `ACC_HUANG_01`：落到同客户 `ACC_SHEN_02`；旧 SQL 对照组实测会选 `ACC_HUANG_01`
- [x] `provides-fields` 只声明 `[余额, 可用余额, 剩余金额]`；`unavailable-fields: [总资产, 持仓]`
- [x] `ACCOUNT_ASSET_ANALYSIS` scope 不再宣称前置余额查询已提供资产合计/持仓
- [x] `ConditionFieldProviderResolver` 别名只连同意图字段；`总资产/持仓` 的 `resolveAliasFields` 为空、`isDeclaredUnavailable` 为真
- [x] 已核源码 `ConditionEvaluator` 的 unavailable 判断早于直接提取、别名和 LLM 兜底。执行级负控见下表。
- [x] 余额查询答复在「总资产/持仓」问法下如实说明未接入，且不含 `总资产：`/`持仓明细：`/「无法理解」字面量
- [x] 库路径三种来源均生效：命令行 `--workflow.bank.account.db=` → 环境变量 `WORKFLOW_BANK_ACCOUNT_DB` → 系统属性；由 `AccountTruthEnvironmentBinder` 从 Spring `Environment` 取，优先级实测（`command-line`/`env-var`/`system-property` 三例分别命中 `COMMAND_LINE`/`ENVIRONMENT_VARIABLE`/`SYSTEM_PROPERTY`）
- [x] 金额为 decimal string：`"85300.50"` / `"200000.00"`（整数补两位）/ `"285300.50"` / 空列表 `"0.00"`；源头 `BigDecimal` + 显式 `setScale(2, HALF_UP)`，JSON 不再是 number
- [x] Spring MockMvc 已覆盖 v1 响应，后续 P10 真实 HTTP 已证金额字符串。最终两栈逐字段核对见下表。
- [x] `summary.availableTotal` 由后端按客户 + 响应币种 + 全部 ACTIVE 账户计算（实测 285300.50；黄志强 1550000.00 且不混入沈砚账户）
- [x] 数据源不可达返回 503 `ACCOUNT_SOURCE_UNAVAILABLE`，不返回空列表；身份缺失返回 400 `CUSTOMER_IDENTITY_MISSING`；确无账户才 200 + 空列表
- [x] 定向测试 27/27 通过，构建产物写在 `tmp/test/maven-targets/root/target-20261109-ssot`
- [x] `scripts/wealth/db` 无改动；未 commit / push / merge
- [ ] 真实 HTTP 问「总资产」「持仓」及当前闭包端到端验收待执行。

## 收口补测

| 用例 | 输入与层级 | 判据 |
| --- | --- | --- |
| 路径 | 分别以 CLI、env、JVM 属性启动，另传相对路径或不存在的高优路径。Python 从另一 cwd 启动 | 两栈 Java 与 Python 正向实际读同一文件。相对路径或失效显式配置拒绝。CLI 与 Python env 指向异库时窗口预检拒绝 |
| 归属和默认卡 | 两客户，各自 active/disabled 账户；移除或停用首选，传他人账户及伪造客户端身份 | 余额工具、API、默认卡、扣款选项的账户 ID 可对账；同客户稳定回退，外客户不可见 |
| 只读与失败 | 用实际依赖在隔离库写入，另测缺文件、损坏/缺表、身份缺失、确无账户及真零 | 写入被驱动拒绝，库保持原样。503、400、200 空列表和 200 真零各自保留，失败响应无金额，页面金额空态无货币单位 |
| 金额与混币种 | 同一客户两笔 CNY、一笔非 CNY，库侧含超两位小数样本；另用 API 契约夹具传超过 JS 安全整数的精确字符串 | 列表全量，count 等于列表长度，合计仅对响应币种逐项按规则求和，UI 不把全量数当合计纳入数；从库读出后至 wire 保持十进制，API 夹具经 UI 保持精确。现有 SQLite REAL 的存储精度单独注明 |
| 缺能力 | HTTP 问「总资产」「持仓」，组件分别提供同名数字、余额别名和可用 LLM 兜底 | 回答说明未接入；条件为 `NOT_EVALUABLE`，直接提取、LLM 兜底及依赖动作均未发生 |
| v1 端到端 | 新 UI 产物经实际代理请求两栈，保留网络响应、DOM、截图和制品 SHA | 规范路由两栈 200；逐字段比类型、ID、默认卡、币种、精确字符串、unsupported。`asOf` 核格式、采集时段和现行容差。旧路由只在迁移条件满足后以实际新 JAR 验证退役 |

## 本轮定向结果（2026-11-09 外包续作）

| 收口补测项 | 本轮状态 | 证据 |
| --- | --- | --- |
| 相对路径 / 来源冲突 / 失效文件 | 相对路径、盘符相对、根相对、失效配置**已测**；CLI 与 Python env 指向异库的窗口预检仍 NOT_RUN | `AccountTruthProviderTest` 11 项、`AccountOwnershipAndBalanceChainTest` 11 项 |
| 归属和默认卡 | 两栈 + UI 对账 `ACC_SHEN_02` **已测**（`isDefault=false` 如实反映表内标记，UI 以账户 ID 兜底） | `AccountListServiceTest.disabledDefaultAccount...`、`AccountView.test.tsx` |
| 只读与失败 | 只读写入拒绝既有；失败空态**已加**渲染级断言：不出现 `¥` / `元` 贴「未接入」 | `AccountView.test.tsx` 3 项 |
| 金额与混币种 | 两栈混币种 3 账户、合计仅 CNY、逐行量化、超长 decimal string **已测** | Spring 8 项 / adapter 7 项 / UI `accounts.test.ts` 3 项 |
| 缺能力 | 执行级负控**已测**：同名数字 + 余额别名注入仍 `NOT_EVALUABLE`、LLM 零调用、步骤不折叠 | `ConditionEvaluatorUnavailableFieldTest` 2 项 |
| v1 端到端 | **NOT_RUN**：新 UI 产物经真实代理的两栈网络响应 / DOM / 截图 / 制品 SHA、旧别名退役的浏览器网络、原聊天路径 POST | 仅组件级「旧别名 HTTP 404」已测；真窗按 P10 T11 |

结论：账户合同的**源码与组件层**已收口；**运行层与正式案**未按本轮结果改写，正式 94 案数字不变。

## 真窗端到端回填（2026-11-09 `p10w-1109-2315`）

- [x] 收口补测表的「v1 端到端」已由**新 UI + 无别名新 JAR + 真实代理/浏览器**跑通：两栈直连与代理 4 端点 200、v1 逐字段零 DIFF、金额 decimal string；旧别名 404；两栈账户页 DOM 显示 `¥85,300.50元` 与 `285,300.50`，失败分支不回退静态金额（见 P10 `checklist.md` L 节）。
- [x] 启动回执 `CONFIGURED / COMMAND_LINE`、绝对路径与 SHA `ae0532b7…` 在真窗中复现；CLI 与 env 双注入同值。
- [ ] 混币种、默认卡停用、真零、相对路径的**真实 HTTP/浏览器**负控仍只有组件级证据；真窗级 NOT_RUN。
- [ ] 真实 HTTP 问「总资产」「持仓」及购买入口不执行：仍 NOT_RUN。
- 结论：账户合同在**运行层的正向链路**已验；负控与不可用字段执行门仍停在组件层，不据此改正式账本。

## OFF 态与故障注入回填（2026-11-09 `p10w-1109-2330-off`）

- [x] OFF 态（同闭包）：两栈 `/api/bank/accounts` 仍 200、`85300.50` 不变、金额仍 decimal string——账户库真源在关态同样稳定。
- [x] **故障注入（真实停服）**：只停本窗 legacy-backend 后，UI 代理取数失败，账户页显示裸「未接入」并给出失败原因，金额值位无 ¥/元、无 0/—、无静态金额——「失败四分支不回退静态金额」由真窗 DOM 实证（此前只有组件级渲染断言）。
- [ ] 混币种、默认卡停用、真零、相对路径的真实 HTTP/浏览器负控：仍 NOT_RUN（需专门数据集另窗）。
- 结论：账户合同的失败降级路径升级为**运行层实证**；数据形态类负控仍停组件层，正式账本不动。
