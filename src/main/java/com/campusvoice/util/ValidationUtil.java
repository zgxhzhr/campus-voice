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

    /** 回复/补充内容：必填且不超过 1000 字（保留原文，不做 HTML 写时转义） */
    public static void requireReply(String s) {
        if (s == null || s.isBlank()) {
            throw new BizException("回复内容必填");
        }
        if (s.length() > 1000) {
            throw new BizException("回复内容不超过 1000 字");
        }
    }

    /** 分页参数校验：page >= 1，size 限制在 1..100，超出返回 400 */
    public static void requirePage(int page, int size) {
        if (page < 1) {
            throw new BizException("页码必须大于等于 1");
        }
        if (size < 1 || size > 100) {
            throw new BizException("每页数量必须在 1 到 100 之间");
        }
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
