import React from 'react';
import Tooltip from 'antd/es/tooltip';
import { InfoCircleOutlined } from '@ant-design/icons';
import { phrase } from '../../i18n/phrases';

// 错误码 → 本地化友好文案（中文为源文，英文走 copy.en.js）。技术原文只出现在 tooltip 与日志里。
const FRIENDLY_BY_CODE = Object.freeze({
  CATALOG_VALIDATION_FAILED: '文件校验未通过，请检查模板与必填列。',
  CATALOG_REVISION_CONFLICT: '草稿已被其他人修改，请刷新后重试。',
});

/** 提取错误码/技术原文，并给出本地化友好文案；未知错误码不吞错，带码提示。 */
export function describeError(error) {
  const data = error?.response?.data;
  const code = (typeof data?.code === 'string' && data.code)
    || (typeof error?.code === 'string' && error.code)
    || null;
  const technical = (typeof data?.message === 'string' && data.message)
    || (typeof error?.message === 'string' && error.message)
    || '';
  let friendly;
  if (code && FRIENDLY_BY_CODE[code]) friendly = phrase(FRIENDLY_BY_CODE[code]);
  else if (code) friendly = phrase('操作失败（错误码：{0}）。', [code]);
  else friendly = phrase('请求失败，请稍后重试。');
  return { code, technical, friendly };
}

/** 页面错误条 / 抽屉错误条：本地化文案 + 技术详情 tooltip。 */
export function ErrorDescription({ detail }) {
  if (!detail) return null;
  const friendly = typeof detail === 'string' ? detail : detail.friendly;
  const technical = typeof detail === 'object' ? detail.technical : null;
  return (
    <span data-testid="localized-error-description">
      {friendly}
      {technical ? (
        <Tooltip title={<span data-testid="error-technical-detail">{technical}</span>}>
          <InfoCircleOutlined
            data-testid="error-technical-icon"
            aria-label={phrase('查看技术详情')}
            style={{ marginInlineStart: 8, cursor: 'pointer' }}
          />
        </Tooltip>
      ) : null}
    </span>
  );
}

/** toast 用：直接传原始 error（axios 的 error.response.data）。 */
export function LocalizedErrorNotice({ error }) {
  return <ErrorDescription detail={describeError(error)} />;
}
