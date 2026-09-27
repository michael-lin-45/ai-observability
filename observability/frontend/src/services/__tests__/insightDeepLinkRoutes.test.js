import { readFileSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, test } from 'vitest';

/**
 * 跨端契约守卫：**后端发出的下钻链接，必须落在前端真实存在的路由上**（I-56 回归）。
 *
 * 为什么需要一条"读源码"的用例：
 *  - 后端用例只能证明自己不再发 `/metrics?…`，但它**不知道前端有哪些路由**；
 *  - 前端用例只能证明自己渲染了 `links`，但**不知道后端会发什么**；
 *  - 于是 `/metrics?metricId=…` 这条死链能同时躲过两侧的测试而活到今天
 *    （更糟的是前端当时根本没渲染 `links`，连"点一下"的机会都没有）。
 *
 * 本条用例把两个工件拉到一起：从后端源码里抽出**所有**会被下发的 href，
 * 逐一比对统一 route manifest 里的路径。任何一侧单方面改路由/改链接都会红。
 *
 * ★ 断言里显式先证明"两份工件都真的被读到了"，否则路径写错会让本守卫退化成恒绿。
 */
const REPO_ROOT = path.resolve(process.cwd(), '..', '..');
const BACKEND_SERVICE = path.join(
  REPO_ROOT,
  'observability/backend/src/main/java/com/observability/insight/InsightSnapshotService.java',
);
const ROUTE_MANIFEST = path.join(REPO_ROOT, 'observability/frontend/src/security/routeManifest.jsx');

function readOrFail(file) {
  try {
    return readFileSync(file, 'utf8');
  } catch (error) {
    throw new Error(`本守卫要求能读到工件，但读取失败：${file}（${error.message}）`);
  }
}

/** 抽出后端 `linksOf` 里 `href` 的路径模板，如 `/catalog?metricId=` + row.metricId() */
function backendLinkPaths() {
  const source = readOrFail(BACKEND_SERVICE);
  const start = source.indexOf('linksOf(InsightMetricCoverage row)');
  expect(start, '后端 InsightSnapshotService 里找不到 linksOf —— 契约已换实现，本守卫需同步').toBeGreaterThan(-1);
  // 只截取 linksOf 方法体，避免把文件里其它地方的字符串也算进来
  const body = source.slice(start, source.indexOf('\n    }', start));
  const hrefs = [...body.matchAll(/put\("href",\s*"([^"]+)"/g)].map((match) => match[1]);
  expect(hrefs.length, 'linksOf 里一个 href 都没抽到 —— 抽取规则与实现不符').toBeGreaterThan(0);
  return hrefs;
}

function frontendRoutes() {
  const source = readOrFail(ROUTE_MANIFEST);
  const routes = [...source.matchAll(/path:\s*'([^']+)'/g)].map((match) => match[1]);
  expect(routes.length, '统一 route manifest 里一个 path 都没抽到 —— 抽取规则与实现不符').toBeGreaterThan(0);
  return routes;
}

describe('受治理结论的下钻链接 × 前端路由表', () => {
  test('后端发出的每个下钻链接都指向真实存在的路由（死链回归）', () => {
    const routes = frontendRoutes();
    const hrefs = backendLinkPaths();

    hrefs.forEach((href) => {
      const basePath = href.split('?')[0];
      expect(routes, `后端发出 ${href}，但前端路由表里没有 ${basePath}`).toContain(basePath);
    });
  });

  test('指标实时监控必须是深链的可达目标，且它真的解析 metricId', () => {
    const routes = frontendRoutes();
    expect(routes).toContain('/catalog');

    // 只有路由还不够：目标页必须真的**用**这个参数，否则仍然等于死链
    const page = readOrFail(
      path.join(REPO_ROOT, 'observability/frontend/src/pages/MetricsMonitorPage.jsx'),
    );
    expect(page).toContain("URLSearchParams(window.location.search).get('metricId')");
  });

  test('负向：曾经那条不存在的 `/metrics` 前缀不得再出现在任何下钻链接里', () => {
    const hrefs = backendLinkPaths();
    hrefs.forEach((href) => {
      expect(href.startsWith('/metrics?')).toBe(false);
    });
  });
});
