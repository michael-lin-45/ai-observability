# Jiuwen 平台 AI 洞察冷端诊断补测（2026-10-15）

## 结论

本次在隔离平台副本上完成 3 次“新浏览器上下文且洞察扫描缓存初始为零”的 96 指标、7 Tab 诊断 E2E，功能断言 3/3 通过；其中后两次明确重启了 JVM 与 Vite，首样本复用了刚启动但已跑过一次错误路由的进程，故不把三次都称为完整应用冷启动。它不是正式逐案签收：首个洞察 API 为 7.224–8.057 秒，首屏就绪为 9.326–12.137 秒，七 Tab 完成需 13.048–16.766 秒；现行材料没有批准可用于签收的 AI 洞察时延门槛，故性能仍 OPEN，正式账本维持 164 PASS / 41 NOT_RUN / 24 BLOCKED。

## 环境与边界

- 平台使用 owned acceptance copy，后端 `19490`、Actuator `19492`、Vite `19465`；数据库位于 `tmp/test/jiuwen-next13-20261014/acceptance-copy/data/observability`，`sharedDatabaseTouched=false`。三次均使用新的 Playwright BrowserContext、且首个洞察扫描前`scanCount=0`；后两次重启自有 JVM 和 Vite。首样本在同一刚启动的JVM/Vite上，曾先访问错误的`/obs/insight`并回落Dashboard，但未发生洞察扫描；因此首样本是洞察扫描缓存冷，不标为应用冷启动。H2 历史数据保留，未清库、未改业务事实。
- 指标查询源为 SQL，Metric Redis cache 关闭；测试开始 `scanCount=0`，首个 overview 后为 1，7 Tab 沿用同一 snapshot；用例末尾显式只读快照重建后为 2。它测的是应用进程缓存冷启动，不是物理冷盘，也不是生产 P95。
- 用例读取 96 项目录覆盖和 7 个 Tab；缺数仍按 `WAITING_*`、`NO_DATA`、`STALE` 展示，不把覆盖数量解释成 96 项都有可用业务值。页面和快照响应未触发模型 Provider 请求。
- 用于启动的时间戳构建目录为 `tmp/test/maven-targets/observability-backend/target-20261014-202952`。owned 副本已按记录的 PID、可执行文件和启动时间停止，端口释放，隔离 H2 保留；9090/8765 共享平台未启停。

## 结果

| 样本 | 首个洞察 API 毫秒 | 首屏就绪毫秒 | 七 Tab 完成毫秒 | 热 overview 两次毫秒 | 快照重建毫秒 | 覆盖与状态 |
|---|---:|---:|---:|---:|---:|---|
| `cold-nextpack-1015c-root-base` | 7224 | 9326 | 13048 | 72 / 54 | 4346 | 96 项、7 Tab、通过 |
| `cold-nextpack-1015c-repeat-1` | 8057 | 11907 | 16452 | 102 / 56 | 4546 | 96 项、7 Tab、通过 |
| `cold-nextpack-1015c-repeat-2` | 7930 | 12137 | 16766 | 60 / 59 | 4386 | 96 项、7 Tab、通过 |
| 中位数 | 7930 | 11907 | 16452 | — | 4386 | 3/3 功能通过；性能未签 |

三次洞察扫描缓存冷样本的首个 API、首屏及七 Tab 时长范围均保留，不作硬件/OS 差异归一；其中只有后两次能称为“新 JVM/Vite”样本。快照重建比热读取显著更慢，但本轮没有进一步做 SQL/JVM profiling，不能仅凭时差归因到某个查询或组件。

## 测试运行问题及处理

第一次入口失败是临时 runner 把 `/obs` 路径前缀强加给根路径 Vite 开发服务；`vite.config.js` 默认 `base='/'`，`main.jsx` 的 BrowserRouter basename 随 `BASE_URL`，因此错误路径命中 SPA 通配回落到 `/dashboard`。截图中 AI 洞察菜单已出现；改为根路径后，原 E2E 无需更改且 3/3 通过，没有修改产品代码。

重复采样循环另曾用应用端口 `19490` 探测 Actuator；该副本的管理端口为 `19492`，错误探测受认证返回 401。循环已中止；核对本次确切进程均退出、监听端口释放后，才归档其临时状态文件并改正 runner 探针。该失败不计入 E2E 样本，也不归因于产品启动失败。

## 证据与后续

完整 Playwright JSON 和 `cold-insight.json` 均保存在本地 ignored 目录 `tmp/test/jiuwen-next13-20261014/acceptance-copy/`。三个业务响应摘要的文件 SHA-256 如下（报告保留原始路径与 hash，未将含 96 行 coverage 的临时 JSON 提升入库）：

- `browser-cold-nextpack-1015c-root-base/e2e-jiuwen-insight-cold-R1-a13a4-96-metric-seven-tab-insight-chromium/cold-insight.json`，39,199 bytes，SHA-256 `D560B75708C9D6800A10DE408727C6C239FB64F3DA7D2E50EE050B017F699B5E`。
- `browser-cold-nextpack-1015c-repeat-1/e2e-jiuwen-insight-cold-R1-a13a4-96-metric-seven-tab-insight-chromium/cold-insight.json`，39,325 bytes，SHA-256 `1263E50E1768DB24A4B8D6A52113D5FB0A5D8DA61123450AC2577198A0FA4071`。
- `browser-cold-nextpack-1015c-repeat-2/e2e-jiuwen-insight-cold-R1-a13a4-96-metric-seven-tab-insight-chromium/cold-insight.json`，39,309 bytes，SHA-256 `538EAEF4CBC3C45B2B48434F051619B0C84FF3373244A0C0D2142F2949C14F7D`。

该补测不新增正式用例 ID、不改 164/41/24，也不关闭 OS 冷磁盘性能门。下一步若要把洞察时延转为整改签收，需先定义首个 API、首屏就绪、全 Tab 的分位数和硬件/缓存控制口径，再进行 SQL/JVM 分段 profiling；本报告不自行设阈值或实施未经批准的架构优化。
