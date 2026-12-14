package com.campusvoice.vo;

import lombok.Data;
import java.time.Instant;

/** 统一响应包装：{@code {code, message, data, timestamp}} */
@Data
public class ApiResponse<T> {
    private int code;
    private String message;
    private T data;
    private long timestamp;

    public static <T> ApiResponse<T> ok(T data) {
        ApiResponse<T> r = new ApiResponse<>();
        r.setCode(0); r.setMessage("ok"); r.setData(data);
        r.setTimestamp(Instant.now().toEpochMilli());
        return r;
    }
    public static ApiResponse<Void> ok() { return ok(null); }
    public static <T> ApiResponse<T> fail(int code, String message) {
        ApiResponse<T> r = new ApiResponse<>();
        r.setCode(code); r.setMessage(message);
        r.setTimestamp(Instant.now().toEpochMilli());
        return r;
    }
}
