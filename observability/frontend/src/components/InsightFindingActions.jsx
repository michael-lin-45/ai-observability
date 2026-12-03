import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Button from 'antd/es/button';
import Input from 'antd/es/input';
import { CheckOutlined, CloseOutlined, FlagOutlined } from '@ant-design/icons';
import { fetchInsightAudit, recordInsightAudit } from '../api/client';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { phrase } from '../i18n/phrases';
import PermissionGate from './PermissionGate';
import { useAuth } from '../security/AuthContext';

/**
 * InsightFindingActions — 单条**当前异常**的人工处置与留痕（设计 39 §6 第 4 步，P3）。
 *
 * 三件事，全部只落在审计表：
 *   ① 三个处置动作（确认 / 驳回 / 已处理）+ 可选备注；
 *   ② 下钻链接（后端给的结构化 `links`）。点下钻会记一条 `NAVIGATED` 留痕；
 *   ③ 该命中的留痕时间线与**处理时长**。
 *
 * ── 三条必须守住的语义 ────────────────────────────────────────────────────
 * 1. **幂等**：`eventId` 在「点击时生成、失败后复用、成功后清除」。
 *    若每次点击都新生成一个 ID，网络抖动下的第二次点击就会写出两条留痕 ——
 *    这类重复会让「处理时长」与「被处理了几次」都失去意义。
 * 2. **三态**：读取留痕失败时显示「留痕未取到（不代表没有留痕）」，**不是**「0 条」。
 *    `0 条` 与 `没拿到` 是两件事（同源纪律：I-16 / I-25）。
 * 3. **不做动作**：本组件不修改任何被观测数据，只 POST 审计。设计 §6 明确
 *    「任何自动执行 / 写业务动作另立方案」，因此这里连一个「修复」按钮都不该有。
 *
 * ★ 只用于「当前异常」行。历史参考行不得渲染本组件 —— 它没有当前处置语义，
 *   给它一个「确认」按钮等于把历史事实升格为当前待办（见 InsightGovernedFindings 的用例）。
 */
export function InsightFindingActions({
  findingId,
  findingKind = 'CURRENT',
  metricId,
  ruleId,
  snapshotId,
  detectedAt,
  links = [],
  onNavigate,
}) {
  const { hasPermission } = useAuth();
  const canAct = hasPermission(INSIGHT_ACTION_PERMISSION);
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const [timeline, setTimeline] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(null);
  const [submitError, setSubmitError] = useState(null);
  const aliveRef = useRef(true);
  // 幂等键：按动作缓存，失败后复用，成功后清除
  const pendingIdsRef = useRef({});

  useEffect(() => {
    aliveRef.current = true;
    return () => {
      aliveRef.current = false;
    };
  }, []);

  const reloadTimeline = useCallback(async () => {
    if (!findingId) return;
    try {
      const data = await fetchInsightAudit({ findingId });
      if (aliveRef.current) {
        setTimeline(data || null);
        setLoadError(null);
      }
    } catch (error) {
      if (aliveRef.current) {
        // ★ 不把失败渲染成「0 条」
        setTimeline(null);
        setLoadError(error?.message || '留痕未取到');
      }
    }
  }, [findingId]);

  useEffect(() => {
    setTimeline(null);
    setLoadError(null);
    reloadTimeline();
  }, [reloadTimeline]);

  const submit = useCallback(
    async (action, { keepNote = false } = {}) => {
      if (!findingId) return null;
      setBusy(action);
      setSubmitError(null);
      const cache = pendingIdsRef.current;
      if (!cache[action]) {
        cache[action] = `${findingId}::${action}::${Math.random().toString(36).slice(2, 10)}`;
      }
      try {
        const result = await recordInsightAudit({
          eventId: cache[action],
          findingId,
          findingKind,
          metricId,
          ruleId,
          snapshotId,
          detectedAt: detectedAt || null,
          action,
          actor: 'ops-ui',
          note: note.trim() || null,
        });
        // 成功才清掉幂等键；失败保持原键，重试不会重复留痕
        delete cache[action];
        if (aliveRef.current && !keepNote) {
          setNote('');
        }
        await reloadTimeline();
        return result;
      } catch (error) {
        if (aliveRef.current) {
          setSubmitError(error?.message || '留痕写入失败');
        }
        return null;
      } finally {
        if (aliveRef.current) {
          setBusy(null);
        }
      }
    },
    [findingId, findingKind, metricId, ruleId, snapshotId, detectedAt, note, reloadTimeline],
  );

  const handleNavigate = useCallback(
    async (href) => {
      // 仅具备 OBS_INSIGHT_ACTION 权限的角色写入跳转留痕；无写权限角色（如 VIEWER）直接跳转不发 403 请求。
      // 跳转留痕是「尽力而为」：写失败不得挡住跳转本身
      if (canAct) {
        await submit('NAVIGATED', { keepNote: true });
      }
      if (typeof onNavigate === 'function') {
        onNavigate(href);
      }
    },
    [canAct, submit, onNavigate],
  );

  const summary = useMemo(() => {
    if (loadError) {
      return { text: '留痕未取到（不代表没有留痕）', tone: '#ad4e00' };
    }
    if (!timeline) {
      return { text: '留痕读取中…', tone: 'rgba(0,0,0,.45)' };
    }
    if (!timeline.hasAny) {
      return { text: '尚无人工处置留痕', tone: 'rgba(0,0,0,.45)' };
    }
    const count = timeline.eventCount == null ? '—' : timeline.eventCount;
    if (timeline.handlingSeconds == null) {
      return {
        text: `${count} 条留痕 · ${timeline.handlingNote || '处理时长不可计算'}`,
        tone: 'rgba(0,0,0,.65)',
      };
    }
    return {
      text: `${count} 条留痕 · 处理时长 ${formatDuration(timeline.handlingSeconds)}`,
      tone: 'rgba(0,0,0,.65)',
    };
  }, [timeline, loadError]);

  if (!findingId) {
    return null;
  }

  return (
    <div
      data-testid={`finding-actions-${findingId}`}
      data-event-count={timeline && timeline.eventCount != null ? timeline.eventCount : ''}
      data-handled={timeline ? (timeline.handled ? '1' : '0') : ''}
      data-handling-seconds={
        timeline && timeline.handlingSeconds != null ? timeline.handlingSeconds : ''
      }
      data-load-error={loadError ? '1' : '0'}
      className="ix-actions"
    >
      <div className="ix-actions__row">
        {ACTIONS.map((item) => (
          <PermissionGate key={item.key} allowed={canAct} code={INSIGHT_ACTION_PERMISSION}>
            <Button
              size="small"
              data-testid={`finding-action-${findingId}-${item.key}`}
              icon={item.icon}
              loading={busy === item.key}
              onClick={() => submit(item.key)}
            >
              {item.label}
            </Button>
          </PermissionGate>
        ))}
        <Input
          size="small"
          value={note}
          onChange={(event) => setNote(event.target.value)}
          placeholder="处置备注（可选）"
          data-testid={`finding-audit-note-${findingId}`}
          style={{ width: 200 }}
        />
        {links.length > 0 && (
          <span
            data-testid={`finding-links-${findingId}`}
            style={{ display: 'flex', gap: 8, marginLeft: 'auto' }}
          >
            {links.map((link) => (
              <button
                type="button"
                className="ix-action-link"
                key={link.kind || link.href}
                data-testid={`finding-link-${findingId}-${link.kind}`}
                data-href={link.href}
                onClick={() => handleNavigate(link.href)}
              >
                {link.label || link.href}
              </button>
            ))}
          </span>
        )}
      </div>
      <div className="ix-actions__summary" style={{ color: summary.tone }} data-testid={`finding-audit-${findingId}`}>
        {summary.text}
      </div>
      {submitError && (
        <div
          data-testid={`finding-audit-error-${findingId}`}
          className="ix-actions__error"
          role="alert"
        >
          {phrase('暂未确认保存结果，请重试。')}
          {diagnostics && <div>{phrase('保存错误详情：{0}', [submitError])}</div>}
        </div>
      )}
    </div>
  );
}

/** 处理时长的可读化：本 Demo 只到「小时/分钟」，不引入日期库。 */
export function formatDuration(seconds) {
  if (seconds == null || Number.isNaN(Number(seconds))) return '—';
  const total = Math.max(0, Math.round(Number(seconds)));
  if (total < 60) return `${total} 秒`;
  if (total < 3600) return `${Math.floor(total / 60)} 分 ${total % 60} 秒`;
  return `${Math.floor(total / 3600)} 小时 ${Math.floor((total % 3600) / 60)} 分`;
}

const ACTIONS = [
  { key: 'CONFIRMED', label: '确认', icon: <CheckOutlined /> },
  { key: 'REJECTED', label: '驳回', icon: <CloseOutlined /> },
  { key: 'RESOLVED', label: '已处理', icon: <FlagOutlined /> },
];

/** 三个处置动作都会 POST /ai/insights/v2/audit 落一条留痕 ⇒ 写侧动作，判 OBS_INSIGHT_ACTION。 */
const INSIGHT_ACTION_PERMISSION = 'OBS_INSIGHT_ACTION';

export default InsightFindingActions;
