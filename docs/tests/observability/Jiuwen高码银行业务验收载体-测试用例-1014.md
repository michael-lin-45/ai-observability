# Jiuwen 高码银行业务验收载体 · 测试用例（2026-10-14）

| 项 | 值 |
|---|---|
| 文档类型 | 测试用例（`docs/tests/observability/`），设计阶段产物 |
| 配套方案 | `Jiuwen高码银行业务验收载体-测试方案-1014.md`（分层、门禁、阻塞项、数据准备都在方案） |
| 被测设计 | `79-Jiuwen高码银行业务验收载体-开发详细设计-1014.md` **v1.3**（主人 2026-10-14 放行，施工进行中）；计划 `docs/plans/jiuwen高码验收载体与前端复刻-分阶段计划-1012.md` |
| 口径入口 | `00-现行口径与作废条款索引-0922.md` §3 十四条不变式（本件只用 I-1/I-4/I-6/I-7/I-10/I-14 与"一个边界一个 owner"） |
| 规模 | **94 条 / 7 组**（CAR 16、SEC 16、EVT 14、GRF 10、SCT 15、PRO 12、FE 11）；优先级 P0 61、P1 31、P2 2；状态 PASS 26、FAIL 5、NOT_RUN 62、SKIP 1（2026-10-16 实测：SCT-10 整行签掉转 PASS，SCT-11 与 SCT-12 实测转 FAIL，EVT-14 因 P-66 无法评估仍 NOT_RUN）。计数以方案 §11 的命令实测回填，不接受估算 |
| 状态 | **本轮实跑后 **PASS 25、FAIL 3、NOT_RUN 65、SKIP 1、BLOCKED 0**；BL-6 只解到"业务链路能应答"这一层，新增 **BL-7：载体 0 条遥测到达平台**（方案 §8 与 T-13/T-14），因此 EVT/GRF/SCT 全组维持 `NOT_RUN`。`当前状态` 只取 `PASS`、`FAIL`、`BLOCKED`、`NOT_RUN`、`SKIP` 五值（与 `test/observability/acceptance_ledger.py` 一致）；PASS 行一律带实测日期与证据路径 |
| 约定 | 「期望」即判据，**禁止用"无异常"替代具体断言**；写 `BLOCKED` 的行必须带 BL 编号，原因与解除条件在方案 §8 集中登记 |

> **本件不签收任何东西**。SCT 组与计划 §6 的 14 行逐行对齐；行号（第 1 行…第 14 行）在每条的「期望」首项标注，便于与计划文档交叉核对。

---

## 一、载体构建与 vendor 快照（CAR，15 条）

| ID | 优先级 | 前置 | 步骤 | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| CAR-01 | P0 | 详设 §2 与 §14-Q4 获批 | 建 `demo/mobile-bank-jiuwen-java/` 后列目录 | 六项齐：`README.md`、`VENDOR.md`、`upstream/`、`adapter/`、`scenarios/`、`.env.example`；既有 `demo/credit-mall-dify`、`demo/credit-mall-langchain` 未被改动 | 正向 | 静态 | PASS（2026-10-14，六项齐 + `demo/credit-mall-*` 零改动（git status 只见本载体未跟踪目录）） |
| CAR-02 | P0 | 七仓本地克隆在位（仓外绝对路径） | 取快照**前**与**后**各记一次七仓 `rev-parse HEAD` 与 `status --porcelain`，快照用 `git archive` 导出 | 七仓 HEAD 逐仓不变、工作树保持干净；**反向**：未执行任何 `checkout`、未重新 clone（`00`/记忆里"不要重新 clone"的规矩与详设 §3.2-5 同源） | 反向 | 半自动 | PASS（2026-10-14，七仓快照前后 HEAD 与工作树指纹逐仓相同，未 checkout 未 clone（VENDOR §3；tmp/test/jiuwen-carrier-snapshot/20261014-012340/snapshot-report.json）） |
| CAR-03 | P0 | CAR-02 完成 | 对 `upstream/` 全量文件生成 SHA256 清单，与上游同 commit 的 archive 清单逐条比对 | 100% 逐字节一致；**反向**：`upstream/` 内不得出现我方任何修改（该目录 diff 恒为空），行为差异一律在 `adapter/` 以包装、子类、配置或前置中间件实现 | 反向 | 自动化 | PASS（2026-10-14，109 文件与同 commit 二次导出逐字节一致（tmp/test/jiuwen-carrier-snapshot/20261014-012340/upstream-sha256.txt）） |
| CAR-04 | P0 | — | 检查 `VENDOR.md` 字段完备性 | 四元组（仓、分支、快照 commit、克隆深度）+ 快照日期、获取方式、许可声明、清洗结论逐项齐。**判据按实测校正（本件 T-09）**：详设 §3.1 那张 9 行表是**七仓取证基线**，不是"要快照 9 次"——本批实际快照 1 条（`agent-solution@common 68fcb1c31` 两枚 demo），`VENDOR.md` §1 记 1 行即为完备；七仓状态另有 §3 的 HEAD 与工作树指纹表（由 CAR-02 消费）。**反向**：不得为凑 9 行把未快照的分支写进快照表 | 正向 + 反向 | 静态 | PASS（脚本渲染，证据 `tmp/test/jiuwen-carrier-snapshot/20261014-012340/snapshot-report.json`） |
| CAR-05 | P1 | CAR-04 | `VENDOR.md` 与详设 §3.1 对齐（短 SHA 与日期） | 快照行 commit 与详设 §3.1 的 `common` 行一致（短 `68fcb1c31` 对应全长 `68fcb1c3186b96042df9db9dbaa2b91eb198c27c`，日期 2026-09-30）；**反向**：浅克隆仓的"落后提交数"不得作为任何判据或证据（`merge-base` 在浅克隆下必空），也不得把取证基线行当作已快照证据 | 反向 | 静态 | PASS（同一报告；逐仓 HEAD 与分支见 `VENDOR.md` §3） |
| CAR-06 | P0 | 可读 runtime pom 与 demo 根 pom | 检查 `VENDOR.md` 版本配对段（由快照脚本实测渲染，不手抄） | **两处分别取证**（详设 §13-P-14）：① demo 根 pom 的属性名实测为 `agent-core-java.version`，bank 侧另有 `agent-runtime-java.version`、`agent-runtime-ext-java.version`、`agent-core-ext-intent-suite.version`、`protobuf.version`，fast 侧为 `agent-core-java.version` 与 intent-suite 两项；② 分支配对只在 runtime 交付线 pom（`agent-core.version` = 0.1.16 与 `agent-core.git.branch` = 930 两字段同记）。**反向**：只记 repo、commit、version 三字段判不合规（dependencyManagement 里 core 版本是字面量，`-D` 覆盖无效 ⇒ 看不见配对）；**反向 2**：不得因 demo pom 里没有 `agent-core.git.branch` 就判 FAIL 或自行补一个不存在的字段 | 正向 + 反向 | 静态 | PASS（2026-10-14，VENDOR §2 由脚本实测渲染，demo 侧与 runtime 侧分别取证（详设 §13-P-14）） |
| CAR-07 | P1 | 本机 `~/.m2` 可读 | 列出 core、runtime、ext、intent-suite 四类 artifact 的实际版本目录 | 实测 core 0.1.16、runtime 0.1.3、ext 0.1.2、intent-suite 0.1.2 与 demo 依赖声明一致；不一致即 FAIL 并回写详设 §3.1 与 §13 | 差分 | 自动化 | PASS（2026-10-14，本机 m2 实测 core 0.1.16、runtime 0.1.3、ext 0.1.2、intent-suite 0.1.2 均在位（另有 0.1.17/0.1.4 等，交付线不取）） |
| CAR-08 | P0 | 已跑过一次打包，`demo/mobile-bank-jiuwen-java/**/target/` 有产物 | `git check-ignore -v` 抽验 target 目录与 jar，再看 `git status --porcelain` | 构建产物全部被忽略；`git status` 内 demo 目录 0 条未跟踪产物；**反向**：索引里 0 个 `*.jar` | 反向 | 自动化 | PASS（2026-10-14，`git check-ignore -v` 对 target 与 jar 两条均命中；git status 无未跟踪产物） |
| CAR-09 | P0 | 详设 §2 | 检查 `.env.example` 与 `README.md` 的端点、凭据写法 | 只有变量名与占位符，无真值；**反向**：模板与文档内 0 处可用凭据、0 处真实 IP，引用端点一律掩码形态 | 反向 | 静态 + 扫描 | PASS（2026-10-14，载体全目录扫描 113 文件 0 命中（含 README、VENDOR、.env.example）） |
| CAR-10 | P0 | 快照就位（JDK17 17.0.19、maven 3.9.16） | 在 `upstream/fast-intent-versatile-routing-demo` 目录执行 `mvn -B -DskipTests package` | 构建成功并产出可执行 jar。**实测两条必须写进判据的坑**：① **首建不可离线**——`-o` 下 `build-helper-maven-plugin:3.6.1` 的 `bsh:2.0b6` 与 `commons-io:2.19.0` 本机 m2 没有，联网补齐后 `BUILD SUCCESS`；**缓存之后再跑 `-o` 可通过**（2026-10-14 复测 `fast-intent-offline-rebuild.log` BUILD SUCCESS）；② **必须同时快照 `versatile-controller-handoff-demo`**，否则 add-source 引用的 `com.openjiuwen.example.handoff.mock` 包不存在，编译直接失败（详设 §13-P-19）。bank demo 的 fat jar 计数核对另列（本条不含，见 T-11） | 正向 | 自动化 | PASS（2026-10-14，`tmp/test/jiuwen-carrier-build/fast-intent-2.log` 与 `fast-intent-offline-rebuild.log` 双份 BUILD SUCCESS，产物 `target/fast-intent-versatile-routing-demo-0.1.2.jar`） |
| CAR-11 | P1 | CAR-03 通过 | 模拟一次升级：整目录替换 `upstream/` 为更新的 commit 快照，重跑阶段① 场景记录并 diff 链路形状 | 升级只换目录；`adapter/` 无冲突、无逐文件手工合并；链路形状差异被逐条列出而非"看起来一样" | 正向 | 手工 | NOT_RUN |
| CAR-12 | P2 | 上游 archive 可比对 | 统计 `upstream/` 与上游 archive 的版权声明头命中数 | 两处命中数相等；**反向**：0 处版权头被删改（详设 §3.2-2） | 反向 | 自动化 | PASS（2026-10-14，含版权或 SPDX 头文件数 72 对 72，与参考导出相等） |
| CAR-13 | P1 | **分档定义已按实测校正（详设 §13-P-20）**：档 A 的"注入确定性模型"只存在于该 demo 的**自动化测试**里，独立起 jar 会抛 `fast.intent.demo.llm.api-key is required` ⇒ 档 A 需 `adapter/` 先交付注入件；档 B 为真实模型（`qwen3.8-27b`） | 分档跑两次并分别记录运行模式：档 A（注入件到位后）与档 B（本轮已可跑）；核对 `README.md` 与 `VENDOR.md` 的模式声明 | 两档证据分开列，报告不得把档 A 写成"真实模型生产形态验收通过"（I-7）；上游不带运行模式标记（实测 `^\s*mode\s*:` 0 处），故**不得**用上游字段代替分档，一律以"注入件是否使用"与"模型来源"两项声明为准；**反向**：调试态或注入态的链路不得进生产口径判据，两档不得互代签；**反向 2**：不得把"jar 起来了、端口在听"当作任一档的证据——本轮即为此例（见 CAR-14） | 反向 | 手工 | NOT_RUN |
| CAR-14 | P0 | 载体运行脚本 `scripts/observability/run-jiuwen-java-carrier.ps1` 在位；共用栈 READY；端口 8088 空闲 | **正反两腿各跑一次**：① 正常传法（Otel 开关走程序参数）；② 故意把 `OPENJIUWEN_SERVICE_OTEL_ENABLED=true` 退回环境变量，让 L2 子上下文继承 | ① 退出码 0 且就绪判据三件齐：日志出现 `Started FastIntentVersatileDemoApplication`、端口在听、首轮真实应答（实测 turn1 返回 `state=input_required` 选卡中断、turn2 返回模拟余额 200 元，同 `conversation_id`）；② **退出码必须为 1**，并打印 `started=False listening=True failed=True` 与 `APPLICATION FAILED TO START` 的关键行。**反向**：只测端口不得判为就绪——`HttpServer.create()` 先绑端口、L2 上下文随后才失败，那正是"连得上、永不应答"的假 READY 形态（详设 §13-P-22/P-23） | 正向 + 反向 | 自动化 | PASS（2026-10-14 双腿实测：正向 `tmp/test/jiuwen-carrier-run/20261014-030506/` 与 `20261014-031227/`；反向 `tmp/test/jiuwen-carrier-build/neg-run2.log`，退出码 1） |
| CAR-15 | P0 | 载体一轮跑完（业务应答成立）；`obs_system` 与 producer **已登记**（fixture `test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql`） | 用 `test/observability/jiuwen_java_carrier_reconciliation.py` 拿本轮 sessionId 去平台查 trace 列表、trace 详情、session 列表与日志四类证据，并与"列表最新时间戳"对差分 | 三件齐才算"数据到达"：本会话 trace 行 ≥1 且**详情展平后含业务 span**、session 行 ≥1、逐行 `systemKey` 等于登记后的载体系统；**差分**：以列表最新行时间戳证明窗口内确实新增；**反向**：0 命中一律记 `NOT_RECEIVED`，不得写 0、不得用 demo 侧 HTTP 200 抵（I-4）。**判据校正（详设 §13-P-28，取代旧文"未登记时必须为 `UNKNOWN`/空"）**：未登记时业务读路径**一行都不返回**（管理员的授权集 = 已登记键全集，`UNKNOWN` 不在其中），所以"预登记到达"只能由不带 `system_key` 谓词的 `GET /api/v1/traces/debug/span-stats` 证明，两级都过才签收 | 差分 + 反向 | 自动化 | PASS（2026-10-14 `balance-agent` 单进程实测 4/4：trace 1 行、session 1 行（producer `mobile-bank-jiuwen-java-e2e`、turnCount 1）、systemKey 逐行 `mobile-bank-jiuwen-java`、详情展平 4 个 span 含 `chain.BalanceAgent`/`llm.qwen3.8-27b`/`tool.query_balance`（spanKind GEN_AI/TOOL/OTHER，`rootServiceName` = `balance-agent`）；预登记腿由 span-stats 证得同一 traceId。证据 `tmp/test/otel-sink/recon-123732.json`、`tmp/test/jiuwen-bank-run/20261014-123732/`） |
| CAR-16 | P0 | 详设 §13-P-25 已定"炸开 fat jar + 显式类路径"为唯一可行启动方式；本地 m2 有我方 ext 三件（agentcore-ext、spec-ext、tool-guardrail） | 跑 `scripts/observability/run-jiuwen-java-carrier-bank.ps1 -BalanceOnly`，核三件事：① 日志/命令行里主类来自 `Start-Class` 且类路径只补该服务 jar 内缺失的 ext 件（入口 jar 已含 agentcore-ext，**不得**再追加第二份）；② 应答后**留 45s 导出批窗口**再收尾；③ `upstream/` 七仓指纹不变 | ① 就绪三件齐（沿用 CAR-14）且 `run-summary.json` 记 `launchMode=exploded-classpath+ext-jars`；② 平台侧能归属（依赖 CAR-15 判据）；③ **反向**：`-Dloader.path` 形态必须判 FAIL —— 实测系统属性设上了但堆里 0 个 ext 类、条件评估报告零 Otel 候选，不得把它当可用启动方式写进手册；④ 未传 flush 窗口即收尾（`-FlushWaitSec 0`）不得作为签收证据（实测那样会把 `BatchSpanProcessor` 的导出整批截掉，12:07 那轮就是这样白跑一次） | 正向 + 反向 | 自动化 | PASS（2026-10-14 实测 `tmp/test/jiuwen-bank-run/20261014-123732/run-summary.json`；否证 `loader.path` 的对照实跑见 `tmp/test/otel-sink/diag2-20261014-113022/` 与 `diag3-20261014-113321/`；零遥测基线见 `diag-20261014-112048/`，炸开式转正见 `diag4-20261014-113651/`） |

## 二、安全与清洗（SEC，16 条）

扫描命令（不放表格里，避免单元内竖线；SEC-01、SEC-02、SEC-09 都用它）：

```bash
python test/observability/secret_scan.py --quiet demo/mobile-bank-jiuwen-java
python test/observability/secret_scan.py --quiet demo/mobile-bank-jiuwen-java/upstream
```

退出码 0 = 零命中；1 = 有命中或台账异常；2 = 用法错误。该扫描器实测 **10 条凭据类规则 + 2 条 IPv4 形态规则**（详设 §3.2-1）：`ipv4-private-or-cgnat` 覆盖 `10/8`、`172.16/12`、`192.168/16`、`100.64/10`、`169.254/16` 且**无条件报**；`ipv4-public-literal` 要求"被当网络地址用"的证据，回环、`0.0.0.0`、受限广播与 RFC5737 文档段豁免。

入库前快照闸门整体由 `scripts/observability/snapshot-jiuwen-java-carrier.ps1` 执行（六道闸门 + 退出码传导），SEC-01、SEC-02、SEC-13 至 SEC-16 都以它或它的单步命令为判据载体。

| ID | 优先级 | 前置 | 步骤 | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| SEC-01 | P0 | CAR-03 完成、快照已落 `upstream/` | 对 `demo/mobile-bank-jiuwen-java/` 全目录跑上述扫描 | 退出码 **0** 才允许进入提交动作；**反向**：命中数非 0 时禁止提交，不得以"上游既有风险、已知放行"作为通过理由 | 反向 | 自动化 | PASS（2026-10-14，退出码 0；19 处命中逐条落台账（tmp/test/jiuwen-carrier-snapshot/20261014-012340/secret-scan.txt 已掩码）） |
| SEC-02 | P0 | 详设 §3.2-1 要求同时扫明文凭据与内网/公网 IP；真实上游对照件在 `agent-runtime-java@icbc_shanghai 4261937d`（10 个含四段点分数字的文件） | ① 对 `upstream/` 跑扫描；② **对照组**：对同一批上游 icbc 文件分别用改动前的 10 条规则与现在的 12 条规则各跑一次 | ① 本次实测 `upstream/` 109 文件 IPv4 命中 **0**、真凭据命中 **0**（19 处命中全部逐条判定并登记台账）；② **差分**：icbc 文件由旧规则 **5 处命中（0 处 IP）** 变为新规则 **10 处（含 5 处 IP）**，少一档即说明 IP 维度没真正接线；**反向**：不得用"只扫凭据"代替 IP 维度 | 差分 + 反向 | 自动化 | PASS（2026-10-14，upstream IPv4 命中 0；差分对照 icbc 4261937d 由 5 处（0 IP）→ 10 处（5 IP）） |
| SEC-03 | P0 | 平台启动；**先灌数**（方案 §5 基线：每系统会话不少于 10、轮不少于 30）；准备一个未登记的 `service.name` | 用未登记 producer 分别发一批 OTLP traces 与一批会话事件 | 全部落 `system_key='UNKNOWN'`；台账 `UNREGISTERED_SYSTEM` 增量恰等于投递批次数；**差分**：`mobile-bank-jiuwen-java`、`mbank-demo`、`java-jiuwen` 三系统的行数增量全为 0；**反向**：不得回退按前缀猜成演示系统（I-1） | 差分 + 反向 | 自动化 | NOT_RUN |
| SEC-04 | P0 | 两个账号：甲授权 `mobile-bank-jiuwen-java` 与 `java-jiuwen`；乙只授权 `java-jiuwen`。库内已有跨两系统真实数据 | 乙身份在列表与聚合接口显式传 `mobile-bank-jiuwen-java` | 真实 HTTP **403**（不是 200 空集）；审计留 actor、被拒路径、服务端生成的 request_id；**反向**：不得回退成授权全集、不得静默丢弃请求 | 反向 | 自动化 | NOT_RUN |
| SEC-05 | P0 | 同 SEC-04；从预灌数据里取一条属于甲系统的真实 traceId（不得编造） | 乙身份分别请求"该他系统 traceId 的详情"与"一个不存在的 traceId" | 两者**同形 404**（状态码与响应结构不可区分）；服务端审计记真实拒绝原因；**反向**：他系统详情不得泄露任何业务字段、时间或 span 数 | 反向 | 自动化 | NOT_RUN |
| SEC-06 | P0 | **先灌数**：`mobile-bank-jiuwen-java` 与 `java-jiuwen` 各不少于 10 会话、30 轮、50 span，两侧各有不少于 5 个同名 `session_id` | 第 1 步用甲身份统计两系统行数（证明灌数生效）；第 2 步用乙身份查同一时间窗列表与聚合；两遍结果集都落盘 | 甲身份基线行数不少于灌入量的 90%（否则判前置不足、本条不作数）；乙身份结果集内 `mobile-bank-jiuwen-java` 行数恒 **0**，逐行 `systemKey` 全属授权集合，`applied_systems` 恰等于该身份授权集合；**反向**：不得由客户端回填 `applied_systems` | 差分 + 反向 | 自动化 | NOT_RUN |
| SEC-07 | P0 | 同 SEC-06 数据 | 列表、聚合、详情三类的 `systemKey` 都传空 | 列表与聚合的空值等于授权全集且逐行带 `system_key`、回显 `applied_systems`；详情/深链的空值不得隐式选中任何默认系统；**反向**：服务端不存在"默认系统"兜底路径（I-14 二分口径） | 正向 + 反向 | 自动化 | NOT_RUN |
| SEC-08 | P1 | 同 SEC-06 数据 | 同一响应内比对 `system_key` 与 `systemKey` 两种写法 | 逐行同值、同源同一已授权实体；**差分**：不存在第二身份真值来源（不为此新增一条读路径） | 差分 | 自动化 | NOT_RUN |
| SEC-09 | P0 | 清洗动作完成（掩码或剔除） | 对**本载体目录**全量文本检查（含 `scenarios/`、`adapter/`、`README.md`、`VENDOR.md` 的清洗结论段、`upstream-waivers.tsv`） | 明文 Key 与真实 IP 命中 0；需要保留可运行性的改为环境变量注入；本载体新增入库文件中的端点与 IP 为掩码或本机回环形态。**范围按实测校正**：判据只约束本载体文件，不写成"所有入库文档"——实测仓内历史文档自身含公网演示机地址 **39 处 `ipv4-public-literal` + 9 处非回环私有段**（云端部署方案与验收报告等），把范围写成全仓会得到一条永远 FAIL 的判据 | 反向 | 自动化 | NOT_RUN |
| SEC-10 | P1 | 既有登记可导出快照：schema 种子里的 `mbank-demo`、`jiuwenclaw`、`credit-mall-lc` 加夹具里的 `java-jiuwen`、`native-jiuwen` | 登记 `mobile-bank-jiuwen-java` **前**导出 `obs_system` 与 `obs_system_producer` 全表，登记**后**再导一次，逐字段比对 | 既有行的 key、display_name、mapping_profile、`resource_service_names`、producer 映射全部守恒；**差分**：新载体只做增量登记，不覆盖、不改名（详设 §8） | 差分 | 自动化 | NOT_RUN |
| SEC-11 | P1 | 会话事件通道可用；夹具 producer `java-jiuwen-e2e` 已在位 | 用新 producer 发一批事件，再用 `java-jiuwen-e2e` 发一批，两条 sessionId 故意取同名 | 按 producer 过滤各回各行、互不混；新载体事件 0 行落 `java-jiuwen`；**反向**：不得复用 `java-jiuwen-e2e`（避免与既有夹具证据混淆） | 差分 + 反向 | 自动化 | NOT_RUN |
| SEC-12 | P1 | 4 类 PII 的 canary 夹具可用（复用 `test/observability/fixtures/` 既有 canary 形态） | 同一条 canary 消息分别经 OTLP json 路、OTLP protobuf 路、会话事件路各投一次 | 三条路径的明文 PII 残留各为 0；正文、姓名、19 位订单号不被误掩（档④ 两个方向都要测）；**反向**：上游 tracerotel 的默认脱敏与 4096 截断在装配层被显式关掉，故不得假设"上游已脱敏" | 差分 + 反向 | 自动化 | NOT_RUN |
| SEC-13 | P0 | 扫描器合同测试 `test/observability/secret_scan_contract_test.py` 可跑（13 项） | 双向对照：① 私有段与 CGNAT 形态裸写（无任何关键词）各造一条；② 公网形态分别造"URL 权威段""host 冒号端口""赋值""同行含网络关键词"四条；③ 回环、`0.0.0.0`、受限广播、RFC5737 文档段、classpath 路径段、`<version>` 标签内、JDK 目录名七类各造一条 | ① 与 ② 全部命中且规则名分别为 `ipv4-private-or-cgnat`、`ipv4-public-literal`；③ **一条都不命中**；**反向**：命中预览里不得出现地址本体（只允许 `ipv4` 加长度线索），否则扫描报告自己变成第二个泄露面 | 正向 + 反向 | 自动化 | PASS（2026-10-14，合同测试 13 项全绿（IP_CASES 正负双向 + 预览不含地址本体）） |
| SEC-14 | P0 | 已建 `upstream-waivers.tsv`，格式为路径、规则、理由、预期命中数四列（制表符分隔） | 三种破坏各造一次：① 删掉某条的理由列；② 让台账里某条对应内容在本次扫描中一处都不命中；③ 在同一文件里多加一条已被豁免规则的命中（模拟升级快照混进真凭据） | ① 退出码 **2**（用法错误，不许空理由）；② 退出码 **1** 且输出点名该条台账项失效；③ 退出码 **1** 并打印"预期 N 处、实到 M 处"；**反向**：不得出现"台账存在即全绿"——豁免数与预期数不符必须阻断 | 反向 | 自动化 | PASS（2026-10-14，合同测试三条破坏均符合预期：缺理由退 2、条目空转退 1、数量不符退 1） |
| SEC-15 | P0 | 一个临时目录，内含被 `.gitignore` 全局忽略的后缀样本（`.txt`、`.log`、`.gz`）各放一条合成假秘密 | ① 以目录方式扫描；② 以"按扩展名点名"的方式扫描同一目录；③ 比对扫描器自报文件数与目录实际文件数 | ① 全部命中；② **必须显式暴露为漏扫**（少文件即少命中）；③ 自报数与实际数相等（实测载体全目录 113 对 113、`upstream/` 109 对 109）；**反向**：不得以"0 命中"结论掩盖"根本没扫到那些文件" | 差分 + 反向 | 自动化 | PASS（2026-10-14，目录方式 3 文件 5 命中 对 点名方式 1 文件 2 命中（漏扫被显式暴露）；自报数等于实际数 113 对 113、109 对 109） |
| SEC-16 | P1 | 新闸门脚本 `scripts/observability/snapshot-jiuwen-java-carrier.ps1` 已建（仓内全局 `*.ps1` 被忽略，靠逐条 `!` 否定） | 跑 `git check-ignore -v` 查该脚本，再跑 `git status --porcelain --untracked-files=all` 看它是否可见 | 前者退出码非 0（未被忽略）且后者看得见该路径；**反向**：若两条中有一条说"看不见"，本件的六道闸门就成了只存在于单机的检查（详设 §13-P-11） | 反向 | 自动化 | PASS（2026-10-14，check-ignore 对该 ps1 返回非 0；git status --untracked-files=all 可见（.gitignore 已补否定行，详设 §13-P-11）） |

## 三、事件契约适配（EVT，14 条）

| ID | 优先级 | 前置 | 步骤 | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| EVT-01 | P0 | 阶段① 载体跑通（`fast-` demo，测试态注入确定性模型、不需密钥） | 发一条会流式作答的消息，把 SSE 事件序列原样落盘 | CHUNK 逐块到达、顺序与上游 `QueryChunk.message` 一致、内容只转发不重写；首字时延仅在真实收到首块时才有值。**实测形状更正（详设 79 §13-P-40）**：答案逐字增量在 `llm_output.payload.content`、终块全文在 `answer.payload.output`，上游并不是 `QueryChunk.message` 那一个字段；走过增量后全文不再重发（合同测试第 10 组） | 正向 | 半自动 | PASS（2026-10-15 实测：过网关再过 vite dev 代理，与浏览器同 URL 同报文，余额轮 THINK×25 → CHUNK×5 → COMPLETE → DONE / 2.98s，SSE 序列原样落盘 `tmp/debug/gw-ui-verify.txt`；合同测试 `jiuwen_java_bank_chat_gateway_test.py` 第 1/7/10 组绿） |
| EVT-02 | P0 | 能构造上游"0 内容块"场景（夹具或中途中断） | 请求后观察事件流与页面 | 0 块时**不得**合成一个 CHUNK；页面显示空回复并给出原因；**反向**：不得把空串当成功回复渲染。**接口侧判据本轮已有**：整轮无正文无中断时网关发 ERROR 加受控 `outcomeReason=UNABLE_TO_ANSWER`，不再补 COMPLETE（合同测试第 9 组）；页面渲染那一半要主人点击确认，故本条仍记 NOT_RUN | 缺数不伪装 | 自动化 | NOT_RUN |
| EVT-03 | P0 | EVT-01 同批数据 | 收流到自然结束 | 末块之后恰有 1 个 COMPLETE 且 `terminal=true`；**反向**：未收到末块不得发 COMPLETE。**反向也已实测**：中断轮与 ERROR 轮都不出现 COMPLETE | 正向 + 反向 | 自动化 | PASS（2026-10-15 实测：余额轮末块之后恰 1 个 COMPLETE 且 terminal=true，转账中断轮 0 个 COMPLETE，`tmp/debug/gw-ui-verify.txt` 第 1、2 段；合同测试第 1/8 组绿） |
| EVT-04 | P0 | `fast-` demo 的"余额选卡中断"路径可触发 | 触发中断、再作答续接 | 出 INTERRUPTED 且 `terminal=true`、带 question；`outcomeReason` 不可得时填 `NOT_IMPLEMENTED`；续接后同一 sessionId 闭合，不新造轮次。**实测形状更正**：真载体的中断块是顶层 `__interaction__`（`_interrupt_kind` 在 `payload.value.context`、问题在 `payload.value.message`），同一轮并排的 `controller_output` 不得重复发第二条 INTERRUPTED；`outcomeReason` 在中断态可得不填，本条判据里的 `NOT_IMPLEMENTED` 只用于呈现缺数 | 正向 | 自动化 | PASS（2026-10-15 实测：转账第 1 轮 THINK×14 → INTERRUPTED（question="请确认是否向张三转账100元。"、intent=execute_transfer）→ DONE / 2.60s；同 sessionId 第 2 轮"确认执行" → CHUNK×5 → COMPLETE；平台会话行 `turnCount=2` 恰等于两轮用户输入、未新造轮次，`tmp/debug/recon-ui-hitl.json` 4/4 PASS。**注意**：这是转账 HITL 确认中断，不是"余额选卡中断"，选卡路径仍未测） |
| EVT-05 | P0 | 需 intent-suite 多候选（真实模型路由，reranker 可用 mock） | 触发一句有歧义的输入 | 出 DISAMBIGUATION，`candidateIntents` 非空且不少于 2 项，并附 option 卡；**反向**：单候选不得伪装成消歧事件 | 正向 + 反向 | 半自动 | NOT_RUN |
| EVT-06 | P0 | 需 `bank-intent-acceptance-demo` 的下游失败传播（详设 §4 的 C5 形态） | 制造一次工具或下游失败 | 出 ERROR，`businessResultCode` 取真实码，`outcome=error`；**反向**：不得转成"成功但空"，不得填 SUCCESS 或 ACCEPTED | 反向 | 半自动 | NOT_RUN |
| EVT-07 | P1 | 上游无 THINK 信号（详设 §4 实测"无"）；把 rail 推理与规划钩子关掉 | 跑一轮，统计 THINK 事件数 | THINK 事件数恒 **0**、页面不出现思考流；**反向**：不得用正文或 todo 文本伪装成 THINK。**前提失效（详设 79 §13-P-40）**：本行前置原写"上游无 THINK 信号（详设 §4 实测无）"，本轮实测推翻 —— 上游 `llm_reasoning.payload.content` 是真实推理且与正文分离，网关已按"有钩子事件才发 THINK"接线；所以本条只能在**关掉推理钩子**的前提下成立，不得再当作"上游永远没有 THINK"。与之相对的新证据行见 EVT-08 | 反向 | 自动化 | NOT_RUN |
| EVT-08 | P1 | 真实模型 + rail 推理/规划钩子打开 | 跑一轮多步任务 | THINK 内容由钩子事件驱动且与正文分离；TTFT 只在有实测首块时给出并标注来源。**首块时间有实测来源**：余额轮首个 THINK 1.2s 级、首个 CHUNK 2.71s；转账轮首个 THINK 1.21s、INTERRUPTED 2.60s | 正向 | 手工 | PASS（2026-10-15 实测：THINK 全部由 `llm_reasoning.payload.content` 驱动、与 CHUNK 正文分段且不混排，余额轮 THINK×25 后才是 CHUNK×5；无 THINK 信号的轮次（合同测试第 1/10 组）一条 THINK 都不发。证据 `tmp/debug/gw-ui-verify.txt`、`tmp/debug/vite_proxy_probe.py` 输出） |
| EVT-09 | P0 | **先灌数**：不少于 20 条含不可得字段的会话事件与 Trace（跨两系统各不少于 10） | 查询会话回放与 Trace 详情，逐行检查缺数字段的呈现 | 不可得字段一律渲染 `NOT_IMPLEMENTED` 徽标；**差分**：页面上渲染成 0 或缺数卡片数恒为 0，空串不得代替徽标；空页不得算通过（先看行数下限） | 缺数不伪装 + 差分 | 自动化 | NOT_RUN |
| EVT-10 | P0 | 有 span 计数 oracle（投递前基线、投递后差值） | 跑 5 轮会话，分别统计 `adapter/` 产出与 tracerotel 产出的 span 增量 | **反向**：适配层产出 span 增量恒为 0（一个边界一个 owner：LLM 与工具的 span 只归 tracerotel） | 反向 | 自动化 | NOT_RUN |
| EVT-11 | P0 | **先灌数**：不少于 30 轮，会话事件与 span 两通道都入库 | 对账三处：会话回放轮数、`sessions` 事实行数、由 span 派生的轮数 | 回放轮数等于会话事实行数；**差分**：由 span 派生的数字不得被写回会话事实（两通道互抄次数为 0） | 差分 | 自动化 | NOT_RUN |
| EVT-12 | P1 | 真实模型产出 `gen_ai.*`（详设 §13-P-04 双 owner 冲突） | 同一次逻辑 LLM 调用，比对 tracerotel 直方图与我方指标桶（`ObservabilityMetrics.java` 实测 721 行，争议段在其 252 至 258 行） | 只有一个 owner 的样本进指标真值，另一路显式记为不入库或 `NOT_IMPLEMENTED`；**差分**：两条相加不双计；一条挤掉另一条时页面必须可见原因，不得静默变 0 | 差分 | 手工 | NOT_RUN |
| EVT-13 | P0 | 目录或投影中存在 `WAITING_*` 状态的指标（夹具） | 跑一轮后看指标卡与列表页 | `WAITING_*` 不计成功、不进比率分子、不参与当前健康率；**反向**：`WAITING_*` 不得渲染为 0 或"正常无数据"（I-4） | 缺数不伪装 | 自动化 | NOT_RUN |
| EVT-14 | P0 | 采样率可配；同批数据已预灌使"会话在"可证（不少于 3 轮） | 采样置 0 后跑 3 轮，再查 Trace 列表与会话回放 | Trace 侧为空而会话回放仍有 3 轮；**反向**：Trace 空不得渲染成"0 条会话"或 0 延迟（I-4）（2026-10-16 试跑：前置"Trace 侧为空"在整载体上造不出来 —— 采样 0 时入口侧确实归零，叶子侧仍 3 条 trace × 5 span，见 79 §13-P-66 与 SCT-11 ⇒ 本行**无法评估**，不是"验过通过"，也不是踩了反向断言。已核的部分：会话回放仍有 3 轮、`totalDurationMs` 是真值、`tokenSource=WAITING_SOURCE`、假 0 字段清单为空 ⇒ 反向那半没被违反） | 缺数不伪装 + 差分 | 自动化 | NOT_RUN（被 P-66 挡住） |

## 四、图定义导出（GRF，10 条）

| ID | 优先级 | 前置 | 步骤 | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| GRF-01 | P0 | 载体在图构建期导出定义、单顶层 GRAPH_RUN、定义内联该 span | 打开运行视图 | 有定义才画动态路径；节点、边、分支、子图归属全部来自导出的定义，不来自 span | 正向 | 半自动 | NOT_RUN |
| GRF-02 | P0 | **先灌数**：跨两系统各不少于 3 个 GRAPH_NODE、合计不少于 5 个，且 0 份 `graph.definition`（防空页空转） | 打开运行视图并留截图 | 页面显示"无图定义"或走已采集调用；**反向**：不得由 span 瀑布顺序反推业务路径、不得画回退链（`77` v1.3 现行口径） | 反向 | 自动化 | NOT_RUN |
| GRF-03 | P0 | 夹具分别构造"1 个顶层 GRAPH_RUN"与"2 个顶层 GRAPH_RUN"两份 trace（OTLP json 直投即可，不需模型） | 同一入口下两份夹具对比布局判定 | 复合布局仅在顶层 GRAPH_RUN 不少于 2 时保持；单图走内联定义或已采集调用；**差分**：1 与 2 两种夹具的判定结论不得互相迁移 | 差分 | 自动化 | NOT_RUN |
| GRF-04 | P1 | 定义内联、无外部 revision 引用 | 打开动态路径 | 内联定义即当次快照；**反向**：不得因缺少拓扑存储引用而退回已采集调用（沿用 `78`） | 正向 + 反向 | 自动化 | NOT_RUN |
| GRF-05 | P0 | `adapter/` 导出实现完成 | 校验导出 JSON 的四要素（节点、边、条件分支、子图归属） | 结构与 `78` 一致、可解析、身份字段齐；**反向**：导出正文不得含模型名与系统提示词 | 正向 + 反向 | 自动化 | NOT_RUN |
| GRF-06 | P1 | 灌一份非法 JSON 的定义夹具 | 打开页面 | 该份跳过；无相符定义时走已采集调用；**反向**：不得画半截图 | 反向 | 自动化 | NOT_RUN |
| GRF-07 | P1 | 定义正文超过 8192 字符（阈值取 `GraphDefinitionRegistry.java:30` 的 `MAX_DEFINITION_CHARS`，实测该常量为 8192） | 导出、入库、回读 | 不写带截断标记的半截 JSON，不把截断文本当可解析定义；全文按内容哈希可取回 | 反向 | 自动化 | NOT_RUN |
| GRF-08 | P0 | **先灌数**：`mobile-bank-jiuwen-java` 与 `java-jiuwen` 各登记一份**同名** graph id、内容不同的定义 | 在甲系统详情请求路径 | 只使用当前系统那份定义；**反向**：不得跨系统取同名定义、不得按 latest 猜版本 | 反向 | 自动化 | NOT_RUN |
| GRF-09 | P1 | 定义含 6 个节点，执行记录只覆盖其中 4 个 | 打开动态路径 | 缺记录的 2 个节点标"未知"；**反向**：不得标"未执行"，不得由定义推定执行完整性 | 缺数不伪装 | 自动化 | NOT_RUN |
| GRF-10 | P1 | 真实多意图编排链路（需支持 tool-call 的模型） | 载体真实跑一次多意图，产生不少于 2 个顶层 GRAPH_RUN | 页面复合布局成立且判定与 GRF-03 夹具同源；**反向**：不得用夹具绿灯代签载体真实链路 | 正向 | 手工 | NOT_RUN |

## 五、场景矩阵 14 行 + 拆出的日志腿 1 行（SCT，15 条；前 14 条与计划 §6 逐行对齐，SCT-15 是从 SCT-01/04/09/10 拆出来的独立判据，不对应矩阵行）

> 每行的「期望」按详设 §10 的四项固定顺序写：①期望链路形态 ②平台必须看到 ③反向断言 ④本行当前算覆盖还是缺口。

| ID | 优先级 | 前置 | 步骤（触发输入） | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| SCT-01 | P1 | 阶段① 载体接通、otel 开关已开；预灌同批其余场景数据 | 输入一句"查余额"（单轮查询） | ①1 个 HTTP 或 GRAPH_RUN 根，其下有不少于 1 个模型或工具子 span，无中断分支；②会话回放 1 轮、Trace 树非空、日志按 `session.id` 命中、指标卡有目录身份；③指标缺数不得显示 0；④**覆盖**（计划 §6 第 1 行，smoke 性质，**不作为验收标准**）（2026-10-15 smoke 观察通过：一次输入恰一条终态、`turnCount=1`、根下有工具与模型子 span；但②要"日志按 `session.id` 命中"无数据（P-55），且本行本就是 smoke、不作验收标准 ⇒ 仍 NOT_RUN）（2026-10-15 复跑：日志腿已拆到 SCT-15，本行不再为它扣分；①②其余腿实测通过——1 个入口根 + 工具/模型子 span、无中断分支、会话回放 1 轮、Trace 树非空；但"指标卡有目录身份"这条仍未验 ⇒ 维持 NOT_RUN） | 正向 | 自动化 | NOT_RUN |
| SCT-02 | P0 | `fast-` demo 的三段续接可触发；同一 sessionId | 连续输入：查余额 → 选卡 → 转账账号 → 金额（多轮澄清） | ①不少于 3 轮、含至少 1 个 INTERRUPTED 且 terminal 判定正确、轮与轮同会话；②回放按轮展示、每轮状态不串；③**反向**：澄清轮数不得由 span 数反推，缺 `outcomeReason` 填 `NOT_IMPLEMENTED`；④**缺口 → 待覆盖**；计划 §6 第 2 行阶段归属空白，与详设 §10"阶段① 点亮第 2 行"冲突（见方案 §8-BL-4）（2026-10-15 已跑到三轮三中断/终态的**事件层**：每轮恰一条终结态、同会话；但平台会话只落 2 行、`sequence` 缺 2 ⇒ 判据①"不少于 3 轮"在事实层不成立，见 79 §13-P-51 与《实跑记录》第 2 行，仍 NOT_RUN） | 正向 + 反向 | 半自动 | NOT_RUN |
| SCT-03 | P0 | 需 `bank-intent-acceptance-demo` 的 8 个工具与支持 tool-call 的真实模型 | 触发一次余额查询走工具（工具调用成功） | ①HTTP 根下有 TOOL 子 span、工具耗时独立可见、结果回写业务码；②Trace 树显示工具节点与参数摘要（已治理）、会话回放有回执、指标有工具调用计数；③**反向**：工具耗时不得并入 LLM 耗时、结果码不得缺省成 SUCCESS；④**缺口 → 待覆盖**（计划 §6 第 3 行归阶段①）（2026-10-15 委托证据已齐：同会话 3 条 trace、span 含 `chain.IntentBankRouter`/`tool.a2a_delegate`/`chain.BalanceAgent`/`tool.query_balance`；但 turn 的 traceId 指向不确定 ⇒ 回放看不到叶子内部，且无业务码可回写，见 79 §13-P-52，仍 NOT_RUN） | 正向 + 反向 | 半自动 | NOT_RUN |
| SCT-04 | P0 | 同上载体；可制造下游失败（C5 传播）。**注入顺序是判据前置**：叶子先起、入口起来注册到 card、再运行期停叶子；先在叶子停着的情况下起入口，入口意图目录只剩 4 个候选，那一轮根本不走委托（无 `tool.a2a_delegate`），测不到本行（79 §13-P-64） | 触发一次会失败的工具调用（工具调用失败） | ①TOOL 子 span 状态为错误、错误分支可见且不阻断根闭合；②Trace 详情与日志同时可见失败原因，会话回放终态为 ERROR 而非"完成"；③**反向**：失败不得伪装成功、错误码不得为空或 0；④**部分（原仅 Python）→ 待覆盖**（计划 §6 第 4 行归阶段①）（2026-10-15 复跑：日志腿拆到 SCT-15 后，FAIL 仍成立——不是缺日志导致的，是失败根本没落成信号：span 全 OK、会话 completed；2026-10-16 再复跑：rail 侧已用结构化 `ok=false` + `code` 写 span 且制品确认进了正在跑的进程，8 条 span 仍全 `statusCode=OK`、trace 级 `businessStatus=UNKNOWN / WAITING_SOURCE`，我那个属性一条 span 上都没有 ⇒ 根因改判到内核 `ObservabilityRail`，见 79 §13-P-63，判据**不放宽**） | 反向 | 半自动 | FAIL（2026-10-16 复跑，判据不变）：运行期停掉 `balance-agent` 后从入口打「查我的余额」，网关得 CHUNK + COMPLETE、正文"当前服务暂时不可用，请稍后重试。"，平台该轮 span 全部 status=OK（含 `tool.a2a_delegate`）、会话 `status=completed` ⇒ 三条期望全不满足。**可证的部分变多了**：那条 span 的属性里有完整的结构化失败 `{"ok":false,"code":"REMOTE_UNAVAILABLE","message":"ConnectException","remoteAgentId":"balance-agent"}`，缺的只有"状态"这一腿。证据 `tmp/test/jiuwen-matrix/1016-toolfailure2.json`、`tmp/debug/mx-toolfailure.json`、`tmp/debug/read7.txt`；详设 79 §13-P-53 / P-63 / P-64；见《阶段① 实跑记录》§3.1 的两次复跑对照 |
| SCT-05 | P0 | `fast-` demo 可先验"无效输入失败分支"；完整判据需 bank demo 的风控与拒办码 | 输入一句应被风控拒办的请求（拒办 / 风控中断） | ①出中断或 ERROR，带真实业务拒办码；②会话回放显示拒办回执、指标按拒办分类；③**反向**：不得把拒办渲染成 completed，不得编造原因；④**部分（原仅文本拒办）→ 待覆盖**（计划 §6 第 5 行归阶段①） | 反向 | 半自动 | FAIL（2026-10-15 实测）：中断后回「取消」，载体以 CHUNK + COMPLETE 收尾并宣布"转账已取消，未执行任何操作"，平台两轮 `outcome` 均为 `completed`；且载体不产业务拒办码。踩中本行反向断言"不得把拒办渲染成 completed"。证据 `tmp/debug/mx-refuse2.json`；79 §13-P-54 |
| SCT-06 | P0 | 需 `ManualApprovalComponent` 一类人工确认路径 + 真实模型 | 触发转账后走人工确认与取消各一次（HITL 人工确认） | ①INTERRUPTED 后有 resume 分支，确认与取消各成一条链路；②回放区分"已确认"与"已取消"，取消不得记完成；③**反向**：取消不得升级成 completed，确认等待不得计 0 时延；④**缺口**；计划 §6 第 6 行**未标阶段**、详设 §10 却列入阶段①（BL-4） | 正向 + 反向 | 手工 | FAIL（2026-10-15 实测）：确认腿成立（字面「确认」→ 执行，回执含单号 TR-DEMO-0001），取消腿踩中本行反向断言"取消不得升级成 completed"（`outcome=completed`）。注意续接词必须是字面「确认」或「取消」，「确认执行」会被再问一次（79 §13-P-48）。证据 `tmp/debug/mx-refuse2.json`、`tmp/debug/read11.txt`；P-54 |
| SCT-07 | P1 | 需要 core 的 retrieval 能力，计划 §6 第 7 行**无阶段归属** | 触发一句需要知识检索的回答（RAG 检索） | ①RETRIEVER 类子 span 与命中来源可见；②回放显示引用来源、指标有检索计数；③**反向**：检索为空不得显示 0 命中冒充结论；④**缺口，本批不测**（详设 §1 非目标未承诺 RAG，不得由其他组代签） | 缺数不伪装 | 手工 | SKIP |
| SCT-08 | P1 | `fast-` demo 自带 todo 规划钩子（不需密钥）；若实测钩子不可得本条转 BLOCKED 并回写详设 §4 | 触发一句会多步推理的问题（流式 + THINK） | ①CHUNK 流 + THINK 事件交替、首字与总时延分别可见；②回放区分思考流与正文，TTFT 有值或有 `NOT_IMPLEMENTED` 原因；③**反向**：TTFT 不可得时不得用总耗时冒充；④**部分（无 TTFT/THINK）→ 待覆盖**（计划 §6 第 8 行归阶段②）（2026-10-15 ①满足：THINK 由 `llm_reasoning` 驱动、与 CHUNK 分段，首块 1.2s 级实测；②"回放区分思考流与正文"未证 ⇒ 仍 NOT_RUN） | 正向 + 缺数不伪装 | 半自动 | NOT_RUN |
| SCT-09 | P0 | 载体可并发；`fast-` demo 不需密钥即可并发；交付线 `OtelRail` 以实例字段存 root span（OJD-52 在 0.1.16/930 线上仍在） | 并发 20 个会话、每会话 3 轮同时打（并发多会话） | ①每个会话的父链独立、跨会话 0 串链；②列表按会话分行、traceId 归属正确、日志可按各自 `session.id` 隔离；③**反向**：踩到 OJD-52 必须如实记录为 FAIL 或 BLOCKED，**不得用组件级或接口级绿灯抵**；④**缺口 → 如实记录**（计划 §6 第 9 行：阶段① 记录，阶段③ 或升级解）（2026-10-15 实测 20 会话 × 3 轮 = 60 轮 / 墙钟 26.7s：60/60 COMPLETE、每会话恰 3 行 trace、跨会话共用 traceId 条数 = 0 ⇒ 本样本未踩中 OJD-52（不等于已解）；但②"日志按 `session.id` 隔离"无数据可判，载体不产日志（79 §13-P-55）⇒ 仍 NOT_RUN） | 反向 | 自动化 | PASS（2026-10-15 在同一套新制品上复跑：20 会话 × 3 轮 = 60 轮 / 墙钟 23.3s，60/60 出 COMPLETE、0 异常、0 空终结态；平台 20/20 会话都有 trace 且**每会话恰好 3 行**、**跨会话共用同一 traceId 的条数 = 0**、串链样本为空 ⇒ ①②（除日志腿）成立；③反向未违反。日志腿已拆到 SCT-15，本行不再为它扣分。**如实限定**：这只说明"本样本未踩中 OJD-52"，交付线那个实例字段存 root span 的缺陷仍在上游在档，不等于已解。证据 `tmp/debug/mx-concurrency2.json`；79 §13-P-57、《阶段① 实跑记录》第 9 行） |
| SCT-10 | P0 | **先灌数**：同一裸 sessionId 投两个已登记系统。对照系统以详设 §10 为准，是 `mbank-demo`（producer 用登记表里的 `mobile-ai-bank-agent`，不许猜、不许借 `java-jiuwen-e2e`；实测 `obs_system.resource_service_names` 含 `mobile-ai-bank-agent` 与 `mobile-bank-demo`，`obs_system_producer` 把前者登到 `mbank-demo`）。载体那半边**真跑**（过入口网关打一轮）。不为此拉起 8080。`java-jiuwen` 只在 `mbank-demo` 投不进去时当替身，并写进实跑记录 —— 本轮没用到替身 | 向两个系统各投这一条同名 sessionId 的会话事实与链路（回放、Trace 列表都要能按系统分开看；日志腿已拆到 SCT-15） | ①两系统各自链路互不合并、轮次不跨系统相加；②回放与 Trace 列表两处按复合身份区分且逐行带 systemKey（**日志一腿 2026-10-15 拆到 SCT-15，本行不再以其为准，也不得拿前两腿抵掉它**）；③**反向**：裸 sessionId 不得并成一行或 500，实测是 409 `AMBIGUOUS_SESSION_ID` 且候选两条（79 §13-P-49）；④对照系统已从用例旧文 `java-jiuwen` 改回 `mbank-demo` | 反向 + 差分 | 自动化 | PASS（2026-10-16 实测，会话 `row10-20261016-a`）：载体真跑一轮（27.85s、COMPLETE，3 条 trace，其中一条含 `chain.BalanceAgent` + `sub_agent.dispatch` 的委托腿）；对照半边按已登记 producer `mobile-ai-bank-agent` 灌 1 条 OTLP trace（`POST /v1/traces` 200、parsed=1）+ 1 条 `TURN_COMPLETED`（202 ACCEPTED）—— **这两条是探针数据，不是 `mbank-demo` 的业务真跑，本行证的只有归属隔离**。读回：同一裸 sessionId 下 trace 列表 4 行（载体 3 + 对照 1），逐行 systemKey、0 行缺失、0 行 UNKNOWN，两系统 traceId 集合**不相交**；两系统各一条会话行、turnCount 1 与 1（**不相加**）；每系统详情里 turn 的 traceId 只指向本系统的 trace；裸 id 详情 409 `AMBIGUOUS_SESSION_ID` 候选两条。工具 `test/observability/jiuwen_java_row10_cross_system_probe.py`，证据 `tmp/test/jiuwen-matrix/1016-row10.json`；79 §13-P-65 |
| SCT-11 | P1 | 采样率可配为 0；同批数据已预灌。**前置已实测补齐**：runner 新增 `-SampleRate`（默认 1，不改既有轮次形状），入口与叶子的命令行都核实为 `sample-rate=0` | 采样 0 跑 3 轮（采样=0） | ①无 span 入库；②可靠会话事实仍在、回放可用；③**反向**：Trace 空不得渲染为 0 会话或 0 延迟；④**覆盖，保持**（计划 §6 第 11 行） | 缺数不伪装 | 自动化 | FAIL（2026-10-16 实测，会话 `row11-20261016-sampling`）：①**不成立** —— 入口侧确实归零（对照 `row11b-20261016-sampling` 采样率 1 时入口有 4 条 trace），但**叶子侧照常 3 条 trace × 5 span**（`chain.BalanceAgent`/`http.request`/`llm.qwen3.8-27b`/`tool.query_balance`，OK 12 + UNSET 3）⇒ 采样属性不是载体进程里的唯一采样器（79 §13-P-66）。②成立：`turnCount=3`、每轮恰一条终态、回放可读。③未被违反：`totalDurationMs=24020` 是真值、`tokenSource=WAITING_SOURCE`（缺数就是缺数）、假 0 字段清单为空。证据 `tmp/test/jiuwen-matrix/1016-sampling.json`、`tmp/test/jiuwen-matrix/1016-sampling-rate1.json` |
| SCT-12 | P1 | 自有进程可安全停启（只操作身份核实的自有进程）；outbox 有未 ACK 行。**前置补齐**：runner 新增 `-OutboxDir`（默认每次运行新建库，传了才复用 —— 续投的前提是"换进程但用同一份库"），并用 `-BackendPort 18999` 把投递端点指到没人听的端口制造"未 ACK" | 投递后在 ACK 前停进程再启（崩溃重启续投） | ①重启后未 ACK 的批次续投成功、seq 守恒、平台唯一事实不重复；②列表与台账可见续投痕迹；③**反向**：本条只覆盖"已持久化终态加 ACK 丢失"，不得扩展宣称任意执行中任务恢复；④**覆盖，保持**（计划 §6 第 12 行） | 反向 | 半自动 | FAIL（2026-10-16 实测，会话 `row12-20261016-a`）：**续投机制本身成立** —— 崩溃前 outbox 4 行 `PENDING`（`attempt` 6-7、`last_error=INVALID_INGEST_ACK`，端点确实是死端口），`Stop-Process` 后用同一份库起回真端口，4 行全部离开 PENDING、`attempt` 涨到 9，`seq 连续无洞`、`event_id 无重复`、平台没有重复轮 ⇒ ②与机制那半满足；但**①的"事实不丢"不成立**：4 行里 **2 条判 `DEAD` 且 `last_error=HTTP_409`** —— 平台 `session_fact_events` 该会话的 `sequence_no` 1/2 已被**叶子的两条事件**占住（`turn_id` 是裸 uuid 形态），入口自己的 seq 1/2 撞唯一键 `uk_session_fact_sequence(producer, session_id, sequence_no)` 后被永久丢弃（79 §13-P-67）。同一晚对照轮里叶子侧 seq 1/2/3 也全 DEAD ⇒ **正常轮次同样在丢终态事件**，不只是崩溃场景。③遵守原判据：只覆盖"已持久化终态 + ACK 丢失"，不宣称执行中任务可恢复。三条出路（每服务一个 producer / 入口单点记终态 / 平台改幂等合并键）待批复，不由本层自定。证据 `tmp/test/jiuwen-matrix/1016-sct12-phase1.json`、`1016-sct12-phase2.json`、outbox `tmp/test/jiuwen-outbox-sct12/intent-bank-router.db`（工具 `test/observability/jiuwen_java_carrier_outbox_resume.py`） |
| SCT-13 | P0 | 需真实多意图编排（tool-call 模型）与图定义导出同时就位 | 输入一句跨两个意图的请求（多意图编排 + 图定义） | ①不少于 2 个顶层 GRAPH_RUN、每个有定义、子图归属清楚；②运行视图有动态路径、会话回放有编排证据；③**反向**：无定义时不得由 span 顺序反推路径；④**缺口**；计划 §6 第 13 行标"（图定义导出）"即阶段②，详设 §10 却列入阶段①（BL-4） | 正向 + 反向 | 手工 | NOT_RUN |
| SCT-14 | P1 | 阶段② 前端埋点复用完成；`/obs-api` 代理在位 | 跑一段完整业务流程并点若干卡片（业务漏斗埋点） | ①埋点事件按步落公共摄入路；②漏斗各步计数与会话轮数可差分对账、页面消费到；③**反向**：埋点缺步不得显示 0 转化（缺数不是零）；④**缺口 → 待覆盖**（计划 §6 第 14 行归阶段②） | 差分 + 缺数不伪装 | 自动化 | NOT_RUN |
| SCT-15 | P1 | 载体能产 OTLP 日志（当前**不产**）；日志读路径已被别的系统验通 | 按 `sessionKeyword` 查本载体会话的日志（OTLP 日志腿，从 SCT-01/04/09/10 拆出） | ①日志行按 `session.id` 命中且逐行带 systemKey；②不同会话的日志互不串；③**反向**：不得用 Trace 或会话事实抵掉这一腿（主人的话）；④现状实测：近 24h 平台日志 34 行全部来自 `native-jiuwen`，本载体 producer 0 行 ⇒ 缺在载体侧（79 §13-P-57）。并行会话的 `otel/logs/` 子系统尚未提交，本轮不补、不并 | 缺数不伪装 | 自动化 | NOT_RUN |

## 六、protobuf 原生接收（PRO，12 条）

| ID | 优先级 | 前置 | 步骤 | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| PRO-01 | P0 | 详设 §7 实现完成；改造前基线实测两条控制器的 `/metrics`、`/traces`、`/logs` 三入口均只 `consumes` json | 对 6 个入口（`/v1/` 三条与 `/api/v1/` 三条）各发一份合法 protobuf 报文 | 6 个入口全部 2xx 并按信号入库；**反向**：不得再有入口因内容类型未声明而落 415 | 正向 | 自动化 | NOT_RUN |
| PRO-02 | P0 | 双编码夹具：同一逻辑 payload 各序列化一份 json、一份 protobuf；两系统隔离数据键 | 先 json 投，再 protobuf 投；按 span 数、属性集合、起止时间、归属系统四项比对落库 | 四项逐字段全等（差分为 0）；**反向**：protobuf 路不得丢结构化事件属性或把数组属性静默清空 | 差分 | 自动化 | NOT_RUN |
| PRO-03 | P0 | PRO-02 夹具的 logs 版 | 双编码各投一次 logs | 落库行数、字段、时间全等；身份归一与脱敏在两路结果一致 | 差分 | 自动化 | NOT_RUN |
| PRO-04 | P0 | PRO-02 夹具的 metrics 版；指纹与目录基线可查 | 双编码先后投同一系统同一窗口 | `metric_fact` 指纹与点数一致，不出现新旧两行并存（I-6 防升级期双计）；**反向**：不得因编码不同产生两个 fingerprint | 差分 | 自动化 | NOT_RUN |
| PRO-05 | P0 | 源码可读 | 静态核对两条入口解码后汇入的模型 | 只有一份解析后模型；**反向**：新增的第二套解析实现 grep 命中 0（两套解析即口径漂移，详设 §7-1 红线） | 反向 | 静态 + 自动化 | NOT_RUN |
| PRO-06 | P0 | 3 枚损坏或截断的 protobuf 夹具 | 逐个投 `/v1/traces` | 每个都是 4xx 且拒收台账各加 1；落库行数增量为 0；**反向**：不得静默丢弃、不得半写（部分 span 入库） | 反向 | 自动化 | NOT_RUN |
| PRO-07 | P1 | 含未知字段的 protobuf 消息夹具 | 投递并观察响应与库 | 按 fail-closed 拒绝并落台账；**反向**：不得"忽略未知字段后当空成功"，返回 200 但 0 行入库即判违规 | 反向 | 自动化 | NOT_RUN |
| PRO-08 | P0 | **详设未给数值阈值**（方案 §9-G-4）。现仓 64 KiB 上限实测只覆盖两条 public 路径，不覆盖三条 OTLP 入口 | 阈值确定后，分别投"上限减 1"与"上限加 1"两份 protobuf 报文 | 超限返回 413 且台账可见；未超限正常入库；**反向**：不得无上限（大报文会拖垮摄入线程） | 反向 | 自动化 | NOT_RUN |
| PRO-09 | P1 | 同 PRO-08 需先定超时值 | 半开连接慢发（每分钟几个字节） | 服务端在确定超时后释放连接、线程占用有上界、台账记一条超时原因；**反向**：不得靠延长等待代修复 | 反向 | 半自动 | NOT_RUN |
| PRO-10 | P1 | 批量拆分上限先定值 | 投一份超过拆分上限的请求 | 按上限拆分或整体拒绝；seq 不重不漏、无静默丢弃 | 正向 | 自动化 | NOT_RUN |
| PRO-11 | P0 | 上游 Python SDK 的 OTLP/JSON 单 span 编码器可产报文；我方入站按 32 与 16 位小写 hex 校验 | json 直投路径回归（`traceId`、`spanId`、`parentSpanId` 为小写 hex） | json 路仍 2xx 且正常入库；**反向**：新增 protobuf 支持不得使 json 路变 400 或 415（两条出口都要可用，详设 §7-5） | 反向 | 自动化 | NOT_RUN |
| PRO-12 | P1 | 既有 json 用例集与全量回归可跑 | 按 `AGENTS.md` §5 用**默认**构建目录跑 `./mvnw.cmd -o test`（签收不得用固定目录） | 全量 0 失败 0 错误；存量 json 语义无损 | 正向 | 自动化 | NOT_RUN |

## 七、前端契约（FE，11 条）

| ID | 优先级 | 前置 | 步骤 | 期望（含反向断言） | 判据类别 | 自动化 | 当前状态 |
|---|---|---|---|---|---|---|---|
| FE-01 | P0 | UI 仓在workspace 之外（绝对路径核对） | 清点 UI 目录与本次新增文件 | 只有一份 `mobile-ai-bank-ui`；**反向**：新载体不得复制第二份 UI（副本目录命中 0） | 反向 | 静态 | NOT_RUN |
| FE-02 | P0 | 两栈后端可分别启动 | 用 `VITE_BACKEND_HOST`、`VITE_BACKEND_PORT` 分别指向 Spring AI 后端与 Jiuwen 后端各启一次，同一份代码 | 后端去向由**启动期**决定；**反向**：前端源码内不得出现按框架或载体名分支的判断逻辑（新分支命中 0） | 正向 + 反向 | 手工 + 静态 | NOT_RUN |
| FE-03 | P1 | vite 代理配置在位（`/obs-api` 目标实测 127.0.0.1:9090，rewrite 去掉前缀） | 浏览器 Network 面板核对两类请求去向 | 业务请求走 `/api` 到业务后端、观测与埋点走 `/obs-api` 到观测平台；两栈下映射不变；**反向**：不得把观测请求打到 8080 业务后端 | 正向 | 手工 | NOT_RUN |
| FE-04 | P0 | 后端返回 system_key 的通道就位（详设 §6-2） | 打开会话页检查顶部徽标与其数据来源 | 徽标**只读**显示当前 `system_key`，值取自后端返回；**反向**：不得有切换控件（该位置无 select 或可点按钮，点击不改变授权集合） | 反向 | 自动化（浏览器） | NOT_RUN |
| FE-05 | P0 | **先灌数**：两系统各不少于 10 会话（同 SEC-06 基线）；当前身份授权两系统 | 打开跨系统列表与其中一条跨系统详情 | 列表逐行显示各自 systemKey；聚合区回显 `applied_systems`；**反向**：跨系统集合不得显示为单一假 system、不得平均比率或分位数；**注**：观测平台自身前端曾有"全仓 grep systemKey 零命中"的挂账，本条只签业务 UI 这一腿，不代签观测页 | 缺数不伪装 + 反向 | 自动化（浏览器） | NOT_RUN |
| FE-06 | P0 | `adapter/` 直发 cards 的夹具齐（实测 UI 的 CardKind 共 **6** 类：option、products、spec、account、compare、form） | 前端收到带 cards 的事件，再用同文本但无 cards 的事件各跑一次 | 有 cards 时卡片内容全部来自结构化字段；无 cards 时才允许走文本解析；**差分**：两路互斥且可分别断言。**接口级判据本轮已有（详设 79 §13-P-47）**：网关只从 `tool_output` 的结构量出卡，余额轮过 vite 代理实测 `COMPLETE` 带 `account` 卡且 `source=server`；**页面渲染这一半要主人点击确认，故本条仍记 NOT_RUN** | 差分 | 自动化（组件级 + 浏览器各一次） | NOT_RUN |
| FE-07 | P0 | 可 dump 该文件的措辞正则集合（`src/lib/richParse.ts` 实测 **1177** 行） | 静态扫描 `adapter/`、`demo/mobile-bank-jiuwen-java/` 与 UI 新增代码 | 命中 0：不得把"按后端措辞正则猜卡"的逻辑复制到第二后端；该文件只保留给 Spring AI 版历史行为；**反向**：UI 内新增的按文案猜卡分支数为 0。**反向已有合同测试钉住**：`cards_from_tool_output` 对措辞文本、`"tool error: …"` 护栏话术、以及没有可展示量的 dict 一律返回空列表（第 12/13 组），本层不复制 `richParse.ts` 的正则猜测 | 反向 | 静态 + 自动化 | NOT_RUN |
| FE-08 | P0 | UI 源码可 grep：实测 `traceId` 在 `src/lib/track.ts` 命中 **2** 处（类型声明与请求体构造），无任何赋值调用点 | 断言业务请求 body 字段集合、埋点请求体字段值、关联键 | 业务请求 body 恰为 message、userId、turnId 三项（turnId 可缺省）；埋点体 `traceId` 恒 null；链路关联一律走 sessionId；**反向**：不得新增前端 traceId 字段或在前端自造关联 ID | 反向 | 静态 + 自动化 | NOT_RUN |
| FE-09 | P1 | 详设 §6-5：两栈共用 `scenarios/` 唯一一份场景定义 | 清点场景定义文件的份数与消费方 | 唯一一份、两栈共读；**反向**：不存在第二份场景清单或按框架硬编码的期望副本 | 反向 | 静态 | NOT_RUN |
| FE-10 | P1 | 前端字典实测：`src/lib/intent.ts` 映射表 **11** 个意图键 + 1 个"未识别"兜底（详设 §6-5 与计划 §2 写作"12 意图名"，口径见方案 §9-G-2） | 逐意图名比对两栈夹具用到的意图名与前端映射 | 两栈用到的每个意图名要么命中映射、要么显式走兜底并显示原文；**差分**：兜底不得静默归为"闲聊"而丢失原文；未命中数 0 | 差分 | 自动化 | NOT_RUN |
| FE-11 | P2 | 前端字典 `data/accounts.ts`（实测 187 行）与 `data/productMeta.ts`（实测 267 行）在位 | 用同一份夹具数字在两栈分别触发账户卡与产品卡 | 两栈渲染的账户与产品数字完全一致；不一致即暴露"载体夹具与前端字典未对齐"，判 FAIL 并回写详设 §6-5 | 差分 | 自动化 | NOT_RUN |

---

## 规模与状态实测（命令见方案 §11，本表由命令输出回填，不接受手工估算）

| 组 | 条数 | P0 | P1 | P2 | PASS | FAIL | BLOCKED | NOT_RUN | SKIP |
|---|---|---|---|---|---|---|---|---|---|
| CAR | 16 | 11 | 4 | 1 | 14 | 0 | 0 | 2 | 0 |
| SEC | 16 | 11 | 5 | 0 | 6 | 0 | 0 | 10 | 0 |
| EVT | 14 | 11 | 3 | 0 | 4 | 0 | 0 | 10 | 0 |
| GRF | 10 | 5 | 5 | 0 | 0 | 0 | 0 | 10 | 0 |
| SCT | 15 | 8 | 7 | 0 | 1 | 3 | 0 | 10 | 1 |
| PRO | 12 | 8 | 4 | 0 | 0 | 0 | 0 | 12 | 0 |
| FE | 11 | 7 | 3 | 1 | 0 | 0 | 0 | 11 | 0 |
| **合计** | **94** | **61** | **31** | **2** | **25** | **3** | **0** | **65** | **1** |

## 问题处理及跟踪记录

| 编号 | 问题 | 现状与处置 |
|---|---|---|
| T-01 | 阶段① 的行集三处不一致：计划 §1 判据写第 2/3/5/6/12/13 行"至少六行"；计划 §6 表把阶段① 标在第 3/4/5/9/10 行；详设 §10 写第 2/3/4/5/6/10/13 行 | **已闭合（2026-10-14）**：主人裁决以**详设 §10 为唯一权威**，计划 §1/§6 改为只引用不另立（详设 §13-P-08）。本件 SCT 组行内标注随之收敛，不再按并集判归属 |
| T-02 | 详设 §6-5 与计划 §2 写"12 意图名"，UI 实测 `intent.ts` 是 11 个映射键加 1 个兜底 | **已闭合**：详设 §6-5 按实测改为"11 个意图键 + 1 兜底名"；FE-10 判据不变 |
| T-03 | 详设 §6 引用 `mobile-ai-bank-ui/lib/...` 与 `types/chat.ts`，实际路径带 `src/` 前缀 | **已闭合**：详设 §6 七处路径全部补 `src/` 并实测可解析；`traceId` 一条补了实测证据（全仓除 `track.ts` 自身外零处赋值）。对应方案 §9-G-7 |
| T-04 | 详设 §3.2-1 要求扫"内网/公网 IP"，仓内扫描器实测 10 条规则中 0 条 IP 规则 | **已闭合（详设 P-09 解除）**：扫描器现为 10 + 2 条 IPv4 形态，合同测试 7 → 13 项全绿；真实上游对照 icbc `4261937d` 由 5 处（0 IP）→ 10 处（5 IP）。SEC-02 转 NOT_RUN 后本轮以差分证据判 PASS |
| T-05 | 详设 §7-3 只写"请求体大小上限与连接超时"，无数值；现仓 64 KiB 守卫实测只覆盖两条 public 路径 | **判据已闭合**：详设 §7-3 定值 ≤8 MiB、≤2000 span、连接 10s/读 30s，fail-closed 进拒收台账。PRO-08/09/10 转 NOT_RUN；**实做仍属阶段③**（详设 P-10 记：三条 OTLP 入口当前无体积守卫，属新增防护而非复用） |
| T-06 | 模型端点：详设 §9 记 2026-10-13 三次调用 403 `insufficient_quota`；2026-10-14 复测显示该报错是**按模型名单独计**，同端点同 key 换模型名后非流式与流式带 tools 均可用 | **已闭合**：详设 §9 已按实测重写（模型名 `qwen3.8-27b`、tool-call 与流式两形态均可用、派生超时预算 ≥90s、时延只核形态），BL-1 解除，10 条用例转 NOT_RUN 等阶段① 实跑。凭据仍只存 gitignore 的 `tmp/`（权限 600） |
| T-07 | 第 7 行 RAG 无阶段归属、详设 §1 非目标未承诺 | SCT-07 判 SKIP，只登记缺口，禁止由其他组代签 |
| T-08 | UI 侧 `traceId` 无赋值点（实测仅 2 处声明与组装） | FE-08 据此断言"关联走 sessionId"；若后续详设改为契约内含 traceId，须同批更新本条与方案 §4 |
| T-09 | CAR-04 原判据把详设 §3.1 的"七仓取证基线 9 行"当成"要快照 9 次"，写作"`VENDOR.md` 至少 9 条快照记录" | 与 §2/§3.2 的快照语义冲突：本批只 vendor 一枚仓库一条 commit 的两枚 demo。判据改为"按**实际快照**逐条记录 + 七仓状态指纹表另列"，反向断言补"不得为凑行数把未快照分支写进快照表"。属用例自身缺陷，已按实测回写（CAR-04/05 判 PASS） |
| T-10 | SEC-09 原判据写"**所有入库文档**中的端点与 IP 为掩码形态" | 全仓实测不可满足：本仓历史文档自身有公网演示机地址形态命中（本轮实测 `ipv4-public-literal` 37 处、非回环私有段 9 处，多在云端部署方案与验收报告），把范围写成全仓只会得到一条恒 FAIL 的判据。范围收到**本载体新增文件**，全仓历史命中另列为独立卫生项（不在本件签收范围） |
| T-11 | 描述 IP 规则的那几行文档自身会被该规则命中（详设 §3.2-1 初稿一行命中 4 处，`00 §6` 变更记录同样中招） | 已在详设 §13-P-17 与本件记录：四段版本号样例单独成行/成句，表格行内不能换行就把取数指回详设正文；`AGENTS.md §4` 同批补一条写作卫生规则 |
| T-12 | 豁免台账若无数量列，升级快照时同一文件新增的真凭据会被既有 glob 静默放过 | `--waive-list` 强制四列（路径、规则、理由、**预期命中数**），条目空转或数量不符即返回 1；SEC-14 以三条破坏性对照固化该行为 |
| T-11 | CAR-10 原判据把"bank demo 实测产出 8 个 fat jar"混进 fast demo 的构建条目里，且默认"离线 m2 可构建" | 两处按实测拆开：① 本条只判 fast-intent 构建，且**离线不可构建**（缺 `bsh:2.0b6`、`commons-io:2.19.0`），联网后 BUILD SUCCESS；② bank demo 的多模块 fat jar 计数属另一取证件（该数字来自早先在**上游工作树**的构建记录，本快照尚未复跑），已按详设 §13-P-19 补上第三枚依赖子树后另行核验。判据不得跨载体借数 |
| T-13 | 阶段① 实跑新挂 BL-6：`/query` 在 120s/200s 两种预算下全部无响应、outbox 零写入，且 demo 的 logback ROOT=OFF 使 `--logging.level.*` 程序参数无效 | **业务腿已解除**：真因是 Otel 开关走环境变量导致 L2 上下文启动期失败（ext 的 `otelAgentHandler` 需要一个被 L2 排除的自动配置才提供的 bean），而 `HttpServer.create()` 已先绑端口 ⇒ 表现成"连得上、永不应答"。开关改程序参数后实测两轮真实续接（详设 §13-P-22）。"端口在听不等于跑通"已升级为 CAR-14 的正反两腿判据，反向腿实测退出码 1 |
| T-14 | BL-6 解除后仍 0 条遥测到达平台（CAR-15 实测：本会话 trace 行 0、session 行 0，列表最新时间戳停在本次运行之前） | 新挂 **BL-7**（方案 §8）：ext 的遥测 handler 只在 `agent-id` 非空的上下文创建，而那种上下文（L2）被 D1/D2 双重阻塞；补位件已试并删除（它把启动失败换成服务失败，属更坏）。解除需上游改参数可选性、或改部署形态、或降级签收口径——**属主人裁决项，不自行选路**；`obs_system` 与 producer 登记按"宁缺不造"暂停（实测 ext 默认 `service.name` 是 `edp-agent`，不可当本载体身份）。**本行的三条出路已被实测作废**，真因与解除见 T-15/T-16 |
| T-15 | **BL-7 真因**：bank demo **五个叶子服务**的 fat jar **不含我方 ext**（入口 `intent-agent-runtime` 是例外，pom 已声明、实测 jar 内已有）（`BOOT-INF/lib` 无 `agent-service-adapters-agentcore-ext`，fast-intent 有），所以 OTel 自动配置连候选都进不去；对照读数见详设 §13-P-25 | 载体侧改启动方式（炸开 fat jar + 显式类路径追加 3 个 ext jar），`upstream/` 与我方 ext 均未改一行代码（原批准的"改 ext 约 0.5–1 pd"没用上）。两条否证同时入档：`-Dloader.path` 在 Spring Boot 4.0.7 不生效（CAR-16 反向腿）；应答即停会截掉批导出（新增 `-FlushWaitSec`，默认 45s） |
| T-16 | 到达证据与归属登记**互为前置**形成死锁：未登记时所有业务读路径（含管理员）按 `system_key IN (已登记键)` 过滤，`UNKNOWN` 行一条也看不见；而评审门槛又要求"先证明到达再登记" | 判据改两级到达（详设 §13-P-28、CAR-15 校正）：预登记用唯一不带该谓词的只读出口 `GET /api/v1/traces/debug/span-stats`，登记后才用业务读路径断言归属。附带修掉对账工具自伤缺陷（读平台不存在的 `spans`/`observations` 键），补 `test/observability/jiuwen_java_reconciliation_contract_test.py` 读键合同测试 5 项先红后绿 |
