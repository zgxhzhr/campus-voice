package com.campusvoice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 一次性/临时邮箱域名黑名单：降低批量注册刷提交风险。
 * 内置常见临时邮箱域名 + 可通过 security.disposable-email-domains 追加（逗号分隔，支持子域后缀匹配）。
 */
@Service
public class EmailBlacklistService {

    private static final Set<String> BUILTIN = Set.of(
            "mailinator.com", "tempmail.com", "temp-mail.org", "10minutemail.com",
            "guerrillamail.com", "guerrillamail.net", "sharklasers.com", "yopmail.com",
            "throwawaymail.com", "trashmail.com", "fakeinbox.com", "getnada.com",
            "dispostable.com", "maildrop.cc", "mintemail.com", "tempr.email",
            "spamgourmet.com", "mytrashmail.com", "mailnesia.com", "discard.email",
            "33mail.com", "emailondeck.com", "moakt.com", "tempmail.net"
    );

    @Value("${security.disposable-email-domains:}")
    private String extraDomains;

    private Set<String> extraCache;

    public boolean isDisposable(String email) {
        if (email == null) return false;
        int at = email.lastIndexOf('@');
        if (at < 0 || at == email.length() - 1) return false;
        String domain = email.substring(at + 1).trim().toLowerCase(Locale.ROOT);
        if (BUILTIN.contains(domain)) return true;
        for (String blocked : BUILTIN) {
            if (domain.endsWith("." + blocked)) return true;
        }
        for (String blocked : extra()) {
            if (domain.equals(blocked) || domain.endsWith("." + blocked)) return true;
        }
        return false;
    }

    private Set<String> extra() {
        if (extraCache != null) return extraCache;
        Set<String> set = new HashSet<>();
        if (extraDomains != null && !extraDomains.isBlank()) {
            Arrays.stream(extraDomains.split(","))
                    .map(String::trim)
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .filter(s -> !s.isEmpty())
                    .forEach(set::add);
        }
        extraCache = set;
        return set;
    }
}
