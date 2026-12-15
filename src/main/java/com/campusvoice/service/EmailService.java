package com.campusvoice.service;

import com.campusvoice.entity.EmailCode;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.EmailCodeMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 邮件服务（F-B5）：验证码发送/校验 + 回复通知。
 * 降级（NFR-A3）：SMTP 不可用时，开发环境直接把验证码写入日志并返回给前端。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    private final JavaMailSender mailSender;
    private final EmailCodeMapper emailCodeMapper;
    private final MaskingService maskingService;
    private final EncryptionService encryptionService;

    @Value("${spring.mail.username:}") private String fromAddress;
    @Value("${mail.dev-show-code:true}") private boolean devShowCode;
    @Value("${security.verify-code-ttl-minutes:10}") private int ttlMinutes;
    @Value("${security.verify-code-cooldown-seconds:60}") private int cooldownSeconds;
    @Value("${security.verify-code-max-attempts:5}") private int maxAttempts;

    /** 同一邮箱验证码连续校验失败次数（内存计数，成功/重发即清零；超限后作废该验证码） */
    private final Map<String, AtomicInteger> failedAttempts = new ConcurrentHashMap<>();

    /** 发送验证码，返回验证码本身（dev 模式前端展示用；生产返回 null） */
    public String sendVerifyCode(String email) {
        String emailHash = maskingService.hashUnsalted(email);

        // 60s 冷却：查最近一条未过期的验证码
        EmailCode recent = emailCodeMapper.selectOne(new LambdaQueryWrapper<EmailCode>()
                .eq(EmailCode::getEmailHash, emailHash)
                .orderByDesc(EmailCode::getCreatedAt)
                .last("LIMIT 1"));
        if (recent != null && recent.getCreatedAt().isAfter(LocalDateTime.now().minusSeconds(cooldownSeconds))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    "发送过于频繁，请 " + cooldownSeconds + " 秒后再试", (long) cooldownSeconds);
        }
        failedAttempts.remove(emailHash);

        String code = String.format("%06d", new SecureRandom().nextInt(1_000_000));
        EmailCode row = new EmailCode();
        row.setEmailHash(emailHash);
        row.setCodeHash(hashCode(code));
        row.setExpiresAt(LocalDateTime.now().plusMinutes(ttlMinutes));
        row.setUsed(false);
        emailCodeMapper.insert(row);

        String text = "【CampusVoice】您的验证码是 " + code + "，" + ttlMinutes + " 分钟内有效。";
        boolean sent = trySend(email, "CampusVoice 邮箱验证码", text);
        if (!sent && devShowCode) {
            log.warn("[开发降级] SMTP 不可用，验证码={}（邮箱 {}）", code, email);
            return code;
        }
        return null;
    }

    /** 校验验证码（10 分钟有效、一次性） */
    public void verifyCode(String email, String code) {
        String emailHash = maskingService.hashUnsalted(email);
        EmailCode row = emailCodeMapper.selectOne(new LambdaQueryWrapper<EmailCode>()
                .eq(EmailCode::getEmailHash, emailHash)
                .eq(EmailCode::getUsed, false)
                .orderByDesc(EmailCode::getCreatedAt)
                .last("LIMIT 1"));
        if (row == null || row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException("验证码已过期，请重新发送");
        }
        if (!hashCode(code).equals(row.getCodeHash())) {
            int attempts = failedAttempts.computeIfAbsent(emailHash, k -> new AtomicInteger()).incrementAndGet();
            if (attempts >= maxAttempts) {
                row.setUsed(true);
                emailCodeMapper.updateById(row);
                failedAttempts.remove(emailHash);
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "验证码错误次数过多，请重新获取", (long) cooldownSeconds);
            }
            throw new BizException("验证码错误");
        }
        row.setUsed(true);
        emailCodeMapper.updateById(row);
        failedAttempts.remove(emailHash);
    }

    /** 回复通知（解密邮箱 -> 发信），失败仅告警不影响主流程 */
    public void notifyReply(StudentUser user, String feedbackTitle) {
        String email = encryptionService.decrypt(user.getEmailCipher(), user.getEmailIv());
        if (email == null) return;
        String text = "【CampusVoice】您提交的意见「" + feedbackTitle + "」已有新回复，请登录查看。";
        if (!trySend(email, "CampusVoice 回复通知", text)) {
            log.warn("[降级] 回复通知邮件发送失败，邮箱已脱敏留痕，不影响回复流程");
        }
    }

    /** 尝试发信，返回是否成功 */
    private boolean trySend(String to, String subject, String text) {
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(fromAddress == null || fromAddress.isBlank() ? "noreply@campusvoice.local" : fromAddress);
            msg.setTo(to);
            msg.setSubject(subject);
            msg.setText(text);
            mailSender.send(msg);
            return true;
        } catch (Exception e) {
            log.warn("邮件发送失败（将走降级）: {}", e.getMessage());
            return false;
        }
    }

    private String hashCode(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
