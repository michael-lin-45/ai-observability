import React from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import PermissionGate from './PermissionGate';
import { useAuth } from '../security/AuthContext';
import { Chip, ChipRow, Footnote, Stat, Verdict } from './insightPresentation';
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

/** 这里的「重试」会先 POST /ai/insights/v2/refresh 重算快照 ⇒ 写侧动作（后端判 OBS_INSIGHT_ACTION）。 */
const INSIGHT_ACTION_PERMISSION = 'OBS_INSIGHT_ACTION';

const InsightReadinessBar = () => {
  const { hasPermission } = useAuth();
  const canAct = hasPermission(INSIGHT_ACTION_PERMISSION);
  const { loading, error, notices, dataReadiness, coverage, catalogVersion, ruleVersion, snapshotId, refresh } =
    useInsightSnapshot();

  // ① LOADING：只报"加载中"，绝不显示会被误读的数字（I-16）
  if (loading && !dataReadiness) {
    return (
      <div className="ix-scope ix-band ix-band--info" data-loading="1" data-testid="insight-readiness">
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
  if (error && !dataReadiness) {
    return (
      <div className="ix-scope" data-loading="0">
        <Alert
          type="error"
          showIcon
          style={{ borderRadius: 8 }}
          message="统一快照加载失败"
          description={<span>{error}　—　此为「没拿到数」，不代表「确实没有数」。</span>}
          action={
            <PermissionGate allowed={canAct} code={INSIGHT_ACTION_PERMISSION}>
              <Button size="small" onClick={() => refresh()}>
                重试
              </Button>
            </PermissionGate>
          }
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
  const verdictSub = noCurrentJudgement
    ? `${withValue} 项有值 · 全部超出新鲜度 SLA`
    : noObservation
      ? '该窗口内没有任何受治理观测点'
      : '已按目录阈值完成自动判定';

  return (
    <div
      className={`ix-scope ix-band ix-band--${tone}`}
      data-loading={loading ? '1' : '0'}
      data-testid="insight-readiness"
      data-snapshot-id={snapshotId || ''}
    >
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
          label="最新受治理点"
          value={ageText || '窗口内无点'}
          hint={ageText ? '已超出多数指标的新鲜度 SLA' : '该窗口没有任何受治理观测点'}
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
            <Chip tone="warn" v={<><b>{stale}</b> 项已过期</>} title="取值存在，但最新受治理点已超出该指标的新鲜度 SLA" />
            <Chip tone="plain" v={<><b>{fresh}</b> 项属日批/周批节奏</>} title="这些指标的采集周期本就是日批或周批，年龄大不代表断流" />
            <Chip tone="plain" v={<>最新点 <b>{ageText || '未知'}</b></>} title="全目录最新的受治理点距现在多久" />
          </ChipRow>
          <div style={{ fontSize: 12, color: 'var(--ix-text-2)' }}>
            本页按设计<strong>不生成当前告警或健康结论</strong>，仅供历史参考。
            待排查：受治理产出链路（metric_fact / 录制规则）近 12 小时无新点。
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
      <Footnote
        items={[
          { key: 'catalog', label: '目录', value: catalogVersion || '-', testId: 'readiness-catalog-version' },
          { key: 'rule', label: '规则', value: ruleVersion || '-', testId: 'readiness-rule-version' },
          { key: 'gen', label: '生成器', value: ready.generatorVersion || '-', testId: 'readiness-generator-version' },
          { key: 'snap', value: snapshotId || '-', testId: 'readiness-snapshot-id' },
        ]}
      />
    </div>
  );
};

export default InsightReadinessBar;
