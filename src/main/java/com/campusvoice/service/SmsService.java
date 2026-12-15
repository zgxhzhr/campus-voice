package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.entity.SmsCode;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.SmsCodeMapper;
import com.campusvoice.util.RequestMetaUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 手机短信验证码服务（身份绑定环节，手机号必填且必须验证）：
 * - 手机号仅以全局 pepper HMAC 落库（phone_hmac），不存明文；
 * - 验证码 HMAC(pepper) 哈希存储，attempts 持久化原子自增，达上限作废，一次性消费；
 * - 生产通过 SMS_WEBHOOK_URL 配置短信网关（POST JSON {phone,code}）；未配置时仅 dev profile 且显式开启
 *   sms.dev-show-code=true 才回显 devCode（日志不打印明文），否则返回 503 并清理记录。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SmsService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter ALIYUN_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private final SmsCodeMapper smsCodeMapper;
    private final MaskingService maskingService;
    private final Environment environment;

    @Value("${sms.provider:aliyun}") private String provider;
    @Value("${sms.webhook-url:}") private String webhookUrl;
    @Value("${sms.api-key:}") private String apiKey;
    @Value("${sms.dev-show-code:false}") private boolean devShowCode;
    @Value("${sms.code-ttl-minutes:10}") private int ttlMinutes;
    @Value("${sms.cooldown-seconds:60}") private int cooldownSeconds;
    @Value("${sms.max-attempts:5}") private int maxAttempts;

    // ---- 阿里云短信服务（Dysmsapi 2017-05-25，RPC 签名；key 通过环境变量注入）----
    @Value("${sms.aliyun.access-key-id:}") private String aliyunAccessKeyId;
    @Value("${sms.aliyun.access-key-secret:}") private String aliyunAccessKeySecret;
    @Value("${sms.aliyun.sign-name:}") private String aliyunSignName;
    @Value("${sms.aliyun.template-code:}") private String aliyunTemplateCode;
    @Value("${sms.aliyun.region-id:cn-hangzhou}") private String aliyunRegionId;
    @Value("${sms.aliyun.endpoint:https://dysmsapi.aliyuncs.com}") private String aliyunEndpoint;

    public int cooldownSeconds() {
        return cooldownSeconds;
    }

    /** 发送短信验证码；dev 回显模式返回验证码明文，否则返回 null（短信已发出） */
    public String sendCode(String normalizedPhone) {
        String phoneHmac = maskingService.hmacIdentity("phone", normalizedPhone);
        SmsCode recent = smsCodeMapper.selectOne(new LambdaQueryWrapper<SmsCode>()
                .eq(SmsCode::getPhoneHmac, phoneHmac)
                .orderByDesc(SmsCode::getCreatedAt)
                .last("LIMIT 1"));
        if (recent != null && recent.getCreatedAt() != null
                && recent.getCreatedAt().isAfter(LocalDateTime.now().minusSeconds(cooldownSeconds))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    "验证码发送过于频繁，请 " + cooldownSeconds + " 秒后再试", (long) cooldownSeconds);
        }

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        String ip = RequestMetaUtil.clientIp();
        String device = RequestMetaUtil.deviceId();
        SmsCode row = new SmsCode();
        row.setPhoneHmac(phoneHmac);
        row.setCodeHash(maskingService.hmacCode(code));
        row.setAttempts(0);
        row.setExpiresAt(LocalDateTime.now().plusMinutes(ttlMinutes));
        row.setUsed(false);
        row.setRequestIp(ip);
        row.setDeviceId(device);
        row.setCreatedAt(LocalDateTime.now());
        smsCodeMapper.insert(row);

        boolean sent = trySend(normalizedPhone, code);
        if (!sent) {
            if (canShowDevCode()) {
                log.warn("[开发降级] 短信网关未配置，已将短信验证码返回给开发环境调用方");
                return code;
            }
            if (row.getId() != null) {
                try { smsCodeMapper.deleteById(row.getId()); } catch (Exception ignore) { /* 清理失败不影响错误返回 */ }
            }
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "短信验证码发送失败，请稍后重试");
        }
        return null;
    }

    /** 校验短信验证码（一次性；独立事务且业务异常不回滚作废状态） */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = BizException.class)
    public void verifyCode(String normalizedPhone, String code) {
        String phoneHmac = maskingService.hmacIdentity("phone", normalizedPhone);
        SmsCode row = smsCodeMapper.selectOne(new LambdaQueryWrapper<SmsCode>()
                .eq(SmsCode::getPhoneHmac, phoneHmac)
                .eq(SmsCode::getUsed, false)
                .orderByDesc(SmsCode::getCreatedAt)
                .last("LIMIT 1"));
        if (row == null || Boolean.TRUE.equals(row.getUsed())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "短信验证码已过期或已作废，请重新发送");
        }
        if (row.getExpiresAt() == null || row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "短信验证码已过期，请重新发送");
        }
        String actualHash = maskingService.hmacCode(code);
        if (!MaskingService.constantTimeEquals(actualHash, row.getCodeHash())) {
            smsCodeMapper.incrementAttempts(row.getId(), maxAttempts);
            SmsCode latest = smsCodeMapper.selectById(row.getId());
            int attempts = latest != null && latest.getAttempts() != null ? latest.getAttempts() : 1;
            if (attempts >= maxAttempts) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "短信验证码错误次数过多，验证码已作废，请重新获取", (long) cooldownSeconds);
            }
            throw new BizException(ErrorCode.BAD_REQUEST, "短信验证码错误");
        }
        if (smsCodeMapper.markUsed(row.getId()) == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "短信验证码已过期或已作废，请重新发送");
        }
    }

    private boolean trySend(String phone, String code) {
        if (webhookUrl != null && !webhookUrl.isBlank()) {
            return sendWebhook(phone, code);
        }
        if ("aliyun".equalsIgnoreCase(provider == null ? "" : provider.trim()) && hasAliyunConfig()) {
            return sendAliyun(phone, code);
        }
        return false;
    }

    private boolean sendWebhook(String phone, String code) {
        try {
            String payload = "{\"phone\":\"" + phone + "\",\"code\":\"" + code + "\"}";
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(webhookUrl.trim()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload));
            if (apiKey != null && !apiKey.isBlank()) builder.header("Authorization", "Bearer " + apiKey.trim());
            HttpResponse<Void> resp = HTTP.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() / 100 != 2) {
                log.warn("短信网关返回 {} ts={}", resp.statusCode(), TS.format(LocalDateTime.now()));
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("短信发送失败: {}", e.getMessage());
            return false;
        }
    }

    private boolean hasAliyunConfig() {
        return notBlank(aliyunAccessKeyId) && notBlank(aliyunAccessKeySecret)
                && notBlank(aliyunSignName) && notBlank(aliyunTemplateCode);
    }

    /**
     * 阿里云短信 SendSms（Dysmsapi 2017-05-25，RPC 风格 HMAC-SHA1 签名）。
     * 配置：SMS_PROVIDER=aliyun、ALIYUN_SMS_ACCESS_KEY_ID/SECRET、ALIYUN_SMS_SIGN_NAME、ALIYUN_SMS_TEMPLATE_CODE。
     * 模板变量默认 {"code":"123456"}；成功响应 JSON `Code` 为 OK。
     */
    private boolean sendAliyun(String phone, String code) {
        try {
            Map<String, String> params = new TreeMap<>();
            params.put("AccessKeyId", aliyunAccessKeyId.trim());
            params.put("Action", "SendSms");
            params.put("Format", "JSON");
            params.put("PhoneNumbers", phone);
            params.put("RegionId", aliyunRegionId == null || aliyunRegionId.isBlank() ? "cn-hangzhou" : aliyunRegionId.trim());
            params.put("SignName", aliyunSignName.trim());
            params.put("SignatureMethod", "HMAC-SHA1");
            params.put("SignatureNonce", UUID.randomUUID().toString());
            params.put("SignatureVersion", "1.0");
            params.put("TemplateCode", aliyunTemplateCode.trim());
            params.put("TemplateParam", "{\"code\":\"" + code + "\"}");
            params.put("Timestamp", ZonedDateTime.now(ZoneOffset.UTC).format(ALIYUN_TS));
            params.put("Version", "2017-05-25");

            String canonical = params.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(e -> percentEncode(e.getKey()) + "=" + percentEncode(e.getValue()))
                    .collect(Collectors.joining("&"));
            String stringToSign = "POST&" + percentEncode("/") + "&" + percentEncode(canonical);
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec((aliyunAccessKeySecret.trim() + "&").getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            String signature = Base64.getEncoder().encodeToString(mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8)));
            String body = canonical + "&Signature=" + percentEncode(signature);

            String endpoint = aliyunEndpoint == null || aliyunEndpoint.isBlank()
                    ? "https://dysmsapi.aliyuncs.com" : aliyunEndpoint.trim();
            HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            String respBody = resp.body() == null ? "" : resp.body();
            if (resp.statusCode() / 100 != 2) {
                log.warn("阿里云短信返回 HTTP {} body={}", resp.statusCode(), abbreviate(respBody));
                return false;
            }
            if (respBody.matches("(?s).*\"Code\"\\s*:\\s*\"OK\".*")) return true;
            log.warn("阿里云短信发送失败: {}", abbreviate(respBody));
            return false;
        } catch (Exception e) {
            log.warn("阿里云短信调用异常: {}", e.getMessage());
            return false;
        }
    }

    private static String percentEncode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8)
                    .replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    private boolean canShowDevCode() {
        return devShowCode && environment != null && environment.acceptsProfiles(Profiles.of("dev"));
    }
}
