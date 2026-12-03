import React, { lazy } from 'react';
import {
  SafetyCertificateOutlined,
  CheckCircleOutlined,
  ThunderboltOutlined,
  BarChartOutlined,
  ApiOutlined,
  FunnelPlotOutlined,
  SmileOutlined,
} from '@ant-design/icons';

const h = React.createElement;

export class InsightTabLoadError extends Error {
  constructor(cause) {
    super('Unable to load the Insights tab module', { cause });
  }
}

function lazyTab(load) {
  return lazy(() => load().catch(cause => { throw new InsightTabLoadError(cause); }));
}

/**
 * aiInsights.tabs — AI 洞察页 TAB 清单（集中管理键名与顺序）。
 *
 * 整合后（docs/system_design.md §1.4 / Q3）：移除独立 `cockpit` 键，
 * `diagnosis` 键指向统一视图 DiagnosisUnified，显示名「智能诊断」。
 *
 * 各 TAB 仍采用 React.lazy 懒加载（保持原 AIInsightsPage 的懒加载语义，
 * TAB 切换不重渲染已加载 TAB，未访问 TAB 不提前加载 chunk）。
 *
 * 注：本文件为 .js（非 .jsx），图标节点用 React.createElement 构建，
 * 避免在 .js 文件中书写 JSX 导致构建期解析失败。
 */
export const TAB_ITEMS = [
  {
    key: 'diagnosis',
    label: '智能诊断',
    icon: h(SafetyCertificateOutlined),
    subtitle: '诊断看',
    component: lazyTab(() => import('../components/DiagnosisUnified')),
  },
  {
    key: 'accuracy',
    label: '准确率分析',
    icon: h(CheckCircleOutlined),
    subtitle: '算法看',
    component: lazyTab(() => import('./AccuracyTab')),
  },
  {
    key: 'perf',
    label: 'Agent 性能',
    icon: h(ThunderboltOutlined),
    subtitle: '开发看',
    component: lazyTab(() => import('./AgentPerfTab')),
  },
  {
    key: 'token',
    /**
     * ★ 标签叫「用量」而不是「成本」（设计 39 §5.1：无批准价格表 ⇒ 改称「Token 用量与效率」）：
     *   货币成本缺价格表版本/币种/模型版本/生效区间/账单对账五件套合同，页面里**没有任何金额**。
     *   标签若继续写「成本」，读者会以为点进去能看到钱 —— 与「页面不得呈现无源数字」同一条纪律，
     *   只是这次误导发生在**入口命名**上。图标同理换成柱状图，避免美元符号继续暗示金额。
     */
    label: 'Token 用量',
    icon: h(BarChartOutlined),
    subtitle: '用量看',
    component: lazyTab(() => import('./TokenCostTab')),
  },
  {
    key: 'external',
    label: '外部调用',
    icon: h(ApiOutlined),
    subtitle: '调用链看',
    component: lazyTab(() => import('./ExternalCallTab')),
  },
  {
    key: 'funnel',
    label: '业务转化漏斗',
    icon: h(FunnelPlotOutlined),
    subtitle: '产品看',
    component: lazyTab(() => import('./FunnelTab')),
  },
  {
    key: 'satisfaction',
    label: '用户满意度',
    icon: h(SmileOutlined),
    subtitle: '体验看',
    component: lazyTab(() => import('./SatisfactionTab')),
  },
];

export default TAB_ITEMS;
