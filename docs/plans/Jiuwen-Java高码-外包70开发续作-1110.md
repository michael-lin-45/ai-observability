# Jiuwen Java 高码外包70开发续作

2026-11-10（SGT），规则 2026-11-05.r2。以 W/S/U 原分支、原件和逐单元白名单交付。首批状态见[专项交接](../tests/observability/Jiuwen-Java高码-外包70续作与证据交接-1110.md)。此处记录需要复核的合同和实际停止点。

## P10 运行采集入口

当前已授权窗口正常返回 READY 后，仍持有原进程、且在回收之前，从 W 执行：

```powershell
python -B -X utf8 scripts/observability/p10_capture_business.py --run-root <RUN_ROOT>
```

采集器读该窗的 `run-meta.json`、`evidence/owners.json`，用 Windows 监听快照和进程创建时间比对已登记 PID。两栈均为 READY、夹具 ON、运行目录一致才开始写。只向两栈已核本地监听发送业务查询。保留 8 份实际响应及 `evidence/business-capture/{pl-capture-receipt,phase-verification}.json`。目录已存在拒绝覆盖，财富中途未到预期阶段则后续同会话问题不再发送。退出 0 为响应阶段通过，1 为采集或阶段结果红，2 为窗口准入或读写错误。调用者按原窗口合同回收自己的进程。

验证使用现有组件测试入口，由本机 HTTP 测试服务发送两栈格式的响应，真实校验监听归属，采集 8 次实际请求。六项组件通过，exit 0。再次调用同目录在请求前拒绝。对已回收 0025 调用真实入口，实际 exit 2 且没有新建采集目录。历史业务原件仍由独立回放入口验证。日志位于 `tmp/test/p10-live-capture-1110-tests-confirmed.log` 和 `tmp/test/p10-live-capture-recycled-negctl-1110-final.log`。完整双栈新运行、PL-24、同 Trace 日志及 FE-11 分开保留。

## H-M11-INDEX 工具补门

使用现有 `BankNativeMeterPipelineAcceptanceTest` 的实际入口。先检查整型及可精确转为 int，再核非负。负控覆盖负数、两侧越界会窄化为零的值、字符串、浮点和 null。正控为零及 int 最大值。既有原始流两轮标记的 6 个验证一同跑。

`python -B -X utf8 tmp/test/hm11_index_component_1110.py` 只读既有后端产物与测试依赖，编译本次测试源码到私有输出。javac 0、JUnit 14/14、进程 exit 0。命令、产物基准 SHA 和本次源码 SHA 见 `tmp/test/hm11-index-component-1110/receipt.json`。本次属于组件验收器修复，外部模型计量原生窗未重跑。

## 1110 第二批开发回执

逐文件、提交、运行入口、退出码和 SHA-256 见[源码与运行锁](../tests/observability/evidence/closure70-c11-1110/source-and-run-lock.json)。私有运行和历史原件仍保存在 W 的 `tmp/test`。

- P10 夹具绑定 `3825582`。采集前后核对两栈各自启动路径、fixture 版本和内容、记录类型、数据集摘要、装载回执以及进程身份。组件 8/8。已回收的 `0025` 仅通过归档绑定复核，完整新窗仍待执行。下一步由同一候选同时保留两栈各自结构化真值出口、认证平台查询和角色负控。
- D73-P01 `a5a731f`。按主线同窗 flat 负控复跑，补规则前 `promtool test rules observability/prometheus/rule-tests.yml` 退出 1，AGT-002 和 REL-005 错出 0。修后同命令退出 0，`promtool check rules observability/prometheus/recording-rules.yml` 退出 0，检查 41 条规则。下一步由 P10 owner 绑定实际运行配置复验原生窗。
- H-M12-ORIGINS / METADATA `62030f9`。要求精确类名集合、实际端点、同一正 PID 及原类型状态和布尔值。组件 27/27，旧 healthy、append-barrier、append-failure 回执各自只读复核通过。H-M12-CLEANUP 的接续证据见下节。

### P09 C-11 私有源码候选

按主线回执采用显式 `creationRequest`，调用方在创建重试时原样复用。私有候选使用独立 `POST /api/jiuwen/workflow-bank/sessions` 创建路由，成功后再携真实认证和返回的会话调用原 chat HTTP 入口。会话创建与 chat 分开执行，创建重放不会重放聊天。网关与原 UI 如何供应该引用和透传认证由主线复核，本轮保留为待裁决。

交付 [POM 装配](../tests/observability/evidence/closure70-c11-1110/pom-assembly.patch) 和 [Controller 与认证入口](../tests/observability/evidence/closure70-c11-1110/controller-admission.patch)。以 W 固定 `ee0a152` 生成，`git apply --cached --check` 在私有索引退出 0，当前 W 分别 `git apply --check` 退出 0。W 的 POM 和 Controller 有其他在途修改，两份补丁保留待 owner 审核。复验使用固定 Workflow JAR 的嵌套依赖及 `b8101c3` 权威身份 JAR，以实际 `javac` 编译两份源码再启动。POM Maven 打包和网关装配待验。

`python tmp/test/p09-c11-patch-1110/run_c11.py --run run-05` 退出 0。14 项实际 HTTP 检查覆盖缺身份、缺创建引用、外部会话 ID 注入、重放、调用方隔离、属主聊天、撤权和冷启动后的重放及撤权。Redis 6385 从私有 AOF 重载，首轮和重启后均为 4 条归属与创建键。Workflow 绑定 18412，18309 仅检查为空，未接平台。实际类装载首轮和冷启动均核对了候选 classes 与权威 JAR。两轮 PID 已回收。保留 `run-01` 编译入口错误、`run-03` 回收时 Memurai 断开请求套接字、`run-04` 18411 已被其他进程占用的失败原件。当前仅私有 Workflow HTTP 与 Redis 层通过，网关、原 UI 卡片/漏斗和正式 C-11 留待下一步。下一步请主线复核接口及 POM 后，使用固定制品经网关和原 UI 跑同一组身份负控。

### C-11 私有 Maven 制品与 Workflow 网关复验

主线接收直连证据后，进一步核对了 `b8101c3` 权威 JAR 内嵌 POM 与该提交的源码 POM。两者内容一致。复制已批准缓存到本轮私有 Maven 仓，再按 SHA 写入权威 JAR 及 POM。私有 Workflow 构建将 Core 明确钉到先前运行实际使用的 `0.1.17-obs-bank-consumer-1`，live POM 差分仍由原 owner 保留。离线 `package` 退出 0，跳过 Maven 测试。保留 Okio POM 缺失告警，打包及本轮实跑均通过。

W `5498096` 的 Workflow 网关增加显式 `--identity-routes`，固定连接本机 Workflow origin，经 `/api/jiuwen/workflow-bank/sessions` 原样传递认证与创建引用，chat 也用同一受控连接。缺或重复认证在网关返回 401、零上游调用。认证请求的上游重定向返回 502，目标零调用。网关定向 5/5，现有合同脚本退出 0，SSE 4/4。新候选以 `java -jar` 和网关实际启动，私有 18410/18412/6385 的 14 项原 HTTP 检查通过，包括 AOF 冷重启。同一调用方同引用重放返回原会话，异调用方隔离，撤权生效。两次均核对内嵌身份 JAR、Controller 与认证类的实际装载。两轮原 PID 已回收。仍需主线独立复核网关部署和 UI 创建请求的引用来源，再跑原 UI 卡片及正式 C-11。

### H-M12-CLEANUP

W `8e4d945` 让源读取、编译和运行共享首错保留策略。进程回执、输入复核和私有 settings 回收独立执行。定向 29/29，新增缺源和真实 javac 失败叠加回执写失败两项负控。三份历史回执仍能复核，未重跑 Root 原生窗口。

以上命令、退出、源码与制品 SHA、实际启动绑定和逐项原件见[制品、网关与回收证据锁](../tests/observability/evidence/closure70-c11-1110/packaged-gateway-and-cleanup-lock.json)。

## 中断续作后的独立验证

### P10 0240 的 DB 真值与 PL 生成器

`0240` 原窗为 ON，Legacy 和 Jiuwen 的原 UI DOM 均 PASS，回收 `verified=true`。旧业务采集仍把 Legacy 两次正常追问判红，原回执保留。用阶段验证器重验 8/8、退出 0。该窗两个私有数据集声明 `db-truth`，规范 fixture 验证器按设计退出 2。按两栈启动路径、各自摘要和 load receipt 独立核定，两个数据集的实际 records 相等。将来源 SQLite 按原回执 SHA 复制到私有目录，以原加载器分别重做 24 字段回读，两次退出 0，源库与副本前后 SHA 一致。这是归档真值及启动绑定复核。

原 `pl-db` 字段结果各 22/24 EQUAL、2 N/A。另有元数据缺陷，Legacy 的路径与来源误标，Jiuwen 同时误用了 Legacy 回执及摘要。现有生成器属于 W 既有未跟踪文件，主线也未能确认写者。已交[私有最小补丁](../tests/observability/evidence/closure70-c11-1110/p10-pl-stack-binding.patch)。同一 `0240` 原件复现旧串绑，新生成器分别绑定 owner 路径、来源、摘要和各自回执，22/24 结果及逐字段判据一致。原调用参数、跨栈回执、跨栈数据路径三个负控均退出 2 且未写输出。另核 `truth-off2` 是 OFF，原账户/推荐 HTTP 回执 PASS、两栈 DOM PASS、回收 verified。该 OFF 腿与 ON 对照分开。下一步由原写者复核补丁并在下一次同轮真实采集中交正确绑定，以及认证平台同 Trace 日志。FE-11 仍独立。

### 工具补门

- H-M10-CLEANUP `2565961`。每个自有子进程独立回收，保留首错并继续后续步骤。定向 18/18，首错注入后第二个真实 JVM 受控退出 1，后续校验仍执行。
- H-M10-CLOSURE `8f0d283`。实际 Model 复跑入口检查封存 JAR 的显式路径、entry CRC、manifest Class-Path 和 JarIndex。定向 19/19。原封存 161 个 JAR 中缺 `a1-m8-tested-main.jar`，入口在启动前拒绝。现存 160 个均按历史 SHA、CRC 和隐式依赖复核通过。
- H-M13-ERROR-MAP `a833434`。两个真实 Error 故障腿比较完整确定性工具返回 Map。旧判据 6/10、四种变异漏判，修后 10/10。无生产源码差分。
- H-M02-REVIEW-TRACE。主线原 `76ff19e` 的 review 回执逐项列出两个 Important 和唯一 Minor，Minor 对应非法 ISO offset 被归一化。原作者当时升为 Important 并同批修复。当前 W oracle 组件复验 16/16。该条审计定位完成，EVT-10 原生状态另记。

M36-M01 已按 Runtime 当前 `130af877` 准备[只改测试的补丁](../tests/observability/evidence/closure70-c11-1110/m36-typed-http-test.patch)。V1、legacy 和 reactive 的 typed 正向用例补 `type=error` 与原请求 `conversation_id` 精确相等断言。原分包只读应用检查退出 0。主线随后在独立 Runtime 副本执行 Servlet 与 WebFlux 的 27 项 HTTP 回归，实际退出 0，V1、legacy、reactive 三条 typed 正向均核对原 type 和会话 ID。两个接入 R 的测试文件和两份原 XML 已逐 SHA 复核，M36-M01 按测试补门范围完成。[主线接收复核锁](../tests/observability/evidence/closure70-c11-1110/m36-typed-http-intake-lock.json)[源码与检查回执](../tests/observability/evidence/closure70-c11-1110/m36-typed-http-test-lock.json)

### P09 C-11 原 UI 契约草案

主线确认原 UI 的认证来源 `WAITING_SOURCE`。以 U `8c520aa` 私有副本交[会话准入模块补丁](../tests/observability/evidence/closure70-c11-1110/ui-session-contract.patch)，U 当前只读应用检查退出 0。草案仅在标签页存储创建引用，刷新及网络重试沿用同一引用，用户显式新建时轮换。创建成功消费 201/200 返回的权威会话，缺身份、401/403、畸形回执与迟到旧结果均不发 chat。严格 TypeScript 编译退出 0，契约 7/7。下一步取得真实认证 owner 后，再将草案接到原 UI，验证真实 shown/clicked 和办理漏斗。

[P10 0240 证据锁](../tests/observability/evidence/closure70-c11-1110/p10-0240-review-lock.json)及[工具和 UI 契约证据锁](../tests/observability/evidence/closure70-c11-1110/minor-and-ui-contract-lock.json)记录源码、制品、命令、退出码和逐项原件。

## 1110 后续验证与日志来源

### P10 真值采集与 FE-11 准入

W `6307bfa` 增加显式 `--db-truth-snapshot`。只读独立 SQLite 副本，核账户、适当性选样、产品精确字段、夹具风险及两个启动回执。采集前后都重验，默认仍走规范 fixture。组件 12/12。归档 `0025` 规范模式与 `0240` DB 真值模式分别退出 0，交叉模式退出 2。W `d93fe7a` 要求 FE-11 运行 manifest 匹配独立夹具原件的字节 SHA。两份同错且重算摘要的 manifest 在修前误放行，修后 RED。缺独立夹具返回 UNDECIDED。判据组件 27/27、原比较器 14/14。

| FE-11 判据 | 当前证据与待补项 |
| --- | --- |
| A01 | `0025` 规范 fixture、`0240` DB 真值分别复核了两栈启动绑定。下一窗需记录同候选实际消费。 |
| A02 | `0240` 原业务响应阶段 8/8、DB 对照每栈 22 EQUAL 和 2 N/A。工具结构化实际值与同轮 API/DOM 逐字段对账待验。 |
| A03 | 200 ms 跨 API 和 1500 ms 同栈 API/DOM 已做组件判定。同轮原始时间链未齐。 |
| A04 | `0240` 两栈原 DOM PASS。原判据要求的 API 和 DOM 字段逐一关联待验。 |
| A05 | 重复请求组件通过。冻结候选的重复请求、字段、顺序与原卡去重待验。 |
| A06 | 夹具漂移和模式错绑组件拒绝。新窗右栈真实换件负控未执行。 |
| A07 | 来源和制品错绑组件拒绝。新窗实际桩/旧制品拒绝待验。 |
| A08 | 忽略缺字段、两侧同错值组件判红。认证权限已做归档冷克隆独立复验。同轮业务、源与平台对账仍缺。 |
| A09 | mock DOM 组件判红。冻结浏览器路径负控未执行。 |
| A10 | 缺卡组件判红。真实 API 与缺卡 DOM 负控未执行。 |
| A11 | 重复、乱序组件判红。原浏览器负控未执行。 |
| A12 | 组件结果单独为 UNDECIDED。历史 `truth-off2` 的 OFF 只单签归档腿。 |

### 0240 同 Trace 与 Workflow 日志原型

两条 Jiuwen 原 SSE 和 Workflow `p05.turn` 本地日志的会话、turn、request、trace 精确相等。原 H2 冷副本只读 SQL 对出 12 和 17 个 Span，同 Trace 日志均 0。库内其它 103 条日志属于另两个来源。Legacy 原启动处于 default profile。按原平台 JAR 和冷副本重新验证真实认证 API，12/12。管理员查 Trace 200、日志 200 且 `totalElements=0`。同系统无读权限查两种信号均 403，异系统查 Trace 404、日志 403。原 H2 SHA 守恒。前三次诊断分别停于把 health 探针指向业务端口、私有口令摘要缺编码前缀、读取了错误的日志总数字段，原件保留。

按 00 R-85 和 72 N.28 在私有 Workflow 副本准备[默认关闭的补丁](../tests/observability/evidence/closure70-p10-1110/workflow-governed-turn-log.patch)。沿用冻结 JAR 中原 `JavaExecutionLogAutoConfiguration`、其有界 SDK provider 和独立 HTTP 日志出口。实际注册 producer 为 `mobile-bank-jiuwen-java-workflow`，现有平台注册对应 `mobile-bank-jiuwen-java`。固定 `workflow.turn.observed` 正文及事件名，使用本请求真实 Span 上下文。记录属性只有源生成的 turn/request；会话凭据源仍为 WAITING_SOURCE，省略 session。两条启用请求的真实 Collector 日志逐项对回 SSE 和本请求根 Span；默认关与 sample=0 不出该日志。客户端伪造 trace/request、提交原始 session 的值没有进入日志。错误 producer 启动明确拒绝。私有运行 classpath 复用原包嵌套库和两份覆写源码，live Workflow POM/controller 仍由原写者保留。此轮证据到 Collector 文件出口，下一步以独立复核后的固定制品在同一新窗验平台落库、认证查询和 Legacy 对应日志来源。

### P09 绑定请求重定向

U `de46ae5` 让现有绑定 POST 拒绝 307 等重定向。两个私有 loopback HTTP 端点的组件负控，修前第二端点收到 1 次请求、exit 1，修后 0 次且 Vitest 8/8。原 UI 鉴权来源与 P09-A11/A12/A13 保持各自门。

[命令、源码、制品和原件锁](../tests/observability/evidence/closure70-p10-1110/followup-run-lock.json)

## P10 私有平台与固定制品续作

- **PL 单文件交接。** W `ab283c9` 交可独立审查的 `scripts/observability/p10_pl_evidence.py`。主线 `471b8310` 缺该文件，补丁只新增该路径，运行依赖为 Python 标准库。主线当前树和固定 HEAD 私有 index 的应用检查均退出 0。实际应用后的私有副本重放 0240，两栈各 22 EQUAL、2 N/A，退出 0。串用数据路径、串用回执和使用旧参数三项分别退出 2。原 0240 回执及阶段项留档，窗口调用方的候选绑定单列。[补丁与回执](../tests/observability/evidence/closure70-p10-platform-1110/p10-pl-evidence-mainline-lock.json)
- **主线复核后的准入补门。** 原单文件候选会对空期望表写 PASS 0/0，也允许把 0025 的采集目录配到 0240。两项在旧源重现。第二版默认从 run-meta 绑定 runId，核当前采集目录和回执、24 字段闭集、原 SQLite 绑定、夹具和实际装载数据。空、重复、缺字段、同窗伪值及错源在落盘前退出 2，正控保持 0240 双栈各 22 EQUAL 和 2 N/A。26 个定向用例包含原件、历史 0025 和当前 business-capture 路径。旧 v1 采集回执记录 UTF-16 文本长度，缺原始 SHA。生成器按历史长度契约读回原件并记录实际 SHA，回执如提供 SHA 则验证匹配。[第二版回执](../tests/observability/evidence/closure70-p10-platform-1110/p10-pl-evidence-mainline-v2-lock.json)
- **源码与制品。** 固定 W `3fb0bfce4e8915b0cf4d0a5d95692b2786f37725`，私有副本应用两份 Workflow 日志源码差分。候选与同源码未补丁基线分别用同一私有仓离线 Maven 打包，两次退出 0，均跳过测试。140 个嵌套 JAR 的文件名和 SHA 完全一致。相对 0240 的 139 个嵌套 JAR，两个新包均多同一 JCS 1.1。首次 `platform-fat-04` 因直接比较 0240 旧包闭包在启动前退出 1。保留原件，改用同源重建基线核验，单列历史依赖差异。固定候选 JAR SHA-256 为 `bead796a98618a1235293ab8d9f10307cc10fd5a9eb446893fba97712b92ecc7`。类装载回执核实 Workflow 源类来自 fat JAR，日志 SDK 与 HTTP exporter 来自其中的扩展与 OTel 1.64.0 嵌套 JAR。
- **隔离运行。** `platform-03` 用 classpath 原型，`platform-fat-05` 用 `java -jar` 固定候选，各自三次实际只读余额请求、两条 Collector 日志、16 个权限和查询校验、停机后两条 H2 冷读，均退出 0。关闭态管理员 Trace 200 且同 Trace 日志 0。启用态每请求恰有一条绑定同一根 Span 的日志。同系统无读权限两端均 403，异系统 Trace 404、日志 403，匿名日志 401。固定事件和源生成的 turn/request 命中，受控会话值和伪造请求值未进入治理日志。两窗日志 ID、Trace/Span 和毫秒时间分别对齐 API 和冷读。首轮离线校验曾将 H2 本地时间当成 UTC，后按平台制品的 `Asia/Shanghai` 配置复核，保留首次差值原件。原 0240 H2 SHA 两窗守恒，五个自有进程逐窗回收，私有端口无残留监听。[构建、启动、原件和回收锁](../tests/observability/evidence/closure70-p10-platform-1110/platform-and-legacy-run-lock.json)
- **Legacy 裁决。** 0240 的原 JAR 实际以 default profile 启动，命令无 Java agent。制品的 `otel` profile 下有 OpenTelemetry appender 和现行脱敏过滤器。既有启动脚本的 Java Agent recipe 注册 `mobile-ai-bank-agent` 到 `mbank-demo`，原库按该 service 精确查询为 Span 0、日志 0。根 logger 全量转发的字段边界和 N.28 固定事件需要分别核对。已交主线选择受治理的 Legacy 出口，本轮只读定位，Legacy 新运行 `NOT_RUN`。
- **范围与唯一下一步。** 当前通过的是 Workflow 固定候选的隔离日志平台腿。两栈新窗的同夹具消费、业务逐字段、原 UI、同 Trace 平台和 FE-11 各自待验，正式案净变化 0。主线已接收 Workflow 私有运行证据，Legacy 专用出口另见下节。双栈新窗依赖主线对齐接线。

### P10 新采集回执的原始字节 SHA

沿用 `p10-pl-captures-v1`，本工具每条新响应记录原字节 SHA-256，包括失败响应。阶段复核会拒绝有摘要却对不上的原件。旧窗没有该字段，按原长度及阶段判据复放。修前同长度内容替换错误通过，两条真实 loopback 采集缺字段。修后定向 13 项通过，两个采集模式各验八个摘要。0025 和 0240 原回执只读复放各 8/8，原摘要守恒。下一窗使用新采集器，按同窗原件和回执验证每条摘要。[命令、退出和原件锁](../tests/observability/evidence/closure70-p10-platform-1110/p10-capture-digest-lock.json)

### D73-P01 Prometheus 运行复核

私有 Prometheus 3.14.0 分别加载 `a5a731f` 父版本和修后原规则，使用独立 TSDB、实际抓取和 `/api/v1/query`。分母计数均为正。旧规则在同系统终态计数持平时 AGT-002、REL-005 各返回 0，修后均无点。分母单独出现两版本均无点，首轮曾错把它列为旧版假零，保留失败原件。修后未知和跨系统均无点，真实增长的替代终态在同标签产生合法 0，正向 AGT-002=0.5、REL-005=0.4。二次运行退出 0，两进程逐一回收。输入是受控计数夹具，银行真实发射源和平台实际查询路径仍为 `NOT_RUN`。下一次获准 P10 窗按真实生产者和平台 Prometheus 绑定复验。[启动、抓取和查询原件](../tests/observability/evidence/closure70-p10-platform-1110/d73-prom-engine-lock.json)

## P10 Legacy 固定候选与诊断 HTTP

- **源码与制品。** 主线确认复用 `otel` profile 的专用出口。W 私有四文件差分保留原控制器构造和默认关闭，专用 logger 只接受固定 `legacy.turn.observed` 与内部生成的两个 UUID。采样中的本地真实 Span 接收同一组关联键，日志不接入会话和用户字段。未补丁的两个控制器 class 重编字节与 0240 原包一致。私有候选保留 149 个内嵌 JAR 的原字节，固定 JAR SHA-256 为 `3873c9f522fb02550c70e8eb71f2c27b594ed0f3ad8111de491f0d7414cec8c9`。W 应用检查退出 0，主线控制器第 62 行上下文冲突，接线待主线单独适配。
- **组件与隔离运行。** 两个采样配置的定向组件退出 0。最小 Spring 上下文读取同一打包 Logback 配置，经真实 Java Agent 和 Collector 验证默认关、零采样、启用、错 producer 四场景。`legacy-runtime-05` 实际 `java -jar` 启动，原 `/api/bank/chat` 四次受控诊断请求均为 HTTP 200 和业务 `ERROR`。默认关、零采样日志为 0。启用的两条日志各自匹配真实 Servlet Span、两个内部 UUID，错 producer 启动退出 1。运行使用独立资料和端口，关闭广域 Logback/JUL 自动导出，远程 Trace 传播关闭，五个自有进程退出且端口无残留。
- **失败原件与裁决。** `01` 保留冻结 appender 拒绝零长度预安装队列的现场，私有修正版设为一个槽位。`02` 受内存门阻断，未启动。`03` 补齐私有相对 SQLite 目录前启动失败。`04` 原件显示 Java Agent 的 JUL instrumentation 单独导出四条 Tomcat 日志，`05` 在私有启动绑定显式关闭后通过。主线接入需明确专用 profile 和两项广域日志开关，同窗按原 Trace 传播合同核实。当前隔离 PASS 到 Collector 出口，Legacy 认证平台、正常业务、双栈新窗及 FE-11 为 `NOT_RUN`，正式案净变化 0。下一步由主线独立复核并对齐接线，再验证双栈新窗的 Legacy 平台腿。[源码、制品、运行及失败原件锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-governed-turn-log-lock.json)

### Legacy 主线基线适配与双补门

- **允许差分。** 按主线固定 `f357ab783d38b3981cae032e21aa27a354fb2e65` 做六文件私有适配。旧差分在 `BankController.java:62` 附近失败，主线已提交基线新增了超时字段并调整 HTTP 入口。当次 live 并行差分为 `@@ -284 +284 @@` 的报告参数，和新补丁不重叠。固定 index 和实际树的应用检查均退出 0。主线现场源码由原写者保留。
- **启动与业务隔离。** 两个 profile 同时启用时，专用 Logback filter 初始化即要求四个实际 JVM 参数，后续 Spring bean 同样检查。固定 JAR 实际启动的错 producer、缺传播保护、缺 Logback 自动出口禁用、缺 JUL 禁用四个负控均在 Logback 初始化退出 1。Spring 属性不能替代 JVM 条件。观察器 `RuntimeException` 在控制器入口隔离。MockMvc 注入故障前后，HTTP 200、Content-Type、业务 `COMPLETED` 和完整响应字节一致。
- **制品与运行。** 私有 Maven 目标 14 项全绿。固定 JAR SHA-256 为 `7514f24ae75566592d7e2ef54aa6d13037444e12e467a7c3dd879db060493c55`，封存 149 个嵌套 JAR 摘要。小型 Spring 上下文用该候选类与同字节配置实际连 Java Agent/Collector，四场景通过。默认关闭、零采样无日志，启用单日志匹配 Span 与两个内部 UUID，错 producer 拒绝。全应用复验首次低于既有 3 GiB 门槛，未启动，`BLOCKED`。下一步在达到门槛的独立窗执行固定 JAR 的 Legacy 全应用诊断，再和主线对齐双栈入口。认证平台、正常业务和 FE-11 继续按各自门，正式净变化 0。[适配差分](../tests/observability/evidence/closure70-p10-platform-1110/legacy-governed-turn-log-mainline.patch) · [构建、应用检查和运行回执](../tests/observability/evidence/closure70-p10-platform-1110/legacy-governed-turn-log-mainline-lock.json)

### Legacy 固定主线包全应用复验

`legacy-mainline-runtime-02` 的默认关闭真实 HTTP 已得到预期诊断 `ERROR`，无日志。切零采样前可用内存降至 2,729,529,344 B，按 3 GiB 门提前回收，退出 2。`03` 在每次新 JVM 前保持同一门槛，短时不足可等待，端口所有权冲突直接停止。实际 `java -jar` 四个场景完成，driver 退出 0。四条真实诊断均 HTTP 200、业务 `ERROR`；默认关闭与零采样为 0，启用两条均对上本次 Servlet Span 和内部 UUID，错 producer 启动退出 1。已核固定包 SHA、实际类装载、Collector 输出和五个自有进程离场，旧 0240 JAR 原字节守恒。下一步按主线指定的 0240 平台与私有冷库验证 Legacy 单栈鉴权链。正常业务、双栈、FE-11 和正式案仍按各自门。[全应用原件锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-mainline-full-runtime-lock.json)

### Legacy 单栈认证平台诊断

`legacy-platform-diagnostic-01` 新窗以固定 Legacy JAR、0240 实际平台 JAR 和独立 0240 冷库副本启动，开窗前从库中读回 `mobile-ai-bank-agent → mbank-demo`。三条新诊断请求均为 HTTP 200、业务 `ERROR`。18 次认证和负控符合预期。目标读者 Trace/日志均 200，关闭态日志为 0，启用态每条为 1。同系统无日志权限 Trace 200、日志 403；异系统 Trace 404、日志 403；匿名两端均 401。

启用的两条 OTLP 日志逐条匹配 Servlet Span、固定事件、两个内部 UUID 与 API 日志主键和毫秒时间。停机只读 H2 核对两条日志及三个 Servlet Span，原 0240 H2 SHA 守恒，五个自有进程离场。driver 退出 0。验收范围是单栈诊断；正常业务、双栈同夹具、原 UI、FE-11 仍为 `NOT_RUN`，正式案净变化 0。唯一下一步是主线独立复核该平台腿并对齐两栈固定入口，再进入已批准的新双栈窗口。[认证和冷读原件锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-authenticated-platform-lock.json)

### Legacy OTLP 启动实参资源硬化

主线复核原认证诊断的 OTLP resource，确认 Logs 和 Traces 均带 `process.command_line`，其中可见诊断启动值。已保留旧窗原件。新私有候选在专用 profile 启动时要求 Java Agent 配置 `otel.resource.disabled.keys` 的固定六键列表，覆盖命令、命令行、参数、可执行名称和路径、进程标题。只改 `LegacyGovernedTurnLog` 与对应测试，主线当前固定私有 index 顺序应用两份补丁退出 0。实际 Java Agent 为 2.28.1。固定 JAR SHA-256 为 `6f7a23e66942c4bbef026d5c22a6a6c5b4ae873281c2c5b7fcc8fb0dc5af82ac`，149 个嵌套 JAR 与前包同 SHA。14 项定向全绿，缺过滤和仅过滤一个键的实际启动均在 Logback 初始化退出 1。[OpenTelemetry 资源配置](https://opentelemetry.io/docs/languages/java/configuration/#properties-resource)

硬化全应用四场景退出 0，Collector Logs/Traces 无六个被禁键和启动诊断值。硬化认证窗退出 0，18 项权限及负控保持，冷库两条日志和三个 Servlet Span 对齐。临时回环转发器留存 Agent 原始 Protobuf 并原字节转发。7 个报文均无六键、诊断启动值和故意注入的测试值；独立解码对齐两日志及五个 Span，其中三条 Servlet Span 对应真实诊断。角色、制品、原 0240 H2 和进程回收均入锁。下一步由主线把同一启动保护绑定纳入双栈候选，再按实际原件验正常业务、原 UI 和 FE-11。[两文件增量](../tests/observability/evidence/closure70-p10-platform-1110/legacy-otel-resource-scrub.patch) · [二进制与运行原件锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-otel-resource-scrub-lock.json)

### P10 双栈正常业务入场清点

按 JAR 实际字节核，主线派生 Legacy 诊断包缺 `P10FixtureDataset` 与 `AccountTruthStartupReceipt`，0240 Legacy 原包含两者，私有 Workflow 包含 `P10FixtureSeam`。W 分段来源已钉扎，夹具读取与推荐接线见 `24412cf`，账户真值及启动见证见 `00b2b12`，开关配置与其它实际入口以锁内逐文件 SHA 为准。0240 两份按栈构建的数据集绑定同一 fixture 文件和正文摘要，records 逐项相同。两个历史原 UI 启动和 DOM 回执已索引。U 当前有并行未提交内容，新的 UI 来源待主线冻结。

下一门需主线选定 Legacy 夹具装配和共享原 UI 候选，并用同一新隔离窗口核实际装载路径、夹具摘要、业务 API、真实浏览器和平台。FE-11 仍逐 A01–A12 独立判定。[双栈源码、制品和历史装载索引](../tests/observability/evidence/closure70-p10-platform-1110/p10-dual-stack-admission-lock.json)

### P10 Legacy 最小同源接线的历史候选

以主线 `7b353615` 和两份治理日志补丁为固定输入，仅交默认关读取器、原账户/理财工具接线及测试三个文件。私有 index 顺序应用退出 0，主线当时 `4cb17e7` 的只读应用检查退出 0。46 项定向回归通过。实际启动 JAR SHA-256 为 `596d37d105d0f10a9c0465011388231088b65e42ad5dd88665d618a409d553bd`，使用固定技能文件、同版夹具与私有冷 SQLite。关闭仍读原业务结果，打开余额为 85300.50 CNY，受控推荐返回夹具三项 NAV，错栈数据与错 DB SHA 各退出 1。

`legacy-shared-fixture-03` 以回环模型控制选路和参数提取，读取真实工具响应。两个首页原问句走实际 HTTP，推荐分别提交风险「稳健」与期限「中期」。冻结 UI 解析函数对两轮实际追问的标签及请求值逐项相符。它对夹具开启后的终态文本未解析出账户或产品卡。该候选未跑真实浏览器、认证平台或真实模型。

主线预审指出当前理财工具可为异风险、类型及主题回显同一目录，当前补丁仅作历史候选。下一步补可证准入及真实异选项负控，裁决记录为 `FE-11 WAITING`，正式案净变化 0。[三文件历史差分](../tests/observability/evidence/closure70-p10-platform-1110/legacy-shared-fixture-mainline.patch) · [源码、制品与回执锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-shared-fixture-mainline-lock.json)


### P10 Legacy 夹具准入复验

在历史接线后增量四文件。固定 `R2` 场景接收「稳健」，产品按夹具风险及目录中的精确代码类型匹配，具体主题缺来源时明确拒绝。推荐追问的风险按钮原值进入 graph state，超出场景先结束当前业务路径。默认关闭继续原路由与工具。四份补丁在主线固定基线的私有 index 顺序应用，并核对四个增量文件的实际源码字节。

47 项定向测试通过。新 JAR `b202d75099bfa4be83e083e4e506076803bfead5354de181006e5775320e3f3b` 实际运行 `legacy-shared-fixture-05` 退出 0。首页余额和理财原问句走实际 HTTP，回环模型控制 L2 推荐/筛选两条路。正控分别走「稳健→中期」及「基金」。异风险「激进」和异类型「保险」均从实际追问选项提交，响应明确说明夹具不覆盖，未返回产品或触发推荐工具。错目标与错 DB SHA 分别退出 1，夹具与冷 SQLite 摘要无漂移。该包的原 UI、认证平台、真实模型及合窗 FE-11 分列 `NOT_RUN`，正式案净变化 0。下一门由主线接收固定差分后实点两条原首页入口。[准入增量](../tests/observability/evidence/closure70-p10-platform-1110/legacy-shared-fixture-admission.patch) · [原件锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-shared-fixture-admission-lock.json)


### P10 Workflow 正常 SSE 只读卡

基于 W `3fb0bfc` 及原 `bead796a` 治理日志候选，在私有载体补三文件。只从完成的余额、理财计划最终输出构造显示卡，沿原 CHUNK 透传。账户保留原工具 `accountLabel/currency/available`，产品保留代码、名称、风险、起购币种和独立 `nav`。卡片无总资产补值、购买入口或交互绑定，仍使用原业务文本。源应用检查退出 0，三项定向测试通过，实际 JAR `7293079ab549004cad243c31c89da02614892905dcbf6de296a8f532187b2309` 的 140 个嵌套 JAR 与基线同 SHA。

`workflow-readonly-cards-03` 以同版夹具和启动 cwd 下的 `tmp/test` 冷副本复验。两个原问句在治理日志关闭与开启下各跑一次，共四次真实 SSE `CHUNK → COMPLETE`，卡字段及 turn/request/trace 逐项对齐。认证查询及负控 18 项通过，冷库保留两条治理日志，自有进程均回收。早期私有窗保留未注册、脚本变量冲突、候选旧 SHA 门和夹具目录越界的失败原件。

新共享 UI 的合成输入浏览器回执属于 `TEST_ONLY`。下一步由主线把该 Workflow 制品和新冻结 UI 组合后实点两条首页入口。真实浏览器合窗、真实模型及 FE-11 仍 `NOT_RUN`，正式案净变化 0。[三文件差分](../tests/observability/evidence/closure70-p10-platform-1110/workflow-readonly-cards.patch) · [SSE、平台和制品锁](../tests/observability/evidence/closure70-p10-platform-1110/workflow-readonly-cards-lock.json)


### P10 Legacy 正常回包只读卡

在主线固定 `7b353615`、两份治理补丁及 `e92a426` 夹具准入之后交付增量。账户卡复用同次真实查询的标签、币种与可用余额。产品卡取同次推荐或筛选工具的真实代码、名称、风险、起购金额和独立净值；同轮来源核验后才进入终态。卡片无总资产补值、购买入口或交互绑定。状态、业务正文及既有追问协议保持原样，默认关闭不下发新字段。私有固定 index 和当时主线在途树的只读应用检查均退出 0。

72 项定向测试通过。固定 JAR `ea38677adfb656dfb487fffc25ace3cf497b4466eb6996ae938f84e0fb9a5dd6` 实际运行 `legacy-readonly-cards-02` 退出 0。24 次 HTTP 核对 SSE 和 JSON，包括余额、稳健／中期推荐、基金筛选、异风险和异类型。无工具的回环模型声称产品与净值时，既有校验回退且不发卡。真实工具完成后模型正文另有测试净值时，卡片仍保留工具原值。两条错绑启动退出 1，私有进程已回收。首轮脚本在收到推荐 SSE 后因变量名冲突中止，原件留存。

主线使用新 JAR 和冻结 UI 实点是下一步。此制品真实模型、认证平台、原浏览器及合窗 FE-11 保持 `NOT_RUN`，正式案净变化 0。[允许差分](../tests/observability/evidence/closure70-p10-platform-1110/legacy-readonly-cards.patch) · [运行原件与制品锁](../tests/observability/evidence/closure70-p10-platform-1110/legacy-readonly-cards-lock.json)


### P10 Workflow 主线最小源码对齐

主线 `4cb17e7` 仍使用上游余额工具，`format_balance` 是 identity，Controller 尚无固定制品中的卡片、请求身份和持久裁定接线。两个原补丁的只读直接应用均退出 1，冲突位于 Controller。主线已独立实点原固定 Workflow 包及新 UI，并收录一张余额卡和三张净值卡。该结果限于已验固定包。按实际 ZIP 文件重核，Workflow 两包均有 140 个内嵌 JAR，先前锁计入了目录项，现已更正。

接收顺序为账户真值两份源及限定接线、默认关 fixture 与 NAV 投影、只读卡投影及现有 SSE 成功分支。只移植已列的类和方法，不批量导入原提交里的购买、转账、对比、账户列表或其他适配。治理日志需另绑已有 SDK 制品与主线签发的 request 身份，P05 持久裁定按原 owner 的门推进。主线适配编译与合窗 FE-11 保持 `NOT_RUN`。[源码指纹、原差分退出状态和接收顺序](../tests/observability/evidence/closure70-p10-platform-1110/workflow-readonly-mainline-dependencies.json)


### Workflow 主线源适配 ① 账户工具

以主线 `4cb17e7` 固定源码构建独立六文件补丁。显式绑定账户库时，原工具卡进入 `BankWorkflowBalanceTool`，只读查询当前客户后把同一次结果传给 `format_balance`。未配置数据库时保留上游演示行为。绑定后客户无可用账户时走既有失败回包，禁止补值或发成功终态。无总资产或持仓推算。账户源与工具两文件逐字复用 `00b2b12`；Controller、计划与投影只改账户接线。

主线原 POM 所需 Core 0.1.16 由历史隔离仓 SHA 固定，18 项定向测试通过。实际 JAR `e55116b5652eb3e484d39cd58985539636576cd1d0ca21e43c76917bbeed352e` 的 4 条私有 SSE 覆盖原余额、原理财、绑定后的 SQLite 余额和错客户 `ACCOUNT_NO_AVAILABLE`。过程使用回环协议应答端，认证平台、浏览器和正式案分列。先前的依赖缺件和错写负控期望码原件均保留。下一步在此层上接同版只读夹具。[差分与原件](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-readonly-account-lock.json)


### Workflow 主线源适配 ② 同版只读夹具

在账户层之后增加五文件。开关开启时，私有启动目录下的 jiuwen 数据集和冷 SQLite 都须与显式 SHA 匹配。夹具仅作为校验和风险准入，推荐实际执行原注册工具。将原工具返回的代码、名称、风险、净值或年化、起购额和币种逐项对照固定夹具后再交原输出链。关闭保留主线原理财筛选，开启时越界风险不返回夹具产品。

19 项定向测试通过，固定包 `da018250fe515ef7f5917874d8f029b731f937e69f2fe30f31854d42a046c615` 的 8 条私有 SSE 通过。错目标、错夹具 SHA、错 SQLite SHA 三次实际启动均退出 1；异风险与购买请求无夹具结果。此运行使用回环协议应答端。下一步在这两层上附加只读 SSE 卡片。[差分与原件](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-readonly-fixture-lock.json)


### Workflow 主线源适配 ③ 结构化只读卡片

在账户与夹具两层之上交三文件差分。只从完成的只读计划结果构造卡片，沿现有 `CHUNK` 发出。账户保留可用余额、币种与标签，产品保留三条原工具 NAV，设置 `buyEnabled=false`。默认未绑定账户库仍走原演示文本，夹具关闭的理财仍走原筛选。无购买动作或交互绑定。主线旧计划没有购买常量，首轮测试编译原件已留存，负控改为直接提交未注册的计划标识。

最终固定 JAR `66f65d2c9ae7c96543d43543914f2b78b9d74ffafe11ce672ba97da62b59e6ff`。26 项定向测试与 8 条私有 SSE 通过，三种错绑实际启动退出 1。三层内嵌依赖逐项同 SHA，按①②③在主线固定私有 index 顺序应用退出 0。回环应答端只提供协议 ACK，认证平台、浏览器与合窗 FE-11 保持 `NOT_RUN`。

④ 治理日志单列。JAR 内已有 Solution 日志 Bridge 和自动配置，当前主线 Workflow Controller 缺同轮服务端 request UUID，输入边界仍走主线的 `complete/fail`。需由主线提供 request、turn 和实际采样根 span 的绑定，再适配默认关日志出口并复验认证与冷库。正式案净变化 0。[卡片差分和运行锁](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-readonly-cards-lock.json)


### Workflow 主线源适配 ④ 治理日志

在 `4cb17e7` 加①②③后交三个文件。沿现有 SDK Bridge 与自动配置，Workflow 专用开关默认关闭。服务端为每次准入请求生成 UUID，将它与现有 input turn 绑定到实际采样的 `workflow.input` 根 span。完成只读执行后发固定 `workflow.turn.observed`，属性只有 `turn.id` 和 `request.id`。该事件表示本轮执行被观察，原 SSE 协议及 `complete/fail` 裁定路径按原方式运行。主线在途网关及账户库路径修复由各自写者保留。

固定 JAR `2fd564f4261129d6b9623e35ce788042881a62355e9ba9aabb2bbc002f3a16e1`，27 项定向测试通过，140 个内嵌 JAR 与③逐 SHA 一致。实际五次 SSE 覆盖默认关、零采样、未配置根 span 和启用的两条并发请求。两条原生根 span 重叠 264.680 ms，各有唯一 Trace、Span、turn 和 request。原 OTLP HTTP Protobuf 两条记录独立解码后与根 span 逐项一致，伪造头、请求体身份及原会话未进入治理日志。错 producer 实际启动退出 1，组件另用真实 SDK 验无效 span 拒绝。首轮验证器把可省略的 `severityText` 当成必填而退出 1，已保留原件，第二轮按实际 INFO 编号复验退出 0。

同窗认证平台、H2 冷读和原浏览器由主线接续，FE-11 和 P05 完整终态保持原门。正式案净变化 0。[允许差分与原件锁](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-governed-turn-log-lock.json)


## P07 D64 与 D67 原件关联

D67 独立制品的五个 adapter meter 类，与 D64 六角色启动回执所指内嵌制品逐项同 SHA。源码边界为 `OwnedSdkNativeMeterSource` 的 `PeriodicMetricReader` 与 HTTP OTLP exporter，启用后的 provider 调用走 `openjiuwen.gen_ai.model.v1`。D64 整窗四个 producer 共 17 样本和 47108.9283 ms，对齐原 `RUN-005` 查询的 17 和原平台页面的 10+7。该证据范围为历史整窗聚合。`AGT-020` 的原查询为 `WAITING_SOURCE`，无数据点。下一步取原 SDK GenAI owner 的实际 reader/exporter 与独立调用标识，再同 Metric Fact、查询及原 UI 逐调用对账。[制品及聚合回执](../tests/observability/evidence/closure70-p10-platform-1110/p07-d64-d67-source-audit.json)

主线补交的 `adapter-full-r03/raw-otlp/6-3.pb` 与 `actual-genai-two-calls.pb` 原字节一致。私有解码退出 0。`openjiuwen.gen_ai.model.v1` 的秒直方图单点 count=2、sum=0.0041231 s、exemplars=0，属性仅有模型与操作名。由此保留两调用组件出口证据；原 SDK owner、逐调用独立身份及 `AGT-020` 继续按 `WAITING_SOURCE`。[OTLP 原件和解码回执](../tests/observability/evidence/closure70-p10-platform-1110/p07-two-calls-wire-audit.json)

## 待源与待裁决

| 单元 | 待确认点 | 可独立推进的工作 |
| --- | --- | --- |
| P10 | Workflow 与 Legacy 的治理日志各有单栈私有平台原件。待主线固定双栈制品、同版本夹具实际消费、结构化工具字段及同窗原浏览器绑定。FE-11 的 A01–A12 独立判定，D73-P01 仍待真实发射与平台 Prometheus 路由。 | 复用两条单栈诊断的准入、权限负控和冷读方法。下一门为已对齐入口的同一新双栈窗口。 |
| P06 | Route B 的真实 identity 产生边界、attempt 所属执行域和 phase 状态仍需源侧共同确认，独立账本须可在读平台结果前冻结。主线已给 `--source-envelope-v1 --time-unit epoch_ns` 与显式启用合同。 | 使用已交 tapA 新工具，等待独立预置与真实双路绑定后先单轮。历史 pre-SQL 5/5 与 oracle NOT_RUN 分列。 |
| P07/H-M9 | 已批准的 D67 真实 provider 源可复用。逐调用唯一性需用同候选的独立受控调用原件对账，需主线协作核定 provider 见证来源与可用制品。 | D54 原归档限定复核已完成。保留 AGT-020 WAITING_SOURCE。 |
| P05/P05a | Root 裁定与辅助完成的可消费接口、模型完成和真实 attempt 仍缺同一窗口。THINK/Replay 待原 owner 提供安全投影与 Replay 原件。 | 继续使用 r18/r6 各自边界。现有求值器拒绝以其它 attempt 的辅助信号推断当前 Root。 |
| P09 C-11 | W 的 1106 工单记载历史 `window-1106n` 八项联调与 1107 停放。原停放路径和该窗目录当前均不在 W，历史结论按工单范围留存。主线已提供 `b8101c3` 原身份包和固定 JAR，不应重写 verifier 或 Redis owner。新 HTTP 装配需要在当前 workflow 构建中只恢复 C-11 所需调用链，明确新会话创建引用的稳定来源与请求头映射。C12/C13 待主线原执行，受限 D87 不能作为公开接线。 | gateway 转发已补安全负控。私有制品和网关联调已通过，主线独立复核后补原 UI 绑定卡片。 |
| 工具 Minor | H-M11-INDEX 组件补门已交。M36-M01 已由主线在独立 Runtime 副本复跑并接入两个测试文件。 | M10、M12、M13 和 M02 审计证据已登记。 |

## 主线协作

在「OpenJiuwen Java 主线任务-new」直接确认固定源码、制品和责任。新决策先在本文件登记依据与影响，再进入独立可审单元。主线 94 案、D89 与资金执行恢复由原负责人跟踪。

## P10 / N9-FE05 I 原浏览器隔离

主线确认原银行两栈会话 ID 各异。本轮用 W 私有 H2 克隆、私有 VIEWER 和冻结平台的真实摄取接口登记两条 `TEST_ONLY`，实际页面为可观测平台会话回放。使用 D89 native-03 冻结平台后端、原平台前端和 Edge。同一 sid 在 A、B 各只有自己的 producer、详情标记及 Token 117 / 319。空系统查询返回空，原页面显示「暂无会话数据」。

切换负控将平台已经返回的真实 A 响应暂留在私有回环代理。原页面切到 B 时浏览器对 A 报 `net::ERR_ABORTED`，放行后 B 仍保持自己的数据。实际管理员撤掉 B 后，同一页面重新取得同用户的新授权版本，清除旧选择、列表及详情，显式重选前未发业务查询。已撤 B 的认证列表和精确详情分别返回 403、404，随后可显式重选空系统和 A。

运行 `n9-fe05-iso-05` 退出 0，冻结包和原 0240 H2 SHA 已核，私有监听及本轮进程均已离场。四次驱动失败原件单独保留。结论限 N9-FE05 I 层的原浏览器和私有试验输入，正式案净变化 0。下一步由主线独立复核该回执，并按 FE-11 原 A01–A12 推进两栈联合认证与冷库。[命令、制品、逐项 HTTP 和浏览器原件锁](../tests/observability/evidence/closure70-p10-platform-1110/n9-fe05-browser-isolation-lock.json)

随后用主线双栈同窗 `authenticated-pair-06` 实际加载的会话兼容平台包 `40166677` 再跑一次。`n9-fe05-iso-06` 退出 0，四项同样通过，保留独立会话、原 HTTP、截图和启动退出回执。两次浏览器隔离均单列于主线双栈运行。

## P10 / FE-11 A03 与 A05

- **A03 `UNDECIDED`。** 主线 `authenticated-pair-06` 的六份实际浏览器原 SSE 均无可比的业务时间字段，两栈原浏览器脚本也未采同义 DOM 字段。独立核对退出 0。浏览器开窗时间、HTTP Date、turn 前缀和平台 Trace/Fact 时间保留各自含义。待主线确认两栈与原 UI 可比的同义字段，沿用 200 ms 跨 API、1500 ms 同栈 API 到 DOM。
- **A05 私有候选 `PASS`。** 复用 pair-06 实际银行 JAR、同源冻结原 UI 和同 SHA 只读 SQLite 副本。W 单窗中两栈各实点余额及理财原推荐入口两次。Legacy 每次实选「稳健」「中期」，中断阶段无产品卡且本次会话保持一致。重复各从新会话开始。12 份原业务 SSE 与 8 组 DOM 逐次对账，同栈两次字段、卡数和顺序一致，每组一张余额卡或三张无重复产品卡，产品均只读。回环模型和平台协议使用私有试验输入。
- **原件和续作。** `p10-a05-repeat-04` 退出 0，前三轮启动失败保留，自有进程及监听已离场。正式 FE-11 按逐案原门，正式案净变化 0。下一步由主线独立接收 A05，正式 fixture 与 A03 字段裁定记录在本节。[双栈源审计、实参和逐次原件锁](../tests/observability/evidence/closure70-p10-platform-1110/fe11-a03-a05-pair06-lock.json)

## P10 / FE-11 A06 与 A07 准入

旧运行门只检查单栈回执和所报制品是否自洽。私有窗口实际启动旧 Workflow 包 `c5b57035`，其原 API、类加载、进程和响应均匹配本轮回执，旧门仍误放行。现在 `--runtime-admission --prelaunch-manifest <path> --prelaunch-sha256 <独立记录的SHA>` 在字段比较前核两栈实际 JAR 路径和 SHA。现有离线比较命令按原方式运行。组件 31 项和原比较器 14 项各退出 0。

`p10-admission-a06-a07-02` 使用独立的 W 冻结副本和私有库。A06 只改右栈原夹具尾部字节，两栈各真实消费对应数据集，右栈业务卡与正控一致。准入以两份原夹具文件 SHA 判 `FIXTURE_FILE_DRIFT`。A07 用实际旧包和真实原 SSE，准入判 `SOURCE_UNBOUND`。两个负控均退出 1，比较字段数为 0。正控制品与夹具身份通过准入，原严格业务口径仍判 `SHARED_WRONG_VALUE`。

总驱动退出 0，首轮驱动断言失败保留，原件 SHA 守恒，本轮监听和自有进程全部离场。结论限独立私有真实 API 准入，正式 FE-11 `NOT_RUN`。下一步由主线接入独立开窗清单及其 SHA，并按正式夹具口径复验。[源码、制品及逐案回执锁](../tests/observability/evidence/closure70-p10-platform-1110/fe11-a06-a07-admission-lock.json)

## P10 / FE-11 A08–A12 负控

- **A08 两个变体。** 开窗前独立复制夹具，把期望可用余额改为 12000.01。两栈实际消费同一文件 SHA 的独立数据集，均返回工具余额 85300.50，原比较器判 `SHARED_WRONG_VALUE`。配置忽略实际响应缺少的账户总额时，两个缺字段均报 `UNAPPROVED_MISSING`。私有运行 `p10-admission-a08-01` 退出 0。
- **A09–A11 两栈原浏览器。** 真实理财 SSE 和三张原卡先通过正控。A09 从独立私有桩路由返原 SSE 字节，原页面卡片与正控相同，网络台账标记桩且真实业务入口未收到该次末请求，判 `MOCK_DOM`。A10 保持真实 SSE 后移除页面卡片，判 `MISSING_DOM`。A11 实际复制一张和倒序重排分别判 `CARD_DUPLICATE`／`CARD_ORDER`，保留原 DOM 顺序。恢复页面后正控再次通过。固定制品窗口 `p10-dom-negatives-02` 退出 0，首轮继承的模型回执计数断言失败保留。
- **A12 组件边界。** 离线比较器原结果 PASS、退出 0。相同输入进入运行准入得 `UNDECIDED/COMPONENT_ONLY`、退出 2。私有 API 和浏览器窗口的自有资源已离场。结论分别按实际试验输入及注入范围登记，正式 FE-11 `NOT_RUN`，正式案净变化 0。下一步由主线独立复核并继续正式夹具、A03 字段和新窗逐案准入。[实参、原 SSE、原浏览器及逐案回执锁](../tests/observability/evidence/closure70-p10-platform-1110/fe11-a08-a12-negative-lock.json)

## P10 / D73-P01 认证 Prometheus 路由

固定平台 `40166677` 配置 `OBS_METRIC_QUERY_SOURCE=prometheus`，真实认证批量查询走实际 Prometheus `query_range`，原请求和矩阵均保留。已修规则下直接 Prometheus 比率没有 `denominator-only` 值。平台对同一系统的 AGT-002 却返回 `FRESH`，原矩阵只含 `statistic=count`（19.224），平台点的 `value=null`。同次 REL-005 为 `NO_DATA`。在首个确定性偏差处停止，`d73-prom-platform-03` 退出 1，原库与监听守恒。前两轮驱动关于后续查询数量、采样秒截断的断言失败也保留。

下一步在适配层要求比率值存在才接受观测，保持真实零值与有来源的派生回退，再复验认证接口和真实银行发射。D73-P01 为 `OPEN`，银行发射 `NOT_RUN`。[原矩阵与平台失败回执锁](../tests/observability/evidence/closure70-p10-platform-1110/d73-prom-platform-route-failure-lock.json)

## Workflow / FE-11 账户总额来源

按主线裁定在治理④和 SQLite URI 修复后的固定源码上交七文件补丁。通过数据集及库 SHA 校验后，仅 `expectationSource=fixture` 且私有库存在 `p10_fixture_account_total` 时启用总额。实际 `query_balance` 用同一读取查询、同一客户与账户取独立总额，逐一校验总额、可用余额、标签和币种。结构化卡的 `account.total` 来自独立字段。错客户、错账户、错值均发 `P10_FIXTURE_ACCOUNT_MISMATCH`，该次无卡。历史 fixture 缺表、`db-truth` 和关闭三种路径实测保留原可用余额形态。

私有 Maven 30 项退出 0，固定 JAR `cd9f88e6` 与前一包的 140 个内嵌依赖逐 SHA 一致。固定包七种真实 SSE 退出 0，正确绑定发可用 12000.00、总额 12345.67、CNY 与对应标签。库副本包含字面 `#`，原库 SHA 守恒，监听和进程已离场。七文件补丁在独立私有副本做应用检查并复现源码 SHA。原 UI、Legacy 及正式 FE-11 待主线独立接收和联验。[源码差分与制品运行锁](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-fixture-account-total-lock.json)

## P10 / FE-11 全目录与客户风险来源

`p10-catalog-risk-01` 用主线 Legacy `08ed9a29`、Workflow `5b53e5a7` 和账户原 UI r3，在两栈实点「理财 → 看看全部产品」。两栈仍提交现有推荐问，Legacy 实点「稳健」「中期」后返回。原 SSE 和原 DOM 都只显示 `P-001/P-002`、3.25%／1.85%，R3 `P-003` 被当前适当性规则正确排除。试探的产品、目录和风险评估 GET 各返回 404，固定源映射也未发现对应全目录及当前客户风险读接口。进入理财页时「风险测评有效」徽标可见，页面在该段没有银行 API 请求。

严格账户 SQLite `0171b8b9` 用当前客户和账户只读关联原风险评估，值为「稳健」、状态有效，适当性表对 R1/R2 匹配，对 R3 不匹配。原 `fund_product` 无三条 fixture 代码和独立年化列，评估表也无 `assessmentNote` 列。库与原夹具 SHA 守恒，只读写入负控拒绝。浏览器和只读审计均退出 0，监听和进程已离场。

待主线裁定的最小接线为独立的只读全目录入口，显式绑定原 fixture 文件，展示三项与原年化，保持不可申购。当前客户风险应从同账户的有效评估读取，入口使用可信会话客户，缺权限或缺评估分别返回明确状态。`assessmentNote` 缺列与原夹具 null 的映射须单列裁定。原推荐用例继续验证 R3 排除，全目录和风险 API/DOM 各按自己的真实请求归档。正式 A02/A04 和 FE-11 仍按原门。[来源、实参和原浏览器证据](../tests/observability/evidence/closure70-p10-platform-1110/fe11-catalog-risk-source-lock.json)

## Workflow / FE-11 独立目录与真实评估

主线裁定后的五文件补丁基于已接账户总额的固定源码。中英文精确命令复用原 chat 前置，仅在启用严格 fixture、已有账户总额绑定、服务端显式配置客户时查询。目录从锁定的原 fixture 取三条，R3 `P-003` 可见，全部只读。现有 R2 推荐实测仍为 `P-001/P-002`。风险 SQL 同时限定已核客户与所选账户，按查询时有效期判断。有效「稳健」回 `R2`，缺失或过期回 `level:null`，独立目录仍有三条。两类均显式返回 `assessmentNote:null` 和 `assessmentNoteStatus=not_provided`。

严格目录读前后校验启动锁定的库 SHA 及 WAL／journal。错客户、错评级、无显式服务端客户、启动后库字节漂移、历史无表、DB-truth、默认关闭及未注册 owner 均有实际负控。客户端伪造客户、账户及风险字段未改变服务器绑定。该绑定用于私有 fixture 窗，P09 C-11 登录验收单列。

最终固定 JAR `364f76c4`，35 项定向和 11 个私有启动场景／13 个 HTTP 请求均按判据通过。140 个内嵌依赖与基线逐 SHA 一致，五文件补丁独立应用逐源 SHA 一致。原夹具与库 SHA 守恒，本轮进程和监听清零。主线接续独立重编、Legacy 及共享原 UI 联验，正式 FE-11 `NOT_RUN`。[补丁、制品与原 SSE](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-fixture-catalog-risk-lock.json)

## P05 / P05a 重复证据与冲突判定

旧求值器将同一父请求的重复 `attempt_id` 误记为 fallback 成功，只检查首条同 attempt 的辅助信号，也会在首条 Root 的 attempt 无法解析时漏掉已存在的重复 Root。三个最小输入的原旧判定分别是 PASS、PASS、UNDECIDED，驱动退出 1，原件保留。

修后重复 attempt 判 `UNDECIDED/ambiguous_attempt`，后发辅助状态冲突和重复 Root 判 `RED/terminal_conflict`。同 attempt 的一致辅助重复仍保留计数，其他 attempt 的辅助信号仍单列，Root 成败保留原裁定。三项复验退出 0，时间线 48 项、私有原 UI hook 转换组合 4 项退出 0。生产运行与正式案状态按原门。同轮五层及辅助原件到齐后接续原生验证。[源码、红绿输入与组合回执](../tests/observability/evidence/closure70-1110-handoff/p05-receipt-ambiguity-lock.json)

## Workflow / FE-11 A03 业务结果时间

以主线已接收的严格目录源码和固定 JAR `ff477b61` 为基线。单文件补丁在私有严格账户 fixture 下，在成功结果及结构化卡片组装完成后、发送首个携卡 SSE 帧之前读取 `java.time.Instant.now()`，只写入携带 `account` 或 `products` 的顶层 `CHUNK`。源码排除已中断 worker，运行中断仍为 `NOT_RUN`。时间随原业务输出由服务端产生。

离线 Maven 35 项退出 0，固定 JAR `c39afde1`，140 个内嵌依赖逐 SHA 一致，仅控制器及其两个内部类字节有差异。固定包和基线共五个隔离启动、11 个原 SSE 请求，驱动退出 0。严格账户、全目录、原推荐各只在实际携卡帧带一次 UTC，均落在请求开始与客户端首次观察到该帧之间。零卡、未支持账户、原 `ERROR`、`COMPLETE`、`[DONE]`、历史无总额表、DB-truth、关闭态和旧包均无字段。原库与 fixture SHA 守恒，监听清零。

双栈 API 与原 UI DOM 的 A03 仍为 `UNDECIDED`，正式 FE-11 为 `NOT_RUN`，正式案净变化 0。唯一下一步是主线独立接收并重编两栈，用原浏览器按同轮请求验证原 200 ms 与 1500 ms 门槛。[单文件补丁、源码、制品与逐项原件](../tests/observability/evidence/closure70-p10-platform-1110/workflow-mainline-fixture-a03-time-lock.json)

## P05 / P05a 跨端时钟区间与顺序

六项组件反例在旧求值器上退出 1。偏移区间任一端等于观察差值时仍可能同刻，旧逻辑分别误给 PASS 或 RED。无穷偏移和无穷到达时间也曾误给 PASS。缺网关写出时，旧逻辑取 Root 时间推断跨端先后，且确定的本地逆序可被跨端顺序覆盖。

现在仅在整个有效偏移区间都支持同一严格先后时定序。区间端点相等和缺网关时判顺序未知，拒绝非有限时间，保留已有同端逆序。时间线 54 项退出 0，复用原 UI hook 私有副本实采后组合 4 项退出 0。原生同轮、真实 DOM 与正式案状态按原门。唯一下一步是拿到同轮独立模型完成、Root、网关、原 UI 和辅助完成原件后逐层验证。[差分与红绿原件](../tests/observability/evidence/closure70-1110-handoff/p05-clock-order-lock.json)

## P06 / EVT-10 独立先验与启动入口

历史 `evt10-1107d-20261108-163358` 的五轮投前 SQL 5/5。逐轮重新核对四层原件，各轮五个 Trace／Span ID 对齐。两份 tap 摘要各有五个 scope，但 tapA 没有原生 `statusCode`。Collector 的状态与 scope 另列。平台 CSV 没有状态、起止纳秒或独立 scope 封套。旧 release 执行路径当前缺失，已归档 manifest 的 SHA 与历史记录一致。没有同候选独立执行账本、恢复 identity／attempt／phase 到 native Span 的关联，或本轮可执行 schema-v2 spec。

旧窗口入口曾在 driver 结束后按单一 spec 路径补冻，已移除该分支。默认缺源直接挂起，旧 `-SpecPath` 明确拒绝；原有投前 SQL 和四层诊断须显式给 `-DiagnosticPreSql`，按原资源门并单列 `oracle=NOT_RUN`。本轮只复跑入口止步控制，未实际执行诊断。四次入口实测均退出 2，前三次无窗口输出，显式诊断因缺测试 release 在资源门停止。主线工具 47 项及现有捕获工具 16 项离线通过。原 tapA 和平台 CSV 各在对应转换器退出 1，无转换行或回执产生。

下一步由 SDK owner 提供独立成功／恢复账本及原生 Span 关联。拿齐同候选 tapA 状态和平台持久来源后，只开一轮，在 owner 锁内接入逐轮冻结、读前检查与真实双路转换。真实 spec `WAITING_SOURCE`，新原生和 oracle `NOT_RUN`，正式案净变化 0。[逐轮原件、源码 SHA 和止步控制](../tests/observability/evidence/closure70-1110-handoff/p06-evt10-source-recheck-lock.json)

## P09 / 可信卡片视口和 CSS 可见性

U `cf739a0` 修复挂载即发 `shown`，`f6e88c7` 补透明祖先与 CSS 变化。只观察实际子卡片的非零视口交集，并检查标签页可见、卡片 `visibility` 和祖先不透明度。交集内但被样式隐藏时，仅监听相关样式变化及过渡／动画结束，重新获取交集。上报后和卸载时清理监听。该判据属于绑定卡曝光，BUS-017 的 50% 判据仍按原来源独立验收。

独立构建生产渲染组件，在真实 Edge 中使用私有测试卡和接收端。旧包 `before-03` 退出 1，首版 `css-before` 三项退出 1。最终首屏、实际滚入、滚出再进、同绑定重挂、点击及 403 等六项退出 0。实际透明祖先 `0→1`、原地 `visibility:hidden→visible` 和初始透明进入动画三项退出 0。禁用按钮实际按下无点击和业务回调，旧卡无绑定仍能触发回调，私有 403 拒绝后不重放。TypeScript 退出 0，Vitest 15 项通过，浏览器会话关闭且测试监听已离场。

浏览器输入与接收端均为 `TEST_ONLY`。C-11 原调用者仍 `WAITING_SOURCE`，真实业务签发、平台持久和 SCT-14 为 `NOT_RUN`，正式案净变化 0。下一步是在同一冻结原 UI 窗接实际 tool output、权威调用者和认证平台，按同卡对账 shown/clicked 与停机持久行。[单文件补丁、制品和逐项原件](../tests/observability/evidence/closure70-c11-1110/ui-bound-card-viewport-lock.json)

## P10 / 业务采集回执 v2

旧格式允许新采集与历史回放走同一路径。保留阶段匹配时，删去原字节摘要可让同长度替换和异栈端口被旧验证器接受。组件反例退出 1，保留原件。

新采集写 `p10-pl-captures-v2`，每条必须绑定实际原字节长度和 SHA-256，各端点匹配采集时已核的两栈不同 owner 端口。相同端口在发请求前拒绝。验收侧可用 `--require-v2` 明确拒绝历史格式。v1 仅按历史阶段回放，结果显式标为 `legacy-phase-diagnostic`。端口记录用于对账，实际启动与 PID 仍依原窗口证据。

18 项定向测试退出 0。fixture、DB-truth 两个隔离回环窗口各收 8 份原响应，摘要、字节长度及端口逐项通过，自有监听离场。0025、0240 历史各 8/8 通过阶段复核，严格模式各退出 2，原回执及响应字节守恒。正式 FE-11 `NOT_RUN`，净变化 0。下一步在新的真实双栈候选使用 v2 采集并按原门分层核验。[源码和运行原件锁](../tests/observability/evidence/closure70-p10-platform-1110/p10-capture-receipt-v2-lock.json)

## P09 / C-11 认证网关请求边界

旧网关会把重复 `Content-Length`、`Transfer-Encoding` 或比声明短的认证请求转给上游。回环反例中，上游收到请求并返回 201，负控退出 1。已收紧显式身份路由，歧义或非法长度在读体前拒绝，已读字节不足在发上游前拒绝，响应 HTTP 400 并关闭连接。合法创建的原字节和受控调用者凭据照常透传。

原身份与流式定向 12 项通过，默认路由合同退出 0。用最终源码实际启动网关，6 条 HTTP 中 1 条合法请求准确到达测试上游，5 条负控均为 400、零上游调用。网关及自有测试监听已离场。[两文件补丁、实参与原件](../tests/observability/evidence/closure70-c11-1110/workflow-gateway-authenticated-framing-lock.json)

复核主线视口接收与 W C-11 原件后，原 UI 权威凭据仍 `WAITING_SOURCE`，真实 tool output 签发到认证平台及正式 C-11、SCT-14 仍为 `NOT_RUN`。下一步在同一冻结窗口接权威原调用者、真实签发和平台持久事实，正式案净变化 0。

### P10 / W PL 对严格回执的消费

W 的 PL 生成器旧路径按文件名及体积选取响应，原件反例实际选中一份回执外的大文件。新路径发现 v2 时先检查同轮 READY 元数据、原字节与登记的两栈端口，再从回执精确选择各通道。Legacy 理财固定取已完成的第三轮，文本与摘要取自同一次原字节读取。v1 或无回执保留历史诊断入口，`--require-v2` 可明确收紧。

18 项定向通过。实际 CLI 对同一隔离回执排除遮蔽文件，等长替换及回执内部一致但与窗口相反的两栈端口均退出 2、无报告输出。0025 历史入口可只读复核，严格模式拒绝旧格式。W 只签采集消费与来源绑定子门，正式 PL‑24 和 FE‑11 各按原判据。下一步用同一新真实窗口的 v2 原件复核。[命令与原件锁](../tests/observability/evidence/closure70-p10-platform-1110/p10-pl-v2-consumer-lock.json)

### C-11 Windows 早拒测试稳定性

主线独立复验的 `+1` 非法长度在 Windows 遇到 WinError 10053。原测试通过 `HTTPConnection.endheaders(body)` 分开发头和体，可能与网关按合同早拒并关连接竞争。测试现用一次写入完整请求核 400，另用只发头的歧义请求核 400、连接结束和零上游。截断仍按完整写入短体后关闭写半边验证。网关源码 SHA 与原候选一致。

Windows 定向 13 项通过，非法长度、分段早拒及截断三项连续五轮通过。下一步由主线独立应用一文件测试补丁复验，正式 C‑11 仍 `NOT_RUN`。[补丁、命令及原件](../tests/observability/evidence/closure70-c11-1110/workflow-gateway-framing-windows-test-lock.json)

## P10 / 开关输出恢复对照

旧工具会把关窗错误、缺 COMPLETE 的 SSE 或多份候选中的任意最大文件当成恢复输出。三个实际旧 CLI 反例被误记 `OBSERVABLE`，保留原回执。

现在每侧必须有唯一已完成的业务响应。关窗须不含夹具值且明确命中已登记回退值，金额按完整数字匹配。v2 复用精确回执来源，历史目录候选按完成态筛选。已有运行元数据时核两侧真实开关状态，可分开指定 run ID。无启动元数据的材料明确记录 `unbound`，结论限于输出对照。

组件自检 7 项、实际离线对照 CLI 7 组完成。错误、EOF、多候选、无回退值分别保留原因。原 `0240` / `truth-off2` 的 ON/OFF 启动记录对得上，此归档入口中 OFF 仅有 HTTP 汇总，缺工具所需原响应，四条对照均 `NOT_RUN`。正式 FE‑11 `NOT_RUN`，净变化 0。下一步在独立 ON/OFF 窗保留可逐条复核的原完成响应。[差分、命令与原件](../tests/observability/evidence/closure70-p10-platform-1110/p10-restore-contrast-lock.json)

## P05 / r18 采购逐请求归属

采购场景有四条请求。旧摘要在有多个目标时以空服务端输入计算 `root_decision=MISSING`，每条目标同时读了全场景 UI 记录。离线用 r18 原件复现了每条渲染计数被写成四条、缺渲染的请求借到旁路渲染和场景误报 Root 缺失。驱动现按 session/request 筛选 UI，场景多请求以 `PER_REQUEST` 指向各自层状态。单目标仍直接读目标层。直连窗口的网关仍为 `NOT_RUN`。六项定向复验、时间线组件 54 项及两脚本语法检查通过。

r18 复核纠正历史归档关于“窗口内无 root-terminal.json”的括注。四份逐请求 journal 与原 UI 记录逐条按 session/turn/request/trace 对齐，再通过 receipt ID 和序号与原 SQLite 库及 WAL 的私有副本核对。四条本地输入结算分别对应 `TURN_COMPLETED` 序号 1 至 4。只有第 4 条持有该采购场景归档的同请求原 SSE `CHUNK → COMPLETE → [DONE]`。四条 UI 均有到达与 render hook，各自的 `paintEvidence=false`。r18 原件和 r6 平台轮次分别保留。

主线已裁定 Workflow 追问的状态归属。r18 的 `TURN_COMPLETED` 按各请求的 input settlement 签收，SSE `INTERRUPTED` 属于业务等待。主线当前 Workflow Controller 是只读载体。D89 以 Runtime 原 SDK Root 的 typed Source 和 epoch 为权威，现有 D89 原生证据未覆盖 W 的采购路径。该路径今后若进入主线，先建立同 Root 与代次的绑定，再单列状态契约及负控。模型完成、真实 attempt、辅助完成、取消回退和 THINK/Replay 仍待同轮来源。新原生窗口与正式案 `NOT_RUN`，净变化 0。[逐项对账、启动绑定与差分](../tests/observability/evidence/closure70-1110-handoff/p05-request-scope-r18-lock.json)

### P05 / 原帧与四信号矩阵精确关联

r18 的旧矩阵把末次 wire request 与首轮 UI Trace 拼接。旧驱动也允许同 turn 的其他 request、Trace 或 outbox 行参与 `BOUND`。新驱动先核 CDP 路由和原帧唯一四键，再以 session/turn/request/trace 取原 UI 记录，以 outbox 自有的 session/turn/trace 取持久行。矩阵单独显示原档状态，历史缺帧四键字段时把本次重生成的绑定限为 `PARTIAL`，只从同 session/turn/request 的唯一 UI Trace 取索引。

驱动 7 项、矩阵 5 项定向反例均由退出 1 转为 0。用历史 r18 原 SSE 和原 UI、SQLite 私有副本重放，末次请求只关联原 Trace、UI 序号 1/2 与 outbox 序号 4。r12 六场景和 r18 三场景的独立离线矩阵均退出 0，平台层按各轮保留 `NOT_RUN`。新隔离服务启动、新原生及正式案 `NOT_RUN`，净变化 0。下一步在同一冻结候选采到真实 attempt、网关、模型完成和原 UI 画面后，逐请求复核新绑定。[差分、离线命令与原件](../tests/observability/evidence/closure70-1110-handoff/p05-wire-identity-lock.json)
