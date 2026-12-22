# ai-observability

默认开发分支为 `develop`，`main` 保留稳定版本。从最新的 `develop` 创建功能分支，完成验证后向本仓 `develop` 提交 PR。配套仓为 [service-app-demo](https://github.com/michael-lin-45/service-app-demo)。跨仓改动请互链 PR 并注明验证过的两端提交。原 Demo 和 UI 仓仅供历史参考与回退。

可观测平台、通用适配器、指标治理和联合验证。平台可独立运行，默认不依赖银行工作树。使用 JDK 17、Maven、Node 与 Python 3.11+。缓存、数据目录和凭据按执行器隔离。

- 从[现行口径索引](docs/specs/observability/design/00-现行口径与作废条款索引-0922.md)进入设计。[实施计划](docs/plans/2026-12-17-可观测平台与手机银行Demo拆分整改实施计划与交接说明.md)记录拆分与回退边界。
- 首次安装请看 [Demo 登录和采集配置](observability/deploy/README.md#首次安装的-demo)。默认用户名为 `admin`，密码由部署者设置。已有实例沿用原账号。
- [后端](observability/backend/pom.xml)、[前端](observability/frontend/package.json)、[部署入口](observability/deploy/build-obs-bundle.ps1)。
- 运行 `python scripts/split/contract.py platform` 和 `python test/split/suite.py check`。参考[独立构建和联合验证](scripts/split/README.md)及[原案索引](test/split/cases.tsv)。
- 本仓 main 由主仓 6d06481 过滤而来。应用仓 service-app-demo 的版本与摘要必须显式提供。历史判据与原件保留在原仓，旧路径按冻结提交解释。
