package com.campusvoice.service.ai.dto;

import java.util.List;

/** A2 情绪分析结果 */
public record EmotionResult(String polarity, double intensity, List<String> keywords) {}
