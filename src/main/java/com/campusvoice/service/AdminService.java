package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.util.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 管理员服务（F-A1）：账号密码登录 + 防爆破（5 次失败锁 30 分钟，NFR-S7）。
 * 密码 BCrypt 校验。
 */
@Service
@RequiredArgsConstructor
public class AdminService {

    private final AdminUserMapper adminMapper;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Value("${security.login-max-attempts:5}") private int maxAttempts;
    @Value("${security.lock-minutes:30}") private int lockMinutes;

    @Transactional
    public TokenResponse login(String username, String password) {
        AdminUser admin = adminMapper.selectOne(new LambdaQueryWrapper<AdminUser>()
                .eq(AdminUser::getUsername, username));
        if (admin == null) throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");

        // 锁定检查
        if (Boolean.TRUE.equals(admin.getLocked()) && admin.getLockedUntil() != null
                && admin.getLockedUntil().isAfter(LocalDateTime.now())) {
            long retryAfter = Math.max(1, Duration.between(LocalDateTime.now(), admin.getLockedUntil()).getSeconds());
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "账号已锁定，请稍后再试", retryAfter);
        }
        if (Boolean.TRUE.equals(admin.getLocked()) && admin.getLockedUntil() != null
                && !admin.getLockedUntil().isAfter(LocalDateTime.now())) {
            // 锁定到期，重置计数
            admin.setLocked(false);
            admin.setFailedAttempts(0);
            admin.setLockedUntil(null);
        }

        if (!encoder.matches(password, admin.getPasswordBcrypt())) {
            int failed = (admin.getFailedAttempts() == null ? 0 : admin.getFailedAttempts()) + 1;
            admin.setFailedAttempts(failed);
            if (failed >= maxAttempts) {
                admin.setLocked(true);
                admin.setLockedUntil(LocalDateTime.now().plusMinutes(lockMinutes));
            }
            adminMapper.updateById(admin);
            throw new BizException(ErrorCode.UNAUTHORIZED,
                    failed >= maxAttempts ? "连续失败 " + failed + " 次，账号锁定 " + lockMinutes + " 分钟" : "账号或密码错误");
        }

        // 登录成功，清零失败计数
        admin.setFailedAttempts(0);
        admin.setLocked(false);
        admin.setLockedUntil(null);
        adminMapper.updateById(admin);

        String token = jwtUtil.sign(admin.getId(), JwtUtil.TYPE_ADMIN, admin.getUsername());
        String refresh = jwtUtil.signRefresh(admin.getId(), JwtUtil.TYPE_ADMIN);
        return new TokenResponse(token, refresh, JwtUtil.TYPE_ADMIN);
    }
}
