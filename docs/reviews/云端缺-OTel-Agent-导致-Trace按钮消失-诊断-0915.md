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

## 2. 佐证：云端 trace 只在 09-14 存在过 20 分钟

`GET /api/v1/traces` → `totalElements = 5`，全部落在 **2026-09-14 07:33–07:52**，**09-15 零条**。

⇒ 09-14 装 otel-stack 时有过一次带 agent 的启动（手动/临时），此后 `redeploy.sh` 走 systemd 的
`bank-app.service`（ExecStart 无 agent），trace 就再没产生过。**与「云端一个 trace 都没有、按钮一直不出现」完全吻合。**

## 3. ★ 与本仓一条已知遗留同源

MEMORY「待办/待裁决 #1：**JVM 双源冲突（本机 ≈39 条/分，云端 0）**：`jvm.memory.used`/`committed`
被 Java Agent 与应用 Micrometer 同时上报」——**同一个根因**：本机有 agent（故双源撞车），云端无 agent（故 0 冲突）。

⇒ **两条看似无关的现象是同一件事的两面**。修其中一条会同时影响另一条。

## 4. 修复岔路（未动手，待主人裁决）

| # | 方案 | 代价 / 副作用 |
|---|---|---|
| 1 | **云端也挂 Java Agent** | 功能对齐；但**会把那个未裁决的 JVM 双源冲突一并搬到云端**；且机器上没有 agent jar，需新增下载/分发步骤（~20MB） |
| 2 | **让 app 自行注册 SDK**（`GlobalOpenTelemetry.set(...)`，或引入 otel-spring-boot-starter + `otel.*` 配置） | 不依赖 agent、可控；但要改生产代码，且需先定清与 Micrometer 的分工（正好一并解掉双源冲突） |
| 3 | 前端兜底：traceId 为空时显示「无 Trace」而非静默消失 | 只把「静默」变「显式」，**不解决数据缺失**；可作为方案 1/2 的补充 |

**倾向**：方案 2 根治且顺手解掉双源冲突，但属方案选型 ⇒ 等主人定。

## 5. 取证脚本

- `tmp/debug/diag-trace-link-0915.py` — 云端 chunk 文案 + `turns[].traceId` 实测
- `tmp/debug/diag-javaagent-0915.py` — 云端进程 cmdline / OTEL 环境变量 / agent jar 存在性
- `tmp/debug/diag-cloud-otel-0915.py` — otelcol 管道 + 端口 + trace 表抽样
- `tmp/debug/diag-cloud-trace-days-0915.py` — trace 按天分布
