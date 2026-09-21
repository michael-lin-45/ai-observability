// @vitest-environment node
import { describe, it, expect } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

/**
 * 覆盖式守卫：**会渲染给用户的文本里不得出现 Markdown 标记**（I-32 → I-47 → I-62 → 本守卫）。
 *
 * ★ 为什么这条纪律需要一个「扫全仓」的守卫，而不是在每个组件里各写一遍：
 *   这条已经踩了三次 —— 第一次 `AgentPerfTab` 的参考分区写了 `**`；
 *   第二次 `InsightSliceReadiness` 与 `FunnelTab` 又写出来（本轮新文件）；
 *   而 I-47 的原话是：**根因不是「又忘了」，而是上一次的守卫只覆盖了「踩过的那一个文件」**，
 *   新文件不继承。所以守卫判据必须是**面的性质**（所有 JSX 文件的所有文本载荷），
 *   而不是「某个文件里有没有某句话」。
 *
 * ★ 判据设计（为什么不用简单的 grep）：
 *   直接搜 `**` 会命中**合法 JS 幂运算符**（实测 `tvdModel.js`、`metricMonitorModel.js`
 *   共 3 处 `10 ** places`）。因此先把注释剥掉、把字符串/模板字面量的**内容**提出来，
 *   再要求「该文本载荷里同时含中文」才判定 —— 含中文的载荷几乎必然是要给人看的文案，
 *   而代码标识符、URL、SQL 都不含中文，噪声因此被天然过滤。
 *
 * ★ I-62：反引号是这个判据里**唯一**的坏点。
 *   它在 JSX 里同时扮演两个角色：模板字面量的定界符、以及 JSX 文本里就是一个普通字符。
 *   原实现无条件把它当定界符消费 ⇒ JSX 文本里写的 `` `/ai/insights-report` 响应里… ``
 *   被解析成「字符串内容 `/ai/insights-report` + 后续文本」，**两个反引号双双消失**，
 *   页面上明明渲染出字面反引号，扫描结果却干干净净 —— 判据恒真（I-47 的同一个教训）。
 *   现在改为两段式，见 `analyzeBackticks()` / `templateContent()`。
 *
 * ★ 允许的例外：Markdown 用在**注释**里（给人读源码，不渲染）不算违规 —— 本守卫只看文本载荷。
 */

const SRC_DIR = path.resolve(__dirname, '..');
/** 只扫会渲染文案的前端源码；测试自身与 mock 不在此列 */
const SKIP_DIRS = new Set(['__tests__', 'test', 'node_modules']);

function walk(dir, acc = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.isDirectory()) {
      if (SKIP_DIRS.has(entry.name)) continue;
      walk(path.join(dir, entry.name), acc);
    } else if (/\.(jsx|js)$/.test(entry.name) && !/\.test\./.test(entry.name)) {
      acc.push(path.join(dir, entry.name));
    }
  }
  return acc;
}

const CJK_OR_FULLWIDTH = /[\u3000-\u303f\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uff00-\uffef]/;

function isProseChar(ch) {
  return !!ch && CJK_OR_FULLWIDTH.test(ch);
}

/** 同一行内向左找第一个非空白字符；跨到上一行就返回空（换行之后是新的 JSX 结构，不能当判据）。 */
function prevNonSpaceOnLine(code, index) {
  let j = index - 1;
  while (j >= 0 && (code[j] === ' ' || code[j] === '\t')) j -= 1;
  if (j < 0) return '';
  const ch = code[j];
  return ch === '\n' || ch === '\r' ? '' : ch;
}

/** 同一行内向右找第一个非空白字符；跨到下一行就返回空。 */
function nextNonSpaceOnLine(code, index) {
  let j = index;
  while (j < code.length && (code[j] === ' ' || code[j] === '\t')) j += 1;
  const ch = code[j];
  if (ch === undefined || ch === '\n' || ch === '\r') return '';
  return ch;
}

/**
 * 嵌套感知地找出源码里**所有真正的**模板字面量区间，并判定其中哪些其实是 JSX 文案里的反引号。
 *
 * ★ 为什么必须嵌套感知：`\`${n > 0 ? \`将清空 ${n} 个字段\` : ''}\`` 里第二个反引号是
 *   **内层模板的开头**，不是外层的收尾。用「下一个反引号就是收尾」的朴素配对会把两者错配，
 *   于是内层收尾（左边紧挨中文）看起来就像「括在中文之间的文案标记」—— 实测
 *   `MetricImportModal` / `MetricPublishModal` 两处属性正是这么被误报的。
 *
 * 状态栈：`code`（表达式）/ `template`（模板内容）/ `string`（单双引号）。
 * 模板里的 `${` 压入一个 `code` 帧，帧内 `{}` 配平后遇到的 `}` 弹回模板帧。
 *
 * @returns `{ pairs, prose }`
 *   - `pairs`：`Map<开引号下标, 收引号下标>`，只含真模板字面量
 *   - `prose`：判为「文案里的 Markdown 标记」的反引号下标（成对收录）
 */
function analyzeBackticks(code) {
  const pairs = new Map();
  const prose = new Set();
  const frames = [{ kind: 'code', brace: 0 }];
  const n = code.length;
  let i = 0;

  while (i < n) {
    const top = frames[frames.length - 1];
    const ch = code[i];

    if (top.kind === 'template') {
      if (ch === '\\') {
        i += 2;
        continue;
      }
      if (ch === '`') {
        pairs.set(top.open, i);
        frames.pop();
        i += 1;
        continue;
      }
      if (ch === '$' && code[i + 1] === '{') {
        frames.push({ kind: 'code', brace: 0 });
        i += 2;
        continue;
      }
      i += 1;
      continue;
    }

    if (top.kind === 'string') {
      if (ch === '\\') {
        i += 2;
        continue;
      }
      if (ch === top.quote) {
        frames.pop();
        i += 1;
        continue;
      }
      i += 1;
      continue;
    }

    // code 帧
    if (ch === '`') {
      frames.push({ kind: 'template', open: i });
      i += 1;
      continue;
    }
    if (ch === '"' || ch === "'") {
      frames.push({ kind: 'string', quote: ch });
      i += 1;
      continue;
    }
    if (ch === '/' && code[i + 1] === '/') {
      const j = code.indexOf('\n', i);
      i = j < 0 ? n : j;
      continue;
    }
    if (ch === '/' && code[i + 1] === '*') {
      const j = code.indexOf('*/', i + 2);
      i = j < 0 ? n : j + 2;
      continue;
    }
    if (ch === '{') {
      top.brace += 1;
      i += 1;
      continue;
    }
    if (ch === '}') {
      if (top.brace > 0) {
        top.brace -= 1;
      } else if (frames.length > 1) {
        frames.pop();
      }
      i += 1;
      continue;
    }
    i += 1;
  }

  for (const [open, close] of pairs) {
    if (isProsePair(code, open, close)) {
      prose.add(open);
      prose.add(close);
    }
  }
  return { pairs, prose };
}

/**
 * 这一对反引号是「文案里的 Markdown 标记」还是「真模板字面量」。
 *
 * 两条判据必须**同时**成立才判文案：
 *   ① **候选区内没有插值 `${`**。有插值 ⇒ 它一定是模板（JSX 散文里的反引号不会有插值）。
 *      这一条也顺手挡掉了 `\`${a}\`` 这类紧邻中文的情形。
 *   ② **左右有一侧紧挨中文散文**：合法 JS 里模板开头不可能紧跟中文（`中文\`x\`` 不是表达式），
 *      模板收尾后面也不可能紧跟中文（`\`x\` 中文` 不是表达式）；而 JSX 里到处都是这种形态。
 *      左侧是 `<></>` 的 `>` 时不构成判据（`() => \`x\`` 也是这样），所以只看右侧即可命中。
 */
function isProsePair(code, open, close) {
  if (code.slice(open + 1, close).includes('${')) {
    return false;
  }
  return isProseChar(prevNonSpaceOnLine(code, open)) || isProseChar(nextNonSpaceOnLine(code, close + 1));
}

/**
 * 真模板的文本内容。**必须剔除内层模板的定界符** —— 否则载荷里会混进
 * 代码里的反引号，把 `\`${a ? \`中文\` : ''}\`` 这类合法写法报成违规（另一种假红）。
 */
function templateContent(code, open, close, pairs) {
  const nested = new Set();
  for (const [innerOpen, innerClose] of pairs) {
    if (innerOpen > open && innerClose < close) {
      nested.add(innerOpen);
      nested.add(innerClose);
    }
  }
  if (nested.size === 0) {
    return code.slice(open + 1, close);
  }
  let out = '';
  for (let k = open + 1; k < close; k += 1) {
    if (!nested.has(k)) out += code[k];
  }
  return out;
}

/**
 * 提取「文本载荷」：字符串字面量内容 + 模板字符串内容 + JSX 文本（非代码字符）。
 *
 * 返回 `[{line, text}]`，`line` 为 1 基行号。
 */
function textualPayloads(code) {
  const out = [];
  const backticks = analyzeBackticks(code);
  let line = 1;
  let i = 0;
  const n = code.length;
  let buf = '';
  /** 缓冲区起始行：报告行号必须指向**载荷开始**的位置，否则定位全靠猜 */
  let bufStart = 1;

  const push = (ch) => {
    if (!buf) bufStart = line;
    buf += ch;
  };
  const pushText = (text) => {
    if (!text) return;
    if (!buf) bufStart = line;
    buf += text;
  };
  const flush = () => {
    if (buf.trim()) out.push({ line: bufStart, text: buf });
    buf = '';
  };

  while (i < n) {
    const ch = code[i];
    const two = code.slice(i, i + 2);

    // 换行：**字符串之外**的换行即一份载荷的边界（否则整文件会连成一条、行号全失真）
    if (ch === '\n') {
      flush();
      line += 1;
      i += 1;
      continue;
    }
    // 注释：整体丢弃（允许在其中写 Markdown）
    if (two === '//') {
      const j = code.indexOf('\n', i);
      i = j < 0 ? n : j;
      continue;
    }
    if (two === '/*') {
      const j = code.indexOf('*/', i + 2);
      const seg = code.slice(i, j < 0 ? n : j + 2);
      line += (seg.match(/\n/g) || []).length;
      i = j < 0 ? n : j + 2;
      continue;
    }
    // 反引号：真模板 ⇒ 取内容（剔除内层定界符）；文案标记 ⇒ **连定界符一起保留**，让断言看得见
    if (ch === '`') {
      const close = backticks.pairs.get(i);
      if (close === undefined) {
        pushText(ch);
        i += 1;
        continue;
      }
      if (backticks.prose.has(i)) {
        pushText(code.slice(i, close + 1));
      } else {
        pushText(templateContent(code, i, close, backticks.pairs));
      }
      i = close + 1;
      continue;
    }
    // 单/双引号在 JS/JSX 里只可能是定界符，无条件按字符串消费
    if (ch === '"' || ch === "'") {
      const quote = ch;
      let j = i + 1;
      let content = '';
      while (j < n) {
        const c = code[j];
        if (c === '\\') {
          content += code.slice(j, j + 2);
          j += 2;
          continue;
        }
        if (c === quote) {
          j += 1;
          break;
        }
        content += c;
        j += 1;
      }
      pushText(content);
      i = j;
      continue;
    }
    push(ch);
    i += 1;
  }
  flush();
  return out;
}

const CJK = /[\u4e00-\u9fff]/;
const BT = '\u0060';

/**
 * ★ 判据自身的用例（I-62）。
 *
 * 为什么必须写这一组：本守卫的**失效方式**是「判据恒真」而不是「用例报红」——
 * 反引号被当定界符吃掉时，页面上明明有字面反引号，扫描结果却干干净净。
 * 因此「判据能不能区分模板与文案」这件事本身必须有用例；否则下一次重构把它改回
 * 「无条件吃掉定界符」，全仓扫描照样全绿（I-47 的同一个教训：守卫只覆盖踩过的那一处）。
 *
 * 每一条都对应一个**真实源码形态**，第 2~4 条尤其重要 —— 它们是本次修复过程中
 * 真实出现的**误报**形态，如果不写下来，下次有人只放宽判据就会把它们放过。
 */
describe('反引号判据自身：模板字面量 vs 文案标记（I-62）', () => {
  const flaggedBacktickPayloads = (source) =>
    textualPayloads(source).filter((payload) => payload.text.includes(BT));

  it('嵌套模板不得被误判为文案（含中文的插值内容也一样）', () => {
    // 目标源码形态：message={`${n > 0 ? `将清空 ${n} 个字段` : ''}`}
    // ⇒ 恰好 4 个反引号：外层开、内层开、内层收、外层收
    const line = `        message={${BT}\${n > 0 ? ${BT}将清空 \${n} 个字段${BT} : ''}${BT}}`;
    expect(line.match(/`/g)).toHaveLength(4);
    expect(flaggedBacktickPayloads(line)).toEqual([]);
  });

  it('三元表达式里的两个并列模板不得被误判为文案（真实误报形态）', () => {
    const line =
      `        message={errors.length ? ${BT}\${errors.length} 项错误，不能发布${BT}` +
      ` : ${BT}校验通过\${warnings.length ? '，' : ''}${BT}}`;
    expect(flaggedBacktickPayloads(line)).toEqual([]);
  });

  it('无插值的模板字面量不得被误判为文案', () => {
    expect(flaggedBacktickPayloads(`        const s = ${BT}共 3 项${BT};`)).toEqual([]);
  });

  it('箭头函数返回值位置的模板不得被误判为文案（左侧字符是 >）', () => {
    expect(flaggedBacktickPayloads(`        const f = () => ${BT}共 3 项${BT};`)).toEqual([]);
  });

  it('JSX 文本里成对的反引号必须被报出来（I-62 的真实缺陷形态）', () => {
    const source = [
      '    reason: (',
      '      <>',
      `        ${BT}/ai/insights-report${BT} 响应里<strong>没有 risks 键</strong>`,
      '      </>',
      '    ),',
    ].join('\n');
    const flagged = flaggedBacktickPayloads(source);
    expect(flagged).toHaveLength(1);
    expect(flagged[0].text).toContain(`${BT}/ai/insights-report${BT}`);
    expect(flagged[0].line).toBe(3);
  });

  it('紧跟在中文之后的成对反引号同样必须被报出来', () => {
    const flagged = flaggedBacktickPayloads(`        见 ${BT}RUN-001${BT} 的 P95 越阈`);
    expect(flagged).toHaveLength(1);
    expect(flagged[0].text).toContain(BT);
  });

  it('成对之外的孤立反引号也要报（不配对也不能漏）', () => {
    const flagged = flaggedBacktickPayloads(`        见 ${BT} 未闭合的反引号`);
    expect(flagged).toHaveLength(1);
  });

  it('`**` 的判据不受本次改动影响', () => {
    const bold = textualPayloads('        注意 **重点** 说明').filter((p) => p.text.includes('**'));
    expect(bold).toHaveLength(1);
  });
});

describe('用户可见文本不得含 Markdown 标记（I-32 / I-47 / I-62 覆盖式守卫）', () => {
  const files = walk(SRC_DIR);

  it('扫描面足够大：至少覆盖全部 JSX 文件（防止本守卫因路径写错而恒真）', () => {
    // ★ 前提断言：若 walk 写错（例如少扫了 pages/），下面各用例会在空集合上「全部通过」
    //   即真空通过。这里用下限把「扫到了东西」变成硬断言。
    expect(files.length).toBeGreaterThan(50);
    expect(files.some((f) => f.includes(`${path.sep}pages${path.sep}`))).toBe(true);
    expect(files.some((f) => f.includes(`${path.sep}components${path.sep}`))).toBe(true);
  });

  it('任何「含中文的文本载荷」都不得包含 `**` 或反引号', () => {
    const violations = [];
    for (const file of files) {
      const code = fs.readFileSync(file, 'utf8');
      for (const { line, text } of textualPayloads(code)) {
        if (!CJK.test(text)) continue; // 无中文 ⇒ 不是给人看的文案，跳过（幂运算符等）
        if (text.includes('**')) {
          violations.push(`${path.relative(SRC_DIR, file)}:${line} 含 ** ⇒ ${text.trim().slice(0, 90)}`);
        }
        if (text.includes('`')) {
          violations.push(`${path.relative(SRC_DIR, file)}:${line} 含反引号 ⇒ ${text.trim().slice(0, 90)}`);
        }
      }
    }
    // 断言信息里带上全部违规点，修的时候不必再跑一次扫描
    expect(violations, `发现会漏给用户的 Markdown 标记：\n${violations.join('\n')}`).toEqual([]);
  });
});
