package com.campusvoice.exception;

import com.campusvoice.vo.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局异常处理：统一错误响应格式，禁止堆栈泄漏到前端。
 *
 * 约定（问题清单 A2）：
 * - 401 用真实 HTTP 401，便于前端拦截器/网关/监控统一识别登录失效；
 * - 其余业务错误（400/403/404/409/429/500/503）保持 HTTP 200 + code 非 0。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        log.warn("业务异常: code={} msg={}", e.getCode(), e.getMessage());
        return respond(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValid(MethodArgumentNotValidException e) {
        StringBuilder sb = new StringBuilder("参数校验失败: ");
        for (FieldError fe : e.getBindingResult().getFieldErrors()) {
            sb.append(fe.getField()).append("=").append(fe.getDefaultMessage()).append("; ");
        }
        return respond(ErrorCode.BAD_REQUEST, sb.toString());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArg(IllegalArgumentException e) {
        return respond(ErrorCode.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleOther(Exception e, HttpServletRequest req) {
        log.error("未处理异常 {} {}", req.getMethod(), req.getRequestURI(), e);
        return respond(ErrorCode.INTERNAL, "服务器内部错误");
    }

    /** 仅 401 用真实 HTTP 状态码，其余业务错误维持 HTTP 200 + code 约定 */
    private ResponseEntity<ApiResponse<Void>> respond(int code, String message) {
        ApiResponse<Void> body = ApiResponse.fail(code, message);
        if (code == ErrorCode.UNAUTHORIZED) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
        }
        return ResponseEntity.ok(body);
    }
}
