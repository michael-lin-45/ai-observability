import React from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { useAuth } from '../security/AuthContext';
import { Chip, ChipRow, Footnote, Stat, Verdict } from './insightPresentation';
import { phrase } from '../i18n/phrases';
import { formatCalendarDateTime } from '../utils/time';
import '../styles/insightConsole.css';

/**
 * InsightReadinessBar — 统一快照的「覆盖 / 新鲜度 / 规则覆盖」摘要条（设计 39 §2.2.2、§5 智能诊断、I-09）。
 *
 * 它为什么必须存在：
 *   - I-09：顶栏「数据健康」徽章只反映服务探针，**不能**用来判断业务数据健康；
 *     目录覆盖与新鲜度必须在洞察页自己显出来。
 *   - §2.2.2：现场 44 项有值但**全部为历史值**（最新点 12.5h 前）。页面**不得**渲染成健康、
 *     也不得渲染成空白，必须把「近 12h 无新受治理点」作为首要数据待办暴露。
 *   - I-29：真实数据下 `topInsights` 恒为空（有值项全 STALE）。本摘要条承担「N 项有值但已过期、
 *     仅历史参考」的出口，避免用户把空白当成"系统坏了/没事"。
 *   - I-16：只读挂点必须挂 `data-loading`；LOADING 期间**禁止**显示 `0/6` 这类会被读成
 *     「来源全挂」的数字，须显示"加载中"。
 *
 * ── UI 重设计（2026-09-18）：从「一句话说三件事」改成「一行结论 + 一排筹码」──────────────
 * 改版前这段区域是**一个填充色格子里的整段 12px 白文**（主人的原话：
 * 「一个格子那么多文字」）。它信息没错，但**不可扫读**：读者必须先逐字读完
 * 三个并列事实（已过期 N 项 / 日批周批 M 项 / 最新点多久前），才能知道结论是什么。
 *
 * 改版后固定三档层次，任何新信息都必须落进其中一档：
 *   ① **结论行**（14px/600，带状态点）——一句话说清「本窗能不能判」；
 *   ② **筹码行**（11.5px 紧凑标签）——每个筹码只装**一个**事实，可数可对齐；
 *   ③ **脚注行**（11px 等宽灰）——版本号与快照 ID。
 * 三档之外不再有第四种字号，长依据一律换成筹码或移进 `title`。
 * ────────────────────────────────────────────────────────────────────────
 *
 * 呈现纪律：
 *   - 不用「正常 / 健康」字样（全部 STALE 时业务健康无从判定）；
 *   - 不把单项值拼成"全业务健康"；
 *   - `fresh` 为 0 时如实显示 0，但要与"已过期 N 项"并列，避免被读成"什么都没有"。
 */

/** 秒 → 人话。`-1`/负数表示窗口内没有任何受治理点，不是"0 秒前"。 */
export function formatObservedAge(seconds) {
  if (seconds == null || Number.isNaN(seconds) || seconds < 0) {
    return null;
  }
  if (seconds < 60) {
    return `${Math.round(seconds)} 秒前`;
  }
  if (seconds < 3600) {
    return `${Math.round(seconds / 60)} 分钟前`;
  }
  if (seconds < 86400) {
    return `${(seconds / 3600).toFixed(1)} 小时前`;
  }
  return `${(seconds / 86400).toFixed(1)} 天前`;
}

const ACCESS_MESSAGES = {
  unauthenticated: { title: '登录已失效', description: '请重新登录后读取洞察快照。' },
  forbidden: { title: '洞察快照访问被拒绝', description: '请核对当前账号的洞察读取权限和所选系统范围。' },
  scope: { title: '所选系统范围无法读取', description: null },
  'scope-pending': { title: '系统范围尚未就绪', description: null },
};

function InsightWindowStatus({ window, loading, reload }) {
  const fromText = formatCalendarDateTime(window?.from);
  const toText = formatCalendarDateTime(window?.to);
  const to = Date.parse(window?.to);
  const stepMinutes = typeof window?.step === 'string' && /^(\d+)m$/.exec(window.step);
  const minutes = stepMinutes ? Number(stepMinutes[1]) : 0;
  const next = minutes > 0 ? new Date(to + minutes * 60_000) : null;
  const nextText = formatCalendarDateTime(next);
  return (
    <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'start', gap: '6px 12px', justifyContent: 'space-between' }}>
      <div data-testid="insight-window">
        {fromText && toText ? (
          <>
            <div>
              <strong>已闭合查询窗口</strong>{' '}
              <time dateTime={window.from}>{fromText}</time>
              {' 至 '}<time dateTime={window.to}>{toText}</time>
              {'（北京时间）'}
            </div>
            {nextText && (
              <div className="ix-note">
                每 {minutes} 分钟闭合一个时间桶。截止之后的新样本，最早可在{' '}
                <time dateTime={next.toISOString()}>{nextText}</time>
                {' 闭合后重新读取。顶部切换周期可查看更早或更近的已闭合数据。'}
              </div>
            )}
          </>
        ) : <span className="ix-note">快照未返回查询窗口起止时间。</span>}
      </div>
      <Button size="small" onClick={reload} loading={loading}>重新读取快照</Button>
    </div>
  );
}

const InsightReadinessBar = () => {
  const { hasPermission } = useAuth();
  const canRecompute = hasPermission('OBS_INSIGHT_ACTION');
  const { loading, error, errorKind, notices, dataReadiness, coverage, catalogVersion, ruleVersion, snapshotId, window, reload, refresh } =
    useInsightSnapshot();

  // ① LOADING：只报"加载中"，绝不显示会被误读的数字（I-16）
  if (loading && !dataReadiness) {
    return (
      <div
        className="ix-scope ix-band ix-band--info"
        data-loading="1"
        data-testid="insight-readiness"
        data-verdict="pending"
      >
        <Verdict
          tone="info"
          title="统一快照加载中"
          sub={`覆盖 ${coverage.length || '?'} 项目录，待返回`}
        />
        {/* 刻意不渲染任何 Stat：数值一旦出现就会被读成"已定论"（I-16） */}
      </div>
    );
  }

  // ② ERROR：加载失败要说清是"没拿到数"，不是"确实没有数"
  //    ★ 状态合同：失败用独立的 `error`，**不得归入 `none`**（那会被读成"确实判不了"）。
  if (error && !dataReadiness) {
    const accessMessage = ACCESS_MESSAGES[errorKind];
    return (
      <div className="ix-scope" data-loading="0" data-testid="insight-readiness" data-verdict="error">
        <Alert
          type="error"
          showIcon
          style={{ borderRadius: 8 }}
          message={accessMessage?.title || '统一快照加载失败'}
          description={accessMessage ? accessMessage.description || error : `${error}。没拿到数，请重新读取快照。`}
          action={!accessMessage && (
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
              <Button size="small" onClick={reload}>重新读取快照</Button>
              {canRecompute && <Button size="small" onClick={refresh}>重算快照</Button>}
            </div>
          )}
        />
      </div>
    );
  }

  const ready = dataReadiness || {};
  const total = ready.coverageDenominator ?? coverage.length;
  const waiting = ready.waiting ?? 0;
  const withValue = ready.withValue ?? 0;
  const stale = ready.stale ?? 0;
  const fresh = ready.fresh ?? 0;
  const ruleDefined = ready.ruleDefined ?? 0;
  const ageText = formatObservedAge(ready.latestMetricAgeSeconds);
  /**
   * ★ 判据是「当窗可判定的规则数」，**不是** `fresh === 0`。
   *   实测现场 `fresh=2`（USG-016/017 的 SLA 是日批/周批，12h 年龄仍判 FRESH），
   *   若按 `fresh === 0` 判定，本提示在最需要它的场景下**根本不出现** ——
   *   等于把「当前没有任何可判定的结论」静默成健康。后端 `ruleDefined` 才是该事实的真值。
   */
  const noCurrentJudgement = withValue > 0 && ruleDefined === 0;
  const noObservation = withValue === 0;

  /**
   * 结论行三态（LOADING 已在上面单独返回，故此处只剩「能判 / 不能判 / 无点」）。
   * ★ 第三态（无点）必须与第二态（有值但判不了）分开：前者要排查采集，
   *   后者要排查产出链路，运维动作完全不同。
   */
  const tone = noCurrentJudgement ? 'warn' : noObservation ? 'info' : 'ok';
  const verdictTitle = noCurrentJudgement
    ? '本窗没有可形成当前结论的判定'
    : noObservation
      ? '本窗没有有效观测点'
      : `本窗可自动判定 ${ruleDefined} 项`;
  /**
   * ★ 2026-10-20 二次修正（第一版仍不严谨，主人指出）：
   *   第一版用 `stale >= withValue` 写「全部超出」，并退化为「其中 N 项已过期」。
   *   两种写法都在**推断集合包含关系**，而这两个数根本不是包含关系：
   *     `withValue` = |{ row | value != null }|   —— 含 queryStatus=NO_DATA 但带默认值的项
   *     `stale`     = |{ row | queryStatus = STALE }|
   *   两集合可交叉且互不包含（过期项里可能有空值；有值项里可能有无数据）。
   *   ⇒ 只要不逐行算交集，就**不能**说「全部」或「其中」。
   *   本版改为**并列陈述**：两个数字各自描述自己的集合，不做任何归属推断。
   *   （要保留「有值项是否全部过期」的强调，须从同一份完整 overview 逐行算交集；
   *     不得用某个 Tab 的局部切片代替全目录。本轮不做。）
   */
  const staleClause = stale > 0 ? ` · 查询状态为过期 ${stale} 项` : '';
  const verdictSub = noCurrentJudgement
    ? `有值 ${withValue} 项${staleClause}`
    : noObservation
      ? '已闭合窗口内暂无可用观测值'
      : '已按目录阈值完成自动判定';

  /**
   * ★ 2026-10-20 修正：原文「只要有 ageText 就写『已超出多数指标的新鲜度 SLA』」，
   *   等于把任何年龄（实测全目录最新点仅 159 秒）都读成「多数指标过期」。
   *   第二版曾改「全目录最新点；另有 N 项已超」——「另有」同样暗含包含关系，一并去掉。
   *   本格里**只陈述年龄本身**；过期项数由下方筹码独立陈述，各格不互相推断。
   */
  const ageHint = ageText ? '源级更新时间，不代表观测桶时间' : '源级更新时间未知';

  return (
    <div
      className={`ix-scope ix-band ix-band--${tone}`}
      data-loading={loading ? '1' : '0'}
      data-testid="insight-readiness"
      data-verdict={ruleDefined > 0 ? 'auto' : 'none'}
      data-snapshot-id={snapshotId || ''}
    >
      <InsightWindowStatus window={window} loading={loading} reload={reload} />
      <Verdict tone={tone} title={verdictTitle} sub={verdictSub} testId="readiness-verdict" />

      {/* ② 四个指标格。数值的只读挂点（`-num`）是 E2E 精确比对点，**不得改名或合并**。 */}
      <div className="ix-stats">
        <Stat
          label="目录覆盖"
          value={`${ready.coverageNumerator ?? coverage.length} / ${total}`}
          hint={waiting > 0 ? `其中 ${waiting} 项等待外部/上游` : '全部已接入'}
          testId="readiness-coverage"
        />
        <Stat
          label="窗口内可取值"
          value={withValue}
          hint={`新鲜 ${fresh} · 已过期 ${stale}`}
          tone={noCurrentJudgement ? 'warn' : 'neutral'}
          testId="readiness-with-value"
        />
        <Stat
          label="采集更新时间"
          value={ageText || '未知'}
          hint={ageHint}
          tone={noCurrentJudgement ? 'warn' : 'neutral'}
          testId="readiness-age"
        />
        <Stat
          label="自动判定"
          value={`${ruleDefined} 项可判`}
          hint={`规则表 ${ready.ruleCount ?? 0} 条`}
          tone="muted"
          testId="readiness-rules"
        />
      </div>

      {/* ③ 过期数据必须显式说明"仅历史参考"，不得被读成当前健康/当前异常（§4.2）。
          改版要点：三个并列事实拆成三个筹码，结论与理由各占一行**短句**。 */}
      {noCurrentJudgement ? (
        <div data-testid="readiness-stale-notice" style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
          <div style={{ fontSize: 12.5, color: '#ad4e00', fontWeight: 600 }}>
            本窗没有任何可形成当前结论的判定（自动判定 {ruleDefined} 项）
          </div>
          <ChipRow testId="readiness-stale-chips">
            <Chip tone="warn" v={<><b>{stale}</b> 项已过期</>} title="查询状态为 STALE 的项数；与「窗口内可取值」不是同一集合，不代表这些项都取了值" />
            <Chip tone="plain" v={<><b>{fresh}</b> 项状态新鲜</>} title="查询状态为 FRESH 的项数；与采集周期（日批 36 小时、周批 8 天）不是同一件事" />
            <Chip tone="plain" v={<>采集更新时间 <b>{ageText || '未知'}</b></>} title="最新源级更新时间距现在多久；不是最近观测桶时间" />
          </ChipRow>
          <div style={{ fontSize: 12, color: 'var(--ix-text-2)' }}>
            {stale > 0 && (
              <>超过新鲜度门限的观测仅供历史参考，扩大周期也不生成当前告警或健康结论。获取新的观测点后再重新读取。</>
            )}
            {' '}采集更新时间 {ageText || '未知'}。可在数据待办查看新鲜度、样本门及采集来源。
          </div>
        </div>
      ) : null}

      {/* ④ 归一层透传的 notices 一条都不能吞（每条即一个筹码，长文案仍完整保留在文本里） */}
      {notices.length > 0 ? (
        <ChipRow testId="readiness-notices">
          {notices.map((n) => (
            <Chip key={n} tone="danger" v={n} />
          ))}
        </ChipRow>
      ) : null}

      {/* ⑤ 版本与快照 ID：必须**可见**（E2E 明确要求摘要条含 catalogVersion / ruleVersion），
             但只配脚注这一档字号 —— 它们是「要能查」而不是「要读」的信息。
             ★ I-73：生成器版本同属「结论可复现」三要素之一（§4.2 每条洞察都带 generatorVersion），
             后端四处输出它而页面此前零消费 —— 版本不可见 ⇒ 结论不可复现，这里补上唯一展示出口。 */}
      <details><summary>{phrase('快照详情')}</summary><Footnote
        items={[
          { key: 'catalog', label: '目录', value: catalogVersion || '-', testId: 'readiness-catalog-version' },
          { key: 'rule', label: '规则', value: ruleVersion || '-', testId: 'readiness-rule-version' },
          { key: 'gen', label: '生成器', value: ready.generatorVersion || '-', testId: 'readiness-generator-version' },
          { key: 'snap', value: snapshotId || '-', testId: 'readiness-snapshot-id' },
        ]}
      /></details>
    </div>
  );
};

export default InsightReadinessBar;
