package com.campusvoice.service;

import com.campusvoice.entity.EmailCode;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.EmailCodeMapper;
import com.campusvoice.mapper.StudentUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** P0-3 / P1-4：非 dev 环境不回显验证码且失败返回 503；回复邮件异常不影响主流程 */
@ExtendWith(MockitoExtension.class)
class EmailServiceDevCodeTest {

    @Mock private JavaMailSender mailSender;
    @Mock private EmailCodeMapper emailCodeMapper;
    @Mock private MaskingService maskingService;
    @Mock private EncryptionService encryptionService;
    @Mock private StudentUserMapper studentUserMapper;
    @Mock private Environment environment;

    private EmailService emailService;

    @BeforeEach
    void setUp() {
        emailService = new EmailService(mailSender, emailCodeMapper, maskingService, encryptionService,
                studentUserMapper, environment);
        ReflectionTestUtils.setField(emailService, "fromAddress", "noreply@test.local");
        ReflectionTestUtils.setField(emailService, "devShowCode", true);
        ReflectionTestUtils.setField(emailService, "ttlMinutes", 10);
        ReflectionTestUtils.setField(emailService, "cooldownSeconds", 60);
        ReflectionTestUtils.setField(emailService, "maxAttempts", 5);
    }

    @Test
    void sendVerifyCodeReturns503WithoutDevCodeWhenNonDevProfileEvenIfFlagTrue() {
        when(maskingService.hashUnsalted(any())).thenReturn("hash");
        when(maskingService.hmacCode(any())).thenReturn("hmac");
        when(emailCodeMapper.selectOne(any())).thenReturn(null);
        when(emailCodeMapper.insert(any(EmailCode.class))).thenAnswer(inv -> {
            EmailCode row = inv.getArgument(0);
            row.setId(1L);
            return 1;
        });
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

        BizException ex = assertThrows(BizException.class,
                () -> emailService.sendVerifyCode("student@example.edu.cn"));
        assertEquals(ErrorCode.SERVICE_UNAVAILABLE, ex.getCode());
        // 未发出的验证码被清理，避免占用冷却时间
        verify(emailCodeMapper).deleteById(1L);
    }

    @Test
    void notifyReplySwallowsDecryptErrorAndDoesNotThrow() {
        StudentUser user = new StudentUser();
        user.setId(1L);
        user.setEmailCipher("broken");
        user.setEmailIv("broken");
        when(encryptionService.decrypt("broken", "broken")).thenThrow(new SecurityException("tampered"));

        assertDoesNotThrow(() -> emailService.notifyReply(user, "标题"));
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }
}
