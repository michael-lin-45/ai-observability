# Studio 轨 A：手动安装与接力（1005启动，1006复验）

只装依赖运行环境，不运行 Studio 前端，不启动真实银行服务、不改系统安全策略。源代码/数据库由 Codex 的独立运行器按 HEAD 与已审查补丁另建；不把这个依赖目录当生产部署。

## 1. 用户执行

**1006当前状态：** 用户已按 pip 路径启动完整安装，安装成功并完成复验；现在不需要再次安装。锁定环境位于 `tmp/test/studio-pip-20261005/backend/.venv`，pip check无依赖冲突，SDK/pytest/coverage版本与coverage启动器均通过。完整结论和证据索引见 `Studio轨A完整依赖与原生后端复验报告-1006.md`。以下1005记录保留为安装过程历史与复跑方法。

1005反馈补正：用户在普通终端也于 coverage7.8.0 安装时遇到 `uv-trampoline-2192.exe` 的 PE资源更新拒绝，排除“只换终端即可解决”的假设。Codex在另一个独立 venv 通过 pip 实装相同 coverage7.8.0，安装 exit0 且 coverage.exe 正常运行；这只证明该安装路径可行，不能推断具体安全软件或整套环境已完成。

优先使用新增的 pip 路径（与旧 uv 失败目录分开；同目录禁止同时运行两个安装进程）：

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File .\scripts\observability\install-studio-track-a-runtime.ps1 -Installer Pip
```

该路径从固定 uv.lock 导出带哈希的完整依赖（保留dev组，仅省略Studio项目自身），由独立 Python 的 `pip --isolated install --require-hashes` 安装，不使用 `uv pip install`；uv只负责导出。目录为 `tmp/test/studio-pip-20261005/backend`，每次日志为该目录的 `pip-install-时间戳.log`，启动时显示具体路径；没有即时终端输出时可在另一终端用 `Get-Content <日志路径> -Tail 20 -Wait` 观察，不要启动第二个安装器。版本不升级，旧 venv、uv失败目录及数据库不覆盖。通过必须同时看到 `pip install exit: 0`、pip check 无冲突、openjiuwen0.1.10、pytest/coverage版本及 READY_FOR_CODEX。哈希模式要求锁定版本和依赖均有校验，见 [pip官方说明](https://pip.pypa.io/en/stable/topics/secure-installs/)；导出用途见 [uv官方说明](https://docs.astral.sh/uv/concepts/projects/export/)。

1005首次完整pip预跑停在下载阶段：为交给用户普通终端执行，核实并只停止自有pip进程，退出为-1（主动停止，不是新PE报错）。下载缓存、原始pip-install.log与uv失败install.log均保留。该历史状态已被1006完整安装及复验替代。

以下原 uv 路径保留历史/复现，不推荐重复执行来解决当前PE错误：

在本机普通 PowerShell（Codex 外）执行：

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File .\scripts\observability\install-studio-track-a-runtime.ps1
```

脚本使用已有 Python3.12.13 只作为创建新 venv 的解释器；不修改旧 venv。在 `tmp/test/studio-manual-20261005/backend` 装锁定依赖及 dev 测试依赖（包括 pytest），SDK 必须保持0.1.10。使用 `--frozen --no-install-project`：安装锁中依赖，不安装 Studio editable 项目；实际后端从独立源码通过 PYTHONPATH 运行。`--link-mode copy` 只改变缓存复制方式，**不是 PE 权限错误的保证修复**。

原uv路径的通过判据是：`uv sync exit: 0`、pip check 无冲突、`openjiuwen=0.1.10`、pytest版本、`READY_FOR_CODEX`。脚本检查 pyproject/lock SHA256，防止装错版本；不需要激活环境。

如果仍报 `Failed to update Windows PE resources / Access is denied`，保留 `install.log`，给 Codex 最后一段错误即可；不要关闭安全软件、扩大目录授权、以管理员批量重装或删除旧环境。本轮已经复现“跳过项目构建仍在 pypdfium2 依赖启动器安装失败”，因此不能保证换一个终端就能解除。

## 2. Codex 接力

1006接力已完成：新环境检查实际SDK和依赖；本仓Studio回归31/31、上游PatternValidator 21/21、Native Converter 17/17分别通过。原始后端run18为PARTIAL_PROBE_PASS，不是SP-A–H全项通过。重跑时需给pytest设置run18归档backend作为PYTHONPATH，并显式设置隔离SQLite/Chroma配置；直接pytest缺少源码路径或DB_TYPE会在收集阶段失败。

原始Studio后端已在新库运行run18：严格导入/读回ID、双分支、HTTP503/超时/错误URL及evaluation回链已实际验证；评测结果1/1 passed并唯一命中同一源workflow_execution.trace_id。SSE断连/错误输出、资源与完整schema fingerprint仍待补，不重做Swarm已通过矩阵。

安装成功只解除依赖前置，不代表 SP-A–H 全通过，也不代表 Studio 生产身份、mode=1、query/UI 已接线。仍按 R05 与 R06 分账。

## 3. 当前证据与源码补丁

历史证据：run9双分支成功但503摘要缺码；run10修复前timeout=1s丢失导致2s仍成功；run6/run7与uv-dependencies-only保留安装失败证据。上段“待新运行复验”现已由run18替代：超时传播、503错误摘要和坏URL失败均在新库真实运行中验证，完整结果见复验报告。

上游叠加文件（固定HEAD加10个明确审核的tracked工作树文件，未提交）：

- `converter_native.py`：IF/HTTP typed-ref改写与常量JSON保护。
- `test_converter_native.py`：仅修订过时输入夹具和稳定错误断言。
- `http_request_comp.py`：SDK0.1.10文本解码、非成功HTTP异常策略、timeout秒/毫秒传播。
- `workflow_execution_repository.py`：保留已有错误结构的摘要语义。
- `evaluation.py`：成功创建评测时补齐evaluation_id，不为失败伪造ID。
- `pattern_validator.py` 与其tests：识别合法ROUTING枚举和原生/转换后Trace形态。
- `message.py`、`utils.py`：TraceResponse转换保留component_type与trace_id。
- `evaluation_harness.py`：结果优先采用源执行trace_id，维持真实DB关联。

详见 `docs/plans/jiuwen-resume-20261004/studio-track-a-design.md` 与 `Studio轨A完整依赖与原生后端复验报告-1006.md`。上游基线为ba3826e6ecc365275f390f07e21a91bc3844a39d，SHA256与run18运行清单一并保留；不得把叠加后的源码称为clean HEAD。
