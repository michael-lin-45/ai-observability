# P06 采集启动器：测试方案与用例（1103）

对应设计：`docs/specs/observability/Jiuwen-Java高码-P06采集启动器-开发设计-1103.md`。

## 1. 执行

```powershell
pwsh -NoProfile -File test/observability/p06_span_layer_launch_test.ps1
```

工作目录是 W 根。输出在 `D:/GitHub/closures/r37-closure70-1103-cache/p06-launch-1103/` 下的新建时间戳目录。已有目录不复用、不删除。

退出码 0 表示下表断言都成立。合同返回 RED 是负控的预期，测试把这种情况记为通过。合同返回 PASS 而用例要求 RED，则测试失败。

## 2. 用例

| ID | 操作 | 可失败判据 |
| --- | --- | --- |
| P06-LAUNCH-01 | 缺少 collector 可执行文件，以及另一次空 token | 两次都是 `missing-input`，run 路径不创建 |
| P06-LAUNCH-02 | 配置文本去掉固定监听地址 | `collector-config-unexpected`，不创建 run 路径 |
| P06-LAUNCH-03 | export 端口等于 19319 | `port-collision`，不创建 run 路径 |
| P06-LAUNCH-04 | 子进程占用 export 端口 | `port-occupied`，该子进程仍在，run 路径不创建 |
| P06-LAUNCH-05 | run 路径已有 `keep.txt`，且四个端口空闲 | `path-exists`，`keep.txt` 哈希不变。若 19319 或 19321 已被占用，则结果必须是 `port-occupied`，哈希仍不变，本条记 BLOCKED 而不是改写成通过 |
| P06-LAUNCH-06 | 四个端口空闲时用睡眠进程替换三条启动 | `ok`，ownership 有三条且不含测试 token，外来监听仍在。端口被占则本条 BLOCKED |
| P06-LAUNCH-07 | 默认启动路径指向忽略参数并立刻退出的 cmd | `startup-failed`，调用方环境里不再有测试 token，marker 保留 |
| P06-LAUNCH-08 | 读启动器源码 | 没有 `Remove-Item`、`taskkill`、`Get-NetTCPConnection`、`Stop-Process` |
| P06-LAUNCH-09 | 直接执行启动器文件 | 退出码 2 |
| P06-LAUNCH-10 | 用只读 jar 编译并执行 `--selftest` | 编译和 selftest 退出码都是 0。class 只写在新缓存。jar 不复制 |

P06-LAUNCH-05 与 06 依赖本机 19319 和 19321 空闲。测试先只读查询。查询不到占用者才要求严格原因。占用者不是本测试启动的进程，不停止。

## 3. 不跑

资源合同八条不重跑。Python 对账、手工栈、真实 otelcol、平台和正式案不跑。selftest 通过不能代替四层原件。
