# Agent Insight 采集组件复用评估

评估日期 2026-12-22。记录源码审查和离线组件证据，供独立采集 PoC 复用。

**建议优先提取 Codex 和 WorkBuddy 的采集与解析组件，在隔离环境验证。** 本平台继续负责指标目录、语义映射、准入、持久化和查询。实验出口可作为协议和故障对照。改动量、调试用时、版本升级及故障恢复成本留待 PoC 实测。[PoC 验证方案](../../tests/observability/agent-insight-poc-1222/README.md)

## 核验版本

| 对象 | 固定提交 | 核验内容 |
|---|---|---|
| [openJiuwen/agent-insight 上游](https://gitcode.com/openJiuwen/agent-insight) | `6a117da36c589f538cd231f13b5bf735d5ca681f` | Codex 采集核心与共享传输 |
| [Agent Insight 实验任务](https://gitcode.com/sunlc/agent-insight/tree/main/.trellis/tasks/12-17-obs-outbound-export) | `9163aa6488d6fe252612e2c52faab0def63ec24f` | 任务设计、接收合同研究、出站实现和测试 |
| ai-observability | `6313a122f6747d4de17a495bc2551160b6f125cb` | Collector、后端接收和查询、指标与 Python 适配 |
| service-app-demo | `51dcf1d54fd337dad2f6dbb5aecacca54abb13c6` | Dify CE 1.17.1 DSL、LangChain 参照载体 |

版本经 Git 对照。实验仓的 `.trellis/tasks/12-17-obs-outbound-export/design.md` §14 记录了此前联调，执行清单与代码进度存在差异，实际接线以固定提交为准。历史联调和本次离线证据分别记账。

## 复用和补采边界

| 来源 | 可提取或保留 | 补采与约束 |
|---|---|---|
| Codex | `scripts/agent-trace-collectors/codex/codex-trace-core.cjs`、共享传输，以及 `src/lib/ingest/otel/adapters/codex.ts` 中经过验证的来源关联规则 | 对齐会话、轮次与执行，合并根 Span 快照，覆盖子任务、重复工具、迟到结果和退出刷新。分别核验 CLI 与 IDE |
| WorkBuddy | `scripts/workbuddy-collector/` 的文件解析，实验版 `poll-collector.mjs` 的 `buildRecordFromTranscript` | 轮询器发送到 Insight 私有 `/api/ingest/upload`，需替换发送器。补持久游标、文件轮转及快照去重。工具缺结果保留未知，单时点保留时间戳 |
| LangChain、LangGraph | 保留自有回调和会话适配，按实际报文对照通用 OTLP 与 `langfuse-langgraph.ts` | 独立记录模型首块与首个可见答案。编排图从真实定义和执行明细获取 |
| Dify | 保留原生 OTLP、`dify-v1` 和只读数据库投影，按需借用 `dify.ts` 识别规则 | 保留独立的已发布定义、运行记录和会话映射。采样 Trace 只覆盖保留的请求，总量按权威来源核对 |
| openJiuwen-JAVA、Spring AI | 保留已有原生通道与获准计量点 | Java 原版和 Workflow Bank 分开比对。Insight 的 JiuwenSwarm 分流需针对真实 Java 报文验证。银行回执、层级和工具终态沿用原有合同 |

实验出口从 Insight 执行记录和结构化投影重组报文，由 Prisma 队列发送。复用这一条整链路会引入额外持久化和指标映射。独立探针应按文件锁定上游提交、补丁、运行依赖和许可，采集、解析与发送可分别验证。根许可、历史 MIT 声明及目录例外应随提取检查。[实验仓许可](https://gitcode.com/sunlc/agent-insight/blob/9163aa6488d6fe252612e2c52faab0def63ec24f/LICENSE)

实验版有 10 项显式指标映射，五对象核查依据是平台 99 项指标目录。是否可计入正式指标，逐项核查原件、时点、分母、采样、单位和唯一写入来源。比如 RUN-003 需要首个可见输出，AGT-001 取实际执行开始，REL-016 取服务接收的请求，QLT-021 取回答的最终有效反馈。合成页面访问和按轮次推算的请求量仅可用于隔离验证。日志需核独立日志通道，实验 OTLP 出站发送器仅实现 Trace 与 Metrics。[指标核对清单](../../tests/observability/agent-insight-poc-1222/指标核对清单.md)

## 复现证据

| 检查项 | 离线观察 | 后续判据 |
|---|---|---|
| Codex 多轮与快照 | 同一会话两轮，每轮一次工具和一次 Stop。上游与实验版均产出 6 条记录、4 个不同 Span ID。两轮 `session.id` 分别为 `same-conv:turn:t1` 和 `same-conv:turn:t2`，`codex.conversation.id` 均为 `same-conv`。每轮根的开始、结束共用 Span ID | 以来源作用域和 conversation ID 归并会话，保留轮次和执行身份。验证根终态合并以及在平台首次成功写入规则下的实际结果 |
| OTLP 直方图 | 实验 `mapLlmCallMetrics` 输入一条 1,250 ms 成功调用。RUN-005 点 `count=1`，16 桶有 5 桶为 1，`bucketCounts` 合计 5 | OTLP 的互斥桶之和等于 count。时间累计、重启、心跳和查询窗口另核 |
| OTLP 投递语义 | 对实验 `sendOtlpTraces` 注入 HTTP 200 且拒收 1 个 Span，得到 `ok=true`。注入 HTTP 429，得到 `permanent=true` | 记录部分拒收，按规范处理重试及 Retry-After。此结果限实验出口的传输实现 |
| 工作流接线 | 固定实验提交中 `enqueueGraphSnapshot` 仅有生产定义与测试调用。自有 `adapters/dify-db-exporter/dify_obs_exporter/topology.py` 转换配套仓 `demo/credit-mall-dify/chatflow.yml`，6 节点、6 条源边得到 4 条普通边和 1 组含两个分支的条件边 | 获取真实发布版本，发布拓扑并确认 `contentHash` 后提交运行。用实际节点和前驱对齐路径。拓扑骨架覆盖范围不含原画布配置和嵌套循环体 |
| 入队缺口 | 实验 `src/lib/storage/structured-records/store.ts` 先落结构化投影，后尝试出站入队，入队异常被捕获 | 验证投影完成至入队失败之间的对账和重放。源码观察未模拟真实库故障 |

Codex 的平台侧风险来自 [OtlpParserService.java](../../../observability/backend/src/main/java/com/observability/service/OtlpParserService.java#L843) 的首次成功写入策略，当前证据止于导出结果与接收代码。直方图和投递判据见 [OTLP 指标定义](https://github.com/open-telemetry/opentelemetry-proto/blob/main/opentelemetry/proto/metrics/v1/metrics.proto#L428-L450) 和 [OTLP 响应规范](https://opentelemetry.io/docs/specs/otlp/)。

### 最小复现

在固定实验提交的检出目录中，用 PowerShell 7 和 Node 24.16.0 运行下段。输入为合成 Hook 和模拟 HTTP 响应，全部在进程内执行。断言用于复现现状，命中反例时退出 0。仅复现上游 Codex 时，在上游固定提交中运行到 `console.log('Codex:', …)` 为止。

```powershell
@'
import assert from 'node:assert/strict';
import { createRequire, registerHooks } from 'node:module';
registerHooks({
  resolve(specifier, context, nextResolve) {
    return nextResolve(/^\.{1,2}\//.test(specifier) && !/\.[a-z]+$/i.test(specifier)
      ? specifier + '.ts' : specifier, context);
  },
});

const require = createRequire(import.meta.url);
const { CodexTraceCore } = require('./scripts/agent-trace-collectors/codex/codex-trace-core.cjs');
const { canonicalEventsToOtlp } = require('./scripts/agent-trace-collectors/shared/trace-transport.cjs');
const events = [];
let time = 1700000000000;
const core = new CodexTraceCore({
  writer: { async append(event) { events.push(event); return event; } },
  now: () => time += 10,
});

for (const turn of ['t1', 't2']) {
  const send = (hook_event_name, extra) => core.processHook({
    hook_event_name, session_id: 'same-conv', turn_id: turn, ...extra,
  });
  const tool = { tool_name: 'DemoTool', tool_use_id: 'call-' + turn, tool_input: { param: 'demo' } };
  if (turn === 't1') await send('SessionStart', {});
  await send('UserPromptSubmit', { prompt: 'p' + turn });
  await send('PreToolUse', tool);
  await send('PostToolUse', { ...tool, tool_response: { output: 'demo' } });
  await send('Stop', { last_assistant_message: 'a' + turn });
}

const body = canonicalEventsToOtlp(events, { framework: 'codex' });
const spans = body.resourceSpans.flatMap(resource => resource.scopeSpans.flatMap(scope => scope.spans));
const attr = (item, key) => item.attributes.find(a => a.key === key)?.value.stringValue;
const sessions = body.resourceSpans.map(resource => attr(resource.resource, 'session.id'));
assert.equal(events.length, 6);
assert.equal(spans.length, 6);
assert.equal(new Set(spans.map(span => span.spanId)).size, 4);
assert.deepEqual(sessions, ['same-conv:turn:t1', 'same-conv:turn:t2']);
assert(spans.every(span => attr(span, 'codex.conversation.id') === 'same-conv'));
for (const resource of body.resourceSpans) {
  const [start, tool, stop] = resource.scopeSpans[0].spans;
  assert.equal(start.spanId, stop.spanId);
  assert.equal(tool.parentSpanId, stop.spanId);
}
console.log('Codex:', events.length, 'events, 4 span IDs', sessions);

const { resolveObservabilityIdentity } = await import('./src/lib/outbound/observability/identity.ts');
const { mapLlmCallMetrics } = await import('./src/lib/outbound/observability/mapper/metrics.ts');
const { payload } = mapLlmCallMetrics({
  identity: resolveObservabilityIdentity('demo'),
  llmCalls: [{
    id: 'x', status: 'success', model: 'demo', provider: 'stub',
    durationMs: 1250, endedAt: 1700000000000, inputTokens: 20, outputTokens: 10,
  }],
});
const point = payload.resourceMetrics[0].scopeMetrics[0].metrics
  .find(metric => metric.histogram).histogram.dataPoints[0];
const bucketSum = point.bucketCounts.reduce((sum, count) => sum + count, 0);
assert.equal(Number(point.count), 1);
assert.equal(bucketSum, 5);
console.log('Histogram:', point.count, 'count,', bucketSum, 'bucket sum');

const { sendOtlpTraces } = await import('./src/lib/outbound/observability/transport/otlp.ts');
const send = (status, json) => sendOtlpTraces({
  baseUrl: 'http://collector.test', timeoutMs: 500,
  fetchImpl: async () => new Response(JSON.stringify(json), { status }),
}, JSON.stringify(body));
const partial = await send(200, { partialSuccess: { rejectedSpans: '1', errorMessage: 'one dropped' } });
const limited = await send(429, {});
assert.equal(partial.ok, true);
assert.equal(limited.permanent, true);
console.log('Transport:', JSON.stringify({ partial, limited }));
'@ | node --permission --allow-fs-read=. --disable-warning=MODULE_TYPELESS_PACKAGE_JSON --input-type=module -
```

工作流调用点检查也从实验仓执行。预期匹配 `enqueue.ts:1985` 的定义和 `observability-outbound-worker.test.ts` 中的导入及调用。

```powershell
git grep -n enqueueGraphSnapshot 9163aa6488d6fe252612e2c52faab0def63ec24f -- src scripts test
```

## 验证记录与未验证范围

| 范围 | 结果与证据 |
|---|---|
| 实验出口离线测试 | 历史 117 PASS。Node 24.16.0 以 `--input-type=module -` 加载 `test/` 中对应 `observability-outbound-` 前缀的 identity、五份 mapper fixture 和 transport 测试，使用内存解析补齐扩展名，退出 0 |
| WorkBuddy 离线测试 | 历史 5 PASS。同一 Node 入口加载 `test/workbuddy-poll-collector.test.ts`，另解析测试内的源码路径别名。首次加载器误补扩展名退出 1，修正后退出 0。覆盖转录解析，实际文件轮询和上传另测 |
| 原版与实验版 Codex 核心、协议反例 | 历史双版本以合成 Hook 加载通过。归档时复跑固定实验版的上述脚本，退出 0，重复观察到会话键、重复根 Span、畸形直方图和投递分类问题 |
| 自有 LangChain 回调及 Dify 拓扑 | 历史 `python -B -` 直接加载 `BankCallbackHandler` 和 `topology.py`，退出 0。两种 Token 字段各识别为输入 10、输出 3，缺用量记录 `usage_missing`。Dify 仅转换样例 DSL |
| 原生与联合运行 | NOT_RUN。真实 Codex 或 WorkBuddy 安装与采集、真实模型数值、LangChain SDK 完整链、Dify 服务和实际节点运行、Java 原版和 Workflow Bank、Prisma worker 真库均待核 |
| 平台与成本 | NOT_RUN。实际 Collector 转发、持久化、冷读、API 与页面联查、跨仓联合检查、吞吐与恢复、实际接入工时和正式验收均待核 |

PoC 执行时分别记录原生基线、原样提取和补充后结果。源端完整性、解析保留率和入库后完整性各用自己的分母。[逐条测试用例](../../tests/observability/agent-insight-poc-1222/测试用例.md)
