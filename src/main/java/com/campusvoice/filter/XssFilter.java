package com.campusvoice.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import java.io.IOException;

/**
 * XSS 过滤（NFR-S6）：对请求参数做 HTML 实体转义。
 * 注意：JSON body 的转义在 DTO/Service 层用 ValidationUtil.escapeHtml 处理。
 */
@Component
public class XssFilter implements Filter {
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (request instanceof HttpServletRequest httpReq) {
            chain.doFilter(new XssRequestWrapper(httpReq), response);
        } else {
            chain.doFilter(request, response);
        }
    }
}
