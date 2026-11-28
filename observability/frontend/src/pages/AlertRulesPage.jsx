import React, { useState, useEffect, useCallback } from 'react';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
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
import { PlusOutlined, EditOutlined, DeleteOutlined, AlertOutlined } from '@ant-design/icons';
import { fetchAlertRules, createAlertRule, updateAlertRule, deleteAlertRule, fetchAlertEvents } from '../api/client';
import { formatBeijingTime } from '../utils/time';
import DataSourceStatusBadge from '../components/DataSourceStatusBadge';
import PermissionGate from '../components/PermissionGate';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useAuth } from '../security/AuthContext';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

const { Title, Paragraph } = Typography;
const { Option } = Select;
const ALERT_WRITE_PERMISSION = 'OBS_ALERT_WRITE';

/**
 * AlertRulesPage — 告警规则页
 *
 * 双栏布局:
 * - 左: 告警规则表（规则名/阈值/状态/通知方式/操作按钮）
 * - 右: 告警闭环时间线（触发时间→处理动作→恢复时间）
 */
function AlertRulesPage() {
  useI18n();
  const { hasPermission } = useAuth();
  const canWrite = hasPermission(ALERT_WRITE_PERMISSION);
  const [rules, setRules] = useState([]);
  const [events, setEvents] = useState([]);
  const [loading, setLoading] = useState(true);
  const [modalVisible, setModalVisible] = useState(false);
  const [editingRule, setEditingRule] = useState(null);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();

  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const [rulesRes, eventsRes] = await Promise.allSettled([
        fetchAlertRules(),
        fetchAlertEvents(),
      ]);
      if (rulesRes.status === 'fulfilled' && rulesRes.value) {
        setRules(Array.isArray(rulesRes.value) ? rulesRes.value : []);
      } else {
        setRules([]);
      }
      if (eventsRes.status === 'fulfilled' && eventsRes.value) {
        setEvents(eventsRes.value.content || []);
      } else {
        setEvents([]);
      }
    } catch (err) {
      console.error('Failed to load alert data:', err);
      setRules([]);
      setEvents([]);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  useGlobalRefresh(loadData, { enabled: !modalVisible });

  const handleCreate = () => {
    setEditingRule(null);
    form.resetFields();
    setModalVisible(true);
  };

  const handleEdit = (rule) => {
    setEditingRule(rule);
    form.setFieldsValue(rule);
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
    { title: phrase('规则名'), dataIndex: 'name', key: 'name', render: (t) => <span style={{ fontWeight: 500 }}>{t ? phrase(t) : phrase('未命名规则')}</span> },
    { title: phrase('阈值'), dataIndex: 'threshold', key: 'threshold', render: (t, record) => (
      <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12 }}>
        {record.dataSourceStatus === 'SLO_INACTIVE' ? phrase('SLO 未启用') : (t ?? phrase('来自字典'))}
      </span>
    ) },
    {
      title: phrase('状态'), dataIndex: 'status', key: 'status', align: 'center',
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
      title: phrase('操作'), key: 'actions', align: 'center', width: 120,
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

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 420px), 1fr))', gap: 16 }}>
        {/* 左: 告警规则表 */}
        <Card
          title={phrase('告警规则')}
          extra={(
            <PermissionGate allowed={canWrite} code={ALERT_WRITE_PERMISSION}>
              <Button type="primary" size="small" icon={<PlusOutlined />} onClick={handleCreate}>{phrase('新增')}</Button>
            </PermissionGate>
          )}
          loading={loading}
        >
          <Table
            dataSource={rules}
            columns={localizeColumns(rulesColumns)}
            rowKey="id"
            pagination={false}
            size="small"
            locale={{ emptyText: <Empty description={phrase('暂无告警规则')} /> }}
          />
        </Card>

        {/* 右: 告警闭环时间线 */}
        <Card title={phrase('告警闭环')} loading={loading}>
          {events.length > 0 ? (
            <div style={{ fontSize: 13 }}>
              {events.map((evt, idx) => (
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
                    <Tag color={alertStatusColor(evt.status)} style={{ margin: 0 }}>{evt.status || 'UNKNOWN'}</Tag>
                    <span style={{ marginLeft: 'auto', color: 'rgba(0,0,0,.45)', fontSize: 11 }}>
                      {formatBeijingTime(evt.firedAt) || '-'}
                    </span>
                  </div>
                  <p style={{ color: 'rgba(0,0,0,.65)', margin: '6px 0' }}>{evt.message || phrase('暂无事件说明')}</p>
                  <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap', fontSize: 11 }}>
                    <DataSourceStatusBadge
                      status={evt.sourceStatus}
                      value={evt.observedValue}
                      compact
                    />
                    <code style={{ color: '#595959' }}>{evt.metricId || 'metric-id-unavailable'}</code>
                    <span style={{ color: 'rgba(0,0,0,.45)' }}>
                      {phrase('来源 ')}{evt.source || 'unknown'}{phrase(' · 样本 ')}{evt.sampleSize ?? 0}
                    </span>
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <Empty description={phrase('暂无告警事件')} />
          )}
        </Card>
      </div>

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
          <Form.Item
            name="threshold"
            label={phrase('阈值')}
            extra={phrase('来自指标字典 SLO，不可在此修改')}
          >
            <Input disabled placeholder={phrase('SLO 未启用')} />
          </Form.Item>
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
