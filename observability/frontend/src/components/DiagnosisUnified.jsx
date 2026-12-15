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
import { InsightSlowSessions } from './InsightEvidencePanels';
import { InsightAgentComparison } from './InsightDataPanels';
import useInsightPerformance from '../hooks/useInsightPerformance';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useScopedQuery } from '../hooks/useScopedQuery';
// 两个**经运行态对账确认仍有真值**的旧引擎区块
import { ActionList, SlowSessionTable } from './DiagnosisCockpit';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { Chip } from './insightPresentation';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import '../styles/insightConsole.css';

/** 清缓存重算与人工处置留痕都走 `OBS_INSIGHT_ACTION`（后端两个 POST 端点同口径）。 */
const INSIGHT_ACTION_PERMISSION = 'OBS_INSIGHT_ACTION';
/** 2026-12-15：主人认为「会话耗时」模块无用，先隐藏；保留组件与取数合同，按需改回 true 即恢复。 */
export const SHOW_SESSION_LATENCY = false;

function DiagnosisUnified({ active = true } = {}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const navigate = useNavigate();
  const { hasPermission } = useAuth();
  const canAct = hasPermission(INSIGHT_ACTION_PERMISSION);
  // ★ 受治理判定区的共享快照：本 Tab 同页有两套数据源（受治理快照 + 旧洞察引擎），
  //   刷新必须**一起**刷，否则点一次按钮就会让上下两区停在不同时点而页面不提示这一点
  const governed = useInsightSnapshot();
  const comparisons = useInsightPerformance(diagnostics ? null : governed.window, 'agent', governed.readVersion);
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
    if (!diagnostics || !aliveRef.current || !scopeReady) return;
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
  }, [diagnostics, scopeReady, scopeGeneration, systemKey, isCurrent]);

  const handleRefresh = useCallback(async () => {
    if (!diagnostics || !scopeReady) return;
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
  }, [canAct, diagnostics, loadAll, scopeReady, systemKey]);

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

  useGlobalRefresh(refreshAll, { enabled: active });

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
  const slowSessions = report?.slowSessions?.rows;
  const hasSlowSessions = Array.isArray(slowSessions) && slowSessions.length > 0;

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
  const visibleActions = diagnostics ? actions : actions.filter(action => action.id !== 'act-data-readiness');

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {diagnostics && <details className="ix-diagnostic-disclosure">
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
      </details>}

      {/* ★ 受治理判定区：当前异常 Top5 / 仅历史参考 / 数据待办，
          全部来自统一证据快照 v2，与页头摘要条同源同窗（同一 snapshotId）。
          这是本 Tab 的「权威口径」区；下面各区块属旧洞察引擎，两者不得混算（设计 §4.1/§5）。 */}
      <InsightGovernedFindings />
      <div className="ix-report-grid">
        <InsightAgentComparison rows={comparisons.rows} />
        {SHOW_SESSION_LATENCY && <InsightSlowSessions measurement={governed.diagnosisObservations?.sessionLatency}
          canReplay={hasPermission('OBS_SESSION_READ')} />}
      </div>

      {diagnostics && error && (
        <Alert type="warning" showIcon message={phrase(error)} style={{ borderRadius: 8 }} />
      )}

      {diagnostics && <Spin spinning={loading && !report}>
        {/* 优先行动建议 TOP5 —— 运行态实测有 1 条真实建议（「证据不足，未生成业务健康结论」） */}
        {(diagnostics || visibleActions.length > 0) && <Card
          size="small"
          title={<span style={{ fontSize: 13, fontWeight: 600 }}>⚡ {phrase('优先行动建议（TOP 5）')}</span>}
          extra={actionsDemo ? <DemoBadge /> : null}
          /* UI 重设计 0918：原来是 2px 紫边 + 紫底渐变，在整个灰阶页面里是一块"喊话区"。
             改为左侧 3px 竖条后，强调仍在但不再和正文抢注意力。 */
          style={{ borderLeft: '3px solid #722ed1', borderRadius: 8 }}
        >
          <ActionList actions={visibleActions} />
        </Card>}

        {(diagnostics || hasSlowSessions) && <Card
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
            p90Seconds={report?.slowSessions?.p90Seconds}
            thresholdSeconds={report?.slowSessions?.thresholdSeconds}
            rootCauseMap={rootCauseMap}
            onExpand={loadRootCause}
            onJumpTrace={(sid, row) => {
              const sk = row?.systemKey || systemKey;
              navigate(`/trace?sessionId=${encodeURIComponent(sid)}${sk ? `&systemKey=${encodeURIComponent(sk)}` : ''}`);
            }}
          />
        </Card>}
      </Spin>}

    </div>
  );
}

export default DiagnosisUnified;
