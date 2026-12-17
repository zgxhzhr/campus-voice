package com.campusvoice.interceptor;

import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AuthSessionMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.LocalDateTime;

/** JWT 认证拦截器：校验 token 并写入 AuthContext，按路径前缀强制校验学生/管理员域 */
@Component
@RequiredArgsConstructor
public class JwtAuthInterceptor implements HandlerInterceptor {
    private final JwtUtil jwtUtil;
    private final AdminUserMapper adminMapper;
    private final StudentUserMapper studentUserMapper;
    private final AuthSessionMapper authSessionMapper;

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse resp, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(req.getMethod())) return true;
        String header = req.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "缺少或格式错误的 Authorization 头");
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(header.substring(7));
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "token 无效或已过期");
        }
        String type = jwtUtil.type(claims);
        if (!JwtUtil.TYPE_STUDENT.equals(type) && !JwtUtil.TYPE_ADMIN.equals(type)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "token 类型无效");
        }
        // 按路径域校验角色，禁止学生 token 访问管理端（及反之）
        String uri = req.getRequestURI();
        if (uri.startsWith("/api/v1/admin/") && !JwtUtil.TYPE_ADMIN.equals(type)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限访问管理端接口");
        }
        if (uri.startsWith("/api/v1/student/") && !JwtUtil.TYPE_STUDENT.equals(type)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限访问学生端接口");
        }
        Long userId = jwtUtil.userId(claims);
        // access token 携带 sid 时实时校验会话状态：退出登录/封禁/强制下线的会话立即失效（不必等 token 自然过期）
        String sid = jwtUtil.sessionId(claims);
        if (sid != null && !sid.isBlank() && authSessionMapper != null) {
            AuthSession session = authSessionMapper.selectBySessionId(sid);
            if (session == null
                    || Boolean.TRUE.equals(session.getRevoked())
                    || !userId.equals(session.getUserId())
                    || !type.equals(session.getUserType())
                    || session.getExpiresAt() == null
                    || !session.getExpiresAt().isAfter(LocalDateTime.now())) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录已失效，请重新登录");
            }
        }
        // 管理员 access token 吊销兜底：账号已删除/锁定（含旧弱口令停用、异常锁定）立即失效，不必等 12 小时过期
        if (JwtUtil.TYPE_STUDENT.equals(type) && studentUserMapper != null) {
            StudentUser student = studentUserMapper.selectById(userId);
            if (student != null && Boolean.TRUE.equals(student.getBanned())) {
                throw new BizException(ErrorCode.FORBIDDEN, "账号已被封禁，请联系管理员");
            }
        }
        if (JwtUtil.TYPE_ADMIN.equals(type)) {
            AdminUser admin = adminMapper.selectById(userId);
            if (admin == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "管理员账号不存在或已失效，请重新登录");
            }
            if (Boolean.TRUE.equals(admin.getLocked())
                    && (admin.getLockedUntil() == null || admin.getLockedUntil().isAfter(LocalDateTime.now()))) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "管理员账号已被锁定，请稍后再试");
            }
        }
        AuthContext.set(userId, type);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest req, HttpServletResponse resp, Object handler, Exception ex) {
        AuthContext.clear();
    }
}
