import useObsDisplayOption from '../hooks/useObsDisplayOption';
import React from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import { AuditOutlined } from '@ant-design/icons';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { formatMetricValue, normalizeFindingLinks } from '../services/insightAdapters';
import { formatObservedAge } from './InsightReadinessBar';
import { InsightFindingActions } from './InsightFindingActions';
import { sw, openSessionReplay } from '../utils/nav';
import { metricEvidenceWindow } from '../pages/metric-monitor/metricMonitorModel';
import { useAuth } from '../security/AuthContext';
import { currentBasename } from '../security/permissionModel';
import { phrase } from '../i18n/phrases';
import { getActiveLocale } from '../i18n/locale';
import { metricDisplayName } from '../i18n/metricPresentation';

/**
 * InsightGovernedFindings — 受治理判定区（设计 39 §4.2 / §5「智能诊断」首期显示，P2-1）。
 *
 * 数据**全部**来自统一证据快照 v2，与 `InsightReadinessBar` 同源同窗（同一 `snapshotId`）。
 * 本组件替代「智能诊断」Tab 里原来那套自有接口的异常口径，并解决 I-29 的真实故障：
 * 运行态 24h 下 `thresholdStatus` 有 `RISK:4 / WARN:1`，但 `topInsights=0`
 * —— 因为 `RISK/WARN` 全部落在 STALE 项上而被 §4.2 正确过滤，页面却**没有任何出口**
 * 承载它们，于是异常区在真实数据下恒为空白，运维无法区分「确实没问题」与「压根判不了」。
 *
 * 三块分区，语义互斥且**禁止合并**：
 *   ① 当前异常 Top5 —— 只含当窗新鲜、样本过门禁、越阈的项。这才是「当前告警」。
 *   ② 仅历史参考   —— 越阈但最新点已过 SLA。**每行 `referenceOnly=true`，且没有 `severity`**
 *                    （只有 `referenceSeverity`）。任何按 `severity` 排序/染色/计数的写法都
 *                    拿不到值 —— 这是后端刻意设计的防误读闸门，不要在前端「补齐」它。
 *   ③ 数据待办     —— 等待态/拿不到/无点/未定义/样本不足。是缺口与责任方，**不是业务异常**。
 *
 * ★ 三态纪律（I-16）：LOADING 期间不显示任何「已完成」数字；失败是说「没拿到数」，
 *   绝不渲染成 0 条 / 空列表 —— 那会把「没拿到」谎报成「确实没有」。
 *
 * ── UI 重设计 2026-09-18 ────────────────────────────────────────────────────
 * 本组件是主人反馈「一个格子那么多文字」最典型的现场：单条判定最多 8 段文字
 * （严重度 / 指标 / 分类 · 责任方 / 当前值 · n / 结论 / 影响 / 建议 / 限制 / 复核条件），
 * 八段**同字号同行距同字色**堆在一个浅色块里，一屏五行 = 40 段无层级文字。
 * 本轮按「性质分档」重排（见 §15 类注释），**信息一条不删**：
 *   头部（身份 + 当前值）→ 结论（唯一正文）→ 影响/建议（次级）→ 限制/复核（脚注）。
 * 所有 `data-*` 挂点、所有文案**零改动** —— 本组件的挂点被 P0/P3/snapshot 三个 spec 依赖。
 */
export function InsightGovernedFindings() {
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const { hasPermission } = useAuth();
  const canReadMetrics = hasPermission('OBS_METRICS_READ');
  const canReadSessions = hasPermission('OBS_SESSION_READ');
  const {
    loading,
    error,
    errorKind,
    notices,
    dataReadiness,
    coverage,
    topInsights,
    factEvidenceRefs,
    factEvidenceStatus,
    historicalReferences,
    dataBacklog,
    catalogVersion,
    ruleVersion,
    snapshotId,
    window: snapshotWindow,
    range,
    reload,
  } = useInsightSnapshot();

  const evidenceWindow = metricEvidenceWindow(snapshotWindow || undefined);
  const { ruleDefined, withValue, stale, sampleBelowMinimum, unavailable } = dataReadiness ?? {};

  /**
   * ★ 判据是「当窗可判定的规则数」，**不是** `topInsights.length === 0`。
   *   现场 `fresh=2`（USG-016/017 是日批/周批，12h 年龄仍判 FRESH），若按 `fresh === 0`
   *   判定，本提示在最需要它的场景下**根本不出现**（I-29 页面侧自踩过的坑）。
   */
  let currentEmptyText = '所选时段暂无可确认的异常';
  if (ruleDefined == null || ruleDefined === 0) {
    currentEmptyText = withValue === 0 ? '已闭合窗口内暂无可用观测值' : '当前数据不足，暂无法判定';
  }
  const referenceRows = Array.isArray(historicalReferences) ? historicalReferences : [];
  const lowSampleRows = (coverage || []).filter((row) => row.queryStatus === 'FRESH'
    && row.ruleStatus === 'SAMPLE_BELOW_MINIMUM' && row.value != null && row.sampleSize > 0);

  if (loading) {
    return (
      <Card
        size="small"
        title={<Title diagnostics={diagnostics} />}
        style={{ borderRadius: 8 }}
        data-testid="governed-findings"
        data-loading="1"
      >
        <div className="ix-hold">
          <Spin size="small" />
          <div className="ix-hold__meta" style={{ marginTop: 8 }}>
            {phrase(diagnostics ? '受治理判定加载中…（待统一快照返回）' : '正在加载异常诊断…')}
          </div>
        </div>
      </Card>
    );
  }

  if (error) {
    const accessBlocked = errorKind && errorKind !== 'query';
    const message = accessBlocked ? '当前账号或系统范围暂无法读取洞察判定'
      : diagnostics ? '受治理判定未取到数据' : '暂无法加载异常诊断';
    const description = accessBlocked ? (diagnostics ? phrase('请查看上方的洞察快照访问提示。') : undefined)
      : diagnostics ? `${error}。没拿到数，请重新读取快照。` : phrase('请重试，重新读取所选时段的诊断数据。');
    return (
      <Card
        size="small"
        title={<Title diagnostics={diagnostics} />}
        style={{ borderRadius: 8 }}
        data-testid="governed-findings"
        data-loading="0"
      >
        <Alert
          type="warning"
          showIcon
          message={phrase(message)}
          description={description}
          action={!accessBlocked && <Button size="small" onClick={() => reload()}>{phrase('重试')}</Button>}
        />
      </Card>
    );
  }

  return (
    <Card
      size="small"
      title={<Title diagnostics={diagnostics} />}
      extra={diagnostics && (
        /* ★ 这里**不能**用 `.ix-footnote`：那个类自带 `border-top` + `padding-top`，
           放进 antd Card 的 `extra` 槽会在标题栏里画出一条多余横线。
           信封信息要的是"等宽小字"，不是"页脚分隔"。 */
        <details className="ix-mono-note" data-testid="governed-envelope"><summary>快照详情</summary>
          {`快照 ${snapshotId || '—'} · 窗 ${range} · 目录 ${catalogVersion || '—'} · 规则 ${ruleVersion || '—'}`}
        </details>
      )}
      /* 顶部一条极浅蓝线曾用来标记「这是受治理区」。现在整页都用同一套卡片边框，
         这圈蓝色描边反而让本卡与相邻卡**不同族**，而它并不是不同族的区块。 */
      style={{ borderRadius: 8 }}
      data-testid="governed-findings"
      data-loading="0"
      data-snapshot-id={snapshotId || ''}
      data-current-count={topInsights.length}
      data-reference-count={referenceRows.length}
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        {/* ① 当前异常 Top5 */}
        <section className={topInsights.length ? 'ix-priority' : 'ix-priority ix-priority--empty'} data-testid="governed-current">
          {topInsights.length > 0 && <SectionTitle
            color="#722ed1"
            text={phrase('优先行动建议 TOP5')}
          />}
          {topInsights.length > 0 ? (
            <div
              style={{ display: 'flex', flexDirection: 'column', gap: 8 }}
              data-testid="governed-current-list"
            >
              {topInsights.slice(0, 5).map((insight, index) => (
                <CurrentRow key={String(insight.insightId || insight.metricId)} insight={insight} rank={index + 1}
                  links={findingLinks(insight.links, hasPermission, evidenceWindow)} />
              ))}
            </div>
          ) : (
            <div data-testid="governed-current-empty">
              {diagnostics
                ? [
                    phrase(currentEmptyText),
                    stale > 0 ? phrase('{0} 项观测已过期，仅供历史参考', [stale]) : null,
                    sampleBelowMinimum > 0 ? phrase('{0} 项样本未达到规则要求', [sampleBelowMinimum]) : null,
                    unavailable > 0 ? phrase('{0} 项源查询不可用', [unavailable]) : null,
                  ].filter(Boolean).join(getActiveLocale() === 'en-US' ? '; ' : '；')
                : phrase(withValue === 0 ? '所选时段暂无可用观测值' : '所选时段暂无触发异常阈值的指标')}
            </div>
          )}
        </section>

        {lowSampleRows.length > 0 && (
          <section data-testid="governed-low-sample">
            <SectionTitle color="#ad6800" text={phrase(diagnostics ? '低样本观测线索' : '样本不足的观测')} />
            <div className="ix-note">{diagnostics ? '样本未达到规则门禁，仅供排查，不是当前自动结论。'
              : phrase('样本量不足，暂无法判断是否异常。')}</div>
            <div className="ix-rows">
              {lowSampleRows.map((row) => {
                const params = new URLSearchParams({ metricId: row.metricId });
                if (evidenceWindow) {
                  params.set('evidenceFrom', evidenceWindow.from);
                  params.set('evidenceTo', evidenceWindow.to);
                  params.set('evidenceStep', evidenceWindow.step);
                }
                const path = `/catalog?${params}`;
                const basename = currentBasename();
                return (
                  <div key={row.metricId} className="ix-row">
                    <div className="ix-row__head">
                      <span className="ix-row__name">{phrase(metricDisplayName(row)) || row.metricId}</span>
                      {diagnostics && row.displayName && <span className="ix-row__badge">{row.metricId}</span>}
                      <strong>{formatMetricValue(row.value, row.unit, row.displayUnit)}</strong>
                      <span className="ix-row__badge">{phrase('样本 {0}', [formatMetricValue(row.sampleSize)])}</span>
                      {canReadMetrics && <a href={`${basename === '/' ? '' : basename}${path}`} onClick={(event) => {
                        if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
                        event.preventDefault();
                        sw(path);
                      }}>{phrase('查看指标')}</a>}
                    </div>
                    {diagnostics && row.reason && <div className="ix-row__foot">{row.reason}</div>}
                  </div>
                );
              })}
            </div>
          </section>
        )}

        {diagnostics && <FactEvidence refs={factEvidenceRefs} status={factEvidenceStatus} canReadSessions={canReadSessions} />}

        {/* ② 仅历史参考（I-29 ①） */}
        {diagnostics && <section data-testid="governed-references">
          <SectionTitle
            color="#fa8c16"
            text={`仅历史参考（${referenceRows.length}）· 不得作为当前告警`}
          />
          {referenceRows.length > 0 ? (
            <>
              <div className="ix-banner" data-testid="governed-reference-warning" style={{ marginBottom: 8 }}>
                以下各项的最新点均已超出新鲜度 SLA，仅用于交代「历史上曾经越阈」；
                不得作为当前告警、不得据此处置，也不生成任何业务健康结论。
              </div>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                {referenceRows.map((reference) => (
                  <ReferenceRow key={reference.referenceId} reference={reference}
                    links={findingLinks(reference.links, hasPermission)} />
                ))}
              </div>
            </>
          ) : (
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={
                <span data-testid="governed-references-empty" style={{ fontSize: 12 }}>
                  没有「曾越阈但已过期」的项
                </span>
              }
            />
          )}
        </section>}

        {/* ③ 数据待办 */}
        {diagnostics && <section data-testid="governed-backlog">
          <SectionTitle color="#1677ff" text="数据待办（缺口与责任方，非业务异常）" />
          <BacklogTable backlog={dataBacklog} />
        </section>}

        {diagnostics && notices.length > 0 && (
          <Alert
            type="warning"
            showIcon
            message="快照契约提示"
            description={
              <ul data-testid="governed-notices" style={{ margin: 0, paddingLeft: 18, fontSize: 12 }}>
                {notices.map((notice) => (
                  <li key={notice}>{notice}</li>
                ))}
              </ul>
            }
          />
        )}

        {diagnostics && <div className="ix-note">
          {snapshotWindow
            ? `同窗坐标 ${snapshotWindow.from} ~ ${snapshotWindow.to}（步长 ${snapshotWindow.step}）`
            : '未取到窗口坐标'}
          ；本区数值均可定位到同窗受治理指标 ID，逐项明细见「指标实时监控」。
        </div>}
      </div>
    </Card>
  );
}

function Title({ diagnostics }) {
  return (
    <span style={{ fontWeight: 600 }}>
      <AuditOutlined style={{ color: '#1677ff', marginRight: 6 }} />
      {phrase(diagnostics ? '受治理判定（统一证据快照）' : '异常诊断')}
    </span>
  );
}

/**
 * SectionTitle —— 分区标题。
 *
 * ★ 三块分区各用一色的竖条（异常红 / 参考琥珀 / 待办蓝）承担「这是哪一块」，
 *   文字本身不带颜色 —— 彩色文字在灰阶正文里会与「严重度」抢语义：
 *   原来 `<div style={{color}}>{text}</div>` 让「数据待办」这个**非异常**分区也长着蓝色标题。
 */
function SectionTitle({ color, text }) {
  return (
    <div className="ix-section" style={{ '--ix-section-accent': color }}>
      <span className="ix-section__bar" aria-hidden="true" />
      <span className="ix-section__title">{text}</span>
    </div>
  );
}

const FINDING_LINK_PERMISSIONS = new Map([
  ['/catalog', 'OBS_METRICS_READ'],
  ['/session', 'OBS_SESSION_READ'],
  ['/trace', 'OBS_TRACE_READ'],
]);

function findingLinks(links, hasPermission, evidenceWindow) {
  return normalizeFindingLinks(links).flatMap(link => {
    const path = typeof link.href === 'string' ? link.href.split(/[?#]/, 1)[0] : null;
    const permission = FINDING_LINK_PERMISSIONS.get(path);
    if (permission && !hasPermission(permission)) return [];
    if (path !== '/catalog' || !evidenceWindow) return [link];
    const url = new URL(link.href, window.location.origin);
    url.searchParams.set('evidenceFrom', evidenceWindow.from);
    url.searchParams.set('evidenceTo', evidenceWindow.to);
    url.searchParams.set('evidenceStep', evidenceWindow.step);
    return [{ ...link, href: `${url.pathname}${url.search}${url.hash}` }];
  });
}

/** 当前异常行：只有 `severity` 为 HIGH/MEDIUM/LOW 的项才会走到这里（后端已按候选池过滤）。 */
function CurrentRow({ insight, rank, links }) {
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const evidence = Array.isArray(insight.evidence) ? insight.evidence[0] || {} : {};
  const severity = String(insight.severity || 'LOW').toUpperCase();
  const tone = SEVERITY_TONE[severity] || SEVERITY_TONE.LOW;
  const valueText = formatMetricValue(
    typeof evidence.value === 'number' ? evidence.value : null,
    evidence.unit,
    evidence.displayUnit
  );
  const limitations = Array.isArray(insight.limitations) ? insight.limitations : [];

  return (
    <div
      className="ix-finding"
      data-testid={`governed-current-${insight.metricId}`}
      data-severity={severity}
      style={{ '--ix-accent': tone.solid }}
    >
      {/* 头行：严重度（多重） + 指标 ID（是谁） + 分类·责任方（找谁） + 当前值（凭什么判） */}
      <div className="ix-finding__head">
        <span className="ix-priority__rank" aria-hidden="true">{rank}</span>
        <span className="ix-sev" style={{ background: tone.solid }}>
          {severity}
        </span>
        {diagnostics && <span className="ix-finding__id">{insight.metricId}</span>}
        <span className="ix-finding__meta">
          {insight.category}
          {diagnostics && insight.ownerDomain ? ` · 责任方 ${insight.ownerDomain}` : ''}
        </span>
        <span className="ix-finding__value">
          {evidence.statistic} {valueText}
          {diagnostics && evidence.sampleSize != null ? ` · n=${evidence.sampleSize}` : ''}
        </span>
      </div>

      {/* 结论：本行唯一的正文，给最实的字色 */}
      <div className="ix-finding__conclusion">{insight.conclusion}</div>

      {diagnostics && insight.factEvidenceRelation === 'WINDOW_CONTEXT' && Array.isArray(insight.fact_evidence_refs) && insight.fact_evidence_refs.length > 0 && (
        <a className="ix-finding__foot" href="#governed-fact-context" onClick={(event) => {
          event.preventDefault();
          document.getElementById('governed-fact-context')?.scrollIntoView?.({ block: 'nearest' });
        }}>关联窗口事实{insight.fact_evidence_refs.length}条（非因果，查看引用）</a>
      )}

      {insight.explanation?.status === 'MODEL_SUPPLEMENT' && (
        <div className="ix-finding__foot" data-testid="governed-model-supplement">
          <div>模型补充（仅供复核，不自动执行）：{insight.explanation.conclusion}</div>
          <div>影响：{insight.explanation.impact}</div>
          <div>建议：{insight.explanation.recommendedAction}</div>
        </div>
      )}
      {diagnostics && insight.explanation?.status === 'RULE_ONLY' && (
        <div className="ix-finding__foot">仅规则判定 · 模型补充未采用：{insight.explanation.reason}</div>
      )}

      {insight.impact && <div className="ix-finding__line">影响：{insight.impact}</div>}
      {insight.recommendedAction && (
        <div className="ix-finding__line">建议：{insight.recommendedAction}</div>
      )}
      {diagnostics && limitations.length > 0 && (
        <div className="ix-finding__foot ix-finding__foot--warn">限制：{limitations.join('；')}</div>
      )}
      {/* 复核条件由**后端**唯一生成（含「连续 N 个窗口」这个策略数字与目录阈值），
          前端只负责呈现 —— 页面各写一遍必然给出不同的关闭标准。 */}
      {insight.reviewCondition && (
        <div
          className="ix-finding__foot"
          data-testid={`governed-current-${insight.metricId}-review`}
        >
          {insight.reviewCondition}
        </div>
      )}
      <InsightFindingActions
        findingId={insight.insightId || `AIINS-${insight.metricId}`}
        findingKind="CURRENT"
        metricId={insight.metricId}
        ruleId={insight.ruleId || null}
        snapshotId={insight.snapshotId || null}
        detectedAt={evidence.latestPointAt || null}
        links={links}
        onNavigate={sw}
      />
    </div>
  );
}

const FACT_STATUS_TEXT = {
  AVAILABLE: '已取得授权范围内事实元数据',
  WAITING_SOURCE: '暂无上下文或轨迹来源，等待来源接入；不代表业务健康或事实数量为零',
  NOT_CONFIGURED: '事实引用通道未配置',
  NO_AUTHORIZED_SCOPE: '没有可查询的授权系统',
  UNAVAILABLE: '事实来源查询失败，请重试；不是零事实',
  TRUNCATED: '仅展示最近50条，引用清单已截断',
  IDENTITY_UNAVAILABLE: '部分事实身份不可安全绑定，未生成对应下钻链接',
};

function FactEvidence({ refs, status, canReadSessions }) {
  const rows = Array.isArray(refs) ? refs.slice(0, 50) : [];
  const base = currentBasename();
  const sessionPath = `${base === '/' ? '' : base}/session`;
  return (
    <section id="governed-fact-context" data-testid="governed-fact-evidence" data-status={status || 'NOT_CONFIGURED'}>
      <SectionTitle color="#1677ff" text="上下文／轨迹事实引用" />
      <div className="ix-note">窗口上下文，不代表指标异常的因果证据；仅展示元数据，不读取会话正文。</div>
      <div className="ix-note">{FACT_STATUS_TEXT[status] || '事实引用状态未知，不能据此作业务结论'}</div>
      {rows.filter(ref => ref && ref.relation === 'WINDOW_CONTEXT').map((ref) => {
        const bound = ['systemKey', 'producer', 'sessionId'].every(key => typeof ref[key] === 'string' && ref[key].trim() === ref[key] && ref[key]);
        const params = bound ? new URLSearchParams({ sessionId: ref.sessionId, systemKey: ref.systemKey, producer: ref.producer }) : null;
        return (
          <div key={ref.refId} className="ix-finding__foot" data-fact-ref={ref.refId}>
            {ref.eventType} · {ref.systemKey} / {ref.producer} · {ref.occurredAt}{' '}
            {bound && canReadSessions && <a href={`${sessionPath}?${params.toString()}`} onClick={(event) => {
              event.preventDefault();
              openSessionReplay(ref.sessionId, { systemKey: ref.systemKey, producer: ref.producer });
            }}>查看事实会话</a>}
          </div>
        );
      })}
    </section>
  );
}

/**
 * 仅历史参考行。
 *
 * ★ 渲染的是 `referenceSeverity` 而**不是** `severity` —— 后端参考分区没有 `severity` 字段。
 *   若在此处写 `insight.severity || 'LOW'` 之类的兜底，就等于给历史点补出一个「当前严重度」，
 *   把 I-29 的防误读闸门从内部拆掉。缺少该字段时应显示「参考」而不是任何严重度。
 *
 * ★ 视觉上也必须与「当前异常」区分：参考行用**描边**徽标（`.ix-sev--ghost`）+ 琥珀色条，
 *   而当前异常用**实心**徽标 + 严重度色 —— 如果两族都用实心红/橙徽标，
 *   运维扫一眼色就分不出哪条现在要动手。
 */
function ReferenceRow({ reference, links }) {
  const evidence = reference.evidence && typeof reference.evidence === 'object' ? reference.evidence : {};
  const valueText = formatMetricValue(
    typeof evidence.value === 'number' ? evidence.value : null,
    evidence.unit,
    evidence.displayUnit
  );
  const ageText = reference.ageText || formatObservedAge(reference.ageSeconds) || '未知';
  const isRisk = reference.thresholdStatus === 'RISK';

  return (
    <div
      className="ix-finding"
      data-testid={`governed-reference-${reference.metricId}`}
      data-reference-only="1"
      data-threshold-status={reference.thresholdStatus || ''}
      style={{ '--ix-accent': '#fa8c16' }}
    >
      <div className="ix-finding__head">
        <span className="ix-sev ix-sev--ghost" data-testid={`governed-reference-${reference.metricId}-badge`}>
          仅历史参考
        </span>
        <span className="ix-finding__id">{reference.metricId}</span>
        <span className="ix-finding__meta">
          {reference.category}
          {reference.ownerDomain ? ` · 责任方 ${reference.ownerDomain}` : ''}
        </span>
        <span className="ix-finding__value">
          当时 {reference.thresholdStatus}（参考档 {reference.referenceSeverity}）· {evidence.statistic}{' '}
          {valueText} · 最新点 {ageText}
        </span>
      </div>

      <div className="ix-finding__conclusion">{reference.conclusion}</div>

      {reference.recommendedAction && (
        <div className="ix-finding__line">建议：{reference.recommendedAction}</div>
      )}
      {reference.reviewCondition && (
        <div
          className="ix-finding__foot"
          data-testid={`governed-reference-${reference.metricId}-review`}
        >
          {reference.reviewCondition}
        </div>
      )}
      {isRisk && (
        <div className="ix-finding__foot">
          注：「当时 RISK」是历史事实，不构成当前告警；排期请以恢复产出为先。
        </div>
      )}
      {/* ★ 历史参考行**只给下钻链接，不给处置动作**：它没有「当前待办」语义，
          给它一个「确认」按钮等于把历史事实升格成当前工单。
          下钻仍是必要的 —— 运维要能一步查到该指标现在的样子（AIINS-E2E-02）。 */}
      {links.length > 0 && (
        <div
          data-testid={`governed-reference-${reference.metricId}-links`}
          style={{ marginTop: 4, display: 'flex', gap: 10, fontSize: 11 }}
        >
          {links.map((link) => (
            <button
              type="button"
              className="ix-action-link"
              key={link.kind || link.href}
              data-testid={`governed-reference-${reference.metricId}-link-${link.kind}`}
              data-href={link.href}
              onClick={() => sw(link.href)}
            >
              {link.label}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}

/** 数据待办表：六桶恒定存在，计数为 0 的桶不渲染（保留在契约里供对账）。 */
function BacklogTable({ backlog }) {
  if (!backlog) {
    return (
      <Alert
        type="warning"
        showIcon
        data-testid="governed-backlog-missing"
        message="未取到数据待办分区"
        description="无法区分「指标缺口」与「业务健康」，因此本区不显示任何缺口计数。"
      />
    );
  }
  const rows = Array.isArray(backlog.rows) ? backlog.rows : [];
  const nonEmpty = rows.filter((row) => row.count > 0);

  return (
    <div
      data-testid="governed-backlog-table"
      data-total={backlog.total}
      data-bucketed={backlog.bucketed}
      data-auto-judged={backlog.autoJudged}
    >
      {/* 对账说明：三个数相加 = 覆盖项数，据此核对缺口未被少算 */}
      <div className="ix-note" style={{ marginBottom: 8 }}>
        目录覆盖 {backlog.total == null ? '—' : backlog.total} 项；缺口 {backlog.bucketed == null ? '—' : backlog.bucketed} 项；
        另 {backlog.autoJudged == null ? '—' : backlog.autoJudged} 项可自动判定、无需处理
        （三者相加恒等于覆盖项数，据此可核对缺口未被少算）。
      </div>
      {nonEmpty.length === 0 ? (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={<span style={{ fontSize: 12 }}>没有登记中的缺口</span>}
        />
      ) : (
        <div className="ix-backlog">
          {nonEmpty.map((row) => (
            <div
              className="ix-backlog__row"
              key={row.key}
              data-testid={`governed-backlog-${row.key}`}
              data-count={row.count}
            >
              <span className="ix-backlog__count">{row.count}</span>
              <div style={{ minWidth: 0 }}>
                <div className="ix-backlog__label">{row.label}</div>
                <div className="ix-backlog__meta">
                  {row.ownersText ? `责任域：${row.ownersText}` : '责任域未标注'}
                  {row.metricIds.length > 0 ? ` · 例：${row.metricIds.slice(0, 4).join('、')}` : ''}
                </div>
                {row.nextStep && <div className="ix-backlog__next">下一步：{row.nextStep}</div>}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

const SEVERITY_TONE = {
  HIGH: { bg: '#fff2f0', border: '#ffccc7', solid: '#ff4d4f' },
  MEDIUM: { bg: '#fff7e6', border: '#ffe7ba', solid: '#fa8c16' },
  LOW: { bg: '#e6f7ff', border: '#91d5ff', solid: '#1677ff' },
};

export default InsightGovernedFindings;
