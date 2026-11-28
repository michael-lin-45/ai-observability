import { useI18n } from "../../i18n/I18nProvider";
import { phrase } from "../../i18n/phrases";
import React, { useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Modal from 'antd/es/modal';
import Space from 'antd/es/space';
import Statistic from 'antd/es/statistic';
import Upload from 'antd/es/upload';
import { InboxOutlined } from '@ant-design/icons';

const { Dragger } = Upload;

export default function MetricImportModal({ open, preview, loading, onValidate, onCommit, onCancel }) {
  useI18n();
  const [file, setFile] = useState(null);
  const errors = preview?.errors || [];
  const diff = preview?.diff || preview || {};
  return (
    <Modal
      title={phrase("导入指标字典")}
      open={open}
      footer={null}
      width={680}
      onCancel={onCancel}
    >
      <Alert type="info" showIcon message={phrase("导入只替换 DRAFT，校验和发布前不会影响在线指标")} style={{ marginBottom: 16 }} />
      <Dragger
        accept=".xlsx"
        maxCount={1}
        fileList={file ? [file] : []}
        beforeUpload={(next) => { setFile(next); return false; }}
        onRemove={() => setFile(null)}
      >
        <p className="ant-upload-drag-icon"><InboxOutlined /></p>
        <p className="ant-upload-text">{phrase("选择或拖入 .xlsx 指标字典")}</p>
        <p className="ant-upload-hint">{phrase("仅解析“指标字典”工作表；公式读取已保存缓存值")}</p>
      </Dragger>
      <Button type="primary" style={{ marginTop: 12 }} disabled={!file} loading={loading} onClick={() => onValidate(file)}>{phrase("预检文件")}</Button>
      {preview && (
        <div className="metric-dictionary-import-preview">
          <Space size="large">
            <Statistic title={phrase("新增")} value={diff.added || 0} />
            <Statistic title={phrase("修改")} value={diff.changed || 0} />
            <Statistic title={phrase("删除")} value={diff.removed || 0} />
            <Statistic title={phrase("错误")} value={errors.length} valueStyle={errors.length ? { color: '#cf1322' } : undefined} />
          </Space>
          {preview.fullSnapshot && preview.exportScope === 'FULL' && (preview.clearedTotal > 0 || preview.removedTotal > 0) && (
            <Alert
              type="warning"
              showIcon
              message={`${preview.clearedTotal > 0 ? phrase("将清空 {0} 个字段", [preview.clearedTotal]) : ''}${preview.clearedTotal > 0 && preview.removedTotal > 0 ? '；' : ''}${preview.removedTotal > 0 ? phrase("将删除 {0} 个指标", [preview.removedTotal]) : ''}`}
              description={(preview.cleared || []).slice(0, 5).map((item) => `${item.metricId}.${item.field}`).join('；')}
              style={{ marginTop: 12 }}
            />
          )}
          {errors.length > 0 && <Alert type="error" showIcon message={errors.map((issue) => issue.message).join('；')} />}
        </div>
      )}
      <div className="metric-dictionary-modal-footer">
        <Button aria-label={phrase("关闭导入")} onClick={onCancel}>{phrase("关闭")}</Button>
        <Button
          type="primary"
          disabled={!preview?.jobId || errors.length > 0 || preview.exportScope === 'FILTERED'}
          loading={loading}
          onClick={() => onCommit(preview.jobId)}
        >
          {preview?.fullSnapshot && (preview.clearedTotal > 0 || preview.removedTotal > 0)
            ? phrase("确认清空/删除并提交") : phrase("提交到草稿")}
        </Button>
      </div>
    </Modal>
  );
}
