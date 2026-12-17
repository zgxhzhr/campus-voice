package com.campusvoice.filter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 基础安全响应头（登录安全加固）：
 * - 禁止 MIME 嗅探 / 页面被 iframe 嵌套 / 泄露 Referer 与设备权限；
 * - API 响应一律 no-store，避免浏览器/代理缓存含 token、验证码与个人信息的响应。
 */
@Component
public class SecurityHeadersFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (response instanceof HttpServletResponse http) {
            http.setHeader("X-Content-Type-Options", "nosniff");
            http.setHeader("X-Frame-Options", "DENY");
            http.setHeader("Referrer-Policy", "no-referrer");
            http.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
            if (request instanceof HttpServletRequest httpReq
                    && httpReq.getRequestURI() != null
                    && httpReq.getRequestURI().startsWith("/api/")) {
                http.setHeader("Cache-Control", "no-store");
                http.setHeader("Pragma", "no-cache");
            }
        }
        chain.doFilter(request, response);
    }
}
