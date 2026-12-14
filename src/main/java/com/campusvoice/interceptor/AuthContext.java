package com.campusvoice.interceptor;

/** 当前请求认证上下文（ThreadLocal），由 JwtAuthInterceptor 写入 */
public final class AuthContext {
    private static final ThreadLocal<Long> USER_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> TYPE = new ThreadLocal<>();

    public static void set(Long userId, String type) {
        USER_ID.set(userId); TYPE.set(type);
    }
    public static Long userId() { return USER_ID.get(); }
    public static String type() { return TYPE.get(); }
    public static boolean isStudent() { return "STUDENT".equals(TYPE.get()); }
    public static boolean isAdmin() { return "ADMIN".equals(TYPE.get()); }
    public static void clear() { USER_ID.remove(); TYPE.remove(); }
}
