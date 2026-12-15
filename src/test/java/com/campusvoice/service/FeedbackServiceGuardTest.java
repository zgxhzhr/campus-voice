package com.campusvoice.service;

import com.campusvoice.constant.AuditAction;
import com.campusvoice.entity.Feedback;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackReplyMapper;
import com.campusvoice.mapper.FeedbackTagMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.util.JwtUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 审查次要项回归：reject 审计记录旧状态；merge 校验源意见存在性与状态 */
@ExtendWith(MockitoExtension.class)
class FeedbackServiceGuardTest {

    @Mock private FeedbackMapper feedbackMapper;
    @Mock private FeedbackReplyMapper replyMapper;
    @Mock private FeedbackImageMapper imageMapper;
    @Mock private FeedbackTagMapper tagMapper;
    @Mock private StudentUserMapper studentMapper;
    @Mock private AiGateway aiGateway;
    @Mock private EmailService emailService;
    @Mock private MaskingService maskingService;
    @Spy private StateMachine stateMachine = new StateMachine();

    @InjectMocks private FeedbackService feedbackService;

    @AfterEach
    void clearContext() {
        AuthContext.clear();
    }

    @Test
    void rejectAuditsOldStatusBeforeTransition() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        Feedback fb = new Feedback();
        fb.setId(10L);
        fb.setStatus("PENDING");
        when(feedbackMapper.selectById(10L)).thenReturn(fb);

        feedbackService.reject(10L, "spam");

        assertEquals("REJECTED", fb.getStatus());
        verify(aiGateway).auditManual(AuditAction.REJECT, 10L, "status", "PENDING", "REJECTED:spam", 1L);
    }

    @Test
    void mergeRejectsMissingSourceAndInvalidStatus() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        Feedback target = new Feedback();
        target.setId(10L);
        target.setStatus("PENDING");
        when(feedbackMapper.selectById(10L)).thenReturn(target);

        // 源意见不存在 → 404
        BizException missing = assertThrows(BizException.class,
                () -> feedbackService.merge(10L, List.of(20L)));
        assertEquals(ErrorCode.NOT_FOUND, missing.getCode());

        // 源意见状态不允许合并（已回复）→ 400
        Feedback replied = new Feedback();
        replied.setId(30L);
        replied.setStatus("REPLIED");
        when(feedbackMapper.selectById(30L)).thenReturn(replied);
        BizException invalidStatus = assertThrows(BizException.class,
                () -> feedbackService.merge(10L, List.of(30L)));
        assertEquals(ErrorCode.BAD_REQUEST, invalidStatus.getCode());

        verify(feedbackMapper, never()).updateById(any(Feedback.class));
    }
}
