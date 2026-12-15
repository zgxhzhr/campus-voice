package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.EmailCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** EmailCode 数据访问：错误次数用原子 SQL 持久化，避免事务回滚/多实例不一致 */
@Mapper
public interface EmailCodeMapper extends BaseMapper<EmailCode> {

    /** 原子累加错误次数；达到上限时同步作废该验证码 */
    @Update("UPDATE email_code SET attempts = attempts + 1, " +
            "used = CASE WHEN attempts + 1 >= #{maxAttempts} THEN 1 ELSE used END " +
            "WHERE id = #{id} AND used = 0")
    int incrementAttempts(@Param("id") Long id, @Param("maxAttempts") int maxAttempts);
}
