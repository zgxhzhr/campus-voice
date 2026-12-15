package com.campusvoice.config;

import com.campusvoice.entity.AdminUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.mapper.AdminUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 初始管理员安全初始化（10_后端修改文档 P0-4）：
 * - 不再在 data.sql 写入公开已知的 admin/admin123；
 * - 仅当 admin_user 为空时运行，从 ADMIN_INIT_PASSWORD（或 ADMIN_INIT_PASSWORD_HASH）读取并 BCrypt 写入；
 * - 未配置时跳过并输出明确告警，不创建弱口令账号。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminInitializer implements ApplicationRunner {

    private final AdminUserMapper adminMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Value("${admin.init-username:admin}") private String initUsername;
    @Value("${admin.init-password:}") private String initPassword;
    @Value("${admin.init-password-hash:}") private String initPasswordHash;

    @Override
    public void run(ApplicationArguments args) {
        try {
            Long count = adminMapper.selectCount(null);
            if (count != null && count > 0) return;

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
        } catch (Exception e) {
            // 例如测试环境尚未建表：跳过初始化，不阻断应用启动
            log.warn("初始管理员检查/创建跳过: {}", e.getMessage());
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
            if (initPassword.length() < 8) {
                log.warn("ADMIN_INIT_PASSWORD 长度小于 8，建议使用更强口令");
            }
            return encoder.encode(initPassword);
        }
        return null;
    }
}
