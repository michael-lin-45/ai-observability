import React, { useState, useEffect } from 'react';
import Tooltip from 'antd/es/tooltip';
import {
  fetchHealth,
  fetchMetricBatch,
  fetchStorageConfig,
  fetchTraceHealth,
} from '../api/client';
import { formatBeijingTime } from '../utils/time';
import { useAuth } from '../security/AuthContext';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * HealthBadge — 数据健康三态角标（T-I）
 *
 * 基于真实后端健康探针计算三态（设计 §13.1）：
 *   HEALTHY (健康/绿)  — 全部数据源探针正常
 *   PARTIAL (降级/黄)  — 后端存活，但某子数据源（指标/存储/链路）不可达或异常
 *   DOWN    (异常/红)  — 后端本身不可达（/health 非 UP）
 *
 * 数据源（5 类，对应设计 Core发射/Collector/H2/Redis/前端）：
 *   后端聚合 API  ← GET /health
 *   指标数据源    ← POST /metrics/query/batch
 *   存储(H2/Redis)← GET /settings/storage (redisStatus)
 *   链路(Collector)← GET /traces/health（轻量索引探针）
 *   前端本应用    ← 恒为健康（自探测）
 *
 * 轮询间隔 15s；后端未就绪时整体降级为 DOWN，不注入假数据。
 */

// 三态展示配置
const STATE_CONFIG = {
  UNKNOWN: { color: '#8c8c8c', bg: '#fafafa', border: '#d9d9d9', label: '未探测' },
  HEALTHY: { color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f', label: '健康' },
  PARTIAL: { color: '#faad14', bg: '#fffbe6', border: '#ffe58f', label: '降级' },
  DOWN: { color: '#ff4d4f', bg: '#fff2f0', border: '#ffccc7', label: '异常' },
};

// 单源探测：成功返回 {status:'healthy'}；失败/超时返回 {status:'down', error}；
// 无对应读取权限时返回 {status:'skipped'}，既不判健康也不拖成降级。
async function probe(promiseFn) {
  try {
    await promiseFn();
    return { status: 'healthy', error: null };
  } catch (err) {
    return { status: 'down', error: err?.message || 'unknown' };
  }
}

const SKIPPED = { status: 'skipped', error: null };

async function probeWithPermission(granted, promiseFn) {
  if (!granted) return SKIPPED;
  return probe(promiseFn);
}

function HealthBadge() {
  useI18n();
  const auth = useAuth();
  const {
    ready, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, validateScope, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_METRICS_READ' });
  const granted = (code) => auth.isLegacy === true || auth.permissions?.includes(code) === true;
  const metricsAllowed = ready && granted('OBS_METRICS_READ');
  const storageAllowed = granted('OBS_SETTINGS_READ');
  const traceAllowed = granted('OBS_TRACE_READ');
  const [state, setState] = useState('UNKNOWN');
  const [sources, setSources] = useState({});
  const [lastChecked, setLastChecked] = useState(null);
  const [checking, setChecking] = useState(false);
  useEffect(() => {
    let active = true;
    let inflight = false;
    const controller = new AbortController();
    const current = () => active && !controller.signal.aborted;
    setState('UNKNOWN');
    setSources({});
    setLastChecked(null);
    const check = async () => {
      if (!current() || inflight) return;
      inflight = true;
      setChecking(true);
      try {
    // 1) 后端聚合 API（决定整体是否 DOWN）
    const backendProbe = await probe(async () => {
      const h = await fetchHealth();
      const status = h?.data?.status;
      if (status !== 'UP') throw new Error(`status=${status}`);
    });
    if (!current()) return;

    // 2) 指标数据源（Redis 热层）
    const metricsProbe = await probeWithPermission(metricsAllowed, async () => {
      const to = new Date();
      const from = new Date(to.getTime() - 3600_000);
      await fetchWithScopeValidation(() => fetchMetricBatch({
        metricIds: ['AGT-001'],
        from: from.toISOString(),
        to: to.toISOString(),
        step: '5m',
        ...scopeParams,
        signal: controller.signal,
        includeMeta: validateScope,
      }), {
        expectedSystems,
        expectedAccessRevision,
        expectedRollupRevision,
        validate: validateScope,
        refreshScope: scope.refreshScope,
        isCurrent: () => current() && isCurrent(scopeGeneration),
      });
    });
    if (!current()) return;

    // 3) 存储（H2 / Redis）
    const storageProbe = await probeWithPermission(storageAllowed, async () => {
      const s = await fetchStorageConfig();
      if (!s || !s.redisStatus) throw new Error('redisStatus 缺失');
    });

    // 4) 链路（Collector 是否仍在喂数据）
    const collectorProbe = await probeWithPermission(traceAllowed, () => fetchTraceHealth());

    // 5) 前端本应用（自探测，恒健康）
    const frontendProbe = { status: 'healthy', error: null };

    const nextSources = {
      后端聚合API: backendProbe,
      指标数据源: metricsProbe,
      存储H2Redis: storageProbe,
      链路Collector: collectorProbe,
      前端应用: frontendProbe,
    };

    // 三态判定口径
    let nextState;
    if (backendProbe.status === 'down') {
      nextState = 'DOWN';
    } else if (
      metricsProbe.status === 'down' ||
      storageProbe.status === 'down' ||
      collectorProbe.status === 'down'
    ) {
      nextState = 'PARTIAL';
    } else if (!metricsAllowed) {
      nextState = 'UNKNOWN';
    } else {
      nextState = 'HEALTHY';
    }

    if (current()) {
      setState(nextState);
      setSources(nextSources);
      setLastChecked(new Date());
    }
      } finally {
        inflight = false;
        if (current()) setChecking(false);
      }
    };
    check();
    const timer = setInterval(check, 15000);
    return () => {
      active = false;
      controller.abort();
      clearInterval(timer);
    };
  }, [metricsAllowed, storageAllowed, traceAllowed, scopeParams, scopeGeneration, expectedSystems, expectedAccessRevision, expectedRollupRevision, validateScope, scope.refreshScope, isCurrent]);

  const cfg = STATE_CONFIG[state] || STATE_CONFIG.PARTIAL;
  const dotColor = state === 'HEALTHY' ? cfg.color : cfg.color;

  const tooltipText = (
    <div style={{ fontSize: 12, lineHeight: 1.8 }}>
      <div style={{ fontWeight: 600, marginBottom: 4 }}>
        {phrase('已授权探针：')}{phrase(cfg.label)}
      </div>
      {Object.entries(sources).map(([name, s]) => (
        <div key={name} style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          <span
            style={{
              width: 7,
              height: 7,
              borderRadius: '50%',
              background: s.status === 'healthy' ? '#52c41a' : '#ff4d4f',
              display: 'inline-block',
            }}
          />
          <span>{phrase(name)}</span>
          <span style={{ color: s.status === 'healthy' ? '#52c41a' : '#ff4d4f' }}>
            {s.status === 'healthy' ? phrase('正常') : s.status === 'skipped' ? phrase('未授权或范围未就绪，未探测') : phrase('异常')}
          </span>
        </div>
      ))}
      {lastChecked && (
        <div style={{ marginTop: 4, color: 'rgba(255,255,255,.65)' }}>
          {phrase('最近检测：')}{formatBeijingTime(lastChecked)}
        </div>
      )}
    </div>
  );

  return (
    <Tooltip title={tooltipText} placement="bottomRight">
      <div
        style={{
          display: 'inline-flex',
          alignItems: 'center',
          gap: 6,
          padding: '3px 10px',
          borderRadius: 14,
          fontSize: 12,
          fontWeight: 500,
          cursor: 'default',
          color: cfg.color,
          background: cfg.bg,
          border: `1px solid ${cfg.border}`,
          fontFamily: '"JetBrains Mono", monospace',
        }}
      >
        <span
          style={{
            width: 8,
            height: 8,
            borderRadius: '50%',
            background: dotColor,
            display: 'inline-block',
            boxShadow: state === 'HEALTHY' ? '0 0 0 3px rgba(82,196,26,.18)' : 'none',
            opacity: checking ? 0.5 : 1,
          }}
        />
        {phrase('数据健康：')}{phrase(cfg.label)}
      </div>
    </Tooltip>
  );
}

export default HealthBadge;
