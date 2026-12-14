package com.campusvoice.service.ai;

import com.campusvoice.service.ai.dto.*;
import java.util.List;

/**
 * AI 网关统一接口（04_DDD §4.1）。
 * 所有大模型调用封装在其后，业务代码只依赖此接口；改配置即可切换供应商。
 */
public interface AiService {
    ClassificationResult classify(String text);
    EmotionResult analyzeEmotion(String text);
    List<SimilarFeedback> findSimilar(String text, Long excludeId);
    List<String> detectSensitive(String text);
    String generateReplyDraft(String feedbackContent, List<String> historicalReplies);
    List<String> suggestTags(String prefix);
    boolean isHealthy();
    /** 供应商标识，用于审计日志 */
    String provider();
}
