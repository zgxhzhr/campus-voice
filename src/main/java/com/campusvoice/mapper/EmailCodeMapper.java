package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.EmailCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** EmailCode 数据访问：错误次数用原子 SQL 持久化，避免事务回滚/多实例不一致 */
@Mapper
public interface EmailCodeMapper extends BaseMapper<EmailCode> {

    /**
     * 原子累加错误次数；达到上限时同步作废该验证码。
     * CASE 写在 attempts 自增之前，兼容 MySQL 单表 UPDATE 从左到右求值语义（避免提前 1 次作废）与 H2 标准语义。
     */
    @Update("UPDATE email_code SET " +
            "used = CASE WHEN attempts + 1 >= #{maxAttempts} THEN 1 ELSE used END, " +
            "attempts = attempts + 1 " +
            "WHERE id = #{id} AND used = 0")
    int incrementAttempts(@Param("id") Long id, @Param("maxAttempts") int maxAttempts);

    /** 一次性消费验证码：仅当未使用时置 used=1，返回 0 表示已被并发请求消费或作废 */
    @Update("UPDATE email_code SET used = 1 WHERE id = #{id} AND used = 0")
    int markUsed(@Param("id") Long id);
}
