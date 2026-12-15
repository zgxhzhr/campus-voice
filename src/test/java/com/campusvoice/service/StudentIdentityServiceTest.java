package com.campusvoice.service;

import com.campusvoice.constant.RiskAction;
import com.campusvoice.dto.BindIdentityRequest;
import com.campusvoice.entity.StudentIdentity;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.StudentIdentityMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.vo.IdentityBindingVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** v1.2 匿名标识绑定：手机短信验证、学号/姓名/手机归一化 HMAC 判重、per-user salt 展示哈希、失败限流 */
@ExtendWith(MockitoExtension.class)
class StudentIdentityServiceTest {

    @Mock private StudentIdentityMapper identityMapper;
    @Mock private StudentUserMapper studentMapper;
    @Mock private SmsService smsService;
    @Mock private RiskControlService riskControlService;

    private MaskingService maskingService;
    private StudentIdentityService service;

    @BeforeEach
    void setUp() {
        maskingService = new MaskingService();
        ReflectionTestUtils.setField(maskingService, "pepper", "test-pepper-0123456789");
        service = new StudentIdentityService(identityMapper, studentMapper, smsService, riskControlService, maskingService);
        AuthContext.set(7L, JwtUtil.TYPE_STUDENT);
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private BindIdentityRequest req(String studentNo, String name, String phone, String code) {
        BindIdentityRequest r = new BindIdentityRequest();
        r.setStudentNo(studentNo);
        r.setName(name);
        r.setPhone(phone);
        r.setCode(code);
        return r;
    }

    @Test
    void unboundStatusReturnsFalse() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        IdentityBindingVO vo = service.status();
        assertFalse(vo.isBound());
        assertFalse(vo.isPhoneBound());
    }

    @Test
    void sendSmsCodeNormalizesPhoneAndReturnsDevCode() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        when(smsService.sendCode("13800138000")).thenReturn("654321");

        String devCode = service.sendSmsCode("+86 138-0013-8000");

        assertEquals("654321", devCode);
        verify(riskControlService).assertSmsCodeSendAllowed(7L);
        verify(riskControlService).record(RiskAction.SEND_SMS_CODE, 7L);
    }

    @Test
    void sendSmsCodeRejectsInvalidPhone() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.sendSmsCode("12345"));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        verify(smsService, never()).sendCode(anyString());
    }

    @Test
    void bindNormalizesIdentityUsesGlobalHmacAndPerUserSaltDisplayHash() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        when(identityMapper.selectByStudentNoHmac(anyString())).thenReturn(null);
        when(identityMapper.selectByPhoneHmac(anyString())).thenReturn(null);
        StudentUser user = new StudentUser();
        user.setId(7L);
        user.setSalt("user-salt-7");
        when(studentMapper.selectById(7L)).thenReturn(user);

        IdentityBindingVO vo = service.bind(req(" 2023a001 ", "张 三", "+86 138-0013-8000", "123456"));

        verify(smsService).verifyCode("13800138000", "123456");
        ArgumentCaptor<StudentIdentity> captor = ArgumentCaptor.forClass(StudentIdentity.class);
        verify(identityMapper).insert(captor.capture());
        StudentIdentity row = captor.getValue();
        assertEquals(7L, row.getStudentUserId());
        assertEquals(maskingService.hmacIdentity("student_no", "2023A001"), row.getStudentNoHmac());
        assertEquals(maskingService.hmacIdentity("name", "张三"), row.getNameHmac());
        assertEquals(maskingService.hmacIdentity("phone", "13800138000"), row.getPhoneHmac());
        assertEquals(maskingService.hashForDisplay("phone", "13800138000", "user-salt-7"), row.getPhoneDisplayHash());
        assertNotEquals(row.getPhoneHmac(), row.getPhoneDisplayHash());
        verify(riskControlService).record(RiskAction.IDENTITY_BIND_SUCCESS, 7L);

        assertTrue(vo.isBound());
        assertTrue(vo.isStudentNoBound());
        assertTrue(vo.isNameBound());
        assertTrue(vo.isPhoneBound());
        assertTrue(vo.getDisplayCode().startsWith("CV-"));
        assertNotNull(vo.getBoundAt());
    }

    @Test
    void bindWrongSmsCodeRecordsFailureAndDoesNotInsert() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        doThrow(new BizException(ErrorCode.BAD_REQUEST, "短信验证码错误"))
                .when(smsService).verifyCode("13800138000", "000000");

        BizException e = assertThrows(BizException.class,
                () -> service.bind(req("2023A001", "张三", "13800138000", "000000")));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        verify(riskControlService).record(eq(RiskAction.IDENTITY_BIND_FAIL), eq(7L), anyString());
        verify(identityMapper, never()).insert(any(StudentIdentity.class));
    }

    @Test
    void bindDuplicateStudentNoRejectedWithConflict() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        when(identityMapper.selectByStudentNoHmac(anyString())).thenReturn(new StudentIdentity());

        BizException e = assertThrows(BizException.class,
                () -> service.bind(req("2023A001", "张三", "13800138000", "123456")));
        assertEquals(ErrorCode.CONFLICT, e.getCode());
        assertTrue(e.getMessage().contains("学号"));
        verify(riskControlService).record(eq(RiskAction.IDENTITY_BIND_FAIL), eq(7L), anyString());
        verify(identityMapper, never()).insert(any(StudentIdentity.class));
    }

    @Test
    void bindFailRateLimitRejectsBeforeVerifyingCode() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        doThrow(new BizException(ErrorCode.TOO_MANY_REQUESTS, "绑定失败次数过多", 900L))
                .when(riskControlService).assertBindAllowed(7L);

        BizException e = assertThrows(BizException.class,
                () -> service.bind(req("2023A001", "张三", "13800138000", "123456")));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getCode());
        verify(smsService, never()).verifyCode(anyString(), anyString());
    }

    @Test
    void requireBoundReturns403WithBindingGuideWhenUnbound() {
        when(identityMapper.selectByUserId(7L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.requireBound(7L, "提交意见"));
        assertEquals(ErrorCode.FORBIDDEN, e.getCode());
        assertTrue(e.getMessage().contains("绑定"));
    }

    @Test
    void bannedStudentIsBlockedBeforeBindingCheck() {
        StudentUser banned = new StudentUser();
        banned.setId(7L);
        banned.setBanned(true);
        when(studentMapper.selectById(7L)).thenReturn(banned);
        BizException e = assertThrows(BizException.class, () -> service.requireBound(7L, "提交意见"));
        assertEquals(ErrorCode.FORBIDDEN, e.getCode());
        assertTrue(e.getMessage().contains("封禁"));
        verify(identityMapper, never()).selectByUserId(anyLong());
    }
}
