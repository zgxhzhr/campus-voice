package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.AuthSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 登录会话数据访问：每个会话独立轮转 refresh token 版本，支持多设备并行 */
@Mapper
public interface AuthSessionMapper extends BaseMapper<AuthSession> {

    @Select("SELECT * FROM auth_session WHERE session_id = #{sessionId} LIMIT 1")
    AuthSession selectBySessionId(@Param("sessionId") String sessionId);

    /** 原子轮转指定会话版本：版本匹配、未吊销且未过期时 +1，返回 0 表示已被使用/失效 */
    @Update("UPDATE auth_session SET token_version = token_version + 1 " +
            "WHERE session_id = #{sessionId} AND token_version = #{expectedVersion} " +
            "AND revoked = 0 AND expires_at > CURRENT_TIMESTAMP")
    int rotate(@Param("sessionId") String sessionId, @Param("expectedVersion") int expectedVersion);

    /** 吊销单个会话（预留登出/强制下线能力） */
    @Update("UPDATE auth_session SET revoked = 1 WHERE session_id = #{sessionId}")
    int revoke(@Param("sessionId") String sessionId);

    /** 吊销某账号全部会话（预留禁用账号/强制下线能力） */
    @Update("UPDATE auth_session SET revoked = 1 WHERE user_id = #{userId} AND user_type = #{userType} AND revoked = 0")
    int revokeAll(@Param("userId") Long userId, @Param("userType") String userType);
}
