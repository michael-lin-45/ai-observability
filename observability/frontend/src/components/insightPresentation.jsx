import React from 'react';
import { phrase } from '../i18n/phrases';

/**
 * insightPresentation — AI 洞察控制台的共用表现原子件（UI 重设计 2026-09-18）。
 *
 * ★ 为什么要抽这一层（而不是每个页面各自拼内联 style）：
 *   重设计要解决的核心问题是**信息密度失控** —— 一个「格子」里塞进整段 12px 白文。
 *   内联 style 的坏处不是难看，而是**没有统一的排版尺度**：同一个页面里
 *   11/12/13px 三种辅助字号混用、间距 4/6/8 混用，读者分不清哪些事实是同一档。
 *   这里把「一行结论 + 一排筹码 + 一行脚注」固化成三个原子件，
 *   让「同一档信息长得一样」变成结构性保证，而不是靠每次手写时记得。
 *
 * ★ 与既有纪律的关系：
 *   - `-num` 后缀的只读挂点是 E2E 的精确比对点（`readiness-coverage-num` 等），
 *     `Stat` 保留 `testId` / `${testId}-num` 两级挂点，**不改变任何既有选择器**；
 *   - 缺值一律走调用方给的 `—`，本层不提供任何默认值 —— 「缺一个兜底就是一个脏值出口」（I-45）。
 */

/* ─────────────────────────── 1. 结论行 ─────────────────────────── */

/**
 * Verdict —— 每块区域**只允许一行**结论。
 *
 * 纪律：`title` 是「一句话」不是「一段话」。超过约 46 个汉字就说明想说的事不止一件，
 * 应当拆成 `ChipRow`，而不是缩小字号硬塞（那正是重设计前的样子）。
 */
export function Verdict({ tone = 'info', title, sub, testId }) {
  return (
    <div className={`ix-verdict ix-verdict--${tone}`} data-testid={testId}>
      <span className="ix-verdict__dot" aria-hidden="true" />
      <span className="ix-verdict__title">{title}</span>
      {sub ? <span className="ix-verdict__sub">{sub}</span> : null}
    </div>
  );
}

/* ─────────────────────────── 2. 指标格 ─────────────────────────── */

/**
 * Stat —— 一个指标格：标签（配角） / 数值（主角） / 注脚（最弱）。
 *
 * ★ `testId` 与 `${testId}-num` 两级挂点必须同时保留：
 *   数值单独暴露是既有约定（容器文本会被 hint 污染，E2E 需要精确比对数值本身）。
 */
export function Stat({ label, value, hint, tone = 'neutral', testId }) {
  return (
    <div className={`ix-stat ix-stat--${tone}`} data-testid={testId}>
      <div className="ix-stat__label">{label}</div>
      <div className="ix-stat__value" data-testid={testId ? `${testId}-num` : undefined}>
        {value}
      </div>
      {hint ? <div className="ix-stat__hint">{hint}</div> : null}
    </div>
  );
}

/* ─────────────────────────── 3. 筹码 ─────────────────────────── */

/**
 * Chip —— 一条事实的紧凑载体。
 *
 * ★ 为什么必须有它：`42 项已过期` 一眼可数，而
 *   `其中 42 项已过期（最新点 21.1 小时前）` 必须逐字读。
 *   **事实进筹码，理由进 `title`**（悬停可查，但不占版面）。
 */
export function Chip({ k, v, tone = 'plain', title, testId }) {
  return (
    <span className={`ix-chip ix-chip--${tone}`} title={title} data-testid={testId}>
      {k ? <span className="ix-chip__k">{k}</span> : null}
      {v != null ? <span className="ix-chip__v">{v}</span> : null}
    </span>
  );
}

/** ChipRow —— 筹码行。`testId` 供「这一行存在且非空」的结构性断言使用。 */
export function ChipRow({ children, testId }) {
  return (
    <div className="ix-chips" data-testid={testId}>
      {children}
    </div>
  );
}

/* ─────────────────────────── 4. 脚注 ─────────────────────────── */

/**
 * Footnote —— 版本号 / 快照 ID 的唯一落点。
 *
 * ★ 判据：这类信息是「要能查到」而不是「要读到」，所以给最弱的一档灰 + 等宽字形。
 *   **但它们必须仍然可见**（不能塞进折叠面板或 Tooltip）：
 *   E2E 明确要求摘要条 `toContainText(catalogVersion / ruleVersion)` ——
 *   版本不可见 ⇒ 结论不可复现（设计 39 §7）。
 */
export function Footnote({ items }) {
  const shown = (items || []).filter(Boolean);
  if (shown.length === 0) return null;
  return (
    <div className="ix-footnote" data-testid="insight-footnote">
      {shown.map((item, idx) => (
        <React.Fragment key={item.key || idx}>
          {idx > 0 ? <span className="ix-footnote__sep">·</span> : null}
          <span data-testid={item.testId} title={item.title || undefined}>
            {item.label ? `${item.label} ` : ''}
            {item.value}
          </span>
        </React.Fragment>
      ))}
    </div>
  );
}

/* ─────────────────────────── 5. 结构列表 ─────────────────────────── */

/**
 * Records —— 把「一个格子里五段白文」改成三栏可比的结构。
 *
 * ★ 固定三栏（名称 / 依据 / 恢复条件）是关键：它让多行内容**竖向可比**，
 *   而段落堆叠做不到 —— 读第五段时已经忘了第一段说的是哪一块。
 */
export function Records({ items, testId, countAttr, headers }) {
  const rows = items || [];
  const t = (v) => (typeof v === 'string' ? phrase(v) : v);
  return (
    <div className="ix-records" data-testid={testId} data-count={countAttr ?? rows.length}>
      {headers ? (
        <div className="ix-record ix-record--head">
          <div className="ix-record__head">{t(headers[0])}</div>
          <div className="ix-record__head">{t(headers[1])}</div>
          <div className="ix-record__head">{t(headers[2])}</div>
        </div>
      ) : null}
      {rows.map((item) => (
        <div className="ix-record" key={item.name}>
          <div className="ix-record__name">
            <span className="ix-record__idx">{item.index}</span>
            <span>{t(item.name)}</span>
          </div>
          <div className="ix-record__why">{t(item.reason)}</div>
          <div className="ix-record__how">{t(item.recovery)}</div>
        </div>
      ))}
    </div>
  );
}

/** CodeText —— 把接口路径/字段名等标识符与正文分开，避免读者把 `code` 当成句子的一部分。 */
export function CodeText({ children }) {
  return <code className="ix-record__code">{children}</code>;
}

/* ─────────────────────────── 6. 分区标题 ─────────────────────────── */

export function SectionTitle({ children, extra }) {
  return (
    <div className="ix-section">
      <span className="ix-section__bar" aria-hidden="true" />
      <span className="ix-section__title">{children}</span>
      {extra ? <span style={{ marginLeft: 'auto' }}>{extra}</span> : null}
    </div>
  );
}

/* ───────────────────── 6.1 卡片壳（Panel） ───────────────────── */

/**
 * Panel —— 全站唯一的**内容容器**形态（UI 重设计第三阶段 2026-09-18）。
 *
 * ★ 为什么必须抽它，而不是继续用 antd `<Card>`：
 *   antd 卡头 `min-height: 44px` + 卡体 `padding: 16px`，
 *   为一行 12px 标题花掉约 **60px 垂直空间**；五个 Tab 各三五张卡，累起来就是
 *   「一屏只能看两块内容」的观感来源之一。`.ix-card__head` 的内距是 9px/14px。
 *
 * ★ 另一个更隐蔽的代价：卡头里塞长句。重设计前形态是
 *   `title={<span style={{ fontSize: 12 }}>业务环节线索（各环节独立口径，并列不入同一分母）</span>}`
 *   —— 括号里的补充与标题同一行、同一档字号，读者分不出哪个是名字、哪个是限定条件。
 *   现在约定：**`title` 只写名字，括号里的条件下沉到卡体首行 `.ix-note`**。
 *
 * ★ 为什么不直接删掉 antd Card 的使用：`InsightWaitingCard` 的 E2E 用
 *   `.ant-card` + `.ant-card-head-title` 定位（见 §10.6 坑 1），那一族必须保留 antd 外壳。
 *   本原子件只用于**纯内容容器**。
 *
 * 参数
 *   - `title`    标题（只写名字；ReactNode，但保持一行）
 *   - `extra`    标题右侧的附注（`ReactNode`；用 `.ix-mono-note` 一类的弱档样式）
 *   - `dense`    卡体内距走 `--tight`（10px 14px），用于「卡体首行就是表格」的场景
 *   - `testId`   透传到根节点（`section`），语义同其它原子件
 */
export function Panel({ title, extra, dense, testId, children }) {
  return (
    <section className="ix-card" data-testid={testId}>
      {title != null ? (
        <div className="ix-card__head">
          <span className="ix-card__title">{typeof title === 'string' ? phrase(title) : title}</span>
          {extra != null ? <span className="ix-card__extra">{extra}</span> : null}
        </div>
      ) : null}
      <div className={dense ? 'ix-card__body ix-card__body--tight' : 'ix-card__body'}>
        {children}
      </div>
    </section>
  );
}

/* ───────────────────── 6.2 「缺什么」分段排版 ───────────────────── */

/**
 * ReasonLines —— 等待态的「缺什么」按**段**排版（I-63）。
 *
 * ★ 为什么必须分段而不是拼成一句：
 *   等待理由是由**目录真实字段**拼出来的（`queryStatus` + `missingContract` + 目录自带的
 *   `reason`），三段语义互不相同。拼成一句长串会出现两个具体问题（2026-09-17 现场实测）：
 *     ① **状态说两遍** —— 目录 `reason` 本身就以「目录等待态 WAITING_EXTERNAL：」开头，
 *        与结构化状态位合并后，同一状态在一句话里出现两次；重复不是「更完整」，
 *        而是让读者怀疑这两处讲的是不是两件不同的事；
 *     ② **嵌套冒号 + 无换行** —— 「缺合同：外部测评系统未接入：缺少…」叠在整句的冒号上，
 *        120+ 字挤在一格 12px 白文里，运维要逐字找「到底缺哪份合同」。
 *   分段后每段只讲一件事，按「状态 → 缺哪份合同 → 后果」扫读。
 *
 * ★ 第一段按约定是**状态位**（机器可读的判定依据），用等宽字形与自然语言区分开。
 *   `reason` 仍接受 `string`（旧的单句写法）⇒ 向后兼容，调用方不必一起改。
 */
export function ReasonLines({ reason, testId }) {
  const parts = (Array.isArray(reason) ? reason : [reason])
    .map((part) => (part == null ? '' : phrase(String(part).trim())))
    .filter(Boolean);
  if (parts.length === 0) return null;
  return (
    <div className="ix-reason" data-testid={testId}>
      <span className="ix-reason__label">{phrase('缺什么')}</span>
      {parts.map((part, i) => (
        <span
          key={i}
          className={i === 0 ? 'ix-reason__item ix-reason__item--status' : 'ix-reason__item'}
        >
          {part}
        </span>
      ))}
    </div>
  );
}

/* ─────────────────────────── 7. 停顿态 ─────────────────────────── */

/**
 * Hold —— 「需要数据合同才能呈现」的统一占位。
 *
 * ★ 宁可不呈现，也不拿点级聚合或假分布填充（设计 39 §2.3 / §5 脚注）。
 *   与 `InsightWaitingCard` 的差别：那个自带 Card 外壳，这个只做内芯，
 *   便于嵌进已有容器而不产生「卡中卡」的双层边框。
 */
export function Hold({ title = '等待数据合同，暂不呈现', reason, guidance, testId }) {
  return (
    <div className="ix-hold" data-testid={testId}>
      <div className="ix-hold__title">{phrase(title)}</div>
      {/* ★ 走 ReasonLines：理由分段排版，不拼成一句长串（I-63） */}
      <ReasonLines reason={reason} />
      {guidance ? <div className="ix-hold__meta">{phrase(guidance)}</div> : null}
    </div>
  );
}

export default {
  Verdict, Stat, Chip, ChipRow, Footnote, Records, SectionTitle, Panel, Hold, ReasonLines,
};
