import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useI18n } from '../../i18n/I18nProvider';
import {
  metricDisplayName,
  dimensionLabel,
  subDimensionLabel,
  metricDefinition,
  metricDataSource,
  metricImplementationMethod,
  catalogMetadataTerm,
} from '../../i18n/metricPresentation';
import { phrase, localizeColumns } from '../../i18n/phrases';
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
import Tooltip from 'antd/es/tooltip';
import {
  CheckCircleOutlined, CloudUploadOutlined, DeleteOutlined, DownloadOutlined,
  EditOutlined, PlusOutlined, RollbackOutlined, SendOutlined, SyncOutlined,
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
  syncMetricDictionaryBaseline,
  updateMetricDictionaryEntry,
  validateMetricDictionaryDraft,
  validateMetricDictionaryImport,
} from '../../api/client';
import MetricEditorDrawer from './MetricEditorDrawer';
import { ErrorDescription, LocalizedErrorNotice, describeError } from './errorNotice';
import MetricImportModal from './MetricImportModal';
import MetricPublishModal from './MetricPublishModal';
import PermissionGate from '../../components/PermissionGate';
import {
  STATUS_META, buildDictionaryQuery, buildExportQuery, createNewMetricDraft,
} from './metricDictionaryModel';
import { useAuth } from '../../security/AuthContext';
import './metricDictionary.css';

// Hook modals keep their content mounted while the surrounding locale changes.
function ConfirmationCopy({ text, values }) {
  useI18n();
  return <>{phrase(text, values)}</>;
}

const EMPTY_PAGE = { items: [], total: 0, page: 0, size: 20, revision: 0, versionCode: '—', contentSha256: '—' };
const DRAFT_WRITE_PERMISSION = 'OBS_METRIC_DICT_WRITE';
const DRAFT_PUBLISH_PERMISSION = 'OBS_METRIC_DICT_PUBLISH';
const FILTER_FIELDS = [
  ['dimension', '一级维度', 130],
  ['subDimension', '二级维度', 145],
  ['dataSource', '数据来源', 160],
  ['implementationMethod', '实现方式', 170],
  ['businessPriority', '业务优先级', 135],
  ['implementationStatus', '实现状态', 185],
];
const READY_RELEASE_CHECK = { status: 'READY', changes: [], technicalFields: [], message: '可发布' };

function options(counts = {}) {
  return Object.entries(counts).map(([value, count]) => ({ value, label: `${catalogMetadataTerm(subDimensionLabel(dimensionLabel(value)))} (${count})` }));
}

function StatusTag({ value }) {
  useI18n();
  const meta = STATUS_META[value] || { label: value, color: 'default' };
  return <Tag color={meta.color}>{phrase(meta.label)}</Tag>;
}

export default function MetricDictionaryPage() {
  useI18n();
  const { hasPermission } = useAuth();
  const canWriteDraft = hasPermission(DRAFT_WRITE_PERMISSION);
  const canPublishDraft = hasPermission(DRAFT_PUBLISH_PERMISSION);
  const [filters, setFilters] = useState({ q: '' });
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
  const latestLoad = useRef(0);

  const load = useCallback(async () => {
    const request = ++latestLoad.current;
    setLoading(true);
    setError('');
    try {
      const [entries, nextFacets, nextVersions, nextReleaseCheck] = await Promise.all([
        fetchMetricDictionaryEntries(query),
        fetchMetricDictionaryFacets(),
        fetchMetricDictionaryVersions(),
        fetchMetricDictionaryReleaseCheck(),
      ]);
      if (request !== latestLoad.current) return;
      setData(entries || EMPTY_PAGE);
      setFacets(nextFacets || {});
      setVersions(nextVersions || []);
      setReleaseCheck(nextReleaseCheck || READY_RELEASE_CHECK);
    } catch (nextError) {
      if (request === latestLoad.current) setError(describeError(nextError));
    } finally {
      if (request === latestLoad.current) setLoading(false);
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
      message.success(phrase('已保存到草稿'));
      setEditor(null);
      await load();
    } catch (nextError) {
      setEditorError(describeError(nextError));
    } finally {
      setSaving(false);
    }
  };

  const remove = (entry) => {
    modal.confirm({
      title: <ConfirmationCopy text="删除 {0}？" values={[entry.metricId]} />,
      content: <ConfirmationCopy text="只删除当前草稿；存在事实、告警或展示配置引用时后端会拒绝。" />,
      okText: <ConfirmationCopy text="删除草稿项" />, cancelText: <ConfirmationCopy text="取消" />, okType: 'danger',
      onOk: async () => {
        await deleteMetricDictionaryEntry(entry.metricId, data.revision);
        message.success(phrase('已从草稿删除'));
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
      message.error(<LocalizedErrorNotice error={nextError} />);
    }
  };

  const publish = async (revision, summary) => {
    setPublishing(true);
    try {
      await publishMetricDictionaryDraft(revision, summary);
      message.success(phrase('指标字典已发布'));
      setPublishOpen(false);
      await load();
    } catch (nextError) {
      message.error(<LocalizedErrorNotice error={nextError} />);
    } finally {
      setPublishing(false);
    }
  };

  const reset = () => modal.confirm({
    title: <ConfirmationCopy text="重置当前草稿？" />,
    content: <ConfirmationCopy text="草稿将恢复为当前 ACTIVE 内容，尚未发布的修改会丢失。" />,
    okText: <ConfirmationCopy text="确认重置" />, cancelText: <ConfirmationCopy text="取消" />, okType: 'danger',
    onOk: async () => { await resetMetricDictionaryDraft(data.revision); message.success(phrase('草稿已重置')); await load(); },
  });

  const embeddedVersion = releaseCheck?.embeddedVersion;

  const syncBaseline = () => modal.confirm({
    title: <ConfirmationCopy text="从内置 YAML 基线同步到草稿？" />,
    content: embeddedVersion ? (
      <ConfirmationCopy
        text="将使用当前部署包内置的 YAML 基线（{0}）覆盖当前草稿，未发布的草稿修改将被替换。同步后不会直接改动线上生效版本（ACTIVE），确认无误后仍需点击「发布草稿」才会正式生效。"
        values={[embeddedVersion]}
      />
    ) : (
      <ConfirmationCopy
        text="将使用当前部署包内置的 YAML 基线覆盖当前草稿，未发布的草稿修改将被替换。同步后不会直接改动线上生效版本（ACTIVE），确认无误后仍需点击「发布草稿」才会正式生效。"
      />
    ),
    okText: <ConfirmationCopy text="确认同步" />,
    cancelText: <ConfirmationCopy text="取消" />,
    onOk: async () => {
      try {
        await syncMetricDictionaryBaseline(data.revision);
        message.success(phrase('已从内置基线同步到草稿，请检查后发布'));
        await load();
      } catch (nextError) {
        message.error(<LocalizedErrorNotice error={nextError} />);
      }
    },
  });

  const validateImport = async (file) => {
    setImporting(true);
    try {
      setImportPreview(await validateMetricDictionaryImport(file, data.revision));
    } catch (nextError) {
      message.error(<LocalizedErrorNotice error={nextError} />);
    } finally {
      setImporting(false);
    }
  };

  const commitImport = async (jobId) => {
    setImporting(true);
    try {
      await commitMetricDictionaryImport(jobId, data.revision);
      message.success(phrase('整表已导入草稿'));
      setImportOpen(false);
      setImportPreview(null);
      await load();
    } catch (nextError) {
      message.error(<LocalizedErrorNotice error={nextError} />);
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
      message.error(<LocalizedErrorNotice error={nextError} />);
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
      message.error(<LocalizedErrorNotice error={nextError} />);
    }
  };

  const columns = [
    { title: phrase('指标 ID'), dataIndex: 'metricId', width: 108, fixed: 'left', render: (value) => <span className="metric-dictionary-id">{value}</span> },
    { title: phrase('指标名称'), dataIndex: 'displayName', width: 180, render: (_, row) => metricDisplayName(row) },
    { title: phrase('一级维度'), dataIndex: 'dimension', width: 90, render: dimensionLabel },
    { title: phrase('二级维度'), dataIndex: 'subDimension', width: 130, render: subDimensionLabel },
    { title: phrase('数据来源'), dataIndex: 'dataSource', width: 170, ellipsis: true, render: (_, row) => metricDataSource(row) },
    { title: phrase('实现方式'), dataIndex: 'implementationMethod', width: 200, ellipsis: true, render: (_, row) => metricImplementationMethod(row) },
    { title: phrase('业务优先级'), dataIndex: 'businessPriority', width: 105 },
    { title: phrase('实现优先级'), dataIndex: 'implementationPriority', width: 110 },
    { title: phrase('状态'), dataIndex: 'implementationStatus', width: 130, render: (value) => <StatusTag value={value} /> },
    { title: phrase('定义/公式'), key: 'definition', width: 320, render: (_, row) => <div className="metric-dictionary-definition">{metricDefinition({ ...row, definition: row.payload?.definition }) || '—'}</div> },
    {
      title: phrase('操作'), key: 'actions', width: 104, fixed: 'right',
      render: (_, row) => <Space size={2}>
        <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION} title={phrase('编辑')}>
          <Button type="text" icon={<EditOutlined />} aria-label={phrase('编辑 {0}', [row.metricId])} onClick={(event) => openEdit(row, event)} />
        </PermissionGate>
        <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION} title={phrase('删除')}>
          <Tooltip title={phrase('删除')}><Button danger type="text" icon={<DeleteOutlined />} aria-label={phrase('删除 {0}', [row.metricId])} onClick={() => remove(row)} /></Tooltip>
        </PermissionGate>
      </Space>,
    },
  ];

  return (
    <div className="metric-dictionary-page" data-testid="metric-dictionary-page">
      {contextHolder}
      {error && <Alert type="error" showIcon closable message={phrase('指标字典加载失败')} description={<ErrorDescription detail={error} />} action={<Button size="small" onClick={load}>{phrase('重试')}</Button>} style={{ marginBottom: 12 }} />}
      {releaseCheck.status !== 'READY' && (
        <Alert
          data-testid="metric-release-gate"
          type="warning"
          showIcon
          message={phrase('草稿包含待部署的技术契约变更')}
          description={releaseCheck.message || releaseCheck.changes?.slice(0, 6).map((change) => `${change.metricId}.${change.field}`).join('；')}
          style={{ marginBottom: 12 }}
        />
      )}
      {releaseCheck.baselineContentStatus && releaseCheck.baselineContentStatus !== 'MATCH' && (
        <Alert
          data-testid="metric-baseline-drift"
          type="info"
          showIcon
          message={phrase('YAML 基线存在内容漂移')}
          description={phrase('内容状态：{0}；技术状态：{1}；技术漂移 {2} 项。该诊断不阻断展示字段发布。', [releaseCheck.baselineContentStatus, releaseCheck.baselineTechnicalStatus || phrase('未知'), releaseCheck.baselineDriftCount || 0])}
          action={canWriteDraft ? (
            <Button
              size="small"
              type="primary"
              data-testid="metric-baseline-drift-sync"
              icon={<SyncOutlined />}
              onClick={syncBaseline}
            >
              {phrase('同步基线到草稿')}
            </Button>
          ) : null}
          style={{ marginBottom: 12 }}
        />
      )}
      <Card className="metric-dictionary-summary">
        <div className="metric-dictionary-summary-grid">
          <div><div className="metric-dictionary-summary-label">{phrase('草稿指标数')}</div><div className="metric-dictionary-summary-value" data-testid="dictionary-total">{data.total}</div></div>
          <div><div className="metric-dictionary-summary-label">{phrase('当前草稿')}</div><div className="metric-dictionary-summary-value">{data.versionCode}</div></div>
          <div><div className="metric-dictionary-summary-label">{phrase('草稿修订号')}</div><div className="metric-dictionary-summary-value">r{data.revision}</div></div>
          <div><div className="metric-dictionary-summary-label">{phrase('内容 SHA')}</div><div className="metric-dictionary-summary-value metric-dictionary-summary-hash" title={data.contentSha256}>{data.contentSha256}</div></div>
        </div>
      </Card>
      <Card>
        <div className="metric-dictionary-toolbar">
          <div className="metric-dictionary-toolbar-top">
            <Input.Search aria-label={phrase('搜索指标')} placeholder={phrase('搜索 ID / 名称 / 定义')} allowClear style={{ width: 220 }} value={filters.q} onChange={(event) => setFilter('q', event.target.value)} />
            <div className="metric-dictionary-actions">
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label={phrase('新建指标')} icon={<PlusOutlined />} type="primary" onClick={openNew}>{phrase('新建指标')}</Button>
              </PermissionGate>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label={phrase('导入整表')} icon={<CloudUploadOutlined />} onClick={() => { setImportPreview(null); setImportOpen(true); }}>{phrase('导入整表')}</Button>
              </PermissionGate>
              <Button aria-label={phrase('导出 ACTIVE')} icon={<DownloadOutlined />} onClick={download}>{phrase('导出当前筛选')}</Button>
              <Button aria-label={phrase('导出全量 ACTIVE')} icon={<DownloadOutlined />} onClick={downloadFull}>{phrase('导出全量 ACTIVE')}</Button>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label={phrase('校验草稿')} icon={<CheckCircleOutlined />} onClick={async () => { const report = await validateMetricDictionaryDraft(); setValidation(report); message[report.errors?.length ? 'error' : 'success'](report.errors?.length ? phrase('校验发现 {0} 项错误', [report.errors.length]) : phrase('草稿校验通过')); }}>{phrase('校验草稿')}</Button>
              </PermissionGate>
              <PermissionGate allowed={canPublishDraft} code={DRAFT_PUBLISH_PERMISSION}>
                <Button aria-label={phrase('发布草稿')} icon={<SendOutlined />} onClick={validateAndOpenPublish}>{phrase('发布草稿')}</Button>
              </PermissionGate>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button data-testid="metric-sync-baseline" aria-label={phrase('从内置基线同步到草稿')} icon={<SyncOutlined />} onClick={syncBaseline}>{phrase('从内置基线同步到草稿')}</Button>
              </PermissionGate>
              <PermissionGate allowed={canWriteDraft} code={DRAFT_WRITE_PERMISSION}>
                <Button aria-label={phrase('重置草稿')} icon={<RollbackOutlined />} danger onClick={reset}>{phrase('重置草稿')}</Button>
              </PermissionGate>
            </div>
          </div>
          <div className="metric-dictionary-filters">
            {FILTER_FIELDS.map(([name, label, width]) => (
              <Select
                key={name}
                aria-label={phrase(label)}
                placeholder={phrase(label)}
                mode="multiple"
                allowClear
                virtual={false}
                maxTagCount={1}
                optionFilterProp="label"
                value={filters[name] || []}
                style={{ width }}
                options={options(facets[name])}
                onChange={(value) => setFilter(name, value)}
              />
            ))}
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
              showSizeChanger: false, showTotal: (total) => phrase('共 {0} 项', [total]),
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
