import { useI18n } from "../i18n/I18nProvider";
import { phrase } from "../i18n/phrases";
import React from 'react';
import Empty from 'antd/es/empty';

/**
 * RagPanel — RAG 检索质量面板。
 * 目录状态 WAITING_SOURCE：无真实 5 子指标时展示空态，禁止 mock 填 LIVE 数字。
 */
function RagPanel() {
  useI18n();
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <Empty description={phrase("RAG 指标 WAITING_SOURCE，暂无真实数据")} />
    </div>
  );
}

export default RagPanel;
