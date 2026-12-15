package com.campusvoice.util;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** 从当前 HTTP 请求提取客户端 IP 与设备标识（用于 IP/设备频控）；无请求上下文（单测直调）返回 null */
public final class RequestMetaUtil {
    private RequestMetaUtil() {}

    public static String clientIp() {
        HttpServletRequest req = currentRequest();
        if (req == null) return null;
        String xff = req.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String first = xff.split(",")[0].trim();
            if (!first.isEmpty()) return truncate(first, 64);
        }
        String realIp = req.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) return truncate(realIp.trim(), 64);
        return truncate(req.getRemoteAddr(), 64);
    }

    public static String deviceId() {
        HttpServletRequest req = currentRequest();
        if (req == null) return null;
        String device = req.getHeader("X-Device-Id");
        if (device != null && !device.isBlank()) return truncate(device.trim(), 128);
        // 未传设备头时按 UA 派生稳定设备摘要（弱标识，用于基础频控）
        String ua = req.getHeader("User-Agent");
        if (ua == null || ua.isBlank()) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(ua.getBytes(StandardCharsets.UTF_8));
            return "ua-" + HexFormat.of().formatHex(digest).substring(0, 24);
        } catch (Exception e) {
            return null;
        }
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
