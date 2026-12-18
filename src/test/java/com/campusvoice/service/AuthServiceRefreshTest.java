package com.campusvoice.service;

import com.campusvoice.constant.RiskAction;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AuthSessionMapper;
import com.campusvoice.mapper.StudentAuthCredentialMapper;
import com.campusvoice.mapper.StudentIdentityMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** P1-5：refresh token 账号校验、管理员锁定拒绝、轮转后旧 token 失效 */
@ExtendWith(MockitoExtension.class)
class AuthServiceRefreshTest {

    @Mock private StudentUserMapper studentMapper;
    @Mock private StudentAuthCredentialMapper credentialMapper;
    @Mock private StudentIdentityMapper identityMapper;
    @Mock private AdminUserMapper adminMapper;
    @Mock private AuthSessionMapper authSessionMapper;
    @Mock private EmailService emailService;
    @Mock private SmsService smsService;
    @Mock private MaskingService maskingService;
    @Mock private EncryptionService encryptionService;
    @Mock private EmailBlacklistService emailBlacklistService;
    @Mock private RiskControlService riskControlService;

    private JwtUtil jwtUtil;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "test-secret-for-auth-refresh-0123456789abcdef");
        ReflectionTestUtils.setField(jwtUtil, "studentTtlDays", 30L);
        ReflectionTestUtils.setField(jwtUtil, "adminTtlHours", 12L);
        ReflectionTestUtils.setField(jwtUtil, "refreshTtlDays", 7L);
        authService = new AuthService(studentMapper, credentialMapper, identityMapper, adminMapper,
                authSessionMapper, emailService, smsService, maskingService, encryptionService,
                emailBlacklistService, riskControlService, jwtUtil);
    }

    private static AuthSession session(String sid, Long userId, String type, int version, LocalDateTime expiresAt) {
        AuthSession s = new AuthSession();
        s.setSessionId(sid);
        s.setUserId(userId);
        s.setUserType(type);
        s.setTokenVersion(version);
        s.setExpiresAt(expiresAt);
        s.setRevoked(false);
        return s;
    }

    @Test
    void multiDeviceSessionsRotateIndependentlyWithoutKickingEachOther() {
        LocalDateTime future = LocalDateTime.now().plusDays(5);
        when(authSessionMapper.selectBySessionId("deviceA"))
                .thenReturn(session("deviceA", 7L, JwtUtil.TYPE_STUDENT, 0, future));
        when(authSessionMapper.selectBySessionId("deviceB"))
                .thenReturn(session("deviceB", 7L, JwtUtil.TYPE_STUDENT, 0, future));
        StudentUser user = new StudentUser();
        user.setId(7L);
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(authSessionMapper.rotate("deviceA", 0)).thenReturn(1);
        when(authSessionMapper.rotate("deviceB", 0)).thenReturn(1);

        String refreshA = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0, "deviceA");
        String refreshB = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0, "deviceB");

        TokenResponse respA = authService.refresh(refreshA, JwtUtil.TYPE_STUDENT);
        // 设备 A 刷新不影响设备 B（各自独立会话版本，不共享用户级版本）
        TokenResponse respB = authService.refresh(refreshB, JwtUtil.TYPE_STUDENT);
        assertNotNull(respA.getRefreshToken());
        assertNotNull(respB.getRefreshToken());
        Claims newA = jwtUtil.parse(respA.getRefreshToken());
        assertEquals("deviceA", jwtUtil.sessionId(newA));
        assertEquals(1, jwtUtil.tokenVersion(newA));
        Claims newB = jwtUtil.parse(respB.getRefreshToken());
        assertEquals("deviceB", jwtUtil.sessionId(newB));
        assertEquals(1, jwtUtil.tokenVersion(newB));
        verify(studentMapper, never()).rotateTokenVersion(any(), anyInt());
    }

    @Test
    void sessionRefreshRejectsReusedOldTokenAndRevokedSession() {
        LocalDateTime future = LocalDateTime.now().plusDays(5);
        when(authSessionMapper.selectBySessionId("s1"))
                .thenReturn(session("s1", 7L, JwtUtil.TYPE_STUDENT, 0, future));
        StudentUser user = new StudentUser();
        user.setId(7L);
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(authSessionMapper.rotate("s1", 0)).thenReturn(1);
        String token = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0, "s1");

        TokenResponse resp = authService.refresh(token, JwtUtil.TYPE_STUDENT);
        Claims newClaims = jwtUtil.parse(resp.getRefreshToken());
        assertEquals(1, jwtUtil.tokenVersion(newClaims));

        // 旧 token（ver=0）复用：会话版本已为 1，直接拒绝
        when(authSessionMapper.selectBySessionId("s1"))
                .thenReturn(session("s1", 7L, JwtUtil.TYPE_STUDENT, 1, future));
        BizException reused = assertThrows(BizException.class,
                () -> authService.refresh(token, JwtUtil.TYPE_STUDENT));
        assertEquals(ErrorCode.UNAUTHORIZED, reused.getCode());

        // 已吊销会话：新 token 也失效
        AuthSession revoked = session("s1", 7L, JwtUtil.TYPE_STUDENT, 1, future);
        revoked.setRevoked(true);
        when(authSessionMapper.selectBySessionId("s1")).thenReturn(revoked);
        BizException denied = assertThrows(BizException.class,
                () -> authService.refresh(resp.getRefreshToken(), JwtUtil.TYPE_STUDENT));
        assertEquals(ErrorCode.UNAUTHORIZED, denied.getCode());
    }

    @Test
    void refreshRejectsMissingStudentAndRotatesVersionOnSuccess() {
        String token = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0);
        when(studentMapper.selectById(7L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class,
                () -> authService.refresh(token, JwtUtil.TYPE_STUDENT));
        assertEquals(ErrorCode.UNAUTHORIZED, missing.getCode());

        StudentUser user = new StudentUser();
        user.setId(7L);
        user.setTokenVersion(0);
        when(studentMapper.selectById(7L)).thenReturn(user);
        when(studentMapper.rotateTokenVersion(7L, 0)).thenReturn(1);

        TokenResponse resp = authService.refresh(token, JwtUtil.TYPE_STUDENT);
        assertEquals(JwtUtil.TYPE_STUDENT, resp.getType());
        assertNotNull(resp.getToken());
        Claims newRefresh = jwtUtil.parse(resp.getRefreshToken());
        assertEquals(1, jwtUtil.tokenVersion(newRefresh));
        assertEquals("REFRESH", jwtUtil.type(newRefresh));

        // 旧版本号再次刷新（数据库已轮转到 1，条件更新返回 0）→ 401
        when(studentMapper.rotateTokenVersion(7L, 0)).thenReturn(0);
        BizException reused = assertThrows(BizException.class,
                () -> authService.refresh(token, JwtUtil.TYPE_STUDENT));
        assertEquals(ErrorCode.UNAUTHORIZED, reused.getCode());
    }

    @Test
    void refreshRejectsLockedOrDeletedAdmin() {
        String refresh = jwtUtil.signRefresh(1L, JwtUtil.TYPE_ADMIN, 0);
        when(adminMapper.selectById(1L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class,
                () -> authService.refresh(refresh, JwtUtil.TYPE_ADMIN));
        assertEquals(ErrorCode.UNAUTHORIZED, missing.getCode());

        AdminUser locked = new AdminUser();
        locked.setId(1L);
        locked.setUsername("admin");
        locked.setLocked(true);
        locked.setLockedUntil(LocalDateTime.now().plusMinutes(10));
        locked.setTokenVersion(0);
        when(adminMapper.selectById(1L)).thenReturn(locked);
        BizException denied = assertThrows(BizException.class,
                () -> authService.refresh(refresh, JwtUtil.TYPE_ADMIN));
        assertEquals(ErrorCode.UNAUTHORIZED, denied.getCode());
        verify(adminMapper, never()).rotateTokenVersion(any(), anyInt());
    }

    @Test
    void refreshRejectsVersionMismatchAndCrossRealm() {
        String studentRefresh = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 3);
        BizException cross = assertThrows(BizException.class,
                () -> authService.refresh(studentRefresh, JwtUtil.TYPE_ADMIN));
        assertEquals(ErrorCode.UNAUTHORIZED, cross.getCode());

        StudentUser user = new StudentUser();
        user.setId(7L);
        user.setTokenVersion(1);
        when(studentMapper.selectById(7L)).thenReturn(user);
        BizException mismatch = assertThrows(BizException.class,
                () -> authService.refresh(studentRefresh, JwtUtil.TYPE_STUDENT));
        assertEquals(ErrorCode.UNAUTHORIZED, mismatch.getCode());
        verify(studentMapper, never()).rotateTokenVersion(any(), anyInt());
    }

    @Test
    void verifyCodeAppliesRateLimitNormalizesEmailAndRecordsFailures() {
        when(emailBlacklistService.isDisposable("student@example.edu.cn")).thenReturn(false);
        doThrow(new BizException(ErrorCode.BAD_REQUEST, "验证码错误"))
                .when(emailService).verifyCode("student@example.edu.cn", "000000");

        BizException ex = assertThrows(BizException.class,
                () -> authService.verifyCode("  Student@Example.edu.cn ", "000000"));
        assertEquals(ErrorCode.BAD_REQUEST, ex.getCode());
        verify(riskControlService).assertVerifyCodeAllowed();
        verify(emailService).verifyCode("student@example.edu.cn", "000000");
        verify(riskControlService).recordVerifyCodeFail();
        verify(studentMapper, never()).selectOne(any());
    }

    @Test
    void logoutRevokesCurrentSessionOrAllLegacySessions() {
        String access = jwtUtil.sign(7L, JwtUtil.TYPE_STUDENT, null, "sess-1");
        authService.logout(access);
        verify(authSessionMapper).revoke("sess-1");

        String legacy = jwtUtil.sign(7L, JwtUtil.TYPE_STUDENT, null);
        StudentUser user = new StudentUser();
        user.setId(7L);
        user.setTokenVersion(2);
        when(studentMapper.selectById(7L)).thenReturn(user);
        authService.logout(legacy);
        verify(authSessionMapper).revokeAll(7L, JwtUtil.TYPE_STUDENT);
        verify(studentMapper).rotateTokenVersion(7L, 2);

        BizException invalid = assertThrows(BizException.class, () -> authService.logout("not-a-jwt"));
        assertEquals(ErrorCode.UNAUTHORIZED, invalid.getCode());
    }

    @Test
    void sendCodeRejectsDisposableEmailBeforeSending() {
        when(emailBlacklistService.isDisposable("a@mailinator.com")).thenReturn(true);
        BizException e = assertThrows(BizException.class, () -> authService.sendCode("a@mailinator.com"));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        verify(emailService, never()).sendVerifyCode(anyString());
    }

    @Test
    void sendCodeAppliesRiskControlAndRecordsAttempt() {
        when(emailBlacklistService.isDisposable("ok@example.edu.cn")).thenReturn(false);
        when(emailService.sendVerifyCode("ok@example.edu.cn")).thenReturn("123456");
        String dev = authService.sendCode("ok@example.edu.cn");
        assertEquals("123456", dev);
        verify(riskControlService).assertEmailCodeSendAllowed();
        verify(riskControlService).record(RiskAction.SEND_EMAIL_CODE, null);
    }

    @Test
    void bannedStudentCannotLoginOrRefresh() {
        StudentUser banned = new StudentUser();
        banned.setId(7L);
        banned.setBanned(true);
        when(studentMapper.selectOne(any())).thenReturn(banned);
        BizException login = assertThrows(BizException.class,
                () -> authService.verifyCode("banned@example.edu.cn", "123456"));
        assertEquals(ErrorCode.FORBIDDEN, login.getCode());
        assertTrue(login.getMessage().contains("封禁"));
        verify(authSessionMapper, never()).insert(any(AuthSession.class));

        String token = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0);
        when(studentMapper.selectById(7L)).thenReturn(banned);
        BizException refresh = assertThrows(BizException.class,
                () -> authService.refresh(token, JwtUtil.TYPE_STUDENT));
        assertEquals(ErrorCode.UNAUTHORIZED, refresh.getCode());
        assertTrue(refresh.getMessage().contains("封禁"));
        verify(studentMapper, never()).rotateTokenVersion(any(), anyInt());
    }
}
