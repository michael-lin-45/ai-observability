import React, { useState, useEffect, useCallback, useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Spin from 'antd/es/spin';
import { AimOutlined, ThunderboltOutlined } from '@ant-design/icons';
import {
  fetchInsightsReport, fetchRootCause, fetchInsightsActions, refreshInsights,
} from '../api/client';
import { isEmpty } from '../services/insightAdapters';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import PermissionGate from './PermissionGate';
import { useAuth } from '../security/AuthContext';
import { DemoBadge } from './InsightKpiCard';
import InsightGovernedFindings from './InsightGovernedFindings';
import { formatBeijingTime } from '../utils/time';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useScopedQuery } from '../hooks/useScopedQuery';
// 两个**经运行态对账确认仍有真值**的旧引擎区块
import { ActionList, SlowSessionTable } from './DiagnosisCockpit';
import { Chip, CodeText, Records, SectionTitle } from './insightPresentation';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import '../styles/insightConsole.css';

/**
 * DiagnosisUnified — 整合后的「智能诊断」统一视图。
 *
 * ★ 本 Tab 的权威口径区是 `InsightGovernedFindings`（统一证据快照 v2，与页头同窗同 `snapshotId`）。
 *   旧洞察引擎（v1 接口）**只保留经对账证明仍有真值的两个区块**，其余停用。
 *
 * ── P2 收尾：旧引擎六区块逐项对账结果（2026-09-18，本机 9090 实测）────────────────
 * 设计 39 §6 第 3 步要求「逐项对账完成后停用」。对账第一件事是拿到现状事实，
 * 实测证据见 `tmp/test/p24-legacy-blocks.txt` 与 `tmp/test/p24-report-shape.json`。
 *
 * | 旧区块 | 接口 | 运行态实测 | 裁决 |
 * |---|---|---|---|
 * | 优先行动 TOP5 | `/ai/insights/actions` | 1 条 `act-data-readiness`（「证据不足，未生成业务健康结论」） | **保留** |
 * | 慢会话根因表 | `/ai/insights-report` → `slowSessions` | `triggered=true`、5 行真实会话（时长/轮次/意图流） | **保留** |
 * | 三类瓶颈卡 | `/ai/insights/bottlenecks` | 3 条，`value` **全为 null**；且其中 QLT-025、BUS-020 在目录里是 `WAITING_EXTERNAL` | **停用** |
 * | 诊断摘要四卡 | `/ai/insights-report` → `risks` | 响应里**根本没有 `risks` 键**（顶层 11 键无此项）⇒ 四卡恒为空壳 | **停用** |
 * | Agent 散点 | `/ai/agent-performance` | `kpis.totalCalls=0`、`tables/boxplots/scatters` 全空 | **停用** |
 * | 不满意共性表 | `/ai/insights/unsatisfied` | `unsatisfied=0 / clusters=[]`，只有 `total=529` 没有「未评会话」数 | **停用** |
 *
 * 停用三类瓶颈卡的理由值得单独写清：它的卡片标题字面就是「性能瓶颈 / 准确率问题 / 转化瓶颈」，
 * 即**宣称了当前瓶颈**；而三条的 `value` 全为 null，其中两条（QLT-025 改写准确率、BUS-020 办结率）
 * 在目录里是 `WAITING_EXTERNAL` —— 设计 §7 验收门槛明确「WAITING_*、NO_DATA、STALE 不得生成
 * 当前业务健康结论」。把等待项列成「瓶颈」正是该条要防的事。
 *
 * 停用不满意共性表同理：`total=529 / unsatisfied=0` 会把「529 个会话里绝大多数**从未评分**」
 * 读成「不满意率 0%」。用户反馈的权威口径在满意度 Tab（回答级受治理切片 + 会话级评价需带未评样本）。
 *
 * 停用的四块**不是悄悄消失**：下方 `legacy-suspended-blocks` 逐条写明停用原因与所需数据合同，
 * 便于复核与将来恢复。若恢复其中任何一块，必须同时恢复它被停用前的那条诚实性约束
 * （例如四卡恢复时必须回到 AIINS-P0-07：来源为空不得标「实时」）。
 * ────────────────────────────────────────────────────────────────────────
 *
 * ★ 摘要条（AIINS-P0-07 继续生效）：文案由「来源就绪 N/N + 本页真实加载时刻」组成，
 *   删除写死的「更新于 2 分钟前 · 基于近 6h 数据 · 自动扫描 6 个 TAB 指标」；
 *   LOADING 与 NO_DATA 分开（加载中不得宣称「就绪 0/N」）。
 */
/**
 * 旧引擎四块停用记录（P2 收尾 #24）。
 *
 * ★ 为什么抽成模块级常量而不是散在 JSX 里：这四条**每一条都是对账结论**，
 *   第 2 栏（依据）与第 3 栏（恢复条件）必须成对出现 —— 只写「停用了」而不写
 *   「什么条件下能装回来」，半年后没人敢动它。写成结构化数据后，
 *   三栏对齐由渲染层保证，不会出现「某一条忘了写恢复条件」。
 */
const SUSPENDED_LEGACY_BLOCKS = [
  {
    index: '01',
    name: '诊断摘要四卡',
    reason: (
      <>
        <CodeText>/ai/insights-report</CodeText> 响应里<strong>没有 risks 键</strong>（顶层 11 个键无此项）
        ⇒ 四张卡永远是空的。数据就绪摘要的权威口径已在受治理区。
      </>
    ),
    recovery: '恢复：先让该接口真的返回 risks，并同时恢复 AIINS-P0-07 的约束 —— 来源为空时不得标「实时」。',
  },
  {
    index: '02',
    name: '三类瓶颈卡',
    reason: (
      <>
        三条的 value 全为 null，其中改写准确率（QLT-025）与办结率（BUS-020）目录状态是{' '}
        <CodeText>WAITING_EXTERNAL</CodeText> —— 等待外部源的项不得生成当前业务结论（设计 §7）。
        卡片标题字面写「瓶颈」，等于宣称了当前瓶颈。
      </>
    ),
    recovery: '恢复：相关外部源接入、目录状态离开 WAITING_EXTERNAL 之后。',
  },
  {
    index: '03',
    name: 'Agent P95 vs 错误率散点',
    reason: (
      <>
        <CodeText>/ai/agent-performance</CodeText> 运行态 <CodeText>totalCalls=0</CodeText>、
        tables/boxplots/scatters 全空。Agent 性能的权威口径在「Agent 性能」TAB 的受治理切片。
      </>
    ),
    recovery: '恢复：旧接口重新有真实调用记录；在此之前一律以受治理切片为准。',
  },
  {
    index: '04',
    name: '不满意共性表',
    reason: (
      <>
        <CodeText>/ai/insights/unsatisfied</CodeText> 运行态 <CodeText>unsatisfied=0</CodeText>、
        clusters=[]，且只有 total=529 而没有「未评会话」数 —— 会把「绝大多数会话从未评分」
        读成「不满意率 0%」。用户反馈的权威口径在「用户满意度」TAB。
      </>
    ),
    recovery: '恢复：接口补上「未评会话」样本之后；否则满意率不得单独呈现。',
  },
];

/** 清缓存重算与人工处置留痕都走 `OBS_INSIGHT_ACTION`（后端两个 POST 端点同口径）。 */
const INSIGHT_ACTION_PERMISSION = 'OBS_INSIGHT_ACTION';

function DiagnosisUnified() {
  useI18n();
  const navigate = useNavigate();
  const { hasPermission } = useAuth();
  const canAct = hasPermission(INSIGHT_ACTION_PERMISSION);
  // ★ 受治理判定区的共享快照：本 Tab 同页有两套数据源（受治理快照 + 旧洞察引擎），
  //   刷新必须**一起**刷，否则点一次按钮就会让上下两区停在不同时点而页面不提示这一点
  const governed = useInsightSnapshot();
  const { systemKey, ready: scopeReady, scopeGeneration, isCurrent } = useScopedQuery();

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const [report, setReport] = useState(null);
  const [actions, setActions] = useState([]);

  const [reportDemo, setReportDemo] = useState(false);
  const [actionsDemo, setActionsDemo] = useState(false);

  const [rootCauseMap, setRootCauseMap] = useState({});
  const aliveRef = useRef(true);
  // 本页真实拉取完成时刻（★ AIINS-P0-07：取代写死的「更新于 2 分钟前」）
  const [loadedAt, setLoadedAt] = useState(null);

  const loadAll = useCallback(async () => {
    if (!aliveRef.current || !scopeReady) return;
    const capturedGeneration = scopeGeneration;
    const scopeParams = systemKey ? { systemKey } : undefined;
    setLoading(true);
    setError(null);
    try {
      // ★ 只请求**仍被渲染**的两个来源（对账后停用的四个接口不再发请求）：
      //   请求一个不渲染的接口会同时造成两件坏事 —— 白等一次网络往返，
      //   以及让「来源就绪 N/N」里含一个页面上根本看不见的来源。
      const [rep, act] = await Promise.allSettled([
        fetchInsightsReport(scopeParams),
        fetchInsightsActions(scopeParams),
      ]);
      if (!aliveRef.current || !isCurrent(capturedGeneration)) return;

      // ① 诊断快照（仅用于慢会话根因表；其 bottlenecks/unsatisfied 已停用）
      if (rep.status === 'fulfilled' && !isEmpty(rep.value)) {
        setReport(rep.value || null);
      } else {
        setReport(null);
      }
      setReportDemo(false);

      // ② 优先行动 TOP5
      if (act.status === 'fulfilled' && !isEmpty(act.value)) {
        setActions(act.value || []);
      } else {
        setActions([]);
      }
      setActionsDemo(false);

      if (rep.status === 'rejected' && act.status === 'rejected') {
        setError('洞察引擎暂不可达');
      }
    } catch (err) {
      if (aliveRef.current && isCurrent(capturedGeneration)) setError(err.message || '加载诊断数据失败');
    } finally {
      if (aliveRef.current && isCurrent(capturedGeneration)) {
        setLoading(false);
        setLoadedAt(new Date());
      }
    }
  }, [scopeReady, scopeGeneration, systemKey, isCurrent]);

  const handleRefresh = useCallback(async () => {
    if (!scopeReady) return;
    // 清缓存重算是写侧动作（后端要 OBS_INSIGHT_ACTION）。没有该权限时不发起 POST，
    // 但仍按顶栏周期重取一次只读数据，读取不该被处置权限挡住。
    if (canAct) {
      try {
        await refreshInsights(systemKey ? { systemKey } : undefined);
      } catch (e) {
        // 即使 refresh 失败也尝试重新拉取最新缓存
      }
    }
    loadAll();
  }, [canAct, loadAll, scopeReady, systemKey]);

  /**
   * 旧引擎与受治理快照的联合刷新（含全局定时刷新）。
   *
   * ★ 为什么必须联合：本 Tab 同时呈现两套来源。若只刷一套，页面会出现
   *   「上方受治理判定停在旧 `snapshotId`、下方旧引擎已更新」而**页面上没有任何提示** ——
   *   读者会把两区当成同一时刻的事实来交叉推断（设计 §4.1 要求同一页面访问共享一套坐标）。
   */
  const refreshAll = useCallback(async () => {
    await Promise.allSettled([handleRefresh(), governed.reload()]);
  }, [handleRefresh, governed]);

  useEffect(() => {
    aliveRef.current = true;
    setRootCauseMap({});
    loadAll();
    return () => {
      aliveRef.current = false;
    };
  }, [loadAll, scopeGeneration]);

  useGlobalRefresh(refreshAll);

  const loadRootCause = useCallback(async (sessionId) => {
    if (!sessionId || !scopeReady || rootCauseMap[sessionId]) return;
    const capturedGeneration = scopeGeneration;
    setRootCauseMap((m) => ({ ...m, [sessionId]: { loading: true } }));
    try {
      const data = await fetchRootCause(sessionId, systemKey ? { systemKey } : undefined);
      if (aliveRef.current && isCurrent(capturedGeneration)) {
        setRootCauseMap((m) => ({ ...m, [sessionId]: { loading: false, data } }));
      }
    } catch (err) {
      if (aliveRef.current && isCurrent(capturedGeneration)) {
        setRootCauseMap((m) => ({
          ...m,
          [sessionId]: { loading: false, error: err.message || '根因分析失败' },
        }));
      }
    }
  }, [rootCauseMap, scopeReady, scopeGeneration, systemKey, isCurrent]);

  // 慢会话行：真实 report.slowSessions.rows 优先（无 mock 兜底 —— 空就是空）
  const slowSessions = report?.slowSessions?.rows || [];

  // ★ AIINS-P0-05 附注：原 `conversionProgress` 从未被渲染，属死代码且留着 mock 口子，已删除。

  // 摘要条角标统计（★ AIINS-P0-07：actions 为空即如实为 0，无 DEMO 占位兜底）
  const severityCounts = (actions || []).reduce(
    (acc, action) => {
      const severity = (action.severity || '').toUpperCase();
      if (severity === 'HIGH') acc.high += 1;
      else if (severity === 'MEDIUM' || severity === 'MED') acc.med += 1;
      else if (severity === 'LOW') acc.low += 1;
      return acc;
    },
    { high: 0, med: 0, low: 0 },
  );
  const highCount = severityCounts.high;
  const medCount = severityCounts.med;
  const lowCount = severityCounts.low;

  // ★ AIINS-P0-07：数据就绪摘要由真实来源计算，不再使用固定文案。
  //   对账后旧引擎只剩两个仍被渲染的来源（诊断快照→慢会话 / 行动建议）。
  const SOURCE_TOTAL = 2;
  const readySources = [report, actions].filter((value) => !isEmpty(value)).length;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {/* 智能诊断摘要条 —— UI 重设计 0918。
          改版前：一条紫蓝渐变横条里并排塞了「标题 + 一整句 meta 长文案 + 三个严重度徽章 + 按钮」，
          四件不同层级的东西抢同一条水平线，且 meta 那句要逐字读完才知道在说什么。
          改版后拆成两行、每行只承担一件事：
            第 1 行 = 身份与动作（标题 / 严重度计数 / 刷新）
            第 2 行 = 口径声明（来源就绪 / 加载时刻 / 判定归属），全部落成筹码。 */}
      <details>
        <summary>{phrase('旧引擎摘要（非当前结论）')}</summary>
      <div
        className="diagnosis-summary-banner ix-scope"
        style={{
          display: 'flex',
          flexDirection: 'column',
          gap: 10,
          padding: '13px 18px 12px',
          background: 'linear-gradient(180deg,#faf7ff 0%,#fff 62%)',
          borderRadius: 8,
          border: '1px solid #e9dcfa',
          borderLeft: '3px solid #722ed1',
          marginBottom: 16,
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
          <span style={{ fontSize: 15, lineHeight: 1 }} aria-hidden="true">🧠</span>
          <span style={{ fontWeight: 600, fontSize: 14 }}>{phrase('智能诊断摘要')}</span>
          <div className="diagnosis-summary-badges" style={{ display: 'flex', gap: 6 }}>
            <Chip tone={highCount > 0 ? 'danger' : 'plain'} v={`${highCount} HIGH`} />
            <Chip tone={medCount > 0 ? 'warn' : 'plain'} v={`${medCount} MEDIUM`} />
            <Chip tone="plain" v={`${lowCount} LOW`} />
          </div>
          <PermissionGate allowed={canAct} code={INSIGHT_ACTION_PERMISSION} style={{ marginLeft: 'auto' }}>
            <Button
              className="diagnosis-summary-refresh"
              size="small"
              style={{ marginLeft: 'auto' }}
              icon={<ThunderboltOutlined />}
              loading={loading}
              onClick={refreshAll}
            >
              {phrase('刷新洞察')}
            </Button>
          </PermissionGate>
        </div>

        {/* ★ 这一段的只读挂点（`data-loading` / `data-ready-sources` / `data-source-total`）
            与文案必须**同时**保留：诚实性契约就落在它们的一致性上（AIINS-P0-07）。 */}
        <span
          data-testid="diagnosis-summary-meta"
          data-loading={loading ? '1' : '0'}
          data-ready-sources={readySources}
          data-source-total={SOURCE_TOTAL}
          style={{ display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' }}
        >
          {/* ★ 请求未返回前不得给出「就绪 N/N」这种已定论的数（LOADING 与 NO_DATA 分开）。
              ★ 明确写「旧引擎」并指向受治理区：两套来源同页时，读者必须知道
                「业务健康判定以哪一区为准」，否则会把旧引擎的就绪数当成业务结论。 */}
          <Chip
            testId="diagnosis-summary-ready"
            tone={loading ? 'plain' : readySources > 0 ? 'info' : 'warn'}
            v={
              loading
                ? `${phrase('旧引擎来源加载中…（共 ')}${SOURCE_TOTAL}${phrase(' 个来源，待返回）')}`
                : `${phrase('旧引擎来源就绪 ')}${readySources}/${SOURCE_TOTAL}`
            }
          />
          {!loading && loadedAt ? (
            <Chip testId="diagnosis-summary-loaded-at" v={`${phrase('本页加载于 ')}${formatBeijingTime(loadedAt)}`} />
          ) : null}
          <Chip v={phrase('业务健康判定以上方受治理判定区为准')} />
        </span>
      </div>
      </details>

      {/* ★ 受治理判定区：当前异常 Top5 / 仅历史参考 / 数据待办，
          全部来自统一证据快照 v2，与页头摘要条同源同窗（同一 snapshotId）。
          这是本 Tab 的「权威口径」区；下面各区块属旧洞察引擎，两者不得混算（设计 §4.1/§5）。 */}
      <InsightGovernedFindings />

      {/* ↓↓ 旧引擎：只保留经对账确认仍有真值的两个区块 ↓↓ */}
      <div
        className="ix-scope"
        data-testid="legacy-engine-notice"
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: 8,
          flexWrap: 'wrap',
          fontSize: 12,
          color: 'rgba(0,0,0,.45)',
          background: '#fafafa',
          border: '1px dashed #d9d9d9',
          borderRadius: 6,
          padding: '7px 12px',
        }}
      >
        <span style={{ fontFamily: 'var(--ix-mono)', fontSize: 11, color: 'rgba(0,0,0,.35)' }}>↓ {phrase('旧洞察引擎')}</span>
        <span>{phrase('以下两块仍由旧洞察引擎提供，各来源以自身窗口为准（多为近 6h 或近 7d）')}</span>
        <Chip tone="warn" v={phrase('不与上方受治理判定混算')} />
        <span>{phrase('其余四块已按运行态对账停用，逐条原因见页末')}</span>
      </div>

      {error && (
        <Alert type="warning" showIcon message={phrase(error)} style={{ borderRadius: 8 }} />
      )}

      <Spin spinning={loading && !report}>
        {/* 优先行动建议 TOP5 —— 运行态实测有 1 条真实建议（「证据不足，未生成业务健康结论」） */}
        <Card
          size="small"
          title={<span style={{ fontSize: 13, fontWeight: 600 }}>⚡ {phrase('优先行动建议（TOP 5）')}</span>}
          extra={actionsDemo ? <DemoBadge /> : null}
          /* UI 重设计 0918：原来是 2px 紫边 + 紫底渐变，在整个灰阶页面里是一块"喊话区"。
             改为左侧 3px 竖条后，强调仍在但不再和正文抢注意力。 */
          style={{ borderLeft: '3px solid #722ed1', borderRadius: 8 }}
        >
          <ActionList actions={actions} />
        </Card>

        {/* 慢会话根因表 —— 运行态实测 slowSessions.triggered=true、5 行真实会话 */}
        <Card
          size="small"
          title={
            <span style={{ fontSize: 13, fontWeight: 600 }}>
              <AimOutlined style={{ color: '#1677ff', marginRight: 6 }} />
              {phrase('慢会话根因表')}
            </span>
          }
          extra={reportDemo ? <DemoBadge /> : null}
          style={{ borderRadius: 8 }}
        >
          <SlowSessionTable
            sessions={slowSessions}
            rootCauseMap={rootCauseMap}
            onExpand={loadRootCause}
            onJumpTrace={(sid, row) => {
              const sk = row?.systemKey || systemKey;
              navigate(`/trace?sessionId=${encodeURIComponent(sid)}${sk ? `&systemKey=${encodeURIComponent(sk)}` : ''}`);
            }}
          />
        </Card>
      </Spin>

      {/* 停用说明：四块不悄悄消失，逐条写明原因与恢复条件。
          ★ UI 重设计 0918：改版前这里是**一个格子里五段 12px 白文**（主人的原话
            「一个格子那么多文字」）—— 读第五段时已经忘了第一段说的是哪一块。
            改成三栏结构表（区块 / 停用依据 / 恢复条件）后，四行内容**竖向可比**：
            想看「哪几块能恢复」只需扫最右一列。 */}
      <Card
        size="small"
        title={<SectionTitle>{phrase('已停用的旧引擎区块（运行态对账后移除）')}</SectionTitle>}
        style={{ borderRadius: 8 }}
      >
        <Records
          testId="legacy-suspended-blocks"
          countAttr={SUSPENDED_LEGACY_BLOCKS.length}
          headers={[phrase('区块'), phrase('停用依据（运行态实测）'), phrase('恢复条件')]}
          items={SUSPENDED_LEGACY_BLOCKS.map((item) => ({
            ...item,
            name: phrase(item.name),
            recovery: phrase(item.recovery),
          }))}
        />
        <div style={{ marginTop: 10, fontSize: 11.5, color: 'rgba(0,0,0,.45)' }}>
          {phrase('恢复其中任何一块时，必须同时恢复它被停用前的诚实性约束（例如四卡恢复后不得在来源为空时标「实时」）。')}
        </div>
      </Card>
    </div>
  );
}

export default DiagnosisUnified;
