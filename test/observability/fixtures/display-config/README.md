# v84 驾驶舱配置回放

display-config-v84-1795883242993.json 为 Wave-3 验证使用的配置快照，文件原字节 SHA-256 为 ef6adf210b06e138b2420d473c63c7296bfcaef2388fedf998892bf241724ca1。schemaVersion 为 2。文件提供配置和标签，实时指标值由回放环境的 MetricQueryPort 查询。

在隔离平台实例中，使用有驾驶舱配置权限的同一登录会话读取 GET /api/v1/display-config，记录服务端当前 version。复制样本作为请求体，仅将请求体的 version 更新为该实例的当前 version，携带本会话的 CSRF 请求头调用 PUT /api/v1/display-config。随后重新读取，核对 schemaVersion、分区、双语名称、指标标识、阈值和配置版本。保留样本原文件用于离线回归。
