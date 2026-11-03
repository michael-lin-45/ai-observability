# P06 自有构建（1103）

状态：打包记录。不修改 `00`、`79` 或正式账本。本单元不启动进程。

## 1. 独立单元

| 项 | 内容 |
| --- | --- |
| 问题 ID | P06-OWN-BUILD-1103 |
| 责任层 | 本提交的观测后端与余额 agent 制品。不改业务协议 |
| 当前源 | W `9f6f3c515d2409507f837261abdea2f4ecece69c`。`observability` 与 `demo` 相对 `0d3b5f9` 无差异 |
| 可失败判据 | 构建退出码非 0，或 jar 写进 upstream，或写入默认 M2、旧闭包，则本单元失败 |
| 直接回归 | 两次 Maven package，跳过测试。不跑启动器 |
| 原生准出 | NOT_RUN |
| 停止点 | jar 的 SHA 写入报告后停止。不启栈 |

输出在 `D:/GitHub/closures/r37-closure70-1103-cache/builds/9f6f3c5/`。Maven 本地仓库是同缓存下的新目录。依赖从既有 file 仓库读取。central 被指到空目录，避免访问公网。

## 2. 结果

观测后端 `package -DskipTests` 退出码 0，日志有 BUILD SUCCESS。jar 不在仓库 `target` 里。

余额 agent 先在 `bank-acceptance-demo-common` 失败：BouncyCastle 版本范围在 file 仓库里没有 `maven-metadata.xml`。没有改旧闭包。随后只在本缓存新建 `range-metadata`，放入已有的 `bcprov-jdk18on` 1.81.1 与 `bcutil-jdk18on` 1.81，并写了只含这些版本的 metadata。重试退出码 0。

upstream 里原来的 balance jar SHA256 仍是 `834BD86BEE2E782ADA8CE6DFB938307C07BC251CC6FDDA90F6766F86B4CBC65E`，与冻结核对时相同。

## 3. 还不能启动

这两份 jar 只是运行集合的一部分。collector 可执行文件仍是未绑定本提交的磁盘文件。没有自有 H2，也没有在空闲端口上的平台进程。9090、8765、8080、5173、4317、4318 的既有监听没有动。测试被 `-DskipTests` 跳过，不能把打包成功写成测试通过。
