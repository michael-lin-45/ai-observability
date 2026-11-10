#!/usr/bin/env node
/**
 * P05 真实 SSE 窗口采集驱动（以 run3-driver.mjs 为底改写，纯采集不碰服务）。
 *
 * 只做四件事：
 *   1. 用独立 headful Chrome + CDP 在真实 UI 上逐场景发消息、截图；
 *   2. 读 UI 侧 __P05_UI_TIMELINE__ 与 DOM data-* 属性，并用 CDP Network 现场核对真实路由/SSE；
 *   3. 读 workflow-bank 落盘的 p05-evidence/ 与平台查询侧（两者都可选、可配），逐层报缺源；
 *   4. 只读摘录本次实际访问端口的 PID 归属，交给窗口脚本统一回收。
 *
 * 不启动、不停止任何业务服务。本驱动只占自己的 Chrome CDP 调试口（--debug-port，默认 9333）。
 *
 * 保护措施（与 run3 的差异）：
 *   - 每次执行一个独立 artifacts 子目录（<artifactsBase>/<executionId>），并用 wx 认领标记；
 *     顺序重跑不会覆盖前一次的原件；同 executionId 复用会被拒绝。
 *   - run 目录级 lock（wx=CreateNew 语义）只防并发；并发与防覆盖分别验证。
 *   - Chrome 归属先核（调试口占用者必须是本次 spawn 的进程或其子进程），不核不 close；
 *     超时/异常/中断都回收自有 Chrome 与临时 profile；业务服务一律不动。
 *   - 原始序号只按到达顺序保存，不排序、不先去重；排序视图单独命名。
 *
 * 逐层口径（本驱动只报状态，不给 PASS）：
 *   - 直接可取得：root_decision（服务端）、ui_arrival / ui_render（UI 侧）；
 *   - gateway_write：默认 gatewayMode=chain-excluded（UI 直连 18411）→ NOT_RUN/chain-excluded；
 *     仅当显式 gatewayMode=in-chain 且 attempts 无该字段时才记本地采集缺口；
 *   - model_stream_end / attempt_id：适配器无真实来源 → 外部/上游缺源；
 *   - 整体判定留给求值器，驱动输出 overall=UNDECIDED，不预许 PASS。
 *
 * 用法：
 *   node test/observability/p05-sse-window-driver.mjs --run <run-dir> [options]
 *   node test/observability/p05-sse-window-driver.mjs --run <run-dir> --dry-run
 *
 * 配置优先级：命令行 > 环境变量 > DEFAULTS。所有入口/路径/端口都不写死在流程里。
 */
import { execFileSync, spawn } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { DatabaseSync } from 'node:sqlite'

/** 真实窗口固定候选：只读场景；驱动不自动判定业务只读性，候选由本表冻结。 */
const FIXED_CANDIDATES = [
  { name: 'balance', text: '查一下余额', readOnly: true },
]

/** 全部默认值集中于此，便于窗口审批时逐项核对；均可被 env/命令行覆盖。 */
const DEFAULTS = {
  appUrl: 'http://127.0.0.1:18477',
  chatPath: '/api/jiuwen/workflow-bank/chat',
  platformUrl: 'http://127.0.0.1:19080',
  platformSessionPath: '/api/v1/sessions/{sessionId}',
  gatewayPort: 18410,
  gatewayMode: 'chain-excluded',
  javaPort: 18411,
  debugPort: 9333,
  chrome: 'C:\\Users\\Administrator\\AppData\\Local\\Google\\Chrome\\Application\\chrome.exe',
  renderTimeoutMs: 45000,
  appReadyTimeoutMs: 180000,
  evidenceWaitMs: 3000,
  platformTimeoutMs: 5000,
  cdpTimeoutMs: 30000,
  scenarios: FIXED_CANDIDATES.map((c) => `${c.name}=${c.text}`).join(';;'),
  stepWaitMs: 5000,
  hiddenText: FIXED_CANDIDATES[0].text,
  hiddenTextSupported: '',
  outboxDb: '',
  windowForeground: false,
  pwsh: 'pwsh.exe',
}

const ENV = {
  appUrl: 'P05_APP_URL',
  chatPath: 'P05_CHAT_PATH',
  platformUrl: 'P05_PLATFORM_URL',
  platformSessionPath: 'P05_PLATFORM_SESSION_PATH',
  platformAuthHeader: 'P05_PLATFORM_AUTH_HEADER',
  platformAuthValue: 'P05_PLATFORM_AUTH_VALUE',
  gatewayPort: 'P05_GATEWAY_PORT',
  gatewayMode: 'P05_GATEWAY_MODE',
  javaPort: 'P05_JAVA_PORT',
  debugPort: 'P05_DEBUG_PORT',
  chrome: 'P05_CHROME',
  renderTimeoutMs: 'P05_RENDER_TIMEOUT_MS',
  appReadyTimeoutMs: 'P05_APP_READY_TIMEOUT_MS',
  evidenceWaitMs: 'P05_EVIDENCE_WAIT_MS',
  platformTimeoutMs: 'P05_PLATFORM_TIMEOUT_MS',
  cdpTimeoutMs: 'P05_CDP_TIMEOUT_MS',
  evidenceDir: 'P05_EVIDENCE_DIR',
  artifactsDir: 'P05_ARTIFACTS_DIR',
  executionId: 'P05_EXECUTION_ID',
  servicePorts: 'P05_SERVICE_PORTS',
  scenarios: 'P05_SCENARIOS',
  stepWaitMs: 'P05_STEP_WAIT_MS',
  hiddenText: 'P05_HIDDEN_TEXT',
  hiddenTextSupported: 'P05_HIDDEN_TEXT_SUPPORTED',
  outboxDb: 'P05_OUTBOX_DB',
  windowForeground: 'P05_WINDOW_FOREGROUND',
  probeEvidence: 'P05_PROBE_EVIDENCE',
  pwsh: 'P05_PWSH',
}

const VALUE_ARGS = {
  '--run': 'run',
  '--app-url': 'appUrl',
  '--chat-path': 'chatPath',
  '--evidence-dir': 'evidenceDir',
  '--artifacts-dir': 'artifactsDir',
  '--execution-id': 'executionId',
  '--platform-url': 'platformUrl',
  '--platform-session-path': 'platformSessionPath',
  '--platform-auth-header': 'platformAuthHeader',
  '--platform-auth-value': 'platformAuthValue',
  '--gateway-port': 'gatewayPort',
  '--gateway-mode': 'gatewayMode',
  '--java-port': 'javaPort',
  '--debug-port': 'debugPort',
  '--chrome': 'chrome',
  '--render-timeout-ms': 'renderTimeoutMs',
  '--app-ready-timeout-ms': 'appReadyTimeoutMs',
  '--evidence-wait-ms': 'evidenceWaitMs',
  '--platform-timeout-ms': 'platformTimeoutMs',
  '--cdp-timeout-ms': 'cdpTimeoutMs',
  '--service-ports': 'servicePorts',
  '--hidden-text': 'hiddenText',
  '--hidden-text-supported': 'hiddenTextSupported',
  '--outbox-db': 'outboxDb',
  '--metrics-url': 'metricsUrl',
  '--probe-evidence': 'probeEvidence',
  '--pwsh': 'pwsh',
  '--scenario': 'scenario',
  '--steps': 'steps',
  '--step-wait-ms': 'stepWaitMs',
}

const BOOL_ARGS = new Set(['--dry-run'])

function parseArgs(argv) {
  const out = { positional: [], scenario: [], steps: [] }
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i]
    if (token === '--foreground-window') {
      out.foregroundWindow = true
      continue
    }
    if (BOOL_ARGS.has(token)) {
      out.dryRun = true
      continue
    }
    const eq = token.indexOf('=')
    const key = eq >= 0 ? token.slice(0, eq) : token
    const inline = eq >= 0 ? token.slice(eq + 1) : null
    const name = VALUE_ARGS[key]
    if (!name) {
      if (token.startsWith('--')) throw new Error(`未知参数：${token}`)
      out.positional.push(token)
      continue
    }
    const value = inline != null ? inline : argv[(i += 1)]
    if (value == null) throw new Error(`参数 ${key} 缺少取值`)
    if (name === 'scenario') out.scenario.push(value)
    else if (name === 'steps') out.steps.push(value)
    else out[name] = value
  }
  return out
}

const args = parseArgs(process.argv.slice(2))
const RUN = path.resolve(args.run || args.positional[0] || '')
if (!args.run && !args.positional[0]) {
  throw new Error('用法：node p05-sse-window-driver.mjs --run <run-dir> [--dry-run]')
}

const pick = (key, fallback) => {
  if (args[key] !== undefined) return args[key]
  const env = ENV[key] ? process.env[ENV[key]] : undefined
  return env !== undefined && env !== '' ? env : fallback
}
const pickInt = (key, fallback) => {
  const raw = pick(key, fallback)
  const value = Number(raw)
  if (!Number.isInteger(value) || value < 1 || value > 65535) throw new Error(`${key} 不是合法端口/毫秒：${raw}`)
  return value
}

/** 场景表：`--scenario name=text` 可重复；env/默认用 `;;` 分隔多条。 */
function parseScenario(raw) {
  const idx = raw.indexOf('=')
  if (idx < 0) throw new Error(`场景格式应为 name=text：${raw}`)
  const name = raw.slice(0, idx).trim()
  const text = raw.slice(idx + 1)
  if (!name || !text) throw new Error(`场景名与文本都不可为空：${raw}`)
  if (!/^[A-Za-z0-9._-]+$/.test(name)) throw new Error(`场景名只允许字母数字._-：${name}`)
  return { name, text }
}
function parseScenarios(raw) {
  const parts = String(raw).split(';;').map((s) => s.trim()).filter(Boolean)
  if (!parts.length) throw new Error(`场景表为空：${raw}`)
  return parts.map(parseScenario)
}

/**
 * 步骤链：`--steps name=<json>` 可重复；json 是步骤数组，元素形如 {"click":"买入"}。
 * 可选能力，默认不传时 CONFIG.stepChains 为空，runScenario 的既有路径逐行不变。
 */
function parseStepChain(raw) {
  const idx = raw.indexOf('=')
  if (idx < 0) throw new Error(`步骤链格式应为 name=<json>：${raw}`)
  const name = raw.slice(0, idx).trim()
  const json = raw.slice(idx + 1).trim()
  if (!name) throw new Error(`步骤链场景名不可为空：${raw}`)
  if (!/^[A-Za-z0-9._-]+$/.test(name)) throw new Error(`步骤链场景名只允许字母数字._-：${name}`)
  let rawSteps
  try { rawSteps = JSON.parse(json) } catch (error) { throw new Error(`步骤链不是合法 JSON（${name}）：${error.message}`) }
  if (!Array.isArray(rawSteps) || !rawSteps.length) throw new Error(`步骤链必须是非空数组（${name}）：${json}`)
  const steps = rawSteps.map((step, i) => {
    if (!step || typeof step !== 'object' || Array.isArray(step)) {
      throw new Error(`第 ${i + 1} 步必须是对象（${name}）：${JSON.stringify(step)}`)
    }
    const click = typeof step.click === 'string' ? step.click.trim() : ''
    if (!click) throw new Error(`第 ${i + 1} 步缺少非空 "click" 文本（${name}）：${JSON.stringify(step)}`)
    return { index: i + 1, click }
  })
  return { name, steps }
}

function parseStepChains(rawList) {
  const chains = new Map()
  for (const raw of rawList) {
    const { name, steps } = parseStepChain(raw)
    if (chains.has(name)) throw new Error(`步骤链重复定义场景：${name}`)
    chains.set(name, steps)
  }
  return chains
}

const executionId = String(pick('executionId', '') ||
  `exec-${new Date().toISOString().replace(/[-:.TZ]/g, '').slice(0, 14)}-${process.pid}`)
if (!/^[A-Za-z0-9._-]+$/.test(executionId)) throw new Error(`executionId 只允许字母数字._-：${executionId}`)

const CONFIG = {
  run: RUN,
  dryRun: Boolean(args.dryRun),
  executionId,
  appUrl: pick('appUrl', DEFAULTS.appUrl).replace(/\/+$/, ''),
  chatPath: pick('chatPath', DEFAULTS.chatPath),
  evidenceDir: path.resolve(pick('evidenceDir', path.join(RUN, 'p05-evidence'))),
  artifactsBaseDir: path.resolve(pick('artifactsDir', path.join(RUN, 'artifacts'))),
  artifactsDir: path.resolve(pick('artifactsDir', path.join(RUN, 'artifacts')), executionId),
  platformUrl: pick('platformUrl', DEFAULTS.platformUrl).replace(/\/+$/, ''),
  platformSessionPath: pick('platformSessionPath', DEFAULTS.platformSessionPath),
  platformAuthHeader: pick('platformAuthHeader', ''),
  platformAuthValue: pick('platformAuthValue', ''),
  gatewayPort: pickInt('gatewayPort', DEFAULTS.gatewayPort),
  gatewayMode: pick('gatewayMode', DEFAULTS.gatewayMode),
  javaPort: pickInt('javaPort', DEFAULTS.javaPort),
  debugPort: pickInt('debugPort', DEFAULTS.debugPort),
  chrome: pick('chrome', DEFAULTS.chrome),
  renderTimeoutMs: Number(pick('renderTimeoutMs', DEFAULTS.renderTimeoutMs)),
  appReadyTimeoutMs: Number(pick('appReadyTimeoutMs', DEFAULTS.appReadyTimeoutMs)),
  evidenceWaitMs: Number(pick('evidenceWaitMs', DEFAULTS.evidenceWaitMs)),
  platformTimeoutMs: Number(pick('platformTimeoutMs', DEFAULTS.platformTimeoutMs)),
  cdpTimeoutMs: Number(pick('cdpTimeoutMs', DEFAULTS.cdpTimeoutMs)),
  stepWaitMs: Number(pick('stepWaitMs', DEFAULTS.stepWaitMs)),
  hiddenText: pick('hiddenText', DEFAULTS.hiddenText),
  hiddenTextSupported: pick('hiddenTextSupported', DEFAULTS.hiddenTextSupported),
  outboxDb: pick('outboxDb', DEFAULTS.outboxDb),
  // collector 自指标（otelcol 的 Prometheus 自指标），场景前后各抓一次求差；只读，不启停组件。
  metricsUrl: pick('metricsUrl', 'http://127.0.0.1:19320/metrics'),
  // 导出批刷新等待：span 批量导出默认有几秒滞后，收尾后先等再抓，避免增量跨窗串到下一场景。
  metricsSettleMs: Number(pick('metricsSettleMs', 6000)),
  windowForeground: Boolean(args.foregroundWindow) ||
    ['1', 'true', 'yes'].includes(String(pick('windowForeground', 'false')).toLowerCase()),
  pwsh: pick('pwsh', DEFAULTS.pwsh),
  scenario: [],
  stepChains: new Map(),
}

if (!['chain-excluded', 'in-chain'].includes(CONFIG.gatewayMode)) {
  throw new Error(`gatewayMode 只能是 chain-excluded|in-chain：${CONFIG.gatewayMode}`)
}
if (!CONFIG.chatPath.startsWith('/')) throw new Error(`chatPath 必须以 / 开头：${CONFIG.chatPath}`)
if (!/^http:\/\//.test(CONFIG.appUrl)) throw new Error(`appUrl 必须是 http:// 地址：${CONFIG.appUrl}`)
if (!/^http:\/\//.test(CONFIG.platformUrl)) throw new Error(`platformUrl 必须是 http:// 地址：${CONFIG.platformUrl}`)
if (!CONFIG.platformSessionPath.includes('{sessionId}')) {
  throw new Error(`platformSessionPath 必须包含 {sessionId}：${CONFIG.platformSessionPath}`)
}
if (CONFIG.platformAuthHeader && !CONFIG.platformAuthValue) throw new Error('给了 auth-header 但缺 auth-value')
if (CONFIG.platformAuthValue && !CONFIG.platformAuthHeader) throw new Error('给了 auth-value 但缺 auth-header')

const appPort = Number(new URL(CONFIG.appUrl).port || 80)
const platformPort = Number(new URL(CONFIG.platformUrl).port || 80)
const servicePorts = pick('servicePorts', [appPort, CONFIG.gatewayPort, CONFIG.javaPort, platformPort].join(','))
  .split(',')
  .map((s) => Number(s.trim()))
  .filter((n) => Number.isInteger(n) && n > 0)
const exclusivePorts = [CONFIG.debugPort]

const scenarioSource = args.scenario.length
  ? 'args'
  : (process.env[ENV.scenarios] ? 'env' : 'default')
CONFIG.scenario = args.scenario.length
  ? args.scenario.map(parseScenario)
  : parseScenarios(pick('scenarios', DEFAULTS.scenarios))

// 可选步骤链：只挂在显式 --steps 命名的可见场景上；未配置时为空 Map，既有流程不走这段。
CONFIG.stepChains = parseStepChains(args.steps)
const scenarioNames = new Set(CONFIG.scenario.map((s) => s.name))
for (const stepName of CONFIG.stepChains.keys()) {
  if (!scenarioNames.has(stepName)) throw new Error(`--steps 引用了未在 --scenario 中定义的场景：${stepName}`)
}

// 隐藏页场景：负控恒跑；合法余额正控仅在显式给出文本时追加（缺省不改现有行为）。
CONFIG.hiddenScenario = [{ name: 'hidden', text: CONFIG.hiddenText }]
if (CONFIG.hiddenTextSupported) {
  CONFIG.hiddenScenario.push({ name: 'hidden-supported', text: CONFIG.hiddenTextSupported })
}

const LOCK = path.join(CONFIG.run, '.p05-sse-driver.lock')
const CLAIM = path.join(CONFIG.artifactsDir, '.execution-claim')

/** 与 Java 侧 P05EvidenceJournal.safe 同规则：非 [A-Za-z0-9._-] 一律替换为 _。 */
const safeName = (value) => String(value).replace(/[^A-Za-z0-9._-]/g, '_')
const EVIDENCE_FILES = ['timeline.json', 'root-terminal.json', 'settlement-unavailable.json', 'transport-failure.json']

/** 进程名（只读）：tasklist 直调，避免 pwsh 启动开销。 */
function processNameOf(pid) {
  try {
    const raw = execFileSync('tasklist.exe', ['/FI', `PID eq ${pid}`, '/FO', 'CSV', '/NH'], {
      encoding: 'utf8', timeout: 10000,
    })
    const match = raw.trim().match(/^"([^"]+)"/)
    return match ? match[1] : null
  } catch {
    return null
  }
}

/**
 * 只读端口归属摘录：不启停任何进程，仅查询当前监听者。
 * 用 netstat 直调并在本进程解析（实测 82ms）；本机 pwsh Get-NetTCPConnection 单次 27s，
 * 超出调用超时会静默返回空表，导致归属恒不可证。
 * 必须同时取 TCP 与 TCPv6：`-p TCP` 只含 IPv4，会漏掉 `[::1]` 类监听（实测 port 49668 即被漏掉）。
 */
function listenerSnapshot(ports) {
  if (!ports.length) return { checkedAt: new Date().toISOString(), ports: [], listeners: [], error: 'no ports' }
  const source = 'netstat -ano -p TCP+TCPv6'
  try {
    const raw = ['TCP', 'TCPv6']
      .map((family) => execFileSync('netstat.exe', ['-ano', '-p', family], { encoding: 'utf8', timeout: 30000 }))
      .join('\n')
    const seen = new Map()
    for (const line of raw.split(/\r?\n/)) {
      const match = line.trim().match(/^TCP\s+(\S+)\s+(\S+)\s+LISTENING\s+(\d+)$/)
      if (!match) continue
      const local = match[1]
      const idx = local.lastIndexOf(':')
      if (idx < 0) continue
      const port = Number(local.slice(idx + 1))
      if (!ports.includes(port)) continue
      const pid = Number(match[3])
      const key = `${port}|${pid}`
      if (seen.has(key)) continue
      seen.set(key, { port, pid, processName: processNameOf(pid), started: null })
    }
    return { checkedAt: new Date().toISOString(), ports, listeners: [...seen.values()], error: null, source }
  } catch (error) {
    return {
      checkedAt: new Date().toISOString(), ports, listeners: [], error: String(error.message || error), source,
    }
  }
}

/**
 * collector 自指标快照（只读）：场景发出前 / 收尾后各抓一次 19320/metrics，按计数器名求差。
 * 归属只能是「场景时间窗」：otelcol 的 Prometheus 计数器没有 request 标签，不能按 requestId 归属；
 * 差值只代表 collector 流水线计数有增量，不代表平台业务指标已产出（载体目前只发 Trace）。
 */
const METRICS_COUNTERS = [
  'otelcol_receiver_accepted_spans',
  'otelcol_receiver_refused_spans',
  'otelcol_receiver_failed_spans',
  'otelcol_receiver_accepted_log_records',
  'otelcol_receiver_refused_log_records',
  'otelcol_receiver_failed_log_records',
  'otelcol_exporter_sent_spans',
  'otelcol_exporter_send_failed_spans',
  'otelcol_exporter_sent_log_records',
  'otelcol_exporter_send_failed_log_records',
]

/** 一次 /metrics 抓取：不抛错，失败也落盘（status=scrape_failed），避免因取数失败中断场景。 */
async function scrapeMetrics() {
  const at = new Date().toISOString()
  try {
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), 5000)
    let res
    try {
      res = await fetch(CONFIG.metricsUrl, { signal: controller.signal })
    } finally {
      clearTimeout(timer)
    }
    const body = await res.text()
    const counters = {}
    const families = []
    for (const line of body.split(/\r?\n/)) {
      if (line.startsWith('# TYPE ')) {
        families.push(line.split(/\s+/)[2])
        continue
      }
      const match = line.match(/^([a-zA-Z_:][a-zA-Z0-9_:]*)(\{[^}]*\})?\s+([0-9.eE+-]+)\s*$/)
      if (!match || !METRICS_COUNTERS.includes(match[1])) continue
      counters[match[1]] = (counters[match[1]] || 0) + Number(match[3])
    }
    return { ok: res.ok, at, url: CONFIG.metricsUrl, httpStatus: res.status,
      bytes: body.length, counters, familyCount: families.length,
      familyNames: families.slice(0, 60), error: null }
  } catch (error) {
    return { ok: false, at, url: CONFIG.metricsUrl, httpStatus: null,
      bytes: 0, counters: {}, error: String((error && error.message) || error) }
  }
}

/** 收尾后快照：先按 metricsSettleMs 等待导出批刷新，再抓取，避免 span 批量导出滞后把增量算进下一场景窗口。 */
async function scrapeMetricsAfterSettle() {
  await sleep(CONFIG.metricsSettleMs)
  const snapshot = await scrapeMetrics()
  snapshot.settleMs = CONFIG.metricsSettleMs
  return snapshot
}

/** 场景前后快照求差；字段名与文案只表达时间窗归属，不暗示 requestId 标签归属。 */
function metricsDelta(before, after) {
  const payload = {
    attribution: 'scenario_time_window',
    attributionNote: 'collector /metrics 计数器无 request 标签；差值按场景时间窗归属，不是 requestId 标签归属',
    scopeNote: 'observed 只代表该窗内 collector 流水线计数有增量，不代表业务指标已产出',
    url: CONFIG.metricsUrl,
    counters: METRICS_COUNTERS,
    window: { start: before.at, end: after.at, settleMs: after.settleMs || 0 },
    before,
    after,
  }
  if (!before.ok || !after.ok) {
    return { ...payload, status: 'scrape_failed', delta: null,
      error: before.error || after.error || `http_${before.httpStatus || after.httpStatus}` }
  }
  const delta = {}
  let observed = false
  let resetDetected = false
  for (const name of METRICS_COUNTERS) {
    const value = (after.counters[name] || 0) - (before.counters[name] || 0)
    delta[name] = value
    if (value > 0) observed = true
    if (value < 0) resetDetected = true
  }
  return { ...payload, status: observed ? 'observed' : 'zero_delta', delta, resetDetected }
}

/** 进程祖先链（只读）：用于确认调试口占用者是本次 spawn 的 Chrome 或其子进程。 */
function processChain(pid) {
  const cmd = [
    `$cur = ${Number(pid)}; $out = @();`,
    'for ($i = 0; $i -lt 8 -and $cur -gt 0; $i++) {',
    '  $p = Get-CimInstance Win32_Process -Filter "ProcessId=$cur" -ErrorAction SilentlyContinue;',
    '  if (-not $p) { break }',
    "  $out += ('{0}|{1}|{2}' -f $p.ProcessId, $p.ParentProcessId, $p.Name);",
    '  $cur = $p.ParentProcessId',
    '}',
    '$out -join "`n"',
  ].join(' ') + '; exit 0'
  try {
    const raw = execFileSync(CONFIG.pwsh, ['-NoProfile', '-Command', cmd], {
      encoding: 'utf8', timeout: 20000,
    })
    return raw.split(/\r?\n/).map((line) => line.trim()).filter(Boolean).map((line) => {
      const [id, parentId, name] = line.split('|')
      return { pid: Number(id), parentPid: Number(parentId), name }
    })
  } catch (error) {
    return [{ error: String(error.message || error) }]
  }
}

/** 离线自检用：对已存在的 evidence 目录逐层判定，不启动 Chrome、不发起请求。 */
function probeEvidence(dir) {
  if (!dir || !fs.existsSync(dir)) return { dir, exists: false, targets: [] }
  const targets = []
  const dirs = (parent) => fs.readdirSync(parent, { withFileTypes: true })
    .filter((e) => e.isDirectory()).map((e) => e.name)
  for (const session of dirs(dir)) {
    const sdir = path.join(dir, session)
    for (const request of dirs(sdir)) {
      const rdir = path.join(sdir, request)
      const files = {}
      for (const name of EVIDENCE_FILES) {
        const file = path.join(rdir, name)
        if (fs.existsSync(file)) {
          try {
            files[name] = JSON.parse(fs.readFileSync(file, 'utf8'))
          } catch (error) {
            files[name] = { parseError: String(error.message || error) }
          }
        }
      }
      const layers = layerStatesFor(files, [])
      targets.push({
        session, request, dir: rdir, filesPresent: Object.keys(files),
        layers, verdict: verdictOf(layers),
      })
    }
  }
  return { dir, exists: true, targetCount: targets.length, targets }
}

if (CONFIG.dryRun) {
  const runExists = fs.existsSync(CONFIG.run)
  const evidenceExists = fs.existsSync(CONFIG.evidenceDir)
  const chromeExists = fs.existsSync(CONFIG.chrome)
  const execDirExists = fs.existsSync(CONFIG.artifactsDir)
  const report = {
    dryRun: true,
    chromeStarted: false,
    requestsSent: false,
    runDir: CONFIG.run,
    runDirExists: runExists,
    executionId: CONFIG.executionId,
    artifactsBaseDir: CONFIG.artifactsBaseDir,
    artifactsDir: CONFIG.artifactsDir,
    artifactsDirExists: execDirExists,
    claimFile: CLAIM,
    appUrl: CONFIG.appUrl,
    appPort,
    chatPath: CONFIG.chatPath,
    routeControl: {
      expectedChatPath: CONFIG.chatPath,
      expectedAbsoluteUrl: `${CONFIG.appUrl}${CONFIG.chatPath}`,
      verifyBy: 'CDP Network.requestWillBeSent 的 URL pathname 与 chatPath 逐条比对；不一致记 ROUTING_MISMATCH',
      captures: ['requestUrl', 'status', 'content-type', 'SSE 事件'],
    },
    platformUrl: CONFIG.platformUrl,
    platformPort,
    platformSessionUrlTemplate: `${CONFIG.platformUrl}${CONFIG.platformSessionPath}`,
    platformAuth: CONFIG.platformAuthHeader
      ? { headerPresent: true, headerName: CONFIG.platformAuthHeader, valuePrinted: false }
      : { headerPresent: false, consequence: '平台查询侧本轮记 NOT_RUN/skipped，不据此宣称平台通过' },
    evidenceDir: CONFIG.evidenceDir,
    evidenceDirExists: evidenceExists,
    evidenceDirWillBeCreatedByWindow: !evidenceExists,
    windowForeground: CONFIG.windowForeground,
    foregroundNote: CONFIG.windowForeground
      ? '开窗前会把自有 Chrome 窗口置前；可见性/窗口状态与 rAF 探针逐场景落盘，不伪造 paintEvidence'
      : '不置前；页面若被遮挡，document.hidden 可能为 true，绘制证据会如实记 false',
    evidenceLayout: '<evidenceDir>/<session_id>/<request_id>/{timeline,root-terminal,settlement-unavailable,transport-failure}.json',
    expectedOutputs: [
      ...CONFIG.scenario.flatMap((s) => [
        path.join(CONFIG.artifactsDir, `scenario-${s.name}.json`),
        path.join(CONFIG.artifactsDir, `scenario-${s.name}.png`),
      ]),
      ...CONFIG.hiddenScenario.flatMap((h) => [
        path.join(CONFIG.artifactsDir, `scenario-${h.name}.json`),
        path.join(CONFIG.artifactsDir, `scenario-${h.name}.png`),
      ]),
      path.join(CONFIG.artifactsDir, 'driver-summary.json'),
      path.join(CONFIG.artifactsDir, 'driver-failure.json（仅失败时）'),
    ],
    scenarios: CONFIG.scenario,
    scenarioSource,
    steps: CONFIG.stepChains.size ? Object.fromEntries(CONFIG.stepChains) : null,
    stepNote: CONFIG.stepChains.size
      ? '发送该场景文本后按可见文本依次点击；找不到或点不动即停止，结果写进 scenario JSON 的 purchaseSteps'
      : '未配置 --steps：不执行任何点击步骤，产物结构与既有行为一致',
    fixedCandidates: FIXED_CANDIDATES,
    fixedCandidateNote: '真实窗口只跑只读场景；候选表在驱动内冻结，不接受临时扩写。',
    hiddenScenario: CONFIG.hiddenScenario,
    outboxDb: CONFIG.outboxDb
      ? { configured: true, basenameOnly: path.basename(CONFIG.outboxDb) }
      : { configured: false, consequence: 'outbox 绑定记 MISSING_SOURCE，不用 UI 记录补造' },
    layerPlan: {
      direct: ['root_decision', 'ui_arrival', 'ui_render'],
      missing: {
        gateway_write: 'local_collection：attempt_id=null 时 journal 的 attempts 为空，gateway_write 无导出',
        model_stream_end: 'external_model：适配器无模型流结束时序来源',
        attempt_id: 'local_identity：本轮没有真实 attempt 身份',
      },
      verdict: '驱动只出逐层状态，overall 恒为 UNDECIDED，不预许 PASS',
    },
    layerProbe: (() => {
      const dir = pick('probeEvidence', '')
      return dir ? probeEvidence(path.resolve(dir)) : null
    })(),
    chrome: CONFIG.chrome,
    chromeExists,
    debugPort: CONFIG.debugPort,
    exclusivePorts,
    servicePorts,
    listenerSnapshot: listenerSnapshot([...exclusivePorts, ...servicePorts]),
    lockFile: LOCK,
    lockSkippedInDryRun: true,
    envOverrides: Object.fromEntries(Object.entries(ENV).filter(([, v]) => process.env[v])),
  }
  console.log(JSON.stringify(report, null, 2))
  process.exit(0)
}

if (!fs.existsSync(CONFIG.run)) throw new Error(`run 目录不存在：${CONFIG.run}`)

// ---- 并发互斥（只防同时执行）----
try {
  fs.writeFileSync(LOCK, JSON.stringify({
    pid: process.pid, startedAt: new Date().toISOString(), executionId: CONFIG.executionId,
    driver: 'p05-sse-window-driver.mjs', appUrl: CONFIG.appUrl, artifactsDir: CONFIG.artifactsDir,
  }), { flag: 'wx' })
} catch (error) {
  if (error.code === 'EEXIST') {
    console.error(`[lock] 该 run 目录已有驱动在执行，拒绝启动：${LOCK}`)
    console.error(`[lock] 现有锁内容：${fs.readFileSync(LOCK, 'utf8')}`)
    console.error('[lock] 确认无执行者后手工删除该 lock 文件再重跑。')
    process.exit(2)
  }
  throw error
}
const releaseLock = () => { try { fs.unlinkSync(LOCK) } catch {} }
process.on('exit', releaseLock)

// ---- 防顺序覆盖（每次执行独立子目录 + wx 认领）----
try {
  fs.mkdirSync(CONFIG.artifactsBaseDir, { recursive: true })
  if (fs.existsSync(CONFIG.artifactsDir) && fs.readdirSync(CONFIG.artifactsDir).length > 0) {
    console.error(`[overwrite] 目标执行子目录已有产物，拒绝覆盖：${CONFIG.artifactsDir}`)
    console.error('[overwrite] 换一个 --execution-id，或先人工确认旧产物去留。')
    process.exit(2)
  }
  fs.mkdirSync(CONFIG.artifactsDir, { recursive: true })
  fs.writeFileSync(CLAIM, JSON.stringify({
    pid: process.pid, startedAt: new Date().toISOString(), executionId: CONFIG.executionId,
    driver: 'p05-sse-window-driver.mjs',
  }), { flag: 'wx' })
} catch (error) {
  if (error.code === 'EEXIST') {
    console.error(`[overwrite] 已有执行认领，拒绝复用：${CLAIM}`)
    process.exit(2)
  }
  throw error
}

let PROFILE = null
let chromePid = null
let browser = null
let appSession = null
let appTarget = null
let ownershipVerified = false
let foregroundRecord = null
let phase = 'init'

const write = (name, data) => fs.writeFileSync(path.join(CONFIG.artifactsDir, name), JSON.stringify(data, null, 2), 'utf8')
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const isAlive = (pid) => { try { process.kill(pid, 0); return true } catch { return false } }

function writeFailure(atPhase, error, extra = {}) {
  const payload = {
    driver: 'p05-sse-window-driver.mjs',
    executionId: CONFIG.executionId,
    phase: atPhase,
    at: new Date().toISOString(),
    error: { message: String((error && error.message) || error), stack: (error && error.stack) || null },
    ...extra,
  }
  try { write('driver-failure.json', payload) } catch (writeError) {
    console.error(`[failure] 失败记录写入失败：${writeError.message}`)
  }
  console.error(`[failure] ${atPhase}: ${payload.error.message}`)
}

function taskkillOwnChrome() {
  if (!chromePid) return { attempted: false, pid: null, ok: null }
  try {
    execFileSync('taskkill', ['/PID', String(chromePid), '/T', '/F'], { stdio: 'ignore', timeout: 15000 })
    return { attempted: true, pid: chromePid, ok: true, error: null }
  } catch (error) {
    return { attempted: true, pid: chromePid, ok: false, error: String(error.message || error) }
  }
}

/** 有序回收：先核归属再 close；始终只杀本次 spawn 的进程树，profile 只删本次临时目录。 */
async function cleanup(reason) {
  const result = {
    reason,
    at: new Date().toISOString(),
    browserClose: { sent: false, skippedReason: null, error: null },
    taskkill: null,
    chromeStillAlive: null,
    profile: { dir: PROFILE, removed: false, error: null },
  }
  if (browser) {
    if (ownershipVerified) {
      try {
        await browser.send('Browser.close')
        result.browserClose.sent = true
      } catch (error) {
        result.browserClose.error = String(error.message || error)
      }
    } else {
      result.browserClose.skippedReason = 'ownership_not_verified'
    }
  }
  result.taskkill = taskkillOwnChrome()
  await sleep(400)
  result.chromeStillAlive = chromePid ? isAlive(chromePid) : null
  if (result.chromeStillAlive) {
    result.taskkillRetry = taskkillOwnChrome()
    await sleep(400)
    result.chromeStillAlive = isAlive(chromePid)
  }
  if (PROFILE) {
    try { fs.rmSync(PROFILE, { recursive: true, force: true }); result.profile.removed = true } catch (error) {
      result.profile.error = String(error.message || error)
    }
  }
  return result
}

function hardCleanup(signal) {
  try { if (browser && ownershipVerified) browser.send('Browser.close').catch(() => {}) } catch {}
  taskkillOwnChrome()
  try { if (PROFILE) fs.rmSync(PROFILE, { recursive: true, force: true }) } catch {}
  console.error(`[cleanup] ${signal}：已回收自有 Chrome/profile（不触碰业务服务）`)
}

async function fetchJson(url, tries = 60) {
  for (let i = 0; i < tries; i += 1) {
    try {
      const res = await fetch(url)
      if (res.ok) return await res.json()
    } catch {}
    await sleep(200)
  }
  throw new Error(`CDP not ready: ${url}`)
}

class CDP {
  constructor(ws) {
    this.ws = ws
    this.nextId = 0
    this.pending = new Map()
    this.handlers = new Map()
    ws.onmessage = (event) => {
      const msg = JSON.parse(event.data)
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id)
        this.pending.delete(msg.id)
        if (msg.error) reject(new Error(JSON.stringify(msg.error)))
        else resolve(msg.result)
        return
      }
      if (msg.method) {
        for (const handler of this.handlers.get(msg.method) || []) handler(msg.params || {}, msg.sessionId)
      }
    }
  }

  static async open(url) {
    const ws = new WebSocket(url)
    const client = new CDP(ws)
    await new Promise((resolve, reject) => {
      ws.onopen = resolve
      ws.onerror = () => reject(new Error('websocket failed'))
    })
    return client
  }

  on(method, handler) {
    const list = this.handlers.get(method) || []
    list.push(handler)
    this.handlers.set(method, list)
  }

  send(method, params = {}, sessionId) {
    const id = (this.nextId += 1)
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id)
          reject(new Error(`CDP timeout ${CONFIG.cdpTimeoutMs}ms: ${method}`))
        }
      }, CONFIG.cdpTimeoutMs)
      this.pending.set(id, {
        resolve: (value) => { clearTimeout(timer); resolve(value) },
        reject: (error) => { clearTimeout(timer); reject(error) },
      })
      this.ws.send(JSON.stringify({ id, method, params, ...(sessionId ? { sessionId } : {}) }))
    })
  }
}

async function evaluate(client, sessionId, expression) {
  const result = await client.send('Runtime.evaluate', {
    expression, awaitPromise: true, returnByValue: true,
  }, sessionId)
  if (result.exceptionDetails) throw new Error(JSON.stringify(result.exceptionDetails))
  return result.result.value
}

/** 现场网络证据：真实请求 URL / 状态 / content-type / SSE 事件，按场景重置。 */
const network = {
  reset() {
    this.startedAt = new Date().toISOString()
    this.requests = []
    this.responses = []
    this.sse = []
    this.finished = []
    this.failed = []
  },
}
network.reset()

const headerOf = (headers, name) => {
  if (!headers) return null
  const key = Object.keys(headers).find((k) => k.toLowerCase() === name)
  return key ? headers[key] : null
}
const pathOf = (url) => {
  try { return new URL(url, CONFIG.appUrl).pathname } catch { return null }
}

function routingReport(rec) {
  const expected = CONFIG.chatPath
  const chatRequests = rec.requests.filter((r) => pathOf(r.url) === expected)
  const chatLike = rec.requests.filter((r) => /chat/i.test(pathOf(r.url) || ''))
  const chatResponses = rec.responses.filter((r) => chatRequests.some((q) => q.requestId === r.requestId))
  const first = chatResponses[0] || null
  const verified = chatRequests.length > 0 && chatResponses.length > 0
  return {
    expectedChatPath: expected,
    expectedAbsoluteUrl: `${CONFIG.appUrl}${expected}`,
    verified,
    status: first ? first.status : null,
    contentType: first ? first.contentType : null,
    matchedRequestCount: chatRequests.length,
    matchedResponseCount: chatResponses.length,
    matchedRequests: chatRequests,
    matchedResponses: chatResponses,
    chatLikeRequests: chatLike,
    mismatch: verified ? null : {
      rule: '页面实际聊天请求路径必须等于配置 chatPath',
      observedChatLikePathnames: [...new Set(chatLike.map((r) => pathOf(r.url)))],
      observedRequestCount: rec.requests.length,
    },
  }
}

function sseReport(rec, routing) {
  const ids = new Set(routing.matchedRequests.map((r) => r.requestId))
  const events = rec.sse.filter((e) => ids.has(e.requestId))
  return {
    contentType: routing.contentType,
    isEventStream: Boolean(routing.contentType && /text\/event-stream/i.test(routing.contentType)),
    eventCount: events.length,
    events: events.slice(0, 60),
    note: 'eventCount 只统计 CDP EventSourceMessageReceived；fetch 流式响应即使 content-type 为 text/event-stream 也可能为 0，不据此判定无流',
  }
}

const SIX_FRAME_FIELDS = ['session_id', 'turn_id', 'request_id', 'trace_id', 'trace_sampled', 'event_seq']
const sha256Of = (buf) => crypto.createHash('sha256').update(buf).digest('hex')

/** 把 SSE 原文按帧切分：每帧保留 data 原文；能解析成 JSON 的单独给文档视图。 */
function parseSseFrames(text) {
  const frames = []
  const docs = []
  for (const block of String(text).split(/\r?\n\r?\n/)) {
    const dataLines = block.split(/\r?\n/).filter((line) => line.startsWith('data:'))
    if (!dataLines.length) continue
    const payload = dataLines.map((line) => line.slice(5).replace(/^\s/, '')).join('\n')
    frames.push({ raw: payload, bytes: Buffer.byteLength(payload) })
    if (payload.trim() === '[DONE]') continue
    try { docs.push(JSON.parse(payload)) } catch { docs.push({ __unparsed: payload.slice(0, 120) }) }
  }
  return { frames, docs }
}

/** 六个身份字段 + attempt_id 的实际出现情况（只问「在不在帧里」，不定性）。 */
function frameFieldPresence(docs) {
  const presence = {}
  for (const field of SIX_FRAME_FIELDS) {
    presence[field] = docs.some((doc) => doc && Object.prototype.hasOwnProperty.call(doc, field) && doc[field] !== null)
  }
  const attemptValues = docs.map((doc) => (doc && doc.attempt_id != null ? doc.attempt_id : null)).filter((v) => v != null)
  presence.attempt_id = attemptValues.length > 0
  return { presence, attemptValues }
}

/**
 * 同一浏览器请求的原始帧：先取该 requestId 的 CDP SSE 消息，再尝试 Network.getResponseBody。
 * 两条都不成 → NOT_AVAILABLE，写明卡点；不用自建 fetch 的 tee 证据替代最后一跳。
 * 原件写 artifacts 目录；本对象只给脱敏摘要（路径、字节、SHA、字段存在性）。
 */
async function captureSameRequest(requestId, scenarioName, cdpMessages) {
  const record = {
    requestId, method: null, status: 'NOT_AVAILABLE',
    frameCount: 0, bytes: 0, sha256: null,
    file: null, fileBytes: 0, fileSha256: null,
    presence: null, attemptValues: [], notes: [],
    docSessions: [], docTurns: [], docSeqs: [], wireRequestIds: [], docTraceIds: [],
    identities: [], completeIdentity: false,
  }
  if (!requestId) {
    record.notes.push('routing.matchedRequests 为空，无 requestId 可绑定')
    return record
  }
  let frames = []
  let docs = []
  if (cdpMessages.length) {
    const parsed = parseSseFrames(cdpMessages.map((m) => `data: ${m.data}`).join('\n\n'))
    frames = parsed.frames
    docs = parsed.docs
    record.method = 'cdp-event-source-messages'
  }
  try {
    const body = await browser.send('Network.getResponseBody', { requestId }, appSession)
    const buf = body.base64Encoded ? Buffer.from(body.body, 'base64') : Buffer.from(body.body, 'utf8')
    const parsed = parseSseFrames(buf.toString('utf8'))
    if (parsed.frames.length) {
      record.method = record.method ? `${record.method}+Network.getResponseBody` : 'Network.getResponseBody'
      frames = parsed.frames
      docs = parsed.docs
    } else {
      record.notes.push('Network.getResponseBody 有返回体但切不出 SSE 帧（可能被压缩或只有非 data 行）')
    }
    const file = path.join(CONFIG.artifactsDir, `sse-raw-${scenarioName}-${requestId}.bin`)
    fs.writeFileSync(file, buf)
    record.file = path.basename(file)
    record.fileBytes = buf.length
    record.fileSha256 = sha256Of(buf)
  } catch (error) {
    record.notes.push(`Network.getResponseBody 失败：${String((error && error.message) || error).slice(0, 180)}`)
  }
  if (frames.length) {
    const joined = frames.map((f) => f.raw).join('\n\n')
    record.status = 'FOUND'
    record.frameCount = frames.length
    record.bytes = Buffer.byteLength(joined)
    record.sha256 = sha256Of(joined)
    const fp = frameFieldPresence(docs)
    record.presence = fp.presence
    record.attemptValues = fp.attemptValues
    record.docSessions = [...new Set(docs.map((d) => d && d.session_id).filter(Boolean))]
    record.docTurns = [...new Set(docs.map((d) => d && d.turn_id).filter(Boolean))]
    record.docSeqs = docs.map((d) => d && d.event_seq).filter((v) => v != null)
    record.wireRequestIds = [...new Set(docs.map((d) => d && d.request_id).filter(Boolean))]
    record.docTraceIds = [...new Set(docs.map((d) => d && d.trace_id).filter(Boolean))]
    const identities = docs.map((doc) => ({
      sessionId: doc?.session_id, turnId: doc?.turn_id, requestId: doc?.request_id, traceId: doc?.trace_id,
    }))
    const complete = identities.filter((identity) =>
      Object.values(identity).every((value) => typeof value === 'string' && value.trim()))
    record.identities = [...new Set(complete.map((identity) => JSON.stringify(identity)))].map((key) => JSON.parse(key))
    record.completeIdentity = complete.length > 0 && complete.length === docs.length
  } else if (!record.notes.length) {
    record.notes.push('该请求没有可取得的帧字节')
  }
  record.note = '仅覆盖该 requestId 自身；原件受控保存在 artifacts，索引只入脱敏摘要'
  return record
}

/** 读 adapter 的 session_event_outbox（只读副本/只读打开），按 session 归集，不补造行。 */
function readOutbox(sessionIds) {
  const base = { configured: Boolean(CONFIG.outboxDb), status: 'MISSING_SOURCE', rows: [], reason: null }
  let dbPath = CONFIG.outboxDb
  if (!dbPath) {
    const dataDir = path.join(CONFIG.run, 'workflow-bank-data')
    try {
      const found = fs.readdirSync(dataDir).filter((f) => /session-events.*\.db$/i.test(f))
      if (found.length) dbPath = path.join(dataDir, found[0])
    } catch {}
  }
  if (!dbPath) { base.reason = 'outbox_path_not_configured_or_discoverable'; return base }
  base.basename = path.basename(dbPath)
  if (!fs.existsSync(dbPath)) { base.reason = 'outbox_db_not_found'; return base }
  try {
    const db = new DatabaseSync(dbPath, { readOnly: true })
    const wanted = [...new Set(sessionIds.filter(Boolean))]
    const rows = []
    const stmt = db.prepare('SELECT event_id, session_id, sequence_no, status, event_json FROM session_event_outbox WHERE session_id = ?')
    for (const sid of wanted) {
      for (const row of stmt.all(sid)) {
        let doc = null
        try { doc = JSON.parse(row.event_json) } catch {}
        rows.push({
          eventId: row.event_id,
          sessionId: row.session_id,
          sequenceNo: row.sequence_no,
          status: row.status,
          eventType: doc && doc.event_type,
          turnId: doc && doc.turn_id,
          traceId: doc && doc.trace_id,
        })
      }
    }
    db.close()
    base.status = rows.length ? 'FOUND' : 'EMPTY'
    base.sessionIdsQueried = wanted
    base.rows = rows
    return base
  } catch (error) {
    base.status = 'ERROR'
    base.reason = String((error && error.message) || error).slice(0, 180)
    return base
  }
}

/** 同一请求绑定：CDP 路由、帧与 UI 对齐四键，outbox 另按其实际提供的三键核对。 */
function bindScenarioEvidence({ scenario, routing, records, frames }) {
  const docSessions = new Set(frames.docSessions || [])
  const recSessions = new Set(records.map((r) => r.sessionId).filter(Boolean))
  const docTurns = new Set(frames.docTurns || [])
  const recTurns = new Set(records.map((r) => r.turnId).filter(Boolean))
  const frameSeqs = frames.docSeqs || []
  const routeMatches = Boolean(frames.requestId &&
    routing.matchedRequests.some((request) => request.requestId === frames.requestId) &&
    routing.matchedResponses.some((response) => response.requestId === frames.requestId))
  const identities = frames.identities || []
  const identity = routeMatches && frames.completeIdentity && identities.length === 1 ? identities[0] : null
  const uiRecords = identity ? records.filter((record) =>
    record.sessionId === identity.sessionId && record.turnId === identity.turnId &&
    record.requestId === identity.requestId && record.traceId === identity.traceId) : []
  const uiSeqs = uiRecords.map((r) => r.eventSeq).filter((v) => v != null)
  const outbox = readOutbox(identity ? [identity.sessionId] : [])
  const outboxRows = identity ? outbox.rows.filter((row) => row.sessionId === identity.sessionId &&
    row.turnId === identity.turnId && row.traceId === identity.traceId) : []
  const outboxTurns = new Set(outboxRows.map((r) => r.turnId).filter(Boolean))
  const sessionAgree = identity ? uiRecords.length > 0 : null
  const turnAgree = identity ? uiRecords.length > 0 || outboxRows.length > 0 : null
  const sameRequestStatus = !routeMatches || identities.length > 1
    ? 'UNBOUND'
    : uiRecords.length > 0 && outboxRows.length > 0 ? 'BOUND' : 'PARTIAL'
  return {
    scenario,
    cdpRequestId: frames.requestId,
    wireRequestIds: frames.wireRequestIds || [],
    sameRequest: {
      status: sameRequestStatus,
      identity,
      routeMatches,
      requestIdSource: 'routing.matchedRequests（该场景实际聊天请求）',
      idSpaces: 'cdpRequestId 为 CDP 网络请求标识；wireRequestIds 为 SSE 帧内 request_id 字段，两者不是同一命名空间',
      sessionAgree,
      turnAgree,
      frameSessions: [...docSessions],
      uiSessions: [...recSessions],
      frameTurns: [...docTurns],
      frameTraceIds: frames.docTraceIds || [],
      uiTurns: [...recTurns],
      note: 'UI 绑定 session/turn/request/trace；outbox 按原生 session/turn/trace 对齐。缺源为 PARTIAL，路由或身份冲突为 UNBOUND',
    },
    sixFields: frames.presence,
    attemptId: frames.presence && frames.presence.attempt_id
      ? { status: 'FOUND', values: frames.attemptValues }
      : { status: 'MISSING', note: '原帧未提供 attempt_id；只报缺失，不推定原因' },
    uiDelta: { status: uiRecords.length ? 'FOUND' : 'MISSING', recordCount: uiRecords.length, eventSeqs: uiSeqs },
    outbox: {
      status: outbox.status === 'FOUND' && !outboxRows.length ? 'EMPTY' : outbox.status,
      configured: outbox.configured,
      reason: outbox.reason,
      basename: outbox.basename,
      filteredBy: identity ? 'frame_session_turn_trace' : 'no_frame_identity',
      rowCount: outboxRows.length,
      sessionTotalRows: outbox.rows.length,
      eventTypes: [...new Set(outboxRows.map((r) => r.eventType).filter(Boolean))],
      sequenceNos: outboxRows.map((r) => r.sequenceNo),
      turnIds: [...outboxTurns],
    },
    sequenceAlignment: {
      frameSeqs,
      uiSeqs,
      outboxSeqs: outboxRows.map((r) => r.sequenceNo),
      commonFrameUiCount: frameSeqs.filter((s) => uiSeqs.includes(s)).length,
      note: '只做交集计数，不排序、不补造缺失序号',
    },
    frames: {
      method: frames.method, status: frames.status, frameCount: frames.frameCount,
      bytes: frames.bytes, sha256: frames.sha256,
      file: frames.file, fileBytes: frames.fileBytes, fileSha256: frames.fileSha256,
      notes: frames.notes,
    },
  }
}

/** journal 的 timeline.json：turns[0].attempts 才是层出口；attempt_id=null 时该数组为空。 */
function parseTimelineDoc(doc) {
  const turns = Array.isArray(doc && doc.turns) ? doc.turns : []
  const attempts = turns.flatMap((t) => (Array.isArray(t && t.attempts) ? t.attempts : []))
  return { turnCount: turns.length, attempts }
}

/**
 * 逐层缺源判据：
 * - root_decision：只有拿到持久回执才会写 root-terminal.json；
 * - gateway_write：默认 chain-excluded → NOT_RUN（gateway 不在链上，不是缺源）；in-chain 时才按 attempts 判缺源；
 * - model_stream_end / attempt_id：适配器无真实来源 → 上游缺源；
 * - ui_arrival / ui_render 来自 UI 记录，单独合并。
 * 缺源不补 0、不补默认值、不把文件存在等同于层存在。
 */
function layerStatesFor(files, uiRecords) {
  const timeline = Object.prototype.hasOwnProperty.call(files, 'timeline.json') ? files['timeline.json'] : null
  const parsed = timeline && !timeline.parseError ? parseTimelineDoc(timeline) : null
  const attempts = parsed ? parsed.attempts : []
  const settlement = Object.prototype.hasOwnProperty.call(files, 'settlement-unavailable.json')
    ? files['settlement-unavailable.json'] : null
  const rootTerminal = Object.prototype.hasOwnProperty.call(files, 'root-terminal.json')
    ? files['root-terminal.json'] : null

  const attemptIds = attempts.map((a) => (a && a.attempt_id != null ? a.attempt_id : null))
  const hasGateway = attempts.some((a) => a && a.gateway_write)
  const hasModelEnd = attempts.some((a) => a && a.model_stream_end)

  const uiArrival = uiRecords.filter((r) => r && r.layer === 'ui_arrival')
  const uiRender = uiRecords.filter((r) => r && r.layer === 'ui_render')

  return {
    attempt_id: attemptIds.some((v) => v != null)
      ? { status: 'FOUND', class: 'identity', source: 'timeline.json:attempts[*].attempt_id', values: attemptIds }
      : {
        status: 'MISSING_SOURCE',
        class: 'local_identity',
        source: 'timeline.json:attempts[]',
        reason: parsed
          ? 'attempts 为空：attempt_id=null 时 journal 不导出尝试行（不得补造 1）'
          : 'timeline.json 不存在或无 attempts 字段',
      },
    root_decision: rootTerminal && !rootTerminal.parseError
      ? { status: 'FOUND', class: 'direct_server', source: 'root-terminal.json' }
      : {
        status: 'MISSING',
        class: 'settlement',
        source: 'root-terminal.json',
        reason: settlement
          ? `未确认结算：settlement-unavailable.json 存在${settlement.events && settlement.events[0] ? `，reason=${settlement.events[0].reason ?? 'null'}` : ''}`
          : '无 root-terminal.json（也没有 settlement-unavailable.json）',
      },
    gateway_write: hasGateway
      ? { status: 'FOUND', class: 'direct_server', source: 'timeline.json:attempts[*].gateway_write' }
      : CONFIG.gatewayMode === 'chain-excluded'
        ? {
          status: 'NOT_RUN',
          class: 'chain-excluded',
          source: 'config:gatewayMode=chain-excluded',
          reason: '本轮 UI 直连 workflow-bank，gateway 不在链上；该层不参与缺源判定',
        }
        : {
          status: 'MISSING_SOURCE',
          class: 'local_collection',
          source: 'timeline.json:attempts[*].gateway_write',
          reason: attempts.length === 0
            ? 'attempts 为空，gateway_write 随之没有导出点（本地采集缺口，非外部模型缺源）'
            : 'attempts 存在但没有 gateway_write 字段',
          remedy: '允许最小补录真实请求级写出事件；attempt 仍保持缺失',
        },
    model_stream_end: hasModelEnd
      ? { status: 'FOUND', class: 'direct_server', source: 'timeline.json:attempts[*].model_stream_end' }
      : {
        status: 'MISSING_SOURCE',
        class: 'external_model',
        source: 'timeline.json:attempts[*].model_stream_end',
        reason: '适配器无模型流结束时序来源（Controller 侧 modelEndStamp 传 null）',
      },
    ui_arrival: uiArrival.length
      ? { status: 'FOUND', class: 'direct_ui', source: '__P05_UI_TIMELINE__', count: uiArrival.length }
      : { status: 'MISSING', class: 'direct_ui', source: '__P05_UI_TIMELINE__', reason: '本次记录无 ui_arrival' },
    ui_render: uiRender.length
      ? { status: 'FOUND', class: 'direct_ui', source: 'window.__P05_UI_TIMELINE__', count: uiRender.length }
      : { status: 'MISSING', class: 'direct_ui', source: 'window.__P05_UI_TIMELINE__', reason: '本次记录无 ui_render' },
  }
}

function verdictOf(layers) {
  const found = Object.entries(layers).filter(([, v]) => v.status === 'FOUND').map(([k]) => k)
  const perRequest = Object.entries(layers).filter(([, v]) => v.status === 'PER_REQUEST').map(([k]) => k)
  const notRun = Object.entries(layers)
    .filter(([, v]) => v.status === 'NOT_RUN')
    .map(([k, v]) => ({ layer: k, status: v.status, class: v.class, reason: v.reason || null }))
  const missing = Object.entries(layers)
    .filter(([, v]) => v.status !== 'FOUND' && v.status !== 'NOT_RUN' && v.status !== 'PER_REQUEST')
    .map(([k, v]) => ({ layer: k, status: v.status, class: v.class, reason: v.reason || null }))
  return {
    overall: 'UNDECIDED',
    pAllowed: false,
    foundLayers: found,
    perRequestLayers: perRequest,
    notRunLayers: notRun,
    missingLayers: missing,
    note: '驱动只出逐层状态；整体判定与是否放行由求值器/验收结论给出，驱动内不预许 PASS',
  }
}

function scenarioLayerStates(results, records) {
  if (results.length === 1) return results[0].layers
  if (results.length === 0) return layerStatesFor({}, records)
  return Object.fromEntries(Object.entries(layerStatesFor({}, [])).map(([name, layer]) => [name, layer.status === 'NOT_RUN'
    ? layer
    : { status: 'PER_REQUEST', class: 'request_scoped', source: 'serverEvidence.results[].layers' }]))
}

/**
 * 读 workflow-bank 的 p05-evidence 落盘并按层判定。
 * 只读；不补写、不推断、不把「目录里有文件」等同于「所有层都有来源」。
 */
async function collectLayers(records) {
  const targets = []
  for (const record of records) {
    if (!record.sessionId || !record.requestId) continue
    const key = `${record.sessionId}/${record.requestId}`
    if (!targets.some((t) => t.key === key)) {
      targets.push({ key, sessionId: record.sessionId, requestId: record.requestId })
    }
  }
  const deadline = Date.now() + CONFIG.evidenceWaitMs
  const results = []
  for (const target of targets) {
    const dir = path.join(CONFIG.evidenceDir, safeName(target.sessionId), safeName(target.requestId))
    let files = {}
    while (true) {
      files = {}
      for (const name of EVIDENCE_FILES) {
        const file = path.join(dir, name)
        if (fs.existsSync(file)) {
          try {
            files[name] = JSON.parse(fs.readFileSync(file, 'utf8'))
          } catch (error) {
            files[name] = { parseError: String(error.message || error) }
          }
        }
      }
      const complete = Object.keys(files).length > 0
      if (complete || Date.now() > deadline) break
      await sleep(200)
    }
    const requestRecords = records.filter((record) =>
      record.sessionId === target.sessionId && record.requestId === target.requestId)
    const layers = layerStatesFor(files, requestRecords)
    const verdict = verdictOf(layers)
    results.push({
      ...target,
      dir,
      dirExists: fs.existsSync(dir),
      filesPresent: Object.keys(files),
      files,
      layers,
      verdict,
      waitedMs: CONFIG.evidenceWaitMs,
    })
  }
  const mergedMissing = results.flatMap((r) => r.verdict.missingLayers.map((m) => ({ target: r.key, ...m })))
  return {
    evidenceDir: CONFIG.evidenceDir,
    targets: targets.map((t) => t.key),
    results,
    missingLayers: mergedMissing,
    note: 'serverEvidence 逐层判定；gatewayMode=chain-excluded 时 gateway_write 记 NOT_RUN，不计入缺源',
  }
}

/** 平台查询侧：只读 GET；未配认证则不查，记 skipped，不把它当失败、也不宣称平台通过。 */
async function queryPlatform(records) {
  const sessionIds = [...new Set(records.map((r) => r.sessionId).filter(Boolean))]
  if (!CONFIG.platformAuthHeader) {
    return { queried: false, skipped: true, status: 'NOT_RUN', reason: 'no_platform_auth', sessionIds }
  }
  const results = []
  for (const sessionId of sessionIds) {
    const url = `${CONFIG.platformUrl}${CONFIG.platformSessionPath.replace('{sessionId}', encodeURIComponent(sessionId))}`
    try {
      const res = await fetch(url, {
        headers: { [CONFIG.platformAuthHeader]: CONFIG.platformAuthValue, Accept: 'application/json' },
        signal: AbortSignal.timeout(CONFIG.platformTimeoutMs),
      })
      const text = await res.text()
      results.push({
        sessionId, url, status: res.status, ok: res.ok, bodyExcerpt: text.slice(0, 400),
      })
    } catch (error) {
      results.push({ sessionId, url, ok: false, error: String(error.message || error) })
    }
  }
  return { queried: true, skipped: false, sessionIds, results }
}

/**
 * 分组与序号核对（只读分析，不改写原始记录）：
 * - 按请求作用域 (session, turn, request, trace) 分组；
 * - 保留到达顺序的原始 eventSeq，不排序、不先去重；
 * - 单独统计重复键与跨层同号。
 */
function analyzeRecords(records) {
  const scopes = new Map()
  const missingIdentity = []
  for (const [index, record] of records.entries()) {
    const identity = {
      sessionId: record.sessionId ?? null,
      turnId: record.turnId ?? null,
      requestId: record.requestId ?? null,
      traceId: record.traceId ?? null,
    }
    const missing = Object.entries(identity).filter(([, v]) => v === null || v === '').map(([k]) => k)
    if (missing.length) missingIdentity.push({ index, layer: record.layer ?? null, missing })
    const key = JSON.stringify([identity.sessionId, identity.turnId, identity.requestId, identity.traceId])
    if (!scopes.has(key)) {
      scopes.set(key, {
        identity,
        missingKeys: missing.length ? missing : Object.entries(identity).filter(([, v]) => v === null || v === '').map(([k]) => k),
        rawIndexes: [],
        eventSeqRaw: [],
        layers: [],
      })
    }
    const scope = scopes.get(key)
    scope.rawIndexes.push(index)
    scope.eventSeqRaw.push(record.eventSeq ?? null)
    scope.layers.push({ index, layer: record.layer ?? null, eventSeq: record.eventSeq ?? null, attemptId: record.attemptId ?? null })
  }

  const groups = [...scopes.values()].map((scope) => {
    const byLayerSeq = new Map()
    const duplicates = []
    for (const entry of scope.layers) {
      const k = `${entry.layer}|${entry.eventSeq}|${entry.attemptId ?? ''}`
      const seen = byLayerSeq.get(k)
      if (seen) duplicates.push({ key: k, indexes: [seen, entry.index] })
      else byLayerSeq.set(k, entry.index)
    }
    const seqToLayers = new Map()
    for (const entry of scope.layers) {
      if (entry.eventSeq == null) continue
      const layers = seqToLayers.get(entry.eventSeq) || new Set()
      layers.add(entry.layer)
      seqToLayers.set(entry.eventSeq, layers)
    }
    const crossLayerSameSeq = [...seqToLayers.entries()]
      .filter(([, layers]) => layers.size > 1)
      .map(([eventSeq, layers]) => ({ eventSeq, layers: [...layers] }))
    return {
      identity: scope.identity,
      missingKeys: scope.missingKeys,
      rawIndexes: scope.rawIndexes,
      recordCount: scope.layers.length,
      eventSeqRaw: scope.eventSeqRaw,
      eventSeqSortedForRead: [...scope.eventSeqRaw].sort((a, b) => (a ?? -1) - (b ?? -1)),
      sortNote: 'eventSeqSortedForRead 仅便于阅读；判单调/判重复一律用 eventSeqRaw（到达顺序）',
      layers: scope.layers,
      duplicateKeys: duplicates,
      duplicateCount: duplicates.length,
      crossLayerSameSeq,
    }
  })

  return { groupCount: groups.length, groups, missingIdentityCount: missingIdentity.length, missingIdentity }
}

const summary = { scenarios: {}, identityReuse: [] }
const seenIdentities = new Set()

function rememberIdentity(records, name) {
  for (const record of records) {
    if (!record.sessionId || !record.turnId || !record.requestId) continue
    const key = `${record.sessionId}/${record.turnId}/${record.requestId}`
    if (seenIdentities.has(key)) summary.identityReuse.push({ scenario: name, identity: key })
    seenIdentities.add(key)
  }
}

const timelineLength = () => evaluate(browser, appSession, `(window.__P05_UI_TIMELINE__ || []).length`)

async function fill(text) {
  return evaluate(browser, appSession, `
    (() => {
      const ta = document.querySelector('textarea')
      if (!ta) return { ok: false, reason: 'no textarea' }
      const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set
      setter.call(ta, ${JSON.stringify(text)})
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      return { ok: true, value: ta.value }
    })()
  `)
}

async function clickSend() {
  return evaluate(browser, appSession, `
    (() => {
      const btn = [...document.querySelectorAll('button')].find((b) => b.textContent.trim() === '发送')
      if (!btn) return { ok: false, reason: 'no send button' }
      if (btn.disabled) return { ok: false, reason: 'send disabled' }
      btn.click()
      return { ok: true, hiddenAtClick: document.hidden }
    })()
  `)
}

async function waitForRender(baseline, timeoutMs = CONFIG.renderTimeoutMs) {
  const started = Date.now()
  while (Date.now() - started < timeoutMs) {
    const delta = await evaluate(browser, appSession, `(window.__P05_UI_TIMELINE__ || []).slice(${baseline})`)
    if (delta.some((r) => r.layer === 'ui_render')) return delta
    await sleep(150)
  }
  throw new Error(`timeout waiting ui_render (baseline=${baseline}, timeout=${timeoutMs}ms)`)
}

async function capture(name) {
  const shot = await browser.send('Page.captureScreenshot', { format: 'png' }, appSession)
  fs.writeFileSync(path.join(CONFIG.artifactsDir, name), Buffer.from(shot.data, 'base64'))
  return shot.data.length
}

/**
 * 截图只是辅助证据：CDP 截图在本机会偶发 30s 超时（window-m/n 实测），
 * 不能因为取证工具卡住把整轮判据（ui_render/paintEvidence）作废。失败如实记 error，不伪造成功。
 */
async function captureSafe(name) {
  try {
    const base64Bytes = await capture(name)
    return { file: name, base64Bytes, error: null }
  } catch (error) {
    return { file: name, base64Bytes: null, error: String(error.message || error) }
  }
}

/**
 * 真实窗口状态与置前：只记录事实，不伪造可见性。
 * `Target.activateTarget` 只切标签页，不把 Windows 窗口提到前台；页面被遮挡时
 * Chrome 的原生遮挡检测会把 document.hidden 置 true（这正是本轮无绘制证据的候选根因）。
 */
async function windowState() {
  try {
    const { windowId, bounds } = await browser.send('Browser.getWindowForTarget', { targetId: appTarget.targetId })
    return { windowId, state: bounds.windowState, bounds: { left: bounds.left, top: bounds.top, width: bounds.width, height: bounds.height } }
  } catch (error) {
    return { error: String((error && error.message) || error) }
  }
}

async function foregroundWindow() {
  const record = { attempted: CONFIG.windowForeground, before: await windowState() }
  if (!CONFIG.windowForeground) return record
  try {
    if (record.before.windowId != null && record.before.state === 'minimized') {
      await browser.send('Browser.setWindowBounds', {
        windowId: record.before.windowId,
        bounds: { windowState: 'normal' },
      })
    }
    await browser.send('Target.activateTarget', { targetId: appTarget.targetId })
    // WScript.Shell.AppActivate 按 PID 置前（含从最小化恢复）；失败只记事实，不改判据。
    execFileSync(CONFIG.pwsh, [
      '-NoProfile', '-Command',
      `$ws = New-Object -ComObject WScript.Shell; [void]$ws.AppActivate(${chromePid})`,
    ], { stdio: 'ignore', timeout: 15000 })
    record.ok = true
  } catch (error) {
    record.ok = false
    record.error = String((error && error.message) || error)
  }
  record.after = await windowState()
  return record
}

/** rAF 双帧探针：只记录回调次数与第二帧可见性，不参与 rendered 判定。 */
async function installRafProbe() {
  return evaluate(browser, appSession, `
    (() => {
      const probe = { frames: 0, secondFrameVisible: null, startedAt: Date.now() }
      window.__P05_RAF_PROBE__ = probe
      let n = 0
      const tick = () => {
        n += 1
        probe.frames = n
        if (n === 2) probe.secondFrameVisible = !document.hidden
        if (n < 200) requestAnimationFrame(tick)
      }
      requestAnimationFrame(tick)
      return true
    })()
  `)
}

async function readRafProbe() {
  return evaluate(browser, appSession, `window.__P05_RAF_PROBE__ || null`)
}

async function readVisibility() {
  return evaluate(browser, appSession, `({ state: document.visibilityState, hidden: document.hidden })`)
}

/** 页面可交互状态：textarea 与发送按钮是否存在，是填字/点击的前置条件。 */
async function appReadiness() {
  return evaluate(browser, appSession, `
    (() => {
      const ta = document.querySelector('textarea')
      const sendBtn = [...document.querySelectorAll('button')].find((b) => b.textContent.trim() === '发送')
      return {
        readyState: document.readyState,
        hasTextarea: Boolean(ta),
        hasSendButton: Boolean(sendBtn),
        sendDisabled: sendBtn ? sendBtn.disabled : null,
        rootChildren: (document.querySelector('#root') || document.body).children.length,
        bodyText: (document.body.innerText || '').replace(/\\s+/g, ' ').trim().slice(0, 120),
        visibility: document.visibilityState,
        hidden: document.hidden,
      }
    })()
  `)
}

/**
 * 等 UI 真正可交互：Vite dev 首屏（模块按需编译）实测可达 60s+，
 * 早于 textarea/发送按钮出现就填字只会得到 no textarea/no send button。
 */
async function waitForAppReady(timeoutMs = CONFIG.appReadyTimeoutMs) {
  const started = Date.now()
  let state = await appReadiness()
  while (Date.now() - started < timeoutMs) {
    if (state && state.hasTextarea && state.hasSendButton) {
      return { state, waitedMs: Date.now() - started }
    }
    await sleep(500)
    state = await appReadiness()
  }
  await recordFailure('app_not_ready', { waitedMs: Date.now() - started, state })
  throw new Error(`timeout waiting app ready (${timeoutMs}ms): textarea=${state && state.hasTextarea} sendButton=${state && state.hasSendButton} readyState=${state && state.readyState}`)
}

/** 失败现场取证：DOM/可见性/窗口态/截图与失败本身绑同一轮。 */
async function recordFailure(kind, details) {
  const record = { kind, at: new Date().toISOString(), details }
  try {
    record.dom = await evaluate(browser, appSession, `
      [...document.querySelectorAll('[data-message-id],[data-turn-id]')].map((n) => {
        const attrs = {}
        for (const a of n.attributes) if (a.name.startsWith('data-')) attrs[a.name] = a.value
        const rect = n.getBoundingClientRect()
        return { attrs, text: (n.innerText || '').slice(0, 120), rect: { x: rect.x, y: rect.y, width: rect.width, height: rect.height } }
      })
    `)
  } catch (error) { record.domError = String(error.message || error) }
  try { record.visibility = await readVisibility() } catch (error) { record.visibilityError = String(error.message || error) }
  try { record.windowState = await windowState() } catch (error) { record.windowStateError = String(error.message || error) }
  try {
    const pngBytes = await capture(`failure-${kind}.png`)
    record.screenshot = { file: `failure-${kind}.png`, base64Bytes: pngBytes }
  } catch (error) { record.screenshotError = String(error.message || error) }
  write(`failure-${kind}.json`, record)
  return record
}

/** 填字后发送按钮可能短暂仍 disabled；限时重试，仍不可点则失败取证并抛出。 */
async function clickSendWhenEnabled(name, timeoutMs = 10000) {
  const started = Date.now()
  let last = null
  while (Date.now() - started < timeoutMs) {
    last = await clickSend()
    if (last && last.ok) return last
    await sleep(250)
  }
  await recordFailure(`send_${name}`, { waitedMs: Date.now() - started, last })
  throw new Error(`send failed: ${JSON.stringify(last)}`)
}

/**
 * 可选步骤链（默认关闭）：发送该场景文本后，按页面可见文本依次点击，
 * 用于复现“理财推荐 → 买入 → 选金额 → 确认 → 储蓄卡”这类卡片链路。
 * 只在显式 --steps 命中该场景时被调用；既有采集流程不经过这里。
 */
async function domSnapshot() {
  return evaluate(browser, appSession, `
    (() => {
      const text = (document.body && document.body.innerText) || ''
      return { nodes: document.querySelectorAll('*').length, textLength: text.length, textTail: text.slice(-160) }
    })()
  `)
}

/** 按可见文本找元素并点击：精确 > 包含，从最具体节点扩散到最近的可交互祖先（只认文本，不猜序号/金额）。 */
async function clickByText(target) {
  return evaluate(browser, appSession, `
    (() => {
      const target = ${JSON.stringify(target)}
      const norm = (s) => String(s == null ? '' : s).replace(/\\s+/g, ' ').trim()
      const visible = (el) => {
        const rect = el.getBoundingClientRect()
        if (rect.width <= 0 || rect.height <= 0) return false
        const style = getComputedStyle(el)
        return style.display !== 'none' && style.visibility !== 'hidden' && style.opacity !== '0'
      }
      const INTERACTIVE = 'button, a, [role="button"], [role="option"], summary, input[type="button"], input[type="submit"]'
      let best = null
      for (const el of [...document.querySelectorAll('body *')]) {
        if (!visible(el)) continue
        const text = norm(el.innerText || el.textContent)
        if (!text) continue
        const aria = norm(el.getAttribute('aria-label'))
        const exact = text === target || aria === target
        const contains = text.includes(target) || aria.includes(target)
        if (!exact && !contains) continue
        const btn = el.closest(INTERACTIVE)
        const node = btn || el
        const rank = exact ? 0 : 1
        const nodeText = norm(node.innerText || node.textContent)
        const score = [rank, btn ? 0 : 1, nodeText.length]
        if (!best || score[0] < best.score[0] ||
          (score[0] === best.score[0] && (score[1] < best.score[1] ||
            (score[1] === best.score[1] && score[2] < best.score[2])))) {
          best = {
            node, score, matchedText: nodeText.slice(0, 120),
            matchedBy: exact ? 'exact' : 'contains',
            interactive: Boolean(btn),
          }
        }
      }
      if (!best) {
        return { found: false, clicked: false, disabled: null, matchedText: null, tag: null, interactive: false, matchedBy: null, reason: 'no visible element matched', target }
      }
      const node = best.node
      const base = { found: true, clicked: false, disabled: Boolean(node.disabled), matchedText: best.matchedText, tag: node.tagName.toLowerCase(), interactive: best.interactive, matchedBy: best.matchedBy, reason: null, target }
      if (node.disabled) return { ...base, disabled: true, reason: 'disabled' }
      try {
        node.scrollIntoView({ block: 'center', inline: 'center' })
        node.click()
      } catch (error) {
        return { ...base, reason: 'click_error: ' + String(error && error.message ? error.message : error) }
      }
      return { ...base, clicked: true }
    })()
  `)
}

/** 逐步执行并落盘：找不到或点不动即停止，记录 stoppedAt；每步用 DOM 快照前后对比判断是否变化。 */
async function runPurchaseSteps(name) {
  const steps = CONFIG.stepChains.get(name)
  if (!steps || !steps.length) return null
  const startedAt = new Date().toISOString()
  const startedMs = Date.now()
  const records = []
  let stoppedAt = null
  for (const step of steps) {
    const before = await domSnapshot()
    const clickStartedMs = Date.now()
    const click = await clickByText(step.click)
    let after = before
    let changed = false
    if (click.clicked) {
      const waitStarted = Date.now()
      let changedAt = 0
      while (Date.now() - waitStarted < CONFIG.stepWaitMs) {
        await sleep(120)
        after = await domSnapshot()
        const differs = after.nodes !== before.nodes || after.textLength !== before.textLength || after.textTail !== before.textTail
        if (differs) {
          changed = true
          changedAt = Date.now()
        } else if (changed && Date.now() - changedAt >= 800) {
          // 点击已生效且页面稳定 800ms：等助手回复流式结束后再进入下一步，避免抢在选项卡渲染前点击。
          break
        }
      }
    }
    records.push({
      index: step.index,
      target: step.click,
      found: click.found,
      clicked: click.clicked,
      disabled: click.disabled,
      matchedBy: click.matchedBy,
      matchedText: click.matchedText,
      tag: click.tag,
      reason: click.reason,
      domBefore: before,
      domAfter: after,
      domChanged: changed,
      waitedMs: Date.now() - clickStartedMs,
    })
    if (!click.found) { stoppedAt = { index: step.index, target: step.click, reason: 'not-found' }; break }
    if (!click.clicked) { stoppedAt = { index: step.index, target: step.click, reason: click.reason || 'not-clicked' }; break }
  }
  return {
    configured: true,
    steps: records,
    completed: records.filter((r) => r.clicked).length,
    stoppedAt,
    rule: '按可见文本顺序点击；某步 found=false 或 clicked=false 即停止后续步骤并记录 stoppedAt',
    snapshotRule: 'domBefore/domAfter 比较节点数、可见文本长度与尾部；点击后 stepWaitMs 内轮询等待变化，并在变化后等页面稳定 800ms',
    stepWaitMs: CONFIG.stepWaitMs,
    startedAt,
    endedAt: new Date().toISOString(),
    durationMs: Date.now() - startedMs,
  }
}

/**
 * 按 `data-turn-id` 精确查节点（不回退 locator）。只记录事实；
 * 与 hook 的 `rendered` 分开：hook 的 rendered = painted && 节点存在，隐藏时无法区分“没画”和“没节点”。
 */
async function domProbe(turnIds) {
  const ids = turnIds.filter(Boolean)
  if (!ids.length) return []
  return evaluate(browser, appSession, `
    (${JSON.stringify(ids)}).map((turnId) => {
      const node = document.querySelector('[data-turn-id="' + turnId + '"]')
      if (!node) return { turnId, present: false }
      const rect = node.getBoundingClientRect()
      const style = getComputedStyle(node)
      return {
        turnId,
        present: true,
        text: (node.textContent || '').trim().slice(0, 80),
        rect: { x: rect.x, y: rect.y, width: rect.width, height: rect.height },
        hasSize: rect.width > 0 && rect.height > 0,
        display: style.display,
        visibility: style.visibility,
        opacity: style.opacity,
      }
    })
  `)
}

async function readVisible() {
  return evaluate(browser, appSession, `
    (() => ({
      visibilityState: document.visibilityState,
      hidden: document.hidden,
      raw: (window.__P05_UI_TIMELINE__ || []),
      nodes: [...document.querySelectorAll('[data-message-id]')].map((n) => {
        const attrs = {}
        for (const a of n.attributes) if (a.name.startsWith('data-')) attrs[a.name] = a.value
        return { attrs, text: n.innerText.slice(0, 160) }
      }),
    }))()
  `)
}

/** 一个可见场景：填字 → 点发送 → 等 ui_render 落盘 → 读 UI/网络/服务端/平台 → 截图 → 落盘。 */
async function runScenario({ name, text }) {
  const scenarioStartedAt = new Date().toISOString()
  const startedMs = Date.now()
  phase = `scenario:${name}`
  network.reset()
  await browser.send('Target.activateTarget', { targetId: appTarget.targetId })
  await sleep(300)
  const appReady = await waitForAppReady()
  const baseline = await timelineLength()
  const filled = await fill(text)
  if (!filled || !filled.ok) {
    await recordFailure(`fill_${name}`, { text, filled, appReady })
    throw new Error(`fill failed: ${JSON.stringify(filled)}`)
  }
  // 可见页场景逐个再置前一次：防止运行中被其他窗口遮挡后 document.hidden 变 true。
  if (CONFIG.windowForeground) {
    await foregroundWindow()
    await sleep(200)
  }
  await sleep(300)
  const visibilityAtSend = await readVisibility()
  const windowStateAtSend = await windowState()
  await installRafProbe()
  // 指标：发出前快照（与下一行的发送紧邻，时间窗只覆盖本场景）。
  const metricsBefore = await scrapeMetrics()
  const sent = await clickSendWhenEnabled(name)
  const delta = await waitForRender(baseline)
  await sleep(700)
  // 可选步骤链：卡片已渲染后再按文本点击；未配置 --steps 时返回 null，后续采集逐行不变。
  const purchaseSteps = await runPurchaseSteps(name)
  const state = await readVisible()
  const rafProbe = await readRafProbe()
  const windowStateAtRead = await windowState()
  const renderTurnIds = delta.filter((r) => r.layer === 'ui_render' && r.turnId).map((r) => r.turnId)
  const domProbeRecords = await domProbe(renderTurnIds)
  const records = state.raw.slice(baseline)
  const routing = routingReport(network.snapshot())
  const sse = sseReport(network.snapshot(), routing)
  const matchedReq = routing.matchedRequests.at(-1) || null
  const cdpSse = matchedReq ? network.snapshot().sse.filter((e) => e.requestId === matchedReq.requestId) : []
  const frames = await captureSameRequest(matchedReq ? matchedReq.requestId : null, name, cdpSse)
  const shotPng = await captureSafe(`scenario-${name}.png`)
  const layers = await collectLayers(records)
  // 指标：收尾后快照，与发出前快照求差；归属为场景时间窗，不是 requestId 标签归属。
  const metricsLocal = metricsDelta(metricsBefore, await scrapeMetricsAfterSettle())
  const platform = await queryPlatform(records)
  const services = listenerSnapshot([...exclusivePorts, ...servicePorts])
  const analysis = analyzeRecords(records)
  const layerStates = scenarioLayerStates(layers.results, records)
  const verdict = verdictOf(layerStates)
  const out = {
    scenario: name,
    status: routing.verified ? 'COLLECTED' : 'ROUTING_MISMATCH',
    source: 'p05-sse-window-driver.mjs（headful Chrome + CDP）',
    appUrl: CONFIG.appUrl,
    chatPath: CONFIG.chatPath,
    executionId: CONFIG.executionId,
    serverTargetCount: layers.results.length,
    serverTargetNote: layers.results.length === 1
      ? null
      : '多请求场景按 serverEvidence.results[].layers 逐条读取；零请求保留缺源状态',
    startedAt: scenarioStartedAt,
    endedAt: new Date().toISOString(),
    durationMs: Date.now() - startedMs,
    appReady,
    fill: filled,
    send: sent,
    visibilityState: state.visibilityState,
    hidden: state.hidden,
    visibilityAtSend,
    visibilityAtRead: { state: state.visibilityState, hidden: state.hidden },
    visibilityLog: await evaluate(browser, appSession, `window.__P05_VIS__ || null`),
    windowStateAtSend,
    windowStateAtRead,
    rafProbe,
    domProbe: domProbeRecords,
    baselineRecordCount: baseline,
    routing,
    sse,
    requestBinding: bindScenarioEvidence({ scenario: name, routing, records, frames }),
    ui: {
      records,
      rawSnapshotRecordCount: state.raw.length,
      nodes: state.nodes,
    },
    grouping: analysis,
    layers: layerStates,
    verdict,
    serverEvidence: layers,
    platformQuery: platform,
    metricsLocal,
    services,
    screenshot: shotPng,
    ...(purchaseSteps ? { purchaseSteps } : {}),
  }
  write(`scenario-${name}.json`, out)
  rememberIdentity(records, name)
  summary.scenarios[name] = {
    status: out.status,
    startedAt: out.startedAt,
    endedAt: out.endedAt,
    durationMs: out.durationMs,
    appReadyWaitMs: appReady.waitedMs,
    recordCount: records.length,
    groupCount: analysis.groupCount,
    missingIdentityCount: analysis.missingIdentityCount,
    duplicateCount: analysis.groups.reduce((sum, g) => sum + g.duplicateCount, 0),
    crossLayerSameSeqCount: analysis.groups.reduce((sum, g) => sum + g.crossLayerSameSeq.length, 0),
    routingVerified: routing.verified,
    routeStatus: routing.status,
    routeContentType: routing.contentType,
    sseEventCount: sse.eventCount,
    verdictOverall: verdict.overall,
    perRequestLayers: verdict.perRequestLayers,
    missingLayers: verdict.missingLayers,
    screenshotBytes: shotPng.base64Bytes,
    requestBindingStatus: out.requestBinding.sameRequest.status,
    frameStatus: frames.status,
    frameSha256: frames.sha256,
    frameBytes: frames.bytes,
    attemptIdInFrames: frames.presence ? frames.presence.attempt_id : null,
    metricsLocalStatus: metricsLocal.status,
  }
  summary.scenarios[name].visibilityAtSend = visibilityAtSend.state
  summary.scenarios[name].visibilityAtRead = state.visibilityState
  summary.scenarios[name].windowStateAtSend = windowStateAtSend.state
  summary.scenarios[name].rafFrames = rafProbe ? rafProbe.frames : null
  summary.scenarios[name].rafSecondFrameVisible = rafProbe ? rafProbe.secondFrameVisible : null
  summary.scenarios[name].paintEvidence = records.filter((r) => r.layer === 'ui_render').map((r) => r.paintEvidence)
  summary.scenarios[name].domProbe = domProbeRecords
  if (purchaseSteps) {
    summary.scenarios[name].purchaseSteps = {
      configured: true,
      executed: purchaseSteps.steps.length,
      completed: purchaseSteps.completed,
      stoppedAt: purchaseSteps.stoppedAt,
    }
  }
  console.log(`[scenario] ${name} status=${out.status} ready=${appReady.waitedMs}ms records=${records.length} groups=${analysis.groupCount} route=${routing.status}/${routing.verified} sse=${sse.eventCount} missing=${verdict.missingLayers.length} png=${shotPng.base64Bytes}B vis=${visibilityAtSend.state} win=${windowStateAtSend.state} raf=${rafProbe ? rafProbe.frames : 'n/a'} painted=${JSON.stringify(summary.scenarios[name].paintEvidence)} metrics=${metricsLocal.status}`)
  return out
}

/** 隐藏页场景：新建并激活空白标签让应用标签进 hidden，再发送；不伪造 visibilityState。 */
async function runHiddenScenario({ name, text }) {
  const scenarioStartedAt = new Date().toISOString()
  const startedMs = Date.now()
  phase = `scenario:${name}`
  network.reset()
  await browser.send('Target.activateTarget', { targetId: appTarget.targetId })
  await sleep(300)
  const appReady = await waitForAppReady()
  const baseline = await timelineLength()
  const filled = await fill(text)
  if (!filled || !filled.ok) {
    await recordFailure(`fill_${name}`, { text, filled, appReady })
    throw new Error(`fill failed: ${JSON.stringify(filled)}`)
  }
  await sleep(300)
  const { targetId: blankTarget } = await browser.send('Target.createTarget', { url: 'about:blank', background: true })
  await browser.send('Target.activateTarget', { targetId: blankTarget })
  await sleep(400)
  const visibilityAtSend = await evaluate(browser, appSession, `({ state: document.visibilityState, hidden: document.hidden })`)
  const windowStateAtSend = await windowState()
  await installRafProbe()
  // 指标：发出前快照（负控同样按时间窗取差值，不因走 chat 引导而跳过）。
  const metricsBefore = await scrapeMetrics()
  const sent = await clickSendWhenEnabled(name)
  await waitForRender(baseline, CONFIG.renderTimeoutMs)
  await sleep(700)
  const records = await evaluate(browser, appSession, `(window.__P05_UI_TIMELINE__ || []).slice(${baseline})`)
  const visibilityLog = await evaluate(browser, appSession, `window.__P05_VIS__`)
  const rafProbe = await readRafProbe()
  const windowStateAtRead = await windowState()
  const renderTurnIds = records.filter((r) => r.layer === 'ui_render' && r.turnId).map((r) => r.turnId)
  const domProbeRecords = await domProbe(renderTurnIds)
  const visibilityAtRead = await evaluate(browser, appSession, `({ state: document.visibilityState, hidden: document.hidden })`)
  const nodes = await evaluate(browser, appSession, `
    [...document.querySelectorAll('[data-message-id]')].map((n) => {
      const attrs = {}
      for (const a of n.attributes) if (a.name.startsWith('data-')) attrs[a.name] = a.value
      return { attrs, text: n.innerText.slice(0, 160) }
    })
  `)
  const routing = routingReport(network.snapshot())
  const sse = sseReport(network.snapshot(), routing)
  const matchedReq = routing.matchedRequests.at(-1) || null
  const cdpSse = matchedReq ? network.snapshot().sse.filter((e) => e.requestId === matchedReq.requestId) : []
  const frames = await captureSameRequest(matchedReq ? matchedReq.requestId : null, name, cdpSse)
  const shotPng = await captureSafe(`scenario-${name}.png`)
  const layers = await collectLayers(records)
  // 指标：收尾后快照，与发出前快照求差；归属为场景时间窗，不是 requestId 标签归属。
  const metricsLocal = metricsDelta(metricsBefore, await scrapeMetricsAfterSettle())
  const platform = await queryPlatform(records)
  const services = listenerSnapshot([...exclusivePorts, ...servicePorts])
  const analysis = analyzeRecords(records)
  const layerStates = scenarioLayerStates(layers.results, records)
  const verdict = verdictOf(layerStates)
  const out = {
    scenario: name,
    status: routing.verified ? 'COLLECTED' : 'ROUTING_MISMATCH',
    source: 'p05-sse-window-driver.mjs（headful Chrome + CDP，activateTarget 切后台）',
    appUrl: CONFIG.appUrl,
    chatPath: CONFIG.chatPath,
    executionId: CONFIG.executionId,
    serverTargetCount: layers.results.length,
    startedAt: scenarioStartedAt,
    endedAt: new Date().toISOString(),
    durationMs: Date.now() - startedMs,
    appReady,
    baselineRecordCount: baseline,
    fill: filled,
    send: sent,
    visibilityAtSend,
    visibilityAtRead,
    visibilityLog,
    windowStateAtSend,
    windowStateAtRead,
    rafProbe,
    domProbe: domProbeRecords,
    routing,
    sse,
    requestBinding: bindScenarioEvidence({ scenario: name, routing, records, frames }),
    ui: { records, nodes },
    grouping: analysis,
    layers: layerStates,
    verdict,
    serverEvidence: layers,
    platformQuery: platform,
    metricsLocal,
    services,
    screenshot: shotPng,
  }
  write(`scenario-${name}.json`, out)
  rememberIdentity(records, name)
  summary.scenarios[name] = {
    status: out.status,
    startedAt: out.startedAt,
    endedAt: out.endedAt,
    durationMs: out.durationMs,
    appReadyWaitMs: appReady.waitedMs,
    visibilityAtSend: visibilityAtSend.state,
    visibilityAtRead: visibilityAtRead.state,
    windowStateAtSend: windowStateAtSend.state,
    rafFrames: rafProbe ? rafProbe.frames : null,
    rafSecondFrameVisible: rafProbe ? rafProbe.secondFrameVisible : null,
    paintEvidence: records.filter((r) => r.layer === 'ui_render').map((r) => r.paintEvidence),
    domProbe: domProbeRecords,
    recordCount: records.length,
    groupCount: analysis.groupCount,
    missingIdentityCount: analysis.missingIdentityCount,
    duplicateCount: analysis.groups.reduce((sum, g) => sum + g.duplicateCount, 0),
    crossLayerSameSeqCount: analysis.groups.reduce((sum, g) => sum + g.crossLayerSameSeq.length, 0),
    routingVerified: routing.verified,
    routeStatus: routing.status,
    routeContentType: routing.contentType,
    sseEventCount: sse.eventCount,
    verdictOverall: verdict.overall,
    perRequestLayers: verdict.perRequestLayers,
    missingLayers: verdict.missingLayers,
    screenshotBytes: shotPng.base64Bytes,
    requestBindingStatus: out.requestBinding.sameRequest.status,
    frameStatus: frames.status,
    frameSha256: frames.sha256,
    frameBytes: frames.bytes,
    attemptIdInFrames: frames.presence ? frames.presence.attempt_id : null,
    metricsLocalStatus: metricsLocal.status,
  }
  console.log(`[scenario] ${name} status=${out.status} records=${records.length} groups=${analysis.groupCount} vis=${visibilityAtSend.state} route=${routing.status}/${routing.verified} sse=${sse.eventCount} missing=${verdict.missingLayers.length} png=${shotPng.base64Bytes}B metrics=${metricsLocal.status}`)
  return out
}

// ---- 中断/异常也必须回收自有资源（业务服务一律不动）----
process.on('SIGINT', () => { hardCleanup('SIGINT'); process.exit(130) })
process.on('SIGTERM', () => { hardCleanup('SIGTERM'); process.exit(143) })
process.on('uncaughtException', (error) => {
  writeFailure(`uncaught:${phase}`, error)
  hardCleanup('uncaughtException')
  process.exit(1)
})
process.on('unhandledRejection', (error) => {
  writeFailure(`unhandledRejection:${phase}`, error)
  hardCleanup('unhandledRejection')
  process.exit(1)
})

let exitCode = 0
let failure = null
let preflight = null
let ownership = null
let runStartedAt = null

try {
  // 调试口独占：被占即拒绝，避免误连他人 CDP 端点。
  phase = 'preflight'
  preflight = listenerSnapshot([...exclusivePorts, ...servicePorts])
  const debugOwners = preflight.listeners.filter((l) => l.port === CONFIG.debugPort)
  if (debugOwners.length) {
    writeFailure('preflight', new Error(`调试口 ${CONFIG.debugPort} 已被占用，拒绝启动以免误连他人端点`), { owners: debugOwners })
    process.exit(3)
  }

  phase = 'spawn'
  runStartedAt = new Date().toISOString()
  PROFILE = fs.mkdtempSync(path.join(os.tmpdir(), 'p05-sse-chrome-'))
  const chrome = spawn(CONFIG.chrome, [
    `--remote-debugging-port=${CONFIG.debugPort}`,
    '--remote-allow-origins=*',
    `--user-data-dir=${PROFILE}`,
    '--no-first-run', '--no-default-browser-check',
    '--window-size=430,900', '--window-position=40,40',
    CONFIG.appUrl,
  ], { detached: true, stdio: 'ignore' })
  chrome.unref()
  chromePid = chrome.pid

  phase = 'connect'
  const version = await fetchJson(`http://127.0.0.1:${CONFIG.debugPort}/json/version`)
  // 端口归属核验：Chrome 刚起时 netstat/CIM 可能短暂查不到监听者，轮询到达再判。
  let owner = null
  let chain = []
  for (let i = 0; i < 10 && !owner; i += 1) {
    owner = listenerSnapshot([CONFIG.debugPort]).listeners[0] || null
    if (!owner) await sleep(400)
  }
  chain = owner ? processChain(owner.pid) : []
  ownershipVerified = Boolean(owner && (owner.pid === chromePid || chain.some((p) => p.pid === chromePid)))
  ownership = {
    debugPort: CONFIG.debugPort,
    spawnedChromePid: chromePid,
    portOwnerPid: owner ? owner.pid : null,
    portOwnerName: owner ? owner.processName : null,
    ownerChain: chain,
    verified: ownershipVerified,
    rule: '端口占用者必须是本次 spawn 的 chrome pid 或其后代；未核归属不执行 Browser.close',
    cdpBrowserWebSocket: version.webSocketDebuggerUrl,
  }
  if (!ownershipVerified) {
    throw new Error(`调试口 ${CONFIG.debugPort} 的占用者不是本次 spawn 的 Chrome，拒绝连接/关闭`)
  }

  browser = await CDP.open(version.webSocketDebuggerUrl)

  phase = 'app-target'
  for (let i = 0; i < 60 && !appTarget; i += 1) {
    const { targetInfos } = await browser.send('Target.getTargets')
    appTarget = targetInfos.find((t) => t.type === 'page' && t.url.startsWith(CONFIG.appUrl))
    if (!appTarget) await sleep(200)
  }
  if (!appTarget) throw new Error(`app target not found: ${CONFIG.appUrl}`)
  const { sessionId } = await browser.send('Target.attachToTarget', {
    targetId: appTarget.targetId, flatten: true,
  })
  appSession = sessionId
  await browser.send('Runtime.enable', {}, appSession)
  await browser.send('Page.enable', {}, appSession)
  await browser.send('Network.enable', {}, appSession)

  const onSession = (handler) => (params, eventSession) => {
    if (eventSession === appSession) handler(params)
  }
  browser.on('Network.requestWillBeSent', onSession((p) => {
    network.requests.push({
      requestId: p.requestId,
      url: p.request && p.request.url,
      method: p.request && p.request.method,
      type: p.type,
      at: new Date().toISOString(),
    })
  }))
  browser.on('Network.responseReceived', onSession((p) => {
    network.responses.push({
      requestId: p.requestId,
      url: p.response && p.response.url,
      status: p.response && p.response.status,
      mimeType: p.response && p.response.mimeType,
      contentType: headerOf(p.response && p.response.headers, 'content-type'),
      at: new Date().toISOString(),
    })
  }))
  browser.on('Network.eventSourceMessageReceived', onSession((p) => {
    network.sse.push({
      requestId: p.requestId,
      eventName: p.eventName ?? null,
      dataExcerpt: String(p.data ?? '').slice(0, 200),
      data: String(p.data ?? ''),
      dataBytes: Buffer.byteLength(String(p.data ?? '')),
      at: new Date().toISOString(),
    })
  }))
  browser.on('Network.loadingFinished', onSession((p) => {
    network.finished.push({ requestId: p.requestId, at: new Date().toISOString() })
  }))
  browser.on('Network.loadingFailed', onSession((p) => {
    network.failed.push({
      requestId: p.requestId, errorText: p.errorText, canceled: p.canceled, at: new Date().toISOString(),
    })
  }))
  network.snapshot = function snapshot() {
    return {
      startedAt: this.startedAt,
      requests: this.requests,
      responses: this.responses,
      sse: this.sse,
      finished: this.finished,
      failed: this.failed,
    }
  }

  phase = 'textarea'
  for (let i = 0; i < 60; i += 1) {
    const ready = await evaluate(browser, appSession, `Boolean(document.querySelector('textarea'))`)
    if (ready) break
    await sleep(200)
  }

  await evaluate(browser, appSession, `
    (() => {
      window.__P05_VIS__ = [{ at: Date.now(), state: document.visibilityState }]
      document.addEventListener('visibilitychange', () => {
        window.__P05_VIS__.push({ at: Date.now(), state: document.visibilityState })
      })
      return true
    })()
  `)

  phase = 'foreground'
  foregroundRecord = await foregroundWindow()
  console.log(`[window] foreground attempted=${foregroundRecord.attempted} ok=${foregroundRecord.ok} before=${foregroundRecord.before.state} after=${foregroundRecord.after ? foregroundRecord.after.state : 'n/a'}`)

  for (const scenario of CONFIG.scenario) {
    await runScenario(scenario)
  }
  for (const hidden of CONFIG.hiddenScenario) {
    await runHiddenScenario(hidden)
  }
} catch (error) {
  failure = {
    at: new Date().toISOString(),
    phase,
    message: String((error && error.message) || error),
    stack: (error && error.stack) || null,
  }
  writeFailure(phase, error, { failure })
  exitCode = 1
}

const cleanupResult = await cleanup(failure ? 'failure' : 'success')

if (failure) {
  writeFailure(failure.phase, { message: failure.message, stack: failure.stack }, {
    failure,
    cleanup: cleanupResult,
    preflight,
    ownership,
    completedScenarios: Object.keys(summary.scenarios),
    artifactsDir: CONFIG.artifactsDir,
  })
} else {
  write('driver-summary.json', {
    driver: 'p05-sse-window-driver.mjs',
    dryRun: false,
    executionId: CONFIG.executionId,
    appUrl: CONFIG.appUrl,
    chatPath: CONFIG.chatPath,
    platformUrl: CONFIG.platformUrl,
    platformSessionUrlTemplate: `${CONFIG.platformUrl}${CONFIG.platformSessionPath}`,
    evidenceDir: CONFIG.evidenceDir,
    artifactsBaseDir: CONFIG.artifactsBaseDir,
    artifactsDir: CONFIG.artifactsDir,
    debugPort: CONFIG.debugPort,
    exclusivePorts,
    servicePorts,
    chromePid,
    profile: PROFILE,
    startedAt: runStartedAt,
    endedAt: new Date().toISOString(),
    preflight,
    ownership,
    windowForeground: CONFIG.windowForeground,
    foreground: foregroundRecord,
    scenarios: summary.scenarios,
    identityReuse: summary.identityReuse,
    ownershipAtEnd: listenerSnapshot([...exclusivePorts, ...servicePorts]),
    overall: {
      verdict: 'UNDECIDED',
      pAllowed: false,
      note: '逐层缺源照实报；是否 PASS 由求值器/验收结论给出，驱动不预许 PASS',
    },
    cleanup: {
      ...cleanupResult,
      note: '驱动只回收自己的 Chrome 与临时 profile；不停止任何业务服务，服务回收交给窗口脚本。',
      servicesStopped: false,
    },
  })
  console.log(JSON.stringify({
    executionId: CONFIG.executionId,
    artifactsDir: CONFIG.artifactsDir,
    scenarios: Object.keys(summary.scenarios),
    cleanup: { chromeStillAlive: cleanupResult.chromeStillAlive, profileRemoved: cleanupResult.profile.removed },
  }, null, 2))
}

process.exit(exitCode)
