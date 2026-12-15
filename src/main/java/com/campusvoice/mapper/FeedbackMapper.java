package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.Feedback;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** Feedback 数据访问 + 统计聚合（参数化查询，禁止拼接） */
@Mapper
public interface FeedbackMapper extends BaseMapper<Feedback> {

    /** 对意见行加排他锁，用于串行化同一意见的并发图片上传数量/大小校验 */
    @Select("SELECT * FROM feedback WHERE id = #{id} FOR UPDATE")
    Feedback selectByIdForUpdate(@Param("id") Long id);

    // 用 snake_case 别名：H2(DATABASE_TO_LOWER) 与 MySQL 下 map key 都稳定
    @Select("SELECT tag_id, COUNT(*) AS cnt FROM feedback WHERE deleted=0 AND tag_id IS NOT NULL GROUP BY tag_id")
    List<Map<String, Object>> countByTag();

    @Select("SELECT emotion, COUNT(*) AS cnt FROM feedback WHERE deleted=0 AND emotion IS NOT NULL GROUP BY emotion")
    List<Map<String, Object>> countByEmotion();

    @Select("SELECT status, COUNT(*) AS cnt FROM feedback WHERE deleted=0 GROUP BY status")
    List<Map<String, Object>> countByStatus();

    /** 按每条意见的首次管理员回复时间计算平均处理时效（避免多条回复重复计数） */
    @Select("SELECT ROUND(AVG(TIMESTAMPDIFF(HOUR, t.created_at, t.first_reply_at)), 2) AS avg_hours " +
            "FROM (SELECT f.id, f.created_at, MIN(r.created_at) AS first_reply_at " +
            "FROM feedback f JOIN feedback_reply r ON r.feedback_id=f.id AND r.sender_role='ADMIN' " +
            "WHERE f.deleted=0 AND f.status IN ('REPLIED','CLOSED') " +
            "GROUP BY f.id, f.created_at) t")
    List<Map<String, Object>> avgProcessHours();
}
