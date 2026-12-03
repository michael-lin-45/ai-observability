import React, { useState, useEffect, useCallback, useRef } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Descriptions from 'antd/es/descriptions';
import Empty from 'antd/es/empty';
import Form from 'antd/es/form';
import Input from 'antd/es/input';
import message from 'antd/es/message';
import Modal from 'antd/es/modal';
import Popconfirm from 'antd/es/popconfirm';
import Select from 'antd/es/select';
import Space from 'antd/es/space';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Typography from 'antd/es/typography';
import {
  PlusOutlined,
  EditOutlined,
  DeleteOutlined,
  AlertOutlined,
  SyncOutlined,
  PlayCircleOutlined,
  CheckOutlined,
  CheckCircleOutlined,
} from '@ant-design/icons';
import {
  fetchAlertRules,
  createAlertRule,
  updateAlertRule,
  updateAlertRuleSyncMode,
  deleteAlertRule,
  fetchAlertEvents,
  syncAlertRulesFromCatalog,
  evaluateAlertRulesNow,
  ackAlertEvent,
  resolveAlertEvent,
} from '../api/client';
import { formatBeijingTime } from '../utils/time';
import DataSourceStatusBadge from '../components/DataSourceStatusBadge';
import PermissionGate from '../components/PermissionGate';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useSystemScope, isQueryableScope } from '../context/SystemScopeContext';
import { useAuth } from '../security/AuthContext';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

const { Title, Paragraph } = Typography;
const { Option } = Select;
const ALERT_WRITE_PERMISSION = 'OBS_ALERT_WRITE';
const ACK_NOTE_MAX_LENGTH = 512;
const EMPTY_READ = { generation: null, rows: [], failed: false, loading: false };
const STALE_PREVIEW = Symbol('stale catalog sync preview');
const CATALOG_RULE_COPY = {
  'zh-CN': {
    locked: '已锁定', drift: '字典已更新', version: '绑定目录',
    lock: '锁定阈值', unlock: '恢复自动同步',
    confirmLock: '锁定后，字典同步会保留此规则存储的阈值和比较方向。',
    confirmUnlock: '解除锁定后，下一次字典同步可更新此规则的阈值和比较方向。',
    saved: '同步策略已更新',
    previewTitle: '字典同步预览',
    previewScope: '范围为已发布的指标字典和全局告警规则。',
    previewError: '未能取得字典同步预览：',
    previewConflict: '目录或告警规则已变化，请重新预览后再确认。',
    confirmSync: '确认同步', refreshPreview: '重新预览', previewVersion: '目录版本', manualSource: '手工规则',
    created: '新增规则', updated: '更新规则', deactivated: '停用规则',
    unchanged: '保持不变', skippedCustom: '跳过手工规则', skippedLocked: '跳过锁定规则',
    observations: '当前系统观测状态', noObservations: '暂无系统观测', evaluatedAt: '评估时间',
    rulesReadError: '告警规则加载失败', eventsReadError: '告警事件加载失败',
    previousResults: '当前显示上次成功加载的数据。', retry: '重试',
    eventStatuses: { FIRING: '告警中', ACKED: '已确认', RESOLVED: '已恢复', SUPPRESSED: '已抑制' },
  },
  'en-US': {
    locked: 'Locked', drift: 'Catalog changed', version: 'Bound catalog',
    lock: 'Lock threshold', unlock: 'Resume auto sync',
    confirmLock: 'Catalog sync will preserve this rule’s stored threshold and comparison direction.',
    confirmUnlock: 'The next catalog sync can update this rule’s threshold and comparison direction.',
    saved: 'Sync mode updated',
    previewTitle: 'Preview catalog sync',
    previewScope: 'Applies to the published metric catalog and global alert rules.',
    previewError: 'Could not preview catalog sync: ',
    previewConflict: 'The catalog sync preview has changed. Open a new preview and then confirm.',
    confirmSync: 'Confirm sync', refreshPreview: 'Open a new preview', previewVersion: 'Catalog version', manualSource: 'Manual rule',
    created: 'Rules to add', updated: 'Rules to update', deactivated: 'Rules to disable',
    unchanged: 'Unchanged', skippedCustom: 'Custom rules skipped', skippedLocked: 'Locked rules skipped',
    observations: 'System observations', noObservations: 'No system observations', evaluatedAt: 'Evaluated at',
    rulesReadError: 'Could not load alert rules', eventsReadError: 'Could not load alert events',
    previousResults: 'Showing the last successfully loaded data.', retry: 'Retry',
    eventStatuses: { FIRING: 'Firing', ACKED: 'Acknowledged', RESOLVED: 'Resolved', SUPPRESSED: 'Suppressed' },
  },
};

/**
 * AlertRulesPage — 告警规则页
 *
 * 双栏布局:
 * - 左: 告警规则表（规则名/来源/阈值/状态/通知方式/操作按钮）
 * - 右: 告警闭环时间线（触发时间→系统归属→确认/解决→恢复时间）
 */
function AlertRulesPage() {
  const { locale } = useI18n();
  const catalogRuleCopy = CATALOG_RULE_COPY[locale] ?? CATALOG_RULE_COPY['zh-CN'];
  const { hasPermission } = useAuth();
  const scope = useSystemScope();
  const { selectedSystemKey, generation, snapshotRef, readableSystemKeys = [] } = scope;
  const canQuery = isQueryableScope(scope);
  const canWrite = hasPermission(ALERT_WRITE_PERMISSION);
  const [view, setView] = useState({ rules: EMPTY_READ, events: EMPTY_READ });
  const loadVersion = useRef({ rules: 0, events: 0 });
  const renderedGeneration = useRef(generation);
  renderedGeneration.current = generation;
  const ruleRead = canQuery && view.rules.generation === generation ? view.rules : EMPTY_READ;
  const eventRead = canQuery && view.events.generation === generation ? view.events : EMPTY_READ;
  const rules = ruleRead.rows;
  const events = eventRead.rows;
  const rulesLoading = canQuery && (ruleRead === EMPTY_READ || ruleRead.loading);
  const eventsLoading = canQuery && (eventRead === EMPTY_READ || eventRead.loading);
  const [syncing, setSyncing] = useState(false);
  const [syncPreview, setSyncPreview] = useState(null);
  const syncPreviewConflict = syncPreview === STALE_PREVIEW;
  const [evaluating, setEvaluating] = useState(false);
  const [eventBusyId, setEventBusyId] = useState(null);
  const [acknowledgingEvent, setAcknowledgingEvent] = useState(null);
  const [acknowledgmentNote, setAcknowledgmentNote] = useState('');
  const [syncModeBusyId, setSyncModeBusyId] = useState(null);
  const [modalVisible, setModalVisible] = useState(false);
  const [editingRule, setEditingRule] = useState(null);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();

  const loadList = useCallback(async (list, { silent = false } = {}) => {
    const currentGeneration = () => snapshotRef?.current?.generation ?? renderedGeneration.current;
    if (!canQuery || currentGeneration() !== generation) return;
    const request = ++loadVersion.current[list];
    if (!silent) {
      setView(previous => {
        const current = previous[list].generation === generation ? previous[list] : EMPTY_READ;
        return { ...previous, [list]: { ...current, generation, loading: true } };
      });
    }
    let rows;
    try {
      const params = selectedSystemKey ? { systemKey: selectedSystemKey } : {};
      rows = list === 'rules' ? await fetchAlertRules(params) : (await fetchAlertEvents(params))?.content;
    } catch {
      // A failed read keeps the last result for this authorization generation.
    }
    if (request !== loadVersion.current[list] || currentGeneration() !== generation) return;
    const failed = !Array.isArray(rows);
    setView(previous => {
      const current = previous[list].generation === generation ? previous[list] : EMPTY_READ;
      return { ...previous, [list]: { generation, rows: failed ? current.rows : rows, failed, loading: false } };
    });
  }, [canQuery, generation, selectedSystemKey, snapshotRef]);

  const loadData = useCallback(options => Promise.all([
    loadList('rules', options),
    loadList('events', options),
  ]), [loadList]);

  useEffect(() => {
    loadData();
    return () => {
      loadVersion.current.rules += 1;
      loadVersion.current.events += 1;
    };
  }, [loadData]);

  useGlobalRefresh(loadData, { enabled: !modalVisible });

  const renderReadError = (list, read, title) => (
    <Alert
      type={read.rows.length ? 'warning' : 'error'}
      showIcon
      message={title}
      description={read.rows.length ? catalogRuleCopy.previousResults : undefined}
      action={<Button size="small" onClick={() => loadList(list)}>{catalogRuleCopy.retry}</Button>}
      style={{ marginBottom: read.rows.length ? 12 : 0 }}
    />
  );

  const handleCreate = () => {
    setEditingRule(null);
    form.resetFields();
    setModalVisible(true);
  };

  const handleEdit = (rule) => {
    setEditingRule(rule);
    form.setFieldsValue({
      ...rule,
      threshold: rule.threshold === '-' ? '' : rule.threshold,
    });
    setModalVisible(true);
  };

  const handleDelete = async (id) => {
    try {
      await deleteAlertRule(id);
      message.success(phrase('规则已删除'));
      loadData();
    } catch (err) {
      message.error(phrase('删除失败: ') + err.message);
    }
  };

  const handlePreviewSync = async () => {
    if (syncing) return;
    setSyncing(true);
    try {
      const result = await syncAlertRulesFromCatalog({ dryRun: true });
      if (result?.dryRun !== true || !/^[0-9a-f]{64}$/.test(result.previewRevision)) {
        message.error(catalogRuleCopy.previewError + phrase('数据不可用'));
        return;
      }
      setSyncPreview(result);
    } catch (err) {
      message.error(catalogRuleCopy.previewError + err.message);
    } finally {
      setSyncing(false);
    }
  };

  const handleSyncFromCatalog = async () => {
    if (!syncPreview || syncPreviewConflict || syncing) return;
    setSyncing(true);
    try {
      const result = await syncAlertRulesFromCatalog({ dryRun: false, previewRevision: syncPreview.previewRevision });
      setSyncPreview(null);
      const created = result?.createdCount ?? 0;
      const updated = result?.updatedCount ?? 0;
      const skipped = result?.skippedCustomCount ?? 0;
      message.success(phrase('同步完成：新增 {0} 条，更新 {1} 条，跳过自定义 {2} 条', [created, updated, skipped]));
      await loadData({ silent: true });
    } catch (err) {
      if (err?.response?.status === 409) {
        setSyncPreview(STALE_PREVIEW);
      } else {
        message.error(phrase('同步失败: ') + err.message);
      }
    } finally {
      setSyncing(false);
    }
  };

  const handleSyncMode = async (id, nextMode) => {
    if (!canWrite || syncModeBusyId !== null) return;
    setSyncModeBusyId(id);
    try {
      await updateAlertRuleSyncMode(id, nextMode);
      message.success(catalogRuleCopy.saved);
      await loadData({ silent: true });
    } catch (err) {
      message.error(phrase('操作失败: ') + err.message);
    } finally {
      setSyncModeBusyId(null);
    }
  };

  const handleEvaluateNow = async () => {
    setEvaluating(true);
    try {
      const result = await evaluateAlertRulesNow();
      const evaluatedRules = result?.evaluatedRules ?? 0;
      const evaluatedSystems = result?.evaluatedSystems ?? 0;
      const fired = result?.firedEvents ?? 0;
      const resolved = result?.resolvedEvents ?? 0;
      message.success(
        phrase(
          '评估完成：已评估 {0} 条规则 / {1} 个系统，触发 {2} 条，解决 {3} 条',
          [evaluatedRules, evaluatedSystems, fired, resolved],
        ),
      );
      await loadData({ silent: true });
    } catch (err) {
      message.error(phrase('评估失败: ') + err.message);
    } finally {
      setEvaluating(false);
    }
  };

  const closeAcknowledgment = () => {
    setAcknowledgingEvent(null);
    setAcknowledgmentNote('');
  };

  const handleAckEvent = async () => {
    const evt = acknowledgingEvent;
    const note = acknowledgmentNote.trim();
    if (!evt || eventBusyId !== null) return;
    setEventBusyId(evt.id);
    try {
      await ackAlertEvent(evt.id, evt.systemKey ? { systemKey: evt.systemKey } : {}, note || undefined);
      closeAcknowledgment();
      message.success(phrase('事件已确认'));
      await loadData({ silent: true });
    } catch (err) {
      message.error(phrase('操作失败: ') + err.message);
    } finally {
      setEventBusyId(null);
    }
  };

  const handleResolveEvent = async (evt) => {
    setEventBusyId(evt.id);
    try {
      await resolveAlertEvent(evt.id, evt.systemKey ? { systemKey: evt.systemKey } : {});
      message.success(phrase('事件已解决'));
      await loadData({ silent: true });
    } catch (err) {
      message.error(phrase('操作失败: ') + err.message);
    } finally {
      setEventBusyId(null);
    }
  };

  const handleSubmit = async () => {
    try {
      const values = await form.validateFields();
      setSaving(true);
      if (editingRule) {
        await updateAlertRule(editingRule.id, values);
        message.success(phrase('规则已更新'));
      } else {
        await createAlertRule(values);
        message.success(phrase('规则已创建'));
      }
      setModalVisible(false);
      loadData();
    } catch (err) {
      if (err.message) message.error(phrase('操作失败: ') + err.message);
    } finally {
      setSaving(false);
    }
  };

  const rulesColumns = [
    {
      title: phrase('规则名'),
      dataIndex: 'name',
      key: 'name',
      render: (t, record) => (
        <div>
          <span style={{ fontWeight: 500 }}>{t ? phrase(t) : phrase('未命名规则')}</span>
          {record.metricId && (
            <div>
              <code style={{ fontSize: 11, color: '#595959' }}>{record.metricId}</code>
            </div>
          )}
        </div>
      ),
    },
    {
      title: catalogRuleCopy.observations,
      dataIndex: 'systemStates',
      key: 'systemStates',
      width: 176,
      render: (states) => {
        const assigned = Array.isArray(states) ? states.filter((state) =>
          readableSystemKeys.includes(state?.systemKey)
          && (!selectedSystemKey || state.systemKey === selectedSystemKey)) : [];
        if (!assigned.length) {
          return <Typography.Text type="secondary">{catalogRuleCopy.noObservations}</Typography.Text>;
        }
        return (
          <div role="list" aria-label={catalogRuleCopy.observations} style={{ display: 'grid', gap: 8 }}>
            {assigned.map((state) => (
              <div key={state.systemKey} role="listitem" style={{ display: 'grid', gap: 2 }}>
                <Typography.Text strong style={{ fontSize: 11, overflowWrap: 'anywhere' }}>
                  {state.systemKey}
                </Typography.Text>
                <Space size={4} wrap>
                  <DataSourceStatusBadge
                    status={state.dataSourceStatus}
                    value={typeof state.currentValue === 'number' ? state.currentValue : null}
                    compact
                  />
                  {state.activeEventStatus && (
                    <Tag color={alertStatusColor(state.activeEventStatus)} style={{ margin: 0 }}>
                      {catalogRuleCopy.eventStatuses[state.activeEventStatus] ?? state.activeEventStatus}
                    </Tag>
                  )}
                </Space>
                {state.lastEvaluatedAt && (
                  <time dateTime={state.lastEvaluatedAt} title={catalogRuleCopy.evaluatedAt}
                    style={{ fontSize: 10, color: 'rgba(0,0,0,.6)' }}>
                    {formatBeijingTime(state.lastEvaluatedAt)}
                  </time>
                )}
              </div>
            ))}
          </div>
        );
      },
    },
    {
      title: phrase('来源'),
      dataIndex: 'source',
      key: 'source',
      align: 'center',
      render: (src, rule) => {
        const isCatalogSync = String(src || '').toUpperCase() === 'CATALOG_SYNC';
        const sourceTag = (
          <Tag color={isCatalogSync ? 'blue' : 'default'} style={{ margin: 0 }}>
            {isCatalogSync ? phrase('字典同步') : catalogRuleCopy.manualSource}
          </Tag>
        );
        const isLocked = rule.syncMode === 'LOCKED';
        const canChangeMode = canWrite && isCatalogSync && (isLocked || rule.syncMode === 'AUTO');
        if (!isCatalogSync || (!isLocked && !canChangeMode)) return sourceTag;

        const catalogVersion = typeof rule.catalogVersion === 'string' ? rule.catalogVersion.trim() : '';
        return (
          <Space direction="vertical" size={2} align="center" style={{ display: 'flex', maxWidth: 112 }}>
            {sourceTag}
            {isLocked && <Tag style={{ margin: 0 }}>{catalogRuleCopy.locked}</Tag>}
            {isLocked && rule.catalogDrift === true && (
              <Tag color="orange" style={{ margin: 0, whiteSpace: 'normal' }}>{catalogRuleCopy.drift}</Tag>
            )}
            {isLocked && catalogVersion && (
              <Typography.Text type="secondary" style={{ fontSize: 11, overflowWrap: 'anywhere' }}>
                {catalogRuleCopy.version} {catalogVersion}
              </Typography.Text>
            )}
            {canChangeMode && (
              <Popconfirm
                title={isLocked ? catalogRuleCopy.confirmUnlock : catalogRuleCopy.confirmLock}
                okText={isLocked ? catalogRuleCopy.unlock : catalogRuleCopy.lock}
                cancelText={phrase('取消')}
                onConfirm={() => handleSyncMode(rule.id, isLocked ? 'AUTO' : 'LOCKED')}
              >
                <Button
                  type="link"
                  size="small"
                  loading={syncModeBusyId === rule.id}
                  disabled={syncModeBusyId !== null}
                  style={{ paddingInline: 0, whiteSpace: 'normal', height: 'auto' }}
                >
                  {isLocked ? catalogRuleCopy.unlock : catalogRuleCopy.lock}
                </Button>
              </Popconfirm>
            )}
          </Space>
        );
      },
    },
    {
      title: phrase('阈值'),
      dataIndex: 'threshold',
      key: 'threshold',
      render: (t, record) => (
        <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12 }}>
          {record.dataSourceStatus === 'SLO_INACTIVE'
            ? phrase('SLO 未启用')
            : `${record.operator ? `${record.operator} ` : ''}${t ?? phrase('来自字典')}`}
        </span>
      ),
    },
    {
      title: phrase('状态'),
      dataIndex: 'status',
      key: 'status',
      align: 'center',
      render: (s) => {
        const meta = STATUS_MAP[s] || { color: '#8c8c8c', bg: '#f5f5f5', label: s };
        return (
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4, padding: '2px 8px', borderRadius: 4, fontSize: 12, fontWeight: 500, background: meta.bg, color: meta.color, border: `1px solid ${meta.border}` }}>
            <span style={{ width: 6, height: 6, borderRadius: '50%', display: 'inline-block', background: meta.color }} />
            {phrase(meta.label)}
          </span>
        );
      },
    },
    { title: phrase('通知方式'), dataIndex: 'notify', key: 'notify', render: (t) => t || phrase('未配置') },
    {
      title: phrase('操作'),
      key: 'actions',
      align: 'center',
      width: 100,
      render: (_, record) => {
        const deleteButton = <Button type="link" size="small" danger icon={<DeleteOutlined />} />;
        return (
          <Space>
            <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
              <Button type="link" size="small" icon={<EditOutlined />} onClick={() => handleEdit(record)} />
            </PermissionGate>
            {canWrite ? (
              <Popconfirm title={phrase('确认删除此规则?')} onConfirm={() => handleDelete(record.id)}>
                {deleteButton}
              </Popconfirm>
            ) : (
              <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
                {deleteButton}
              </PermissionGate>
            )}
          </Space>
        );
      },
    },
  ];

  return (
    <div>
      <div style={{ marginBottom: 16 }}>
        <Title level={4} style={{ margin: 0 }}>
          <AlertOutlined style={{ marginRight: 8 }} />
          {phrase('告警规则')}
        </Title>
        <Paragraph type="secondary" style={{ marginBottom: 0, marginTop: 4 }}>
          {phrase('内置告警规则引擎持续评估受治理指标；事件同时保留阈值、观测值和数据来源证据')}
        </Paragraph>
      </div>

      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 16, alignItems: 'flex-start' }}>
        {/* 左: 告警规则表 */}
        <Card
          title={phrase('告警规则')}
          style={{ flex: '3 1 640px', minWidth: 0 }}
          extra={(
            <Space wrap>
              <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
                <Button
                  size="small"
                  icon={<SyncOutlined spin={syncing} />}
                  loading={syncing}
                  onClick={handlePreviewSync}
                >
                  {phrase('从指标字典同步')}
                </Button>
              </PermissionGate>
              <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
                <Button
                  size="small"
                  icon={<PlayCircleOutlined />}
                  loading={evaluating}
                  onClick={handleEvaluateNow}
                >
                  {phrase('立即评估')}
                </Button>
              </PermissionGate>
              <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
                <Button type="primary" size="small" icon={<PlusOutlined />} onClick={handleCreate}>
                  {phrase('新增')}
                </Button>
              </PermissionGate>
            </Space>
          )}
          loading={rulesLoading}
        >
          {ruleRead.failed && renderReadError('rules', ruleRead, catalogRuleCopy.rulesReadError)}
          {(!ruleRead.failed || rules.length > 0) && (
            <Table
              dataSource={rules}
              columns={localizeColumns(rulesColumns)}
              rowKey="id"
              pagination={false}
              size="small"
              scroll={{ x: 680 }}
              locale={{ emptyText: <Empty description={phrase('暂无告警规则')} /> }}
            />
          )}
        </Card>

        {/* 右: 告警闭环时间线 */}
        <Card title={phrase('告警闭环')} loading={eventsLoading} style={{ flex: '2 1 360px', minWidth: 0 }}>
          {eventRead.failed && renderReadError('events', eventRead, catalogRuleCopy.eventsReadError)}
          {events.length > 0 ? (
            <div style={{ fontSize: 13 }}>
              {events.map((evt, idx) => {
                const evtStatus = String(evt.status || 'UNKNOWN').toUpperCase();
                const isFiring = evtStatus === 'FIRING';
                const isAcked = evtStatus === 'ACKED';
                const isOpen = isFiring || isAcked;
                return (
                  <div
                    key={evt.id || idx}
                    style={{
                      padding: '10px 0',
                      borderBottom: idx < events.length - 1 ? '1px solid #f0f0f0' : 'none',
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                      <b style={{ color: alertSeverityColor(evt.severity) }}>
                        {evt.ruleName || phrase('指标告警')}
                      </b>
                      <Tag color={alertStatusColor(evtStatus)} style={{ margin: 0 }}>{evtStatus}</Tag>
                      {evt.systemKey && (
                        <Tag color="geekblue" style={{ margin: 0 }}>
                          {phrase('系统 ')}{evt.systemKey}
                        </Tag>
                      )}
                      <span style={{ marginLeft: 'auto', color: 'rgba(0,0,0,.45)', fontSize: 11 }}>
                        {formatBeijingTime(evt.firedAt) || '-'}
                      </span>
                    </div>
                    <p style={{ color: 'rgba(0,0,0,.65)', margin: '6px 0' }}>{evt.message || phrase('暂无事件说明')}</p>
                    {evt.acknowledgmentNote && (
                      <p style={{ margin: '6px 0', overflowWrap: 'anywhere', whiteSpace: 'pre-wrap' }}>
                        <Typography.Text type="secondary">{phrase('确认备注')} </Typography.Text>
                        <span>{evt.acknowledgmentNote}</span>
                      </p>
                    )}
                    <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap', fontSize: 11 }}>
                      <DataSourceStatusBadge
                        status={evt.sourceStatus}
                        value={evt.observedValue}
                        compact
                      />
                      <code style={{ color: '#595959' }}>{evt.metricId || 'metric-id-unavailable'}</code>
                      {evt.threshold != null && (
                        <span style={{ color: 'rgba(0,0,0,.65)', fontFamily: '"JetBrains Mono", monospace' }}>
                          {phrase('观测值 ')}{evt.observedValue ?? '-'} / {phrase('阈值 ')}{evt.threshold}
                        </span>
                      )}
                      <span style={{ color: 'rgba(0,0,0,.45)' }}>
                        {phrase('来源 ')}{evt.source || 'unknown'}{phrase(' · 样本 ')}{evt.sampleSize ?? 0}
                      </span>
                      {evt.acknowledgedBy && (
                        <span>{phrase('确认人 {0}', [evt.acknowledgedBy])}</span>
                      )}
                      {evt.acknowledgedAt && (
                        <span>{phrase('确认时间 {0}', [formatBeijingTime(evt.acknowledgedAt)])}</span>
                      )}
                      {evt.resolvedAt && (
                        <span style={{ color: '#389e0d' }}>
                          {phrase('恢复时间 ')}{formatBeijingTime(evt.resolvedAt)}
                        </span>
                      )}
                      {isOpen && evt.id != null && (
                        <Space size={4} style={{ marginLeft: 'auto' }}>
                          {isFiring && (
                            <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
                              <Button
                                size="small"
                                icon={<CheckOutlined />}
                                loading={eventBusyId === evt.id}
                                onClick={() => setAcknowledgingEvent(evt)}
                              >
                                {phrase('确认告警')}
                              </Button>
                            </PermissionGate>
                          )}
                          <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
                            <Button
                              size="small"
                              type="primary"
                              ghost
                              icon={<CheckCircleOutlined />}
                              loading={eventBusyId === evt.id}
                              onClick={() => handleResolveEvent(evt)}
                            >
                              {phrase('解决告警')}
                            </Button>
                          </PermissionGate>
                        </Space>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          ) : !eventRead.failed && (
            <Empty description={phrase('暂无告警事件')} />
          )}
        </Card>
      </div>

      <Modal
        title={catalogRuleCopy.previewTitle}
        open={canWrite && syncPreview !== null}
        onOk={syncPreviewConflict ? handlePreviewSync : handleSyncFromCatalog}
        onCancel={() => setSyncPreview(null)}
        okText={syncPreviewConflict ? catalogRuleCopy.refreshPreview : catalogRuleCopy.confirmSync}
        cancelText={phrase('取消')}
        confirmLoading={syncing}
        cancelButtonProps={{ disabled: syncing }}
        closable={!syncing}
        maskClosable={!syncing}
        keyboard={!syncing}
      >
        {syncPreviewConflict && <Alert type="warning" showIcon message={catalogRuleCopy.previewConflict} />}
        {syncPreview && !syncPreviewConflict && (
          <>
            <Paragraph type="secondary">{catalogRuleCopy.previewScope}</Paragraph>
            <Descriptions size="small" column={{ xs: 1, sm: 2, md: 2, lg: 2, xl: 2, xxl: 2 }}>
              {[
                [catalogRuleCopy.previewVersion, syncPreview.catalogVersion],
                [catalogRuleCopy.created, syncPreview.createdCount],
                [catalogRuleCopy.updated, syncPreview.updatedCount],
                [catalogRuleCopy.deactivated, syncPreview.deactivatedCount],
                [catalogRuleCopy.unchanged, syncPreview.unchangedCount],
                [catalogRuleCopy.skippedCustom, syncPreview.skippedCustomCount],
                [catalogRuleCopy.skippedLocked, syncPreview.skippedLockedCount],
              ].map(([label, value]) => (
                <Descriptions.Item key={label} label={label}>{value ?? '—'}</Descriptions.Item>
              ))}
            </Descriptions>
          </>
        )}
      </Modal>

      <Modal
        title={phrase('确认告警')}
        open={acknowledgingEvent !== null}
        onOk={handleAckEvent}
        onCancel={closeAcknowledgment}
        okText={phrase('确认告警')}
        cancelText={phrase('取消')}
        confirmLoading={eventBusyId !== null}
        cancelButtonProps={{ disabled: eventBusyId !== null }}
        closable={eventBusyId === null}
        maskClosable={eventBusyId === null}
        keyboard={eventBusyId === null}
      >
        <Form layout="vertical">
          <Form.Item label={phrase('确认备注')} htmlFor="alert-acknowledgment-note">
            <Input.TextArea
              id="alert-acknowledgment-note"
              value={acknowledgmentNote}
              onChange={(event) => setAcknowledgmentNote(event.target.value)}
              maxLength={ACK_NOTE_MAX_LENGTH}
              rows={3}
              showCount
            />
          </Form.Item>
        </Form>
      </Modal>

      {/* 新建/编辑 Modal */}
      <Modal
        title={editingRule ? phrase('编辑告警规则') : phrase('新建告警规则')}
        open={modalVisible}
        onOk={handleSubmit}
        onCancel={() => setModalVisible(false)}
        confirmLoading={saving}
        forceRender
        destroyOnHidden
      >
        <Form form={form} layout="vertical" style={{ marginTop: 16 }}>
          <Form.Item name="name" label={phrase('规则名称')} rules={[{ required: true, message: phrase('请输入规则名称') }]}>
            <Input placeholder={phrase('例: 首 Token P95 异常')} />
          </Form.Item>
          <Form.Item name="metricId" label={phrase('指标 ID')}>
            <Input placeholder={phrase('格式示例：RUN-024')} />
          </Form.Item>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="operator" label={phrase('比较符')} initialValue=">">
              <Select style={{ width: 110 }}>
                <Option value=">">&gt;</Option>
                <Option value=">=">&gt;=</Option>
                <Option value="<">&lt;</Option>
                <Option value="<=">&lt;=</Option>
              </Select>
            </Form.Item>
            <Form.Item
              name="threshold"
              label={phrase('阈值')}
              extra={editingRule?.source === 'CATALOG_SYNC'
                ? phrase('编辑字典同步规则后将转为自定义规则，后续同步不会覆盖')
                : phrase('留空时自动匹配指标字典 SLO')}
            >
              <Input placeholder={phrase('SLO 未启用')} />
            </Form.Item>
            <Form.Item name="severity" label={phrase('严重级别')} initialValue="WARNING">
              <Select style={{ width: 120 }}>
                <Option value="CRITICAL">{phrase('严重')}</Option>
                <Option value="WARNING">{phrase('预警')}</Option>
                <Option value="INFO">{phrase('信息')}</Option>
              </Select>
            </Form.Item>
          </Space>
          <Form.Item name="status" label={phrase('状态')} initialValue="active">
            <Select>
              <Option value="active">{phrase('启用')}</Option>
              <Option value="observing">{phrase('观察')}</Option>
              <Option value="disabled">{phrase('禁用')}</Option>
            </Select>
          </Form.Item>
          <Form.Item name="notify" label={phrase('通知方式')} initialValue="企微">
            <Select>
              <Option value="企微">{phrase('企微')}</Option>
              <Option value="企微 + 短信">{phrase('企微 + 短信')}</Option>
              <Option value="邮件">{phrase('邮件')}</Option>
              <Option value="企微 + 邮件 + 短信">{phrase('企微 + 邮件 + 短信')}</Option>
            </Select>
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}

function alertSeverityColor(severity) {
  const normalized = String(severity || '').toUpperCase();
  if (normalized === 'CRITICAL' || normalized === 'ERROR' || normalized === 'HIGH') return '#cf1322';
  if (normalized === 'WARNING' || normalized === 'WARN' || normalized === 'MEDIUM') return '#d48806';
  return '#1677ff';
}

function alertStatusColor(status) {
  const normalized = String(status || '').toUpperCase();
  if (normalized === 'FIRING') return 'error';
  if (normalized === 'ACKED') return 'warning';
  if (normalized === 'RESOLVED') return 'success';
  return 'default';
}

const STATUS_MAP = {
  triggered: { label: '触发中', color: '#ff4d4f', bg: '#fff2f0', border: '#ffccc7' },
  observing: { label: '观察', color: '#faad14', bg: '#fffbe6', border: '#ffe58f' },
  normal: { label: '正常', color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f' },
  active: { label: '启用', color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f' },
  disabled: { label: '禁用', color: '#8c8c8c', bg: '#f5f5f5', border: '#d9d9d9' },
};

export default AlertRulesPage;
