import React from 'react';
import { phrase } from '../i18n/phrases';

/**
 * insightSliceAtoms — 消费 v2 单 Tab 切片的页面共用原子件（P2-3 按设计 §6 抽取）。
 *
 * ★ 为什么必须抽（而不是第 3 个 Tab 再抄一遍）：
 *   这些原子件原先内嵌在 `AgentPerfTab` 里，且每一条都是**带着缺陷教训**定型的 ——
 *   缺值必须渲染成 `—` 而不是 0（I-16）、四种数据状态不得用同一种灰字带过（I-20）、
 *   年龄不得写成「刚更新」这类无据表述。抄第二遍必然漂移，
 *   与后端把 `evidenceOf` 抽成共用实现是同一条纪律。
 */

/**
 * 数据点年龄：给人看的单位，不做「刚更新」这类无据表述。
 *
 * @param {number|null|undefined} seconds
 * @returns {string|null} 无法判定时返回 null（调用方须显示 `—`，不得编造「刚刚」）
 */
export function ageTextOf(seconds) {
  if (seconds == null || !isFinite(seconds) || seconds < 0) return null;
  if (seconds < 60) return phrase('{0} 秒前', [Math.round(seconds)]);
  if (seconds < 3600) return phrase('{0} 分钟前', [Math.round(seconds / 60)]);
  if (seconds < 86400) return phrase('{0} 小时前', [(seconds / 3600).toFixed(1)]);
  return phrase('{0} 天前', [(seconds / 86400).toFixed(1)]);
}

/**
 * 「本行数据取自几点」的展示文案（★ I-42）。
 *
 * ★ 只认 `pointAgeSeconds`，**不用** `ageSeconds` 回退：
 *   `ageSeconds` 是**源级**基准，后端在同一次查询里给所有行同一个值，
 *   回退等于又把「源什么时候被写过」冒充成「本行的数是什么时候的」。
 *   实测反例：token 切片 4 行 `ageSeconds` 全为 70,697s，而 `RUN-024` 的末点
 *   比 `RUN-011` 早 2h35m —— 回退会把 22.2 小时的陈旧说成 19.6 小时。
 *
 * @param {object|null} row `toMetricRows()` 产出的行
 * @returns {string|null}
 */
export function pointAgeTextOf(row) {
  if (!row) return null;
  return ageTextOf(row.pointAgeSeconds);
}

/** 状态标签配色：把「有值 / 等待 / 没拿到 / 无点」分开，绝不用同一种灰字带过。 */
export const STATE_TONE = {
  有值: { bg: '#f6ffed', color: '#389e0d', border: '#b7eb8f' },
  等外部源: { bg: '#fff7e6', color: '#d46b08', border: '#ffd591' },
  等待来源: { bg: '#fff7e6', color: '#ad4e00', border: '#ffd591' },
  等待外部依赖: { bg: '#fff7e6', color: '#ad4e00', border: '#ffd591' },
  等待接入: { bg: '#fff7e6', color: '#ad4e00', border: '#ffd591' },
  没拿到数: { bg: '#fff2f0', color: '#cf1322', border: '#ffccc7' },
  当窗无观测点: { bg: '#f5f5f5', color: 'rgba(0,0,0,.65)', border: '#d9d9d9' },
};

export function StateTag({ text }) {
  const tone = STATE_TONE[text] || { bg: '#f5f5f5', color: 'rgba(0,0,0,.45)', border: '#e8e8e8' };
  return (
    <span
      style={{
        display: 'inline-block',
        padding: '1px 8px',
        borderRadius: 4,
        fontSize: 11,
        background: tone.bg,
        color: tone.color,
        border: `1px solid ${tone.border}`,
      }}
    >
      {phrase(text)}
    </span>
  );
}

export function Mono({ children, style }) {
  return (
    <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12, ...style }}>
      {children}
    </span>
  );
}

/**
 * 「本行数据点时刻」单元格：有则给年龄，无则**显式说未知**（I-42）。
 *
 * ★ 不给「—」了事：`—` 在别的列表示「没这个字段」，在这里会掩盖
 *   「这一行压根没有真实观测点」这一事实，而那正是最该被看见的情况。
 */
export function PointAgeCell({ row }) {
  const text = pointAgeTextOf(row);
  if (text) {
    return <span style={{ fontSize: 11, color: 'rgba(0,0,0,.65)' }}>{text}</span>;
  }
  return (
    <span
      data-point-age="unknown"
      style={{ fontSize: 11, color: row?.hasValue ? '#ad4e00' : 'rgba(0,0,0,.45)' }}
    >
      {phrase('时刻未知')}
    </span>
  );
}
