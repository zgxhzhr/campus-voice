package com.campusvoice.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class EmailBlacklistServiceTest {

    @Test
    void rejectsBuiltinDisposableDomainsAndSubdomains() {
        EmailBlacklistService svc = new EmailBlacklistService();
        ReflectionTestUtils.setField(svc, "extraDomains", "");
        assertTrue(svc.isDisposable("a@mailinator.com"));
        assertTrue(svc.isDisposable("A@SUB.MAILINATOR.COM"));
        assertTrue(svc.isDisposable("x@yopmail.com"));
        assertFalse(svc.isDisposable("student@example.edu.cn"));
        assertFalse(svc.isDisposable("not-an-email"));
    }

    @Test
    void supportsConfiguredExtraDomains() {
        EmailBlacklistService svc = new EmailBlacklistService();
        ReflectionTestUtils.setField(svc, "extraDomains", "trash.example.com, spam.test");
        assertTrue(svc.isDisposable("a@trash.example.com"));
        assertTrue(svc.isDisposable("a@sub.trash.example.com"));
        assertTrue(svc.isDisposable("a@spam.test"));
        assertFalse(svc.isDisposable("a@example.com"));
    }
}
