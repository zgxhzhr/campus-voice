package com.campusvoice.service.ai.impl;

import com.campusvoice.constant.Emotion;
import com.campusvoice.service.ai.AiService;
import com.campusvoice.service.ai.dto.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 降级实现（05_人机协同记录 §二）：纯本地规则引擎 + 关键词匹配，零外部依赖。
 * 分类/情绪/敏感词/草稿/标签补全在 AI 不可用时全部走这里，保证系统不崩。
 */
@Service
@Order(100)
public class FallbackAiService implements AiService {

    private static final Map<String, List<String>> CATEGORY_KEYWORDS = Map.of(
            "教学", List.of("课", "老师", "教师", "作业", "考试", "教材", "讲课", "课程", "学分"),
            "后勤", List.of("食堂", "洗澡", "快递", "饭菜", "宿舍阿姨", "超市", "外卖", "餐饮"),
            "设施", List.of("宿舍", "厕所", "空调", "灯", "走廊", "水龙头", "桌椅", "操场", "设备", "门禁"),
            "安全", List.of("偷", "打", "骗", "诈骗", "打架", "消防", "危险", "监控", "丢失")
    );
    private static final List<String> POSITIVE = List.of("建议", "感谢", "不错", "改进", "希望", "好", "赞");
    private static final List<String> NEGATIVE = List.of("不满", "讨厌", "差", "严重", "影响", "抱怨", "坏", "问题", "投诉", "脏", "慢");
    private static final List<String> SENSITIVE = List.of("傻逼", "垃圾", "去死", "贱", "谣言", "诈骗团伙", "自杀");
    private static final Map<Integer, String> DRAFT_TEMPLATES = Map.of(
            1, "关于课程问题，我们将转达给任课老师并核实情况，感谢您的反馈。",
            2, "关于您反映的后勤问题，我们已记录并反馈给相关部门，会尽快核实处理。",
            3, "您反映的设施问题已登记，我们将安排专人检查并及时处理。",
            4, "您反映的安全问题我们高度重视，已转交相关部门核实，请留意后续通知。",
            5, "感谢您的反馈，我们已记录该情况并会反馈给相关部门核实。"
    );

    @Override
    public ClassificationResult classify(String text) {
        if (text == null || text.isBlank()) return ClassificationResult.uncertain(0.3);
        int best = 0;
        String bestCat = null;
        for (Map.Entry<String, List<String>> e : CATEGORY_KEYWORDS.entrySet()) {
            int hits = 0;
            for (String kw : e.getValue()) if (text.contains(kw)) hits++;
            if (hits > best) { best = hits; bestCat = e.getKey(); }
        }
        if (bestCat == null) return new ClassificationResult("其他", 0.5);
        // 命中越多置信度越高，1 个关键词约 0.6，3 个以上约 0.85
        double confidence = Math.min(0.9, 0.5 + best * 0.12);
        return confidence < 0.7 ? ClassificationResult.uncertain(confidence) : new ClassificationResult(bestCat, confidence);
    }

    @Override
    public EmotionResult analyzeEmotion(String text) {
        if (text == null || text.isBlank()) return new EmotionResult(Emotion.NEUTRAL.name(), 0.0, List.of());
        List<String> pos = new ArrayList<>(), neg = new ArrayList<>();
        for (String w : POSITIVE) if (text.contains(w)) pos.add(w);
        for (String w : NEGATIVE) if (text.contains(w)) neg.add(w);
        if (!pos.isEmpty() && !neg.isEmpty()) return new EmotionResult(Emotion.NEUTRAL.name(), 0.3, pos);
        if (!neg.isEmpty()) return new EmotionResult(Emotion.NEGATIVE.name(), Math.min(1.0, 0.4 + neg.size() * 0.15), neg);
        if (!pos.isEmpty()) return new EmotionResult(Emotion.POSITIVE.name(), Math.min(1.0, 0.4 + pos.size() * 0.15), pos);
        return new EmotionResult(Emotion.NEUTRAL.name(), 0.1, List.of());
    }

    @Override
    public List<SimilarFeedback> findSimilar(String text, Long excludeId) {
        // 降级方案：无向量能力，返回空列表（由上层用关键词 SQL 兜底）
        return List.of();
    }

    @Override
    public List<String> detectSensitive(String text) {
        if (text == null) return List.of();
        List<String> hits = new ArrayList<>();
        for (String w : SENSITIVE) if (text.contains(w)) hits.add(w);
        return hits;
    }

    @Override
    public String generateReplyDraft(String feedbackContent, List<String> historicalReplies) {
        ClassificationResult c = classify(feedbackContent);
        int tagId = switch (c.category()) {
            case "教学" -> 1; case "后勤" -> 2; case "设施" -> 3; case "安全" -> 4; default -> 5;
        };
        String base = DRAFT_TEMPLATES.getOrDefault(tagId, DRAFT_TEMPLATES.get(5));
        if (historicalReplies != null && !historicalReplies.isEmpty()) {
            return base + " " + historicalReplies.get(0);
        }
        return base;
    }

    @Override
    public List<String> suggestTags(String prefix) {
        List<String> all = List.of("教学", "后勤", "设施", "安全", "其他");
        if (prefix == null || prefix.isBlank()) return all;
        return all.stream().filter(t -> t.contains(prefix)).toList();
    }

    @Override public boolean isHealthy() { return true; }
    @Override public String provider() { return "fallback"; }
}
