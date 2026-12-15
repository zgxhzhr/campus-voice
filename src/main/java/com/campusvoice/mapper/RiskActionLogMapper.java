package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.RiskActionLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

@Mapper
public interface RiskActionLogMapper extends BaseMapper<RiskActionLog> {
    @Select("SELECT COUNT(*) FROM risk_action_log WHERE action = #{action} AND student_id = #{studentId} AND created_at >= #{since}")
    long countByStudent(@Param("action") String action, @Param("studentId") Long studentId, @Param("since") LocalDateTime since);

    @Select("SELECT COUNT(*) FROM risk_action_log WHERE action = #{action} AND ip = #{ip} AND created_at >= #{since}")
    long countByIp(@Param("action") String action, @Param("ip") String ip, @Param("since") LocalDateTime since);

    @Select("SELECT COUNT(*) FROM risk_action_log WHERE action = #{action} AND device_id = #{deviceId} AND created_at >= #{since}")
    long countByDevice(@Param("action") String action, @Param("deviceId") String deviceId, @Param("since") LocalDateTime since);
}
