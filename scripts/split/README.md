# 独立交付与联合测试

两份工作目录都从提交导出，不带 Git 元数据。用 PowerShell 7 从仓根执行。目录必须不存在。生产流水线应把两次导出分发到独立执行器，各自挂载工具、只读第三方依赖源和私有可写缓存；禁止挂载原工作树或另一端源码。仅联合任务同时接收两份输入。

交付归属按提交内的路径判定。数据库、Python 缓存与字节码、本地 application-local 配置变体均排除。仅保留明确命名的 application-local.example.yml 或 .yaml 模板。实际部署使用受控配置与独立演示种子。该检查不扫描或清理 Git 历史。

```powershell
$revision = git rev-parse HEAD
python scripts/split/delivery.py inventory all ownership.tsv --ref $revision
python scripts/split/delivery.py export platform D:/build/platform --ref $revision
python scripts/split/delivery.py export bank D:/build/bank --ref $revision
# 导出时记录各自打印的 SHA256，经受控渠道提供给联合执行器。以下变量均为外部输入。
python scripts/split/joint.py --platform D:/build/platform --platform-source $platformSource --platform-ref $platformCommit --platform-version $platformVersion --platform-sha256 $platformDigest --bank D:/build/bank --bank-source $appSource --bank-ref $appCommit --bank-version $appVersion --bank-sha256 $appDigest --mall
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

## WP-10.2 测试导航

先从集成树执行 `python test/split/suite.py check`，在 [原案索引](../../test/split/cases.tsv) 查原编号。新增长期测试须登记到 [P](../../test/split/P.json)、[A](../../test/split/A.json) 或 [J](../../test/split/J.json)。新增临时输出仅进 tmp/test。索引中的 J 商城命令须补齐上方全部来源参数。另运行 `python test/split/suite.py run J-delivery` 对照两份临时 Git 夹具验证交付规则。

导出增加 `--source <Git根> --ref <完整提交> --version <发行版本>`，默认值分别是本树、HEAD 和解析出的提交。格式 2 不接收旧格式清单。两份导出必须干净，先验后建。J 必传两个来源，当前过渡期可显式传同树。每侧的版本和清单摘要由受控发布记录给出，不能从待验目录反推。另可重复传入 `--platform-artifact 文件 SHA256` 和 `--bank-artifact 文件 SHA256` 校验冻结包，不传时只验证源码交付包。发布仍需原冻结及加载门。

使用 Python 3.11+ 的独立环境，安装 pytest、PyYAML 及适用 requirements.lock。平台使用 adapters/langchain-py 和 adapters/dify-db-exporter 两锁，应用使用 demo/credit-mall-langchain 的锁，联合环境需要全部。单端在各自导出根使用对应的两条命令，禁止挂载另一端。J 加 --mall 同时运行两套兼容检查。商城套件空收集、依赖缺失或跳过均不能通过。

```powershell
python test/split/suite.py run P-langchain
python test/split/suite.py run P-dify
python test/split/suite.py run A-langchain
python test/split/suite.py run A-dify
```

失效或历史证据不作启动入口。详见[四框架矩阵与交接](../../docs/tests/observability/WP-10.2-边界回归与交接-1221.md)。

### Java 与历史回顾

[Java 子检查](../../test/split/java.tsv)记录实际模块、选择器及缺失判据。命令在对应源码导出根执行，$settings 与 $repo 分别指向本轮配置和私有缓存。Jiuwen 反应堆的非目标上游模块可无指定测试，必须另核 workflow-bank 的 WorkflowTraceSenderJournalTest XML，至少两项且失败、错误、跳过均为零。J-spring 必须执行完整 platform-contract。RUN-008 的目录逻辑名固定，引用只映射至 demo/shared/bank-products 下的 RagPipeline.java。

原仓受控回顾使用 `python test/split/suite.py run J-history`。原仓历史不是 P、A 或商城 J 的运行输入。复算清单见[审查说明](../../docs/reviews/spl-wp10-2/README.md)。

### WP-10.3 原仓回顾与提取用例

先查[历史处置表](../../docs/reviews/spl-wp10-3/decisions.tsv)。按文件路径或 ZIP 成员查 ID，再按 ID 查[方法](../../docs/reviews/spl-wp10-3/methods.tsv)和[批次](../../docs/reviews/spl-wp10-3/locks.tsv)。只运行现役入口，禁止直接执行证据目录和归档中的程序。H01-L2 由平台洞察维护，P-run005 由平台指标维护，J-history 由联合 CI 维护。

```powershell
python -B -X utf8 test/split/suite.py check
python -B -X utf8 test/split/suite.py run J-history
python -B -X utf8 test/split/history_review.py
node test/observability/ai-insight-closure/t13v2-lib.selftest.mjs
python -B -X utf8 test/observability/ai-insight-closure/leg_aggregator.py selftest
```

J-history 需要原仓 Git 对象、冻结数据、Python 3.11+ 和 pytest。H01-L2 使用 Node 及可执行 python，核日志碰撞、错服务和等计数错身份。P-run005 的 Maven 选择器见 [Java 索引](../../test/split/java.tsv)。完整命令、前置输入及已知失败见[验证记录](../../docs/tests/observability/WP-10.3-历史程序判据与原件复核.md)。复算当前清单必须显式传入 `--ref HEAD` 和未占用输出路径。

历史 XML 审计只读原仓已跟踪的 TEST-*.xml 和压缩包内同类成员。退出 0 表示异常集合与登记一致。H41、H52 原失败和修复后完整尝试分别核对，不能跨批选取单类通过结果。
