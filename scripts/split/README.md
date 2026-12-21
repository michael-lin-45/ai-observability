# WP-8 单仓独立交付

两份工作目录都从提交导出，不带 Git 元数据。用 PowerShell 7 从仓根执行。目录必须不存在。生产流水线应把两次导出分发到独立执行器，各自挂载工具、只读第三方依赖源和私有可写缓存；禁止挂载原工作树或另一端源码。仅联合任务同时接收两份输入。

交付归属按提交内的路径判定。数据库、Python 缓存与字节码、本地 application-local 配置变体均排除。仅保留明确命名的 application-local.example.yml 或 .yaml 模板。实际部署使用受控配置与独立演示种子。该检查不扫描或清理 Git 历史。

```powershell
$revision = git rev-parse HEAD
python scripts/split/delivery.py inventory all ownership.tsv --ref $revision
python scripts/split/delivery.py export platform D:/build/platform --ref $revision
python scripts/split/delivery.py export bank D:/build/bank --ref $revision
python scripts/split/joint.py --platform D:/build/platform --platform-ref $revision --bank D:/build/bank --bank-ref $revision
python test/observability/spl_wp8_contract.py
```

清单记录每个受控文件的 SHA-256。先在空目录导出，再验签收输入，最后才允许构建生成未跟踪输出。联合脚本从指定提交复核清单完整性及文件内容。交付目录内的清单不是外部信任根。分类规则随集成仓维护。变更归属时同步升级清单生成器。路径保留 demo 和 observability 前缀。

## 平台任务

在平台目录执行 `python scripts/split/contract.py platform`，在 `observability/backend` 使用独立 Maven 缓存执行 `mvn clean package`，在 `observability/frontend` 用专属 npm 缓存执行 `npm ci` 与 `npm run test -- --maxWorkers=2 --minWorkers=1`。在平台根执行以下打包命令。离线工具目录包含指定版本的 Collector 和 Prometheus 归档。测试环境用空 H2、关闭 Demo 种子，按受控方式提供管理员和采集配置，不启用 StartAgent。

```powershell
pwsh -File observability/deploy/build-obs-bundle.ps1 -SkipJavaBuild -OfflineBinsDirectory $bins -OutputRoot $output
```

## 银行任务

先执行 `python scripts/split/contract.py bank`。按 `demo/mobile-bank-jiuwen-java/adapter/owned-sdk/wp7` 的锁和补丁，在专属 Maven 缓存构建 SDK。第三方源不提供旧银行包。以下变量使用绝对路径，工作目录为银行导出根。用新的输出目录，保留 SDK 回执。Windows 需提供测试 Redis 可执行文件。模型密钥从运行期受控配置注入，禁止放入包内。

```powershell
$adapter = 'demo/mobile-bank-jiuwen-java/adapter'
$spring = 'demo/mobile-bank-spring-ai'
python -X utf8 scripts/wealth/db/init_db.py --output "$inputs/accounts.sqlite"
python -X utf8 scripts/wealth/seed_demo_product_catalog_candidate.py --source-db "$inputs/accounts.sqlite" --candidate-db "$inputs/catalog.sqlite"
mvn "-Dmaven.repo.local=$repo" -f "$spring/mobile-bank-memory-starter/pom.xml" clean install
mvn "-Dmaven.repo.local=$repo" -f "$spring/pom.xml" "-Dshared.catalog.candidate.path=$inputs/catalog.sqlite" clean package
mvn "-Dmaven.repo.local=$repo" -f "$adapter/pom.xml" "-Dfeat037.redis.executable=$redis" clean package
npm --prefix demo/mobile-bank-ui ci
npm --prefix demo/mobile-bank-ui run test
pwsh -File scripts/deploy/demo-mobile-bank/build-bank-demo-bundle.ps1 -SkipJavaBuild -JiuwenMavenRepo $repo -OtelJavaAgent $agent -OutputRoot $output
```

未传 AccountSeedDb 时，打包脚本在输出目录重建账户和产品目录。显式输入仅允许已审核的演示种子。按[三种安装模式](../deploy/demo-mobile-bank/README.md)选择 `-Mode spring|jiuwen|dual`。含 Spring 时由部署任务提供 Java Agent，核对制品摘要。Spring 与 Workflow 的 POM 直接编译银行自己的 `demo/shared/native-turn-cohort` 和 `demo/shared/bank-products`。两者不依赖私有公共 JAR。

## 联合契约任务

在联合执行器先运行 joint.py 并固定两端提交，再在银行导出根执行下列命令。上游版本更新先刷新平台定义、工作簿证据和兼容矩阵，再由根目录的 `python scripts/split/contract.py print-release` 生成待评审的锁。经评审同步两份锁和银行 YAML，明确调整支持版本。禁止自动接受不兼容版本。

```powershell
$env:OBS_CONTRACT_ROOT = 'D:/build/platform'
$env:BANK_UI_REPO = (Resolve-Path demo/mobile-bank-ui).Path
mvn "-Dmaven.repo.local=$repo" -f demo/mobile-bank-spring-ai/pom.xml -Pplatform-contract test
```

| 范围 | 保留的检查 |
| --- | --- |
| 银行默认测试 | BankContractPinTest 核锁和摘要，MetricCatalogContractTest 检查 99 项、本地 schema、标签、单位和桶，SpringWealthAccountSourceBindingTest 检查购买脚本 |
| 联合生成和证据 | MetricCatalogGeneratorParityTest、MetricCatalogGeneratorEvidenceValidationTest、MetricImplementationEvidenceContractTest、MetricWorkbookFormulaContractTest |
| 联合规则和配置 | PrometheusGovernedMetricRuleContractTest、ObservabilityStackScriptContractTest、MetricCatalogContractTest 的外部规则和工作簿方法、ObservabilityConfigurationTest 的采集器方法 |
| 平台 | 平台原有后端及前端测试、工作簿摘要、契约发布文件和版本一致性 |

联合任务缺失平台根、工作簿或源码证据即失败。单端测试不探查上级工作树。部署和回退必须按各自制品清单核对真实加载的 JAR、静态文件、规则、身份权限及事件回读。
