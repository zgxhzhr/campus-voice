package com.campusvoice.service.ai.dto;

/** A1 文本分类结果 */
public record ClassificationResult(String category, double confidence) {
    /** 低置信度 -> UNCERTAIN，交给人工确认 */
    public static ClassificationResult uncertain(double c) {
        return new ClassificationResult("UNCERTAIN", c);
    }
}
