# Jiuwen profile 文件生命周期补验收（2026-10-12）

本包完成：专项2/2、默认fresh全量1156/1156（205 XML、0F0E0skip、6:53、exit0），608输入树指纹守恒。仅TC-MAPE-08、TC-MAPV-07两原案新签，正式106 PASS/99 NOT_RUN/24 BLOCKED（OJ30/49/15、T076/50/9）；123未签=70本地+13本地依赖+22Studio生产后续+18外门。原92本地共关闭22，不称整个A3或整体验收完成。设计/测试合同见 [执行件](../../plans/jiuwen-resume-20261004/profile-snapshot-1012.md)。未部署或改共享历史库，不签96双跑、原生UI、性能或最终独立审核。

## 1. 环境与证据边界

dev-jiuwen原地，所有原dirty保留；不启停共享栈，不接触恢复历史库，不升级SDK。生产SemanticMappingRepository真实构造器加载临时classpath实际YAML，测试专用ClassLoader只隔离资源枚举，不替换生产类。生产parser、可信系统登记、catalog、MetricIngestPort和拒收持久化均真实；Redis recent-list外部副作用隔离。不把本包称HTTP入口/浏览器/Redis摘要验证。

`@TempDir`只复制legacy及实际openjiuwen profile；文件修改/删除仅限测试所有目录。H2 URL前缀强断言为profile-snapshot后才清本库事实；不执行共享文件删除、历史迁移或权限放宽。

## 2. 原案及独立断言

| 原案 | 行为与正反控制 | 专项结果 |
|---|---|---|
| TC-MAPE-08 | 同一来源jiuwenclaw.request.count=7，实际profile存在时SQL为REL-016/ai.agent.http.request.count；删除实际文件后重新加载和摄入，无事实、持久UNMAPPED=1；规范名USG-003仍可入库 | PASS；专项及fresh全量 |
| TC-MAPV-07 | 实际文件把该来源合法改映射为USG-003；同一运行repository/parser仍入REL-016=7，新启动repository/parser入USG-003=7；修改窗口实际日志无reload路径，文件SHA确有变化 | PASS；专项及fresh全量 |

新期望是固定字面量，不调用生产resolver生成oracle。新构造器读到修改是正控制，排除“测试文件从未被加载”的假绿；删除后规范名正控制排除“所有摄入都失效”的假绿。日志仅证明本次修改/摄入窗口，不能外推无限运行期监控。

Ruling: 原案“删除后重跑”按新启动快照执行；运行期改文件则保同一旧快照。并未整应用重启，所以不代运行栈生命周期/原生UI验收；这是本包可独立复跑的资源加载及摄入合同。

## 3. 实际跑测

1. run1：默认fresh target064219，2例0F/2E、exit1、1:44。夹具漏bootstrap用户名，安全启动保护正常拒绝，未执行目标行为，不是生产RED。保留失败日志。
2. run2：默认fresh两方法2/2、0F0E0skip，XML54.19s、Maven2:33、exit0。仅补测试用户名，无生产改动，属于既有行为首绿补覆盖。
3. full1：默认fresh target20261012-064844，1156/1156、205 XML、0F0E0skip、BUILD SUCCESS、6:53、exit0。本专项2/2、XML2.613s。608输入树SHA 7267e2198342dce089b983383c0c4a009f5f85c1db5658c9fd455708b0e198b2 前后相同；Java生产代码本包零改动。

```powershell
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=MetricProfileSnapshotAcceptanceTest' '-Dtask1.evidenceRun=profile-run2' test
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtask1.evidenceRun=profile-full1' test
```

原件位于tmp/test/jiuwen-profile-snapshot-20261012。[精选manifest](evidence/jiuwen-profile-snapshot-20261012/manifest.json)关联两份full1逐阶段SQL及原件；[安全全量摘要](evidence/jiuwen-profile-snapshot-20261012/fresh-full-summary.json)保源、log、XML指纹和方法结果。JSON精选统一UTF-8 LF及末尾换行，因此分别登记原件SHA与精选SHA，解析内容逐项相等，不能混称逐字节相同。完整JUnit XML留原件，不提升含认证properties的文件。阶段“全量待/未签”在计划/旧记录中保留，不代表当前状态。

末次终核：账本守卫10/10、remaining10/10、四账本check、表格真缺陷0、diff-check0。baseline/after恰仅两原案关闭、其他剩余判定不变，229总数守恒；矩阵source_line按最新测试件生成。608源树、六关键源、full log及专项XML SHA实核，2份精选/原件JSON内容和各自SHA全部相符，认证字段扫描无命中。作者核签不是最终整包独立审核。

## 4. 96双跑核定与遗留

目录源src/main/resources/observability/metric-catalog-v1.yaml实测96项：AVAILABLE44、WAITING_EXTERNAL35、WAITING_SOURCE17；DERIVED56、COUNTER15、TIMER14、GAUGE1、DISTRIBUTION_SUMMARY10。按原始instrument且非WAITING筛出22候选，尚未等同22项已双跑；74项不能造数/填零或双空判数值相等。

独立旧路径完整源：git 92afed9b6daaec0125d6feb202be998b8a51e0fd 的OtlpParserService，999行，SHA d2b0435f5b177a967be845b86009ff1503022110ef53c8748d20cadc14ae1eb9。下一包应实际执行历史完整解析器和当前legacy路径，同固定样本、同目录与存储合同，逐96行CSV区分可比/无源/派生；没有独立旧输出前TC-MAPE-01继续NOT_RUN。不能拿当前profile输出拷一列作“旧值”。本包不替代性能、Collector、原生UI或最终独立审核。
