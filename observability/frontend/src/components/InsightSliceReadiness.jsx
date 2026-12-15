import React, { useState } from 'react';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * InsightSliceReadiness — 单 Tab 的「本窗口径」紧凑摘要（P2-4 新增）。
 *
 * ★ 为什么要把原来的长句卡换掉（2026-09-18 UI 评审）：
 *   原实现是一整段连续中文，例如
 *     「44 项指标有值，但本窗没有任何可形成当前结论的判定（自动判定 0 项）：其中 42 项已过期
 *       （最新点 21.1 小时前）、2 项属日报/周批节奏。本页按设计不生成当前告警或健康结论，
 *       仅供历史参考；请先排查受治理产出链路（metric_fact / 录制规则）近 12 小时无新点的原因。」
 *   一屏内没有任何视觉锚点，读者无法在 2 秒内回答「这一窗到底能不能判」。而它的**每一句都是有据的**，
 *   所以问题不在内容而在**排布**：把「数」提成筹码（chip）、把「判」提成一行结论、
 *   把「为什么」下沉为可展开，信息量不减而密度可读。
 *
 * ★ 三条不可省的诚实性约束（任何视觉调整都不得违反，均有用例钉住）：
 *   1. **缺省不是 0**：加载中一律显示 `—`；`ruleDefined=0` 不得渲染成「可自动判定 0 项」（I-40）。
 *   2. **观察项不是「正常」**：目录未定义阈值的项必须显式声明「不产出正常/异常判定」。
 *   3. **缺口不是分母**：`SCANNED_UNDEFINED`（扫过但无规则）单列点名，不计入受治理分母（I-39）。
 *
 * ── UI 重设计 2026-09-18（第二轮：接上 `ix-*` 排版层）────────────────────────
 *   上一轮已把「一段长句」拆成「5 个数 + 一行结论 + 两行声明」，但**仍是一套内联 style**，
 *   与页面其它区块的字号/间距各写各的 ⇒ 同一屏里「哪个是同一档信息」看不出来。
 *   本轮改为消费 `ix-*` 类：5 个数走 `.ix-stats`（标签小字 + 数值 20px 等宽），
 *   结论行与两条声明各占独立一档。**所有 `data-*` 挂点与文本零改动**。
 *
 * @param {object} props
 * @param {string} props.testIdPrefix       测试挂点前缀（`funnel` / `satisfaction` / …）
 * @param {object} props.counts             `{slice, governed, withValue, waiting, unavailable, noData, observationOnly, stale, undefinedRule}`
 * @param {string[]} [props.unruledIds]     扫过但无规则的指标 ID（点名用）
 * @param {'pending'|'none'|'auto'} props.verdict
 * @param {object} props.snapshot           `{snapshotId, range, catalogVersion, ruleVersion}`
 * @param {boolean} props.pending           LOADING / REFRESHING 期间为 true
 * @param {string} [props.error]             切片读取失败时不展示本窗计数
 * @param {React.ReactNode} [props.children] 额外的说明行（放「本 Tab 特有的口径提示」）
 */
export default function InsightSliceReadiness({
  testIdPrefix,
  counts,
  unruledIds = [],
  verdict,
  snapshot,
  pending,
  error,
  children,
}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const [expanded, setExpanded] = useState(false);
  if (error) return null;
  const c = counts || {};
  const num = (v) => (pending ? '—' : (v ?? 0));
  const gapCount = num((c.waiting ?? 0) + (c.unavailable ?? 0) + (c.noData ?? 0));
  // 默认态只占一行：6 个 Tab 顶部各摆一块五数筹码 + 三行声明，首屏全被"元数据"吃掉；点击可展开查看。
  const compact = !diagnostics;
  const collapsed = compact && !expanded;

  return (
    <div
      className="ix-card ix-readiness"
      data-testid={`${testIdPrefix}-readiness`}
      data-verdict={verdict}
      /* ★ 计数既要能给人看（下面的筹码），也要能给测试**精确比对**：
         文案子串断言会在措辞微调时假红，而数值比对不会。加载中一律空串，不编造 0（I-40）。 */
      data-slice={pending ? '' : (c.slice ?? 0)}
      data-governed={pending ? '' : (c.governed ?? 0)}
      data-with-value={pending ? '' : (c.withValue ?? 0)}
      data-waiting={pending ? '' : (c.waiting ?? 0)}
      data-observation-only={pending ? '' : (c.observationOnly ?? 0)}
      data-gap={pending ? '' : (c.waiting ?? 0) + (c.unavailable ?? 0) + (c.noData ?? 0)}
      data-rule-defined={pending ? '' : (c.governed ?? 0)}
      data-stale={pending ? '' : (c.stale ?? 0)}
      data-unruled={pending ? '' : (c.undefinedRule ?? 0)}
    >
      {compact && (
        <button
          type="button"
          className="ix-inline-status ix-action-link"
          data-testid={`${testIdPrefix}-readiness-compact`}
          data-compact={collapsed ? '1' : '0'}
          aria-expanded={expanded}
          onClick={() => setExpanded((v) => !v)}
          style={{ background: 'none', border: 0, padding: 0, textAlign: 'left', cursor: 'pointer' }}
        >
          {phrase('指标有值 {0} 项 / 缺口 {1}', [num(c.withValue), gapCount])}
          {' · '}
          {phrase(expanded ? '收起快照与历史参考' : '展开快照与历史参考')}
        </button>
      )}
      <div hidden={collapsed} data-testid={`${testIdPrefix}-readiness-detail`}>
      {/* ── 指标格行：五个同档的数（都是「这一窗有多少项」），一屏内可扫 ── */}
      <div className="ix-stats">
        <Chip label={phrase('切片')} value={num(c.slice)} hint={phrase('本 Tab 规则覆盖的目录项')} />
        <Chip label={phrase('可判定口径')} value={num(c.governed)} hint={phrase('有判定规则、可产出结论的项')} />
        <Chip label={phrase('有值')} value={num(c.withValue)} hint={phrase('当窗拿到数（0 也算有值）')} />
        <Chip label={phrase('观察项')} value={num(c.observationOnly)} hint={phrase('目录未定义阈值，只呈现不判定')} />
        <Chip
          label={phrase('缺口')}
          value={num((c.waiting ?? 0) + (c.unavailable ?? 0) + (c.noData ?? 0))}
          hint={phrase('等外部源 / 没拿到数 / 当窗无观测点')}
          tone="warn"
        />
      </div>

      {/* ── 结论行：一句话回答「这一窗能不能判」 ──
          ★ 文本一字未改（E2E 直接比对这一段），只换档次。 */}
      <div
        className={
          verdict === 'none' ? 'ix-readiness__verdict ix-readiness__verdict--none' : 'ix-readiness__verdict'
        }
        data-testid={`${testIdPrefix}-verdict`}
        data-verdict={verdict}
      >
        {verdict === 'pending' && phrase('本窗数据尚未取到，不给出任何判定。')}
        {/* ★ I-61：措辞必须全站一份。此前本组件写「本窗**没有**…另有 N 项有观测值」，
            而页头摘要条 / 受治理判定区 / 两个 Tab 的内联件写「本窗**没有任何**…窗口内可取值 N 项」
            —— 同一个事实同一产品里两种说法。此处按**多数派**收敛（4 处 vs 1 处），
            而不是去改 4 个调用方（那样还要同步 4 处用例，纯属自找返工）。 */}
        {verdict === 'none' && (
          <>
            {phrase('本窗没有任何可形成当前结论的判定（自动判定 0 项，窗口内可取值 {0} 项）—— 有值不等于能出当前结论，此处不给出可用性判定。', [c.withValue ?? 0])}
          </>
        )}
        {verdict === 'auto' && <>{phrase('本窗可自动判定 {0} 项。', [c.governed ?? 0])}</>}
      </div>

      {/* ── 观察项声明：把「未定义阈值」与「没问题」分开（最容易的误读） ── */}
      {!pending && (c.observationOnly ?? 0) > 0 && (
        <div className="ix-readiness__note" data-testid={`${testIdPrefix}-observation-only`}>
          {phrase('{0} 项目录未定义阈值（观察项）⇒ 只呈现观测值，不产出「正常 / 异常」判定。', [c.observationOnly])}
        </div>
      )}

      {/* ── 缺口点名：扫过但无规则的项不进分母（I-39） ── */}
      {!pending && (c.undefinedRule ?? 0) > 0 && (
        <div
          className="ix-readiness__note ix-readiness__note--warn"
          data-testid={`${testIdPrefix}-unruled`}
        >
          {phrase('另有 {0} 项目录已扫描但尚无任何判定规则', [c.undefinedRule])}
          {unruledIds.length > 0 ? `（${unruledIds.join('、')}）` : ''}{phrase('，未计入上面的受治理分母。')}
        </div>
      )}

      {children}

      {/* ── 信封：同窗同版本的凭据，小字不抢视线 ── */}
      <details className="ix-footnote" data-testid={`${testIdPrefix}-envelope`}>
        <summary>{phrase('快照详情')}</summary>
        {snapshot?.snapshotId || '—'} · {phrase('窗')} {snapshot?.range || '—'} · {phrase('目录')}{' '}
        {snapshot?.catalogVersion || '—'} · {phrase('规则')} {snapshot?.ruleVersion || '—'}
      </details>
      </div>
    </div>
  );
}

/**
 * Chip —— 指标格：标签（配角）在上、数值（主角）在下，`title` 承载「这个数是什么口径」。
 *
 * ★ 为什么从「label 在左、value 在右」改成上下：五个数的 label 长度不同
 *   （「切片」2 字 vs 「可判定口径」5 字），左右排列会让每个数值的基线**逐格右移**，
 *   横向扫读时眼睛要一格格重找起点；上下排列后所有数值落在同一条水平线上。
 */
function Chip({ label, value, hint, tone }) {
  const cls =
    tone === 'ok' ? 'ix-stat ix-stat--ok' : tone === 'warn' ? 'ix-stat ix-stat--warn' : 'ix-stat';
  return (
    <div className={cls} title={hint}>
      <div className="ix-stat__label">{label}</div>
      <div className="ix-stat__value">{value}</div>
    </div>
  );
}
