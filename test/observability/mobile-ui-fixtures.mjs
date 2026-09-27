function sse(events) {
  return `${events.map(event => `data: ${JSON.stringify(event)}\n\n`).join('')}data: [DONE]\n\n`;
}

function allCardsEvent() {
  return {
    type: 'COMPLETE',
    intent: 'BILL_ACCOUNT_QUERY',
    outcome: 'completed',
    content: '以下是新版手机银行支持的结构化卡片。',
    cards: [
      {
        kind: 'account',
        title: '账户总览',
        account: {
          total: '385,300.50',
          totalLabel: '总资产 (元)',
          available: '85,300.50',
          frozen: '300,000.00',
          breakdowns: [
            { label: '理财产品', value: '120,000.00', hint: '稳健持仓' },
            { label: '基金', value: '35,000.00', hint: '指数基金' },
          ],
          cashflow: [
            { label: '2026-08', income: '20,000', expense: '8,000', net: '12,000' },
          ],
          kpis: [{ label: '储蓄率', value: '60%', tone: 'up' }],
        },
        actions: [{ label: '分析资产', send: '分析一下我的资产配置' }],
      },
      {
        kind: 'products',
        title: '为您找到 1 款产品',
        subtitle: '点击产品查看解读，或直接买入',
        products: [{
          name: '稳利宝稳健版',
          code: 'WLB-WJ',
          type: '理财',
          riskLevel: 'R2',
          riskLabel: '中低风险',
          yieldText: '3.50%',
          yieldLabel: '年化收益',
          term: '灵活申赎',
          minInvest: '1 元',
          tags: ['稳健', '灵活'],
          onSale: true,
        }],
      },
      {
        kind: 'option',
        title: '请选择扣款账户',
        options: [{
          index: 0,
          label: '尾号****1234 储蓄卡',
          sublabel: '可用余额 ¥85,300.50',
          badge: '默认',
          value: '尾号****1234 储蓄卡',
        }],
      },
      {
        kind: 'form',
        title: '填写转账金额',
        formFields: [
          { key: 'amount', placeholder: '请输入转账金额', numeric: true, unit: '元' },
          { key: 'purpose', placeholder: '备注（选填）', required: false },
        ],
        submitTemplate: '转账{amount}元[，备注：{purpose}]',
        submitLabel: '确认转账',
      },
      {
        kind: 'compare',
        title: '产品对比',
        compareHeaders: ['维度', '稳利宝', '指数增强'],
        compareRows: [
          { label: '风险', values: ['R2', 'R3'] },
          { label: '期限', values: ['灵活', '12个月'] },
        ],
      },
      {
        kind: 'spec',
        title: '交易确认',
        subtitle: '核对信息后提交',
        fields: [
          { label: '产品名称', value: '稳利宝稳健版' },
          { label: '购买金额', value: '10,000 元' },
          { label: '风险等级', value: 'R2' },
        ],
        actions: [{ label: '确认无误，提交', send: '确认无误，提交' }],
      },
    ],
  };
}

export const SCENE_CASES = [
  { id: 'wealth-consult', name: '理财咨询', message: '推荐一些稳健的理财产品', intent: 'WEALTH_RECOMMEND', displayIntent: '理财推荐', outcome: 'completed' },
  { id: 'wealth-purchase', name: '理财购买', message: '我想买10000块的朝朝盈', intent: 'WEALTH_PURCHASE', displayIntent: 'WEALTH_PURCHASE', outcome: 'completed' },
  { id: 'wealth-interpret', name: '理财产品解读', message: '解读一下朝朝盈这款产品', intent: 'WEALTH_INTERPRET', displayIntent: '理财解读', outcome: 'completed' },
  { id: 'transfer', name: '转账', message: '转账2000给李四', intent: 'TRANSFER', displayIntent: '转账', outcome: 'completed' },
  { id: 'balance', name: '余额查询', message: '我现在卡里还有多少可用余额？', intent: 'BILL_ACCOUNT_QUERY', outcome: 'completed' },
  { id: 'handoff', name: '转人工', message: '转人工客服', intent: 'CHAT', outcome: 'fallback', outcomeReason: 'DEPENDENCY_UNAVAILABLE' },
  { id: 'chitchat', name: '闲聊', message: '你好', intent: 'CHAT', outcome: 'chitchat' },
  { id: 'multi-intent', name: '多意图', message: '查一下账单然后转账给李四', intent: 'ORCHESTRATION', outcome: 'completed' },
];

export function mobileReply(message) {
  if (message.includes('展示全部卡片')) return [allCardsEvent()];
  if (message.includes('展示产品卡')) {
    const event = allCardsEvent();
    return [{ ...event, intent: 'WEALTH_FILTER', cards: event.cards.filter(card => card.kind === 'products') }];
  }
  if (message.includes('天气')) {
    return [{
      type: 'COMPLETE',
      intent: 'CHAT',
      outcome: 'fallback',
      outcomeReason: 'DEPENDENCY_UNAVAILABLE',
      content: '抱歉，天气服务暂未接入。',
    }];
  }
  const scene = SCENE_CASES.find(item => item.message === message);
  if (scene) {
    return [{
      type: 'COMPLETE',
      intent: scene.intent,
      outcome: scene.outcome,
      outcomeReason: scene.outcomeReason,
      content: `场景已处理：${scene.name}`,
    }];
  }
  return [{
    type: 'COMPLETE',
    intent: 'CHAT',
    outcome: 'completed',
    content: `已处理：${message}`,
  }];
}

export async function installMobileRoutes(page, options = {}) {
  const captured = { chat: [], events: [], satisfaction: [] };
  const reply = options.reply || mobileReply;

  await page.route('**/api/bank/chat*', async route => {
    const body = route.request().postDataJSON();
    captured.chat.push(body);
    await route.fulfill({
      status: 200,
      headers: { 'content-type': 'text/event-stream; charset=utf-8' },
      body: sse(reply(String(body?.message || ''), body)),
    });
  });
  await page.route('**/api/v1/public/business-events*', async route => {
    captured.events.push(route.request().postDataJSON());
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 0, message: 'accepted' }),
    });
  });
  await page.route('**/api/v1/public/answer-feedback*', async route => {
    captured.satisfaction.push(route.request().postDataJSON());
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 0, message: 'accepted' }),
    });
  });
  return captured;
}

export function messages(captured) {
  return captured.chat.map(item => String(item?.message || ''));
}
