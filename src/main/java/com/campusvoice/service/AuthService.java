package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.util.ValidationUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 学生匿名认证（F-S2/F-S3）：邮箱验证码 -> 签发匿名 token */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final StudentUserMapper studentMapper;
    private final AdminUserMapper adminMapper;
    private final EmailService emailService;
    private final MaskingService maskingService;
    private final EncryptionService encryptionService;
    private final JwtUtil jwtUtil;

    /** 发送验证码，dev 降级模式下返回验证码明文 */
    public String sendCode(String email) {
        ValidationUtil.requireEmail(email);
        return emailService.sendVerifyCode(email);
    }

    /**
     * 验证通过后创建/复用学生用户，签发 token。
     * email_hash 唯一约束 + 唯一键冲突重查，避免并发验证同一邮箱产生重复用户。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenResponse verifyCode(String email, String code) {
        ValidationUtil.requireEmail(email);
        ValidationUtil.requireCode(code);
        emailService.verifyCode(email, code);

        String emailHash = maskingService.hashUnsalted(email);
        StudentUser user = studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                .eq(StudentUser::getEmailHash, emailHash));

        if (user == null) {
            user = createAnonymousUser(email);
            try {
                studentMapper.insert(user);
                log.info("新建匿名学生用户 id={}", user.getId());
            } catch (DataIntegrityViolationException e) {
                // 并发创建冲突：重查已存在用户
                user = studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                        .eq(StudentUser::getEmailHash, emailHash));
                if (user == null) throw e;
            }
        }

        int tokenVersion = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
        String token = jwtUtil.sign(user.getId(), JwtUtil.TYPE_STUDENT, null);
        String refresh = jwtUtil.signRefresh(user.getId(), JwtUtil.TYPE_STUDENT, tokenVersion);
        return new TokenResponse(token, refresh, JwtUtil.TYPE_STUDENT);
    }

    /**
     * 刷新 token：校验 refresh token、账号存在性与可用性、轮转版本后签发新 token。
     * 学生刷新接口只接受 STUDENT 域，管理员刷新接口只接受 ADMIN 域。
     * 刷新即轮转（token_version + 1），旧 refresh token 立即失效。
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
        Long userId;
        try {
            userId = jwtUtil.userId(claims);
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 无效");
        }
        int version = jwtUtil.tokenVersion(claims);

        if (JwtUtil.TYPE_STUDENT.equals(realType)) {
            StudentUser user = studentMapper.selectById(userId);
            if (user == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
            }
            int current = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
            if (version != current || studentMapper.rotateTokenVersion(userId, version) == 0) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 已失效，请重新登录");
            }
            String token = jwtUtil.sign(userId, JwtUtil.TYPE_STUDENT, null);
            String refresh = jwtUtil.signRefresh(userId, JwtUtil.TYPE_STUDENT, version + 1);
            return new TokenResponse(token, refresh, JwtUtil.TYPE_STUDENT);
        }

        if (JwtUtil.TYPE_ADMIN.equals(realType)) {
            AdminUser admin = adminMapper.selectById(userId);
            if (admin == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "管理员账号不存在或已失效");
            }
            if (Boolean.TRUE.equals(admin.getLocked())
                    && (admin.getLockedUntil() == null || admin.getLockedUntil().isAfter(LocalDateTime.now()))) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "管理员账号已被锁定，请稍后再试");
            }
            int current = admin.getTokenVersion() == null ? 0 : admin.getTokenVersion();
            if (version != current || adminMapper.rotateTokenVersion(userId, version) == 0) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 已失效，请重新登录");
            }
            String token = jwtUtil.sign(userId, JwtUtil.TYPE_ADMIN, admin.getUsername());
            String refresh = jwtUtil.signRefresh(userId, JwtUtil.TYPE_ADMIN, version + 1);
            return new TokenResponse(token, refresh, JwtUtil.TYPE_ADMIN);
        }

        throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 域无效");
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
        u.setTokenVersion(0);
        return u;
    }
}
