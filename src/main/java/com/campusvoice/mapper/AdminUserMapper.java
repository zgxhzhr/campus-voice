package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.AdminUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** AdminUser 数据访问：登录失败计数用原子 SQL，避免并发读改写丢失 */
@Mapper
public interface AdminUserMapper extends BaseMapper<AdminUser> {

    /**
     * 原子自增失败次数，并在达到上限时写锁定标记与解锁时间。
     * 注意赋值顺序：MySQL 单表 UPDATE 的 SET 从左到右求值，CASE 必须写在 failed_attempts 自增之前，
     * 否则 CASE 会读到已 +1 的新值导致阈值提前 1 次触发；H2 按标准 SQL 均使用旧值，二者结果一致。
     */
    @Update("UPDATE admin_user SET " +
            "locked = CASE WHEN failed_attempts + 1 >= #{maxAttempts} THEN 1 ELSE locked END, " +
            "locked_until = CASE WHEN failed_attempts + 1 >= #{maxAttempts} THEN #{lockedUntil} ELSE locked_until END, " +
            "failed_attempts = failed_attempts + 1 " +
            "WHERE id = #{id}")
    int incrementFailedAttempts(@Param("id") Long id,
                                @Param("maxAttempts") int maxAttempts,
                                @Param("lockedUntil") LocalDateTime lockedUntil);

    /** 登录成功或锁定到期后清零失败计数与锁定标记 */
    @Update("UPDATE admin_user SET failed_attempts = 0, locked = 0, locked_until = NULL WHERE id = #{id}")
    int resetLoginFailures(@Param("id") Long id);

    /** refresh token 轮转：仅当版本号匹配时自增，返回 0 表示已被使用/失效 */
    @Update("UPDATE admin_user SET token_version = token_version + 1 WHERE id = #{id} AND token_version = #{expectedVersion}")
    int rotateTokenVersion(@Param("id") Long id, @Param("expectedVersion") int expectedVersion);
}
