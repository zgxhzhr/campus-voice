package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.constant.RiskAction;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.entity.StudentAuthCredential;
import com.campusvoice.entity.StudentIdentity;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AuthSessionMapper;
import com.campusvoice.mapper.StudentAuthCredentialMapper;
import com.campusvoice.mapper.StudentIdentityMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.util.ValidationUtil;
import com.campusvoice.vo.StudentAccountVO;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

/** 学生认证（v1.3）：手机号/邮箱 + 密码或验证码登录；账号安全（设置密码、换绑邮箱） */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;
    /** 未知账号/未设置密码也执行一次 BCrypt，降低用户名枚举的时序差异 */
    private static final String DUMMY_BCRYPT = new BCryptPasswordEncoder().encode("campus-voice-student-dummy");

    private final StudentUserMapper studentMapper;
    private final StudentAuthCredentialMapper credentialMapper;
    private final StudentIdentityMapper identityMapper;
    private final AdminUserMapper adminMapper;
    private final AuthSessionMapper authSessionMapper;
    private final EmailService emailService;
    private final SmsService smsService;
    private final MaskingService maskingService;
    private final EncryptionService encryptionService;
    private final EmailBlacklistService emailBlacklistService;
    private final RiskControlService riskControlService;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 发送登录验证码（兼容旧调用，仅邮箱）：按邮箱归一化 + 一次性邮箱黑名单 + IP/设备频控；dev 降级模式返回明文 */
    public String sendCode(String email) {
        return sendLoginCode(email);
    }

    /**
     * 发送登录验证码：identifier 可为手机号（短信验证码）或邮箱（邮箱验证码）。
     * 自动识别并归一化；复用风控/冷却/一次性邮箱校验；dev 降级模式返回验证码明文。
     */
    public String sendLoginCode(String identifier) {
        String raw = identifier == null ? "" : identifier.trim();
        if (MaskingService.looksLikePhone(raw)) {
            String phone = MaskingService.normalizePhone(raw);
            ValidationUtil.requirePhone(phone);
            if (riskControlService != null) {
                riskControlService.assertSmsCodeSendAllowed(null);
                riskControlService.record(RiskAction.SEND_SMS_CODE, null);
            }
            return smsService.sendCode(phone);
        }
        String email = MaskingService.normalizeEmail(raw);
        ValidationUtil.requireEmail(email);
        assertEmailAllowed(email);
        if (riskControlService != null) {
            riskControlService.assertEmailCodeSendAllowed();
            riskControlService.record(RiskAction.SEND_EMAIL_CODE, null);
        }
        return emailService.sendVerifyCode(email);
    }

    /** 兼容旧调用：邮箱验证码登录/注册 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenResponse verifyCode(String email, String code) {
        return loginByEmailCode(email, code);
    }

    /** 统一验证码登录：手机号或邮箱，验证通过后查找或自动创建匿名学生账号并签发会话 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenResponse loginByCode(String identifier, String code) {
        String raw = identifier == null ? "" : identifier.trim();
        if (MaskingService.looksLikePhone(raw)) {
            return loginBySmsCode(raw, code);
        }
        return loginByEmailCode(raw, code);
    }

    private TokenResponse loginByEmailCode(String emailInput, String code) {
        String email = MaskingService.normalizeEmail(emailInput);
        ValidationUtil.requireEmail(email);
        ValidationUtil.requireCode(code);
        assertEmailAllowed(email);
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
        return issueStudentTokens(user);
    }

    private TokenResponse loginBySmsCode(String rawPhone, String code) {
        String phone = MaskingService.normalizePhone(rawPhone);
        ValidationUtil.requirePhone(phone);
        ValidationUtil.requireCode(code);
        if (riskControlService != null) riskControlService.assertSmsVerifyCodeAllowed();
        try {
            smsService.verifyCode(phone, code);
        } catch (BizException e) {
            if (riskControlService != null) riskControlService.recordSmsVerifyCodeFail();
            throw e;
        }
        String phoneHash = maskingService.hmacIdentity("phone", phone);
        StudentUser user = findUserByPhoneHash(phoneHash);
        if (user == null) {
            user = createPhoneUser(phone, phoneHash);
        }
        return issueStudentTokens(user);
    }

    /**
     * 密码登录：identifier 可为手机号或邮箱，密码 BCrypt 校验。
     * 统一「账号或密码错误」避免枚举；未知账号/未设置密码也执行一次 dummy BCrypt 降低时序差异；
     * IP 失败频控（独立事务落库）。
     */
    public TokenResponse loginByPassword(String identifier, String password) {
        String raw = identifier == null ? "" : identifier.trim();
        if (raw.isEmpty() || raw.length() > 254 || password == null || password.isEmpty()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (riskControlService != null) riskControlService.assertStudentLoginAllowed();
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES) {
            encoder.matches("campus-voice-overlong", DUMMY_BCRYPT);
            if (riskControlService != null) riskControlService.recordStudentLoginFail();
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        StudentUser user;
        if (MaskingService.looksLikePhone(raw)) {
            String phone = MaskingService.normalizePhone(raw);
            ValidationUtil.requirePhone(phone);
            user = findUserByPhoneHash(maskingService.hmacIdentity("phone", phone));
        } else {
            String email = MaskingService.normalizeEmail(raw);
            ValidationUtil.requireEmail(email);
            user = studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                    .eq(StudentUser::getEmailHash, maskingService.hashUnsalted(email)));
        }
        StudentAuthCredential cred = user == null ? null : credentialMapper.selectByUserId(user.getId());
        String hash = cred == null ? null : cred.getPasswordHash();
        if (user == null || hash == null || hash.isBlank()) {
            encoder.matches(password, DUMMY_BCRYPT);
            if (riskControlService != null) riskControlService.recordStudentLoginFail();
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (!encoder.matches(password, hash)) {
            if (riskControlService != null) riskControlService.recordStudentLoginFail();
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        return issueStudentTokens(user);
    }

    /**
     * 学生注册：手机号或邮箱 + 验证码 + 密码。
     * 账号已存在（含手机号已绑定到其他账号）返回 409，不自动合并/覆盖；注册成功后直接签发登录会话。
     * 验证码复用登录验证码通道（/login/code/send），失败计入验证码风控。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenResponse register(String identifier, String code, String password) {
        ValidationUtil.requireStudentPassword(password);
        String raw = identifier == null ? "" : identifier.trim();
        if (raw.isEmpty() || raw.length() > 254) {
            throw new BizException(ErrorCode.BAD_REQUEST, "手机号或邮箱必填");
        }
        ValidationUtil.requireCode(code);
        String passwordHash = encoder.encode(password);
        if (MaskingService.looksLikePhone(raw)) {
            String phone = MaskingService.normalizePhone(raw);
            ValidationUtil.requirePhone(phone);
            String phoneHash = maskingService.hmacIdentity("phone", phone);
            if (findUserByPhoneHash(phoneHash) != null) {
                throw new BizException(ErrorCode.CONFLICT, "该手机号已注册或已绑定其他账号，请直接登录");
            }
            if (riskControlService != null) riskControlService.assertSmsVerifyCodeAllowed();
            try {
                smsService.verifyCode(phone, code);
            } catch (BizException e) {
                if (riskControlService != null) riskControlService.recordSmsVerifyCodeFail();
                throw e;
            }
            if (findUserByPhoneHash(phoneHash) != null) {
                throw new BizException(ErrorCode.CONFLICT, "该手机号已注册或已绑定其他账号，请直接登录");
            }
            StudentUser user = registerPhoneUser(phone, phoneHash, passwordHash);
            log.info("注册新学生账号 id={} (phone)", user.getId());
            return issueStudentTokens(user);
        }
        String email = MaskingService.normalizeEmail(raw);
        ValidationUtil.requireEmail(email);
        assertEmailAllowed(email);
        String emailHash = maskingService.hashUnsalted(email);
        if (studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                .eq(StudentUser::getEmailHash, emailHash)) != null) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已注册，请直接登录");
        }
        if (riskControlService != null) riskControlService.assertVerifyCodeAllowed();
        try {
            emailService.verifyCode(email, code);
        } catch (BizException e) {
            if (riskControlService != null) riskControlService.recordVerifyCodeFail();
            throw e;
        }
        if (studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                .eq(StudentUser::getEmailHash, emailHash)) != null) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已注册，请直接登录");
        }
        StudentUser user = createAnonymousUser(email);
        try {
            studentMapper.insert(user);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已注册，请直接登录");
        }
        StudentAuthCredential cred = new StudentAuthCredential();
        cred.setStudentUserId(user.getId());
        cred.setPasswordHash(passwordHash);
        try {
            credentialMapper.insert(cred);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已注册，请直接登录");
        }
        log.info("注册新学生账号 id={} (email)", user.getId());
        return issueStudentTokens(user);
    }

    /** 设置/修改登录密码：已有密码时必须核验当前密码；返回最新账号安全信息 */
    @Transactional
    public StudentAccountVO setPassword(Long userId, String oldPassword, String newPassword) {
        ValidationUtil.requireStudentPassword(newPassword);
        StudentUser user = studentMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
        }
        StudentAuthCredential cred = credentialMapper.selectByUserId(userId);
        if (cred == null) {
            cred = new StudentAuthCredential();
            cred.setStudentUserId(userId);
        }
        boolean hasPassword = cred.getPasswordHash() != null && !cred.getPasswordHash().isBlank();
        if (hasPassword) {
            if (oldPassword == null || oldPassword.isEmpty()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "请输入当前登录密码");
            }
            if (oldPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES
                    || !encoder.matches(oldPassword, cred.getPasswordHash())) {
                throw new BizException(ErrorCode.BAD_REQUEST, "当前登录密码不正确");
            }
        }
        cred.setPasswordHash(encoder.encode(newPassword));
        if (cred.getId() == null) {
            credentialMapper.insert(cred);
        } else {
            credentialMapper.updateById(cred);
        }
        return accountInfo(userId);
    }

    /** 当前账号安全信息（仅脱敏邮箱/手机号） */
    public StudentAccountVO accountInfo(Long userId) {
        StudentUser user = studentMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
        }
        StudentAuthCredential cred = credentialMapper.selectByUserId(userId);
        StudentAccountVO vo = new StudentAccountVO();
        boolean hasEmail = hasRealEmail(user);
        vo.setHasEmail(hasEmail);
        if (hasEmail) {
            try {
                String email = encryptionService.decrypt(user.getEmailCipher(), user.getEmailIv());
                vo.setEmailMasked(maskEmail(email));
            } catch (Exception e) {
                vo.setEmailMasked(null);
            }
        }
        boolean hasPhone = cred != null && cred.getPhoneHash() != null && !cred.getPhoneHash().isBlank();
        vo.setHasPhone(hasPhone);
        if (hasPhone) {
            try {
                String phone = encryptionService.decrypt(cred.getPhoneCipher(), cred.getPhoneIv());
                vo.setPhoneMasked(maskPhone(phone));
            } catch (Exception e) {
                vo.setPhoneMasked(null);
            }
        }
        vo.setHasPassword(cred != null && cred.getPasswordHash() != null && !cred.getPasswordHash().isBlank());
        return vo;
    }

    /** 向新邮箱发送换绑验证码（校验格式/一次性邮箱/占用/冷却与频控） */
    public String sendChangeEmailCode(Long userId, String rawEmail) {
        String email = MaskingService.normalizeEmail(rawEmail);
        ValidationUtil.requireEmail(email);
        assertEmailAllowed(email);
        StudentUser user = studentMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
        }
        String emailHash = maskingService.hashUnsalted(email);
        if (hasRealEmail(user) && emailHash.equals(user.getEmailHash())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "新邮箱不能与当前邮箱相同");
        }
        StudentUser existing = studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                .eq(StudentUser::getEmailHash, emailHash));
        if (existing != null && !existing.getId().equals(userId)) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已被其他账号使用");
        }
        if (riskControlService != null) {
            riskControlService.assertEmailCodeSendAllowed();
            riskControlService.record(RiskAction.SEND_EMAIL_CODE, userId);
        }
        return emailService.sendVerifyCode(email);
    }

    /** 邮箱换绑/绑定：校验新邮箱验证码后更新（唯一键冲突返回 409） */
    @Transactional
    public StudentAccountVO changeEmail(Long userId, String rawEmail, String code) {
        String email = MaskingService.normalizeEmail(rawEmail);
        ValidationUtil.requireEmail(email);
        ValidationUtil.requireCode(code);
        assertEmailAllowed(email);
        StudentUser user = studentMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号不存在或已失效，请重新登录");
        }
        String emailHash = maskingService.hashUnsalted(email);
        if (hasRealEmail(user) && emailHash.equals(user.getEmailHash())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "新邮箱不能与当前邮箱相同");
        }
        StudentUser existing = studentMapper.selectOne(new LambdaQueryWrapper<StudentUser>()
                .eq(StudentUser::getEmailHash, emailHash));
        if (existing != null && !existing.getId().equals(userId)) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已被其他账号使用");
        }
        if (riskControlService != null) riskControlService.assertVerifyCodeAllowed();
        try {
            emailService.verifyCode(email, code);
        } catch (BizException e) {
            if (riskControlService != null) riskControlService.recordVerifyCodeFail();
            throw e;
        }
        String[] enc = encryptionService.encrypt(email);
        user.setEmailCipher(enc[0]);
        user.setEmailIv(enc[1]);
        user.setEmailHash(emailHash);
        user.setEmailVerified(true);
        try {
            studentMapper.updateById(user);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(ErrorCode.CONFLICT, "该邮箱已被其他账号使用");
        }
        return accountInfo(userId);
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

    /** 签发学生会话与 token（封禁账号拒绝） */
    private TokenResponse issueStudentTokens(StudentUser user) {
        if (Boolean.TRUE.equals(user.getBanned())) {
            throw new BizException(ErrorCode.FORBIDDEN, "账号已被封禁，请联系管理员");
        }
        int sessionVersion = 0;
        String sid = createSession(user.getId(), JwtUtil.TYPE_STUDENT);
        String token = jwtUtil.sign(user.getId(), JwtUtil.TYPE_STUDENT, null, sid);
        String refresh = jwtUtil.signRefresh(user.getId(), JwtUtil.TYPE_STUDENT, sessionVersion, sid);
        return new TokenResponse(token, refresh, JwtUtil.TYPE_STUDENT);
    }

    private void assertEmailAllowed(String email) {
        if (emailBlacklistService != null && emailBlacklistService.isDisposable(email)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持一次性/临时邮箱，请使用学校或常用邮箱");
        }
    }

    /** 是否已有真实邮箱（手机号注册账号用空串占位 + 占位哈希，不算真实邮箱） */
    private static boolean hasRealEmail(StudentUser user) {
        return user != null && user.getEmailCipher() != null && !user.getEmailCipher().isBlank()
                && user.getEmailHash() != null && !user.getEmailHash().isBlank();
    }

    /** 按手机号查找账号：先查登录凭证，再查身份绑定（邮箱注册但已绑定手机的用户也能用手机号登录） */
    private StudentUser findUserByPhoneHash(String phoneHash) {
        StudentAuthCredential cred = credentialMapper.selectByPhoneHash(phoneHash);
        if (cred != null && cred.getStudentUserId() != null) {
            StudentUser user = studentMapper.selectById(cred.getStudentUserId());
            if (user != null) return user;
        }
        if (identityMapper != null) {
            StudentIdentity identity = identityMapper.selectByPhoneHmac(phoneHash);
            if (identity != null && identity.getStudentUserId() != null) {
                return studentMapper.selectById(identity.getStudentUserId());
            }
        }
        return null;
    }

    /** 手机号验证码首次登录自动创建匿名账号 + 登录凭证（手机号仅存 HMAC + AES 密文） */
    private StudentUser createPhoneUser(String phone, String phoneHash) {
        StudentUser user = new StudentUser();
        String salt = maskingService.generatePerUserSalt();
        user.setSalt(salt);
        user.setAlgoVersion("v2");
        user.setAnonymousId(maskingService.hashStudentId("phone:" + phone, salt));
        user.setNicknameHash(maskingService.hashNickname("同学", salt));
        // student_user 邮箱列保持兼容：空串占位 + 不可与真实邮箱碰撞的占位哈希
        user.setEmailCipher("");
        user.setEmailIv("");
        user.setEmailHash(maskingService.hmacIdentity("phone_slot", phone));
        user.setEmailVerified(false);
        user.setTokenVersion(0);
        try {
            studentMapper.insert(user);
            log.info("新建手机号注册学生用户 id={}", user.getId());
        } catch (DataIntegrityViolationException e) {
            StudentUser existing = findUserByPhoneHash(phoneHash);
            if (existing != null) return existing;
            throw e;
        }
        String[] enc = encryptionService.encrypt(phone);
        StudentAuthCredential cred = new StudentAuthCredential();
        cred.setStudentUserId(user.getId());
        cred.setPhoneHash(phoneHash);
        cred.setPhoneCipher(enc[0]);
        cred.setPhoneIv(enc[1]);
        try {
            credentialMapper.insert(cred);
        } catch (DataIntegrityViolationException e) {
            // 并发注册同一手机号：以已落库凭证对应账号为准
            StudentAuthCredential existingCred = credentialMapper.selectByPhoneHash(phoneHash);
            if (existingCred != null) {
                StudentUser winner = studentMapper.selectById(existingCred.getStudentUserId());
                if (winner != null) return winner;
            }
            throw e;
        }
        return user;
    }

    /** 注册专用：手机号必须未被占用，创建学生账号 + 手机号/密码凭证；唯一键冲突返回 409 且不吞异常 */
    private StudentUser registerPhoneUser(String phone, String phoneHash, String passwordHash) {
        StudentUser user = new StudentUser();
        String salt = maskingService.generatePerUserSalt();
        user.setSalt(salt);
        user.setAlgoVersion("v2");
        user.setAnonymousId(maskingService.hashStudentId("phone:" + phone, salt));
        user.setNicknameHash(maskingService.hashNickname("同学", salt));
        user.setEmailCipher("");
        user.setEmailIv("");
        user.setEmailHash(maskingService.hmacIdentity("phone_slot", phone));
        user.setEmailVerified(false);
        user.setTokenVersion(0);
        try {
            studentMapper.insert(user);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(ErrorCode.CONFLICT, "该手机号已注册或已绑定其他账号，请直接登录");
        }
        String[] enc = encryptionService.encrypt(phone);
        StudentAuthCredential cred = new StudentAuthCredential();
        cred.setStudentUserId(user.getId());
        cred.setPhoneHash(phoneHash);
        cred.setPhoneCipher(enc[0]);
        cred.setPhoneIv(enc[1]);
        cred.setPasswordHash(passwordHash);
        try {
            credentialMapper.insert(cred);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(ErrorCode.CONFLICT, "该手机号已注册或已绑定其他账号，请直接登录");
        }
        return user;
    }

    private static String maskEmail(String email) {
        if (email == null || email.isBlank()) return null;
        int at = email.indexOf('@');
        if (at <= 0) return "***";
        return email.charAt(0) + "***" + email.substring(at);
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) return null;
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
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
