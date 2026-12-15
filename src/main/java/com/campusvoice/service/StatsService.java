package com.campusvoice.service;

import com.campusvoice.constant.Emotion;
import com.campusvoice.constant.FeedbackStatus;
import com.campusvoice.constant.TagConstant;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackTagMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统计服务（F-A10）：按分类/情绪/状态聚合 + 处理时效。
 * 结构化输出（问题清单 B1）：前端可类型化，且能区分「0 条」与「该分类不存在」。
 */
@Service
@RequiredArgsConstructor
public class StatsService {
    private final FeedbackMapper feedbackMapper;
    private final FeedbackTagMapper tagMapper;

    /** 统计概览：{total, avgProcessHours, byTag:[{tagId,count}], byEmotion:{}, byStatus:{}} */
    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", feedbackMapper.selectCount(null));

        // 真实 MySQL 下无匹配行时聚合查询只返回一列 NULL，MyBatis 会把该行映射为 null（列表元素为 null），需逐层判空
        List<Map<String, Object>> avg = feedbackMapper.avgProcessHours();
        Object avgHours = 0;
        if (avg != null && !avg.isEmpty()) {
            Map<String, Object> first = avg.get(0);
            if (first != null && first.get("avg_hours") != null) avgHours = first.get("avg_hours");
        }
        result.put("avgProcessHours", avgHours);

        // byTag：以标签表为准，未出现的分类补 0（前端可区分 0 条与不存在）
        Map<Integer, Long> tagCounts = new LinkedHashMap<>();
        List<Map<String, Object>> tagRows = feedbackMapper.countByTag();
        if (tagRows != null) {
            for (Map<String, Object> row : tagRows) {
                if (row == null || !(row.get("tag_id") instanceof Number tagId)
                        || !(row.get("cnt") instanceof Number cnt)) continue;
                tagCounts.put(tagId.intValue(), cnt.longValue());
            }
        }
        List<Map<String, Object>> byTag = new ArrayList<>();
        for (Integer tagId : List.of(TagConstant.TEACHING, TagConstant.LOGISTICS,
                TagConstant.FACILITY, TagConstant.SAFETY, TagConstant.OTHER)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tagId", tagId);
            item.put("count", tagCounts.getOrDefault(tagId, 0L));
            byTag.add(item);
        }
        result.put("byTag", byTag);

        // byEmotion：全部枚举补 0
        Map<String, Object> byEmotion = new LinkedHashMap<>();
        Map<String, Long> emotionCounts = toCounts(feedbackMapper.countByEmotion(), "emotion");
        for (Emotion e : Emotion.values()) byEmotion.put(e.name(), emotionCounts.getOrDefault(e.name(), 0L));
        result.put("byEmotion", byEmotion);

        // byStatus：全部枚举补 0
        Map<String, Object> byStatus = new LinkedHashMap<>();
        Map<String, Long> statusCounts = toCounts(feedbackMapper.countByStatus(), "status");
        for (FeedbackStatus s : FeedbackStatus.values()) byStatus.put(s.name(), statusCounts.getOrDefault(s.name(), 0L));
        result.put("byStatus", byStatus);

        // 兼容旧扁平键（web/src/components/AdminQueuePane.vue 仍读 emotion_NEGATIVE）：
        // 新前端用 byTag/byEmotion/byStatus，旧键保留一个过渡期，后续前端切换后再移除。
        for (Map.Entry<String, Object> e : byEmotion.entrySet()) result.put("emotion_" + e.getKey(), e.getValue());
        for (Map.Entry<String, Object> e : byStatus.entrySet()) result.put("status_" + e.getKey(), e.getValue());
        for (Map<String, Object> item : byTag) {
            result.put("tag_" + item.get("tagId"), item.get("count"));
        }

        return result;
    }

    private Map<String, Long> toCounts(List<Map<String, Object>> rows, String key) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (rows == null) return out;
        for (Map<String, Object> row : rows) {
            if (row == null || row.get(key) == null || !(row.get("cnt") instanceof Number cnt)) continue;
            out.put(String.valueOf(row.get(key)), cnt.longValue());
        }
        return out;
    }
}
