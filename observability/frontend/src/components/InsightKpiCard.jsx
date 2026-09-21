import React from 'react';
import { KPI_COLOR, DEMO_BADGE_STYLE } from '../theme/insightTokens';
import { formatThousands } from '../services/insightAdapters';

/**
 * InsightKpiCard — AI 洞察页共享 KPI 卡片
 *
 * ★ UI 重设计 2026-09-18：从「整块彩色背景 + 居中」改为「白底 + 顶部 2px 语义条 + 左对齐」。
 *
 *   重设计前的样子：`background: #f0f5ff`（整块浅蓝）+ label 居中 + 数字居中。
 *   七个 Tab 每个顶部一排 4~5 张，**一屏内出现 12 块不同颜色的色块**；
 *   它们彼此没有语义关系却同等显眼，于是「哪里有问题」这个最该跳出来的信息
 *   被颜色噪音淹没 —— 而颜色本来是用来表达状态的。
 *
 *   现在：颜色只出现在**两个地方** —— 顶部一条 2px 色条（区域归属）
 *   与数字本身（量级强调）。卡片底色一律白，与其它卡片用同一种边框手感。
 *
 *   左对齐而非居中：一排卡片竖向扫读时，label 与数字都在同一条基线上，
 *   居中会让每张卡的 label 起点随文字长度左右漂移，扫读时眼睛要重新找位置。
 *
 * ★ 接口向后兼容：`color` / `bg` / `unit` / `demo` 全部保留。
 *   `bg` 已不再用于卡片底色（那是本次要消除的东西），但仍接受传入以免调用方报错；
 *   `color` 现在同时决定**顶部色条**与**数字颜色**。
 *
 * Props:
 * - label:  指标名
 * - value:  数值（number 自动千分位；string 原样；null/undefined 显示 `—`）
 * - unit:   单位（如 ms / % / 类），可选
 * - color:  语义色，决定顶部色条与数字色，缺省取 KPI_COLOR.blue
 * - bg:     【已废弃】旧底色入参，保留仅为兼容调用方
 * - demo:   是否 mock 回退（true 时右上角显示 subtle DEMO 角标）
 */
function InsightKpiCard({ label, value, unit, color, bg, demo = false }) {
  const accent = color || KPI_COLOR.blue;
  const displayValue =
    typeof value === 'number' ? formatThousands(value) : value == null ? '—' : value;

  /* 缺值态：数字降为最浅档 —— 「没拿到数」必须与「拿到了 0」在视觉上可区分（I-16）。 */
  const muted = value == null || displayValue === '—';

  return (
    <div
      className={muted ? 'ix-kpi ix-kpi--muted' : 'ix-kpi'}
      style={{ '--ix-accent': accent }}
      /* 兼容旧入参：不消费但显式声明，避免 eslint no-unused-vars 与读者误以为漏用 */
      data-legacy-bg={bg ? '1' : undefined}
    >
      {demo && (
        <span style={{ position: 'absolute', top: 4, right: 6, ...DEMO_BADGE_STYLE }}>DEMO</span>
      )}
      <div className="ix-kpi__top">
        <span className="ix-kpi__label" title={label}>
          {label}
        </span>
      </div>
      <div className="ix-kpi__value" style={{ color: muted ? undefined : accent }}>
        {displayValue}
        {unit ? <span className="ix-kpi__unit">{unit}</span> : null}
      </div>
    </div>
  );
}

/**
 * DemoBadge — 独立 subtle DEMO 角标
 * 供非 KPI 区块（表格 / 图表卡）在 mock 回退时右上角展示。
 */
export function DemoBadge({ style }) {
  return <span style={{ ...DEMO_BADGE_STYLE, ...style }}>DEMO</span>;
}

export default InsightKpiCard;
