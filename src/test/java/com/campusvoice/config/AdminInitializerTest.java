package com.campusvoice.config;

import com.campusvoice.entity.AdminUser;
import com.campusvoice.mapper.AdminUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** C1 / P0-4：初始管理员创建、旧默认弱口令管理员自动重置或停用、真实异常不静默吞掉 */
@ExtendWith(MockitoExtension.class)
class AdminInitializerTest {

    @Mock private AdminUserMapper adminMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private AdminInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new AdminInitializer(adminMapper);
        ReflectionTestUtils.setField(initializer, "initUsername", "admin");
        ReflectionTestUtils.setField(initializer, "initPassword", "");
        ReflectionTestUtils.setField(initializer, "initPasswordHash", "");
    }

    private AdminUser legacyAdmin() {
        AdminUser a = new AdminUser();
        a.setId(1L);
        a.setUsername("admin");
        a.setPasswordBcrypt(encoder.encode("admin123"));
        a.setLocked(false);
        a.setFailedAttempts(0);
        a.setTokenVersion(0);
        return a;
    }

    @Test
    void legacyPasswordConstantMatchesOldDataSqlHash() {
        String oldHash = "$2a$10$X8BFR6PMmsRmEpw8CvNzpu5Kjs9FgqRtpIu2NrES92wsVNN5hbPfu";
        assertTrue(encoder.matches("admin123", oldHash), "旧 data.sql 的 BCrypt 哈希应匹配公开默认口令");
    }

    @Test
    void createsInitialAdminFromEnvWhenTableEmpty() {
        when(adminMapper.selectList(null)).thenReturn(List.of());
        ReflectionTestUtils.setField(initializer, "initPassword", "StrongPass!2026");

        initializer.run(null);

        ArgumentCaptor<AdminUser> captor = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminMapper).insert(captor.capture());
        AdminUser created = captor.getValue();
        assertEquals("admin", created.getUsername());
        assertTrue(encoder.matches("StrongPass!2026", created.getPasswordBcrypt()));
        assertFalse(Boolean.TRUE.equals(created.getLocked()));
    }

    @Test
    void rejectsLegacyDefaultAdmin123AsNewPassword() {
        when(adminMapper.selectList(null)).thenReturn(List.of());
        ReflectionTestUtils.setField(initializer, "initPassword", "admin123");

        initializer.run(null);

        verify(adminMapper, never()).insert(any(AdminUser.class));
    }

    @Test
    void resetsLegacyWeakAdminWhenNewPasswordConfigured() {
        AdminUser legacy = legacyAdmin();
        when(adminMapper.selectList(null)).thenReturn(List.of(legacy));
        ReflectionTestUtils.setField(initializer, "initPassword", "NewStrongPass!2026");

        initializer.run(null);

        ArgumentCaptor<AdminUser> captor = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminMapper).updateById(captor.capture());
        AdminUser updated = captor.getValue();
        assertTrue(encoder.matches("NewStrongPass!2026", updated.getPasswordBcrypt()));
        assertFalse(Boolean.TRUE.equals(updated.getLocked()));
        assertEquals(1, updated.getTokenVersion(), "重置弱口令时应吊销旧 refresh token");
        verify(adminMapper, never()).insert(any(AdminUser.class));
    }

    @Test
    void disablesLegacyWeakAdminWhenNoNewPasswordConfigured() {
        AdminUser legacy = legacyAdmin();
        when(adminMapper.selectList(null)).thenReturn(List.of(legacy));

        initializer.run(null);

        ArgumentCaptor<AdminUser> captor = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminMapper).updateById(captor.capture());
        AdminUser updated = captor.getValue();
        assertTrue(Boolean.TRUE.equals(updated.getLocked()));
        assertNotNull(updated.getLockedUntil());
        assertTrue(updated.getLockedUntil().isAfter(java.time.LocalDateTime.now().plusYears(50)));
        assertEquals(1, updated.getTokenVersion());
        // 弱口令密码仍可识别以便后续配置环境变量后自动重置，但账号已停用
        assertTrue(encoder.matches("admin123", updated.getPasswordBcrypt()));
    }

    @Test
    void realDatabaseErrorIsNotSwallowedSilently() {
        when(adminMapper.selectList(null)).thenThrow(new RuntimeException("connection refused"));
        assertThrows(IllegalStateException.class, () -> initializer.run(null));
    }
}
