import React from 'react';
import { itab } from '../utils/nav';
import Empty from 'antd/es/empty';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Tooltip from 'antd/es/tooltip';
import InsightEvidenceLine from './InsightEvidenceLine';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

/**
 * DiagnosisCockpit — 旧洞察引擎中**仍被渲染**的两个展示区块（P2 收尾 #24 之后）。
 *
 * ★ 本文件此前是「智能洞察诊断驾驶舱」，含 5 个区块与 8 个 `fetch*` 调用。
 *   运行态对账（2026-09-18，本机 9090）确认其中只有两块仍有真值：
 *     [保留] ① 优先行动建议 TOP5  <- /ai/insights/actions（实测 1 条 act-data-readiness）
 *     [保留] ③ 慢会话根因表       <- insights-report.slowSessions（实测 triggered=true、5 行真实会话）
 *     [停用] ② 三类瓶颈卡         - value 全为 null，其中 2 条在目录里是 WAITING_EXTERNAL
 *     [停用] ④ 不满意共性表       - unsatisfied=0 / clusters=[]，且没有「未评会话」数
 *     [停用] ⑤ Agent 散点         - totalCalls=0，tables/boxplots/scatters 全空
 *
 * 被停用的三块（②④⑤）**连同驱动它们的 4 个请求一起删除**，而不是留在文件里当作
 * 「注释掉但不导出」的死代码 —— 留着导出就等于留着一个随时可被重新挂载的假数据入口：
 * 上一版正是靠 `UnsatisfiedTable` 把「529 个会话里绝大多数从未评分」渲染成「不满意率 0%」。
 *
 * 对账证据：`tmp/test/p24-legacy-blocks.txt`、`tmp/test/p24-report-shape.json`
 * 用户可见的停用说明：`DiagnosisUnified.jsx` 的 `legacy-suspended-blocks`
 *
 * ★ 本文件**不参与业务健康判定**：`diagnosis` TAB 的权威口径区是 `InsightGovernedFindings`
 *   （统一证据快照 v2，与页头同窗同 snapshotId），本文件只提供它下方的旧引擎区块。
 */

/* ───────── 共享样式（SlowSessionTable 的「未触发」绿色态也用它）───────── */

const GREEN_STATE_STYLE = {
  padding: '12px 16px',
  background: '#f6ffed',
  border: '1px solid #b7eb8f',
  borderRadius: 8,
  color: '#52c41a',
  fontSize: 13,
};

/* ───────── ① 优先行动建议 ───────── */

export const SEVERITY_CONFIG = {
  HIGH: { color: '#ff4d4f', bg: '#fff2f0', text: '高' },
  MED: { color: '#fa8c16', bg: '#fff7e6', text: '中' },
  LOW: { color: '#52c41a', bg: '#f6ffed', text: '低' },
};

/** AI 洞察 TAB 键 → 中文标签（深链文案，键域对齐 InsightTabKey） */
export const TAB_LABEL = {
  diagnosis: '智能诊断',
  accuracy: '准确率',
  rag: 'RAG',
  funnel: '漏斗',
  satisfaction: '满意度',
  agent: 'Agent 性能',
  perf: '性能',
};

/**
 * 解析单条行动的「去对应 TAB」深链目标。
 * - 优先用行动自带 tab（mock 已带 / 真实数据若下发）；
 * - 真实后端未下发 tab 时（QA 缺陷2），先尝试把 type/category/metric 直接当 TAB 键，
 *   否则按关键词从 title/description/impact 推断（funnel/accuracy/rag/satisfaction/agent/perf）。
 * - 仍无法判定才兜底到 diagnosis（不阻断跳转）。
 */
function resolveActionTab(action) {
  if (!action) return 'diagnosis';
  // 1) 行动自带 tab（mock 已带 / 真实数据若下发）
  if (action.tab && TAB_LABEL[action.tab]) return action.tab;

  // 2) 真实后端 category（PERFORMANCE/ACCURACY/CONVERSION/RAG，大写）确定性映射到 TAB 键
  //    避免依赖关键词猜测（如「检索」+「准确率」误路由）。其余小写键仍由 rule 3/4 兜底。
  const ACTION_CATEGORY_TAB = { PERFORMANCE: 'perf', ACCURACY: 'accuracy', CONVERSION: 'funnel', RAG: 'rag' };
  if (action.category && ACTION_CATEGORY_TAB[action.category]) return ACTION_CATEGORY_TAB[action.category];

  // 3) type/category/metric 直接命中 TAB 键（小写键兜底）
  const directKey = [action.category, action.type, action.metric]
    .filter((k) => k && TAB_LABEL[k])
    .shift();
  if (directKey) return directKey;

  // 3) 关键词启发式（优先级：rag > funnel > accuracy > satisfaction > agent > perf）
  const text = [action.category, action.type, action.metric, action.title, action.description, action.impact, action.name]
    .filter(Boolean)
    .map((s) => String(s).toLowerCase())
    .join(' ');

  const RULES = [
    ['rag', ['rag', '检索', '召回', '重排', '知识库', '向量', 'embedding', 'knowledge']],
    ['funnel', ['漏斗', '表单', '放弃', '流失', '转化', 'form', 'abandon', 'funnel', 'conversion']],
    ['accuracy', ['准确率', '改写', '实体', '意图', '识别', '命中', '相关性', 'accuracy', 'ner', 'rewrite', 'intent', 'recall']],
    ['satisfaction', ['满意', '满意度', '投诉', 'nps', 'satisfaction', 'csat']],
    ['agent', ['agent', '智能体', '助手', 'copilot', '助理', 'bot']],
    ['perf', ['性能', '时延', '延迟', '扩容', '响应', 'p95', 'p99', 'ttft', 'tpot', 'latency', 'perf', 'slow', '耗时']],
  ];
  for (const [tab, kws] of RULES) {
    if (kws.some((kw) => text.includes(kw))) return tab;
  }

  // 4) 兜底（仍保证可跳转，避免全部指向「智能诊断」的不可用态）
  return 'diagnosis';
}

export function ActionList({ actions }) {
  useI18n();
  if (!actions || actions.length === 0) {
    return <Empty description={phrase('暂无优化建议')} image={Empty.PRESENTED_IMAGE_SIMPLE} />;
  }
  const top5 = actions.slice(0, 5);
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
      {top5.map((a, idx) => {
        const sev = SEVERITY_CONFIG[a.severity] || SEVERITY_CONFIG.LOW;
        const tabKey = resolveActionTab(a);
        return (
          <div
            key={a.id || idx}
            style={{
              display: 'flex',
              gap: 12,
              alignItems: 'center',
              padding: '10px 14px',
              borderRadius: 6,
              border: `1px solid ${sev.bg === '#fff2f0' ? '#ffccc7' : '#f0f0f0'}`,
              background: '#fafafa',
            }}
          >
            <div
              style={{
                fontFamily: 'monospace',
                fontWeight: 700,
                fontSize: 14,
                color: 'rgba(0,0,0,.4)',
                width: 20,
                textAlign: 'center',
                flexShrink: 0,
              }}
            >
              {idx + 1}
            </div>
            <div style={{ flex: 1, minWidth: 0 }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 2 }}>
                <span style={{ fontWeight: 600, fontSize: 13 }}>{phrase(a.title)}</span>
                <Tag color={sev.color} style={{ margin: 0, lineHeight: '18px' }}>
                  {phrase(`${sev.text}优先级`)}
                </Tag>
                {a.boundary === 'L2' && (
                  <Tooltip title={phrase('AI 模糊推断，需人工确认')}>
                    <Tag style={{ margin: 0, lineHeight: '18px', background: '#f9f0ff', color: '#722ed1', borderColor: '#d3adf7' }}>
                      L2
                    </Tag>
                  </Tooltip>
                )}
              </div>
              <div style={{ fontSize: 12, color: 'rgba(0,0,0,.65)' }}>{phrase(a.description)}</div>
              <InsightEvidenceLine evidence={a.evidence} value={a.value} suffix={a.unit || ''} />
            </div>
            {/* 去对应 TAB 深链（T02）：点击经 utils/nav.itab 跳转对应 AI 洞察 TAB */}
            <a
              onClick={(e) => {
                e.stopPropagation();
                itab(tabKey);
              }}
              style={{
                fontSize: 12,
                color: '#1677ff',
                cursor: 'pointer',
                whiteSpace: 'nowrap',
                flexShrink: 0,
              }}
            >
              {phrase(`去${TAB_LABEL[tabKey]}`)} →
            </a>
          </div>
        );
      })}
    </div>
  );
}

/* ───────── ③ 慢会话根因表（按根因类别聚合 + 条件触发）───────── */

// 根因类别 → 建议文案映射（对齐 DEMO V23 L634-637）
const ROOT_CAUSE_SUGGESTION = {
  'LLM 调用慢': '换用 Flash-Lite',
  '工具调用慢': '检查核心接口',
  '追问轮次多': '减少必填字段',
  其他: '个案分析',
};

// 根因类别 → Tag 配色（对齐 DEMO V23 badage-purple/blue/warning/info）
const ROOT_CAUSE_TAG_COLOR = {
  'LLM 调用慢': 'purple',
  '工具调用慢': 'blue',
  '追问轮次多': 'warning',
  其他: 'default',
};

/**
 * 推断单条慢会话的「根因类别」：
 *  1) 优先用显式 rootCauseCategory；
 *  2) 否则用 rootCause 文案；
 *  3) 再退化为 intentFlow 的首段（如「转账 → 失败」→「转账」）；
 *  4) 都无 → 「未分类」。
 */
function resolveRootCauseCategory(s) {
  if (!s || typeof s !== 'object') return '未分类';
  const rc = s.rootCauseCategory;
  if (rc != null && `${rc}`.trim()) return `${rc}`;
  if (s.rootCause && `${s.rootCause}`.trim()) return `${s.rootCause}`;
  const flow = s.intentFlow;
  if (flow && `${flow}`.trim()) {
    const head = `${flow}`.split(/[→\-]/)[0]?.trim();
    if (head) return head;
  }
  return '未分类';
}

/** 众数：返回出现次数最多的元素（无则返回 '—'） */
function modeOf(arr) {
  if (!Array.isArray(arr) || arr.length === 0) return '—';
  const counter = {};
  let best = null;
  let bestCount = 0;
  arr.forEach((v) => {
    if (v == null || v === '') return;
    const k = `${v}`;
    counter[k] = (counter[k] || 0) + 1;
    if (counter[k] > bestCount) {
      bestCount = counter[k];
      best = v;
    }
  });
  return best == null ? '—' : best;
}

/** 安全均值（保留 1 位小数） */
function safeAvg(nums) {
  const valid = (nums || []).filter((n) => typeof n === 'number' && !isNaN(n));
  if (valid.length === 0) return null;
  return +(valid.reduce((a, b) => a + b, 0) / valid.length).toFixed(1);
}

/**
 * SlowSessionTable — 由「逐会话列表」改为「按根因类别聚合表」（对齐 DEMO V23 L631-640）。
 *
 * 列：根因类别 / 会话数 / 占比 / 平均耗时 / 主要 Agent / 建议。
 * 条件触发：有慢会话且 P90 > 阈值(默认 3s) 才展示表格；
 *           否则显示绿色状态「✅ 近6h 无慢会话（P90 < 3s）」。
 * 聚合：对 sessions 按 rootCauseCategory 分组 → 计数、占比(组/总数)、
 *       平均耗时(组 durationSeconds 均值)、主要 Agent(众数)、建议(类别→文案映射)。
 * 增强：根因类别行可点击展开，查看该类别下具体会话（复用 onJumpTrace 链路跳转）。
 *
 * @param {Array} sessions       慢会话列表（需含 durationSeconds；可选 rootCauseCategory/mainAgent）
 * @param {Function} onJumpTrace 点击会话 ID 跳转到链路详情
 * @param {number} [p90Seconds]   调用方可显式传入 P90；缺省时由 durations 推算
 * @param {number} [thresholdSeconds=3] 触发阈值（秒）
 */
export function SlowSessionTable({ sessions, onJumpTrace, p90Seconds, thresholdSeconds = 3 }) {
  useI18n();
  const rows = Array.isArray(sessions) ? sessions : [];
  const durations = rows
    .map((s) => Number(s?.durationSeconds))
    .filter((n) => !isNaN(n))
    .sort((a, b) => a - b);
  const computedP90 = durations.length
    ? durations[Math.min(durations.length - 1, Math.max(0, Math.ceil(durations.length * 0.9) - 1))]
    : 0;
  const p90 = typeof p90Seconds === 'number' && !isNaN(p90Seconds) ? p90Seconds : computedP90;
  // ★ 0919 全景审核 PANO-8（I-16 同族）：`sessions` **不是数组**＝上游没拿到数（report 为
  //   null / 接口失败），必须与「拿到了空数组＝真的无慢会话」分开——旧实现两者都落进
  //   绿色「无慢会话」，把「没查到」画成「没问题」。窗口口径随报告走，不再硬编码「近6h」。
  if (!Array.isArray(sessions)) {
    return (
      <div style={{ ...GREEN_STATE_STYLE, color: 'rgba(0,0,0,.45)', background: '#fafafa', border: '1px dashed #d9d9d9' }}>
        ⏳ {phrase('慢会话数据未取到（报告加载中或不可用），不作「无慢会话」结论')}
      </div>
    );
  }
  const triggered = sessions.length > 0 && p90 > thresholdSeconds;

  // 条件未触发 → 绿色状态，隐去表格
  if (!triggered) {
    return (
      <div style={GREEN_STATE_STYLE}>
        ✅ {phrase('报告窗口内无慢会话（样本 P90 < ')}{thresholdSeconds}s{phrase('）')}
      </div>
    );
  }

  // 按根因类别聚合
  const groups = new Map();
  rows.forEach((s) => {
    const cat = resolveRootCauseCategory(s);
    if (!groups.has(cat)) groups.set(cat, []);
    groups.get(cat).push(s);
  });
  const total = rows.length;
  const dataSource = Array.from(groups.entries()).map(([category, members]) => {
    const avg = safeAvg(members.map((m) => Number(m.durationSeconds)));
    const agents = members.map((m) => m.mainAgent).filter((v) => v != null && v !== '');
    return {
      key: category,
      category,
      count: members.length,
      ratio: total ? +((members.length / total) * 100).toFixed(1) : 0,
      avgDur: avg,
      mainAgent: modeOf(agents),
      suggestion: phrase(ROOT_CAUSE_SUGGESTION[category] || '优化相关链路'),
      members,
    };
  });

  // 列头统一样式（对齐 DEMO .tbl th：浅底 + 加粗 + 12px）
  const headerCell = (text) => (
    <span style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.65)' }}>{text}</span>
  );
  const headerCellStyle = { background: '#fafafa', padding: '8px 8px' };

  const columns = localizeColumns([
    {
      title: headerCell('根因类别'),
      dataIndex: 'category',
      key: 'category',
      onHeaderCell: () => ({ style: headerCellStyle }),
      render: (v) => <Tag color={ROOT_CAUSE_TAG_COLOR[v] || 'default'}>{phrase(v)}</Tag>,
    },
    {
      title: headerCell('会话数'),
      dataIndex: 'count',
      key: 'count',
      align: 'right',
      onHeaderCell: () => ({ style: headerCellStyle }),
      render: (v) => (
        <span style={{ fontFamily: 'monospace', fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.88)' }}>{v}</span>
      ),
    },
    {
      title: headerCell('占比'),
      dataIndex: 'ratio',
      key: 'ratio',
      align: 'right',
      onHeaderCell: () => ({ style: headerCellStyle }),
      render: (v) => (
        <span style={{ fontFamily: 'monospace', fontSize: 12, fontWeight: 600, color: v >= 50 ? '#ff4d4f' : v >= 20 ? '#fa8c14' : 'rgba(0,0,0,.65)' }}>{v}%</span>
      ),
    },
    {
      title: headerCell('平均耗时'),
      dataIndex: 'avgDur',
      key: 'avgDur',
      align: 'right',
      onHeaderCell: () => ({ style: headerCellStyle }),
      render: (v) => (
        <span style={{ fontFamily: 'monospace', fontSize: 12, fontWeight: 600, color: v != null && v > 3 ? '#ff4d4f' : v != null && v > 1.5 ? '#fa8c14' : 'rgba(0,0,0,.65)' }}>{v != null ? `${v}s` : '—'}</span>
      ),
    },
    {
      title: headerCell('主要 Agent'),
      dataIndex: 'mainAgent',
      key: 'mainAgent',
      onHeaderCell: () => ({ style: headerCellStyle }),
      render: (v) =>
        v === '—' ? (
          <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>—</span>
        ) : (
          <span style={{ fontSize: 12, fontWeight: 500 }}>{v}</span>
        ),
    },
    {
      title: headerCell('建议'),
      dataIndex: 'suggestion',
      key: 'suggestion',
      onHeaderCell: () => ({ style: headerCellStyle }),
      render: (v) => <span style={{ fontSize: 12, color: 'rgba(0,0,0,.65)' }}>{v}</span>,
    },
  ]);

  return (
    <Table
      dataSource={dataSource}
      columns={columns}
      rowKey="key"
      pagination={false}
      size="small"
      expandable={{
        expandedRowRender: (record) => (
          <div style={{ padding: '8px 12px', background: '#fafafa', borderRadius: 6 }}>
            <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 6 }}>
              {phrase('该类别下会话（点击会话 ID 查看链路）')}
            </div>
            <table style={{ width: '100%', fontSize: 12, borderCollapse: 'collapse' }}>
              <tbody>
                {record.members.map((m) => (
                  <tr key={m.sessionId}>
                    <td style={{ padding: '4px 8px' }}>
                      <span
                        style={{ fontFamily: 'monospace', fontSize: 12, color: '#1677ff', cursor: 'pointer' }}
                        onClick={() => onJumpTrace && onJumpTrace(m.sessionId, m)}
                      >
                        {m.sessionId}
                      </span>
                    </td>
                    <td style={{ padding: '4px 8px', fontFamily: 'monospace' }}>
                      {m.durationSeconds != null ? `${m.durationSeconds}s` : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ),
      }}
    />
  );
}
