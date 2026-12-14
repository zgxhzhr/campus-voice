package com.campusvoice.util;

import com.campusvoice.exception.BizException;

/** 基础输入校验：长度、邮箱格式、XSS 危险字符 */
public final class ValidationUtil {
    private ValidationUtil() {}

    public static void requireTitle(String s) {
        if (s == null || s.isBlank() || s.length() > 100) {
            throw new BizException("标题必填且不超过 100 字");
        }
    }

    public static void requireContent(String s) {
        if (s == null || s.isBlank() || s.length() > 1000) {
            throw new BizException("内容必填且不超过 1000 字");
        }
    }

    public static void requireEmail(String s) {
        if (s == null || !s.matches("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$")) {
            throw new BizException("邮箱格式不正确");
        }
    }

    public static String requireCode(String s) {
        if (s == null || !s.matches("^\\d{6}$")) {
            throw new BizException("验证码必须是 6 位数字");
        }
        return s;
    }

    /** HTML 实体转义（配合 XssFilter，防存储型 XSS） */
    public static String escapeHtml(String s) {
        if (s == null) return null;
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
