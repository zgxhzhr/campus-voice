package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.entity.EmailCode;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.event.ReplyCreatedEvent;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.EmailCodeMapper;
import com.campusvoice.mapper.StudentUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.security.SecureRandom;
import java.time.LocalDateTime;

/**
 * 邮件服务（F-B5）：验证码发送/校验 + 回复通知。
 *
 * 修复（10_后端修改文档 P0-2/P0-3/P2-1/P1-4）：
 * - 验证码错误次数持久化到 email_code.attempts 并由原子 SQL 累加；校验方法使用独立事务且业务异常不回滚，
 *   超限作废无条件落库（避免被外层事务回滚后无限试错，支持多实例共享）；
 * - 验证码哈希改为 HMAC-SHA256(pepper, code)，校验使用常量时间比较；
 * - 默认不回显验证码：仅 dev profile 且显式 MAIL_DEV_SHOW_CODE=true 时可回显，且日志不打印明文；
 *   发送失败且不允许回显时返回 503，不再谎报成功；
 * - 回复邮件在事务提交后发送，捕获全部异常只记录告警，不影响回复主流程。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JavaMailSender mailSender;
    private final EmailCodeMapper emailCodeMapper;
    private final MaskingService maskingService;
    private final EncryptionService encryptionService;
    private final StudentUserMapper studentUserMapper;
    private final Environment environment;

    @Value("${spring.mail.username:}") private String fromAddress;
    @Value("${mail.dev-show-code:false}") private boolean devShowCode;
    @Value("${security.verify-code-ttl-minutes:10}") private int ttlMinutes;
    @Value("${security.verify-code-cooldown-seconds:60}") private int cooldownSeconds;
    @Value("${security.verify-code-max-attempts:5}") private int maxAttempts;

    /** 发送验证码；仅 dev profile 且显式开启时返回验证码明文（前端开发展示用），否则返回 null */
    public String sendVerifyCode(String email) {
        String emailHash = maskingService.hashUnsalted(MaskingService.normalizeEmail(email));

        // 冷却：查最近一条验证码
        EmailCode recent = emailCodeMapper.selectOne(new LambdaQueryWrapper<EmailCode>()
                .eq(EmailCode::getEmailHash, emailHash)
                .orderByDesc(EmailCode::getCreatedAt)
                .last("LIMIT 1"));
        if (recent != null && recent.getCreatedAt() != null
                && recent.getCreatedAt().isAfter(LocalDateTime.now().minusSeconds(cooldownSeconds))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    "发送过于频繁，请 " + cooldownSeconds + " 秒后再试", (long) cooldownSeconds);
        }

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        EmailCode row = new EmailCode();
        row.setEmailHash(emailHash);
        row.setCodeHash(maskingService.hmacCode(code));
        row.setAttempts(0);
        row.setExpiresAt(LocalDateTime.now().plusMinutes(ttlMinutes));
        row.setUsed(false);
        emailCodeMapper.insert(row);

        String text = "【CampusVoice】您的验证码是 " + code + "，" + ttlMinutes + " 分钟内有效。";
        boolean sent = trySend(email, "CampusVoice 邮箱验证码", text);
        if (!sent) {
            if (canShowDevCode()) {
                // 不在日志中输出验证码明文
                log.warn("[开发降级] SMTP 不可用，已将验证码返回给开发环境调用方");
                return code;
            }
            // 邮件未发出：移除这条验证码，避免占用冷却时间；对调用方返回明确服务不可用
            if (row.getId() != null) {
                try { emailCodeMapper.deleteById(row.getId()); } catch (Exception ignore) { /* 清理失败不影响错误返回 */ }
            }
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "验证码邮件发送失败，请稍后重试");
        }
        return null;
    }

    /** 校验验证码（ttl 分钟有效、一次性）。独立事务提交作废状态，业务异常不回滚。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = BizException.class)
    public void verifyCode(String email, String code) {
        String emailHash = maskingService.hashUnsalted(MaskingService.normalizeEmail(email));
        EmailCode row = emailCodeMapper.selectOne(new LambdaQueryWrapper<EmailCode>()
                .eq(EmailCode::getEmailHash, emailHash)
                .eq(EmailCode::getUsed, false)
                .orderByDesc(EmailCode::getCreatedAt)
                .last("LIMIT 1"));
        if (row == null || Boolean.TRUE.equals(row.getUsed())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "验证码已过期或已作废，请重新发送");
        }
        if (row.getExpiresAt() == null || row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "验证码已过期，请重新发送");
        }
        String actualHash = maskingService.hmacCode(code);
        if (!MaskingService.constantTimeEquals(actualHash, row.getCodeHash())) {
            // 原子累加失败次数；达到上限时同一条 SQL 作废验证码，且随独立事务提交
            emailCodeMapper.incrementAttempts(row.getId(), maxAttempts);
            EmailCode latest = emailCodeMapper.selectById(row.getId());
            int attempts = latest != null && latest.getAttempts() != null ? latest.getAttempts() : 1;
            if (attempts >= maxAttempts) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "验证码错误次数过多，验证码已作废，请重新获取", (long) cooldownSeconds);
            }
            throw new BizException(ErrorCode.BAD_REQUEST, "验证码错误");
        }
        // 原子一次性消费，避免两个并发正确请求都通过 select 后重复使用
        if (emailCodeMapper.markUsed(row.getId()) == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "验证码已过期或已作废，请重新发送");
        }
        row.setUsed(true);
    }

    /**
     * 回复通知（事务提交后触发）：解密邮箱 -> 发信。
     * 解密/发信任何异常只记录告警，不影响回复主流程。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReplyCreated(ReplyCreatedEvent event) {
        try {
            if (event == null || studentUserMapper == null) return;
            StudentUser user = studentUserMapper.selectById(event.studentId());
            if (user == null) return;
            notifyReply(user, event.title());
        } catch (Exception e) {
            log.warn("回复通知处理失败（不影响回复主流程）: {}", e.getMessage());
        }
    }

    /** 回复通知（解密邮箱 -> 发信），失败仅告警不影响主流程 */
    public void notifyReply(StudentUser user, String feedbackTitle) {
        try {
            if (user == null) return;
            String email = encryptionService.decrypt(user.getEmailCipher(), user.getEmailIv());
            if (email == null || email.isBlank()) return;
            String safeTitle = sanitizeTitle(feedbackTitle);
            String text = "【CampusVoice】您提交的意见「" + safeTitle + "」已有新回复，请登录查看。";
            if (!trySend(email, "CampusVoice 回复通知", text)) {
                log.warn("[降级] 回复通知邮件发送失败，邮箱已脱敏留痕，不影响回复流程");
            }
        } catch (Exception e) {
            // 包括密文损坏导致的 SecurityException：只告警，绝不向外抛出
            log.warn("回复通知邮件处理失败（不影响回复流程）: {}", e.getMessage());
        }
    }

    private String sanitizeTitle(String title) {
        if (title == null) return "";
        String s = title.replaceAll("[\\p{Cntrl}]", " ").trim();
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }

    /** 仅 dev profile 且显式开启开关时返回验证码明文 */
    private boolean canShowDevCode() {
        return devShowCode && environment != null && environment.acceptsProfiles(Profiles.of("dev"));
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
            log.warn("邮件发送失败: {}", e.getMessage());
            return false;
        }
    }
}
