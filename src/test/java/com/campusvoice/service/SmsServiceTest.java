package com.campusvoice.service;

import com.campusvoice.entity.SmsCode;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.SmsCodeMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import com.sun.net.httpserver.HttpServer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 短信验证码：dev 回显 / 非 dev 无网关 503 清理 / 错误次数作废 / 一次性消费 */
@ExtendWith(MockitoExtension.class)
class SmsServiceTest {

    @Mock private SmsCodeMapper smsCodeMapper;
    @Mock private Environment environment;

    private MaskingService maskingService;
    private SmsService smsService;

    @BeforeEach
    void setUp() {
        maskingService = new MaskingService();
        ReflectionTestUtils.setField(maskingService, "pepper", "test-pepper-0123456789");
        smsService = new SmsService(smsCodeMapper, maskingService, environment);
        ReflectionTestUtils.setField(smsService, "webhookUrl", "");
        ReflectionTestUtils.setField(smsService, "apiKey", "");
        ReflectionTestUtils.setField(smsService, "devShowCode", true);
        ReflectionTestUtils.setField(smsService, "ttlMinutes", 10);
        ReflectionTestUtils.setField(smsService, "cooldownSeconds", 60);
        ReflectionTestUtils.setField(smsService, "maxAttempts", 5);
    }

    @Test
    void devProfileReturnsDevCodeAndStoresOnlyHmacPhone() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        when(smsCodeMapper.selectOne(any())).thenReturn(null);
        when(smsCodeMapper.insert(any(SmsCode.class))).thenAnswer(inv -> {
            SmsCode row = inv.getArgument(0);
            row.setId(1L);
            return 1;
        });

        String devCode = smsService.sendCode("13800138000");

        assertNotNull(devCode);
        assertTrue(devCode.matches("^\\d{6}$"));
        ArgumentCaptor<SmsCode> captor = ArgumentCaptor.forClass(SmsCode.class);
        verify(smsCodeMapper).insert(captor.capture());
        assertEquals(maskingService.hmacIdentity("phone", "13800138000"), captor.getValue().getPhoneHmac());
        assertNotEquals("13800138000", captor.getValue().getPhoneHmac());
        assertEquals(0, captor.getValue().getAttempts());
        verify(environment).acceptsProfiles(any(Profiles.class));
    }

    @Test
    void nonDevWithoutGatewayReturns503AndCleansRecord() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        when(smsCodeMapper.selectOne(any())).thenReturn(null);
        when(smsCodeMapper.insert(any(SmsCode.class))).thenAnswer(inv -> {
            SmsCode row = inv.getArgument(0);
            row.setId(2L);
            return 1;
        });

        BizException e = assertThrows(BizException.class, () -> smsService.sendCode("13800138000"));
        assertEquals(ErrorCode.SERVICE_UNAVAILABLE, e.getCode());
        verify(smsCodeMapper).deleteById(2L);
    }

    @Test
    void fifthWrongCodeInvalidatesSmsCodeWith429() {
        SmsCode row = new SmsCode();
        row.setId(3L);
        row.setPhoneHmac(maskingService.hmacIdentity("phone", "13800138000"));
        row.setCodeHash(maskingService.hmacCode("123456"));
        row.setAttempts(0);
        row.setUsed(false);
        row.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        when(smsCodeMapper.selectOne(any())).thenReturn(row);
        SmsCode latest = new SmsCode();
        latest.setId(3L);
        latest.setAttempts(5);
        when(smsCodeMapper.selectById(3L)).thenReturn(latest);

        BizException e = assertThrows(BizException.class, () -> smsService.verifyCode("13800138000", "000000"));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getCode());
        verify(smsCodeMapper).incrementAttempts(3L, 5);
    }

    @Test
    void correctCodeIsConsumedAtomicallyOnce() {
        SmsCode row = new SmsCode();
        row.setId(4L);
        row.setPhoneHmac(maskingService.hmacIdentity("phone", "13800138000"));
        row.setCodeHash(maskingService.hmacCode("123456"));
        row.setAttempts(0);
        row.setUsed(false);
        row.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        when(smsCodeMapper.selectOne(any())).thenReturn(row);
        when(smsCodeMapper.markUsed(4L)).thenReturn(1);
        assertDoesNotThrow(() -> smsService.verifyCode("13800138000", "123456"));
        verify(smsCodeMapper).markUsed(4L);

        when(smsCodeMapper.markUsed(4L)).thenReturn(0);
        BizException e = assertThrows(BizException.class, () -> smsService.verifyCode("13800138000", "123456"));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
    }

    @Test
    void aliyunSmsBuildsSignedRequestAndParsesOkResponse() throws Exception {
        AtomicReference<String> bodyRef = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            bodyRef.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"Code\":\"OK\",\"Message\":\"OK\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            SmsService aliyun = new SmsService(smsCodeMapper, maskingService, environment);
            ReflectionTestUtils.setField(aliyun, "provider", "aliyun");
            ReflectionTestUtils.setField(aliyun, "webhookUrl", "");
            ReflectionTestUtils.setField(aliyun, "devShowCode", false);
            ReflectionTestUtils.setField(aliyun, "ttlMinutes", 10);
            ReflectionTestUtils.setField(aliyun, "cooldownSeconds", 60);
            ReflectionTestUtils.setField(aliyun, "maxAttempts", 5);
            ReflectionTestUtils.setField(aliyun, "aliyunAccessKeyId", "test-ak");
            ReflectionTestUtils.setField(aliyun, "aliyunAccessKeySecret", "test-secret");
            ReflectionTestUtils.setField(aliyun, "aliyunSignName", "校园之声");
            ReflectionTestUtils.setField(aliyun, "aliyunTemplateCode", "SMS_000001");
            ReflectionTestUtils.setField(aliyun, "aliyunRegionId", "cn-hangzhou");
            ReflectionTestUtils.setField(aliyun, "aliyunEndpoint", endpoint);
            when(smsCodeMapper.selectOne(any())).thenReturn(null);
            when(smsCodeMapper.insert(any(SmsCode.class))).thenAnswer(inv -> {
                SmsCode row = inv.getArgument(0);
                row.setId(9L);
                return 1;
            });

            String devCode = aliyun.sendCode("13800138000");

            assertNull(devCode);
            String body = bodyRef.get();
            assertNotNull(body);
            assertTrue(body.contains("Action=SendSms"));
            assertTrue(body.contains("PhoneNumbers=13800138000"));
            assertTrue(body.contains("SignName=%E6%A0%A1%E5%9B%AD%E4%B9%8B%E5%A3%B0"));
            assertTrue(body.contains("TemplateCode=SMS_000001"));
            assertTrue(body.contains("TemplateParam=%7B%22code%22%3A%22"));
            assertTrue(body.contains("Signature="));
            assertTrue(body.contains("SignatureMethod=HMAC-SHA1"));
        } finally {
            server.stop(0);
        }
    }
}
