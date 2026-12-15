package com.campusvoice.service;

import com.campusvoice.constant.RiskAction;
import com.campusvoice.entity.StudentIdentity;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.StudentIdentityMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.dto.BindIdentityRequest;
import com.campusvoice.util.RequestMetaUtil;
import com.campusvoice.util.ValidationUtil;
import com.campusvoice.vo.IdentityBindingVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 匿名标识绑定服务：
 * - 邮箱注册（验证码登录）后必须绑定学号/姓名/手机（手机号需短信验证码验证）才能提交意见/代催/评论；
 * - 判重绑定使用全局 pepper HMAC-SHA256（学号、姓名、手机归一化后计算，学号与手机全局唯一）；
 * - 展示使用 per-user salt SHA-256（仅脱敏展示码，不参与判重）；
 * - 绑定失败记录风控日志并限流；
 * - 未绑定提交由 FeedbackService 返回 403 引导绑定。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentIdentityService {

    private final StudentIdentityMapper identityMapper;
    private final StudentUserMapper studentMapper;
    private final SmsService smsService;
    private final RiskControlService riskControlService;
    private final MaskingService maskingService;

    /** 发送绑定手机短信验证码；dev 回显模式返回 devCode，否则返回 null */
    public String sendSmsCode(String rawPhone) {
        AuthContext.requireStudent();
        Long userId = AuthContext.userId();
        if (identityMapper.selectByUserId(userId) != null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "已完成身份绑定，无需重复验证");
        }
        String phone = MaskingService.normalizePhone(rawPhone);
        ValidationUtil.requirePhone(phone);
        riskControlService.assertSmsCodeSendAllowed(userId);
        riskControlService.record(RiskAction.SEND_SMS_CODE, userId);
        return smsService.sendCode(phone);
    }

    /** 完成学号/姓名/手机绑定（手机号验证码必须正确且一次性） */
    @Transactional
    public IdentityBindingVO bind(BindIdentityRequest req) {
        AuthContext.requireStudent();
        Long userId = AuthContext.userId();
        if (identityMapper.selectByUserId(userId) != null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "已完成身份绑定，不可重复绑定");
        }
        String studentNo = MaskingService.normalizeStudentNo(req.getStudentNo());
        String name = MaskingService.normalizeName(req.getName());
        String phone = MaskingService.normalizePhone(req.getPhone());
        ValidationUtil.requireStudentNo(studentNo);
        ValidationUtil.requireRealName(name);
        ValidationUtil.requirePhone(phone);
        ValidationUtil.requireCode(req.getCode());

        riskControlService.assertBindAllowed(userId);
        try {
            smsService.verifyCode(phone, req.getCode());
        } catch (BizException e) {
            riskControlService.record(RiskAction.IDENTITY_BIND_FAIL, userId, String.valueOf(e.getCode()));
            throw e;
        } catch (Exception e) {
            riskControlService.record(RiskAction.IDENTITY_BIND_FAIL, userId, "ERROR");
            throw e;
        }

        // 全局 pepper HMAC：归一化后判重绑定
        String studentNoHmac = maskingService.hmacIdentity("student_no", studentNo);
        String nameHmac = maskingService.hmacIdentity("name", name);
        String phoneHmac = maskingService.hmacIdentity("phone", phone);
        if (identityMapper.selectByStudentNoHmac(studentNoHmac) != null) {
            riskControlService.record(RiskAction.IDENTITY_BIND_FAIL, userId, "DUP_STUDENT_NO");
            throw new BizException(ErrorCode.CONFLICT, "该学号已绑定其他账号");
        }
        if (identityMapper.selectByPhoneHmac(phoneHmac) != null) {
            riskControlService.record(RiskAction.IDENTITY_BIND_FAIL, userId, "DUP_PHONE");
            throw new BizException(ErrorCode.CONFLICT, "该手机号已绑定其他账号");
        }

        StudentUser user = studentMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
        }
        String salt = user.getSalt();
        if (salt == null || salt.isBlank()) {
            salt = maskingService.generatePerUserSalt();
            user.setSalt(salt);
            studentMapper.updateById(user);
        }

        StudentIdentity row = new StudentIdentity();
        row.setStudentUserId(userId);
        row.setStudentNoHmac(studentNoHmac);
        row.setNameHmac(nameHmac);
        row.setPhoneHmac(phoneHmac);
        // per-user salt SHA-256：仅脱敏展示，不参与判重
        row.setStudentNoDisplayHash(maskingService.hashForDisplay("student_no", studentNo, salt));
        row.setNameDisplayHash(maskingService.hashForDisplay("name", name, salt));
        row.setPhoneDisplayHash(maskingService.hashForDisplay("phone", phone, salt));
        row.setBoundIp(RequestMetaUtil.clientIp());
        row.setBoundDevice(RequestMetaUtil.deviceId());
        LocalDateTime now = LocalDateTime.now();
        row.setCreatedAt(now);
        row.setUpdatedAt(now);

        try {
            identityMapper.insert(row);
        } catch (DuplicateKeyException e) {
            riskControlService.record(RiskAction.IDENTITY_BIND_FAIL, userId, "DUP_CONCURRENT");
            throw new BizException(ErrorCode.CONFLICT, "该学号或手机号已绑定其他账号");
        }
        riskControlService.record(RiskAction.IDENTITY_BIND_SUCCESS, userId);
        log.info("学生身份绑定成功 userId={} displayCode={}", userId, displayCode(row));
        return toVO(row);
    }

    /** 查询当前学生绑定状态（脱敏） */
    public IdentityBindingVO status() {
        AuthContext.requireStudent();
        StudentIdentity row = identityMapper.selectByUserId(AuthContext.userId());
        if (row == null) {
            IdentityBindingVO vo = new IdentityBindingVO();
            vo.setBound(false);
            return vo;
        }
        return toVO(row);
    }

    public boolean isBound(Long studentId) {
        return studentId != null && identityMapper.selectByUserId(studentId) != null;
    }

    /** 未绑定返回 403 引导绑定（提交/代催/评论统一入口） */
    public StudentIdentity requireBound(Long studentId, String actionLabel) {
        if (studentId != null) {
            StudentUser user = studentMapper.selectById(studentId);
            if (user != null && Boolean.TRUE.equals(user.getBanned())) {
                throw new BizException(ErrorCode.FORBIDDEN, "账号已被封禁，请联系管理员");
            }
        }
        StudentIdentity identity = studentId == null ? null : identityMapper.selectByUserId(studentId);
        if (identity == null) {
            throw new BizException(ErrorCode.FORBIDDEN,
                    "请先完成学号/姓名/手机身份绑定（手机号需短信验证）后再" + actionLabel);
        }
        return identity;
    }

    private IdentityBindingVO toVO(StudentIdentity row) {
        IdentityBindingVO vo = new IdentityBindingVO();
        vo.setBound(true);
        vo.setStudentNoBound(row.getStudentNoHmac() != null);
        vo.setNameBound(row.getNameHmac() != null);
        vo.setPhoneBound(row.getPhoneHmac() != null);
        vo.setDisplayCode(displayCode(row));
        vo.setBoundAt(row.getCreatedAt());
        return vo;
    }

    private static String displayCode(StudentIdentity row) {
        String h = row.getNameDisplayHash();
        if (h == null || h.length() < 6) return "CV-ANON";
        return "CV-" + h.substring(0, 6).toUpperCase();
    }
}
