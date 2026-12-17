package com.campusvoice;

import com.campusvoice.dto.TokenResponse;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.service.AdminService;
import com.campusvoice.service.EmailService;
import com.campusvoice.service.MaskingService;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.mapper.AuthSessionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P0-1 / P0-2 真实事务代理回归（H2 内存库）：
 * - 管理员连续 5 次错误后锁定状态在抛出业务异常后仍持久化；第 6 次正确密码返回 429；到期后可登录且计数清零；
 * - 验证码连续错误 5 次后作废状态在独立事务中提交；第 6 次即使正确验证码也被拒绝。
 */
@SpringBootTest
class AuthPersistenceIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AdminService adminService;
    @Autowired private EmailService emailService;
    @Autowired private MaskingService maskingService;
    @Autowired private AuthSessionMapper authSessionMapper;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void prepareTables() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS admin_user (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "username VARCHAR(64) NOT NULL UNIQUE, " +
                "password_bcrypt VARCHAR(128) NOT NULL, " +
                "display_name VARCHAR(64) NOT NULL, " +
                "role VARCHAR(32) DEFAULT 'ADMIN', " +
                "locked TINYINT DEFAULT 0, " +
                "locked_until TIMESTAMP NULL, " +
                "failed_attempts INT DEFAULT 0, " +
                "token_version INT DEFAULT 0, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS email_code (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "email_hash VARCHAR(128) NOT NULL, " +
                "code_hash VARCHAR(128) NOT NULL, " +
                "attempts INT DEFAULT 0, " +
                "expires_at TIMESTAMP NOT NULL, " +
                "used TINYINT DEFAULT 0, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS auth_session (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "session_id VARCHAR(64) NOT NULL UNIQUE, " +
                "user_id BIGINT NOT NULL, " +
                "user_type VARCHAR(16) NOT NULL, " +
                "token_version INT DEFAULT 0, " +
                "expires_at TIMESTAMP NOT NULL, " +
                "revoked TINYINT DEFAULT 0, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS risk_action_log (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "action VARCHAR(32) NOT NULL, " +
                "student_id BIGINT NULL, " +
                "ip VARCHAR(64) NULL, " +
                "device_id VARCHAR(128) NULL, " +
                "detail VARCHAR(128) NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.update("DELETE FROM admin_user");
        jdbc.update("DELETE FROM email_code");
        jdbc.update("DELETE FROM auth_session");
        jdbc.update("DELETE FROM risk_action_log");
    }

    @Test
    void adminLockPersistsAcrossBusinessExceptionAndExpiresCorrectly() {
        jdbc.update("INSERT INTO admin_user (username, password_bcrypt, display_name, role, locked, failed_attempts, token_version) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?)",
                "admin", encoder.encode("right-pass-123"), "管理员", "ADMIN", 0, 0, 0);

        for (int i = 1; i <= 5; i++) {
            BizException ex = assertThrows(BizException.class, () -> adminService.login("admin", "wrong-pass"));
            if (i < 5) assertEquals(ErrorCode.UNAUTHORIZED, ex.getCode(), "第 " + i + " 次失败应为 401");
            else assertEquals(ErrorCode.TOO_MANY_REQUESTS, ex.getCode(), "第 5 次失败应触发锁定 429");
        }

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT failed_attempts, locked, locked_until FROM admin_user WHERE username = 'admin'");
        assertEquals(5, ((Number) row.get("failed_attempts")).intValue());
        assertEquals(1, ((Number) row.get("locked")).intValue());
        assertNotNull(row.get("locked_until"));

        // 第 6 次即使密码正确也必须 429
        BizException locked = assertThrows(BizException.class,
                () -> adminService.login("admin", "right-pass-123"));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, locked.getCode());

        // 模拟锁定到期
        jdbc.update("UPDATE admin_user SET locked_until = ? WHERE username = 'admin'",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)));
        TokenResponse token = adminService.login("admin", "right-pass-123");
        assertNotNull(token.getToken());
        assertNotNull(token.getRefreshToken());

        Map<String, Object> after = jdbc.queryForMap(
                "SELECT failed_attempts, locked, locked_until FROM admin_user WHERE username = 'admin'");
        assertEquals(0, ((Number) after.get("failed_attempts")).intValue());
        assertEquals(0, ((Number) after.get("locked")).intValue());
        assertNull(after.get("locked_until"));
    }

    @Test
    void verifyCodeInvalidationPersistsAfterFiveWrongAttempts() {
        String email = "student@example.edu.cn";
        String emailHash = maskingService.hashUnsalted(email);
        jdbc.update("INSERT INTO email_code (email_hash, code_hash, attempts, expires_at, used, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?)",
                emailHash, maskingService.hmacCode("123456"), 0,
                Timestamp.valueOf(LocalDateTime.now().plusMinutes(10)), 0, Timestamp.valueOf(LocalDateTime.now()));

        for (int i = 1; i <= 5; i++) {
            BizException ex = assertThrows(BizException.class, () -> emailService.verifyCode(email, "000000"));
            if (i < 5) assertEquals(ErrorCode.BAD_REQUEST, ex.getCode());
            else assertEquals(ErrorCode.TOO_MANY_REQUESTS, ex.getCode());
        }

        // 作废状态必须已持久化（不被抛出的业务异常回滚）
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT attempts, used FROM email_code WHERE email_hash = ?", emailHash);
        assertEquals(5, ((Number) row.get("attempts")).intValue());
        assertEquals(1, ((Number) row.get("used")).intValue());

        // 第 6 次即使提交正确验证码也被拒绝（已作废）→ 400
        BizException voided = assertThrows(BizException.class, () -> emailService.verifyCode(email, "123456"));
        assertEquals(ErrorCode.BAD_REQUEST, voided.getCode());
    }

    @Test
    void correctCodeIsConsumedOnce() {
        String email = "ok@example.edu.cn";
        String emailHash = maskingService.hashUnsalted(email);
        jdbc.update("INSERT INTO email_code (email_hash, code_hash, attempts, expires_at, used, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?)",
                emailHash, maskingService.hmacCode("654321"), 0,
                Timestamp.valueOf(LocalDateTime.now().plusMinutes(10)), 0, Timestamp.valueOf(LocalDateTime.now()));

        assertDoesNotThrow(() -> emailService.verifyCode(email, "654321"));
        Map<String, Object> row = jdbc.queryForMap("SELECT used FROM email_code WHERE email_hash = ?", emailHash);
        assertEquals(1, ((Number) row.get("used")).intValue());
        // 一次性：再次使用同一验证码失败
        BizException again = assertThrows(BizException.class, () -> emailService.verifyCode(email, "654321"));
        assertEquals(ErrorCode.BAD_REQUEST, again.getCode());
    }

    @Test
    void sessionTokenVersionRotatesAtomicallyPerSession() {
        AuthSession s = new AuthSession();
        s.setSessionId("sid-1");
        s.setUserId(7L);
        s.setUserType("STUDENT");
        s.setTokenVersion(0);
        s.setExpiresAt(LocalDateTime.now().plusDays(7));
        s.setRevoked(false);
        authSessionMapper.insert(s);

        assertEquals(1, authSessionMapper.rotate("sid-1", 0));
        // 旧版本再次轮转失败（同会话旧 refresh 复用即失效）
        assertEquals(0, authSessionMapper.rotate("sid-1", 0));
        assertEquals(1, authSessionMapper.rotate("sid-1", 1));
        assertEquals(1, authSessionMapper.revoke("sid-1"));
        // 已吊销会话不可再轮转
        assertEquals(0, authSessionMapper.rotate("sid-1", 2));
    }
}
