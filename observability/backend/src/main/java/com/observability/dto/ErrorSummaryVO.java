package com.observability.dto;

/**
 * 归一化的原始错误摘要（与源头程序无关）：
 * 任意 span 以标准 OTel 信号（status=ERROR + error.* / http.* 属性 / 子 CLIENT span）表达错误，
 * 查询侧统一推导，前端只消费本结构。
 *
 * @param code    原始错误码（优先 error.http_status / http.response.status_code / 数值型 error.type）
 * @param message 原始错误描述（error.message / exception 事件 / 非数值 error.type）
 * @param source  来源说明：span=本 span 自带；child:<op>=继承自失败子 span（如 javaagent 的 HTTP CLIENT span）
 */
public record ErrorSummaryVO(String code, String message, String source) {
}
