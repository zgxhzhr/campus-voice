package com.campusvoice.exception;

import lombok.Getter;

/** 业务异常：携带错误码与消息，由全局异常处理器转换为 ApiResponse */
@Getter
public class BizException extends RuntimeException {
    private final int code;
    /** 仅 429 使用：写入 Retry-After 响应头的建议等待秒数（可为 null，默认 60） */
    private final Long retryAfterSeconds;

    public BizException(int code, String message) {
        this(code, message, null);
    }

    public BizException(int code, String message, Long retryAfterSeconds) {
        super(message);
        if (!ErrorCode.isValid(code)) {
            throw new IllegalArgumentException("非法的错误码（必须为 4xx/5xx）: " + code);
        }
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public BizException(String message) {
        this(ErrorCode.BAD_REQUEST, message, null);
    }
}
