import { useI18n } from "../../i18n/I18nProvider";
import { phrase, localizeOptions } from "../../i18n/phrases";
import React, { useEffect } from 'react';
import Button from 'antd/es/button';
import Drawer from 'antd/es/drawer';
import Form from 'antd/es/form';
import Input from 'antd/es/input';
import Select from 'antd/es/select';
import Space from 'antd/es/space';
import Alert from 'antd/es/alert';
import { ErrorDescription } from './errorNotice';

const { TextArea } = Input;

const BUSINESS_PRIORITIES = [
  { value: 'HIGH', label: '高' }, { value: 'MEDIUM', label: '中' }, { value: 'LOW', label: '低' },
];
const IMPLEMENTATION_PRIORITIES = [
  { value: 'STANDARD', label: '标准' }, { value: 'LOW', label: '低优先级' },
];
const STATUSES = [
  'AVAILABLE', 'PROXY', 'ALIAS', 'WAITING_SOURCE', 'WAITING_EVALUATION', 'WAITING_EXTERNAL',
].map((value) => ({ value, label: value }));

function payloadFor(values, initial) {
  const prior = initial?.payload || {};
  const metricId = values.metricId?.trim();
  // 写库默认值一律用 canonical 中文（机器值/系统字段的唯一真值），不在英文界面写英文默认值：
  // 否则同一指标换一种界面语言就会漏出另一种语言的默认文案，且 displayUnit 还要参与
  // isDiscreteDisplayUnit/单位映射等机器判定。展示层负责本地化（metricUnitLabel、
  // metricSourceSheet、metricTarget）。此 7 个字段的分类见 obs-plain-classification.json。
  return {
    ...prior,
    metricId,
    canonicalMetricId: prior.canonicalMetricId || metricId,
    displayName: values.displayName,
    canonicalName: values.canonicalName || prior.canonicalName || `custom.metric.${metricId?.toLowerCase().replace('-', '.')}`,
    dimension: values.dimension,
    dimensionName: prior.dimensionName || values.dimension,
    subDimension: values.subDimension,
    sourceSheet: prior.sourceSheet || '页面维护',
    semanticType: prior.semanticType || 'COUNT',
    instrument: prior.instrument || 'COUNTER',
    instrumentDescription: prior.instrumentDescription || '待部署技术契约',
    unit: prior.unit || '1',
    displayUnit: prior.displayUnit || '次',
    bucketsMs: prior.bucketsMs || [],
    percentiles: prior.percentiles || [],
    allowedTags: prior.allowedTags || [],
    fixedTags: prior.fixedTags || {},
    status: values.implementationStatus,
    implementationPriority: values.implementationPriority,
    businessPriority: values.businessPriority,
    definition: values.definition || '',
    numerator: values.numerator || '',
    denominator: values.denominator || '',
    aggregation: values.aggregation || 'Sum',
    dataPlane: prior.dataPlane || '',
    dataSource: values.dataSource || '',
    implementationMethod: values.implementationMethod || '',
    collection: values.collection || '',
    nativeSupport: prior.nativeSupport || '待接入',
    securityLevel: prior.securityLevel || '内部',
    classification: prior.classification || 'NONE',
    governanceTier: prior.governanceTier || 'NONE',
    displayTier: prior.displayTier || 'NONE',
    target: prior.target || '待设定',
    targetStatus: prior.targetStatus || 'UNSET',
    thresholdOperator: prior.thresholdOperator || 'NONE',
    warningThreshold: prior.warningThreshold || '',
    riskThreshold: prior.riskThreshold || '',
    direction: prior.direction || '',
    evidenceMode: prior.evidenceMode || 'online_observed',
    freshnessSla: prior.freshnessSla || '实时/准实时',
    labelCoverageRequirement: prior.labelCoverageRequirement || '',
    responsibilityDomain: prior.responsibilityDomain || '',
    derivedSourceIds: prior.derivedSourceIds || [],
    derivedFormula: prior.derivedFormula || '',
    minimumSampleCount: prior.minimumSampleCount ?? null,
    legacyCanonicalNames: prior.legacyCanonicalNames || [],
    evidenceType: prior.evidenceType || '',
    producerRef: values.producerRef || '',
    sourceSignal: prior.sourceSignal || '',
    queryRef: values.queryRef || '',
    testRef: values.testRef || '',
    dependencyOwner: prior.dependencyOwner || '',
    missingContract: values.missingContract || '',
  };
}

export default function MetricEditorDrawer({ open, entry, saving, error, onSave, onClose, afterClose }) {
  useI18n();
  const [form] = Form.useForm();
  const editing = Boolean(entry?.metricId);

  useEffect(() => {
    if (!open) return;
    form.setFieldsValue({
      ...entry,
      canonicalName: entry?.payload?.canonicalName || '',
      definition: entry?.payload?.definition || '',
      numerator: entry?.payload?.numerator || '',
      denominator: entry?.payload?.denominator || '',
      aggregation: entry?.payload?.aggregation || '',
      producerRef: entry?.payload?.producerRef || '',
      queryRef: entry?.payload?.queryRef || '',
      testRef: entry?.payload?.testRef || '',
      missingContract: entry?.payload?.missingContract || '',
    });
  }, [entry, form, open]);

  const submit = async () => {
    const values = await form.validateFields();
    onSave({
      ...entry,
      ...values,
      metricId: values.metricId.trim().toUpperCase(),
      payload: payloadFor(values, entry),
    });
  };

  return (
    <Drawer
      title={editing ? phrase("编辑指标 · {0}", [entry.metricId]) : phrase("新建指标")}
      open={open}
      width={640}
      onClose={onClose}
      afterOpenChange={(visible) => { if (!visible) afterClose?.(); }}
      extra={<Button aria-label={phrase("关闭编辑器")} onClick={onClose}>{phrase("关闭")}</Button>}
      footer={<div className="metric-dictionary-drawer-footer"><Button onClick={onClose}>{phrase("取消")}</Button><Button type="primary" loading={saving} onClick={submit}>{phrase("保存到草稿")}</Button></div>}
    >
      {error && <Alert type="error" showIcon message={phrase("保存失败，表单内容已保留")} description={<ErrorDescription detail={error} />} />}
      <Form form={form} layout="vertical" requiredMark="optional">
        <div className="metric-dictionary-form-grid">
          <Form.Item name="metricId" label={phrase("指标 ID")} rules={[{ required: true }, { pattern: /^[A-Z]{3}-\d{3}$/, message: phrase("格式示例：RUN-024") }]}>
            <Input aria-label={phrase("指标 ID")} disabled={editing} placeholder={phrase("例如 NEW-001")} />
          </Form.Item>
          <Form.Item name="displayName" label={phrase("指标名称")} rules={[{ required: true }]}>
            <Input aria-label={phrase("指标名称")} />
          </Form.Item>
          <Form.Item name="dimension" label={phrase("一级维度")} rules={[{ required: true }]}>
            <Input aria-label={phrase("编辑一级维度")} placeholder="D1–D7" />
          </Form.Item>
          <Form.Item name="subDimension" label={phrase("二级维度")}>
            <Input aria-label={phrase("编辑二级维度")} />
          </Form.Item>
          <Form.Item name="dataSource" label={phrase("数据来源")}>
            <Input aria-label={phrase("编辑数据来源")} />
          </Form.Item>
          <Form.Item name="implementationMethod" label={phrase("实现方式")}>
            <Input aria-label={phrase("编辑实现方式")} />
          </Form.Item>
          <Form.Item name="businessPriority" label={phrase("业务优先级")} rules={[{ required: true }]}>
            <Select aria-label={phrase("业务优先级")} options={localizeOptions(BUSINESS_PRIORITIES)} />
          </Form.Item>
          <Form.Item name="implementationPriority" label={phrase("实现优先级")} rules={[{ required: true }]}>
            <Select aria-label={phrase("实现优先级")} options={localizeOptions(IMPLEMENTATION_PRIORITIES)} />
          </Form.Item>
          <Form.Item name="implementationStatus" label={phrase("实现状态")} rules={[{ required: true }]}>
            <Select aria-label={phrase("实现状态")} options={STATUSES} />
          </Form.Item>
          <Form.Item name="canonicalName" label={phrase("规范名称")}>
            <Input aria-label={phrase("规范名称")} placeholder={phrase("新增时留空将按指标 ID 生成")} />
          </Form.Item>
        </div>
        <Form.Item name="collection" label={phrase("采集契约")}>
          <Input aria-label={phrase("采集契约")} />
        </Form.Item>
        <Form.Item name="definition" label={phrase("指标定义")}>
          <TextArea aria-label={phrase("指标定义")} rows={3} />
        </Form.Item>
        <div className="metric-dictionary-form-grid">
          <Form.Item name="numerator" label={phrase("分子")}><Input aria-label={phrase("分子")} /></Form.Item>
          <Form.Item name="denominator" label={phrase("分母")}><Input aria-label={phrase("分母")} /></Form.Item>
          <Form.Item name="aggregation" label={phrase("聚合方式")}><Input aria-label={phrase("聚合方式")} /></Form.Item>
          <Form.Item name="missingContract" label={phrase("待补契约")}><Input aria-label={phrase("待补契约")} /></Form.Item>
        </div>
        <Form.Item label={phrase("AVAILABLE 证据")}>
          <Space direction="vertical" style={{ width: '100%' }}>
            <Form.Item name="producerRef" noStyle><Input aria-label={phrase("生产者证据")} placeholder="producerRef" /></Form.Item>
            <Form.Item name="queryRef" noStyle><Input aria-label={phrase("查询证据")} placeholder="queryRef" /></Form.Item>
            <Form.Item name="testRef" noStyle><Input aria-label={phrase("测试证据")} placeholder="testRef" /></Form.Item>
          </Space>
        </Form.Item>
      </Form>
    </Drawer>
  );
}
