package com.campusvoice.service;

import com.campusvoice.constant.RiskAction;
import com.campusvoice.entity.RiskActionLog;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.RiskActionLogMapper;
import com.campusvoice.util.RequestMetaUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 风控服务：IP/设备频控、绑定失败限流、每日提交/代催/评论配额。
 * 计数依据 risk_action_log（只增不改），record 使用独立事务确保外层业务回滚时频控记录仍生效。
 */
@Service
@RequiredArgsConstructor
public class RiskControlService {

    private final RiskActionLogMapper logMapper;

    @Value("${security.send-code-limit-per-ip-per-hour:20}") private int emailCodeIpPerHour;
    @Value("${security.send-code-limit-per-device-per-hour:20}") private int emailCodeDevicePerHour;
    @Value("${security.sms-send-limit-per-ip-per-hour:20}") private int smsIpPerHour;
    @Value("${security.sms-send-limit-per-device-per-hour:20}") private int smsDevicePerHour;
    @Value("${security.sms-send-limit-per-student-per-hour:10}") private int smsStudentPerHour;
    @Value("${security.daily-submit-limit-per-ip:20}") private int dailySubmitPerIp;
    @Value("${security.daily-submit-limit-per-device:20}") private int dailySubmitPerDevice;
    @Value("${security.daily-urge-limit:20}") private int dailyUrgeLimit;
    @Value("${security.daily-urge-limit-per-ip:100}") private int dailyUrgePerIp;
    @Value("${security.daily-urge-limit-per-device:100}") private int dailyUrgePerDevice;
    @Value("${security.daily-comment-limit:50}") private int dailyCommentLimit;
    @Value("${security.daily-comment-limit-per-ip:200}") private int dailyCommentPerIp;
    @Value("${security.daily-comment-limit-per-device:200}") private int dailyCommentPerDevice;
    @Value("${security.bind-fail-limit:5}") private int bindFailLimit;
    @Value("${security.bind-fail-window-minutes:15}") private int bindFailWindowMinutes;

    /** 发送邮箱验证码频控：按 IP / 设备每小时 */
    public void assertEmailCodeSendAllowed() {
        String ip = RequestMetaUtil.clientIp();
        String device = RequestMetaUtil.deviceId();
        LocalDateTime since = LocalDateTime.now().minusHours(1);
        String action = RiskAction.SEND_EMAIL_CODE.name();
        if (ip != null && logMapper.countByIp(action, ip, since) >= emailCodeIpPerHour) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "当前网络发送验证码过于频繁，请稍后再试", 3600L);
        }
        if (device != null && logMapper.countByDevice(action, device, since) >= emailCodeDevicePerHour) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "当前设备发送验证码过于频繁，请稍后再试", 3600L);
        }
    }

    /** 发送短信验证码频控：当前学生/IP/设备每小时 */
    public void assertSmsCodeSendAllowed(Long studentId) {
        String ip = RequestMetaUtil.clientIp();
        String device = RequestMetaUtil.deviceId();
        LocalDateTime since = LocalDateTime.now().minusHours(1);
        String action = RiskAction.SEND_SMS_CODE.name();
        if (studentId != null && logMapper.countByStudent(action, studentId, since) >= smsStudentPerHour) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "短信验证码发送过于频繁，请稍后再试", 3600L);
        }
        if (ip != null && logMapper.countByIp(action, ip, since) >= smsIpPerHour) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "当前网络发送短信过于频繁，请稍后再试", 3600L);
        }
        if (device != null && logMapper.countByDevice(action, device, since) >= smsDevicePerHour) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "当前设备发送短信过于频繁，请稍后再试", 3600L);
        }
    }

    /** 绑定失败限流：窗口内失败次数达上限直接 429 并附 Retry-After */
    public void assertBindAllowed(Long studentId) {
        String ip = RequestMetaUtil.clientIp();
        LocalDateTime since = LocalDateTime.now().minusMinutes(bindFailWindowMinutes);
        String action = RiskAction.IDENTITY_BIND_FAIL.name();
        long count = studentId == null ? 0 : logMapper.countByStudent(action, studentId, since);
        if (count < bindFailLimit && ip != null) count = Math.max(count, logMapper.countByIp(action, ip, since));
        if (count >= bindFailLimit) {
            long retryAfter = Math.max(60L, bindFailWindowMinutes * 60L);
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    "绑定失败次数过多，请 " + bindFailWindowMinutes + " 分钟后再试", retryAfter);
        }
    }

    /** 每日提交配额：按 IP / 设备（学生每日上限由 feedback 计数另行校验） */
    public void assertDailySubmitQuota(Long studentId) {
        assertDailyLimit(RiskAction.SUBMIT_FEEDBACK, dailySubmitPerIp, dailySubmitPerDevice, "提交意见");
    }

    /** 每日代催配额：按学生 / IP / 设备 */
    public void assertDailyUrgeQuota(Long studentId) {
        String action = RiskAction.URGE_FEEDBACK.name();
        LocalDateTime since = LocalDate.now().atStartOfDay();
        String ip = RequestMetaUtil.clientIp();
        String device = RequestMetaUtil.deviceId();
        if (studentId != null && logMapper.countByStudent(action, studentId, since) >= dailyUrgeLimit) {
            throw dailyQuotaExceeded("今日代催次数已达上限（" + dailyUrgeLimit + " 次）");
        }
        if (ip != null && logMapper.countByIp(action, ip, since) >= dailyUrgePerIp) {
            throw dailyQuotaExceeded("当前网络今日代催次数已达上限");
        }
        if (device != null && logMapper.countByDevice(action, device, since) >= dailyUrgePerDevice) {
            throw dailyQuotaExceeded("当前设备今日代催次数已达上限");
        }
    }

    /** 每日评论配额：按学生 / IP / 设备 */
    public void assertDailyCommentQuota(Long studentId) {
        String action = RiskAction.COMMENT_FEEDBACK.name();
        LocalDateTime since = LocalDate.now().atStartOfDay();
        String ip = RequestMetaUtil.clientIp();
        String device = RequestMetaUtil.deviceId();
        if (studentId != null && logMapper.countByStudent(action, studentId, since) >= dailyCommentLimit) {
            throw dailyQuotaExceeded("今日评论次数已达上限（" + dailyCommentLimit + " 次）");
        }
        if (ip != null && logMapper.countByIp(action, ip, since) >= dailyCommentPerIp) {
            throw dailyQuotaExceeded("当前网络今日评论次数已达上限");
        }
        if (device != null && logMapper.countByDevice(action, device, since) >= dailyCommentPerDevice) {
            throw dailyQuotaExceeded("当前设备今日评论次数已达上限");
        }
    }

    private void assertDailyLimit(RiskAction riskAction, int ipLimit, int deviceLimit, String label) {
        String action = riskAction.name();
        LocalDateTime since = LocalDate.now().atStartOfDay();
        String ip = RequestMetaUtil.clientIp();
        String device = RequestMetaUtil.deviceId();
        if (ip != null && logMapper.countByIp(action, ip, since) >= ipLimit) {
            throw dailyQuotaExceeded("当前网络今日" + label + "次数已达上限");
        }
        if (device != null && logMapper.countByDevice(action, device, since) >= deviceLimit) {
            throw dailyQuotaExceeded("当前设备今日" + label + "次数已达上限");
        }
    }

    private BizException dailyQuotaExceeded(String message) {
        long retryAfter = Math.max(1L, Duration.between(LocalDateTime.now(),
                LocalDate.now().plusDays(1).atStartOfDay()).getSeconds());
        return new BizException(ErrorCode.TOO_MANY_REQUESTS, message, retryAfter);
    }

    /** 记录一次风控行为（独立事务，不随外层业务回滚） */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(RiskAction action, Long studentId, String detail) {
        RiskActionLog row = new RiskActionLog();
        row.setAction(action.name());
        row.setStudentId(studentId);
        row.setIp(RequestMetaUtil.clientIp());
        row.setDeviceId(RequestMetaUtil.deviceId());
        row.setDetail(detail != null && detail.length() > 128 ? detail.substring(0, 128) : detail);
        logMapper.insert(row);
    }

    public void record(RiskAction action, Long studentId) {
        record(action, studentId, null);
    }
}
