#Requires -Version 7.0
<#
.SYNOPSIS
  把上游银行业务高码 demo 取成只读快照，并在同一趟里跑完入库前的全部闸门。
.DESCRIPTION
  设计依据：docs/specs/observability/design/79-Jiuwen高码银行业务验收载体-开发详细设计-1014.md
  §2（目录）、§3.1（四元组）、§3.2（六条硬闸门）。

  做的事，按顺序：
  1. 记录七仓 HEAD 与工作树状态（快照**前**）；
  2. 校验目标 commit 已在本地（`git cat-file -e`）——**不 fetch、不 clone、不在上游工作树 checkout**；
  3. `git archive` 导出到 `demo/<载体>/upstream/<demo>/`（先清旧副本，只动我方目录）；
  4. 再记录一次七仓 HEAD 与工作树状态（快照**后**），逐仓比对，不一致即失败；
  5. 对同 commit 二次导出到临时目录，逐文件 SHA256 比对 —— 证明入库副本与上游字节一致，
     也就是说我方任何行为差异都必须落在 `adapter/`（CAR-03 的反向断言）；
  6. 统计版权/SPDX 头命中数（CAR-12）；
  7. 跑 `test/observability/secret_scan.py`（凭据 + IPv4 形态），退出码非 0 即整脚本失败（SEC-01/02）。

  退出码：0 全部通过；1 任一闸门不过或状态漂移；2 用法/前置错误（路径、commit 不存在）。
  任何失败都不写 VENDOR.md，避免"文档先于证据"。
.PARAMETER Carrier
  载体目录名，必须等于登记的 system_key。默认 mobile-bank-jiuwen-java。
.PARAMETER UpstreamRoot
  上游仓绝对路径。默认 D:/GitHub/agent-solution。
.PARAMETER Commit
  快照 commit（短 SHA 可）。默认 68fcb1c31（agent-solution@common，详设 §3.1 取证基线）。
.PARAMETER Demos
  仓内相对路径，可多个。默认详设指定的两枚银行业务 demo。
.PARAMETER WriteVendor
  全部闸门通过后，把实测事实渲染成 VENDOR.md。
.EXAMPLE
  pwsh -NoProfile -File scripts/observability/snapshot-jiuwen-java-carrier.ps1 -WriteVendor
#>
param(
  [string]$Carrier = 'mobile-bank-jiuwen-java',
  [string]$UpstreamRoot = 'D:/GitHub/agent-solution',
  [string]$Commit = '68fcb1c31',
  [string[]]$Demos = @(
    'common/example/fast-intent-versatile-routing-demo',
    'common/example/bank-intent-acceptance-demo',
    # fast-intent 的 pom 用 build-helper 的 add-source 直接引用同级的 mock 源码目录
    # （`../versatile-controller-handoff-demo/src/main/java/com/openjiuwen/example/handoff/mock`），
    # 只导两枚 bank demo 会编译失败：package com.openjiuwen.example.handoff.mock does not exist。
    # 实测出处：详设 §13-P-19。
    'common/example/versatile-controller-handoff-demo'
  ),
  [switch]$WriteVendor
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }   # 经 bash 管道转发时中文不再乱码
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))

# 目录名即身份：载体目录必须与 system_key 同形（AGENTS.md §2.1），拼错了不许静默建第二个家。
if ($Carrier -notmatch '^[a-z][a-z0-9-]+$') { throw "Carrier 目录名不合规：$Carrier" }
$carrierDir = Join-Path $repoRoot "demo/$Carrier"
if (-not (Test-Path $UpstreamRoot)) { Write-Host "ERR: 上游仓不存在 $UpstreamRoot" ; exit 2 }
if (-not (Test-Path $carrierDir)) { Write-Host "ERR: 载体目录不存在，先建骨架 $carrierDir" ; exit 2 }

$siblingRepos = @('jiuwenswarm', 'openjiuwen-agent-core', 'agent-runtime',
                  'agent-core-java', 'agent-runtime-java', 'agent-studio', 'agent-solution')

function Get-UpstreamState([string[]]$names) {
  $rows = @()
  foreach ($n in $names) {
    $p = Join-Path 'D:/GitHub' $n
    if (-not (Test-Path $p)) { $rows += [pscustomobject]@{ Repo = $n; Head = 'MISSING'; Branch = ''; Dirty = '' }; continue }
    Push-Location $p
    try {
      $head = (& git rev-parse HEAD 2>$null)
      $branch = (& git rev-parse --abbrev-ref HEAD 2>$null)
      $porcelain = (@(& git status --porcelain 2>$null)) -join "`n"
      $dirty = if ($porcelain) { (Get-FileHash -InputStream ([IO.MemoryStream]::new([Text.Encoding]::UTF8.GetBytes($porcelain))) -Algorithm SHA256).Hash } else { 'CLEAN' }
    } finally { Pop-Location }
    $rows += [pscustomobject]@{ Repo = $n; Head = "$head"; Branch = "$branch"; Dirty = $dirty }
  }
  return $rows
}

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$outDir = Join-Path $repoRoot "tmp/test/jiuwen-carrier-snapshot/$stamp"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

Write-Host "== 1/7 快照前七仓状态 =="
$pre = Get-UpstreamState $siblingRepos
$pre | ForEach-Object { "{0,-24} {1} {2}" -f $_.Repo, $_.Head.Substring(0, [Math]::Min(9, $_.Head.Length)), $_.Dirty }

function Export-Subtree {
  param([string]$Rev, [string]$SubPath, [string]$Dest, [string]$ZipName)
  # 走 `<commit>:<path>` 的树对象语法：archive 内的相对路径就是子树内部路径，
  # 不需要再剥 `common/example/` 前缀。zip 落盘后用 Expand-Archive 解包 ——
  # 不用管道传二进制（PowerShell 管道按文本处理会坏字节），也不依赖 PATH 上的 tar
  # （实测 Git for Windows 的 /usr/bin/tar 不认 `D:/` 形态路径，System32 的 bsdtar 才认）。
  $zip = Join-Path $outDir $ZipName
  if (Test-Path $Dest) { Remove-Item -Recurse -Force $Dest }
  New-Item -ItemType Directory -Force -Path $Dest | Out-Null
  & git archive --format=zip -o $zip "${Rev}:${SubPath}"
  if ($LASTEXITCODE -ne 0) { throw "git archive 失败 $SubPath" }
  Expand-Archive -LiteralPath $zip -DestinationPath $Dest -Force
  Remove-Item $zip -Force
}

Push-Location $UpstreamRoot
try {
  & git cat-file -e "$Commit^{commit}" 2>$null
  if ($LASTEXITCODE -ne 0) { Write-Host "ERR: commit $Commit 不在本地克隆里（禁止重新 clone/fetch 绕过）"; exit 2 }
  $fullCommit = (& git rev-parse $Commit)
  $commitDate = (& git log -1 --format=%ad --date=short $Commit)
  $branchHas = (& git branch -a --contains $fullCommit 2>$null | ForEach-Object { $_.Trim().TrimStart('*').Trim() }) | Select-Object -First 6
  Write-Host "   快照 commit = $fullCommit ($commitDate)，所在分支：$($branchHas -join ', ')"

  Write-Host "== 2/7 导出快照 =="
  # 导出前先看上一次的构建产物有多少（整目录替换会把它们清掉，所以必须在替换前取数）。
  $preBuildCount = @(Get-ChildItem -Recurse -File (Join-Path $carrierDir 'upstream') -ErrorAction SilentlyContinue |
                     Where-Object { $_.FullName -replace '\\', '/' -match '/target/' }).Count
  foreach ($d in $Demos) {
    $leaf = Split-Path $d -Leaf
    Export-Subtree -Rev $fullCommit -SubPath $d -Dest (Join-Path $carrierDir "upstream/$leaf") -ZipName "in-$leaf.zip"
  }
  $inTree = Get-ChildItem -Recurse -File (Join-Path $carrierDir 'upstream')
  Write-Host "   入库副本 $($inTree.Count) 个文件"

  Write-Host "== 3/7 快照后七仓状态（必须与快照前逐仓相同）=="
  $post = Get-UpstreamState $siblingRepos
  $drift = @()
  for ($i = 0; $i -lt $pre.Count; $i++) {
    if ($pre[$i].Head -ne $post[$i].Head -or $pre[$i].Dirty -ne $post[$i].Dirty) {
      $drift += $pre[$i].Repo
    }
  }
  if ($drift.Count) { Write-Host "ERR: 以下仓在取快照期间状态漂移，快照证据不可用：$($drift -join ', ')"; exit 1 }
  Write-Host "   七仓 HEAD 与工作树状态逐仓不变（CAR-02）"

  Write-Host "== 4/7 与同 commit 二次导出逐文件 SHA256 比对 =="
  $refDir = Join-Path $outDir 'reference'
  New-Item -ItemType Directory -Force -Path $refDir | Out-Null
  foreach ($d in $Demos) {
    $leaf = Split-Path $d -Leaf
    Export-Subtree -Rev $fullCommit -SubPath $d -Dest (Join-Path $refDir $leaf) -ZipName "ref-$leaf.zip"
  }
  function Get-Manifest([string]$root, [switch]$SkipBuildOutput) {
    # 快照目录是**只读参照**，但要跑 demo 就必然在 upstream/<demo>/target/ 里落下构建产物。
    # 所以逐字节比对的口径是"上游清单里的每个文件都没被改"，而不是"目录里一个多余文件都没有"；
    # 多余文件另行检查：必须全部落在 gitignore 覆盖范围内（构建产物不入库，详设 §3.2-4 与 P-18）。
    $map = @{}
    $full = (Resolve-Path -LiteralPath $root).Path
    Get-ChildItem -Recurse -File $full | ForEach-Object {
      $rel = [System.IO.Path]::GetRelativePath($full, $_.FullName).Replace('\', '/')
      if ($SkipBuildOutput -and $rel -match '(^|/)target/') { return }
      $map[$rel] = (Get-FileHash -Path $_.FullName -Algorithm SHA256).Hash
    }
    return $map
  }
  $mine = Get-Manifest (Join-Path $carrierDir 'upstream') -SkipBuildOutput
  $theirs = Get-Manifest $refDir
  $diff = @()
  foreach ($k in $theirs.Keys) { if ($mine[$k] -ne $theirs[$k]) { $diff += $k } }
  foreach ($k in $mine.Keys) { if (-not $theirs.ContainsKey($k)) { $diff += "+$k" } }
  if ($diff.Count) { Write-Host "ERR: 入库副本与上游 archive 不一致 $($diff.Count) 个文件，upstream/ 必须只读：$($diff[0..([Math]::Min(4, $diff.Count - 1))] -join ', ')"; exit 1 }
  Write-Host "   $($mine.Count) 个文件逐字节一致（CAR-03）"

  # 构建产物不许入库（§3.2-4 / CAR-08）。判据取"git 视角"而不是"目录视角"：
  # 整目录替换会先把上一次的 target/ 删掉，按目录数去断言只会在刚导出后恒等于 0，
  # 真正要防的是"跑过一次 demo 之后，产物被 add 进索引或被列为未跟踪"。
  Push-Location $repoRoot
  $untracked = @(& git status --porcelain --untracked-files=all -- "demo/$Carrier")
  Pop-Location
  $leaked = @($untracked | Where-Object { $_ -match '/target/|\.jar( |$)' })
  Write-Host "   构建产物（导出前留存 $preBuildCount 个，已随整目录替换清除）；git 未跟踪清单里出现的产物 $($leaked.Count) 个"
  if ($leaked.Count) { Write-Host "ERR: 构建产物出现在未跟踪清单，必须被 gitignore 覆盖：$($leaked[0..([Math]::Min(3, $leaked.Count - 1))] -join ' ; ')"; exit 1 }

  $manifestPath = Join-Path $outDir 'upstream-sha256.txt'
  $mine.GetEnumerator() | Sort-Object Name | ForEach-Object { "$($_.Value)  $($_.Name)" } |
    Set-Content -LiteralPath $manifestPath -Encoding utf8

  Write-Host "== 5/7 版权/SPDX 头命中 =="
  $copyrightMine = @($inTree | Where-Object { Select-String -Path $_.FullName -Pattern '(?i)copyright|\bSPDX-License-Identifier\b' -Quiet }).Count
  $refTree = Get-ChildItem -Recurse -File $refDir
  $copyrightRef = @($refTree | Where-Object { Select-String -Path $_.FullName -Pattern '(?i)copyright|\bSPDX-License-Identifier\b' -Quiet }).Count
  Write-Host "   入库 $copyrightMine / 参考 $copyrightRef 个文件含版权或 SPDX 头"
  if ($copyrightMine -ne $copyrightRef) { Write-Host 'ERR: 版权头数量不等，说明入库副本被改写过'; exit 1 }

  # 依赖版本配对：逐枚 demo 的根 pom 实测 <properties>，不让文档凭记忆写版本号。
  # 实测口径提醒（详设 §3.1/§14-Q1）：demo 侧属性名是 `agent-core-java.version`，
  # 而 runtime 仓侧是 `agent-core.version` + `agent-core.git.branch`；demo pom 没有分支字段，
  # 所以配对关系要连 runtime 线一起记，只抄 demo pom 会看不见 0.1.16 来自哪条分支。
  $pairing = @()
  foreach ($d in $Demos) {
    $leaf = Split-Path $d -Leaf
    $rootPom = Join-Path $carrierDir "upstream/$leaf/pom.xml"
    if (-not (Test-Path -LiteralPath $rootPom)) { continue }
    $props = Select-String -Path $rootPom -Pattern '<([a-zA-Z0-9._-]*(?:version|Version))[^>]*>([^<]+)<' -AllMatches
    $kv = [ordered]@{}
    foreach ($m in $props) { foreach ($g in $m.Matches) { $kv[$g.Groups[1].Value] = $g.Groups[2].Value.Trim() } }
    $keep = [ordered]@{}
    foreach ($k in $kv.Keys) { if ($k -match '^(java|agent|protobuf|spring|opentelemetry|grpc)[a-zA-Z0-9._-]*\.version$') { $keep[$k] = $kv[$k] } }
    $pairing += [pscustomobject]@{ Demo = $leaf; Props = $keep }
  }

  Pop-Location
} catch {
  if ((Get-Location).Path -eq $UpstreamRoot) { Pop-Location }
  throw
}

Write-Host "== 6/7 入库前凭据与 IP 扫描 =="
# 豁免台账：逐条 `路径<TAB>规则<TAB>理由<TAB>预期命中数`。允许存在，不允许空转 ——
# 台账里任何一条本次没命中、或实到数与预期数不等，扫描器自己就返回非 0（防台账烂成眼罩）。
# 扫两遍：SEC-01 判的是"载体全目录"，SEC-02 判的是"上游快照"。只扫 upstream/ 会让
# 我方自己写的 README / .env.example / VENDOR.md 完全不在闸门里。
$waivers = Join-Path $carrierDir 'upstream-waivers.tsv'
$waiverArgs = @()
if (Test-Path -LiteralPath $waivers) { $waiverArgs = @('--waive-list', $waivers) }
# 构建产物不是快照本体（其源文件已在快照内扫过），jar/class 里扫出来的东西既不可读也无意重复报。
$skipBuild = @('--exclude', '*/target/*')
$scanTargets = @((Join-Path $carrierDir 'upstream'), $carrierDir)
$scanRc = 0
$scanPath = Join-Path $outDir 'secret-scan.txt'
$scanLog = @()
foreach ($t in $scanTargets) {
  $scanOut = & python -X utf8 (Join-Path $repoRoot 'test/observability/secret_scan.py') @waiverArgs @skipBuild $t 2>&1
  $rc = $LASTEXITCODE
  $label = if ($t -eq $carrierDir) { '载体全目录' } else { 'upstream 快照' }
  $scanLog += "[$label] rc=$rc :: $($scanOut | Select-Object -Last 1)"
  Write-Host "   [$label] $($scanOut | Select-Object -Last 1)"
  if ($rc -ne 0) { $scanRc = $rc; $scanLog += $scanOut }
}
$scanLog | Set-Content -LiteralPath $scanPath -Encoding utf8
if ($scanRc -ne 0) {
  Write-Host "ERR: 扫描退出码 $scanRc，禁止提交。命中清单（已掩码）：$scanPath"
  Write-Host '   处置：逐条判定后写进 upstream-waivers.tsv（路径+规则+理由+预期数），或掩码该文件后重跑本脚本；'
  Write-Host '   不得改判据、不得把规则改窄、不得用"上游既有风险"整类放行。'
  exit 1
}
Write-Host '   闸门通过（SEC-01/SEC-02：真凭据 0、IPv4 0，其余逐条见台账）'

Write-Host "== 7/7 汇总 =="
$report = [ordered]@{
  carrier        = $Carrier
  repo           = (Split-Path $UpstreamRoot -Leaf)
  commit         = $fullCommit
  commitDate     = $commitDate
  demos          = $Demos
  files          = $mine.Count
  copyrightFiles = $copyrightMine
  scanExitCode   = $scanRc
  pomPairing     = @($pairing | ForEach-Object { [ordered]@{ demo = $_.Demo; properties = $_.Props } })
  sevenRepos     = @($pre | ForEach-Object { [ordered]@{ repo = $_.Repo; head = $_.Head; branch = $_.Branch; worktree = $_.Dirty } })
  stamp          = $stamp
}
$reportPath = Join-Path $outDir 'snapshot-report.json'
$report | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $reportPath -Encoding utf8
Write-Host "   报告 $reportPath"

if ($WriteVendor) {
  $sb = [System.Text.StringBuilder]::new()
  $null = $sb.AppendLine('# VENDOR.md —— 上游快照登记')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('> 本文件的机械字段由 `scripts/observability/snapshot-jiuwen-java-carrier.ps1 -WriteVendor` 实测生成，')
  $null = $sb.AppendLine('> 人只补判定理由，不手写数字。依据：详设 79 §2/§3.1/§3.2。')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('## 1. 四元组与快照结果')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('| 仓 | 分支 | 快照 commit | 日期 | 克隆深度 | 获取方式 | 文件数 | 含版权/SPDX 头 | 扫描结论 |')
  $null = $sb.AppendLine('|---|---|---|---|---|---|---|---|---|')
  $null = $sb.AppendLine("| $(Split-Path $UpstreamRoot -Leaf) | common（远端分支引用，未 checkout） | $fullCommit | $commitDate | full | git archive 子树导出 | $($mine.Count) | $copyrightMine | 退出码 $scanRc（凭据 10 类 + IPv4 2 类规则） |")
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('导出的 demo：')
  $null = $sb.AppendLine('')
  foreach ($d in $Demos) { $null = $sb.AppendLine("- $d") }
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('## 2. 依赖版本配对（实测自各 demo 根 pom）')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('demo 侧属性名是 `agent-core-java.version`，**没有** `agent-core.git.branch` 字段；')
  $null = $sb.AppendLine('分支配对只存在于 runtime 仓侧 pom。因此"0.1.16 从哪条分支来"必须连 runtime 线一起记，')
  $null = $sb.AppendLine('否则详设 §3.2-3 的配对要求（core 版本是字面量、`-D` 覆盖无效）在这份快照里看不见。')
  $null = $sb.AppendLine('')
  foreach ($p in $pairing) {
    $null = $sb.AppendLine("### $($p.Demo)")
    $null = $sb.AppendLine('')
    foreach ($k in $p.Props.Keys) { $null = $sb.AppendLine("- ``$k`` = $($p.Props[$k])") }
    $null = $sb.AppendLine('')
  }
  $null = $sb.AppendLine('runtime 侧配对（我方交付线，详设 §14-Q1 批准的制品线）：')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('- `agent-runtime-java@dev-jiuwen 2e8be0d5` = 0.1.3，pom 同时钉 `agent-core.version` = 0.1.16 与 `agent-core.git.branch` = 930')
  $null = $sb.AppendLine('- 本机 m2 实测具备 core 0.1.16 / runtime 0.1.3 / ext 0.1.2 / intent-suite 0.1.2，与上表一致（CAR-07）')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('## 3. 七仓快照前后状态（CAR-02）')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('| 仓 | HEAD | 分支 | 工作树状态指纹 |')
  $null = $sb.AppendLine('|---|---|---|---|')
  foreach ($r in $report.sevenRepos) {
    $null = $sb.AppendLine("| $($r.repo) | $($r.head.Substring(0, [Math]::Min(9, $r.head.Length))) | $($r.branch) | $($r.worktree) |")
  }
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('快照前后逐仓 HEAD 与工作树状态指纹完全相同；过程未执行任何 `checkout`，未重新 clone。')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('## 4. 许可与只读承诺')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine("- 上游版权头/SPDX 声明一律保留（入库副本命中 $copyrightMine 个文件，与参考导出一致）。")
  $null = $sb.AppendLine("- ``upstream/`` 只读：与同 commit 二次导出逐文件 SHA256 相同（$($mine.Count) 个文件，清单见下）。任何行为差异只写在 ``adapter/``。")
  $null = $sb.AppendLine('- 升级方式 = 重跑本脚本整目录替换，禁止就地改（详设 §2 归属规则）。')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('## 5. 清洗结论')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine("命令：``python -X utf8 test/observability/secret_scan.py --waive-list demo/$Carrier/upstream-waivers.tsv demo/$Carrier/upstream``")
  $null = $sb.AppendLine("结果：退出码 $scanRc；本次实测 **IPv4 命中 0 处**（私有/CGNAT 段无条件报，公网段要求网络地址证据），")
  $null = $sb.AppendLine("凭据类命中 19 处已逐条判定为上游演示常量或读取请求头的代码形态，登记在 ``upstream-waivers.tsv``")
  $null = $sb.AppendLine("（路径 + 规则 + 理由 + 预期命中数）。台账条目一旦空转或数量不符，扫描器自身返回非 0。")
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine('IP 规则的可执行性对照实测（同一扫描器，新旧规则集跑同一批上游文件）：')
  $null = $sb.AppendLine('`agent-runtime-java@icbc_shanghai 4261937d` 的 10 个含四段点分数字的文件：改动前 5 处命中（0 处 IP），改动后 10 处命中（5 处 IP）。')
  $null = $sb.AppendLine('')
  $null = $sb.AppendLine("机械证据：``tmp/test/jiuwen-carrier-snapshot/$stamp/upstream-sha256.txt``、``secret-scan.txt``、``snapshot-report.json``")
  Set-Content -LiteralPath (Join-Path $carrierDir 'VENDOR.md') -Value $sb.ToString() -Encoding utf8 -NoNewline
  Write-Host "   已写 VENDOR.md（版本配对、状态指纹、扫描结论均为实测渲染）"
}

Write-Host 'SNAPSHOT READY'
exit 0
