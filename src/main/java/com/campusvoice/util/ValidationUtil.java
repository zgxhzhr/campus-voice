package com.campusvoice.util;

import com.campusvoice.exception.BizException;

import java.nio.charset.StandardCharsets;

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
        if (s == null || s.length() > 254 || !s.matches("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$")) {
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

    /** 学号：归一化后 4~32 位字母/数字/下划线/短横线 */
    public static void requireStudentNo(String normalized) {
        if (normalized == null || normalized.isBlank()
                || !normalized.matches("^[0-9A-Za-z_-]{4,32}$")) {
            throw new BizException("学号格式不正确（4-32 位字母/数字）");
        }
    }

    /** 真实姓名：归一化后 2~30 位中文/拉丁字母/间隔号 */
    public static void requireRealName(String normalized) {
        if (normalized == null || normalized.isBlank()
                || !normalized.matches("^[\\p{IsHan}a-z·•]{2,30}$")) {
            throw new BizException("姓名格式不正确（2-30 位中文或字母）");
        }
    }

    /** 手机号：归一化后必须是 11 位中国大陆手机号 */
    public static void requirePhone(String normalized) {
        if (normalized == null || !normalized.matches("^1[3-9]\\d{9}$")) {
            throw new BizException("手机号格式不正确");
        }
    }

    /** 学生登录密码（新设置/修改）：8-64 位，同时包含字母和数字，UTF-8 不超过 72 字节（BCrypt 限制） */
    public static void requireStudentPassword(String s) {
        if (s == null || s.length() < 8 || s.length() > 64) {
            throw new BizException("密码需为 8-64 位，且同时包含字母和数字");
        }
        if (s.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BizException("密码过长（UTF-8 编码不超过 72 字节）");
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) hasLetter = true;
            if (Character.isDigit(c)) hasDigit = true;
        }
        if (!hasLetter || !hasDigit) {
            throw new BizException("密码需同时包含字母和数字");
        }
    }

    /** 评论内容：必填且不超过 500 字（原文存储，不写时转义） */
    public static void requireComment(String s) {        if (s == null || s.isBlank()) {
            throw new BizException("评论内容必填");
        }
        if (s.length() > 500) {
            throw new BizException("评论内容不超过 500 字");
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
