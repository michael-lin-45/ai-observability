package com.observability.dto;

/**
 * Token 分解视图对象
 */
public class TokenBreakdownVO {
    private Integer systemTokens;
    private Integer contextTokens;
    private Integer inputTokens;
    private Integer outputTokens;

    public TokenBreakdownVO() {}

    public TokenBreakdownVO(Integer systemTokens, Integer contextTokens, Integer inputTokens, Integer outputTokens) {
        this.systemTokens = systemTokens;
        this.contextTokens = contextTokens;
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }

    public Integer getSystemTokens() { return systemTokens; }
    public void setSystemTokens(Integer systemTokens) { this.systemTokens = systemTokens; }
    public Integer getContextTokens() { return contextTokens; }
    public void setContextTokens(Integer contextTokens) { this.contextTokens = contextTokens; }
    public Integer getInputTokens() { return inputTokens; }
    public void setInputTokens(Integer inputTokens) { this.inputTokens = inputTokens; }
    public Integer getOutputTokens() { return outputTokens; }
    public void setOutputTokens(Integer outputTokens) { this.outputTokens = outputTokens; }
}
