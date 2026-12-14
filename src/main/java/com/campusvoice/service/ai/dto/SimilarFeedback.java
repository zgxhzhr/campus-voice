package com.campusvoice.service.ai.dto;

/** A3 相似意见 */
public record SimilarFeedback(Long feedbackId, String title, double similarity) {}
