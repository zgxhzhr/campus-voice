package com.campusvoice.exception;

/** 全局错误码：4xx 客户端错误，5xx 服务端错误；错误码与 HTTP 状态码一一对应 */
public final class ErrorCode {
    public static final int BAD_REQUEST = 400;
    public static final int UNAUTHORIZED = 401;
    public static final int FORBIDDEN = 403;
    public static final int NOT_FOUND = 404;
    public static final int METHOD_NOT_ALLOWED = 405;
    /** 冲突场景预留，当前无业务使用 */
    public static final int CONFLICT = 409;
    public static final int PAYLOAD_TOO_LARGE = 413;
    public static final int UNSUPPORTED_MEDIA_TYPE = 415;
    public static final int TOO_MANY_REQUESTS = 429;
    public static final int INTERNAL = 500;
    public static final int SERVICE_UNAVAILABLE = 503;

    private ErrorCode() {}

    /** 合法错误码范围：仅接受 4xx / 5xx */
    public static boolean isValid(int code) {
        return code >= 400 && code <= 599;
    }
}
