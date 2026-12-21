# obs-ingest-token 统一 · 测试方案与用例

> v1.1，2026-12-21 补充 WP-9 复测步骤。执行状态按各轮报告和制品分别记录，保留原 63 例分母。
> 设计依据：[81 详细设计](../../specs/observability/design/81-共享摄入令牌统一与启动前校验-开发详细设计-1022.md)。施工入口：[原计划 §9](../../plans/obs-ingest-token统一方案-1022.md)。
> 独立编号 TOK-U/S/M/E/D/P，不改变 Jiuwen 或其他专项正式分母。矩阵中的参数组合是同一用例的必需子检查，不能仅挑一个组合就签 PASS。

## 1. 分层、环境和结果规则

| 层 | 范围 | 执行位置 | 能证明什么 |
|---|---|---|---|
| U | 文件、值、初始化、跨语言 | 每轮唯一 fixture 根，假凭据 | 函数合同，不证明运行后端 |
| S | 启动顺序、目标校验、分发、回收 | 原入口副本加假 stop/start/后端、哨兵进程 | 行为顺序和参数，不替代真实发送器 |
| M | 全读取点迁移 | 静态清单和逐文件 mock 副作用 | 来源切换和原断言保留 |
| E | 协议、实际发送器、落库、查询、重启 | E01～E13 为 Owned；E14 为共享窗口 | 分通道真实证据 |
| D | 版本交付、文档、无泄露、退出码 | 精确交付集合和 canary 子进程 | 可交付性与可信报告 |
| P | P1-A 403 与系统范围 | 自有账号、自有后端 | 人类查询授权；不能替代机器 token |

默认合同入口只跑 U/S/M/D，不访问真实共享后端、不读真实令牌正文、不停止真实服务。每个 fixture 使用唯一目录，绝对路径校验后只清理自己创建的内容；输出放 `tmp/test/ingest-token/<runId>/`。已有 `tmp/test/evidence-round3/` 为历史输入，不覆盖。

结果词表：PASS 必须所有子检查符合且证据存在；FAIL 是实际断言不符；BLOCKED 是前置依赖/授权窗口不足；NOT_RUN 是尚未执行。组件绿、语法绿、健康绿和进程退出 0 不自动升级 E2E。

新 runner 退出码统一为：0=本次请求用例全 PASS；1=存在 FAIL；2=无 FAIL 但存在 BLOCKED/NOT_RUN 或前置失败。未请求的阶段单列，不能混进“全通过”。至少注入一次失败和一次阻塞，验证汇总不会假绿。

## 2. 施工时需要交付的测试入口

下列脚本为**待开发目标**，本次仅写文档；实现前不能把命令当现成脚本执行。

| 文件 | 参数合同 | 责任 |
|---|---|---|
| test/observability/run-ingest-token-contracts.ps1 | Suite=unit/startup/migration/docs/all，默认 all；CaseId 可选；OutputRoot 必须在 tmp/test 下 | 调度 U/S/M/D、严格汇总和退出码 |
| test/observability/ingest-token-contracts.tests.ps1 | 接收 CaseId、FixtureRoot、OutputRoot | 断言、假服务、独占写入/并发、哨兵和入口副本 |
| test/observability/test_ingest_token_support.py | 标准 unittest；共享同一组值向量 | Python 读取与错误分类，不自动运行原业务探针 |
| test/observability/run-ingest-token-e2e.ps1 | Phase=Preflight/Owned/Shared；CaseId 可选；OutputRoot；SharedWindowManifest 仅 Shared 必填 | 启动/回收自有实例、分通道数据对账；共享阶段不自动停止未知进程 |
| test/observability/fixtures/ingest-token/ | value-vectors.json、empty-probe.json、正负信号/事件、假后端与假子进程 | 假值明确标注 fixture；不含真 key、cookie 或业务原文 |

Preflight 只检查运行依赖、输入和占用，不默认对共享服务发请求。Owned 使用 81 §8 的新库/凭据/端口，先记下共享文件 hash/mtime（不读正文），finally 比对。共享阶段由已确认的窗口触发，manifest 记录当前实例/发送端、目标/查询源、精确可停进程和回退方案；文件本身不能授予权限。

## 3. 六条验收要求映射

| 原要求 | 主要用例 | 判定限制 |
|---|---|---|
| 标准/手工切换、普通重启令牌不变 | U14、S11、S13、E13、E14 | 文件不变还须新进程接受值；共享 E14 不可由 Owned 代签 |
| 旧环境不覆盖指定文件 | U03、U20、S12、M02、M03 | 四变量和实际子进程均检查 |
| 缺文件/不匹配时失败前不停服务 | S01～S10、S15、S16 | 同时断言 stop/launch/DB/状态写调用次数和哨兵存活 |
| 隔离运行不污染共享 | M05、S12、S16、E13 | 共享文件及父环境前后守恒，保留 Owned 安全闸门 |
| 三信号和会话能接收、可查；反例拒绝 | E01～E12、P02/P03 | 按信号、发送器及复合身份分开，不认旧库全量增长 |
| 日志/命令行不输出正文 | U19、D03、E 各组 | 静态搜索之外必须 canary 动态检查 |

## 4. U 组：读取和初始化

执行入口为合同 runner 的 unit 组；每例同时检查无网络/无服务调用、无真实文件写入。错误断言必须匹配指定安全错误码，不能只 catch 任意异常。

| ID | 准备与步骤 | 必须断言 |
|---|---|---|
| TOK-U01 | fixture 权威文件放 obs_ 形态假值；调用 Resolve | 返回值精确相等，字节/hash/mtime 不变，无正文输出 |
| TOK-U02 | fixture 放 64 位十六进制假值；调用同一函数 | 正常读取，不要求 obs_ 前缀 |
| TOK-U03 | 四种分发环境变量分别设为与文件不同的假值，再全部设错 | 文件仍胜出；告警不含两边正文；大小写不同也识别为不同 |
| TOK-U04 | canonical 文件不存在，旧文件与继承环境都有值 | 抛 INGEST_TOKEN_MISSING，不发生旧源回退 |
| TOK-U05 | 用字节 API 建零字节文件 | 抛 INGEST_TOKEN_EMPTY；不是 null.Trim 或其他任意异常 |
| TOK-U06 | 文件只有空格、制表符或换行 | 各组合均 INGEST_TOKEN_EMPTY，不生成新值 |
| TOK-U07 | 合法长假值中插入 LF、CRLF、第二行 | 全部 INGEST_TOKEN_INVALID；不是只取末行 |
| TOK-U08 | 假值内部插入空格、TAB、NUL、DEL 和非 ASCII 字符 | 均 INVALID，错误输出不回显原输入 |
| TOK-U09 | 归一后长度分别为 31、32、512、513；另建大于 4096 字节文件 | 32/512 可读，31/513/超大文件 INVALID；不锁定单一长度 |
| TOK-U10 | 单个 UTF-8 BOM、首尾空白、末尾 CRLF 组合 | 返回归一化合法值；内部空白仍拒绝 |
| TOK-U11 | 分别对缺失、空、非法文件传 AllowMissing | 只有缺失返回空；空/非法仍抛对应码 |
| TOK-U12 | 文件写入非法 UTF-8 字节序列 | ENCODING；不使用替换字符继续 |
| TOK-U13 | 在不存在文件的 fixture 显式初始化 | 新值为 32 字节随机数的 64hex 表示；权威文件完整；普通读取未调用初始化 |
| TOK-U14 | 已存在有效文件，连续初始化两次 | 值、字节、hash、mtime 不变；不存在重写步骤 |
| TOK-U15 | 已存在空/非法文件后初始化 | 对应 EMPTY/INVALID；不覆盖、不修复成新值 |
| TOK-U16 | 两个真实子进程以屏障同时初始化同一 fixture，刻意延迟首个写入者 | 两方成功且得到同一值；目标无半写；锁竞争者不能因短暂共享冲突误失败 |
| TOK-U17 | 模拟无读取权限、创建/写入/重命名失败 | IO 分类准确；不当作正常竞争回读；不留半成品权威文件 |
| TOK-U18 | 自有子进程持锁超过 5 秒，再释放 | 前次 LOCK_TIMEOUT 且有界退出；后次可恢复；不删他人锁或临时文件 |
| TOK-U19 | 调用显式初始化 CLI，捕获 stdout/stderr/各 PS 输出流和进程 argv | 只有创建/复用与长度；函数返回值被接住，canary 不出现 |
| TOK-U20 | PS/Python 遍历同一 value-vectors，再测试 Python 导入及 Shared/Owned 参数 | 同输入同归一结果/错误码；导入无副作用；Shared 禁任意换源，Owned 禁越界 |

## 5. S 组：实际入口的启动前检查

使用原入口逐字节副本，放入唯一 fixture 仓库布局；仅其外部 stop/start/数据库/子进程操作替换成记录调用的假件。不得重写一份“理想入口”来测试。记录入口源码 SHA，确保检验的是待交付版本。

哨兵为本轮自有无业务进程，记录 PID/路径/启动时间，失败路径结束后仍须存活。假后端只接受假 A；假文件可放 B；测试不需要修改真实共享 token。

| ID | 准备与步骤 | 必须断言 |
|---|---|---|
| TOK-S01 | 标准 start，文件缺失 | 失败；stop/launch/DB/状态覆盖调用均 0；哨兵存活 |
| TOK-S02 | 标准外层 restart，文件缺失 | 同上，特别断言外层 stop 未调用；保留旧实现 stop=1 的 RED 证据 |
| TOK-S03 | 手工 restart，文件缺失/空 | 同上，且不生成账号/新令牌，不覆盖旧 READY 指针 |
| TOK-S04 | 手工显式 stop/status，文件缺失 | stop 仅结束已核实自有对象；status 只读；不因 token 缺失拒绝用户指定动作 |
| TOK-S05 | 目标接受 A，文件为 B，分别跑两个 restart 和 reuse | REJECTED，所有 stop/launch/DB 写为 0；文件 B 不被改成 A |
| TOK-S06 | 目标接受 A，文件 A；旧环境 B | 探活通过后才调用 stop/start；子进程获 A；告警不是阻断 |
| TOK-S07 | 未知监听者也返回 UP/200 | 身份核验先拒绝，不给未知目标发带 token 请求，不调用 stop/kill |
| TOK-S08 | 已识别目标超时、断连、500 | TARGET_UNVERIFIED；不轮换、不自动重启、不归因为 token 不匹配 |
| TOK-S09 | 返回 302、HTML 200、业务 code 非 0、parsed 非 0、缺字段 | 各组合 TARGET_INVALID；无代理/重定向绕行；失败前不停服务 |
| TOK-S10 | 所有目标端口空闲，启动自有假后端；后端就绪后拒绝 A | 后端启动后才验证；未启动 Collector/发送器；仅回收本轮新进程；共享未动 |
| TOK-S11 | 打开快照后并发写入/替换文件；另在快照建立前换值 | 持锁写入被拒，stop/start 期间使用同一快照；建立前换值必须重新完整预检；句柄最终释放 |
| TOK-S12 | 父环境四变量分别为旧假值或不存在；捕获所有实际子启动环境 | 各发送器取映射后的文件值；父环境退出后精确恢复；状态/日志无值 |
| TOK-S13 | 分别以 sql/prom 配置及手工当前查询源运行假交接 | profile、查询源、数据库、端口、保留策略未被凭据整改顺手改默认；记录前后摘要 |
| TOK-S14 | BackendUri 使用非回环、userinfo、query、fragment，或状态目标与参数不同 | 在网络、stop、launch 前拒绝；不把凭据拼 URL |
| TOK-S15 | OwnedRunRoot/状态/JDBC 指共享路径、通过 .. 或 reparse point 越界 | 全部失败关闭；不删文件、不碰共享进程 |
| TOK-S16 | 启动中断、子进程失败、PID 被复用、正常完成四分支 | 只回收本轮身份一致进程；父环境/共享文件守恒；Environment.Exit 前已显式释放快照 |

## 6. M 组：迁移回归

| ID | 准备与步骤 | 必须断言 |
|---|---|---|
| TOK-M01 | 重扫全仓可执行读取，和 81 §7 基线逐项对照 | 15 基线文件均有处置；新增命中不能漏；交付版本无 Shared 旧读取，注释/历史/精确反例夹具单列 |
| TOK-M02 | 对 81 M01～M08 的 8 个 PS 文件逐一捕获读取/启动/请求，使用 fixture 和 mock 原副作用；A 模式父环境放假 LLM canary/非回环目标 | 公共来源/目标检查和 Java 变量正确；不静默关事件；A 子环境不采用旧凭据/目标。值只在内存比较，不把环境全集/秘密写证据；原断言保留 |
| TOK-M03 | 对 81 M09～M15 的 7 个 Python 文件逐一执行凭据调用合同，拦截原网络和 DB | 都调用公共函数；row10 默认值及参数限制正确；不再取旧文件末行 |
| TOK-M04 | 只保留旧文件，canonical 缺失，再调用所有 Shared 读取入口 | 全部明确失败；不能“为了兼容”回退旧文件或继承值 |
| TOK-M05 | 运行自有临时凭据分发合同，并检查 run-b1-task6/native runner 的原有安全门 | 自有值只到自有后端；共享 hash/mtime 与父环境不变；自有 JDBC/工作区/端口保护未取消 |
| TOK-M06 | 三处 hash validator 的离线反例，以及原图/身份/隐私/治理断言的源码/夹具定向回归 | 错误 SHA256/hash 仍拒绝；原规则未放宽。本例不运行共享业务验收，原需真环境的用例另列并保持真实状态，不能因本例 PASS 重签 |

## 7. E 组：真实摄入与授权查询

每轮 fixture 都生成新的 runId、traceId/spanId、event_id/session_id，保存预期身份清单。先登记本轮测试 producer，不抢已有映射；所有查询采用同一明确窗口。导出响应只保留必要身份和计数，不存业务正文或 Authorization。

| ID | 准备与步骤 | 必须断言与证据 |
|---|---|---|
| TOK-E01 | 实际标准 Collector，经 OBS 变量出口发送一条已治理指标 | 正常接收；metric_fact 身份/时间/值正确；MetricQueryPort 授权读可见，不用其他系统点代证 |
| TOK-E02 | 同一实际标准 Collector 发送一条 trace | 指定 trace/span 新增且系统归属正确；授权 Trace 查询可见 |
| TOK-E03 | 同一实际标准 Collector 发送一条 log | 指定本轮日志身份落库并授权可查；不能只看 exporter 无报错 |
| TOK-E04 | 实际 native Collector，经 OBS_E2E 变量出口发送指标 | 同 E01；证据明确为 native 出口，不能沿用 E01 |
| TOK-E05 | 同一实际 native Collector 发送 trace | 同 E02；记录该 Collector PID/配置 SHA/目标 |
| TOK-E06 | 同一实际 native Collector 发送 log | 同 E03；正常日志接收关闭原 logs 401 子问题 |
| TOK-E07 | native 实际启动链注入 BANK 变量，确定性只读请求产生可靠事件 | 完整事件 ID、实际 HTTP/业务码、Outbox SENT→Inbox 正常处理→会话事实→授权查询；422 不能算正常链 |
| TOK-E08 | Java fast/bank 分别从各自启动器取值，走实际只读请求与真实 Java 发送器 | 两个子场景分别保存证据；不用银行载体结果代 fast；无模型依赖可用时精确 BLOCKED，不手工设置 token 绕过启动器 |
| TOK-E09 | Spring Agent 从标准启动分发 OBS 值，合法只读请求产生事件 | 与 E07 同层对账；记录实际业务响应。业务 400/进程消失需实际错误证据，不能猜原因后签业务成功 |
| TOK-E10 | 在 Owned 后端对设计列明的机器入口逐个发错/无凭据 | 均 401且对应事实增量为 0；不能由一个 /v1/metrics 反例代签全部 |
| TOK-E11 | 正确凭据发不支持 schema 的单事件，以及包含正常/隔离条目的 batch | 单条 422 的隔离记录明确；batch 207 逐项核对。客户端可停重试但报告不算正常业务事实通过 |
| TOK-E12 | 正常事件接收后用相同幂等身份再次投递 | 首次 202 ACCEPTED、重复 200 DUPLICATE；正常事实不重复；对照完整 producer/event_id |
| TOK-E13 | 自有后端/Collector/发送器至少重启两轮，每轮发新数据，比较运行前后共享基线 | 自有凭据不变，新 PID 接受同值且新数据可查；共享文件/父环境不变；自有进程退出无残留 |
| TOK-E14 | 已批准共享窗口：标准→手工→标准串行切换，并各普通重启一次；每次做分通道冒烟 | 共享文件 hash/mtime 不变；目标/查询源不漂；新实例接受同值；本系统新点/日志/事件可查；所有仍在用发送端恢复；未知进程不被清理 |

### 7.1 WP-9 复测细则（不增加用例编号）

- **E01、E04**　私有测试用 `run-ingest-token-owned-jar.py` 的 `--probe-id <本轮唯一后缀>` 区分窗口，测试库显式开启演示种子。分别记录 standard 和 native 的实际 probe_model、时间窗、指标 ID、值及授权查询结果，再与 metric_fact 标签逐条比对。旧窗口同值不能代证，不改变平台默认种子策略。
- **S15、E08 Bank**　先运行 `python -B test/observability/spl_bank_owned.py`。Shared 缺共享状态、Owned 缺状态、越界、非 READY、后端端口不符、Collector 端口不符均须拒绝。合法 Owned 无共享文件时须到达制品校验。再用 `run-jiuwen-java-carrier-bank.ps1 -Only balance-agent -Scenario balance -CredentialMode Owned -OwnedRunRoot <私有根> -ObservabilityStatePath <本轮READY> -BackendPort <端口> -CollectorPort <端口>` 配合专用制品和独立业务端口，验证余额、SENT、PROCESSED、TURN_COMPLETED、授权回读。记录模型模式，不记录凭据。仅通过启动检查不能签收 E08。
- **E08 FAST**　按[适配器说明](../../../demo/mobile-bank-jiuwen-java/adapter/fast-intent/README.md)准备独立制品，用 FAST 启动器分别验证普通请求和 SSE。非空回答正常结束只产生一条完成事件。空回答、中断、取消、异常不得产生成功事实。分别保存会话和事件 ID。只有 Bank 成功或仅验证注入代码时，不能签收 FAST。
- **E07、E09、E14**　分别使用指定 Workflow Bank 手工入口和 Spring 标准入口。E14 顺序为标准启动、标准重启、Java 手工启动、Java 手工重启、切回标准。标准每窗验证 Spring，手工每窗验证双栈。每个窗口核新进程、凭据守恒、正负认证、实际查询源和新指标、Trace、日志、余额与会话事实。用 `python -B test/observability/spl_e14_receipts.py <证据目录>` 只读复核五窗七条事件。该脚本不执行切换，也不替代进程、共享文件和查询源核对。

[2026-12-21 实测](SPL-20261217-WP9阶段1遗留收口-1221.md)覆盖 Bank Owned、私有探针和历史 E14 回执复核。FAST SSE 实发、E07 指定入口和新 E14 切换在该轮为 NOT_RUN。

### 7.2 E10 入口范围

E10 路径集来自现行 IngestTokenFilter，施工时对照源码再次核验：

```text
POST /v1/metrics
POST /v1/traces
POST /v1/logs
POST /api/v1/metrics
POST /api/v1/traces
POST /api/v1/logs
POST /api/v1/sessions/events
POST /api/v1/sessions/events/batch
POST /api/v1/business-events
POST /api/v1/graph-topologies
POST /api/v1/graph-runs
```

鉴权反例在自有库执行。每条路径使用适配该入口的 payload；不为消除 401 放开任何权限。空 metrics 探针另核 ApiResponse.code/parsed/quarantined，不算 E01 的真实点。

## 8. D 组：交付、保密和报告

| ID | 准备与步骤 | 必须断言 |
|---|---|---|
| TOK-D01 | 检查拟提交集合；用独立临时 Git 索引从 HEAD 加入精确本包文件，生成拟交付 tree 并导出自有目录；已有提交则对实际 tree 重验 | helper、preflight、initializer、测试入口存在且可解析/导入；真实凭据/tmp/data 仍忽略；不改用户真实索引。拟交付 tree 不冒充已提交，实际交付时核同一集合 |
| TOK-D02 | 审计计划/81/测试/索引/报告交叉引用、用例 ID 与表格 | 63 唯一用例，数量与分组一致；链接有效；表格真缺陷 0；旧说法有失效说明；不把本次文档通过记代码验收 |
| TOK-D03 | 用每轮新 canary 运行正常/异常/初始化/竞争/子进程路径，捕获全部输出和 argv，再扫精确交付文件 | canary 正文不出现于 stdout/stderr/日志/argv/URL/状态/报告；环境仅在必要子进程中存在；底层异常不回显 header。秘密扫描规则不放宽 |
| TOK-D04 | 故意使一个断言失败、一个依赖阻塞，再恢复正常；检查结果文件及外层入口 | 分别 exit 1、exit 2；全请求用例 PASS 才 exit 0；失败详情不含秘密；空输出/旧 JSON/只有进程退出不算通过 |

## 9. P 组：P1-A 独立复验

| ID | 准备与步骤 | 必须断言 |
|---|---|---|
| TOK-P01 | 自有后端 bootstrap 用户的 mustChangePassword 为 true；请求 /auth/me 和一个已具权限业务接口 | /me 可达，业务被改密门拒绝；核实际制品含 filter，不能据此判 principal 为空 |
| TOK-P02 | 自有账号正常改密后重新登录，确认 false；配置现行 API 权限/有限系统授权，请求有数据和无数据窗口 | 授权有数据可见、无数据成功为空；多系统视图须原身份迁移门就绪，不能绕 gate；仍 403 按实际拒绝层取证 |
| TOK-P03 | 有限授权账号请求越权系统、不存在系统、不传 key 的授权集合 | 前两者按现行 scope 合同拒绝；不传 key 只含授权范围；不得借修 token 扩大查询权限 |

## 10. 实施后执行命令与预期

以下从仓库根执行。Owned 的制品用例通过 `-BackendJar` 绑定本次候选。附上两个 Collector 配置并使用本地 Collector 可执行文件，才能执行 E01～E06。

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-contracts.ps1 -Suite all -OutputRoot tmp/test/ingest-token/contracts-1022
python -m unittest discover -s test/observability -p test_ingest_token_support.py -v
pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Preflight -OutputRoot tmp/test/ingest-token/owned-1022
pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Owned -BackendJar <候选FatJAR> -OutputRoot tmp/test/ingest-token/owned-1022
```

合同 all 请求 U/S/M/D 共 46 个编号，全部通过才 exit 0；Python 子断言归入对应 U/M 编号，不重复累加编号。Owned 请求 E01～E13 和 P01～P03 共 16 个编号，含 E08-fast/bank 子场景。可用 `-CollectorExe` 指定 Collector，也可使用默认的 `observability/otelcol-contrib.exe`。已接入的 12 个用例在同一输出目录保存制品哈希、授权查询与事实复核、用例结果和共享文件守恒。E07～E09、E13 的剩余阻塞分别落在对应编号。D01 与 D03 同批纳入 Python 制品验收入口，并对运行时生成的临时凭据表达式登记计数和组指纹。

Shared 命令只在实际窗口允许后执行，不能从上述命令自动串联：

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Shared -SharedWindowManifest tmp/test/ingest-token/shared-window-1022.json -OutputRoot tmp/test/ingest-token/shared-1022
```

Shared 请求 E14 一个编号；其切换及每个通道子检查全部符合才 PASS。窗口清单必须列出旧/新实际实例、精确进程身份、全部活跃发送端、原查询源/库、预期目标和保留原值的恢复步骤，并引用 AI洞察遗留整改计划 §9 的初始化保护/已有系统与 producer 守恒检查。缺信息、保护未完成或未获窗口许可即 BLOCKED，不能用旧 PID 或旧端口快照执行。

本次脚本整改以 PS/Python 合同和真实协议验收为主。若实施意外涉及 Java 源码，必须先回写设计/用例并按现行 AGENTS 的构建输出与运行态隔离规则验证；不能顺手改业务逻辑来消除测试失败。

## 10.1 执行口径补充（1023，**不新增用例、不改 63 例分母**）

以下四条是把已有判据落成可断言口径，不改变任何用例的通过条件，也不改变 U20/S16/M6/E14/D4/P3 = 63 的分组：

| 用例 | 判据原文 | 1023 落地口径 |
|---|---|---|
| TOK-D03 | 「再扫**精确交付文件**」 | 扫描面 = 13 个交付文件 + `test/observability/fixtures/ingest-token`（19 个文件）。宽正则对代码形态（赋值右侧为函数返回值/变量、正则串、测试假值）必然命中，逐条登记进带**预期命中数**的台账 `test/observability/ingest-token-waivers.tsv`（16 行 / 43 处），数量不符即阻断；台账自身不入扫描面（理由列含样例地址，扫自己构成自指）。**不用仓库根通扫**：扫描器是 rglob，会走进 `tmp/` 与 `.git`，单例实测 >17 分钟且随产物增长；全仓卫生门仍由既有 `snapshot-jiuwen-java-carrier.ps1` 的 `secret_scan` 步骤承担 |
| TOK-S12 | 「父环境退出后**精确恢复**」 | 「精确」= 三态判定 `<absent>` / `<empty>` / `sha256:前12位`。**必须区分「不存在」与「存在但为空」**：`Assert-Equal` 走 `"$Expected" -ne "$Actual"`，`$null` 与 `''` 都被串成 `''`，会让「还原成空串」假通过（TOK-F11 正是这样漏过去的） |
| TOK-M05 | 「共享 hash/mtime 与**父环境不变**」 | 「不变」= 用例内前后恒等（不是「必须为空」，否则结果依赖用例执行顺序）。同时**真跑一次 Owned 临时凭据分发合同**（fixture 仓库内 `initialize-ingest-token.ps1 -CredentialMode Owned`），验证自有凭据落在 `tmp/test/<run>/credentials/`、共享目录零写入 |
| TOK-U20 | 「PS/Python 遍历**同一** value-vectors」 | 同源载体 = `test/observability/fixtures/ingest-token/value-vectors.json`（20 条：v01–v20），PS 侧与 Python 侧读同一文件比同一期望，任一侧单独改期望即失败 |

## 11. 证据与收口

每轮必须有：`manifest.json`、`case-results.json`、安全版 `requests.jsonl`、`identities.json`、`reconciliation.json`、`processes-before-after.json`、`shared-file-baseline.json`、各工具 exit code。仅保存必要身份、计数、状态及源码/配置 hash；账号 cookie、秘密和业务原文不进入报告。

case-results 至少记录 caseId、subcase、phase、status、expected、actual、evidencePaths、exitCode、blocker。子场景任一个未执行，父用例不得 PASS。记录真实制品来源，不能用最新 checkout SHA 给旧运行包贴标签。

报告按 [验收报告模板](obs-ingest-token统一-验收报告模板-1022.md)填写。U/S/M/D、Owned、Shared、P1-A 分账；旧函数 6/6、旧 metrics 三请求、旧 Spring delivered 摘录只保历史。全部适用测试和旧文件退役门通过后，才可称“token 统一收口”；业务模型效果、原 Jiuwen 正式案、洞察性能仍按各自专项判定。
