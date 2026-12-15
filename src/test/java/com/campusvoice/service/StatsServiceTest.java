package com.campusvoice.service;

import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackTagMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * 实机回归（MySQL 9.6）：无管理员回复时 avgProcessHours 聚合查询返回 [{avg_hours:null}]，
 * MyBatis 将整行映射为 null（List 元素为 null），overview 必须返回 avgProcessHours=0 而不是 500 NPE。
 */
@ExtendWith(MockitoExtension.class)
class StatsServiceTest {

    @Mock private FeedbackMapper feedbackMapper;
    @Mock private FeedbackTagMapper tagMapper;

    private StatsService statsService;

    @BeforeEach
    void setUp() {
        statsService = new StatsService(feedbackMapper, tagMapper);
        when(feedbackMapper.selectCount(null)).thenReturn(0L);
        when(feedbackMapper.countByTag()).thenReturn(List.of());
        when(feedbackMapper.countByEmotion()).thenReturn(List.of());
        when(feedbackMapper.countByStatus()).thenReturn(List.of());
    }

    @Test
    void overviewHandlesNullAvgRowFromMySqlWhenNoRepliesExist() {
        // 模拟真实 MySQL + MyBatis：单行只有 NULL 列 → 列表元素是 null
        List<Map<String, Object>> avgRows = new ArrayList<>();
        avgRows.add(null);
        when(feedbackMapper.avgProcessHours()).thenReturn(avgRows);

        Map<String, Object> result = assertDoesNotThrow(() -> statsService.overview());
        assertEquals(0L, result.get("total"));
        assertEquals(0, result.get("avgProcessHours"));
        assertEquals(5, ((List<?>) result.get("byTag")).size());
        Map<?, ?> byEmotion = (Map<?, ?>) result.get("byEmotion");
        assertEquals(0L, byEmotion.get("NEGATIVE"));
        assertEquals(0L, ((Map<?, ?>) result.get("byStatus")).get("PENDING"));
    }

    @Test
    void overviewHandlesEmptyAvgListAndReturnsRoundedAverageWhenPresent() {
        when(feedbackMapper.avgProcessHours()).thenReturn(List.of());
        assertEquals(0, statsService.overview().get("avgProcessHours"));

        when(feedbackMapper.avgProcessHours()).thenReturn(List.of(Map.of("avg_hours", new BigDecimal("12.50"))));
        assertEquals(new BigDecimal("12.50"), statsService.overview().get("avgProcessHours"));
    }

    @Test
    void overviewToleratesNullRowsAndNullCountsInAggregates() {
        when(feedbackMapper.avgProcessHours()).thenReturn(List.of(Map.of("avg_hours", 3.25)));
        when(feedbackMapper.countByTag()).thenReturn(Arrays.asList(
                null, Map.of("tag_id", 1, "cnt", 2L),
                new java.util.HashMap<>() {{ put("tag_id", 2); put("cnt", null); }}));
        when(feedbackMapper.countByEmotion()).thenReturn(Arrays.asList(
                null, Map.of("emotion", "NEGATIVE", "cnt", 4L)));
        when(feedbackMapper.countByStatus()).thenReturn(Arrays.asList(
                null, Map.of("status", "PENDING", "cnt", 1L)));

        Map<String, Object> result = assertDoesNotThrow(() -> statsService.overview());
        assertEquals(3.25, result.get("avgProcessHours"));
        assertEquals(2L, result.get("tag_1"));
        assertEquals(0L, result.get("tag_2"));
        assertEquals(4L, result.get("emotion_NEGATIVE"));
        assertEquals(1L, result.get("status_PENDING"));
    }
}
