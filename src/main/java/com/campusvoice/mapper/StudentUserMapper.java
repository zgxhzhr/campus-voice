package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.StudentUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** StudentUser 数据访问：提交限频行锁 + refresh token 轮转 */
@Mapper
public interface StudentUserMapper extends BaseMapper<StudentUser> {

    /** 对当前学生行加排他锁，用于串行化同一学生的每日提交计数 */
    @Select("SELECT * FROM student_user WHERE id = #{id} FOR UPDATE")
    StudentUser selectByIdForUpdate(@Param("id") Long id);

    /** refresh token 轮转：仅当版本号匹配时自增，返回 0 表示已被使用/失效 */
    @Update("UPDATE student_user SET token_version = token_version + 1 WHERE id = #{id} AND token_version = #{expectedVersion}")
    int rotateTokenVersion(@Param("id") Long id, @Param("expectedVersion") int expectedVersion);

    /** 封禁学生账号（多次被撤销/驳回后自动触发） */
    @Update("UPDATE student_user SET banned = 1, banned_at = #{bannedAt}, banned_reason = #{reason} WHERE id = #{id}")
    int ban(@Param("id") Long id, @Param("bannedAt") LocalDateTime bannedAt, @Param("reason") String reason);

    /** 管理员解除封禁 */
    @Update("UPDATE student_user SET banned = 0, banned_at = NULL, banned_reason = NULL WHERE id = #{id}")
    int unban(@Param("id") Long id);

    /** 查询账号是否被封禁（不存在返回 null） */
    @Select("SELECT banned FROM student_user WHERE id = #{id}")
    Boolean selectBanned(@Param("id") Long id);
}
