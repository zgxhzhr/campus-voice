package com.campusvoice.interceptor;

import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.util.JwtUtil;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** JWT 认证拦截器：校验 token 并写入 AuthContext，按路径前缀区分学生/管理员 */
@Component
@RequiredArgsConstructor
public class JwtAuthInterceptor implements HandlerInterceptor {
    private final JwtUtil jwtUtil;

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
        AuthContext.set(jwtUtil.userId(claims), type);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest req, HttpServletResponse resp, Object handler, Exception ex) {
        AuthContext.clear();
    }
}
