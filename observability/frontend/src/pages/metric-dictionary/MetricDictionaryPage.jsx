import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useI18n } from '../../i18n/I18nProvider';
import { metricDisplayName } from '../../i18n/metricPresentation';
import { localizeColumns } from '../../i18n/phrases';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Input from 'antd/es/input';
import message from 'antd/es/message';
import Modal from 'antd/es/modal';
import Select from 'antd/es/select';
import Space from 'antd/es/space';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import {
  CheckCircleOutlined, CloudUploadOutlined, DeleteOutlined, DownloadOutlined,
  EditOutlined, PlusOutlined, RollbackOutlined, SendOutlined,
} from '@ant-design/icons';
import {
  commitMetricDictionaryImport,
  createMetricDictionaryEntry,
  deleteMetricDictionaryEntry,
  exportMetricDictionary,
  fetchMetricDictionaryEntries,
  fetchMetricDictionaryFacets,
  fetchMetricDictionaryReleaseCheck,
  fetchMetricDictionaryVersions,
  publishMetricDictionaryDraft,
  resetMetricDictionaryDraft,
  updateMetricDictionaryEntry,
  validateMetricDictionaryDraft,
  validateMetricDictionaryImport,
} from '../../api/client';
import MetricEditorDrawer from './MetricEditorDrawer';
import MetricImportModal from './MetricImportModal';
import MetricPublishModal from './MetricPublishModal';
import PermissionGate from '../../components/PermissionGate';
import {
  STATUS_META, buildDictionaryQuery, buildExportQuery, createNewMetricDraft,
} from './metricDictionaryModel';
import { useAuth } from '../../security/AuthContext';
import './metricDictionary.css';

const EMPTY_PAGE = { items: [], total: 0, page: 0, size: 20, revision: 0, versionCode: '—', contentSha256: '—' };
const DRAFT_WRITE_PERMISSION = 'OBS_METRIC_DICT_WRITE';
const DRAFT_PUBLISH_PERMISSION = 'OBS_METRIC_DICT_PUBLISH';
const EMPTY_FILTERS = {
  q: '', dimension: 'all', subDimension: 'all', dataSource: 'all', implementationMethod: 'all',
  businessPriority: 'all', implementationPriority: 'all', implementationStatus: 'all',
};
const READY_RELEASE_CHECK = { status: 'READY', changes: [], technicalFields: [], message: '可发布' };

function errorText(error) {
  return error?.response?.data?.message || error?.message || '请求失败';
}

function options(counts = {}) {
  return Object.entries(counts).map(([value, count]) => ({ value, label: `${value} (${count})` }));
}

function StatusTag({ value }) {
  const meta = STATUS_META[value] || { label: value, color: 'default' };
  return <Tag color={meta.color}>{meta.label}</Tag>;
}

export default function MetricDictionaryPage() {
  useI18n();
  const { hasPermission } = useAuth();
  const canWriteDraft = hasPermission(DRAFT_WRITE_PERMISSION);
  const canPublishDraft = hasPermission(DRAFT_PUBLISH_PERMISSION);
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [page, setPage] = useState(0);
  const [data, setData] = useState(EMPTY_PAGE);
  const [facets, setFacets] = useState({});
  const [versions, setVersions] = useState([]);
  const [releaseCheck, setReleaseCheck] = useState(READY_RELEASE_CHECK);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [editor, setEditor] = useState(null);
  const [editorError, setEditorError] = useState('');
  const [saving, setSaving] = useState(false);
  const [importOpen, setImportOpen] = useState(false);
  const [importPreview, setImportPreview] = useState(null);
  const [importing, setImporting] = useState(false);
  const [publishOpen, setPublishOpen] = useState(false);
  const [validation, setValidation] = useState(null);
  const [publishing, setPublishing] = useState(false);
  const lastTrigger = useRef(null);
  const [modal, contextHolder] = Modal.useModal();

  const query = useMemo(() => buildDictionaryQuery(filters, page), [filters, page]);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [entries, nextFacets, nextVersions, nextReleaseCheck] = await Promise.all([
        fetchMetricDictionaryEntries(query),
        fetchMetricDictionaryFacets(),
        fetchMetricDictionaryVersions(),
        fetchMetricDictionaryReleaseCheck(),
      ]);
      setData(entries || EMPTY_PAGE);
      setFacets(nextFacets || {});
      setVersions(nextVersions || []);
      setReleaseCheck(nextReleaseCheck || READY_RELEASE_CHECK);
    } catch (nextError) {
      setError(errorText(nextError));
    } finally {
      setLoading(false);
    }
  }, [query]);

  useEffect(() => { load(); }, [load]);

  const setFilter = (name, value) => {
    setFilters((current) => ({ ...current, [name]: value }));
    setPage(0);
  };

  const openNew = (event) => {
    lastTrigger.current = event.currentTarget;
    setEditorError('');
    setEditor(createNewMetricDraft());
  };

  const openEdit = (entry, event) => {
    lastTrigger.current = event.currentTarget;
    setEditorError('');
    setEditor(entry);
  };

  const saveEntry = async (entry) => {
    setSaving(true);
    setEditorError('');
    try {
      if (data.items.some((row) => row.metricId === entry.metricId)) {
        await updateMetricDictionaryEntry(entry.metricId, entry, data.revision);
      } else {
        await createMetricDictionaryEntry(entry, data.revision);
      }
      message.success('已保存到草稿');
      setEditor(null);
      await load();
    } catch (nextError) {
      setEditorError(errorText(nextError));
    } finally {
      setSaving(false);
    }
  };

  const remove = (entry) => {
    modal.confirm({
      title: `删除 ${entry.metricId}？`,
      content: '只删除当前草稿；存在事实、告警或展示配置引用时后端会拒绝。',
      okText: '删除草稿项', cancelText: '取消', okType: 'danger',
      onOk: async () => {
        await deleteMetricDictionaryEntry(entry.metricId, data.revision);
        message.success('已从草稿删除');
        await load();
      },
    });
  };

  const validateAndOpenPublish = async () => {
    try {
      const [report, nextReleaseCheck] = await Promise.all([
        validateMetricDictionaryDraft(), fetchMetricDictionaryReleaseCheck(),
      ]);
      setValidation(report);
      setReleaseCheck(nextReleaseCheck || READY_RELEASE_CHECK);
      setPublishOpen(true);
    } catch (nextError) {
      message.error(errorText(nextError));
    }
  };

  const publish = async (revision, summary) => {
    setPublishing(true);
    try {
      await publishMetricDictionaryDraft(revision, summary);
      message.success('指标字典已发布');
      setPublishOpen(false);
      await load();
    } catch (nextError) {
      message.error(errorText(nextError));
    } finally {
      setPublishing(false);
    }
  };

  const reset = () => modal.confirm({
    title: '重置当前草稿？',
    content: '草稿将恢复为当前 ACTIVE 内容，尚未发布的修改会丢失。',
    okText: '确认重置', cancelText: '取消', okType: 'danger',
    onOk: async () => { await resetMetricDictionaryDraft(data.revision); message.success('草稿已重置'); await load(); },
  });

  const validateImport = async (file) => {
    setImporting(true);
    try {
      setImportPreview(await validateMetricDictionaryImport(file, data.revision));
    } catch (nextError) {
      message.error(errorText(nextError));
    } finally {
      setImporting(false);
    }
  };

  const commitImport = async (jobId) => {
    setImporting(true);
    try {
      await commitMetricDictionaryImport(jobId, data.revision);
      message.success('整表已导入草稿');
      setImportOpen(false);
      setImportPreview(null);
      await load();
    } catch (nextError) {
      message.error(errorText(nextError));
    } finally {
      setImporting(false);
    }
  };

  const download = async () => {
    try {
      const blob = await exportMetricDictionary(buildExportQuery(filters, 'ACTIVE'));
      const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob]));
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `指标字典-${versions.find((item) => item.state === 'ACTIVE')?.versionCode || 'ACTIVE'}.xlsx`;
      anchor.click();
      URL.revokeObjectURL(url);
    } catch (nextError) {
      message.error(errorText(nextError));
    }
  };

  const downloadFull = async () => {
    try {
      const blob = await exportMetricDictionary({ version: 'ACTIVE' });
      const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob]));
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `指标字典-${versions.find((item) => item.state === 'ACTIVE')?.versionCode || 'ACTIVE'}-FULL.xlsx`;
      anchor.click();
      URL.revokeObjectURL(url);
    } catch (nextError) {
      message.error(errorText(nextError));
    }
  };

  const columns = [
    { title: '指标 ID', dataIndex: 'metricId', width: 108, fixed: 'left', render: (value) => <span className="metric-dictionary-id">{value}</span> },
    { title: '指标名称', dataIndex: 'displayName', width: 180, render: (_, entry) => metricDisplayName(entry) },
    { title: '一级维度', dataIndex: 'dimension', width: 90 },
    { title: '二级维度', dataIndex: 'subDimension', width: 130 },
    { title: '数据来源', dataIndex: 'dataSource', width: 170, ellipsis: true },
    { title: '实现方式', dataIndex: 'implementationMethod', width: 200, ellipsis: true },
    { title: '业务优先级', dataIndex: 'businessPriority', width: 105 },
    { title: '实现优先级', dataIndex: 'implementationPriority', width: 110 },
    { title: '状态', dataIndex: 'implementationStatus', width: 130, render: (value) => <StatusTag value={value} /> },
    { title: '定义/公式', key: 'definition', width: 320, render: (_, row) => <div className="metric-dictionary-definition">{row.payload?.definition || '—'}</div> },
    {
      title: '操作', key: 'actions', width: 104, fixed: 'right',
      render: (_, row) => <Space size={2}>
        <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION} title="编辑">
          <Button type="text" icon={<EditOutlined />} aria-label={`编辑 ${row.metricId}`} onClick={(event) => openEdit(row, event)} />
        </PermissionGate>
        <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION} title="删除">
          <Button danger type="text" icon={<DeleteOutlined />} aria-label={`删除 ${row.metricId}`} onClick={() => remove(row)} />
        </PermissionGate>
      </Space>,
    },
  ];

  return (
    <div className="metric-dictionary-page" data-testid="metric-dictionary-page">
      {contextHolder}
      {error && <Alert type="error" showIcon closable message="指标字典加载失败" description={error} action={<Button size="small" onClick={load}>重试</Button>} style={{ marginBottom: 12 }} />}
      {releaseCheck.status !== 'READY' && (
        <Alert
          data-testid="metric-release-gate"
          type="warning"
          showIcon
          message="草稿包含待部署的技术契约变更"
          description={releaseCheck.message || releaseCheck.changes?.slice(0, 6).map((change) => `${change.metricId}.${change.field}`).join('；')}
          style={{ marginBottom: 12 }}
        />
      )}
      {releaseCheck.baselineContentStatus && releaseCheck.baselineContentStatus !== 'MATCH' && (
        <Alert
          data-testid="metric-baseline-drift"
          type="info"
          showIcon
          message="YAML 基线存在内容漂移"
          description={`内容状态：${releaseCheck.baselineContentStatus}；技术状态：${releaseCheck.baselineTechnicalStatus || '未知'}；技术漂移 ${releaseCheck.baselineDriftCount || 0} 项。该诊断不阻断展示字段发布。`}
          style={{ marginBottom: 12 }}
        />
      )}
      <Card className="metric-dictionary-summary">
        <div className="metric-dictionary-summary-grid">
          <div><div className="metric-dictionary-summary-label">草稿指标数</div><div className="metric-dictionary-summary-value" data-testid="dictionary-total">{data.total}</div></div>
          <div><div className="metric-dictionary-summary-label">当前草稿</div><div className="metric-dictionary-summary-value">{data.versionCode}</div></div>
          <div><div className="metric-dictionary-summary-label">草稿修订号</div><div className="metric-dictionary-summary-value">r{data.revision}</div></div>
          <div><div className="metric-dictionary-summary-label">内容 SHA</div><div className="metric-dictionary-summary-value metric-dictionary-summary-hash" title={data.contentSha256}>{data.contentSha256}</div></div>
        </div>
      </Card>
      <Card>
        <div className="metric-dictionary-toolbar">
          <div className="metric-dictionary-toolbar-top">
            <Input.Search aria-label="搜索指标" placeholder="搜索 ID / 名称 / 定义" allowClear style={{ width: 220 }} value={filters.q} onChange={(event) => setFilter('q', event.target.value)} />
            <div className="metric-dictionary-actions">
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label="新建指标" icon={<PlusOutlined />} type="primary" onClick={openNew}>新建指标</Button>
              </PermissionGate>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label="导入整表" icon={<CloudUploadOutlined />} onClick={() => { setImportPreview(null); setImportOpen(true); }}>导入整表</Button>
              </PermissionGate>
              <Button aria-label="导出 ACTIVE" icon={<DownloadOutlined />} onClick={download}>导出当前筛选</Button>
              <Button aria-label="导出全量 ACTIVE" icon={<DownloadOutlined />} onClick={downloadFull}>导出全量 ACTIVE</Button>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label="校验草稿" icon={<CheckCircleOutlined />} onClick={async () => { const report = await validateMetricDictionaryDraft(); setValidation(report); message[report.errors?.length ? 'error' : 'success'](report.errors?.length ? `校验发现 ${report.errors.length} 项错误` : '草稿校验通过'); }}>校验草稿</Button>
              </PermissionGate>
              <PermissionGate allowed={canPublishDraft} code={DRAFT_PUBLISH_PERMISSION}>
                <Button aria-label="发布草稿" icon={<SendOutlined />} onClick={validateAndOpenPublish}>发布草稿</Button>
              </PermissionGate>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label="重置草稿" icon={<RollbackOutlined />} danger onClick={reset}>重置草稿</Button>
              </PermissionGate>
            </div>
          </div>
          <div className="metric-dictionary-filters">
            <Select aria-label="一级维度" value={filters.dimension} virtual={false} style={{ width: 120 }} options={[{ value: 'all', label: '一级维度' }, ...options(facets.dimension)]} onChange={(value) => setFilter('dimension', value)} />
            <Select aria-label="二级维度" value={filters.subDimension} style={{ width: 130 }} options={[{ value: 'all', label: '二级维度' }, ...options(facets.subDimension)]} onChange={(value) => setFilter('subDimension', value)} />
            <Select aria-label="数据来源" value={filters.dataSource} style={{ width: 145 }} options={[{ value: 'all', label: '数据来源' }, ...options(facets.dataSource)]} onChange={(value) => setFilter('dataSource', value)} />
            <Select aria-label="实现方式" value={filters.implementationMethod} style={{ width: 155 }} options={[{ value: 'all', label: '实现方式' }, ...options(facets.implementationMethod)]} onChange={(value) => setFilter('implementationMethod', value)} />
            <Select aria-label="业务优先级" value={filters.businessPriority} style={{ width: 125 }} options={[{ value: 'all', label: '业务优先级' }, ...options(facets.businessPriority)]} onChange={(value) => setFilter('businessPriority', value)} />
            <Select aria-label="实现状态" value={filters.implementationStatus} style={{ width: 135 }} options={[{ value: 'all', label: '实现状态' }, ...options(facets.implementationStatus)]} onChange={(value) => setFilter('implementationStatus', value)} />
          </div>
        </div>
        <div className="metric-dictionary-table-wrap">
          <Table
            rowKey="metricId"
            loading={loading}
            dataSource={data.items}
            columns={localizeColumns(columns)}
            size="small"
            scroll={{ x: 1660 }}
            pagination={{
              current: page + 1, pageSize: data.size || 20, total: data.total,
              showSizeChanger: false, showTotal: (total) => `共 ${total} 项`,
              onChange: (next) => setPage(next - 1),
            }}
          />
        </div>
      </Card>
      <MetricEditorDrawer
        open={Boolean(editor)} entry={editor} saving={saving} error={editorError}
        onSave={saveEntry} onClose={() => setEditor(null)} afterClose={() => lastTrigger.current?.focus()}
      />
      <MetricImportModal
        open={importOpen} preview={importPreview} loading={importing}
        onValidate={validateImport} onCommit={commitImport} onCancel={() => setImportOpen(false)}
      />
      <MetricPublishModal
        open={publishOpen} revision={data.revision} validation={validation} releaseCheck={releaseCheck} loading={publishing}
        onPublish={publish} onCancel={() => setPublishOpen(false)}
      />
    </div>
  );
}
