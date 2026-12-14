package com.campusvoice.service;

import com.campusvoice.mapper.FeedbackMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 统计服务（F-A10）：按分类/情绪/状态聚合 + 处理时效 */
@Service
@RequiredArgsConstructor
public class StatsService {
    private final FeedbackMapper feedbackMapper;

    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", feedbackMapper.selectCount(null));
        for (Map<String, Object> row : feedbackMapper.countByTag()) {
            result.put("tag_" + row.get("tag_id"), row.get("cnt"));
        }
        for (Map<String, Object> row : feedbackMapper.countByEmotion()) {
            result.put("emotion_" + row.get("emotion"), row.get("cnt"));
        }
        for (Map<String, Object> row : feedbackMapper.countByStatus()) {
            result.put("status_" + row.get("status"), row.get("cnt"));
        }
        List<Map<String, Object>> avg = feedbackMapper.avgProcessHours();
        result.put("avgProcessHours", avg.isEmpty() || avg.get(0).get("avg_hours") == null ? 0 : avg.get(0).get("avg_hours"));
        return result;
    }
}
