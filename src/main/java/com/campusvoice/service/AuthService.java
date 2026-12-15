package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.util.ValidationUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 学生匿名认证（F-S2/F-S3）：邮箱验证码 -> 签发匿名 token */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final StudentUserMapper studentMapper;
    private final EmailService emailService;
    private final MaskingService maskingService;
    private final EncryptionService encryptionService;
    private final JwtUtil jwtUtil;

    /** 发送验证码，dev 降级模式下返回验证码明文 */
    public String sendCode(String email) {
        ValidationUtil.requireEmail(email);
        return emailService.sendVerifyCode(email);
    }

    /** 验证通过后创建/复用学生用户，签发 token */
    @Transactional
    public TokenResponse verifyCode(String email, String code) {
        ValidationUtil.requireEmail(email);
        ValidationUtil.requireCode(code);
        emailService.verifyCode(email, code);

        String emailHash = maskingService.hashUnsalted(email);
        StudentUser user = studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                .eq(StudentUser::getEmailHash, emailHash));

        if (user == null) {
            user = createAnonymousUser(email);
            studentMapper.insert(user);
            log.info("新建匿名学生用户 id={}", user.getId());
        }

        String token = jwtUtil.sign(user.getId(), JwtUtil.TYPE_STUDENT, null);
        String refresh = jwtUtil.signRefresh(user.getId(), JwtUtil.TYPE_STUDENT);
        return new TokenResponse(token, refresh, JwtUtil.TYPE_STUDENT);
    }

    /**
     * 刷新 token：校验 refresh token 后签发新 token。
     * 学生刷新接口只接受 STUDENT 域，管理员刷新接口只接受 ADMIN 域。
     */
    public TokenResponse refresh(String refreshToken, String expectedType) {
        Claims claims;
        try {
            claims = jwtUtil.parse(refreshToken);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 无效或已过期");
        }
        if (!"REFRESH".equals(jwtUtil.type(claims))) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "非 refresh token");
        }
        String realType = claims.get("realType", String.class);
        if (!expectedType.equals(realType)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 与当前接口域不匹配");
        }
        Long userId = jwtUtil.userId(claims);
        String token = jwtUtil.sign(userId, realType, null);
        return new TokenResponse(token, jwtUtil.signRefresh(userId, realType), realType);
    }

    /** 创建脱敏用户：SHA-256 身份哈希 + AES-GCM 邮箱加密 */
    private StudentUser createAnonymousUser(String email) {
        String salt = maskingService.generatePerUserSalt();
        String[] enc = encryptionService.encrypt(email);
        StudentUser u = new StudentUser();
        u.setSalt(salt);
        u.setAlgoVersion("v2");
        u.setAnonymousId(maskingService.hashStudentId(email, salt));
        u.setNicknameHash(maskingService.hashNickname("同学", salt));
        u.setEmailCipher(enc[0]);
        u.setEmailIv(enc[1]);
        u.setEmailHash(maskingService.hashUnsalted(email));
        u.setEmailVerified(true);
        return u;
    }
}
