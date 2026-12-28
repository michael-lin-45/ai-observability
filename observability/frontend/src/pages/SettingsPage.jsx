import React, { useState, useEffect, useCallback, useRef } from 'react';
import Button from 'antd/es/button';
import Input from 'antd/es/input';
import { useNavigate } from 'react-router-dom';
import Card from 'antd/es/card';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import Switch from 'antd/es/switch';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Typography from 'antd/es/typography';
import { SettingOutlined } from '@ant-design/icons';
import { fetchSettings, patchSettings } from '../api/client';
import { setObsAiInsightsEnabled, setObsRedactUserData } from '../lib/obsSettings';
import { notifySystemScopeUpdated } from '../lib/systemScopeEvents';
import { setObsDisplayOptions } from '../hooks/useObsDisplayOption';
import PermissionGate from '../components/PermissionGate';
import { useAuth } from '../security/AuthContext';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

const { Title, Paragraph } = Typography;
const SETTINGS_WRITE_PERMISSION = 'OBS_SETTINGS_WRITE';
const DISPLAY_OPTIONS = [
  ['showDiagnostics', '显示来源与诊断'],
  ['showSessionBusinessResult', '显示会话业务结果'],
  ['showReasoningDiagnostics', '显示推理采集诊断'],
  ['showQueryScope', '显示列表查询范围'],
  ['showInsightDiagnostics', '显示 AI 洞察诊断详情'],
];

/**
 * SettingsPage — 系统设置页
 *
 * 双栏布局（每行两张卡）:
 * - 第一行: 查询保护策略 / AI 洞察显隐开关
 * - 第二行: 采集配置 / 存储后端（只读信息）
 *
 * 调用 /api/v1/settings 获取数据
 */
function SettingsPage() {
  useI18n();
  const navigate = useNavigate();
  const { hasPermission, refreshMe } = useAuth();
  const canWrite = hasPermission(SETTINGS_WRITE_PERMISSION);
  const [loading, setLoading] = useState(true);
  const [settings, setSettings] = useState(null);
  const [systemDraft, setSystemDraft] = useState([]);
  const [saving, setSaving] = useState(false);
  const mounted = useRef(false);
  const requestGeneration = useRef(0);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      requestGeneration.current += 1;
    };
  }, []);

  const loadData = useCallback(async () => {
    const request = ++requestGeneration.current;
    setLoading(true);
    try {
      const data = await fetchSettings();
      if (!mounted.current || request !== requestGeneration.current) return;
      setSettings(data);
      setSystemDraft(Array.isArray(data?.authorizedSystems) ? data.authorizedSystems : []);
      setObsDisplayOptions(data?.displayOptions);
      setObsRedactUserData(!!(data?.redactUserData ?? data?.collection?.redactUserData));
      setObsAiInsightsEnabled(data?.aiInsightsEnabled !== false);
    } catch (err) {
      if (!mounted.current || request !== requestGeneration.current) return;
      console.error('Failed to load settings:', err);
      // Keep settings as null — render empty state
    } finally {
      if (mounted.current && request === requestGeneration.current) setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const collection = settings?.collection || {};
  const storage = settings?.storage || {};
  const redactUserData = !!(settings?.redactUserData ?? collection.redactUserData);
  const aiInsightsEnabled = settings?.aiInsightsEnabled !== false;

  const save = async (changes) => {
    const request = ++requestGeneration.current;
    setSaving(true);
    try {
      const data = await patchSettings(changes);
      if (!mounted.current || request !== requestGeneration.current) return;
      setSettings(data);
      setSystemDraft(Array.isArray(data?.authorizedSystems) ? data.authorizedSystems : []);
      setObsRedactUserData(!!(data?.redactUserData ?? data?.collection?.redactUserData ?? changes.redactUserData));
      setObsAiInsightsEnabled(data?.aiInsightsEnabled !== false);
      setObsDisplayOptions(data?.displayOptions);
      if (changes.authorizedSystems) {
        await refreshMe?.();
        notifySystemScopeUpdated();
      }
    } catch (err) {
      if (!mounted.current || request !== requestGeneration.current) return;
      console.error('Failed to update settings:', err);
    } finally {
      if (mounted.current && request === requestGeneration.current) setSaving(false);
    }
  };

  return (
    <div>
      <div style={{ marginBottom: 16 }}>
        <Title level={4} style={{ margin: 0 }}>
          <SettingOutlined style={{ marginRight: 8 }} />
          {phrase('系统设置')}
        </Title>
        <Paragraph type="secondary" style={{ marginBottom: 0, marginTop: 4 }}>
          {phrase('管理采集配置、存储设置和系统参数')}
        </Paragraph>
      </div>

      <Spin spinning={loading}>
        {!loading && !settings && (
          <Empty description={phrase('暂无设置数据')} image={Empty.PRESENTED_IMAGE_SIMPLE} style={{ marginBottom: 16 }} />
        )}
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 16 }}>
          <Card title={phrase('账号')}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 16 }}>
              <Paragraph type="secondary" style={{ marginBottom: 0, fontSize: 12 }}>
                {phrase('修改当前登录账号的密码')}
              </Paragraph>
              <Button type="primary" onClick={() => navigate('/change-password')}>{phrase('修改密码')}</Button>
            </div>
          </Card>
          <Card title={phrase('数据安全与脱敏')} extra={<Tag color="green">{phrase('基础保护常开')}</Tag>}>
            <div style={{display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 16}}>
              <strong>{phrase('增强查询脱敏')}</strong>
              <PermissionGate allowed={canWrite} code={SETTINGS_WRITE_PERMISSION}>
                <Switch aria-label={phrase('增强查询脱敏')}
                  checked={redactUserData}
                  disabled={loading || saving || !settings}
                  onChange={(checked) => save({ redactUserData: checked })}
                  data-testid="settings-redact-switch"
                />
              </PermissionGate>
            </div>
            <Paragraph type="secondary" style={{margin: '8px 0 12px', fontSize: 13}}>
              {phrase('基础保护在采集入库时生效。开启增强保护后，查询时还会隐藏识别到的金额、余额及额度。关闭后，已掩码的数据不会还原。')}
            </Paragraph>
            <details>
              <summary style={{cursor:'pointer', color:'var(--ant-color-primary, #245ba0)'}}>{phrase('查看保护规则')}</summary>
              {['密码、令牌与密钥不予展示', '手机号、证件号与银行卡号始终掩码', '客户标识按规则匿名化，姓名和邮箱等按字段保护', '保留可识别的商品与活动目录编号'].map(rule =>
                <div key={rule} style={{marginTop: 8, fontSize:13}}>{phrase(rule)}</div>)}
            </details>
          </Card>
          {/* AI 洞察显隐：关闭后该页面入口整体隐藏（导航 + 路由 + 大屏下钻） */}
          <Card
            title={phrase('AI 洞察')}
            extra={<span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{phrase('默认显示')}</span>}
          >
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 16 }}>
              <div>
                <div style={{ fontWeight: 500, fontSize: 13 }}>{phrase('是否显示 AI 洞察')}</div>
                <Paragraph type="secondary" style={{ marginBottom: 0, marginTop: 4, fontSize: 12 }}>
                  {phrase('关闭后隐藏左侧「AI 洞察」菜单，直达 /insight 的链接会回到总览大屏， 大屏上的「查看智能诊断 →」与诊断行下钻一并隐藏。重新打开即恢复。')}
                </Paragraph>
              </div>
              <PermissionGate allowed={canWrite} code={SETTINGS_WRITE_PERMISSION}>
                <Switch
                  checked={aiInsightsEnabled}
                  disabled={loading || saving || !settings}
                  onChange={(checked) => save({ aiInsightsEnabled: checked })}
                  data-testid="settings-ai-insights-switch"
                />
              </PermissionGate>
            </div>
          </Card>
          <Card title={phrase('页面显示')} style={{ gridColumn: '1 / -1' }}
            extra={<span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{phrase('默认关闭')}</span>}
          >
            <div style={{ display: 'grid', gap: 12 }}>
              {DISPLAY_OPTIONS.map(([key, label]) => (
                <div key={key} style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 16 }}>
                  <span>{phrase(label)}</span>
                  <PermissionGate allowed={canWrite} code={SETTINGS_WRITE_PERMISSION}>
                    <Switch aria-label={phrase(label)} checked={settings?.displayOptions?.[key] === true}
                      disabled={loading || saving || !settings}
                      onChange={(checked) => save({ displayOptions: { [key]: checked } })} />
                  </PermissionGate>
                </div>
              ))}
            </div>
          </Card>
          <Card title={phrase('全部授权系统')} style={{ gridColumn: '1 / -1' }}
            extra={<span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{phrase('保存后立即生效')}</span>}
          >
            <Paragraph type="secondary" style={{ marginTop: 0, fontSize: 12 }}>
              {phrase('全部授权系统不是单独的系统项，而是当前账号已授权、且开启「计入汇总」的系统集合。展示名称与计入汇总设置保存后立即生效，重启后仍然保留；系统键与生产方标识为系统接入标识，仅供查看不可修改。')}
            </Paragraph>
            {systemDraft.length === 0 ? (
              <Empty description={phrase('当前账号没有可配置的授权系统')} image={Empty.PRESENTED_IMAGE_SIMPLE} />
            ) : (
              <div style={{ display: 'grid', gap: 12 }}>
                <Table
                  rowKey="systemKey"
                  dataSource={systemDraft}
                  pagination={false}
                  size="small"
                  columns={[
                    {
                      title: phrase('展示名称'),
                      dataIndex: 'displayName',
                      key: 'displayName',
                      width: '32%',
                      render: (_, system) => (
                        <Input
                          aria-label={`${system.systemKey} ${phrase('显示名')}`}
                          value={system.displayName || ''}
                          disabled={!canWrite || saving}
                          maxLength={128}
                          onChange={(event) => {
                            const displayName = event.target.value;
                            setSystemDraft((current) => current.map((item) => (
                              item.systemKey === system.systemKey ? { ...item, displayName } : item
                            )));
                          }}
                        />
                      ),
                    },
                    {
                      title: phrase('系统键'),
                      dataIndex: 'systemKey',
                      key: 'systemKey',
                      width: '24%',
                      render: (value) => (
                        <span style={{ fontFamily: "'JetBrains Mono', monospace", fontSize: 12, color: 'rgba(0,0,0,.75)' }}>
                          {value}
                        </span>
                      ),
                    },
                    {
                      title: phrase('生产方标识'),
                      dataIndex: 'producers',
                      key: 'producers',
                      width: '30%',
                      render: (producers) => {
                        const items = Array.isArray(producers) ? producers.filter(Boolean) : [];
                        if (items.length === 0) {
                          return <span style={{ color: 'rgba(0,0,0,.35)', fontSize: 12 }}>—</span>;
                        }
                        return (
                          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 4 }}>
                            {items.map((producer) => (
                              <Tag
                                key={producer}
                                style={{ margin: 0, fontFamily: "'JetBrains Mono', monospace", fontSize: 11 }}
                              >
                                {producer}
                              </Tag>
                            ))}
                          </div>
                        );
                      },
                    },
                    {
                      title: phrase('计入汇总'),
                      dataIndex: 'includedInAll',
                      key: 'includedInAll',
                      width: 110,
                      align: 'center',
                      render: (_, system) => (
                        <PermissionGate allowed={canWrite} code={SETTINGS_WRITE_PERMISSION}>
                          <Switch
                            aria-label={`${system.systemKey} ${phrase('计入汇总')}`}
                            checked={system.includedInAll !== false}
                            disabled={saving}
                            onChange={(checked) => {
                              setSystemDraft((current) => current.map((item) => (
                                item.systemKey === system.systemKey ? { ...item, includedInAll: checked } : item
                              )));
                            }}
                          />
                        </PermissionGate>
                      ),
                    },
                  ]}
                />
                <div>
                  <PermissionGate allowed={canWrite} code={SETTINGS_WRITE_PERMISSION}>
                    <Button
                      type="primary"
                      disabled={saving || !settings}
                      onClick={() => save({
                        authorizedSystems: systemDraft.map(({ systemKey, displayName, includedInAll }) => ({
                          systemKey,
                          displayName,
                          includedInAll: includedInAll !== false,
                        })),
                      })}
                    >
                      {phrase('保存授权系统')}
                    </Button>
                  </PermissionGate>
                </div>
              </div>
            )}
          </Card>
          {/* 左: 采集配置 */}
          <Card
            title={phrase('采集配置')}
            extra={<span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{phrase('只读运行态')}</span>}
          >
            <Table
              dataSource={[
                { key: 'collector', label: 'OTel Collector', value: collection.collectorStatus || '—' },
                { key: 'sampling', label: phrase('Trace 采样率'), value: formatSamplingRate(collection.samplingRate) },
                { key: 'tag', label: phrase('Metric Tag 策略'), value: collection.tagStrategy || '—' },
                { key: 'prompt', label: phrase('Prompt 存储'), value: formatPromptStorage(collection) },
              ]}
              columns={localizeColumns(SETTINGS_COLUMNS)}
              pagination={false}
              showHeader={false}
              size="small"
            />
          </Card>

          {/* 右: 存储后端 */}
          <Card
            title={phrase('存储后端')}
            extra={<span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{phrase('只读运行态')}</span>}
          >
            <Table
              dataSource={[
                { key: 'metrics', label: 'Metrics', value: formatMetricsStorage(storage) },
                { key: 'trace', label: 'Trace', value: storage.trace || (storage.databaseType ? `${storage.databaseType} (spans)` : '—') },
                { key: 'logs', label: 'Logs', value: storage.logs || (storage.databaseType ? `${storage.databaseType} (logs)` : '—') },
                { key: 'profile', label: phrase('业务画像'), value: storage.profile || (storage.databaseType ? `${storage.databaseType} (sessions / business_events)` : '—') },
              ]}
              columns={localizeColumns(SETTINGS_COLUMNS)}
              pagination={false}
              showHeader={false}
              size="small"
            />
          </Card>
        </div>
      </Spin>
    </div>
  );
}

function formatSamplingRate(rate) {
  if (rate === null || rate === undefined || rate === '') return '—';
  return typeof rate === 'number' ? `${rate}%` : String(rate);
}

function formatPromptStorage(collection) {
  const raw = collection?.promptStorage;
  if (raw === 'enabled' || (raw == null && collection?.promptStorageEnabled === true)) {
    return phrase('已启用');
  }
  if (raw === 'disabled' || (raw == null && collection?.promptStorageEnabled === false)) {
    return phrase('已关闭');
  }
  return raw || '—';
}

function formatMetricsStorage(storage) {
  if (storage?.metrics) return storage.metrics;
  if (!storage?.databaseType) return '—';
  const redisPart = storage.redisStatus ? ` · Redis (${storage.redisStatus})` : '';
  return `${storage.databaseType} (metric_fact)${redisPart}`;
}

const SETTINGS_COLUMNS = [
  {
    title: '配置项',
    dataIndex: 'label',
    key: 'label',
    width: 140,
    render: (t) => <span style={{ fontWeight: 500, fontSize: 13 }}>{t}</span>,
  },
  {
    title: '值',
    dataIndex: 'value',
    key: 'value',
    render: (v) => {
      // OTel Collector 状态特殊处理
      if (v === 'online' || v === 'Online' || v === 'running') {
        return (
          <span style={{
            display: 'inline-flex', alignItems: 'center', gap: 4,
            padding: '2px 8px', borderRadius: 4, fontSize: 12, fontWeight: 500,
            background: '#f6ffed', color: '#52c41a', border: '1px solid #b7eb8f',
          }}>
            <span style={{ width: 6, height: 6, borderRadius: '50%', display: 'inline-block', background: '#52c41a' }} />
            {String(v).toLowerCase()}
          </span>
        );
      }
      if (v === 'offline') {
        return <Tag color="error">offline</Tag>;
      }
      return <span style={{ fontSize: 13 }}>{v}</span>;
    },
  },
];

export default SettingsPage;
