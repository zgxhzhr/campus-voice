package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 风控行为日志：IP/设备频控、绑定失败限流、每日配额计数依据 */
@Data
@TableName("risk_action_log")
public class RiskActionLog {
    @TableId(type = IdType.AUTO) private Long id;
    private String action;
    private Long studentId;
    private String ip;
    private String deviceId;
    private String detail;
    private LocalDateTime createdAt;
}
