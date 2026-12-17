# 可观测平台部署入口

`pwsh -File scripts/deploy/observability/build-obs-bundle.ps1 -StageOnly` 调用 [平台内的打包脚本](../../../observability/deploy/build-obs-bundle.ps1)。安装、离线归档和网关拓扑见 [平台独立部署手册](../../../observability/deploy/README.md)。套件的安装脚本和配置随 `observability/` 一同交付。
