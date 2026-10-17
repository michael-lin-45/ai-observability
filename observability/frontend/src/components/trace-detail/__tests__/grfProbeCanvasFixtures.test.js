// GRF-03 / GRF-06 的"布局分流"判定件：把平台**真实返回**的 trace 详情报文喂给前端现行函数
// selectRunCanvas（tvdModel.js:693-712），判 composite / definition / collected，
// 而不是在测试脚本里另写一份规则（另写的那份红了不代表产品错）。
//
// 夹具由 test/observability/grf03_grf06_probe_fixtures.py 按主人 10-17 04:05 裁定灌进自有平台：
// 投递身份用**已登记的载体系统** mobile-bank-jiuwen-java，每条带 obs.probe.marker=grf-probe-1017，
// graph.id 一律 grf-probe- 前缀；抓回来的详情报文提交在 test/observability/fixtures/grf_probe_1017/。
//
// 未证：真实图视图 DOM 与截图（要 8765 前台登录窗口，主人裁定"页面那半等登录"）
// ⇒ GRF-03/06 整行仍是 NOT_RUN，本件只钉住不依赖登录的那半。
import fs from 'node:fs';
import path from 'node:path';
import { describe, test, expect } from 'vitest';
import { selectRunCanvas } from '../tvdModel';

// vitest 的 jsdom 环境会把 import.meta.url 换成 http 形态，fileURLToPath/URL 路线不可靠；
// 夹具在仓内的位置是固定的，从 cwd 往上找目录最稳。
const REL = path.join('test', 'observability', 'fixtures', 'grf_probe_1017');

function fixtureDir() {
  let dir = process.cwd();
  for (let i = 0; i < 6; i += 1) {
    const candidate = path.join(dir, REL);
    if (fs.existsSync(candidate)) return candidate;
    const parent = path.dirname(dir);
    if (parent === dir) break;
    dir = parent;
  }
  throw new Error(`未找到夹具目录 ${REL}（从 ${process.cwd()} 往上找 6 层）：`
    + '先跑 test/observability/grf03_grf06_probe_fixtures.py');
}

const DIR = fixtureDir();

function load(name) {
  const file = path.join(DIR, `${name}.json`);
  if (!fs.existsSync(file)) {
    throw new Error(`缺夹具报文 ${file}：先跑 `
      + 'test/observability/grf03_grf06_probe_fixtures.py（合成夹具，带 grf-probe-1017 标记）');
  }
  return JSON.parse(fs.readFileSync(file, 'utf8'));
}

const isRun = (s) => ['GRAPH_RUN', 'GRAPH'].includes(
  String(s.spanKind || s.attributes?.['ai.span.kind'] || '').toUpperCase());

describe('GRF-03 顶层 GRAPH_RUN 数决定运行视图分流（真实平台报文）', () => {
  test('单顶层 GRAPH_RUN 走内联定义，不升成复合布局', () => {
    const detail = load('grf03-single-run');
    expect(detail.collectedSpans.filter(isRun)).toHaveLength(1);
    expect(selectRunCanvas(detail)).toBe('definition');
  });

  test('两个顶层 GRAPH_RUN 才保持复合布局', () => {
    const detail = load('grf03-composite-runs');
    expect(detail.collectedSpans.filter(isRun)).toHaveLength(2);
    expect(selectRunCanvas(detail)).toBe('composite');
  });

  test('差分：1 与 2 两种夹具的判定结论不得互相迁移', () => {
    expect(selectRunCanvas(load('grf03-single-run')))
      .not.toBe(selectRunCanvas(load('grf03-composite-runs')));
  });

  test('变异控制：把一个顶层 GRAPH_RUN 降级成 AGENT，判定必须退出 composite', () => {
    const detail = load('grf03-composite-runs');
    expect(selectRunCanvas(detail)).toBe('composite');
    const runs = detail.collectedSpans.filter(isRun);
    expect(runs.length).toBeGreaterThanOrEqual(2);
    const victim = detail.collectedSpans.find((s) => s.spanId === runs[1].spanId);
    victim.spanKind = 'AGENT';
    if (victim.attributes) victim.attributes['ai.span.kind'] = 'AGENT';
    expect(selectRunCanvas(detail)).not.toBe('composite');
  });
});

describe('GRF-06 非法定义被跳过，采集调用仍可见（真实平台报文）', () => {
  test('正控制：合法定义能按详情接口回读并进定义分支', () => {
    const detail = load('grf06-valid-definition');
    expect(detail.graphDefinition).toBeTruthy();
    expect(JSON.parse(detail.graphDefinition).nodes).toHaveLength(4);
    expect(selectRunCanvas(detail)).toBe('definition');
  });

  test('负例：半截 JSON 不当定义回读，视图退回已采集调用', () => {
    const detail = load('grf06-malformed-definition');
    expect(detail.graphDefinition).toBeFalsy();
    expect(selectRunCanvas(detail)).toBe('collected');
    // 「采集调用仍可见」：定义被跳过不能连带把 span 也变没了
    expect(detail.collectedSpans.length).toBeGreaterThanOrEqual(2);
    expect(detail.collectedSpans.filter(isRun).length).toBe(1);
  });
});
