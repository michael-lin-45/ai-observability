import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import ConfigProvider from 'antd/es/config-provider';
import { afterEach, expect, test, vi } from 'vitest';
import { I18nProvider, useI18n } from '../../../i18n/I18nProvider';
import { setActiveLocale } from '../../../i18n/locale';
import MetricEditorDrawer from '../MetricEditorDrawer';

const ACTIVE = {
  metricId: 'QLT-011',
  displayName: 'RAG无有效检索结果占比',
  dimension: 'D5',
  businessPriority: 'HIGH',
  implementationPriority: 'STANDARD',
  implementationStatus: 'AVAILABLE',
  payload: {
    target: '已有目标描述',
    targetStatus: 'ACTIVE',
    thresholdOperator: 'LTE',
    warningThreshold: '5%',
    riskThreshold: '8%',
    direction: '↓越低越好',
    unit: '1',
    displayUnit: '%',
    fixedTags: { source: 'prior' },
  },
};

afterEach(() => {
  setActiveLocale('zh-CN');
  localStorage.removeItem('obs.locale');
});

function LocaleSwitch() {
  const { setLocale } = useI18n();
  return <button onClick={() => setLocale('en-US')}>English</button>;
}

function openEditor(entry, { switchLocale = false } = {}) {
  localStorage.setItem('obs.locale', 'zh-CN');
  const onSave = vi.fn();
  render(
    <ConfigProvider theme={{ token: { motion: false } }}>
      <I18nProvider>
        {switchLocale && <LocaleSwitch />}
        <MetricEditorDrawer open entry={entry} onSave={onSave} onClose={() => {}} />
      </I18nProvider>
    </ConfigProvider>,
  );
  return onSave;
}

test('opens the active QLT-011 SLO and saves the typed percent in the draft payload only', async () => {
  const onSave = openEditor(ACTIVE);
  const dialog = await screen.findByRole('dialog', { name: '编辑指标 · QLT-011' });
  const risk = within(dialog).getByRole('textbox', { name: '高危阈值' });
  expect(risk).toHaveValue('8%');
  expect(risk).toBeEnabled();
  expect(risk.tabIndex).toBe(0);
  expect(within(dialog).getByRole('textbox', { name: '预警阈值' })).toHaveValue('5%');

  fireEvent.change(risk, { target: { value: '5%' } });
  fireEvent.click(within(dialog).getByRole('button', { name: '保存到草稿' }));
  await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));

  const [saved] = onSave.mock.calls[0];
  expect(saved.metricId).toBe('QLT-011');
  expect(saved).not.toHaveProperty('slo');
  expect(saved.payload).toMatchObject({ ...ACTIVE.payload, riskThreshold: '5%' });
});

test.each(['UNSET', 'WAITING_SOURCE', 'DIRECTIONAL'])(
  'an unrelated draft edit keeps the %s SLO values and unit strings verbatim',
  async (targetStatus) => {
    const original = {
      ...ACTIVE,
      payload: {
        ...ACTIVE.payload,
        targetStatus,
        thresholdOperator: 'NONE',
        warningThreshold: '1200 ms',
        riskThreshold: '2,500 ms',
        direction: '仅观察',
        displayUnit: 'ms',
      },
    };
    const onSave = openEditor(original);
    const dialog = await screen.findByRole('dialog', { name: '编辑指标 · QLT-011' });

    expect(within(dialog).getByRole('textbox', { name: '高危阈值' })).toBeDisabled();
    expect(within(dialog).getByRole('textbox', { name: '预警阈值' })).toBeDisabled();
    expect(within(dialog).getByRole('combobox', { name: '比较符' })).toBeDisabled();
    const direction = within(dialog).getByRole('combobox', { name: '阈值方向' });
    if (targetStatus === 'DIRECTIONAL') {
      expect(direction).toBeEnabled();
    } else {
      expect(direction).toBeDisabled();
    }

    fireEvent.change(within(dialog).getByRole('textbox', { name: '指标名称' }), {
      target: { value: '检索结果指标' },
    });
    fireEvent.click(within(dialog).getByRole('button', { name: '保存到草稿' }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    expect(onSave.mock.calls[0][0].payload).toMatchObject(original.payload);
  },
);

test('activating a legacy directional SLO enables values and permits explicitly clearing one threshold', async () => {
  const onSave = openEditor({ ...ACTIVE, payload: { ...ACTIVE.payload, targetStatus: 'DIRECTIONAL' } });
  const dialog = await screen.findByRole('dialog', { name: '编辑指标 · QLT-011' });
  const targetStatus = within(dialog).getByRole('combobox', { name: '目标状态' });
  expect(targetStatus).toBeEnabled();
  fireEvent.mouseDown(targetStatus);
  fireEvent.click(await screen.findByRole('option', { name: '已启用' }));
  const warning = within(dialog).getByRole('textbox', { name: '预警阈值' });
  await waitFor(() => expect(warning).toBeEnabled());
  fireEvent.change(warning, { target: { value: '' } });
  fireEvent.click(within(dialog).getByRole('button', { name: '保存到草稿' }));
  await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
  expect(onSave.mock.calls[0][0].payload).toMatchObject({
    targetStatus: 'ACTIVE', warningThreshold: '', riskThreshold: '8%', thresholdOperator: 'LTE',
  });
});

test('changing the editor language preserves an unsaved threshold and the stored direction', async () => {
  const onSave = openEditor(ACTIVE, { switchLocale: true });
  const dialog = await screen.findByRole('dialog', { name: '编辑指标 · QLT-011' });
  const risk = within(dialog).getByRole('textbox', { name: '高危阈值' });

  fireEvent.change(risk, { target: { value: '7.50%' } });
  fireEvent.click(screen.getByRole('button', { name: 'English' }));
  expect(await screen.findByRole('textbox', { name: 'High-risk threshold' })).toHaveValue('7.50%');
  expect(screen.getByRole('textbox', { name: 'Warning threshold' })).toHaveValue('5%');
  expect(screen.getByRole('combobox', { name: 'Target status' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Save to draft' }));
  await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
  expect(onSave.mock.calls[0][0].payload).toMatchObject({ direction: '↓越低越好', riskThreshold: '7.50%' });
});
