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
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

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
  evidenceWaitMs: 3000,
  platformTimeoutMs: 5000,
  cdpTimeoutMs: 30000,
  scenarios: FIXED_CANDIDATES.map((c) => `${c.name}=${c.text}`).join(';;'),
  hiddenText: FIXED_CANDIDATES[0].text,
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
  evidenceWaitMs: 'P05_EVIDENCE_WAIT_MS',
  platformTimeoutMs: 'P05_PLATFORM_TIMEOUT_MS',
  cdpTimeoutMs: 'P05_CDP_TIMEOUT_MS',
  evidenceDir: 'P05_EVIDENCE_DIR',
  artifactsDir: 'P05_ARTIFACTS_DIR',
  executionId: 'P05_EXECUTION_ID',
  servicePorts: 'P05_SERVICE_PORTS',
  scenarios: 'P05_SCENARIOS',
  hiddenText: 'P05_HIDDEN_TEXT',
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
  '--evidence-wait-ms': 'evidenceWaitMs',
  '--platform-timeout-ms': 'platformTimeoutMs',
  '--cdp-timeout-ms': 'cdpTimeoutMs',
  '--service-ports': 'servicePorts',
  '--hidden-text': 'hiddenText',
  '--probe-evidence': 'probeEvidence',
  '--pwsh': 'pwsh',
  '--scenario': 'scenario',
}

const BOOL_ARGS = new Set(['--dry-run'])

function parseArgs(argv) {
  const out = { positional: [], scenario: [] }
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i]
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
  evidenceWaitMs: Number(pick('evidenceWaitMs', DEFAULTS.evidenceWaitMs)),
  platformTimeoutMs: Number(pick('platformTimeoutMs', DEFAULTS.platformTimeoutMs)),
  cdpTimeoutMs: Number(pick('cdpTimeoutMs', DEFAULTS.cdpTimeoutMs)),
  hiddenText: pick('hiddenText', DEFAULTS.hiddenText),
  pwsh: pick('pwsh', DEFAULTS.pwsh),
  scenario: [],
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

const LOCK = path.join(CONFIG.run, '.p05-sse-driver.lock')
const CLAIM = path.join(CONFIG.artifactsDir, '.execution-claim')

/** 与 Java 侧 P05EvidenceJournal.safe 同规则：非 [A-Za-z0-9._-] 一律替换为 _。 */
const safeName = (value) => String(value).replace(/[^A-Za-z0-9._-]/g, '_')
const EVIDENCE_FILES = ['timeline.json', 'root-terminal.json', 'settlement-unavailable.json', 'transport-failure.json']

/** 只读端口归属摘录：不启停任何进程，仅查询当前监听者。 */
function listenerSnapshot(ports) {
  if (!ports.length) return { checkedAt: new Date().toISOString(), ports: [], listeners: [], error: 'no ports' }
  const cmd = [
    `Get-NetTCPConnection -LocalPort ${ports.join(',')} -State Listen -ErrorAction SilentlyContinue |`,
    'ForEach-Object {',
    '  $p = Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue;',
    "  '{0}|{1}|{2}|{3}' -f $_.LocalPort, $_.OwningProcess, $p.ProcessName, $p.StartTime",
    '}',
  ].join(' ') + '; exit 0'
  try {
    const raw = execFileSync(CONFIG.pwsh, ['-NoProfile', '-Command', cmd], {
      encoding: 'utf8', timeout: 20000,
    })
    const listeners = raw.split(/\r?\n/).map((line) => line.trim()).filter(Boolean).map((line) => {
      const [port, pid, name, started] = line.split('|')
      return { port: Number(port), pid: Number(pid), processName: name, started: started || null }
    })
    return { checkedAt: new Date().toISOString(), ports, listeners, error: null }
  } catch (error) {
    return {
      checkedAt: new Date().toISOString(), ports, listeners: [], error: String(error.message || error),
    }
  }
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
    evidenceLayout: '<evidenceDir>/<session_id>/<request_id>/{timeline,root-terminal,settlement-unavailable,transport-failure}.json',
    expectedOutputs: CONFIG.scenario.flatMap((s) => [
      path.join(CONFIG.artifactsDir, `scenario-${s.name}.json`),
      path.join(CONFIG.artifactsDir, `scenario-${s.name}.png`),
    ]).concat([
      path.join(CONFIG.artifactsDir, 'scenario-hidden.json'),
      path.join(CONFIG.artifactsDir, 'scenario-hidden.png'),
      path.join(CONFIG.artifactsDir, 'driver-summary.json'),
      path.join(CONFIG.artifactsDir, 'driver-failure.json（仅失败时）'),
    ]),
    scenarios: CONFIG.scenario,
    scenarioSource,
    fixedCandidates: FIXED_CANDIDATES,
    fixedCandidateNote: '真实窗口只跑只读场景；候选表在驱动内冻结，不接受临时扩写。',
    hiddenScenario: true,
    hiddenText: CONFIG.hiddenText,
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
  const notRun = Object.entries(layers)
    .filter(([, v]) => v.status === 'NOT_RUN')
    .map(([k, v]) => ({ layer: k, status: v.status, class: v.class, reason: v.reason || null }))
  const missing = Object.entries(layers)
    .filter(([, v]) => v.status !== 'FOUND' && v.status !== 'NOT_RUN')
    .map(([k, v]) => ({ layer: k, status: v.status, class: v.class, reason: v.reason || null }))
  return {
    overall: 'UNDECIDED',
    pAllowed: false,
    foundLayers: found,
    notRunLayers: notRun,
    missingLayers: missing,
    note: '驱动只出逐层状态；整体判定与是否放行由求值器/验收结论给出，驱动内不预许 PASS',
  }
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
    const layers = layerStatesFor(files, records)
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
  const baseline = await timelineLength()
  const filled = await fill(text)
  await sleep(300)
  const sent = await clickSend()
  const delta = await waitForRender(baseline)
  await sleep(700)
  const state = await readVisible()
  const records = state.raw.slice(baseline)
  const routing = routingReport(network.snapshot())
  const sse = sseReport(network.snapshot(), routing)
  const pngBytes = await capture(`scenario-${name}.png`)
  const layers = await collectLayers(records)
  const platform = await queryPlatform(records)
  const services = listenerSnapshot([...exclusivePorts, ...servicePorts])
  const analysis = analyzeRecords(records)
  const layerStates = layers.results.length === 1
    ? layers.results[0].layers
    : layerStatesFor({}, records)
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
      : '本场景找到多个 session/request 证据目录，逐层判定按最保守处理（不合并冒充单目标）',
    startedAt: scenarioStartedAt,
    endedAt: new Date().toISOString(),
    durationMs: Date.now() - startedMs,
    fill: filled,
    send: sent,
    visibilityState: state.visibilityState,
    hidden: state.hidden,
    baselineRecordCount: baseline,
    routing,
    sse,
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
    services,
    screenshot: { file: `scenario-${name}.png`, base64Bytes: pngBytes },
  }
  write(`scenario-${name}.json`, out)
  rememberIdentity(records, name)
  summary.scenarios[name] = {
    status: out.status,
    startedAt: out.startedAt,
    endedAt: out.endedAt,
    durationMs: out.durationMs,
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
    missingLayers: verdict.missingLayers,
    screenshotBytes: pngBytes,
  }
  console.log(`[scenario] ${name} status=${out.status} records=${records.length} groups=${analysis.groupCount} route=${routing.status}/${routing.verified} sse=${sse.eventCount} missing=${verdict.missingLayers.length} png=${pngBytes}B`)
  return out
}

/** 隐藏页场景：新建并激活空白标签让应用标签进 hidden，再发送；不伪造 visibilityState。 */
async function runHiddenScenario(text) {
  const scenarioStartedAt = new Date().toISOString()
  const startedMs = Date.now()
  phase = 'scenario:hidden'
  network.reset()
  await browser.send('Target.activateTarget', { targetId: appTarget.targetId })
  await sleep(300)
  const baseline = await timelineLength()
  const filled = await fill(text)
  await sleep(300)
  const { targetId: blankTarget } = await browser.send('Target.createTarget', { url: 'about:blank', background: true })
  await browser.send('Target.activateTarget', { targetId: blankTarget })
  await sleep(400)
  const visibilityAtSend = await evaluate(browser, appSession, `({ state: document.visibilityState, hidden: document.hidden })`)
  const sent = await clickSend()
  await waitForRender(baseline, CONFIG.renderTimeoutMs)
  await sleep(700)
  const records = await evaluate(browser, appSession, `(window.__P05_UI_TIMELINE__ || []).slice(${baseline})`)
  const visibilityLog = await evaluate(browser, appSession, `window.__P05_VIS__`)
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
  const pngBytes = await capture('scenario-hidden.png')
  const layers = await collectLayers(records)
  const platform = await queryPlatform(records)
  const services = listenerSnapshot([...exclusivePorts, ...servicePorts])
  const analysis = analyzeRecords(records)
  const layerStates = layers.results.length === 1
    ? layers.results[0].layers
    : layerStatesFor({}, records)
  const verdict = verdictOf(layerStates)
  const out = {
    scenario: 'hidden',
    status: routing.verified ? 'COLLECTED' : 'ROUTING_MISMATCH',
    source: 'p05-sse-window-driver.mjs（headful Chrome + CDP，activateTarget 切后台）',
    appUrl: CONFIG.appUrl,
    chatPath: CONFIG.chatPath,
    executionId: CONFIG.executionId,
    serverTargetCount: layers.results.length,
    startedAt: scenarioStartedAt,
    endedAt: new Date().toISOString(),
    durationMs: Date.now() - startedMs,
    baselineRecordCount: baseline,
    fill: filled,
    send: sent,
    visibilityAtSend,
    visibilityAtRead,
    visibilityLog,
    routing,
    sse,
    ui: { records, nodes },
    grouping: analysis,
    layers: layerStates,
    verdict,
    serverEvidence: layers,
    platformQuery: platform,
    services,
    screenshot: { file: 'scenario-hidden.png', base64Bytes: pngBytes },
  }
  write('scenario-hidden.json', out)
  rememberIdentity(records, 'hidden')
  summary.scenarios.hidden = {
    status: out.status,
    startedAt: out.startedAt,
    endedAt: out.endedAt,
    durationMs: out.durationMs,
    visibilityAtSend: visibilityAtSend.state,
    visibilityAtRead: visibilityAtRead.state,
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
    missingLayers: verdict.missingLayers,
    screenshotBytes: pngBytes,
  }
  console.log(`[scenario] hidden status=${out.status} records=${records.length} groups=${analysis.groupCount} vis=${visibilityAtSend.state} route=${routing.status}/${routing.verified} sse=${sse.eventCount} missing=${verdict.missingLayers.length} png=${pngBytes}B`)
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
  const owner = listenerSnapshot([CONFIG.debugPort]).listeners[0] || null
  const chain = owner ? processChain(owner.pid) : []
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

  for (const scenario of CONFIG.scenario) {
    await runScenario(scenario)
  }
  await runHiddenScenario(CONFIG.hiddenText)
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
