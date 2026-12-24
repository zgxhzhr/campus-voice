package com.campusvoice.config;

import com.campusvoice.interceptor.JwtAuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

/** Web 配置：CORS 白名单 + JWT 拦截器注册（白名单：认证接口与健康检查） */
@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {
    private final JwtAuthInterceptor jwtAuthInterceptor;

    /** 允许跨域的来源白名单，逗号分隔；默认仅本地 Vite 开发端口 */
    @Value("${cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private String allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        registry.addMapping("/**")
                .allowedOriginPatterns(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                // 让跨域前端能读取 429 的 Retry-After 与 401 的 WWW-Authenticate
                .exposedHeaders("Retry-After", "WWW-Authenticate")
                .allowCredentials(true)
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwtAuthInterceptor)
                .addPathPatterns("/api/v1/student/**", "/api/v1/admin/**")
                .excludePathPatterns(
                        "/api/v1/student/auth/send-code",
                        "/api/v1/student/auth/verify-code",
                        // v1.3 手机号/邮箱登录（验证码发送、验证码登录、密码登录）
                        "/api/v1/student/auth/login/code/send",
                        "/api/v1/student/auth/login/code",
                        "/api/v1/student/auth/login/password",
                        "/api/v1/student/auth/register",
                        // 刷新接口由 body 中的 refresh token 完成认证，不依赖 Authorization 头
                        "/api/v1/student/auth/refresh-token",
                        "/api/v1/admin/auth/login",
                        "/api/v1/admin/auth/refresh-token",
                        "/actuator/**"
                );
    }
}
