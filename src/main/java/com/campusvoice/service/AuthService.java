package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.constant.RiskAction;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AuthSessionMapper;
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
import java.util.UUID;

/** 学生匿名认证（F-S2/F-S3）：邮箱验证码 -> 签发匿名 token */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final StudentUserMapper studentMapper;
    private final AdminUserMapper adminMapper;
    private final AuthSessionMapper authSessionMapper;
    private final EmailService emailService;
    private final MaskingService maskingService;
    private final EncryptionService encryptionService;
    private final EmailBlacklistService emailBlacklistService;
    private final RiskControlService riskControlService;
    private final JwtUtil jwtUtil;

    /** 发送验证码：邮箱归一化（大小写/空白变体视为同一邮箱）+ 一次性邮箱黑名单 + IP/设备频控；dev 降级模式下返回验证码明文 */
    public String sendCode(String email) {
        email = MaskingService.normalizeEmail(email);
        ValidationUtil.requireEmail(email);
        if (emailBlacklistService != null && emailBlacklistService.isDisposable(email)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持一次性/临时邮箱，请使用学校或常用邮箱");
        }
        if (riskControlService != null) {
            riskControlService.assertEmailCodeSendAllowed();
            riskControlService.record(RiskAction.SEND_EMAIL_CODE, null);
        }
        return emailService.sendVerifyCode(email);
    }

    /**
     * 验证通过后创建/复用学生用户，签发 token。
     * email_hash 唯一约束 + 唯一键冲突重查，避免并发验证同一邮箱产生重复用户。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenResponse verifyCode(String email, String code) {
        email = MaskingService.normalizeEmail(email);
        ValidationUtil.requireEmail(email);
        ValidationUtil.requireCode(code);
        if (emailBlacklistService != null && emailBlacklistService.isDisposable(email)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持一次性/临时邮箱，请使用学校或常用邮箱");
        }
        // 验证码撞库频控：按 IP/设备统计校验失败次数（独立事务落库，不随登录事务回滚）
        if (riskControlService != null) riskControlService.assertVerifyCodeAllowed();
        try {
            emailService.verifyCode(email, code);
        } catch (BizException e) {
            if (riskControlService != null) riskControlService.recordVerifyCodeFail();
            throw e;
        }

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

        if (Boolean.TRUE.equals(user.getBanned())) {
            throw new BizException(ErrorCode.FORBIDDEN, "账号已被封禁，请联系管理员");
        }
        // 每次登录创建独立会话：多设备/多标签页各自轮转，互不踢下线
        int sessionVersion = 0;
        String sid = createSession(user.getId(), JwtUtil.TYPE_STUDENT);
        String token = jwtUtil.sign(user.getId(), JwtUtil.TYPE_STUDENT, null, sid);
        String refresh = jwtUtil.signRefresh(user.getId(), JwtUtil.TYPE_STUDENT, sessionVersion, sid);
        return new TokenResponse(token, refresh, JwtUtil.TYPE_STUDENT);
    }

    /**
     * 登出：吊销当前 access token 对应的会话（拦截器按 sid 校验，access token 立即失效，
     * refresh token 也无法再轮转）。兼容旧版无 sid token：吊销该账号全部会话并递增版本号。
     */
    @Transactional(noRollbackFor = BizException.class)
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "缺少登录凭证");
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(token);
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "token 无效或已过期");
        }
        String type = jwtUtil.type(claims);
        String realType = "REFRESH".equals(type) ? claims.get("realType", String.class) : type;
        if (!JwtUtil.TYPE_STUDENT.equals(realType) && !JwtUtil.TYPE_ADMIN.equals(realType)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "token 类型无效");
        }
        Long userId;
        try {
            userId = jwtUtil.userId(claims);
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "token 无效");
        }
        String sid = jwtUtil.sessionId(claims);
        if (sid != null && !sid.isBlank()) {
            authSessionMapper.revoke(sid);
            return;
        }
        // 旧版 token 无 sid：吊销全部会话，并递增用户级版本让旧 refresh token 立即失效
        authSessionMapper.revokeAll(userId, realType);
        if (JwtUtil.TYPE_STUDENT.equals(realType)) {
            StudentUser user = studentMapper.selectById(userId);
            if (user != null) {
                studentMapper.rotateTokenVersion(userId, user.getTokenVersion() == null ? 0 : user.getTokenVersion());
            }
        } else {
            AdminUser admin = adminMapper.selectById(userId);
            if (admin != null) {
                adminMapper.rotateTokenVersion(userId, admin.getTokenVersion() == null ? 0 : admin.getTokenVersion());
            }
        }
    }

    /** 创建登录会话，返回 sessionId */
    private String createSession(Long userId, String userType) {
        String sid = UUID.randomUUID().toString().replace("-", "");
        AuthSession session = new AuthSession();
        session.setSessionId(sid);
        session.setUserId(userId);
        session.setUserType(userType);
        session.setTokenVersion(0);
        session.setExpiresAt(LocalDateTime.now().plusDays(jwtUtil.refreshTtlDays()));
        session.setRevoked(false);
        authSessionMapper.insert(session);
        return sid;
    }

    /**
     * 刷新 token：
     * - 携带 sid 的会话级 refresh token：校验会话存在/未吊销/未过期/域匹配，仅原子轮转该会话版本
     *   （同账号其他会话不受影响，同一会话旧 token 立即失效）；
     * - 旧版无 sid 的 refresh token：沿用用户级 token_version 轮转（兼容旧客户端，下次登录后自动切换为会话级）。
     * 学生刷新接口只接受 STUDENT 域，管理员刷新接口只接受 ADMIN 域；均校验账号存在/管理员未锁定。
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
        String sid = jwtUtil.sessionId(claims);
        if (sid != null && !sid.isBlank()) {
            return refreshBySession(sid, realType, userId, version);
        }
        return refreshLegacy(realType, userId, version);
    }

    /** 会话级刷新：只轮转当前会话版本 */
    private TokenResponse refreshBySession(String sid, String realType, Long userId, int version) {
        AuthSession session = authSessionMapper.selectBySessionId(sid);
        int sessionVersion = session == null || session.getTokenVersion() == null ? -1 : session.getTokenVersion();
        if (session == null
                || Boolean.TRUE.equals(session.getRevoked())
                || !realType.equals(session.getUserType())
                || !userId.equals(session.getUserId())
                || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(LocalDateTime.now())
                || sessionVersion != version) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 已失效，请重新登录");
        }

        if (JwtUtil.TYPE_STUDENT.equals(realType)) {
            StudentUser user = studentMapper.selectById(userId);
            if (user == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
            }
            if (Boolean.TRUE.equals(user.getBanned())) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "账号已被封禁，请联系管理员");
            }
            if (authSessionMapper.rotate(sid, version) == 0) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 已失效，请重新登录");
            }
            String token = jwtUtil.sign(userId, JwtUtil.TYPE_STUDENT, null, sid);
            String refresh = jwtUtil.signRefresh(userId, JwtUtil.TYPE_STUDENT, version + 1, sid);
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
            if (authSessionMapper.rotate(sid, version) == 0) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 已失效，请重新登录");
            }
            String token = jwtUtil.sign(userId, JwtUtil.TYPE_ADMIN, admin.getUsername(), sid);
            String refresh = jwtUtil.signRefresh(userId, JwtUtil.TYPE_ADMIN, version + 1, sid);
            return new TokenResponse(token, refresh, JwtUtil.TYPE_ADMIN);
        }

        throw new BizException(ErrorCode.UNAUTHORIZED, "refresh token 域无效");
    }

    /** 旧版无 sid refresh token 的兼容轮转路径（共享用户级 token_version） */
    private TokenResponse refreshLegacy(String realType, Long userId, int version) {
        if (JwtUtil.TYPE_STUDENT.equals(realType)) {
            StudentUser user = studentMapper.selectById(userId);
            if (user == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
            }
            if (Boolean.TRUE.equals(user.getBanned())) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "账号已被封禁，请联系管理员");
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
