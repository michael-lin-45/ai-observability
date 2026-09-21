import React from 'react';
import { render, screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';

/**
 * insightPresentation — AI 洞察控制台共用表现原子件（UI 重设计 2026-09-18）。
 *
 * 这一层是「排版尺度」的唯一来源，因此它**必须被测住**，否则任何一次手改内联 style
 * 都会把「同一档信息长得一样」这条结构性保证悄悄拆掉。重点钉三类契约：
 *
 *   ① **只读挂点层级**：`Stat` 必须同时保留 `testId` 与 `${testId}-num`。
 *      容器文本会被 hint 污染，E2E 靠 `-num` 做精确数值比对 ⇒ 少了这一级，
 *      E2E 要么红要么退化成子串匹配（I-`-num` 挂点是既有约定，不是可选装饰）。
 *   ② **可见性**：`Footnote` 里的版本号/快照 ID **必须真的渲染出来**，
 *      不能因为「要求能查到」就塞进 Tooltip —— 版本不可见 ⇒ 结论不可复现（设计 39 §7）。
 *   ③ **ReasonLines 分段排版**（I-63）：等待理由按段呈现，第一段是状态位；
 *      `string` 入参按单段处理（向后兼容），空段必须被丢掉而不是渲染成空行。
 */

// eslint-disable-next-line import/first
import { Verdict, Stat, Chip, ChipRow, Footnote, Records, SectionTitle, Hold, ReasonLines } from '../insightPresentation';

/* ─────────────────────────── ① 只读挂点层级 ─────────────────────────── */

test('Stat 必须同时提供 testId 与 testId-num 两级挂点', () => {
  render(
    <div className="ix-scope">
      <Stat label="覆盖率" value="96/96" hint="目录逐项清点" tone="ok" testId="readiness-coverage" />
    </div>
  );

  const box = screen.getByTestId('readiness-coverage');
  expect(within(box).getByText('覆盖率')).toBeTruthy();
  expect(within(box).getByText('目录逐项清点')).toBeTruthy();
  // ★ 精确数值挂点：容器文本含 hint，不能拿容器做数值断言
  const num = screen.getByTestId('readiness-coverage-num');
  expect(num.textContent).toBe('96/96');
  expect(box.getAttribute('class')).toContain('ix-stat--ok');
});

test('Stat 未给 testId 时不得凭空造出 -num 挂点（避免挂出 undefined 选择器）', () => {
  const { container } = render(<Stat label="无挂点" value="1" />);
  expect(container.querySelectorAll('[data-testid]').length).toBe(0);
});

test('Stat 缺 hint 时不渲染空注脚（空行同样是排版噪音）', () => {
  const { container } = render(<Stat label="X" value="1" testId="s" />);
  expect(container.querySelectorAll('.ix-stat__hint').length).toBe(0);
});

/* ─────────────────────────── ② 可见性与筹码 ─────────────────────────── */

test('Footnote 的版本号与快照 ID 必须真实可见（不可折叠、不可只放 title）', () => {
  render(
    <div className="ix-scope">
      <Footnote
        items={[
          { label: '目录', value: '2026-09-14.8', testId: 'readiness-catalog-version' },
          { label: '规则', value: 'aiins-rules-2026-09-17.2', testId: 'readiness-rule-version' },
          { label: '快照', value: 'snap-x-24h-1789671900', testId: 'readiness-snapshot-id' },
        ]}
      />
    </div>
  );

  expect(screen.getByTestId('insight-footnote').textContent).toContain('2026-09-14.8');
  // 逐个挂点核自己的值：把挂点与值对应错是最容易犯的断言错误（本用例首跑即犯）
  expect(screen.getByTestId('readiness-catalog-version').textContent).toContain('2026-09-14.8');
  expect(screen.getByTestId('readiness-rule-version').textContent).toContain('aiins-rules-2026-09-17.2');
  expect(screen.getByTestId('readiness-snapshot-id').textContent).toContain('snap-x-24h-1789671900');
});

test('Footnote 全是空值时整块不渲染（不留空壳版位）', () => {
  const { container } = render(<Footnote items={[null, undefined, '']} />);
  expect(container.querySelector('[data-testid="insight-footnote"]')).toBeNull();
  expect(container.textContent).toBe('');
});

test('Chip 只渲染给到的部分：k / v 都可以单独缺省', () => {
  render(
    <div className="ix-scope">
      <Chip k="已过期" v="42 项" tone="warn" testId="c1" />
      <Chip v="仅值" testId="c2" />
    </div>
  );
  expect(screen.getByTestId('c1').textContent).toBe('已过期42 项');
  expect(screen.getByTestId('c2').textContent).toBe('仅值');
});

test('Records 固定三栏并可挂表头；data-count 与行数解耦（可显式覆盖）', () => {
  render(
    <div className="ix-scope">
      <Records
        testId="legacy-suspended-blocks"
        countAttr="4"
        headers={['区块', '停用依据（运行态实测）', '恢复条件']}
        items={[
          { index: 1, name: '准确率趋势', reason: '数据恒空', recovery: '评测源接入' },
          { index: 2, name: '改写准确率', reason: '无标注真值', recovery: '标注批次落地' },
        ]}
      />
    </div>
  );

  const box = screen.getByTestId('legacy-suspended-blocks');
  // 行数 2，但 countAttr 显式写 4 ⇒ countAttr 必须优先（它表达的是「总共停用几块」）
  expect(box.getAttribute('data-count')).toBe('4');
  expect(box.querySelectorAll('.ix-record:not(.ix-record--head)').length).toBe(2);
  expect(box.querySelectorAll('.ix-record__head').length).toBe(3);
  expect(box.textContent).toContain('恢复条件');
});

/* ─────────────────────────── ③ ReasonLines 分段 ─────────────────────────── */

test('ReasonLines 分段渲染：第一段是状态位（等宽），其余为自然语言', () => {
  render(
    <div className="ix-scope">
      <ReasonLines
        testId="wait-reason"
        reason={['WAITING_EXTERNAL', '缺合同：标注集', '未发源查询']}
      />
    </div>
  );

  const body = screen.getByTestId('wait-reason');
  const items = body.querySelectorAll('.ix-reason__item');
  expect(items.length).toBe(3);
  expect(items[0].textContent).toBe('WAITING_EXTERNAL');
  expect(items[0].getAttribute('class')).toContain('ix-reason__item--status');
  expect(items[1].getAttribute('class')).not.toContain('--status');
  expect(body.textContent).toContain('缺合同：标注集');
});

test('ReasonLines 接受 string 入参（旧写法向后兼容）并丢空段', () => {
  render(
    <div className="ix-scope">
      <ReasonLines testId="one" reason="等待标注样本" />
      <ReasonLines testId="with-blank" reason={['状态位', '   ', null, '说明']} />
    </div>
  );
  expect(screen.getByTestId('one').querySelectorAll('.ix-reason__item').length).toBe(1);
  // 空串 / 纯空白 / null 都必须被丢掉，不得渲染成空行
  expect(screen.getByTestId('with-blank').querySelectorAll('.ix-reason__item').length).toBe(2);
});

test('ReasonLines 无有效内容时整块不渲染', () => {
  const { container } = render(<ReasonLines reason={['', '   ']} />);
  expect(container.querySelector('.ix-reason')).toBeNull();
});

/* ─────────────────────────── ④ Hold 组合 ─────────────────────────── */

test('Hold 组合：标题 / 分段理由 / 引导语三者独立挂载', () => {
  render(
    <div className="ix-scope">
      <Hold
        testId="hold-x"
        title="等待数据合同，暂不呈现"
        reason={['WAITING_EXTERNAL', '缺合同：价格表版本', '接入后另立分区']}
        guidance="不用估算值代替"
      />
    </div>
  );

  const box = screen.getByTestId('hold-x');
  expect(box.textContent).toContain('等待数据合同');
  expect(box.textContent).toContain('缺什么');
  expect(box.textContent).toContain('WAITING_EXTERNAL');
  expect(box.textContent).toContain('价格表版本');
  expect(box.querySelectorAll('.ix-reason__item').length).toBe(3);
});

test('Hold 缺 reason 时不渲染「缺什么」标签（不留只剩标签的空版位）', () => {
  render(<Hold testId="hold-y" guidance="仅引导语" />);
  const box = screen.getByTestId('hold-y');
  expect(box.textContent).not.toContain('缺什么');
  expect(box.textContent).toContain('仅引导语');
});

/* ─────────────────────────── ⑤ 其余原子的最基本契约 ─────────────────────────── */

test('Verdict / ChipRow / SectionTitle 的 tone 与挂点可用', () => {
  render(
    <div className="ix-scope">
      <Verdict tone="warn" title="本窗判不了" sub="缺样本" testId="v1" />
      <ChipRow testId="cr1">
        <Chip k="N" v="2" />
      </ChipRow>
      <SectionTitle>分区</SectionTitle>
    </div>
  );
  expect(screen.getByTestId('v1').getAttribute('class')).toContain('ix-verdict--warn');
  expect(screen.getByTestId('v1').textContent).toContain('本窗判不了');
  expect(screen.getByTestId('cr1').querySelectorAll('.ix-chip').length).toBe(1);
  expect(screen.getByText('分区')).toBeTruthy();
});
