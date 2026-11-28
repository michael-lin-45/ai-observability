import { setActiveLocale } from '../../../i18n/locale';
import { afterEach } from 'vitest';
afterEach(() => setActiveLocale('zh-CN'));
import React from 'react';
import { render, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import { describeError, ErrorDescription, LocalizedErrorNotice } from '../errorNotice';

const httpError = (status, body) => ({
  response: { status, data: body },
  message: `Request failed with status code ${status}`,
});

test('validation failure maps to friendly zh copy and keeps technical original', () => {
  const detail = describeError(httpError(400, {
    code: 'CATALOG_VALIDATION_FAILED',
    message: 'invalid XLSX: No valid entries or contents found',
  }));
  expect(detail.code).toBe('CATALOG_VALIDATION_FAILED');
  expect(detail.friendly).toBe('文件校验未通过，请检查模板与必填列。');
  expect(detail.technical).toBe('invalid XLSX: No valid entries or contents found');
});

test('revision conflict maps to friendly en copy', () => {
  setActiveLocale('en-US');
  const detail = describeError(httpError(409, {
    code: 'CATALOG_REVISION_CONFLICT',
    message: 'metric catalog draft revision conflict: expected 999, actual 0',
  }));
  expect(detail.friendly).toBe('The draft was changed elsewhere. Refresh and try again.');
  expect(detail.technical).toContain('expected 999');
});

test('unknown code falls back with localized message plus the code', () => {
  const detail = describeError(httpError(500, { code: 'SOMETHING_NEW', message: 'boom' }));
  expect(detail.friendly).toBe('操作失败（错误码：SOMETHING_NEW）。');
  expect(detail.technical).toBe('boom');
});

test('error without a code falls back to a generic localized message', () => {
  const detail = describeError({ message: 'Network Error' });
  expect(detail.friendly).toBe('请求失败，请稍后重试。');
  expect(detail.technical).toBe('Network Error');
});

test('renders friendly text and exposes technical detail through a tooltip icon', () => {
  const detail = describeError(httpError(400, { code: 'CATALOG_VALIDATION_FAILED', message: 'invalid XLSX: boom' }));
  render(<ErrorDescription detail={detail} />);
  expect(screen.getByTestId('localized-error-description')).toHaveTextContent('文件校验未通过，请检查模板与必填列。');
  expect(screen.getByTestId('error-technical-icon')).toHaveAttribute('aria-label', '查看技术详情');
});

test('toast notice renders the localized message, not the raw backend text', () => {
  render(<LocalizedErrorNotice error={httpError(409, { code: 'CATALOG_REVISION_CONFLICT', message: 'expected 999, actual 0' })} />);
  const notice = screen.getByTestId('localized-error-description');
  expect(notice).toHaveTextContent('草稿已被其他人修改，请刷新后重试。');
  expect(notice).not.toHaveTextContent('expected 999');
});
