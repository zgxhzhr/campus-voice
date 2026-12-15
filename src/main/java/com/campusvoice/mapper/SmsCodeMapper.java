package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.SmsCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 短信验证码：错误次数原子累加（CASE 在自增前，兼容 MySQL 赋值顺序） */
@Mapper
public interface SmsCodeMapper extends BaseMapper<SmsCode> {
    @Update("UPDATE sms_code SET " +
            "used = CASE WHEN attempts + 1 >= #{maxAttempts} THEN 1 ELSE used END, " +
            "attempts = attempts + 1 " +
            "WHERE id = #{id} AND used = 0")
    int incrementAttempts(@Param("id") Long id, @Param("maxAttempts") int maxAttempts);

    @Update("UPDATE sms_code SET used = 1 WHERE id = #{id} AND used = 0")
    int markUsed(@Param("id") Long id);
}
