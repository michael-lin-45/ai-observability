# 任务清单 — Spring 侧账户真源加固（1108）

依据：[账户真源最终规格](spec.md)与[验收清单](checklist.md)。下方勾选项记录各阶段已经执行的范围。

- [x] T1 共享库路径与只读语义
  - `AccountTruthProvider`：早期接入系统属性和环境变量，现行优先级见 T6；配置了但文件缺失返回 `NONE`，不回落自动发现；自动发现打 `WARN` + `AUTO_DISCOVERED`。
  - 新增 `ResolvedLocation(Path path, String sha256, PathSource source)` 与 `resolveLocation()`、`openReadOnly(Path)`（连接属性 `open_mode=1` = `SQLITE_OPEN_READONLY` 文件级只读 + `PRAGMA query_only=ON` 第二层）。
  - 新增 `AccountTruthStartupReceipt`（`ApplicationReadyEvent`）输出 `db=<abs> sha256=<hex> source=<...>`。
  - `scripts/wealth/db_helper.py`：`DB_PATH` 支持 `WORKFLOW_BANK_ACCOUNT_DB`，注释说明与 Java 同一配置。
  - 验证（实测）：`INSERT` 抛 `org.sqlite.SQLiteException: [SQLITE_READONLY] Attempt to write a readonly database`；`SELECT` 正常。

- [x] T2 账户归属
  - `AccountTruthProvider.current(String customerId)` / `forAccount(String customerId, String accountId)`；SQL 显式 `customer_id = ?`，禁止跨客户回退；删除无参 `current()`。
  - `MockBankingService` 加 `@Value("${banking.customer.customer-id:}")`，传给 provider；为空即不可用。
  - 新增 `AccountTruthProviderTest`：客户隔离、默认账户缺失/停用不跨客户、不可达、空身份、只读写入失败。

- [x] T3 提示词与字段别名
  - `application.yml`：`provides-fields: [余额, 可用余额, 剩余金额]`；新增 `unavailable-fields: [总资产, 持仓]`；`ACCOUNT_ASSET_ANALYSIS` 与账单领域描述去除总资产/持仓/近 3 个月收支的能力宣称。
  - `SubGraphProperties.SubGraphConfigProps` 新增 `unavailableFields`。
  - `ConditionFieldProviderResolver`：新增 `isDeclaredUnavailable`；alias 只取同意图可提供字段并排除 unavailable。
  - `ConditionEvaluator.evaluateNumericCondition`：unavailable 字段直接 `NOT_EVALUABLE`，不走 alias、不走 LLM。
  - `MockBankingService.accountBalanceQuery()` 成功分支追加「当前仅提供可用余额；资产合计与持仓数据尚未接入」（不含 `总资产`/`持仓明细` 字面量）。
  - 新增 `ConditionFieldProviderResolverTest`、`MockBankingServiceAccountBalanceTest`、`AccountCapabilityDeclarationTest`。

- [x] T5 账户列表接口 `GET /api/bank/accounts`
  - `AccountTruthProvider` 提升 public，新增 `activeAccounts(String customerId)` 与 `AccountRow`。
  - 新增 `com.mobileagent.app.bank.AccountListService`（查库 + 后端汇总 + 契约组装 + `AccountSourceUnavailableException`）。
  - 新增 `com.mobileagent.app.bank.AccountListController`：200 正常契约；400 `CUSTOMER_IDENTITY_MISSING`；503 `ACCOUNT_SOURCE_UNAVAILABLE`；"无账户"仅 200 + 空列表。
  - `unsupported[]` 固定持仓/冻结/总资产三项，状态 `NOT_CONNECTED`，不返回 0 或占位数字。
  - 新增 `AccountListServiceTest`（客户隔离 / 合计 / 不可达 / 无账户）与 `AccountListControllerTest`（standalone MockMvc 校验状态码与字段）。
  - 组件原件为 MockMvc 实际 JSON。P10 后续窗口结果见 T7。

- [x] T6 窗口回归两条（1109）
  - 金额序列化：`AccountItem.availableBalance` / `Summary.availableTotal` 改为 decimal string（`ToStringSerializer`），源头 `BigDecimal` + 显式 `setScale(2, HALF_UP)`，不经 double；`AccountListServiceTest` 新增 string 断言（`"85300.50"` / `"200000.00"` / `"285300.50"` / `"0.00"`），`AccountListControllerTest` jsonPath 改字符串断言。
  - 路径解析来源：新增 `AccountTruthEnvironmentBinder`，从 Spring `Environment` 的 `commandLineArgs` → `systemEnvironment` → `systemProperties` 依次取值（命令行 `--workflow.bank.account.db=` 由此生效），写入 `AccountTruthProvider.configure(path, origin)`；回执追加 `origin=`；新增 `AccountTruthEnvironmentBinderTest` 覆盖优先级、仅系统属性、无配置自动发现、配置了但文件缺失。

- [x] T4 验证与交付
  - 唯一构建目录：`-Dobservability.build.dir=tmp/test/maven-targets/root/target-20261109-ssot`（未写他人 `target`）。
  - `-Dtest=AccountTruthProviderTest,AccountTruthEnvironmentBinderTest,ConditionFieldProviderResolverTest,AccountListServiceTest,AccountListControllerTest,MockBankingServiceAccountBalanceTest,AccountCapabilityDeclarationTest` → `Tests run: 27, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`；surefire 在同目录 `surefire-reports`。
  - 核验 `git status --porcelain -- scripts/wealth/db` 为空；未 commit / push / merge（HEAD 仍为 `ecdf2a5`）。
  - 此次组件运行的真实启动、HTTP 与 E2E 未执行，后续窗口证据见 T7。

## T7 历史证据与当前续作

- [x] Spring 真实 CLI 启动、env-only 对照及 `/api/bank/accounts` 的 string 金额已见 P10 第二窗回执，Legacy DOM 正向及本窗后端离线负控已采集。
- [ ] Spring 与共享 Python 修绝对路径入口，按 [验收清单](checklist.md) 加相对路径、来源冲突和失效文件负控。Adapter owner 同步核对其入口与只读依赖，保留既有读取链。
- [ ] Spring 补直接数字注入下的 `NOT_EVALUABLE` 与无动作断言。账户 owner 补两栈相同的混币种、首选卡停用和金额精度定向。UI owner 修币种合计说明与空态金额单位。
- [ ] 定向通过后分别构建 Spring、adapter 和 UI，锁依赖及 SHA，随 P10 新闭包验 HTTP、真实浏览器、配置和数据事实。通过后按各 owner 拆可审提交，区分本次修复、历史原件和 B7-51 upstream 脏文件。

## T8 最终方案定向补齐（2026-11-09 外包续作）

T7 三条按到达层记录，未整体勾选：源码与组件级已完成，真窗级仍 NOT_RUN。

| T7 子项 | 本轮结果 |
| --- | --- |
| 绝对路径入口 + 相对/失效配置负控 | **已做**：Spring、共享 Python、adapter 三处同规则；Spring 补 3 项路径负控（相对 / 盘符相对 / cwd 变化后文件身份不变），adapter 补 1 项。来源冲突（CLI 与 env 指向异库）的窗口预检仍 NOT_RUN |
| 直接数字注入下的 `NOT_EVALUABLE` 与无动作断言 | **已做**：新建 `ConditionEvaluatorUnavailableFieldTest`，2 项；断言同名数字 + 余额别名注入后仍 `NOT_EVALUABLE`、LLM 零调用、条件步骤保持 PENDING |
| 两栈混币种 / 首选卡停用 / 金额精度 | **已做**：Spring 与 adapter 各补混币种（3 账户、合计仅 CNY）、逐行 HALF_UP 量化（1.004+2.004 → `3.00`）、默认卡停用后列表与余额工具对齐 `ACC_SHEN_02` |
| 分别构建、锁 SHA、P10 新闭包验 HTTP / 浏览器 | **部分**：Spring 与 adapter 定向构建已绿、UI 三门已绿；真窗 HTTP / 浏览器 / 四信号 / ON-OFF-restore 仍 NOT_RUN |

### 本轮真实命令与退出码

| 层 | 命令（简写，完整原件见路径） | 结果 |
| --- | --- | --- |
| Spring | `./mvnw.cmd -Dsurefire.failIfNoSpecifiedTests=false -Dtest=<8 类> -Dobservability.build.dir=tmp/test/maven-targets/root/target-20261109-final-ssot test` | 首跑 35 项 1 FAIL（`amountsAreQuantizedPerRowBeforeSummation` 期望值把 1.00+2.00 误写成 2.00）；**修正测试期望、未改生产**；复跑 `SPRING_R2_EXIT=0`、`Tests run: 35, Failures: 0, Errors: 0`、`BUILD SUCCESS` |
| adapter | 隔离快照 `tmp/test/wb-final-1109`（tar 排除 target/.mvn）+ `mvn -o -B -f <aggregator> -pl workflow-bank -am -Dtest=AccountOwnershipAndBalanceChainTest,BankAccountsEndpointTest -Dsurefire.failIfNoSpecifiedTests=false -Dagent-core-java.version=0.1.17-obs-bank-consumer-1 -Dmaven.repo.local=<闭包仓> test` | `ADAPTER_EXIT=0`、`18/18`、`BUILD SUCCESS`；含新 JAR 下旧别名 HTTP 404 |
| UI | `npm run lint` / `npm test -- --no-file-parallelism` / `npm run build`（UI 树） | `LINT_EXIT=0`、`23 文件 / 178 用例`、`BUILD_EXIT=0`。默认并发 vitest 在本沙箱触发 `EPERM`（fs shim 写 vite SSR 临时缓存）导致 exit=1 且少收集 1 文件；改单线程后连跑 3 次稳定绿，**不用单次绿掩盖环境错误** |

原件：`tmp/test/spring-final-1109.log`（首跑 RED）、`tmp/test/spring-final-1109-r2.log`、`tmp/test/adapter-final-1109.log`；UI 树 `tmp/ui-final-clean-1109.log`（EPERM）、`tmp/ui-test-single-1109.log`、`tmp/ui-test-single-confirm-1/2-1109.log`。

未跑：真实启动回执、HTTP 级问「总资产 / 持仓」、两栈真实浏览器取数、全量套件、E2E。以上均标 NOT_RUN，等 T11 同窗验。

### 共享 Python 子进程负控（四例，本轮实测）

`python -X utf8 -m py_compile scripts/wealth/db_helper.py` 通过；再用独立子进程从另一 cwd 加载该模块：

| 例 | `WORKFLOW_BANK_ACCOUNT_DB` | cwd | 结果 |
| --- | --- | --- | --- |
| 1 | `scripts/wealth/db/customer_risk.db`（相对） | 仓根 | exit=1，`RuntimeError` 明确拒绝，不回落脚本相邻库 |
| 2 | `C:customer_risk.db`（盘符相对） | 仓根 | exit=1，同上 |
| 3 | 仓内真库绝对路径 | `C:/Windows` | exit=0，仍解析到同一绝对路径、`isabs=True` |
| 4 | 未配置 | `C:/Windows` | exit=0，取脚本相邻绝对路径（开发期兜底），不随 cwd 漂移 |

这组是 Python 侧直接证据，与 Java 两组定向互补；CLI 与 Python env 指向异库时的窗口预检仍 NOT_RUN。
