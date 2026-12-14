package com.campusvoice.filter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/** 对 query/param 值做 HTML 转义的包装器 */
public class XssRequestWrapper extends HttpServletRequestWrapper {
    public XssRequestWrapper(HttpServletRequest request) { super(request); }

    private static String clean(String s) {
        if (s == null) return null;
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    @Override public String getParameter(String name) { return clean(super.getParameter(name)); }
    @Override public String[] getParameterValues(String name) {
        String[] values = super.getParameterValues(name);
        if (values == null) return null;
        String[] out = new String[values.length];
        for (int i = 0; i < values.length; i++) out[i] = clean(values[i]);
        return out;
    }
    @Override public String getHeader(String name) { return clean(super.getHeader(name)); }
}
