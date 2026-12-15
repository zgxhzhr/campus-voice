package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.FeedbackReply;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** FeedbackReply 数据访问 + 同分类历史管理员回复模板查询 */
@Mapper
public interface FeedbackReplyMapper extends BaseMapper<FeedbackReply> {

    /** 查询同分类其他意见的历史管理员回复（按时间倒序，供 AI 草稿参考） */
    @Select("SELECT r.reply_content FROM feedback_reply r " +
            "JOIN feedback f ON f.id = r.feedback_id " +
            "WHERE r.sender_role = 'ADMIN' AND f.deleted = 0 " +
            "AND f.id <> #{excludeId} AND f.tag_id = #{tagId} " +
            "ORDER BY r.created_at DESC LIMIT #{limit}")
    List<String> selectHistoryAdminRepliesByTag(@Param("tagId") Integer tagId,
                                                @Param("excludeId") Long excludeId,
                                                @Param("limit") int limit);
}
