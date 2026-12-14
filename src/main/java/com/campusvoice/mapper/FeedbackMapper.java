package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.Feedback;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** Feedback 数据访问 + 统计聚合（参数化查询，禁止拼接） */
@Mapper
public interface FeedbackMapper extends BaseMapper<Feedback> {

    // 用 snake_case 别名：H2(DATABASE_TO_LOWER) 与 MySQL 下 map key 都稳定
    @Select("SELECT tag_id, COUNT(*) AS cnt FROM feedback WHERE deleted=0 AND tag_id IS NOT NULL GROUP BY tag_id")
    List<Map<String, Object>> countByTag();

    @Select("SELECT emotion, COUNT(*) AS cnt FROM feedback WHERE deleted=0 AND emotion IS NOT NULL GROUP BY emotion")
    List<Map<String, Object>> countByEmotion();

    @Select("SELECT status, COUNT(*) AS cnt FROM feedback WHERE deleted=0 GROUP BY status")
    List<Map<String, Object>> countByStatus();

    @Select("SELECT ROUND(AVG(TIMESTAMPDIFF(HOUR, f.created_at, r.created_at)), 2) AS avg_hours " +
            "FROM feedback f JOIN feedback_reply r ON r.feedback_id=f.id AND r.sender_role='ADMIN' " +
            "WHERE f.deleted=0 AND f.status IN ('REPLIED','CLOSED')")
    List<Map<String, Object>> avgProcessHours();
}
