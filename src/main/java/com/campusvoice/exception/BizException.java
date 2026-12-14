package com.campusvoice.exception;

import lombok.Getter;

/** 业务异常：携带错误码与消息，由全局异常处理器转换为 ApiResponse */
@Getter
public class BizException extends RuntimeException {
    private final int code;
    public BizException(int code, String message) { super(message); this.code = code; }
    public BizException(String message) { this(400, message); }
}
