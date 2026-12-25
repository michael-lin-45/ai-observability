import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Descriptions from 'antd/es/descriptions';
import Empty from 'antd/es/empty';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Space from 'antd/es/space';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Tooltip from 'antd/es/tooltip';
import Typography from 'antd/es/typography';
import {
  CheckCircleOutlined,
  CopyOutlined,
  DownloadOutlined,
  HistoryOutlined,
  PlusOutlined,
  RollbackOutlined,
  SaveOutlined,
  StopOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import {
  cloneDashboardTemplate,
  createDashboardTemplate,
  disableDashboardTemplate,
  exportDashboardTemplate,
  fetchDashboardTemplate,
  fetchDashboardTemplateImpact,
  fetchDashboardTemplateVersions,
  fetchSystemCapabilities,
  importDashboardTemplate,
  listDashboardTemplates,
  previewDashboardTemplate,
  publishDashboardTemplate,
  rollbackDashboardTemplate,
  saveDashboardTemplateDraft,
} from '../../api/dashboardTemplates';
import { useAuth } from '../../security/AuthContext';
import { useI18n } from '../../i18n/I18nProvider';
import DashboardConfigEditor from './DashboardConfigEditor';
import { prepareDisplayDraft } from './displayConfigModel';

const { Text } = Typography;

const PERM_WRITE = 'OBS_DISPLAY_CONFIG_WRITE';
const PERM_PUBLISH = 'OBS_DASHBOARD_TEMPLATE_PUBLISH';

function generateRequestId() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

function isConflictError(err) {
  return err?.response?.status === 409 || err?.status === 409 || /409|conflict|drift/i.test(err?.message || '');
}

function extractErrorMessage(err, fallback) {
  return err?.response?.data?.message || err?.message || fallback;
}

function isProtectedDefault(tpl) {
  return Boolean(tpl && (tpl.systemDefault === true || String(tpl.code || '').toLowerCase() === 'default'));
}

function statusTag(status, isEn) {
  const s = String(status || '').toUpperCase();
  if (s === 'PUBLISHED' || s === 'ACTIVE') return <Tag color="green">{isEn ? 'Published' : '已发布'}</Tag>;
  if (s === 'DISABLED' || s === 'ARCHIVED') return <Tag color="default">{isEn ? 'Disabled' : '已停用'}</Tag>;
  return <Tag color="orange">{isEn ? 'Draft' : '草稿'}</Tag>;
}

function toEditorDraft(payload, fallbackDraft) {
  const base = payload && typeof payload === 'object'
    ? (payload.dashboard ? payload : { schemaVersion: 2, dashboard: { zones: payload.zones || [] }, monitor: fallbackDraft?.monitor || { hiddenMetricIds: [] } })
    : (fallbackDraft || { schemaVersion: 2, dashboard: { zones: [] }, monitor: { hiddenMetricIds: [] } });
  try {
    return prepareDisplayDraft(base);
  } catch {
    return {
      schemaVersion: 2,
      dashboard: { zones: Array.isArray(base?.dashboard?.zones) ? base.dashboard.zones : [] },
      monitor: base?.monitor || { hiddenMetricIds: [] },
    };
  }
}

function formatValidationItem(item, isEn) {
  if (!item) return '';
  if (typeof item === 'string') return item;
  const loc = [item.zoneId ? `${isEn ? 'Zone' : '分区'} ${item.zoneId}` : '', item.cardId ? `${isEn ? 'Card' : '卡片'} ${item.cardId}` : '']
    .filter(Boolean)
    .join(' / ');
  const code = item.code ? `[${item.code}] ` : '';
  const msg = item.message || item.reason || JSON.stringify(item);
  return loc ? `${loc}: ${code}${msg}` : `${code}${msg}`;
}

function downloadJson(data, filename) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}

export default function DashboardTemplateManager({
  legacyDraft,
  onLegacyDraftChange,
  catalog = [],
}) {
  const { locale } = useI18n();
  const isEn = locale === 'en-US';
  const auth = useAuth();
  const canWrite = auth?.hasPermission ? auth.hasPermission(PERM_WRITE) : false;
  const canPublish = auth?.hasPermission ? auth.hasPermission(PERM_PUBLISH) : false;

  const [templates, setTemplates] = useState([]);
  const [templatesLoaded, setTemplatesLoaded] = useState(false);
  const [templatesUnavailable, setTemplatesUnavailable] = useState(false);
  const [loadingList, setLoadingList] = useState(true);
  const [selectedId, setSelectedId] = useState(null);
  const [detail, setDetail] = useState(null);
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [capabilities, setCapabilities] = useState([]);

  const [editorDraft, setEditorDraft] = useState(null);
  const [metaForm, setMetaForm] = useState({ nameZh: '', nameEn: '', descriptionZh: '', descriptionEn: '', requiredCapabilities: '' });
  const [validation, setValidation] = useState(null);
  const [actionAlert, setActionAlert] = useState(null);
  const [busy, setBusy] = useState(false);

  // Modals
  const [createModalOpen, setCreateModalOpen] = useState(false);
  const [createForm, setCreateForm] = useState({ code: '', nameZh: '', nameEn: '', descriptionZh: '', descriptionEn: '', requiredCapabilities: '' });

  const [cloneModalOpen, setCloneModalOpen] = useState(false);
  const [cloneForm, setCloneForm] = useState({ code: '', nameZh: '', nameEn: '' });

  const [previewModal, setPreviewModal] = useState(null); // { preview, driftError }
  const [versionsModal, setVersionsModal] = useState(null); // { versions, loading }
  const [disableModal, setDisableModal] = useState(null); // { impact, loading }

  const importInputRef = useRef(null);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => { mountedRef.current = false; };
  }, []);

  const loadTemplateDetail = useCallback(async (id) => {
    if (!id) return;
    setLoadingDetail(true);
    try {
      const resp = await fetchDashboardTemplate(id);
      if (!mountedRef.current) return;
      setDetail(resp);
      setEditorDraft(toEditorDraft(resp?.draftPayload || resp?.publishedPayload, legacyDraft));
      setMetaForm({
        nameZh: resp?.nameZh || '',
        nameEn: resp?.nameEn || '',
        descriptionZh: resp?.descriptionZh || '',
        descriptionEn: resp?.descriptionEn || '',
        requiredCapabilities: Array.isArray(resp?.requiredCapabilities) ? resp.requiredCapabilities.join(', ') : '',
      });
      setValidation(null);
    } catch (err) {
      if (!mountedRef.current) return;
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to load template detail' : '加载模板详情失败') });
    } finally {
      if (mountedRef.current) setLoadingDetail(false);
    }
  }, [legacyDraft, isEn]);

  const loadTemplates = useCallback(async (preferredId = null) => {
    setLoadingList(true);
    try {
      const [listResp, capsResp] = await Promise.all([
        listDashboardTemplates(),
        fetchSystemCapabilities().catch(() => []),
      ]);
      if (!mountedRef.current) return;
      const list = Array.isArray(listResp) ? listResp : (Array.isArray(listResp?.items) ? listResp.items : []);
      if (list.length === 0) {
        setTemplates([]);
        setTemplatesLoaded(true);
        setTemplatesUnavailable(true);
        return;
      }
      setTemplates(list);
      setCapabilities(Array.isArray(capsResp) ? capsResp : []);
      setTemplatesLoaded(true);
      setTemplatesUnavailable(false);
      const nextId = preferredId ?? selectedId ?? (list.find(isProtectedDefault)?.id || list[0]?.id);
      if (nextId != null) {
        setSelectedId(nextId);
        await loadTemplateDetail(nextId);
      }
    } catch {
      if (!mountedRef.current) return;
      // Legacy fallback: when templates endpoint is not mocked or unavailable, keep DashboardConfigEditor working seamlessly.
      setTemplatesLoaded(true);
      setTemplatesUnavailable(true);
    } finally {
      if (mountedRef.current) setLoadingList(false);
    }
  }, [selectedId, loadTemplateDetail]);

  useEffect(() => {
    loadTemplates();
  }, []);

  const availableCapabilityCodes = useMemo(
    () => [...new Set((capabilities || []).map((c) => c?.capabilityCode).filter(Boolean))],
    [capabilities],
  );

  // While loading or when templates API is unavailable (e.g., legacy tests or pre-P4 backend),
  // render legacy DashboardConfigEditor cleanly so existing flows never flash empty.
  if ((!templatesLoaded || templatesUnavailable) && legacyDraft) {
    return <DashboardConfigEditor draft={legacyDraft} catalog={catalog} onChange={onLegacyDraftChange} />;
  }

  const activeTemplate = detail || templates.find((t) => t.id === selectedId) || null;
  const blockers = Array.isArray(validation?.blockers) ? validation.blockers : [];
  const warnings = Array.isArray(validation?.warnings) ? validation.warnings : [];
  const hasBlockers = blockers.length > 0;
  const protectedDefault = isProtectedDefault(activeTemplate);

  const handleSelectTemplate = async (id) => {
    setSelectedId(id);
    setActionAlert(null);
    await loadTemplateDetail(id);
  };

  const handleSaveDraft = async () => {
    if (!activeTemplate || !canWrite) return;
    setBusy(true);
    setActionAlert(null);
    try {
      const reqCaps = metaForm.requiredCapabilities
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean);
      const resp = await saveDashboardTemplateDraft(activeTemplate.id, {
        nameZh: metaForm.nameZh.trim(),
        nameEn: metaForm.nameEn.trim(),
        descriptionZh: metaForm.descriptionZh.trim(),
        descriptionEn: metaForm.descriptionEn.trim(),
        requiredCapabilities: reqCaps,
        draftPayload: { dashboard: editorDraft?.dashboard || { zones: [] } },
        expectedDraftRevision: activeTemplate.draftRevision ?? 0,
      });
      const updated = resp?.template || resp;
      if (updated?.id != null) {
        setDetail((prev) => ({ ...(prev || {}), ...updated }));
        setTemplates((prev) => prev.map((t) => (t.id === updated.id ? { ...t, ...updated } : t)));
      }
      const nextValidation = resp?.validation || null;
      setValidation(nextValidation);
      if (nextValidation?.blockers?.length > 0) {
        setActionAlert({
          type: 'warning',
          text: isEn
            ? 'Draft saved with validation blockers. Fix all blockers before publishing.'
            : '草稿已保存，但存在校验阻断项，修复前禁止发布。',
        });
      } else {
        setActionAlert({
          type: 'success',
          text: isEn ? 'Template draft saved.' : '模板草稿已保存。',
        });
      }
    } catch (err) {
      const val = err?.response?.data?.validation || err?.response?.data?.data?.validation;
      if (val) setValidation(val);
      setActionAlert({
        type: isConflictError(err) ? 'warning' : 'error',
        text: isConflictError(err)
          ? (isEn ? 'Draft revision conflict. Please reload before saving.' : '草稿版本冲突，请刷新后重试。')
          : extractErrorMessage(err, isEn ? 'Failed to save draft' : '保存草稿失败'),
      });
    } finally {
      setBusy(false);
    }
  };

  const handleCreateTemplate = async () => {
    if (!canWrite || !createForm.code.trim() || !createForm.nameZh.trim()) return;
    setBusy(true);
    setActionAlert(null);
    try {
      const reqCaps = createForm.requiredCapabilities.split(',').map((s) => s.trim()).filter(Boolean);
      const created = await createDashboardTemplate({
        code: createForm.code.trim(),
        nameZh: createForm.nameZh.trim(),
        nameEn: createForm.nameEn.trim() || createForm.nameZh.trim(),
        descriptionZh: createForm.descriptionZh.trim(),
        descriptionEn: createForm.descriptionEn.trim(),
        requiredCapabilities: reqCaps,
        draftPayload: { dashboard: { zones: [] } },
      });
      setCreateModalOpen(false);
      setCreateForm({ code: '', nameZh: '', nameEn: '', descriptionZh: '', descriptionEn: '', requiredCapabilities: '' });
      setActionAlert({ type: 'success', text: isEn ? 'Template created.' : '模板已创建。' });
      await loadTemplates(created?.id);
    } catch (err) {
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to create template' : '创建模板失败') });
    } finally {
      setBusy(false);
    }
  };

  const handleCloneTemplate = async () => {
    if (!activeTemplate || !canWrite || !cloneForm.code.trim()) return;
    setBusy(true);
    setActionAlert(null);
    try {
      const cloned = await cloneDashboardTemplate(activeTemplate.id, {
        code: cloneForm.code.trim(),
        nameZh: cloneForm.nameZh.trim() || `${activeTemplate.nameZh || activeTemplate.code} 副本`,
        nameEn: cloneForm.nameEn.trim() || `${activeTemplate.nameEn || activeTemplate.code} Copy`,
      });
      setCloneModalOpen(false);
      setCloneForm({ code: '', nameZh: '', nameEn: '' });
      setActionAlert({
        type: 'success',
        text: isEn
          ? 'Template layout cloned (zero bindings copied).'
          : '已复制模板布局（未复制任何角色或用户绑定）。',
      });
      await loadTemplates(cloned?.id);
    } catch (err) {
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to clone template' : '复制模板失败') });
    } finally {
      setBusy(false);
    }
  };

  const handleImportFile = async (event) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || !activeTemplate || !canWrite) return;
    setBusy(true);
    setActionAlert(null);
    try {
      const parsed = JSON.parse(await file.text());
      const resp = await importDashboardTemplate(activeTemplate.id, {
        payload: parsed,
        expectedDraftRevision: activeTemplate.draftRevision ?? 0,
      });
      const updated = resp?.template || resp;
      if (updated?.draftPayload) {
        setEditorDraft(toEditorDraft(updated.draftPayload, legacyDraft));
      }
      if (updated?.id != null) {
        setDetail((prev) => ({ ...(prev || {}), ...updated }));
      }
      const nextValidation = resp?.validation || null;
      setValidation(nextValidation);
      setActionAlert({
        type: nextValidation?.blockers?.length ? 'warning' : 'success',
        text: nextValidation?.blockers?.length
          ? (isEn ? 'Imported with validation blockers. Fix all blockers before publishing.' : '已导入草稿，但存在校验阻断项，请逐卡修复后再发布。')
          : (isEn ? 'Template JSON imported into draft.' : '已导入模板草稿。'),
      });
    } catch (err) {
      const val = err?.response?.data?.validation || err?.response?.data?.data?.validation;
      if (val) setValidation(val);
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to import template JSON' : '导入模板 JSON 失败') });
    } finally {
      setBusy(false);
    }
  };

  const handleExportTemplate = async () => {
    if (!activeTemplate || !canWrite) return;
    setBusy(true);
    try {
      const exported = await exportDashboardTemplate(activeTemplate.id);
      downloadJson(exported, `dashboard-template-${activeTemplate.code}-v${activeTemplate.publishedVersion || 0}.json`);
      setActionAlert({
        type: 'success',
        text: isEn
          ? 'Clean template JSON exported (bindings and users stripped).'
          : '已导出纯净模板 JSON（不含角色/用户绑定与敏感样本）。',
      });
    } catch (err) {
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to export template' : '导出模板失败') });
    } finally {
      setBusy(false);
    }
  };

  const handleOpenPreview = async () => {
    if (!activeTemplate || !canPublish) return;
    setBusy(true);
    setActionAlert(null);
    try {
      const preview = await previewDashboardTemplate(activeTemplate.id, {
        draftRevision: activeTemplate.draftRevision ?? 0,
      });
      setPreviewModal({ preview, driftError: '' });
    } catch (err) {
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to generate publish preview' : '生成发布预览失败') });
    } finally {
      setBusy(false);
    }
  };

  const handleConfirmPublish = async () => {
    if (!activeTemplate || !previewModal?.preview || !canPublish) return;
    const preview = previewModal.preview;
    setBusy(true);
    try {
      await publishDashboardTemplate(activeTemplate.id, {
        previewId: preview.previewId,
        draftRevision: preview.draftRevision ?? activeTemplate.draftRevision ?? 0,
        expectedPublishedVersion: activeTemplate.publishedVersion ?? 0,
        requestId: generateRequestId(),
      });
      setPreviewModal(null);
      setActionAlert({ type: 'success', text: isEn ? 'Template published successfully.' : '驾驶舱模板已发布生效。' });
      await loadTemplates(activeTemplate.id);
    } catch (err) {
      if (isConflictError(err)) {
        setPreviewModal((prev) => (prev ? {
          ...prev,
          driftError: isEn
            ? 'Version, access, or catalog drifted since preview. Please re-preview before publishing.'
            : '预览后草稿、权限或指标目录已发生变更（409 漂移），请重新预览后再发布。',
        } : null));
      } else {
        setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Publish failed' : '发布失败') });
      }
    } finally {
      setBusy(false);
    }
  };

  const handleOpenVersions = async () => {
    if (!activeTemplate) return;
    setVersionsModal({ versions: [], loading: true });
    try {
      const versions = await fetchDashboardTemplateVersions(activeTemplate.id);
      setVersionsModal({ versions: Array.isArray(versions) ? versions : [], loading: false });
    } catch (err) {
      setVersionsModal(null);
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to load version history' : '加载历史版本失败') });
    }
  };

  const handleRollback = async (targetVersion) => {
    if (!activeTemplate || !canPublish) return;
    setBusy(true);
    try {
      await rollbackDashboardTemplate(activeTemplate.id, {
        targetVersion,
        expectedPublishedVersion: activeTemplate.publishedVersion ?? 0,
        requestId: generateRequestId(),
      });
      setVersionsModal(null);
      setActionAlert({
        type: 'success',
        text: isEn
          ? `Rolled back to v${targetVersion} as a new traceable published version.`
          : `已回滚至 v${targetVersion} 并生成新的可追溯发布版本。`,
      });
      await loadTemplates(activeTemplate.id);
    } catch (err) {
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Rollback failed' : '回滚失败') });
    } finally {
      setBusy(false);
    }
  };

  const handleOpenDisable = async () => {
    if (!activeTemplate || protectedDefault) return;
    setDisableModal({ impact: null, loading: true });
    try {
      const impact = await fetchDashboardTemplateImpact(activeTemplate.id);
      setDisableModal({ impact, loading: false });
    } catch (err) {
      setDisableModal(null);
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Failed to load disable impact' : '加载停用影响分析失败') });
    }
  };

  const handleConfirmDisable = async () => {
    if (!activeTemplate || protectedDefault) return;
    setBusy(true);
    try {
      await disableDashboardTemplate(activeTemplate.id, {
        expectedVersion: activeTemplate.version,
      });
      setDisableModal(null);
      setActionAlert({
        type: 'success',
        text: isEn ? 'Template disabled; affected bindings fell back to default.' : '模板已停用，受影响绑定已回退至默认模板。',
      });
      await loadTemplates(activeTemplate.id);
    } catch (err) {
      setActionAlert({ type: 'error', text: extractErrorMessage(err, isEn ? 'Disable failed' : '停用失败') });
    } finally {
      setBusy(false);
    }
  };

  return (
    <div data-testid="dashboard-template-manager" style={{ display: 'grid', gap: 14 }}>
      {actionAlert && (
        <Alert
          role="alert"
          type={actionAlert.type}
          showIcon
          closable
          message={actionAlert.text}
          onClose={() => setActionAlert(null)}
        />
      )}

      {/* Template Selector Bar */}
      <Card
        size="small"
        data-testid="template-selector-bar"
        title={isEn ? 'Dashboard Templates' : '驾驶舱视图模板'}
        extra={canWrite && (
          <Button
            size="small"
            type="primary"
            icon={<PlusOutlined />}
            data-testid="new-template-btn"
            onClick={() => setCreateModalOpen(true)}
          >
            {isEn ? 'New template' : '新建模板'}
          </Button>
        )}
      >
        <Spin spinning={loadingList}>
          {templates.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={isEn ? 'No templates' : '暂无模板'} />
          ) : (
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
              {templates.map((tpl) => {
                const selected = tpl.id === selectedId;
                const isDef = isProtectedDefault(tpl);
                return (
                  <div
                    key={tpl.id}
                    role="button"
                    tabIndex={0}
                    data-testid={`template-item-${tpl.code}`}
                    onClick={() => handleSelectTemplate(tpl.id)}
                    onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') handleSelectTemplate(tpl.id); }}
                    style={{
                      padding: '8px 12px',
                      borderRadius: 6,
                      border: `1px solid ${selected ? '#1677ff' : '#e8e8e8'}`,
                      background: selected ? '#e6f4ff' : '#fff',
                      cursor: 'pointer',
                      minWidth: 210,
                      display: 'grid',
                      gap: 4,
                    }}
                  >
                    <Space size={6} wrap>
                      <Text strong>{isEn ? (tpl.nameEn || tpl.nameZh || tpl.code) : (tpl.nameZh || tpl.nameEn || tpl.code)}</Text>
                      {isDef && <Tag color="blue" data-testid="default-protected-badge">{isEn ? 'Protected' : '系统保护'}</Tag>}
                      {statusTag(tpl.status, isEn)}
                    </Space>
                    <div style={{ fontSize: 11, color: 'rgba(0,0,0,.55)', display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                      <code>{tpl.code}</code>
                      <span>v{tpl.publishedVersion ?? 0}</span>
                      <span>{isEn ? `${tpl.boundRoleCount ?? 0} roles` : `${tpl.boundRoleCount ?? 0} 角色`}</span>
                      <span>{isEn ? `${tpl.boundUserCount ?? 0} users` : `${tpl.boundUserCount ?? 0} 用户`}</span>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </Spin>
      </Card>

      {/* Active Template Toolbar & Metadata */}
      {activeTemplate && (
        <Card size="small" loading={loadingDetail}>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', justifyContent: 'space-between', marginBottom: 12 }}>
            <Space size={8} wrap>
              <Text strong style={{ fontSize: 14 }}>
                {isEn ? (activeTemplate.nameEn || activeTemplate.nameZh || activeTemplate.code) : (activeTemplate.nameZh || activeTemplate.nameEn || activeTemplate.code)}
              </Text>
              <Tag>v{activeTemplate.publishedVersion ?? 0}</Tag>
              <Tag color="geekblue">{isEn ? `Draft r${activeTemplate.draftRevision ?? 0}` : `草稿 r${activeTemplate.draftRevision ?? 0}`}</Tag>
              {statusTag(activeTemplate.status, isEn)}
            </Space>
            <Space size={6} wrap>
              {canWrite && (
                <>
                  <Button
                    size="small"
                    icon={<SaveOutlined />}
                    type="primary"
                    loading={busy}
                    data-testid="save-template-draft-btn"
                    onClick={handleSaveDraft}
                  >
                    {isEn ? 'Save draft' : '保存草稿'}
                  </Button>
                  <Button
                    size="small"
                    icon={<CopyOutlined />}
                    data-testid="clone-template-btn"
                    onClick={() => {
                      setCloneForm({
                        code: `${activeTemplate.code}-copy`,
                        nameZh: `${activeTemplate.nameZh || activeTemplate.code} 副本`,
                        nameEn: `${activeTemplate.nameEn || activeTemplate.code} Copy`,
                      });
                      setCloneModalOpen(true);
                    }}
                  >
                    {isEn ? 'Clone' : '复制模板'}
                  </Button>
                  <input
                    ref={importInputRef}
                    type="file"
                    accept=".json,application/json"
                    hidden
                    data-testid="import-template-file"
                    onChange={handleImportFile}
                  />
                  <Button
                    size="small"
                    icon={<UploadOutlined />}
                    data-testid="import-template-btn"
                    onClick={() => importInputRef.current?.click()}
                  >
                    {isEn ? 'Import' : '导入'}
                  </Button>
                  <Button
                    size="small"
                    icon={<DownloadOutlined />}
                    data-testid="export-template-btn"
                    onClick={handleExportTemplate}
                  >
                    {isEn ? 'Export' : '导出'}
                  </Button>
                </>
              )}
              {canPublish && (
                <Button
                  size="small"
                  type="primary"
                  icon={<CheckCircleOutlined />}
                  disabled={hasBlockers || busy}
                  data-testid="preview-publish-btn"
                  onClick={handleOpenPreview}
                >
                  {isEn ? 'Preview & Publish' : '预览并发布'}
                </Button>
              )}
              <Button
                size="small"
                icon={<HistoryOutlined />}
                data-testid="template-versions-btn"
                onClick={handleOpenVersions}
              >
                {isEn ? 'Versions' : '历史版本'}
              </Button>
              {(canPublish || canWrite) && (
                <Tooltip
                  title={protectedDefault
                    ? (isEn ? 'Default template is protected and cannot be disabled' : '系统默认模板受保护，不可停用或删除')
                    : undefined}
                >
                  <Button
                    size="small"
                    danger
                    icon={<StopOutlined />}
                    disabled={protectedDefault || busy}
                    data-testid="disable-template-btn"
                    onClick={handleOpenDisable}
                  >
                    {isEn ? 'Disable' : '停用'}
                  </Button>
                </Tooltip>
              )}
            </Space>
          </div>

          {/* Template metadata inputs */}
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 10, marginBottom: 12 }}>
            <div>
              <label style={{ fontSize: 12, display: 'block', marginBottom: 4 }}>{isEn ? 'Name (ZH)' : '中文名称'}</label>
              <Input
                size="small"
                disabled={!canWrite}
                value={metaForm.nameZh}
                onChange={(e) => setMetaForm((f) => ({ ...f, nameZh: e.target.value }))}
              />
            </div>
            <div>
              <label style={{ fontSize: 12, display: 'block', marginBottom: 4 }}>{isEn ? 'Name (EN)' : '英文名称'}</label>
              <Input
                size="small"
                disabled={!canWrite}
                value={metaForm.nameEn}
                onChange={(e) => setMetaForm((f) => ({ ...f, nameEn: e.target.value }))}
              />
            </div>
            <div>
              <label style={{ fontSize: 12, display: 'block', marginBottom: 4 }}>
                {isEn ? 'Required capabilities (optional, comma-separated)' : '模板必选系统能力（可选，逗号分隔）'}
              </label>
              <Input
                size="small"
                disabled={!canWrite}
                placeholder={availableCapabilityCodes.join(', ') || 'e.g. CREDIT_CARD_BENEFITS'}
                value={metaForm.requiredCapabilities}
                onChange={(e) => setMetaForm((f) => ({ ...f, requiredCapabilities: e.target.value }))}
              />
            </div>
          </div>

          {/* Stage-1 Validation Blockers & Warnings (D06, D13) */}
          {(blockers.length > 0 || warnings.length > 0) && (
            <div data-testid="template-validation-panel" style={{ display: 'grid', gap: 8, marginBottom: 12 }}>
              {blockers.length > 0 && (
                <Alert
                  role="alert"
                  type="error"
                  showIcon
                  data-testid="template-validation-blockers"
                  message={isEn
                    ? `${blockers.length} validation blocker(s) — publish is blocked`
                    : `存在 ${blockers.length} 项校验阻断，修复前禁止发布`}
                  description={(
                    <ul style={{ margin: 0, paddingLeft: 18 }}>
                      {blockers.map((b, i) => (
                        <li key={`blocker-${i}`}>{formatValidationItem(b, isEn)}</li>
                      ))}
                    </ul>
                  )}
                />
              )}
              {warnings.length > 0 && (
                <Alert
                  type="warning"
                  showIcon
                  data-testid="template-validation-warnings"
                  message={isEn
                    ? `${warnings.length} review warning(s)`
                    : `存在 ${warnings.length} 项人工复核提示`}
                  description={(
                    <ul style={{ margin: 0, paddingLeft: 18 }}>
                      {warnings.map((w, i) => (
                        <li key={`warn-${i}`}>{formatValidationItem(w, isEn)}</li>
                      ))}
                    </ul>
                  )}
                />
              )}
            </div>
          )}

          {editorDraft && (
            <DashboardConfigEditor
              draft={editorDraft}
              catalog={catalog}
              onChange={(next) => {
                setEditorDraft(next);
              }}
            />
          )}
        </Card>
      )}

      {/* Create Template Modal */}
      <Modal
        open={createModalOpen}
        title={isEn ? 'Create dashboard template' : '新建驾驶舱模板'}
        onCancel={() => !busy && setCreateModalOpen(false)}
        onOk={handleCreateTemplate}
        confirmLoading={busy}
        okText={isEn ? 'Create' : '创建'}
        cancelText={isEn ? 'Cancel' : '取消'}
      >
        <div style={{ display: 'grid', gap: 10 }}>
          <div>
            <label htmlFor="tpl-create-code">{isEn ? 'Template code' : '模板编码'}</label>
            <Input
              id="tpl-create-code"
              value={createForm.code}
              placeholder="e.g. credit-card"
              onChange={(e) => setCreateForm((f) => ({ ...f, code: e.target.value }))}
            />
          </div>
          <div>
            <label htmlFor="tpl-create-name-zh">{isEn ? 'Name (ZH)' : '中文名称'}</label>
            <Input
              id="tpl-create-name-zh"
              value={createForm.nameZh}
              onChange={(e) => setCreateForm((f) => ({ ...f, nameZh: e.target.value }))}
            />
          </div>
          <div>
            <label htmlFor="tpl-create-name-en">{isEn ? 'Name (EN)' : '英文名称'}</label>
            <Input
              id="tpl-create-name-en"
              value={createForm.nameEn}
              onChange={(e) => setCreateForm((f) => ({ ...f, nameEn: e.target.value }))}
            />
          </div>
          <div>
            <label htmlFor="tpl-create-caps">{isEn ? 'Required capabilities (optional)' : '必选能力（可选，逗号分隔）'}</label>
            <Input
              id="tpl-create-caps"
              value={createForm.requiredCapabilities}
              onChange={(e) => setCreateForm((f) => ({ ...f, requiredCapabilities: e.target.value }))}
            />
          </div>
        </div>
      </Modal>

      {/* Clone Template Modal (D04) */}
      <Modal
        open={cloneModalOpen}
        title={isEn ? 'Clone dashboard template' : '复制驾驶舱模板'}
        onCancel={() => !busy && setCloneModalOpen(false)}
        onOk={handleCloneTemplate}
        confirmLoading={busy}
        okText={isEn ? 'Clone layout' : '确认复制'}
        cancelText={isEn ? 'Cancel' : '取消'}
      >
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 12 }}
          message={isEn
            ? 'Copies layout only — zero role or user bindings are copied.'
            : '仅复制模板布局，不复制任何角色或用户绑定关系。'}
        />
        <div style={{ display: 'grid', gap: 10 }}>
          <div>
            <label htmlFor="tpl-clone-code">{isEn ? 'New template code' : '新模板编码'}</label>
            <Input
              id="tpl-clone-code"
              value={cloneForm.code}
              onChange={(e) => setCloneForm((f) => ({ ...f, code: e.target.value }))}
            />
          </div>
          <div>
            <label htmlFor="tpl-clone-name-zh">{isEn ? 'Name (ZH)' : '中文名称'}</label>
            <Input
              id="tpl-clone-name-zh"
              value={cloneForm.nameZh}
              onChange={(e) => setCloneForm((f) => ({ ...f, nameZh: e.target.value }))}
            />
          </div>
          <div>
            <label htmlFor="tpl-clone-name-en">{isEn ? 'Name (EN)' : '英文名称'}</label>
            <Input
              id="tpl-clone-name-en"
              value={cloneForm.nameEn}
              onChange={(e) => setCloneForm((f) => ({ ...f, nameEn: e.target.value }))}
            />
          </div>
        </div>
      </Modal>

      {/* Preview & Publish 2-step Modal (D09) */}
      <Modal
        open={Boolean(previewModal)}
        width={680}
        title={isEn ? 'Preview & Publish Template' : '预览并发布模板'}
        onCancel={() => !busy && setPreviewModal(null)}
        footer={[
          <Button key="cancel" onClick={() => setPreviewModal(null)} disabled={busy}>
            {isEn ? 'Cancel' : '取消'}
          </Button>,
          previewModal?.driftError && (
            <Button key="repreview" onClick={handleOpenPreview} loading={busy} data-testid="repreview-btn">
              {isEn ? 'Re-preview' : '重新预览'}
            </Button>
          ),
          <Button
            key="confirm"
            type="primary"
            loading={busy}
            disabled={Boolean(previewModal?.driftError) || (previewModal?.preview?.blockers?.length > 0)}
            data-testid="confirm-publish-btn"
            onClick={handleConfirmPublish}
          >
            {isEn ? 'Confirm Publish' : '确认发布'}
          </Button>,
        ]}
      >
        {previewModal?.preview && (
          <div data-testid="template-publish-modal" style={{ display: 'grid', gap: 12 }}>
            {previewModal.driftError && (
              <Alert role="alert" type="warning" showIcon message={previewModal.driftError} />
            )}
            <Descriptions bordered size="small" column={2}>
              <Descriptions.Item label={isEn ? 'Preview ID' : '预览编号'}>
                <code>{previewModal.preview.previewId}</code>
              </Descriptions.Item>
              <Descriptions.Item label={isEn ? 'Draft revision' : '草稿修订'}>
                r{previewModal.preview.draftRevision}
              </Descriptions.Item>
              <Descriptions.Item label={isEn ? 'Affected roles' : '受影响角色数'}>
                {previewModal.preview.affectedRoleCount ?? 0}
              </Descriptions.Item>
              <Descriptions.Item label={isEn ? 'Affected users' : '受影响用户数'}>
                {previewModal.preview.affectedUserCount ?? 0}
              </Descriptions.Item>
              <Descriptions.Item label={isEn ? 'Catalog version' : '字典版本'}>
                {previewModal.preview.catalogVersion || '—'}
              </Descriptions.Item>
              <Descriptions.Item label={isEn ? 'Access revision' : '授权修订'}>
                {previewModal.preview.accessRevision ?? '—'}
              </Descriptions.Item>
            </Descriptions>
            {Array.isArray(previewModal.preview.blockers) && previewModal.preview.blockers.length > 0 && (
              <Alert
                role="alert"
                type="error"
                showIcon
                message={isEn ? 'Publish blocked by validation errors' : '存在阻断项，禁止发布'}
                description={(
                  <ul style={{ margin: 0, paddingLeft: 18 }}>
                    {previewModal.preview.blockers.map((b, i) => (
                      <li key={`pb-${i}`}>{formatValidationItem(b, isEn)}</li>
                    ))}
                  </ul>
                )}
              />
            )}
            {Array.isArray(previewModal.preview.warnings) && previewModal.preview.warnings.length > 0 && (
              <Alert
                type="warning"
                showIcon
                message={isEn ? 'Publish warnings (review before confirming)' : '发布提示（请确认后继续）'}
                description={(
                  <ul style={{ margin: 0, paddingLeft: 18 }}>
                    {previewModal.preview.warnings.map((w, i) => (
                      <li key={`pw-${i}`}>{formatValidationItem(w, isEn)}</li>
                    ))}
                  </ul>
                )}
              />
            )}
          </div>
        )}
      </Modal>

      {/* Version History & Rollback Modal (D10) */}
      <Modal
        open={Boolean(versionsModal)}
        width={680}
        title={isEn ? 'Published Version History' : '历史发布版本与回滚'}
        onCancel={() => !busy && setVersionsModal(null)}
        footer={<Button onClick={() => setVersionsModal(null)}>{isEn ? 'Close' : '关闭'}</Button>}
      >
        <div data-testid="template-versions-modal">
          <Table
            rowKey={(row) => row.version ?? row.id}
            size="small"
            loading={versionsModal?.loading}
            pagination={false}
            dataSource={versionsModal?.versions || []}
            columns={[
              {
                title: isEn ? 'Version' : '版本',
                dataIndex: 'version',
                key: 'version',
                render: (v) => <Tag color="blue">v{v}</Tag>,
              },
              {
                title: isEn ? 'Published by' : '发布人',
                dataIndex: 'publishedBy',
                key: 'publishedBy',
                render: (v) => v || '—',
              },
              {
                title: isEn ? 'Published at' : '发布时间',
                dataIndex: 'publishedAt',
                key: 'publishedAt',
                render: (v) => v || '—',
              },
              {
                title: isEn ? 'Action' : '操作',
                key: 'action',
                render: (_, row) => canPublish ? (
                  <Button
                    size="small"
                    icon={<RollbackOutlined />}
                    loading={busy}
                    data-testid={`rollback-v-${row.version}`}
                    onClick={() => handleRollback(row.version)}
                  >
                    {isEn ? 'Rollback' : '回滚到此版本'}
                  </Button>
                ) : <Text type="secondary">—</Text>,
              },
            ]}
          />
        </div>
      </Modal>

      {/* Disable & Impact Modal (D10) */}
      <Modal
        open={Boolean(disableModal)}
        width={600}
        title={isEn ? 'Disable Template & Impact Analysis' : '停用模板与影响分析'}
        onCancel={() => !busy && setDisableModal(null)}
        footer={[
          <Button key="cancel" onClick={() => setDisableModal(null)} disabled={busy}>
            {isEn ? 'Cancel' : '取消'}
          </Button>,
          <Button
            key="confirm"
            danger
            type="primary"
            loading={busy}
            data-testid="confirm-disable-template-btn"
            onClick={handleConfirmDisable}
          >
            {isEn ? 'Confirm Disable' : '确认停用'}
          </Button>,
        ]}
      >
        <Spin spinning={Boolean(disableModal?.loading)}>
          <div data-testid="template-disable-modal" style={{ display: 'grid', gap: 12 }}>
            <Alert
              type="warning"
              showIcon
              message={isEn
                ? 'Affected roles and users will automatically fall back to the default template.'
                : '停用后，下列绑定角色和用户将自动回退至系统默认模板（default）。'}
            />
            {disableModal?.impact && (
              <Descriptions bordered size="small" column={1}>
                <Descriptions.Item label={isEn ? 'Affected roles' : '受影响角色'}>
                  {Array.isArray(disableModal.impact.affectedRoles) && disableModal.impact.affectedRoles.length > 0
                    ? disableModal.impact.affectedRoles.map((r) => (
                      <Tag key={r.roleId || r.roleCode || r}>{r.roleCode || r.name || r}</Tag>
                    ))
                    : <Text type="secondary">{isEn ? 'None' : '无'}</Text>}
                </Descriptions.Item>
                <Descriptions.Item label={isEn ? 'Affected users' : '受影响用户'}>
                  {Array.isArray(disableModal.impact.affectedUsers) && disableModal.impact.affectedUsers.length > 0
                    ? disableModal.impact.affectedUsers.map((u) => (
                      <Tag key={u.userId || u.username || u}>{u.username || u}</Tag>
                    ))
                    : <Text type="secondary">{isEn ? 'None' : '无'}</Text>}
                </Descriptions.Item>
              </Descriptions>
            )}
          </div>
        </Spin>
      </Modal>
    </div>
  );
}
