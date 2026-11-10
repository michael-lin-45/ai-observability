# Spring 侧账户真源加固（共享库路径 / 账户归属 / 提示词与字段别名）

范围：只改 Spring 栈与共享基础（`scripts/wealth/db_helper.py`）。不改 Jiuwen adapter、不改 `MockBankingService` 的 P10 夹具分支、不改 `WealthProductQueryTool` 文案、不 commit / push / merge。

2026-11-09 评审定稿。已实施内容沿用，`7 明确待补差异及最终验收边界。Jiuwen adapter 与 UI 由各自 owner 按相同外部契约收口。

---

## 1. 共享库路径与只读语义（最高优先）

### 1.1 现状问题
- `AccountTruthProvider.configuredLocation()` 在未配置时按 `user.dir` 向上 4 层自动发现，跨 worktree 启动会各读自己副本（两份文件 sha256 相同但 `samefile=false`）。
- 只做了 `PRAGMA query_only=ON`，属语句级限制，不等于文件级只读打开。
- 无任何启动回执，窗口侧无法对账实际解析路径。

### 1.2 目标行为
1. **显式唯一绝对路径优先**
   - 解析顺序（高 → 低）：Spring 命令行参数 `--workflow.bank.account.db=<绝对路径>` → 环境变量 `WORKFLOW_BANK_ACCOUNT_DB` → JVM 系统属性 `-Dworkflow.bank.account.db=<绝对路径>`。
   - 命令行参数走 Spring `Environment`（`commandLineArgs` property source），**不再只读 `System.getProperty`/`System.getenv`**；由 `AccountTruthEnvironmentBinder` 按上述优先级取第一个非空值写入 `AccountTruthProvider.configure(...)`。
   - 正式窗口先验证原始显式值是完整绝对路径，再规范化和核对实际文件身份。相对路径、盘符相对路径、失效绝对路径均拒绝。当前实现仍会用 cwd 将相对路径转成绝对路径，列为待修。
   - **配置了但文件不存在 → 返回不可用（`NONE`），不得偷偷回落到自动发现**。这是"显式路径为准"的硬约束。
2. **自动发现降级为开发期兜底**
   - 仅在三路配置都为空时，才按 `user.dir` 向上 4 层找 `scripts/wealth/db/customer_risk.db`。
   - 命中自动发现时：日志 `WARN`，固定标记串 `AUTO_DISCOVERED`，并写明「不得用于正式双栈」。
3. **启动回执**
   - 新增启动组件，在 `ApplicationReadyEvent` 输出一行固定格式：
     `[AccountTruth] receipt db=<绝对路径> sha256=<64 hex> source=<CONFIGURED|AUTO_DISCOVERED|NONE> origin=<COMMAND_LINE|ENVIRONMENT_VARIABLE|SYSTEM_PROPERTY|AUTO_DISCOVERY|NONE>`
   - 不可用时输出 `db=UNAVAILABLE sha256=- source=NONE`，不抛异常、不阻断启动。
4. **文件级只读打开**
   - Spring 使用已实测的连接属性 `open_mode=1`（`SQLITE_OPEN_READONLY`），并保留 `PRAGMA query_only=ON` 作为第二层。旧 `setOpenMode(READONLY)` 路径已在实跑中出现 `SQLITE_MISUSE`。
   - 组件验证用当前驱动在自有临时库执行 SELECT 与写入负控，断言 `SQLITE_READONLY` 及库未变化。Jiuwen 的 `mode=ro` 由 adapter owner 在其实际制品依赖下独立验证。

### 1.3 Python 脚本同一配置
- `scripts/wealth/db_helper.py`：
  - `DB_PATH` 解析顺序改为：环境变量 `WORKFLOW_BANK_ACCOUNT_DB` → 脚本相邻 `db/customer_risk.db`。
  - 正式窗口的 Java 两栈和 Python 子进程均接收同一个绝对路径。Java 仍按已验证的来源优先级解析，CLI 与 env 都传时启动器断言二者指向同一文件；Python 显式相对路径拒绝。留存实际解析路径、文件身份和全 SHA。
  - 说明：任务提到的 `scripts/wealth/FUND_PURCHASE/db_helper.py` 在本仓库不存在；`FUND_PURCHASE/fund_purchase.py` 通过 `sys.path` 引入 `scripts/wealth/db_helper.py`，改后者即两侧生效。Python 仍以读写方式打开（购买脚本要写库），只读要求只作用于 Java 读侧。

### 1.4 改动文件
- `src/main/java/com/mobileagent/app/mock/AccountTruthProvider.java`（重写路径解析与连接）
- `src/main/java/com/mobileagent/app/mock/AccountTruthStartupReceipt.java`（新增，启动回执）
- `scripts/wealth/db_helper.py`（路径解析）

---

## 2. 账户归属（数据正确性，优先于展示）

### 2.1 现状问题
SQL 只有 `status='ACTIVE'` + 排序，无客户条件；`ACC_SHEN_01` 停用/缺失时会跨客户选中 `ACC_HUANG_01`（350,000.00）。

### 2.2 目标行为
1. **可信客户身份**：取 `banking.customer.customer-id`（`application.yml` 已绑定，默认 `沈砚`，可被 `BANKING_CUSTOMER_ID` 覆盖）。
   - 该值是当前 demo 的客户级可信身份；**不使用请求体里的 `userId`**（`BankController` 里它来自客户端，仅用于 trace，不参与账户选择）。
   - 传给 `MockBankingService` 的方式：新增 `@Value("${banking.customer.customer-id:}")` 字段；为空则视为无身份 → 返回不可用，不猜客户。
2. **SQL 必须显式带客户条件**
   - 默认账户：
     ```sql
     SELECT account_id, account_label, balance, currency
       FROM customer_account
      WHERE status = 'ACTIVE' AND customer_id = ?
      ORDER BY CASE WHEN account_id = ? THEN 0 ELSE 1 END, is_default DESC, account_id
      LIMIT 1
     ```
     第二个 `?` 为期望账户 `ACC_SHEN_01`（与 Jiuwen 侧同名常量对齐，仅作为"客户范围内的首选账户"）。
   - 指定账户：`WHERE status='ACTIVE' AND customer_id=? AND account_id=? LIMIT 1`。
3. **禁止跨客户回退**：任一查询无命中返回 `null` → 调用方渲染「无可用账户 / 未接入账户真源」，绝不回落到其他客户。
4. API：
   - `static AccountFacts current(String customerId)`
   - `static AccountFacts forAccount(String customerId, String accountId)`
   - 旧的无参 `current()` 删除，避免"忘记带客户"的调用点复活。

### 2.3 补测试（`AccountTruthProviderTest`，临时 sqlite 播种）
- 客户隔离：`forAccount("沈砚","ACC_HUANG_01")` → `null`；`forAccount("黄志强","ACC_HUANG_01")` → 命中。
- 默认账户缺失/停用：把 `ACC_SHEN_01` 置为 `DISABLED`，`current("沈砚")` 只能落到同客户 `ACC_SHEN_02`，不得出现 350,000.00 / `ACC_HUANG_01`。
- 数据源不可达：配置指向不存在文件 → `current(...)` 返回 `null`，且 `resolveLocation().source()==NONE`。
- 客户身份为空：`current("")` → `null`。
- 只读：`openReadOnly(db)` 后执行 `INSERT` 必须抛异常；库内行数不变。

---

## 3. 提示词与字段别名

### 3.1 `application.yml`
| 行 | 现状 | 改为 |
|---|---|---|
| 178 | `description: 查询账户当前综合信息（余额、持仓、资产构成）` | 只声明可用余额 |
| 182 | `provides-fields: [余额, 可用余额, 剩余金额, 总资产, 持仓]` | `[余额, 可用余额, 剩余金额]` + 新增 `unavailable-fields: [总资产, 持仓]` |
| 183 | `scope` 宣称总资产/持仓明细 | 保留 `持仓/资产/总资产` 关键词用于**意图识别**，明确「资产合计与持仓数据未接入」 |
| 261 | `ACCOUNT_ASSET_ANALYSIS` scope 宣称前置余额查询已提供持仓与近 3 个月收支 | 改为「前置步骤仅提供可用余额；资产合计/持仓未接入，收支明细需另查」 |
| 291 | 账单领域 description 含「持仓」 | 改为「账户可用余额、账单明细、收支模式分析」 |
| 393-394 | `bill_account_query` 说明宣称总资产/持仓明细/近 3 个月收支 | 只声明可用余额；其余明确未接入；保留匹配意图说明 |
| 454 | 风险评估示例写死「总资产128650元」 | 改为不含假金额的表述 |

不删除 `持仓` / `总资产` 关键词：请求要的是"识别意图并明确回答未接入"，不是"识别不到"。

### 3.2 字段别名收紧
- `SubGraphProperties.SubGraphConfigProps` 新增 `List<String> unavailableFields`。
- `ConditionFieldProviderResolver`：
  - 同时反查 `providesFields`（可提供）与 `unavailableFields`（识别但不提供）。
  - 新增 `public boolean isDeclaredUnavailable(String fieldName)`。
  - `resolveAliasFields` 只返回**同一意图**的 `providesFields`，且显式排除 `unavailableFields`；类注释写清"别名仅限同义、同账户、同币种范围"。
- `ConditionEvaluator.evaluateNumericCondition`：
  - 已有不可用字段判断须先于直接字段提取、别名和 LLM 兜底。测试注入同名数字或余额别名，仍应返回 `NOT_EVALUABLE`，并断言没有触发依赖该条件的后续动作。
  - 作用：`总资产`/`持仓` 条件不可用余额替代，也不走 LLM 兜底；下游条件步骤保持 PENDING/不可评估，**不进入依赖该条件的购买步骤**。

### 3.3 余额应答文案
`MockBankingService.accountBalanceQuery()` 在成功分支追加一行可用性说明：
`- 数据范围：当前仅提供可用余额；资产合计与持仓数据尚未接入，无法提供。`
- 不含字符串 `总资产`、`持仓明细`（与 Jiuwen 侧负向守门 `doesNotContain("总资产")` 保持一致）。
- 让"查持仓 / 总资产多少"命中 `BILL_ACCOUNT_QUERY` 后得到"数据未接入"的明确答复，而不是"无法理解"。

### 3.4 别名测试（`ConditionFieldProviderResolverTest`，手工构造 `SubGraphProperties`）
- `resolveAliasFields("剩余金额")` 只含 `余额`/`可用余额`。
- `resolveAliasFields("总资产")` 为空。
- `isDeclaredUnavailable("总资产")`、`isDeclaredUnavailable("持仓")` 为 true。

---

## 4. 构建隔离与验证

- 本工作树已参数化 `observability.build.dir`；执行仍显式传唯一目录，避免写并行会话的 `target`：
  `-Dobservability.build.dir=tmp/test/maven-targets/root/target-<YYYYMMDD-HHmmss>-spring-ssot`
- 验证命令（定向，不跑全量）：
  1. `.\mvnw.cmd -q -DskipTests compile -Dobservability.build.dir=<唯一目录>`
  2. `.\mvnw.cmd -Dtest=AccountTruthProviderTest,ConditionFieldProviderResolverTest,AccountListServiceTest,AccountListControllerTest test -Dobservability.build.dir=<唯一目录>`
  3. 只读核验结果需落到报告：`INSERT` 抛异常的实际异常类与消息。
- 报告写：改动文件、定向测试通过与失败数、surefire 路径、未跑项（全量/E2E/NOT_RUN）、`customer_risk.db` 未被修改（`git status --porcelain -- scripts/wealth/db` 为空）。

---

## 5. 明确不做
- 不改 `demo/mobile-bank-jiuwen-java/**`（adapter 已完成）。
- 不改 `MockBankingService` 里 `p10FixtureDataset()` 的产品夹具分支。
- 不改 `WealthProductQueryTool` 文案。
- 不改 `scripts/wealth/db/customer_risk.db`、不复制冒充真源。
- 不新增凭据；库路径配置只含路径。
- 不 commit / push / merge。

## 6. 账户列表接口 `GET /api/bank/accounts`（前端取数契约）

背景：前端已删除静态金额、改为调用后端契约，但后端此前没有该接口，前端真实取数为 NOT_RUN。本接口**不新建数据源**：客户身份与数据库都复用第 1、2 节的同一套（`banking.customer.customer-id` + 同一绝对路径的 `customer_risk.db`）。

### 6.1 端点与落点
- 路由：`GET /api/bank/accounts`（与现有 `@RequestMapping("/api/bank")` 同源，前端 `VITE_API_PATH` 直接拼接）。
- 新增 `src/main/java/com/mobileagent/app/bank/AccountListController.java`（`@RestController`）。
- 新增 `src/main/java/com/mobileagent/app/bank/AccountListService.java`（`@Service`），负责查库、汇总、组装契约、抛出失败态。
- `AccountTruthProvider` 由包内可见提升为 `public final class`（`current/forAccount/activeAccounts/resolveLocation/openReadOnly` 改 `public static`，相关 record 改 `public`），因为 `AccountListService` 不在 `mock` 包内且必须复用同一真源；不引入第二个 provider。

### 6.2 SQL
```sql
SELECT account_id, account_type, account_label, account_last4, balance, currency, is_default
  FROM customer_account
 WHERE status = 'ACTIVE' AND customer_id = ?
 ORDER BY is_default DESC, account_id
```
- **必须带** `customer_id = ?`，禁止跨客户返回账户。
- 币种不做过滤：`accounts[]` 列出该客户全部 ACTIVE 账户；汇总只按响应 `currency` 累加（见 6.3）。

### 6.3 响应契约（HTTP 200）
```json
{
  "contractVersion": "account-list/v1",
  "customerId": "沈砚",
  "scope": "ALL_ACTIVE_ACCOUNTS",
  "currency": "CNY",
  "asOf": "2026-11-08T20:15:00+08:00",
  "accounts": [
    {
      "accountId": "ACC_SHEN_01",
      "type": "DEBIT_CARD",
      "label": "尾号****1234 储蓄卡",
      "last4": "1234",
      "currency": "CNY",
      "availableBalance": "85300.50",
      "isDefault": true
    },
    {
      "accountId": "ACC_SHEN_02",
      "type": "DEBIT_CARD",
      "label": "<账户库原标签>",
      "last4": "<账户库原末四位>",
      "currency": "CNY",
      "availableBalance": "200000.00",
      "isDefault": false
    }
  ],
  "summary": {
    "accountCount": 2,
    "availableTotal": "285300.50",
    "computedBy": "backend"
  },
  "unsupported": [
    {"field": "holdings", "status": "NOT_CONNECTED", "reason": "customer_account 无持仓表"},
    {"field": "frozenAmount", "status": "NOT_CONNECTED", "reason": "customer_account 无冻结金额列"},
    {"field": "totalAssets", "status": "NOT_CONNECTED", "reason": "按当前口径不展示、未接入"}
  ]
}
```
规则：
- `availableBalance` / `availableTotal` 都是 **decimal string**（`"85300.50"`、`"285300.50"`、整数金额 `"200000.00"`），不是 JSON number；源头用 `BigDecimal`，DTO 用 `ToStringSerializer` 输出。
- `availableBalance` = 该行 `balance` 按 `scale=2` 显式 `setScale(2, HALF_UP)`：不做隐式舍入、不经过 double、不四舍五入成整数、不填占位值。
- `last4` 与 `label` 来自账户表，`isDefault` 反映表内标记。正常数据应使 UI 所选默认卡、余额工具实际账户和响应币种一致。默认卡停用、缺失及标记冲突时用账户 ID 对账，确保两栈与 UI 选到同一有效账户；发现冲突时先修复选择口径。
- 响应级 `currency` = 该客户默认账户（首选 `ACC_SHEN_01`，无则 `is_default DESC, account_id` 首行）的 `currency`；客户无任何 ACTIVE 账户时回落 `CNY`（仅币种契约默认，不含金额）。
- `availableTotal` 由后端累加响应币种的可用余额，前端直接读取。沿用两栈当前规则，每条金额先按两位 `HALF_UP` 量化，再求和。用超两位小数的输入锁定行为，防止一栈改成先合计再量化。现有 SQLite `balance` 列为 `REAL`，此版本从实际存储值开始保留精度，源库没有承诺任意精度。不在本批迁移表结构。
- 保留 v1 的 `summary.accountCount = accounts.length`。账户列表继续返回该客户的全部 ACTIVE 账户；合计说明只标明响应币种与后端计算，不把全部账户数写成该币种的纳入数。混币种用例同时核对列表、合计和 DOM 文案。
- `unsupported[]` **固定三项**（持仓、冻结、总资产），只声明"未接入"，**不得返回 0 或任何占位数字**；页面据此显示「未接入」。
- `asOf` = 本次读库时刻，ISO-8601 带时区偏移（`OffsetDateTime.now()`）。
- 账户排序 `is_default DESC, account_id ASC`，顺序稳定可断言。

### 6.4 失败分支（不与"无账户"混淆）
| 情形 | HTTP | 响应体 |
|---|---|---|
| 客户身份为空/缺失 | 400 | `{"contractVersion":"account-list/v1","customerId":null,"error":{"code":"CUSTOMER_IDENTITY_MISSING","message":"未取得可信客户身份"}}` |
| 库路径未配置/文件不存在/连接或查询失败（含缺表缺列） | 503 | `{"contractVersion":"account-list/v1","customerId":"沈砚","error":{"code":"ACCOUNT_SOURCE_UNAVAILABLE","message":"账户数据源不可达（customer_account 未接入）"}}` |
| 库可达且客户确实无 ACTIVE 账户 | 200 | 正常契约，`accounts: []`、`summary.accountCount: 0`、`summary.availableTotal: "0.00"` |
- 禁止把"不可达"包装成 200 + 空列表；禁止在失败时返回占位金额。实现上用专用检查异常（如 `AccountSourceUnavailableException`）区分"查不到表/连不上"与"查得到但没有行"。

### 6.5 服务层新增 API
- `AccountTruthProvider.activeAccounts(String customerId)` → `List<AccountRow>`；`AccountRow(accountId, type, label, last4, availableBalance, currency, isDefault)`。
- `AccountListService.list()`：读身份 → 查库 → 组装 → 返回契约 record；不可达抛检查异常。
- 复用第 2 节同一客户身份字段，**不读取请求体 `userId`**。

### 6.6 验证
- `AccountListServiceTest`（临时 sqlite 播种，两客户各 2 账户）：
  - 沈砚 → 只返回 `ACC_SHEN_01/02`，`availableTotal="285300.50"`，`accountCount=2`，默认账户 `ACC_SHEN_01`；
  - 黄志强 → 只返回黄志强账户，合计 `1,550,000.00`，绝不混入沈砚行；
  - `unsupported` 恒为三项且无金额字段；
  - 配置指向不存在文件 → 抛 `AccountSourceUnavailableException`（不是空列表）；
  - 客户无 ACTIVE 行 → `accounts=[]`、`availableTotal=0.00`。
- `AccountListControllerTest`（`MockMvcBuilders.standaloneSetup`，不起 Spring 上下文）：
  - 200 分支 JSON 含 `contractVersion=account-list/v1`、`scope=ALL_ACTIVE_ACCOUNTS`、`computedBy=backend`；
  - 不可达 → 503 + `ACCOUNT_SOURCE_UNAVAILABLE`；身份缺失 → 400 + `CUSTOMER_IDENTITY_MISSING`。
- Spring 组件回归与后续窗口分开报告。`p10w-1109-0135` 已有 Spring 真实 HTTP、启动回执和余额/合计 DOM；该窗 Jiuwen 规范路由 404。最新闭包的两栈同窗比对及真实 HTTP 的总资产/持仓问法仍需按 checklist 补齐。

## 7. 最终收口决策与实施边界

| 事项 | 推荐定案 | 验收与 owner |
| --- | --- | --- |
| B7-52 金额与默认账户 | 保留 `account-list/v1`、两位 decimal string、后端合计和原 `accountCount`。列表总数与币种合计范围分开显示 | Spring、adapter、UI 各自补混币种、默认卡缺失、真零和金额精度负控；HTTP 字段逐项核对 |
| B7-53 账户路径 | 保留 CLI → env → JVM 属性；正式窗传同一绝对路径，拒绝 cwd 变换及失效配置回落。诊断性的自动发现标明来源 | Spring 与共享 Python 补路径负控，adapter 校验同一规则，窗口记录三方实际路径/同文件证明/哈希和来源 |
| B7-45、B7-57、B7-58 UI 与路由 | UI 固定 `/api/bank/accounts`，两栈同一 v1 体。已有 adapter 无别名源码和隔离构建，先核新旧 UI 支持范围，再用新包验证规范路径与退役结果 | UI/adapter 通过实际代理和浏览器复测；失败显示「未接入」，金额单位随金额一起显示 |
| 不可用字段 | 保持余额能力声明。使用实际公开入口询问总资产和持仓，条件层另测同名数字、别名和 LLM 兜底 | Spring owner 留响应、条件结果和动作调用计数，避免将文案命中当成执行保护 |

本合同用于已配置身份的隔离 Demo。共享 Python 写路径属于购买工作，单独使用授权的隔离副本。B7-47 共用 RAG、B7-48 购买持久化保留原裁决范围。

## 8. 最终实施方案定稿（2026-11-09 外包续作）

本节是 §7 的落地收口，不推翻前文；历史证据按原件保留。

### 8.1 四项定案

| 事项 | 最终定案 | 本轮已落地 | 仍待真窗（T11） |
| --- | --- | --- | --- |
| 显式库路径 | 原始值必须是完整绝对路径；相对 / 盘符相对 / 根相对 / 非法值判 `NONE`，保留 `origin`，**不按 cwd 变换、不回落自动发现** | Spring `AccountTruthProvider.explicit()/configure()/resolveLocation()`、共享 `scripts/wealth/db_helper.py::_resolve_db_path()`、adapter `AccountTruthProvider.configuredLocation()` 三处同规则 | 两栈 Java + Python 从另一 cwd 启动的三方实际路径、同文件证明与全 SHA；CLI 与 env 指向异库时窗口预检拒绝 |
| `account-list/v1` 合计口径 | 保留原 `accountCount = accounts.length`；`availableTotal` 只累加响应币种。UI 把「共 N 个有效账户」与「合计仅统计本币 X 账户」分开写 | 新增 `accountScopeHint()`；Spring/adapter 各补混币种定向用例 | 混币种经真实代理与浏览器的 DOM 文案 |
| 失败态金额 | 不回退静态金额；金额不可用时不带 `¥` / `元`，显示裸「未接入」 | `HeroAmount` 增可空 `symbol`；`AccountView.hasMoney` 控制；空列表合计取响应 `"0.00"` 而非写死 | 故障注入后的真实双栈 DOM |
| 不可用字段 | 条件层在直接提取 / 别名 / LLM 兜底之前判 `NOT_EVALUABLE`，下游步骤保持 PENDING | 新增 `ConditionEvaluatorUnavailableFieldTest`（注入同名数字 + 余额别名，断言 LLM 零调用、步骤不折叠） | 真实 HTTP 问「总资产」「持仓」及购买入口不执行 |

另修一处契约缺口：`accountsApi.ts` 的 `readErrorCode` 原来只认顶层 `{code}`，而真实 v1 错误体是 `{error:{code,message}}`，503 会退化成只报 HTTP 状态。现两者都认，并补定向用例。

### 8.2 单一路由契约

两栈 UI 与后端只保留 `GET /api/bank/accounts`：`accountsApi.ts` 用常量 `ACCOUNTS_PATH`，不再从聊天端点推导；adapter 源码只剩这一条 `@GetMapping`。别名退役后 `POST /api/jiuwen/workflow-bank/chat` 仍是唯一聊天入口（源码级核对未误删）。本轮在隔离新 JAR 上补了「旧别名 HTTP 404」断言；「原聊天路径业务正常」仍需真窗 POST 实测，不用源码存在冒充。

### 8.3 验收分层与停止点

- **组件级**：本轮三组定向已绿，命令、退出码与原件见 `tasks.md` T8。
- **运行级 / 原生级 / 正式案**：T11 冻结闭包真开窗仍为 **NOT_RUN**。组件绿、MockMvc、历史窗口、单栈 DOM、日志汇总 0 error 都不能互相顶替。
- 正式 94 案仍为 **85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP**；FE-11 未准出；本轮不改任何正式数字。
- 不 commit / push / merge；B7-51 upstream 脏文件归属未核，不并入本轮提交。
