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
 *
 * 修复（10_后端修改文档 P0-1）：
 * - 失败计数/锁定改为原子 SQL 更新（AdminUserMapper.incrementFailedAttempts）；
 * - 事务显式 noRollbackFor = BizException，抛业务异常时失败记录仍提交；
 * - 锁定到期重置同样通过 SQL 落库。
 */
@Service
@RequiredArgsConstructor
public class AdminService {

    private final AdminUserMapper adminMapper;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Value("${security.login-max-attempts:5}") private int maxAttempts;
    @Value("${security.lock-minutes:30}") private int lockMinutes;

    @Transactional(noRollbackFor = BizException.class)
    public TokenResponse login(String username, String password) {
        AdminUser admin = adminMapper.selectOne(new LambdaQueryWrapper<AdminUser>()
                .eq(AdminUser::getUsername, username));
        if (admin == null) throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");

        LocalDateTime now = LocalDateTime.now();

        // 锁定检查：未到期直接拒绝
        if (Boolean.TRUE.equals(admin.getLocked()) && admin.getLockedUntil() != null
                && admin.getLockedUntil().isAfter(now)) {
            long retryAfter = Math.max(1, Duration.between(now, admin.getLockedUntil()).getSeconds());
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "账号已锁定，请稍后再试", retryAfter);
        }
        // 锁定到期：先持久化重置，避免失败路径回滚导致状态残留
        // 注意：仅在 locked=true 且锁定时间已过（或为空）时重置；未锁定的失败计数必须保留以便累计到阈值
        if (Boolean.TRUE.equals(admin.getLocked())) {
            adminMapper.resetLoginFailures(admin.getId());
            admin.setLocked(false);
            admin.setFailedAttempts(0);
            admin.setLockedUntil(null);
        }

        if (!encoder.matches(password, admin.getPasswordBcrypt())) {
            int failed = (admin.getFailedAttempts() == null ? 0 : admin.getFailedAttempts()) + 1;
            LocalDateTime lockedUntil = now.plusMinutes(lockMinutes);
            // 原子自增 + 达上限时写锁定标记
            adminMapper.incrementFailedAttempts(admin.getId(), maxAttempts, lockedUntil);
            if (failed >= maxAttempts) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "连续失败 " + failed + " 次，账号锁定 " + lockMinutes + " 分钟", (long) lockMinutes * 60);
            }
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }

        // 登录成功，清零失败计数
        adminMapper.resetLoginFailures(admin.getId());
        admin.setFailedAttempts(0);
        admin.setLocked(false);
        admin.setLockedUntil(null);

        int tokenVersion = admin.getTokenVersion() == null ? 0 : admin.getTokenVersion();
        String token = jwtUtil.sign(admin.getId(), JwtUtil.TYPE_ADMIN, admin.getUsername());
        String refresh = jwtUtil.signRefresh(admin.getId(), JwtUtil.TYPE_ADMIN, tokenVersion);
        return new TokenResponse(token, refresh, JwtUtil.TYPE_ADMIN);
    }
}
