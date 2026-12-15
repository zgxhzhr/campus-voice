package com.campusvoice.service;

import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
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
    @Mock private AdminUserMapper adminMapper;
    @Mock private EmailService emailService;
    @Mock private MaskingService maskingService;
    @Mock private EncryptionService encryptionService;

    private JwtUtil jwtUtil;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "test-secret-for-auth-refresh-0123456789abcdef");
        ReflectionTestUtils.setField(jwtUtil, "studentTtlDays", 30L);
        ReflectionTestUtils.setField(jwtUtil, "adminTtlHours", 12L);
        ReflectionTestUtils.setField(jwtUtil, "refreshTtlDays", 7L);
        authService = new AuthService(studentMapper, adminMapper, emailService, maskingService, encryptionService, jwtUtil);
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
}
