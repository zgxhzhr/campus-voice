package com.campusvoice.service;

import com.campusvoice.dto.TokenResponse;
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
import com.campusvoice.vo.StudentAccountVO;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** v1.3：手机号/邮箱 + 密码/验证码登录、设置密码、邮箱换绑与账号脱敏信息 */
@ExtendWith(MockitoExtension.class)
class StudentLoginFlowTest {

    @Mock private StudentUserMapper studentMapper;
    @Mock private StudentAuthCredentialMapper credentialMapper;
    @Mock private StudentIdentityMapper identityMapper;
    @Mock private AdminUserMapper adminMapper;
    @Mock private AuthSessionMapper authSessionMapper;
    @Mock private EmailService emailService;
    @Mock private SmsService smsService;
    @Mock private EncryptionService encryptionService;
    @Mock private EmailBlacklistService emailBlacklistService;
    @Mock private RiskControlService riskControlService;

    private MaskingService maskingService;
    private JwtUtil jwtUtil;
    private AuthService authService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void setUp() {
        maskingService = new MaskingService();
        ReflectionTestUtils.setField(maskingService, "pepper", "test-pepper-0123456789");
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "test-secret-for-auth-refresh-0123456789abcdef");
        ReflectionTestUtils.setField(jwtUtil, "studentTtlDays", 30L);
        ReflectionTestUtils.setField(jwtUtil, "adminTtlHours", 12L);
        ReflectionTestUtils.setField(jwtUtil, "refreshTtlDays", 7L);
        authService = new AuthService(studentMapper, credentialMapper, identityMapper, adminMapper,
                authSessionMapper, emailService, smsService, maskingService, encryptionService,
                emailBlacklistService, riskControlService, jwtUtil);
        lenient().when(emailBlacklistService.isDisposable(anyString())).thenReturn(false);
    }

    private StudentUser user(long id, String emailCipher, String emailHash) {
        StudentUser u = new StudentUser();
        u.setId(id);
        u.setEmailCipher(emailCipher);
        u.setEmailIv(emailCipher == null ? null : "iv");
        u.setEmailHash(emailHash);
        u.setTokenVersion(0);
        return u;
    }

    private StudentAuthCredential cred(long userId, String phoneHash, String passwordHash) {
        StudentAuthCredential c = new StudentAuthCredential();
        c.setId(1L);
        c.setStudentUserId(userId);
        c.setPhoneHash(phoneHash);
        c.setPhoneCipher("phone-cipher");
        c.setPhoneIv("phone-iv");
        c.setPasswordHash(passwordHash);
        return c;
    }

    @Test
    void phoneCodeLoginCreatesAccountAndCredentialThenIssuesSession() {
        when(credentialMapper.selectByPhoneHash(anyString())).thenReturn(null);
        when(identityMapper.selectByPhoneHmac(anyString())).thenReturn(null);
        when(encryptionService.encrypt("13800138000")).thenReturn(new String[]{"cipher-phone", "iv-phone"});
        when(studentMapper.insert(any(StudentUser.class))).thenAnswer(inv -> {
            StudentUser u = inv.getArgument(0);
            u.setId(10L);
            return 1;
        });
        when(credentialMapper.insert(any(StudentAuthCredential.class))).thenReturn(1);
        when(authSessionMapper.insert(any(AuthSession.class))).thenReturn(1);

        TokenResponse resp = authService.loginByCode("13800138000", "123456");

        assertNotNull(resp.getToken());
        assertEquals(JwtUtil.TYPE_STUDENT, resp.getType());
        assertNotNull(resp.getRefreshToken());
        Claims tokenClaims = jwtUtil.parse(resp.getToken());
        assertEquals("STUDENT", jwtUtil.type(tokenClaims));
        assertNotNull(jwtUtil.sessionId(tokenClaims));

        ArgumentCaptor<StudentAuthCredential> captor = ArgumentCaptor.forClass(StudentAuthCredential.class);
        verify(credentialMapper).insert(captor.capture());
        assertEquals(10L, captor.getValue().getStudentUserId());
        assertEquals(maskingService.hmacIdentity("phone", "13800138000"), captor.getValue().getPhoneHash());
        assertEquals("cipher-phone", captor.getValue().getPhoneCipher());
        verify(riskControlService).assertSmsVerifyCodeAllowed();
        verify(riskControlService, never()).recordStudentLoginFail();
    }

    @Test
    void phoneCodeLoginResolvesAccountBoundViaIdentity() {
        String phoneHash = maskingService.hmacIdentity("phone", "13800138000");
        StudentIdentity identity = new StudentIdentity();
        identity.setStudentUserId(7L);
        when(credentialMapper.selectByPhoneHash(phoneHash)).thenReturn(null);
        when(identityMapper.selectByPhoneHmac(phoneHash)).thenReturn(identity);
        StudentUser user = user(7L, "cipher", "hash");
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(authSessionMapper.insert(any(AuthSession.class))).thenReturn(1);

        TokenResponse resp = authService.loginByCode("+86 138-0013-8000", "123456");

        assertNotNull(resp.getToken());
        verify(studentMapper, never()).insert(any(StudentUser.class));
        verify(credentialMapper, never()).insert(any(StudentAuthCredential.class));
    }

    @Test
    void smsCodeFailureRecordsRiskAndThrows() {
        doThrow(new BizException(ErrorCode.BAD_REQUEST, "短信验证码错误"))
                .when(smsService).verifyCode("13800138000", "000000");
        BizException ex = assertThrows(BizException.class,
                () -> authService.loginByCode("13800138000", "000000"));
        assertEquals(ErrorCode.BAD_REQUEST, ex.getCode());
        verify(riskControlService).recordSmsVerifyCodeFail();
        verify(credentialMapper, never()).selectByPhoneHash(anyString());
    }

    @Test
    void passwordLoginSucceedsAndHidesFailuresBehindGenericError() {
        StudentUser user = user(7L, "cipher", "email-hash");
        when(studentMapper.selectOne(any())).thenReturn(user);
        when(credentialMapper.selectByUserId(7L)).thenReturn(cred(7L, null, encoder.encode("Passw0rd!")));
        when(authSessionMapper.insert(any(AuthSession.class))).thenReturn(1);

        TokenResponse ok = authService.loginByPassword("student@example.edu.cn", "Passw0rd!");
        assertNotNull(ok.getToken());

        when(credentialMapper.selectByUserId(7L)).thenReturn(cred(7L, null, encoder.encode("Passw0rd!")));
        BizException wrong = assertThrows(BizException.class,
                () -> authService.loginByPassword("student@example.edu.cn", "WrongPass1"));
        assertEquals(ErrorCode.UNAUTHORIZED, wrong.getCode());
        assertEquals("账号或密码错误", wrong.getMessage());
        verify(riskControlService, atLeastOnce()).recordStudentLoginFail();

        // 未设置密码：统一 401，不泄露账号存在
        when(credentialMapper.selectByUserId(7L)).thenReturn(null);
        BizException noPwd = assertThrows(BizException.class,
                () -> authService.loginByPassword("student@example.edu.cn", "Whatever1"));
        assertEquals(ErrorCode.UNAUTHORIZED, noPwd.getCode());
        assertEquals("账号或密码错误", noPwd.getMessage());
    }

    @Test
    void passwordLoginRejectsBannedUserAfterPasswordMatches() {
        StudentUser banned = user(7L, "cipher", "email-hash");
        banned.setBanned(true);
        when(studentMapper.selectOne(any())).thenReturn(banned);
        when(credentialMapper.selectByUserId(7L)).thenReturn(cred(7L, null, encoder.encode("Passw0rd!")));
        BizException ex = assertThrows(BizException.class,
                () -> authService.loginByPassword("student@example.edu.cn", "Passw0rd!"));
        assertEquals(ErrorCode.FORBIDDEN, ex.getCode());
        verify(authSessionMapper, never()).insert(any(AuthSession.class));
    }

    @Test
    void passwordLoginRejectsOver72BytePasswordWithoutQueryingAccount() {
        BizException ex = assertThrows(BizException.class,
                () -> authService.loginByPassword("student@example.edu.cn", "a".repeat(73)));
        assertEquals(ErrorCode.UNAUTHORIZED, ex.getCode());
        verify(studentMapper, never()).selectOne(any());
        verify(riskControlService).assertStudentLoginAllowed();
        verify(riskControlService).recordStudentLoginFail();
    }

    @Test
    void loginCodeSendRoutesPhoneToSmsAndEmailToEmail() {
        when(smsService.sendCode("13800138000")).thenReturn("123456");
        when(emailService.sendVerifyCode("a@b.edu.cn")).thenReturn("654321");

        assertEquals("123456", authService.sendLoginCode("138 0013 8000"));
        assertEquals("654321", authService.sendLoginCode(" A@B.edu.cn "));

        verify(riskControlService).assertSmsCodeSendAllowed(null);
        verify(riskControlService).record(com.campusvoice.constant.RiskAction.SEND_SMS_CODE, null);
        verify(riskControlService).assertEmailCodeSendAllowed();
        verify(riskControlService).record(com.campusvoice.constant.RiskAction.SEND_EMAIL_CODE, null);
    }

    @Test
    void setPasswordInsertsNewCredentialOrRequiresCurrentPassword() {
        StudentUser user = user(7L, "", null);
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(credentialMapper.selectByUserId(7L)).thenReturn(null);

        authService.setPassword(7L, null, "NewPass123");
        ArgumentCaptor<StudentAuthCredential> insertCaptor = ArgumentCaptor.forClass(StudentAuthCredential.class);
        verify(credentialMapper).insert(insertCaptor.capture());
        assertEquals(7L, insertCaptor.getValue().getStudentUserId());
        assertTrue(encoder.matches("NewPass123", insertCaptor.getValue().getPasswordHash()));

        // 已有密码：缺失/错误当前密码被拒绝
        StudentAuthCredential existing = cred(7L, null, encoder.encode("OldPass123"));
        when(credentialMapper.selectByUserId(7L)).thenReturn(existing);
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class,
                () -> authService.setPassword(7L, null, "NewPass123")).getCode());
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class,
                () -> authService.setPassword(7L, "WrongOld1", "NewPass123")).getCode());

        authService.setPassword(7L, "OldPass123", "NewPass456");
        verify(credentialMapper).updateById(any(StudentAuthCredential.class));

        // 弱密码被拒绝
        assertThrows(BizException.class, () -> authService.setPassword(7L, "OldPass123", "abc"));
        assertThrows(BizException.class, () -> authService.setPassword(7L, "OldPass123", "12345678"));
    }

    @Test
    void changeEmailRequiresNewUniqueEmailAndCode() {
        StudentUser user = user(7L, "old-cipher", maskingService.hashUnsalted("old@example.edu.cn"));
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(studentMapper.selectOne(any())).thenReturn(null);
        when(emailService.sendVerifyCode("new@example.edu.cn")).thenReturn("123456");

        assertEquals("123456", authService.sendChangeEmailCode(7L, "New@Example.edu.cn"));
        verify(riskControlService).record(com.campusvoice.constant.RiskAction.SEND_EMAIL_CODE, 7L);

        // 同当前邮箱拒绝
        assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class,
                () -> authService.sendChangeEmailCode(7L, "old@example.edu.cn")).getCode());

        // 被其他账号占用 → 409
        StudentUser other = user(9L, "c", "h");
        when(studentMapper.selectOne(any())).thenReturn(other);
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class,
                () -> authService.sendChangeEmailCode(7L, "used@example.edu.cn")).getCode());
        verify(emailService, never()).sendVerifyCode("used@example.edu.cn");
    }

    @Test
    void changeEmailVerifiesCodeAndUpdatesUser() {
        StudentUser user = user(7L, "old-cipher", maskingService.hashUnsalted("old@example.edu.cn"));
        user.setEmailVerified(true);
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(studentMapper.selectOne(any())).thenReturn(null);
        when(encryptionService.encrypt("new@example.edu.cn")).thenReturn(new String[]{"new-cipher", "new-iv"});
        when(credentialMapper.selectByUserId(7L)).thenReturn(null);

        StudentAccountVO vo = authService.changeEmail(7L, "NEW@example.edu.cn", "123456");

        assertNotNull(vo);
        assertEquals("new-cipher", user.getEmailCipher());
        assertEquals("new-iv", user.getEmailIv());
        assertEquals(maskingService.hashUnsalted("new@example.edu.cn"), user.getEmailHash());
        assertTrue(Boolean.TRUE.equals(user.getEmailVerified()));
        verify(studentMapper).updateById(user);
        verify(emailService).verifyCode("new@example.edu.cn", "123456");
    }

    @Test
    void accountInfoMasksEmailAndPhone() {
        StudentUser user = user(7L, "cipher", "hash");
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(credentialMapper.selectByUserId(7L)).thenReturn(cred(7L, "phone-hash", "bcrypt"));
        when(encryptionService.decrypt("cipher", "iv")).thenReturn("student@example.edu.cn");
        when(encryptionService.decrypt("phone-cipher", "phone-iv")).thenReturn("13800138000");

        StudentAccountVO vo = authService.accountInfo(7L);

        assertTrue(vo.isHasEmail());
        assertEquals("s***@example.edu.cn", vo.getEmailMasked());
        assertTrue(vo.isHasPhone());
        assertEquals("138****8000", vo.getPhoneMasked());
        assertTrue(vo.isHasPassword());
    }

    @Test
    void registerByEmailCreatesAccountWithPasswordAndSession() {
        when(studentMapper.selectOne(any())).thenReturn(null);
        when(encryptionService.encrypt("new@example.edu.cn")).thenReturn(new String[]{"new-cipher", "new-iv"});
        when(studentMapper.insert(any(StudentUser.class))).thenAnswer(inv -> {
            StudentUser u = inv.getArgument(0);
            u.setId(20L);
            return 1;
        });
        when(credentialMapper.insert(any(StudentAuthCredential.class))).thenReturn(1);
        when(authSessionMapper.insert(any(AuthSession.class))).thenReturn(1);

        TokenResponse resp = authService.register("New@Example.edu.cn", "123456", "NewPass123");

        assertNotNull(resp.getToken());
        verify(emailService).verifyCode("new@example.edu.cn", "123456");
        verify(smsService, never()).verifyCode(anyString(), anyString());
        ArgumentCaptor<StudentAuthCredential> captor = ArgumentCaptor.forClass(StudentAuthCredential.class);
        verify(credentialMapper).insert(captor.capture());
        assertEquals(20L, captor.getValue().getStudentUserId());
        assertTrue(encoder.matches("NewPass123", captor.getValue().getPasswordHash()));
    }

    @Test
    void registerByPhoneCreatesAccountWithPhoneAndPassword() {
        when(credentialMapper.selectByPhoneHash(anyString())).thenReturn(null);
        when(identityMapper.selectByPhoneHmac(anyString())).thenReturn(null);
        when(encryptionService.encrypt("13800138000")).thenReturn(new String[]{"phone-cipher", "phone-iv"});
        when(studentMapper.insert(any(StudentUser.class))).thenAnswer(inv -> {
            StudentUser u = inv.getArgument(0);
            u.setId(21L);
            return 1;
        });
        when(credentialMapper.insert(any(StudentAuthCredential.class))).thenReturn(1);
        when(authSessionMapper.insert(any(AuthSession.class))).thenReturn(1);

        TokenResponse resp = authService.register("13800138000", "123456", "NewPass123");

        assertNotNull(resp.getToken());
        verify(smsService).verifyCode("13800138000", "123456");
        verify(emailService, never()).verifyCode(anyString(), anyString());
        ArgumentCaptor<StudentAuthCredential> captor = ArgumentCaptor.forClass(StudentAuthCredential.class);
        verify(credentialMapper).insert(captor.capture());
        assertEquals(21L, captor.getValue().getStudentUserId());
        assertEquals(maskingService.hmacIdentity("phone", "13800138000"), captor.getValue().getPhoneHash());
        assertTrue(encoder.matches("NewPass123", captor.getValue().getPasswordHash()));
    }

    @Test
    void registerRejectsExistingAccountAndWeakPassword() {
        StudentUser existing = user(7L, "c", "h");
        when(studentMapper.selectOne(any())).thenReturn(existing);
        BizException conflict = assertThrows(BizException.class,
                () -> authService.register("used@example.edu.cn", "123456", "NewPass123"));
        assertEquals(ErrorCode.CONFLICT, conflict.getCode());
        verify(emailService, never()).verifyCode(anyString(), anyString());

        BizException weak = assertThrows(BizException.class,
                () -> authService.register("weak@example.edu.cn", "123456", "12345678"));
        assertEquals(ErrorCode.BAD_REQUEST, weak.getCode());
        BizException tooLong = assertThrows(BizException.class,
                () -> authService.register("long@example.edu.cn", "123456", "a".repeat(73)));
        assertEquals(ErrorCode.BAD_REQUEST, tooLong.getCode());
    }
}
