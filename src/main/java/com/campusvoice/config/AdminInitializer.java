package com.campusvoice.config;

import com.campusvoice.entity.AdminUser;
import com.campusvoice.mapper.AdminUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 初始管理员安全初始化（10_后端修改文档 P0-4 + 审查 C1）：
 * - 不再在 data.sql 写入公开已知的 admin/admin123；
 * - admin_user 为空时，从 ADMIN_INIT_PASSWORD（或 ADMIN_INIT_PASSWORD_HASH）读取并 BCrypt 创建；
 * - admin_user 非空时，检测旧库遗留的弱口令管理员（BCrypt 校验 admin123）：
 *   - 已配置新口令 → 自动重置为强口令、解锁并递增 token_version（吊销旧 refresh token）；
 *   - 未配置 → 停用该账号（锁定至远期）并输出 ERROR 告警，防止公开弱口令继续可用；
 * - 仅当异常为“表不存在”（测试环境尚未建表）时跳过告警；其他数据库异常记录 ERROR 并中断启动，避免静默无管理员。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminInitializer implements ApplicationRunner {

    private static final String LEGACY_DEFAULT_PASSWORD = "admin123";

    private final AdminUserMapper adminMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Value("${admin.init-username:admin}") private String initUsername;
    @Value("${admin.init-password:}") private String initPassword;
    @Value("${admin.init-password-hash:}") private String initPasswordHash;

    @Override
    public void run(ApplicationArguments args) {
        try {
            List<AdminUser> admins = adminMapper.selectList(null);
            if (admins == null || admins.isEmpty()) {
                createInitialAdmin();
                return;
            }
            sanitizeLegacyWeakAdmins(admins);
        } catch (Exception e) {
            if (isMissingTableException(e)) {
                // 单元/切片测试上下文 H2 尚未执行 schema.sql 时允许跳过，不阻断测试启动
                log.warn("初始管理员检查跳过（admin_user 表尚未初始化）: {}", e.getMessage());
                return;
            }
            log.error("初始管理员检查/初始化失败，请检查数据库表结构与连接", e);
            throw new IllegalStateException("初始管理员初始化失败: " + e.getMessage(), e);
        }
    }

    private void createInitialAdmin() {
        String passwordHash = resolvePasswordHash();
        if (passwordHash == null) {
            log.warn("admin_user 表为空且未配置 ADMIN_INIT_PASSWORD / ADMIN_INIT_PASSWORD_HASH，未创建初始管理员；" +
                    "请按 docs/07_部署手册.md 配置后重启");
            return;
        }
        AdminUser admin = new AdminUser();
        admin.setUsername(initUsername == null || initUsername.isBlank() ? "admin" : initUsername.trim());
        admin.setPasswordBcrypt(passwordHash);
        admin.setDisplayName("系统管理员");
        admin.setRole("ADMIN");
        admin.setLocked(false);
        admin.setFailedAttempts(0);
        admin.setTokenVersion(0);
        adminMapper.insert(admin);
        log.info("已按环境变量创建初始管理员 username={}", admin.getUsername());
    }

    /** 检测并处理旧库遗留的默认弱口令管理员 */
    private void sanitizeLegacyWeakAdmins(List<AdminUser> admins) {
        String newHash = resolvePasswordHash();
        for (AdminUser admin : admins) {
            if (admin == null || admin.getPasswordBcrypt() == null) continue;
            boolean legacyWeak;
            try {
                legacyWeak = encoder.matches(LEGACY_DEFAULT_PASSWORD, admin.getPasswordBcrypt());
            } catch (Exception e) {
                legacyWeak = false;
            }
            if (!legacyWeak) continue;

            int nextVersion = (admin.getTokenVersion() == null ? 0 : admin.getTokenVersion()) + 1;
            if (newHash != null) {
                admin.setPasswordBcrypt(newHash);
                admin.setLocked(false);
                admin.setLockedUntil(null);
                admin.setFailedAttempts(0);
                admin.setTokenVersion(nextVersion);
                adminMapper.updateById(admin);
                log.warn("检测到旧默认弱口令管理员 username={}，已按环境变量重置为强口令并吊销旧 token", admin.getUsername());
            } else {
                // 无法设置新口令时停用账号（锁定至远期），避免公开弱口令继续可登录
                admin.setLocked(true);
                admin.setLockedUntil(LocalDateTime.now().plusYears(100));
                admin.setTokenVersion(nextVersion);
                adminMapper.updateById(admin);
                log.error("检测到旧默认弱口令管理员 username={}（admin123），因未配置 ADMIN_INIT_PASSWORD(_HASH) 已停用；" +
                        "请配置强口令环境变量后重启自动重置", admin.getUsername());
            }
        }
    }

    private String resolvePasswordHash() {
        if (initPasswordHash != null && !initPasswordHash.isBlank()) {
            String hash = initPasswordHash.trim();
            if (!hash.startsWith("$2a$") && !hash.startsWith("$2b$") && !hash.startsWith("$2y$")) {
                log.warn("ADMIN_INIT_PASSWORD_HASH 不是 BCrypt 哈希格式，已忽略");
            } else {
                return hash;
            }
        }
        if (initPassword != null && !initPassword.isBlank()) {
            if (LEGACY_DEFAULT_PASSWORD.equals(initPassword)) {
                log.warn("ADMIN_INIT_PASSWORD 不能使用公开弱口令 admin123，已忽略");
                return null;
            }
            if (initPassword.length() < 8) {
                log.warn("ADMIN_INIT_PASSWORD 长度小于 8，建议使用更强口令");
            }
            return encoder.encode(initPassword);
        }
        return null;
    }

    /** 判断异常链是否仅表示表不存在（测试环境未建表） */
    private static boolean isMissingTableException(Throwable e) {
        Throwable cur = e;
        int depth = 0;
        while (cur != null && depth++ < 10) {
            if (cur instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("42S02".equals(state) || "42102".equals(state) || "42104".equals(state)) return true;
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("not found") || lower.contains("doesn't exist")
                        || lower.contains("does not exist") || lower.contains("unknown table")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }
}
