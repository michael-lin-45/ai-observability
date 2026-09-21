package com.observability.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 外部调用台账记录（V23 B4 / 任务分解 M10）。
 *
 * <p>统一描述 RAG / 工具函数 / SKILL / MCP 四类外部调用的聚合指标，
 * 供前端「外部调用」TAB（ExternalCallTab）按 category 切换展示。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvocationRecord {

    /** 调用类别：rag | tool | skill | mcp */
    private String category;

    /** 调用名（如 crm.getCustomer / MCP:queryBalance / rag.retrieve） */
    private String name;

    /** 调用次数 */
    private long calls;

    /** 成功次数 */
    private long success;

    /** 失败次数 */
    private long failed;

    /** 平均耗时（ms） */
    private double avgLatencyMs;

    /** P95 耗时（ms） */
    private double p95LatencyMs;

    /** 错误率（%） */
    private double errorRate;

    /** 典型错误（无则 null） */
    private String lastError;

    /**
     * 数据来源标记（★ 设计 39 §2.4 / I-04）。
     *
     * <p>`seed` = 演示固定台账（当前唯一来源，无调用级真实埋点）；
     * `live` = 来自真实埋点/受治理指标的聚合。
     *
     * <p>必须逐行透出，前端据它显示 DEMO 标识，避免把 seed 当 live 汇总误导运维。
     * 该字段是**诚实性契约**，接入真实埋点前不得改成 live。
     */
    @Builder.Default
    private String provenance = "seed";
}
