package com.campusvoice.service;

import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AuthSessionMapper;
import com.campusvoice.util.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** P0-1 / M1 / M5：登录失败计数原子更新、第 5 次锁定返回 429、锁定到期重置、每次登录创建独立会话 */
@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock private AdminUserMapper adminMapper;
    @Mock private AuthSessionMapper authSessionMapper;
    @Mock private JwtUtil jwtUtil;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private AdminService adminService;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(adminMapper, authSessionMapper, jwtUtil);
        ReflectionTestUtils.setField(adminService, "maxAttempts", 5);
        ReflectionTestUtils.setField(adminService, "lockMinutes", 30);
    }

    private AdminUser admin(int failed, boolean locked, LocalDateTime until) {
        AdminUser a = new AdminUser();
        a.setId(1L);
        a.setUsername("admin");
        a.setPasswordBcrypt(encoder.encode("right-password"));
        a.setFailedAttempts(failed);
        a.setLocked(locked);
        a.setLockedUntil(until);
        a.setTokenVersion(0);
        return a;
    }

    @Test
    void failedLoginIncrementsAtomicallyAndLocksOnFifthAttempt() {
        when(adminMapper.selectOne(any())).thenReturn(admin(4, false, null));
        // 原子 SQL 执行后数据库实际值：failed_attempts=5, locked=1
        when(adminMapper.selectById(1L)).thenReturn(admin(5, true, null));

        BizException ex = assertThrows(BizException.class, () -> adminService.login("admin", "wrong"));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, ex.getCode());
        assertEquals(1800L, ex.getRetryAfterSeconds());
        verify(adminMapper).incrementFailedAttempts(eq(1L), eq(5), any(LocalDateTime.class));
        verify(adminMapper, never()).updateById(any(AdminUser.class));
    }

    @Test
    void lockedAccountRejectsEvenCorrectPasswordWithRetryAfter() {
        AdminUser a = admin(5, true, LocalDateTime.now().plusMinutes(20));
        when(adminMapper.selectOne(any())).thenReturn(a);

        BizException ex = assertThrows(BizException.class, () -> adminService.login("admin", "right-password"));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, ex.getCode());
        assertNotNull(ex.getRetryAfterSeconds());
        assertTrue(ex.getRetryAfterSeconds() > 0);
        verify(adminMapper, never()).incrementFailedAttempts(anyLong(), anyInt(), any());
    }

    @Test
    void expiredLockAndSuccessfulLoginResetPersistedCounters() {
        AdminUser a = admin(5, true, LocalDateTime.now().minusMinutes(1));
        when(adminMapper.selectOne(any())).thenReturn(a);
        when(adminMapper.resetLoginFailures(1L)).thenReturn(1);
        when(jwtUtil.refreshTtlDays()).thenReturn(7L);
        when(authSessionMapper.insert(any(AuthSession.class))).thenReturn(1);
        when(jwtUtil.sign(1L, JwtUtil.TYPE_ADMIN, "admin")).thenReturn("access");
        when(jwtUtil.signRefresh(eq(1L), eq(JwtUtil.TYPE_ADMIN), eq(0), anyString())).thenReturn("refresh");

        TokenResponse resp = adminService.login("admin", "right-password");

        assertEquals("access", resp.getToken());
        assertEquals("refresh", resp.getRefreshToken());
        assertEquals(JwtUtil.TYPE_ADMIN, resp.getType());
        // 到期重置 + 成功清零均通过原子 SQL 落库
        verify(adminMapper, atLeastOnce()).resetLoginFailures(1L);
        // 每次登录创建独立会话（多设备互不踢下线）
        verify(authSessionMapper).insert(any(AuthSession.class));
    }

    @Test
    void wrongPasswordBelowThresholdReturns401() {
        when(adminMapper.selectOne(any())).thenReturn(admin(0, false, null));
        when(adminMapper.selectById(1L)).thenReturn(admin(1, false, null));
        BizException ex = assertThrows(BizException.class, () -> adminService.login("admin", "wrong"));
        assertEquals(ErrorCode.UNAUTHORIZED, ex.getCode());
        verify(adminMapper).incrementFailedAttempts(eq(1L), eq(5), any(LocalDateTime.class));
    }
}
