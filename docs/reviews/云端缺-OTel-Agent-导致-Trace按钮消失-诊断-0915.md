# 云端会话详情缺「查看本轮 Trace」按钮 — 诊断（0915）

> 现象：本机会话详情每轮的 TraceID 行右上角有 **「查看本轮 Trace →」**，云端没有。
> 结论：**不是前端产物问题，是云端 app 没挂 OTel Java Agent ⇒ traceId 判定为空串。**

## 1. 因果链（逐环节都有证据）

```
云端 bank-app 启动无 -javaagent
   └─ GlobalOpenTelemetry.get() 返回 noop（app 自身从不注册真实 SDK）
        └─ Span.current().isValid() == false
             └─ BankController.getCurrentTraceId() 返回 ""
                  └─ SessionBridge.reportSession(traceId="")
                       └─ 观测后端 SessionMaterializer 落 turn.setTraceId("")
                            └─ 前端 {turn.traceId && onTraceClick && …} falsy
                                 └─ 按钮不渲染
```

### 环节 A · 前端条件（排除产物差异）

`components/SessionDetailModal.jsx:278`
```jsx
{turn.traceId && onTraceClick && ( <button>查看本轮 Trace →</button> )}
```
`onTraceClick` 由 `SessionViewerPage:202` **无条件传入** ⇒ 唯一闸门是 `turn.traceId`。

**前端产物一致，可排除**：云端 `/obs/assets/SessionViewerPage-Cg0hstYS.js` → HTTP 200、**21180 字节**（与本地同哈希同大小），且内容**含「查看本轮」**。

### 环节 B · 云端确实给了空串

`GET /api/v1/sessions/{sid}` → `turns` 3 条，**每一条 `traceId` 都是 `""`**（3/3 空）：

```
turn[0] status=completed  traceId=''  userMessage='查一下我的账户余额'
turn[1] status=waiting    traceId=''  userMessage='我的理财收益怎么样'
turn[2] status=completed  traceId=''  userMessage='汇添富'
```

### 环节 C · 空串的来源

`BankController.java:398-402`
```java
/** Get the current trace id without exposing prompt/response content. */
private String getCurrentTraceId() {
    Span span = Span.current();
    return span.getSpanContext().isValid() ? span.getSpanContext().getTraceId() : "";
}
```

### 环节 D · 为什么云端 `Span.current()` 无效

**app 自身从不注册真实 SDK** —— 三条同时成立：

| 检查 | 结果 |
|---|---|
| 全仓 `GlobalOpenTelemetry.set(...)` 调用点 | **无** |
| pom 是否有 otel 的 spring-boot-starter（会自动装配） | **无**（只有 `opentelemetry-api` / `opentelemetry-sdk`，是 logback appender 的传递依赖） |
| `application.yml` 里的 `otel.*` 配置 | **无** |

`ObservabilityConfiguration.java:14-18`
```java
@Bean
@ConditionalOnMissingBean(OpenTelemetry.class)
OpenTelemetry openTelemetry() {
    return GlobalOpenTelemetry.get();   // 没人 set 过 ⇒ noop
}
```

⇒ **真实 SDK 唯一来源 = Java Agent 的 premain**。有 agent 才有 span，无 agent 必然 `""`。

### 环节 E · 两环境启动参数对照

| | 启动命令 | 结论 |
|---|---|---|
| **本机** | `start-observability-stack.ps1:333-340`<br>`-javaagent:$otelAgent -Dotel.service.name=mobile-ai-bank-agent -Dotel.exporter.otlp.protocol=http/protobuf -Dotel.exporter.otlp.endpoint=http://127.0.0.1:4318 -Dotel.metrics.exporter=otlp -Dotel.logs.exporter=otlp …` | ✅ 有 agent ⇒ traceId 有值 |
| **云端** | `bank-app.service` ExecStart：<br>`/usr/bin/java -Xms256m -Xmx512m -Dfile.encoding=UTF-8 -jar /opt/bank/app/mobile-ai-demo.jar` | ❌ 无 `-javaagent`、无 `OTEL_*` 环境变量、**全盘 find 也无 agent jar** |

**通道侧是好的**（所以不是链路的错）：云端 otelcol `active`，`4317`/`4318` 在听，`config.yaml:115-118` 有 traces 管道
`receivers:[otlp] → exporters:[otlp_http/json_backend]`。**只缺发射端。**

## 2. 佐证：云端 trace 早已断流（0915 复核修正数值）

**★ 直接查 `/api/v1/traces` 会得到自相矛盾的数字，因为不同入参走不同默认时间窗**（0915 复核）：

| 查询 | `totalElements` | 说明 |
|---|---:|---|
| `/api/v1/traces`（无参） | **0** | 默认窗不含 09-14 |
| `/api/v1/traces?page=0&size=20` | **0**（15:00 时曾为 5） | 同上，随时间推移 09-14 滑出窗口 |
| `/api/v1/traces?…&from=2026-09-14T00:00:00Z&to=2026-09-15T23:59:59Z` | **63** | ← **真实归档量** |

⇒ **准确表述是「09-14 曾产生 63 条 trace，之后彻底断流」，不是「从来没有产生过」。**
（初稿写的 5、复审方写的 0，都是默认时间窗造成的假象 —— 这条已写入 §5 核验记录。）

时间分布：全部落在 **2026-09-14**，**09-15 零条**。
说明 09-14 装 otel-stack 时有过一次带 agent 的启动（手动/临时），此后 `redeploy.sh` 走 systemd 的
`bank-app.service`（ExecStart 无 agent），trace 就再没产生过。**与「按钮一直不出现」完全吻合。**

补充：`/api/v1/traces/health` = `{"status":"UP"}` ⇒ **通道（otelcol→backend）是健康的，只缺发射端。**

## 3. 与「JVM 双源冲突」的关系（★ 本节已于 0915 复审推翻初稿结论）

**初稿曾写「挂 agent 会把未裁决的 JVM 双源冲突一并搬到云端」——这是错的**，根因是我引用了 `MEMORY.md` 里一条**过时待办**。

**实际状态：该问题 09-14 已由设计 35 解决并验证。**

`docs/specs/observability/design/35-Instrument描述冲突治理-0914.md`（§6 问题处理记录）：
> JVM description conflict 约 40 条/分钟 → 确认是 Agent/Micrometer 双来源，**保留 Micrometer、关闭 Agent runtime telemetry**；
> 已重启 Agent/Collector，干净观察窗**冲突为 0** → **已实施并验证**

`docs/tests/observability/仪表物理描述冲突治理测试报告-20260914.md`：
> Collector 干净窗口 PID=14436，20:54:45 重启；`otel-collector.20260914-205445.err.log` **冲突行数 0**
> Prometheus scrape：**runtime telemetry scope=0**；Micrometer `jvm_memory_used_bytes`/`committed_bytes` 各 6 个当前序列

**手段正是 `-Dotel.instrumentation.runtime-telemetry.enabled=false`** —— 即本机启动参数里那一个开关。

⇒ **结论翻转**：把这套本地参数照搬到云端，**恰恰是**规避 JVM 双源的正确做法，**不会**引入冲突。
⇒ 两处旧信息需一并纠正：
1. `MEMORY.md` 待办「JVM 双源冲突…待裁决」是**已解决项**，已删除；
2. 该条曾引用「（设计 #37）」，但 **设计 37 是《指标目录全量工作簿与技术契约发布闸门》**，与 JVM 双源无关 —— 引用错误。

### 3.1 方案 1 的真实成本（与初稿不同）

不是「会引入双源冲突」，而是这两条：
- **机器上没有 agent jar**（全盘 `find` 为空）⇒ 需新增下载 + 分发步骤（约 20MB），且该分发包**不在仓库里**（与被 gitignore 的 `tmp/` 处境相同，见 §5 遗留 1）；
- 云端 `bank-app.service` 的 ExecStart 是裸 `java -jar` ⇒ 加参数要改 unit（**推荐**）或在 `EnvironmentFile=/opt/bank/app/.env` 里写 `JAVA_TOOL_OPTIONS`（**不推荐**：会波及其它 JVM 进程）。

## 4. 修复方案（0915 16:42 **已按方案 1 施工并验收通过**）

| # | 方案 | 代价 / 副作用 |
|---|---|---|
| **1（短期首选）** | **云端挂与本地一致的 OTel Java Agent** | 最快恢复 TraceID；**不会**引入 JVM 双源（设计 35 已验证该开关可规避）。真实成本：需新增 agent jar 下载/分发步骤；需改 `bank-app.service` 的 ExecStart |
| 2（长期） | 让 app 自行注册 SDK（`GlobalOpenTelemetry.set(...)` 或 otel-spring-boot-starter + `otel.*`） | 不依赖 agent、可控；但**工作量大得多**：SDK 初始化、OTLP Exporter、生命周期管理、HTTP/线程/Reactive 上下文传播、各类自动埋点都要自己补。**仅 `GlobalOpenTelemetry.set(...)` 并不能替代 agent 的 HTTP/JVM/JDBC 埋点** |
| 3（补充） | 前端 traceId 为空时显示「无 Trace」而非静默消失 | 只把「静默」变「显式」，**不解决数据缺失**；可作为 1/2 的增益项 |

**定稿倾向**：**短期走方案 1 恢复云端能力；长期若要彻底移除 Agent，再单独评审方案 2。**
（初稿倾向方案 2，已于 0915 复审推翻 —— 见 §3。）

### 4.1 方案 1 的启动参数（★ 必须与本地逐项对齐，勿凭记忆减项）

本地 `observability/scripts/start-observability-stack.ps1:340` 的原始参数集：

```
-javaagent:$otelAgent
-Dotel.service.name=mobile-ai-bank-agent
-Dotel.exporter.otlp.protocol=http/protobuf
-Dotel.exporter.otlp.endpoint=http://127.0.0.1:4318
-Dotel.metrics.exporter=otlp
-Dotel.logs.exporter=otlp
-Dotel.instrumentation.runtime-telemetry.enabled=false
```

**每一条都不能省，理由：**

| 参数 | 省了会怎样 |
|---|---|
| `-javaagent:…/opentelemetry-javaagent.jar` | 本故障本身 |
| `-Dotel.service.name=mobile-ai-bank-agent` | 退化成 `unknown_service:java` ⇒ `SpanEntity.service_name`（列长 64）与前端展示**与本地不一致** |
| `-Dotel.exporter.otlp.protocol=http/protobuf` | **agent 2.x 默认 http/protobuf(4318)**；写 4317 会把 HTTP 打到 gRPC 端口 ⇒ 日志报 `Failed to export`，而 collector `health`/端口监听**仍显示正常**（假健康） |
| `-Dotel.exporter.otlp.endpoint=http://127.0.0.1:4318` | 同上，且云端 4318 实测在听（`otelcol-contrib` PID 109523） |
| `-Dotel.metrics.exporter=otlp` | 与下一条**成对**语义；缺了则 agent 侧非 JVM 指标不上报 |
| `-Dotel.logs.exporter=otlp` | 日志页缺 agent 侧日志 |
| `-Dotel.instrumentation.runtime-telemetry.enabled=false` | **JVM 指标双源回归**（设计 35 就是靠它解决的） |

### 4.2 验收判据（在原 3 项上补第 4 项）

1. **新会话** `turns[].traceId` 非空；
2. `/api/v1/traces` 开始有数据 —— ★ **查询必须带显式时间窗**，默认窗会误判为 0（见 §5 核验记录 1）；
3. 会话详情显示「查看本轮 Trace」；
4. **★ 补：点击按钮后 Trace 详情页要有 span 树** —— `GET /api/v1/traces/{traceId}` 的 span 树非空。
   只验 traceId 非空不够：traceId 有值但 span 未落库时，按钮能点、点进去是空的，**等于没修好**。

**限制**：历史会话（09-14 及之前的轮次）traceId 永远为空，按钮不会补出来，**只对新会话生效**。

### 4.3 施工与验收实测（0915 16:37–16:44）

**施工内容**（主人 16:33 裁决「方案 1 / 开工 / 提升到 scripts」）：

| 步骤 | 动作 | 证据 |
|---|---|---|
| 1 | 上传 agent jar（与本地同源） | `/opt/bank/agent/opentelemetry-javaagent.jar`，24,211,062 B，`sha256=faa89bde…2589` **与本地一致** |
| 2 | 灌入 7 项参数的单元 | `systemctl show -p ExecStart` 生效 argv 含 `-javaagent:` ＋ **6 个 `-Dotel.*`**（合计 7 项）；`systemd-analyze verify` exit=0 |
| 3 | 重启并判就绪 | 11s 后 `active` ＋ `NRestarts` 不增 ＋ health `{"status":"UP"}`；日志出现 `opentelemetry-javaagent - version: 2.28.1` |

**验收 4 项（全部 PASS）**：

| # | 判据 | 实测 |
|---|---|---|
| 1 | 新会话 `turns[].traceId` 非空 | `accbffh85mum2` → `5650c34f6afbc53ecf4c18291bf2404a` ✅ |
| 2 | `/api/v1/traces` 有数据（**带显式时间窗**） | `totalElements=1`，且**本次 traceId 就在列表里** ✅ |
| 3 | 会话详情显示「查看本轮 Trace」 | **真浏览器** Playwright：文案命中 1 个元素，截图 `tmp/debug/cloud-verify-trace-button-0915.png` ✅ |
| 4 | Trace 详情页 span 树非空 | 递归 **9 个 span**、`waterfallSpans=7`、`rootServiceName=mobile-ai-bank-agent`；点击按钮确实跳到 `/obs/trace?traceId=…` 并渲染链路详情 ✅ |

span 树内容（证明不只是"非空"，而是完整可用）：

```
POST /api/bank/chat                      SERVER    3832ms
  ├─ L0-DomainRouter                     INTERNAL    42ms
  ├─ L1-ContextRouter                    INTERNAL     0ms
  ├─ L1-SubGraphRouter                   INTERNAL  3605ms
  │    └─ SubGraphRouter-LLM:qwen3-14b   INTERNAL  3589ms
  │         └─ POST                      CLIENT    3448ms
  └─ L2-BILL_ACCOUNT_QUERY               INTERNAL   153ms
       └─ agent.graph.run AccountBalanceGraph  INTERNAL  37ms
            └─ agent.graph.node executeBalanceQuery  INTERNAL  11ms
```

**★ 回归检查：JVM 指标双源没有回来**（这是「照搬本地 7 项参数」最需要证明的一条）：

| 检查 | 结果 |
|---|---|
| otelcol 自 16:40 起 conflict / type conflict 行 | **0 条**（与设计 35 测试报告的判据一致） |
| otelcol 自 16:40 起 error/warn 行 | 0 条 |
| bank-app 日志导出失败 | 0 条 |
| `workbuddy_jvm_memory_used_bytes` 的 `service_name` 分组 | **只有 `mobile-ai-demo` 一条**（app 侧 Micrometer）；**没有** `mobile-ai-bank-agent` 的对应序列 ⇒ agent 的 runtime-telemetry 确被 `=false` 挡住 |
| agent 侧（`mobile-ai-bank-agent`）贡献的指标 | 14 个名字 / 132 条序列，**全部是 HTTP client/server + exporter 自身**，与 app 侧**零重名** |

**顺带产物**（均已提升到 `scripts/deploy/`，见另一份文档 §5.1）：
`otel-agent.sh`（enable/disable/status 开关）、`bank-app.service.otel-on` / `.otel-off`（单元模板）、
云端 `/opt/bank/unit/` 存放两份模板 ⇒ **回滚一条命令**：`sudo bash /opt/bank/otel-agent.sh disable`。

**已知遗留**：历史会话（09-14 及之前）的 traceId 永远为空，按钮不会补出来，**只对新会话生效**。

## 5. 核验记录（0915 复审：外部分析回执）

外部复审给出的结论方向正确，逐条核验结果：

| 复审主张 | 核验 | 处置 |
|---|---|---|
| 云端 `sr0drefiirxau` 三个 turn traceId 全空 | ✅ 一致（实测 3/3 空串） | 采纳 |
| `/api/v1/traces` `totalElements=0` | ⚠️ **不准确** —— 0 是**默认时间窗**造成的；带显式 09-14~09-15 窗查得 **63** | 已修正为「63 条、09-14 后断流」，并写入 §2 |
| `/traces/health` UP ⇒ 通道正常、只是无 trace | ✅ 一致（`{"status":"UP"}`）。但「只是没有 Trace 产生」宜改为「曾经产生过 63 条、之后断流」 | 已在 §2 修正措辞 |
| 本地同类会话每 turn 都有真实 TraceID | ✅ 一致（本机有 agent） | 采纳 |
| 按钮条件 `turn.traceId && onTraceClick` | ✅ 一致（且 `onTraceClick` 由 `SessionViewerPage:202` 无条件传入） | 采纳 |
| **建议改推方案 1，并带上本地参数即可规避 JVM 双源** | ✅ **正确，且有设计 35 + 测试报告背书**（干净窗冲突 0、runtime telemetry scope=0） | **已改定稿倾向**；初稿的「会搬来双源冲突」系我引用过时记忆所致，见 §3 |
| 参数清单 4 项 | ⚠️ **少了 3 项**：`-Dotel.service.name`（影响 `service_name` 落库与前端展示）、`-Dotel.logs.exporter=otlp`（日志页）、`-Dotel.metrics.exporter=otlp`（与 runtime-telemetry 成对语义） | 已在 §4.1 补全为本地 7 项逐条说明 |
| 验收 3 项 | ⚠️ **缺第 4 项**：Trace 详情页 span 树非空。只验 traceId 非空会漏掉「按钮能点、点进去是空的」 | 已在 §4.2 补为 4 项 |
| 方案 2 不宜作首选（需自补 SDK/传播/埋点） | ✅ 判断正确，已写入 §4 理由栏 | 采纳 |
| 方案 3 只作补充 | ✅ 一致 | 采纳 |

**暴露出的两个自身问题**（已修）：
1. `MEMORY.md` 待办保留了一条**已于 09-14 解决**的条目，且**错误引用「设计 #37」**（37 实为发布闸门）⇒ 我据此把活问题写进诊断文档，**方案倾向被带偏**。已删除该待办。
2. 「默认时间窗会把统计数变成 0」这个坑，我在 `totalElements` 上踩了一次（读到 5），复审方踩了同一次（读到 0）。⇒ 结论：**凡涉及「表里有没有数据」的判断，必须显式给 `from`/`to`，禁止依赖默认窗。**

**施工回执（0915 16:44）**：复审给出的三项修正建议（① `totalElements` 真值 63；② 参数补全为本地 7 项；
③ 验收补「span 树非空」）**已被本轮施工全部采纳并验证** —— 其中 ③ 确实必要：
若只验「traceId 非空」就收工，就无法发现 span 是否真的落了库。

## 6. 取证脚本

- `tmp/debug/diag-trace-link-0915.py` — 云端 chunk 文案 + `turns[].traceId` 实测
- `tmp/debug/diag-javaagent-0915.py` — 云端进程 cmdline / OTEL 环境变量 / agent jar 存在性
- `tmp/debug/diag-cloud-otel-0915.py` — otelcol 管道 + 端口 + trace 表抽样
- `tmp/debug/diag-cloud-trace-days-0915.py` — trace 按天分布
