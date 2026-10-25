# 图定义受权查询独立审核（1025）

范围为1025专门三元组只读查询接口及其授权/查询测试，基于fe7ec9d集成源码。独立只读审核确认系统范围、三元组查找、权限及hash校验路径；发现P1：仅检查原JSON时，Unicode转义隐藏的非标识敏感文本可在解码后返回明文。

实际真实仓库/登录RED为expected404、actual200，日志graph-definition-escaped-red，1F、Maven exit1。修正为生成canonical后再次调用现有IngestMaskingPolicy检查，不通过即统一404，不返回掩码后伪报同hash。负控覆盖转义手机号与动态生成的模拟API key。独立复查修正后未发现其他已证实的具体问题；定向35/0F/0E/0skip，实际exit0（graph-definition-api-green2）。本报告不把固定目录定向绿当fresh或原生接口签收。

五图独立证据核对：GRF-01/05/10及SCT-13原生证据满足原判据；GRF07的真实OTLP、空命名空间、源构建/真实执行、workflow_snapshot持久行、超门槛全文及重启授权Trace回读成立，但必须等专门接口修正版fresh部署后，再补原样本三元组授权逐字节/hash回读。整项目F审核仍OPEN。
