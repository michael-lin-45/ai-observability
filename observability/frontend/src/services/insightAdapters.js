/**
 * insightAdapters — AI 洞察页字段映射 / 归一 / 工具函数
 *
 * 集中维护，避免各 TAB 散落重复逻辑（docs/system_design.md §8 共享知识）：
 *   - isEmpty:            空判定（null/undefined/空数组/纯空对象）
 *   - toFunnelChartData:  stages → [{name, value}]（兼容后端 {stage,count}）
 *   - toInvocationRows:   归一 InvocationRecord（兼容 VO callCount 等字段）
 *   - safeRate:           安全除法（分母 0 → 0）
 *   - splitByProvenance:  按 seed/live 拆分调用明细（DEMO 隔离 · AIINS-P0-03）
 *   - summarizeInvocations: 调用明细汇总（无数据时 errorRate=null，不写成 0%）
 *   - formatThousands:    确定性千分位格式化（避免 locale 差异）
 */

/**
 * 空判定：真实 fetch 失败后回退 mock 的依据。
 * - null / undefined → 空
 * - 空数组 → 空
 * - 纯对象：所有值均为 null/空串/空数组 → 视为空（后端返回空壳）
 * @param {*} value
 * @returns {boolean}
 */
export function isEmpty(value) {
  if (value == null) return true;
  if (Array.isArray(value)) return value.length === 0;
  if (typeof value === 'object') {
    const keys = Object.keys(value);
    if (keys.length === 0) return true;
    return keys.every((k) => {
      const v = value[k];
      return v == null || v === '' || (Array.isArray(v) && v.length === 0);
    });
  }
  return false;
}

/**
 * 漏斗 stages → FunnelChart 期望的 {name, value}。
 * 兼容后端两种字段命名：{name, value} 或 {stage, count}（见 Q5）。
 * 缺失字段以 undefined 填充，FunnelChart 空值守卫会降级 Empty。
 *
 * @param {Array<{name?:string,stage?:string,value?:number,count?:number}>} stages
 * @returns {Array<{name:string,value:number,reason?:string}>}
 */
export function toFunnelChartData(stages) {
  if (!Array.isArray(stages)) return [];
  return stages.map((s) => ({
    name: s.name != null ? s.name : (s.stage != null ? s.stage : '—'),
    value: s.value != null ? s.value : (s.count != null ? s.count : 0),
    reason: s.reason,
  }));
}

/**
 * 归一外部调用记录为表格行（扁平命名）。
 * 兼容后端 InvocationRecord VO 字段（callCount/successCount/failCount/avgDurationMs/...）。
 *
 * @param {Array} records
 * @returns {Array<{category,name,calls,success,failed,avgLatencyMs,p95LatencyMs,errorRate,typicalError}>}
 */
export function toInvocationRows(records) {
  if (!Array.isArray(records)) return [];
  return records.map((r) => ({
    category: r.category,
    name: r.name,
    calls: r.calls != null ? r.calls : (r.callCount != null ? r.callCount : 0),
    success: r.success != null ? r.success : (r.successCount != null ? r.successCount : 0),
    failed: r.failed != null ? r.failed : (r.failCount != null ? r.failCount : 0),
    avgLatencyMs: r.avgLatencyMs != null ? r.avgLatencyMs : (r.avgDurationMs != null ? r.avgDurationMs : 0),
    p95LatencyMs: r.p95LatencyMs != null ? r.p95LatencyMs : (r.p95DurationMs != null ? r.p95DurationMs : 0),
    errorRate: r.errorRate != null ? r.errorRate : 0,
    typicalError: r.typicalError != null ? r.typicalError : (r.lastError != null ? r.lastError : undefined),
  }));
}

/**
 * 安全比率：分母 0 → 0。
 * @param {number} num
 * @param {number} den
 * @returns {number}
 */
export function safeRate(num, den) {
  if (!den) return 0;
  return num / den;
}

/** 数据来源标记：演示固定台账（对齐后端 InvocationRecord.provenance） */
export const PROVENANCE_SEED = 'seed';
/** 数据来源标记：真实埋点 / 受治理指标聚合 */
export const PROVENANCE_LIVE = 'live';

/**
 * 按数据来源拆分调用明细（★ AIINS-P0-03 · 设计 39 §2.4 / §5.1）。
 *
 * `GET /invocations` 当前十行全部来自 `InvocationRecordService.seed()`，与真实运行无关。
 * 规则：**只有显式 `provenance === 'live'` 的记录才计入真实汇总**；
 * `seed` 以及缺失/未知来源一律隔离到 DEMO 区（缺字段不得默认当成真实数据）。
 *
 * @param {Array} records
 * @returns {{live: Array, demo: Array}}
 */
export function splitByProvenance(records) {
  const rows = Array.isArray(records) ? records : [];
  const live = [];
  const demo = [];
  rows.forEach((r) => {
    if (r && r.provenance === PROVENANCE_LIVE) live.push(r);
    else demo.push(r);
  });
  return { live, demo };
}

/**
 * 调用明细汇总（仅用于已确认来源的子集）。
 *
 * 无记录 ⇒ 全部返回 null（页面显示「—」）：**「没有数据」不能写成 0 次调用 / 0% 错误率**，
 * 否则与「确实为 0」无法区分（设计 39 §4.2 空源规则）。
 */
export function summarizeInvocations(rows) {
  const list = Array.isArray(rows) ? rows : [];
  if (list.length === 0) {
    return { totalCalls: null, totalFailed: null, totalSuccess: null, errorRate: null };
  }
  const totalCalls = list.reduce((x, r) => x + (Number(r?.calls) || 0), 0);
  const totalFailed = list.reduce((x, r) => x + (Number(r?.failed) || 0), 0);
  const totalSuccess = list.reduce((x, r) => x + (Number(r?.success) || 0), 0);
  return {
    totalCalls,
    totalFailed,
    totalSuccess,
    errorRate: totalCalls > 0 ? Number(((totalFailed / totalCalls) * 100).toFixed(2)) : null,
  };
}

/**
 * 确定性千分位格式化（不依赖运行环境 locale / ICU）。
 * @param {number} n
 * @returns {string}
 */
export function formatThousands(n) {
  if (n == null || isNaN(n)) return '—';
  const [intPart, decPart] = String(n).split('.');
  const withSep = intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
  return decPart != null ? `${withSep}.${decPart}` : withSep;
}

// ─────────────────────────────────────────────────────────────────────────────
// v2 统一证据快照归一（设计 39 §4.1 / §6 P1）
// ─────────────────────────────────────────────────────────────────────────────

/** 这些 `queryStatus` 才算「拿到了可判定的数」；其余一律不得显示为 0。 */
export const NUMERIC_QUERY_STATES = new Set(['FRESH', 'STALE']);

/**
 * 目录等待态标记前缀（`WAITING_SOURCE` / `WAITING_EVALUATION` / `WAITING_EXTERNAL`）。
 * 等待态是**设计上的缺口**，不是故障，页面应显示等待态与责任方而非空图。
 */
export function isWaitingStatus(queryStatus) {
  return typeof queryStatus === 'string' && queryStatus.startsWith('WAITING_');
}

/**
 * 按目录单位格式化一个受治理数值。
 *
 * ★ 两条硬规则（都来自实测口径，违反会静默产生假数据）：
 *   1. `value === null` ⇒ `'—'`。**绝不能**因为 `Number(null) === 0` 而显示成 `0`——
 *      「该指标这窗没拿到值」与「确实是 0」必须可区分。
 *   2. 比值型指标（`unit === '1'` 且 `displayUnit === '%'`）的受治理值是**分数**，
 *      只在展示时乘一次 100；不得因为「再乘一次」而得到 120% 这类值。
 *
 * @param {number|null|undefined} value
 * @param {string} [unit]        受治理单位（`1` 表示无量纲分数）
 * @param {string} [displayUnit] 展示单位（`%` 表示百分数）
 * @returns {string}
 */
import { getActiveLocale } from '../i18n/locale';
import { metricUnitLabel } from '../i18n/metricPresentation';

const INTEGER_DISPLAY_UNITS = new Set(['次', '个', '条', 'events', 'calls', 'count']);

export function formatMetricValue(value, unit, displayUnit) {
  if (value == null || typeof value !== 'number' || !isFinite(value)) return '—';
  if (displayUnit === '%') {
    const percent = unit === '%' ? value : value * 100;
    return `${Number(percent.toFixed(2))}%`;
  }
  const trimmedUnit = typeof displayUnit === 'string' ? displayUnit.trim() : '';
  const rounded = INTEGER_DISPLAY_UNITS.has(trimmedUnit) ? Math.round(value) : Number(value.toFixed(2));
  const numText = formatThousands(rounded);
  if (!displayUnit) return numText;
  if (getActiveLocale() === 'en-US') {
    const localized = metricUnitLabel(trimmedUnit);
    return localized ? `${numText} ${localized}` : numText;
  }
  return `${numText}${displayUnit}`;
}

/**
 * 归一快照响应。
 *
 * 不静默容忍残缺信封：目录版本 / 源 SHA / 规则版本 / 覆盖率任一项缺失或对不上，
 * 都写入 `notices` 让页面显式提示，而不是照常渲染出一屏「看起来正常」的数字。
 *
 * @param {object} payload `GET /ai/insights/v2/overview` 的 `data`
 * @returns {{
 *   ok: boolean, snapshotId: string|null, window: object|null,
 *   catalogVersion: string|null, sourceSha256: string|null, ruleVersion: string|null,
 *   generatedAt: string|null, coverage: Array, dataReadiness: object,
 *   topInsights: Array, historicalReferences: Array, dataBacklog: object|null,
 *   tabSummaries: object, notices: string[]
 * }}
 */
export function normalizeInsightSnapshot(payload) {
  const body = payload && typeof payload === 'object' ? payload : {};
  const coverage = Array.isArray(body.coverage) ? body.coverage : [];
  const readiness = body.dataReadiness && typeof body.dataReadiness === 'object' ? body.dataReadiness : {};
  const backlog = body.dataBacklog && typeof body.dataBacklog === 'object' ? body.dataBacklog : null;
  const historicalReferences = Array.isArray(body.historicalReferences) ? body.historicalReferences : [];
  const notices = [];

  const numerator = readiness.coverageNumerator;
  const denominator = readiness.coverageDenominator;
  if (typeof numerator === 'number' && typeof denominator === 'number' && numerator !== denominator) {
    notices.push(`覆盖不完整：${numerator}/${denominator}（禁止用成功请求数冒充目录覆盖率）`);
  }
  if (!body.catalogVersion) notices.push('快照缺少 catalogVersion，无法与发布目录对账');
  if (!body.ruleVersion) notices.push('快照缺少 ruleVersion，判定口径不可复现');
  if (!body.sourceSha256) notices.push('快照缺少 sourceSha256，无法确认目录定义来源');
  if (coverage.length === 0) notices.push('快照未返回任何覆盖行');
  // ★ P2-1（I-29）：这两个分区承载的是**服务端撰写的结论与处置建议**，浏览器侧推不出来。
  //   缺了它们页面就只剩「有值 / 无值」两态 ——「判不了」与「有缺口」双双被静默。
  //   因此与上面四项同规格处理：进 notices、翻 ok，不静默容忍。
  if (body.historicalReferences === undefined) {
    notices.push('快照未返回 historicalReferences：越阈但已过期的项将无处呈现');
  }
  if (!backlog) {
    notices.push('快照未返回 dataBacklog：页面无法区分「指标缺口」与「业务健康」');
  }

  return {
    ok: notices.length === 0,
    appliedSystems: Array.isArray(body.appliedSystems) ? body.appliedSystems : [],
    diagnosisObservations: body.diagnosisObservations ?? null,
    snapshotId: body.snapshotId ?? null,
    window: body.window ?? null,
    catalogVersion: body.catalogVersion ?? null,
    sourceSha256: body.sourceSha256 ?? null,
    ruleVersion: body.ruleVersion ?? null,
    generatedAt: body.generatedAt ?? null,
    coverage,
    dataReadiness: readiness,
    topInsights: normalizeCurrentFindings(body.topInsights),
    factEvidenceRefs: Array.isArray(body.fact_evidence_refs) ? body.fact_evidence_refs : [],
    factEvidenceStatus: typeof body.factEvidenceStatus === 'string' ? body.factEvidenceStatus : 'NOT_CONFIGURED',
    historicalReferences,
    dataBacklog: backlog,
    tabSummaries: body.tabSummaries && typeof body.tabSummaries === 'object' ? body.tabSummaries : {},
    notices,
  };
}

/**
 * 覆盖行汇总。
 *
 * ★ `withValue` 用 `row.value != null` 判定，**不是** `row.value`（`0` 是合法观测）。
 * ★ 等待态单独计数，不从分母里剔除：分母恒为目录项数，否则覆盖率会虚高。
 */
export function summarizeCoverage(coverage) {
  const rows = Array.isArray(coverage) ? coverage : [];
  const tally = (status) => rows.filter((r) => r && r.queryStatus === status).length;
  return {
    total: rows.length,
    withValue: rows.filter((r) => r && r.value != null).length,
    fresh: tally('FRESH'),
    stale: tally('STALE'),
    noData: tally('NO_DATA'),
    unavailable: tally('UNAVAILABLE'),
    waiting: rows.filter((r) => r && isWaitingStatus(r.queryStatus)).length,
    defined: rows.filter((r) => r && r.ruleStatus === 'DEFINED').length,
    sampleBelowMinimum: rows.filter((r) => r && r.ruleStatus === 'SAMPLE_BELOW_MINIMUM').length,
  };
}

/**
 * 覆盖行 → 可直接渲染的表格行。
 *
 * 不做「过滤掉无值项」这件事：等待项与无点项必须留在列表里，
 * 否则界面就只剩有值的那几行，读者会误以为目录只有这么几个指标。
 */
export function toCoverageRows(coverage) {
  const rows = Array.isArray(coverage) ? coverage : [];
  return rows.map((r) => {
    const row = r && typeof r === 'object' ? r : {};
    return {
      metricId: row.metricId,
      displayName: row.displayName,
      dimension: row.dimension,
      catalogStatus: row.catalogStatus,
      queryStatus: row.queryStatus,
      ruleStatus: row.ruleStatus,
      statistic: row.statistic,
      value: row.value ?? null,
      valueText: formatMetricValue(row.value, row.unit, row.displayUnit),
      sampleSize: row.sampleSize ?? 0,
      sliceCount: row.sliceCount ?? 0,
      thresholdStatus: row.thresholdStatus ?? 'UNKNOWN',
      source: row.source ?? null,
      sourceUpdatedAt: row.sourceUpdatedAt ?? null,
      ageSeconds: row.ageSeconds ?? null,
      reason: row.reason ?? null,
      responsibilityDomain: row.responsibilityDomain ?? null,
    };
  });
}

/**
 * 「仅历史参考」行归一（P2-1 / I-29 ①）。
 *
 * ★ 这里**刻意不产生 `severity` 字段**：后端参考分区的字段名就是 `referenceSeverity`，
 *   若在此处把它映射成 `severity`，下游任何「按 severity 排序 / 染色 / 计数」的组件都会
 *   把 12 小时前的点重新变成当前告警 —— 那正是 I-29 要防的误读。
 *   需要展示时读 `referenceSeverity`，且调用方必须同时检查 `referenceOnly === true`。
 *
 * ★ `referenceOnly` 缺省按 `true` 处理：后端未显式标记时**保守假定**它不可当当前告警，
 *   宁可少报一个告警，不可把历史点升格为当前故障。
 */
export function normalizeHistoricalReferences(references) {
  const rows = Array.isArray(references) ? references : [];
  return rows.map((r) => {
    const row = r && typeof r === 'object' ? r : {};
    return {
      referenceId: row.referenceId ?? `${row.metricId || 'unknown'}-reference`,
      metricId: row.metricId ?? null,
      displayName: row.displayName || row.metricId || '—',
      category: row.category ?? null,
      tabKey: row.tabKey ?? null,
      referenceOnly: row.referenceOnly !== false,
      referenceSeverity: row.referenceSeverity ?? 'LOW',
      thresholdStatus: row.thresholdStatus ?? 'UNKNOWN',
      thresholdNote: row.thresholdNote ?? null,
      conclusion: row.conclusion ?? null,
      impact: row.impact ?? null,
      recommendedAction: row.recommendedAction ?? null,
      ownerDomain: row.ownerDomain ?? null,
      observedAt: row.observedAt || null,
      ageSeconds: row.ageSeconds ?? null,
      ageText: row.ageText || null,
      evidence: row.evidence ?? null,
      limitations: Array.isArray(row.limitations) ? row.limitations : [],
      reviewCondition: row.reviewCondition ?? null,
      links: normalizeFindingLinks(row.links),
    };
  });
}

/**
 * 命中下钻链接归一（P3）。
 *
 * 后端已改为**结构化**输出 `{kind,label,href}`（路由变更只需改后端一处）。
 * 这里仍保留对旧「纯字符串 href」契约的容忍，但**不做任何路由猜测** ——
 * 猜路由正是 `/metrics?metricId=…` 那条死链能长期存活的原因（前端路由表里没有 `/metrics`）。
 * 缺 `href` 的条目直接丢弃：渲染一个点不动的链接比不渲染更糟。
 */
export function normalizeFindingLinks(links) {
  const rows = Array.isArray(links) ? links : [];
  return rows
    .map((link) => {
      if (typeof link === 'string') {
        return { kind: 'legacy', label: link, href: link };
      }
      const row = link && typeof link === 'object' ? link : {};
      return {
        kind: row.kind ?? 'unknown',
        label: row.label || row.href || '—',
        href: row.href ?? null,
      };
    })
    .filter((link) => !!link.href);
}

/**
 * 当前异常候选归一（P3）：保留后端下发的全部结论字段，只把 `links` 收口成结构化形态，
 * 并显式带出 `reviewCondition`（复核条件由后端唯一生成，前端不得自造）。
 *
 * ★ 用展开保留未知字段：这是**服务端撰写结论**的分区，前端丢弃任何一个字段
 *   都会让下游（含 E2E 对账）看不到它，而这类丢失不会报错。
 */
export function normalizeCurrentFindings(rows) {
  const list = Array.isArray(rows) ? rows : [];
  return list.map((r) => {
    const row = r && typeof r === 'object' ? r : {};
    return {
      ...row,
      metricId: row.metricId ?? null,
      reviewCondition: row.reviewCondition ?? null,
      links: normalizeFindingLinks(row.links),
    };
  });
}

/**
 * 数据待办归一（P2-1）。
 *
 * 桶**恒定保留**（含计数为 0 的桶）：调用方不必按「桶是否存在」分支，
 * 且「六桶计数之和 == 目录项数」这个可对账关系在归一层就被保住。
 * 页面自己决定是否隐藏 0 计数的桶，但不允许在这里丢掉它们。
 */
export function summarizeDataBacklog(backlog) {
  const body = backlog && typeof backlog === 'object' ? backlog : null;
  if (!body) {
    // 契约缺失时返回 null，而不是伪造一个「全部为 0」的待办 —— 那会把缺口洗成健康
    return null;
  }
  const buckets = Array.isArray(body.buckets) ? body.buckets : [];
  const rows = buckets.map((b) => {
    const bucket = b && typeof b === 'object' ? b : {};
    const owners = bucket.owners && typeof bucket.owners === 'object' ? bucket.owners : {};
    const ownerEntries = Object.entries(owners)
      .filter(([, count]) => Number(count) > 0)
      .sort((left, right) => Number(right[1]) - Number(left[1]));
    return {
      key: bucket.bucket ?? 'unknown',
      ruleStatus: bucket.ruleStatus ?? null,
      label: bucket.label ?? '—',
      /**
       * ★ 走 `optionalNumber`（I-43 收口）：同一个返回对象里 `total`/`bucketed` 用「缺 ⇒ null」、
       *   本字段原先用「缺 ⇒ 0」，**同一份清单两种缺失约定**（I-35 同族）。
       *   注意「桶计数缺省为 0」看似无害，但它把「后端没说这个桶有几个」讲成「这个桶确实是空的」，
       *   而下游 `BacklogTable` 正是用 `count > 0` 决定要不要显示该桶 ⇒ 缺口会被静默吞掉。
       *   改成 null 后下游过滤结果不变（`null > 0` 与 `0 > 0` 同为假），但 `rows` 里保留了真相供对账。
       */
      count: optionalNumber(bucket.count),
      metricIds: Array.isArray(bucket.metricIds) ? bucket.metricIds : [],
      owners: ownerEntries,
      ownersText: ownerEntries.map(([domain, count]) => `${domain} ${count}`).join(' · '),
      nextStep: bucket.nextStep ?? null,
    };
  });
  return {
    total: Number.isFinite(Number(body.total)) ? Number(body.total) : null,
    bucketed: Number.isFinite(Number(body.bucketed)) ? Number(body.bucketed) : null,
    rows,
    /** 计数为 0 的桶对页面没有信息量，但仍原样保留在 `rows` 里供对账 */
    nonEmptyRows: rows.filter((row) => row.count > 0),
    note: body.note ?? null,
    catalogVersion: body.catalogVersion ?? null,
    ruleVersion: body.ruleVersion ?? null,
  };
}

/* ───────────────────────── P2-2：单 Tab 切片 ───────────────────────── */

/**
 * 「可选数值」归一：`null`/`undefined` **必须原样保留为 `null`**（★ I-43）。
 *
 * ★ 为什么不能直接写 `Number.isFinite(Number(row.x)) ? Number(row.x) : null`：
 *   `Number(null) === 0`，而 `0` 是 finite ⇒ 该写法把「后端没给这个字段」静默变成 `0`。
 *   在时间字段上后果最重：`ageSeconds: null`（源从没被写过）会渲染成
 *   「0 秒前 / 刚刚」，即**把「没有任何数据」读成「刚刚更新过」**。
 *   本次由 TokenTab 的 RED 用例咬出（`pointAgeSeconds: null` ⇒ 实得 `'0'`）。
 *
 * @param {*} value
 * @returns {number|null}
 */
function optionalNumber(value) {
  if (value == null) return null;
  return Number.isFinite(Number(value)) ? Number(value) : null;
}

/** 一句话说明「本窗拿到的是什么」——页面必须能区分「有值 / 等待 / 没拿到 / 无点」。 */
export function describeMetricState(row) {
  if (!row) return '—';
  if (row.queryStatus === 'WAITING_SOURCE') return '等待来源';
  if (row.queryStatus === 'WAITING_EXTERNAL') return '等待外部依赖';
  if (row.isWaiting) return '等待接入';
  if (row.queryStatus === 'UNAVAILABLE') return '没拿到数';
  if (row.queryStatus === 'NO_DATA') return '当窗无观测点';
  if (row.queryStatus === 'STALE') return row.hasValue ? '历史参考' : '过期（无值）';
  if (row.hasValue) return '有值';
  // 兜底：查询有状态但没值 ⇒ 仍是「没拿到数」，绝不能因为 `Number(null) === 0` 而显示成 0
  return '没拿到数';
}

/**
 * 覆盖/切片行归一为可直接渲染的表格行（P2-2）。
 *
 * ★ 三条硬规则：
 *   1. `value` 只在真的是有限数字时才认作有值：`Number(null) === 0` 且 0 是 finite，
 *      若写成 `typeof raw.value === 'number' ? raw.value : null` 之外的任何宽松判定，
 *      「本窗没拿到值」都会静默变成 `0`（跨项目记忆里的已知坑）。
 *   2. 文案单位一律用 `displayUnit`（`unit` 是 UCUM 原样，如 `{token}`/`{user}`，**不是给人看的**）。
 *   3. 不带「归一后的阈值短语」：阈值文案由后端出（`thresholdPhrase`/`thresholdNote`），
 *      前端二次拼装必然与后端漂移。
 */
export function toMetricRows(metrics) {
  const rows = Array.isArray(metrics) ? metrics : [];
  return rows.map((raw) => {
    const row = raw && typeof raw === 'object' ? raw : {};
    const value = typeof row.value === 'number' && isFinite(row.value) ? row.value : null;
    const scope = row.scope && typeof row.scope === 'object' ? row.scope : {};
    const scopeEntries = Object.entries(scope);
    const isWaiting = isWaitingStatus(row.queryStatus);
    const normalized = {
      metricId: row.metricId ?? null,
      displayName: row.displayName || row.metricId || '—',
      dimension: row.dimension ?? null,
      dimensionName: row.dimensionName ?? null,
      statistic: row.statistic ?? null,
      statisticWindow: row.statisticWindow ?? null,
      unit: row.unit ?? null,
      displayUnit: row.displayUnit ?? null,
      value,
      valueText: formatMetricValue(value, row.unit, row.displayUnit),
      hasValue: value != null,
      // ★ 一律走 optionalNumber：`?? '—'` 之类的兜底只有在真的拿到 null 时才会生效（I-43）
      sampleSize: optionalNumber(row.sampleSize),
      sliceCount: optionalNumber(row.sliceCount),
      scope,
      scopeText: scopeEntries.length
        ? scopeEntries.map(([key, val]) => `${key}=${val}`).join(', ')
        : '总体',
      /**
       * 源级年龄。★ 显式判 null（I-43）：`Number(null) === 0` ⇒ 不判的话
       * 「源从没被写过」会渲染成「0 秒前」，即把「没有任何数据」读成「刚刚更新过」。
       */
      ageSeconds: optionalNumber(row.ageSeconds),
      /**
       * **本行取值所依据的那个观测点**的时刻与年龄（I-42）。
       *
       * ★ 与 `ageSeconds` 分属两种口径，不可互换：
       *   - `sourceUpdatedAt`/`ageSeconds` 是**源级**基准 —— 后端在同一次查询里给所有行同一个值，
       *     拿它说「本行数据几点」会低报陈旧度（运行态实测 4 行 ageSeconds 完全相同，
       *     而 RUN-024 的末点比 RUN-011 早 2h35m）。
       *   - `latestPointAt`/`pointAgeSeconds` 才是「本行的数取自几点」，逐行可以不同。
       *   页面凡是要写「最新点 / 数据时刻」，一律用后者；为 null 说明没有真实观测点，
       *   **不得回退**成源级年龄。
       */
      latestPointAt: row.latestPointAt || null,
      pointAgeSeconds: optionalNumber(row.pointAgeSeconds),
      sourceUpdatedAt: row.sourceUpdatedAt || null,
      source: row.source || null,
      catalogStatus: row.catalogStatus ?? null,
      queryStatus: row.queryStatus ?? null,
      isWaiting,
      thresholdStatus: row.thresholdStatus ?? 'UNKNOWN',
      /** 完整阈值出处（含量纲归一过程）—— 证据/审计用，不要直接当文案 */
      thresholdNote: row.thresholdNote ?? null,
      /** 供文案使用的短阈值短语（后端出） */
      thresholdPhrase: row.thresholdPhrase ?? null,
      ruleStatus: row.ruleStatus ?? null,
      ruleId: row.ruleId ?? null,
      reason: row.reason ?? null,
      responsibilityDomain: row.responsibilityDomain ?? null,
      missingContract: row.missingContract ?? null,
    };
    return { ...normalized, stateText: describeMetricState(normalized) };
  });
}

export function resolveInsightTabWindow(slice, snapshot) {
  const window = slice?.window;
  if (window?.from && window?.to) return window;
  // Older responses can inherit the overview window when the snapshot IDs match.
  return snapshot.snapshotId && slice?.snapshotId === snapshot.snapshotId ? snapshot.window : null;
}

/**
 * 单 Tab 切片归一（P2-2）。
 *
 * ★ 切片必须**能自证属于同一份快照**：后端在切片里回 `snapshotId`，调用方必须拿它与
 *   共享快照的 ID 比对。否则会出现「页头写 A 快照、表里是 B 快照」而页面毫无提示 ——
 *   与 I-35「同一清单两个数」同族，只是这次跨的是请求。
 */
export function normalizeInsightTabSlice(payload) {
  if (!payload || typeof payload !== 'object') return null;
  return {
    snapshotId: payload.snapshotId ?? null,
    tabKey: payload.tabKey ?? null,
    window: payload.window ?? null,
    catalogVersion: payload.catalogVersion ?? null,
    ruleVersion: payload.ruleVersion ?? null,
    generatedAt: payload.generatedAt ?? null,
    dataReadiness: payload.dataReadiness ?? null,
    metrics: toMetricRows(payload.metrics),
    sliceMetrics: toMetricRows(payload.sliceMetrics ?? payload.metrics),
    observations: payload.observations ?? null,
    topInsights: Array.isArray(payload.topInsights) ? payload.topInsights : [],
    historicalReferences: normalizeHistoricalReferences(payload.historicalReferences),
    dataBacklog: summarizeDataBacklog(payload.dataBacklog),
  };
}
