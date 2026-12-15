package com.campusvoice.service;

import com.campusvoice.constant.AuditAction;
import com.campusvoice.constant.FeedbackStatus;
import com.campusvoice.dto.SubmitFeedbackRequest;
import com.campusvoice.entity.Feedback;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.campusvoice.entity.FeedbackImage;
import com.campusvoice.entity.StudentUser;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.AuthSessionMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackReplyMapper;
import com.campusvoice.mapper.FeedbackTagMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.service.ai.dto.ClassificationResult;
import com.campusvoice.service.ai.dto.EmotionResult;
import com.campusvoice.util.JwtUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
    @Mock private UploadService uploadService;
    @Mock private TransactionTemplate transactionTemplate;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private StudentIdentityService studentIdentityService;
    @Mock private RiskControlService riskControlService;
    @Mock private AuthSessionMapper authSessionMapper;
    @Spy private StateMachine stateMachine = new StateMachine();

    @InjectMocks private FeedbackService feedbackService;

    /** 单元测试不启动 Spring 上下文：手动初始化 MP Lambda 列缓存，避免 LambdaUpdateWrapper 解析失败 */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Feedback.class);
    }

    @AfterEach
    void clearContext() {
        AuthContext.clear();
    }

    @Test
    void revokePublishedEntersPublicityAndAuditsOldStatus() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        Feedback fb = new Feedback();
        fb.setId(10L);
        fb.setStatus("PENDING");
        when(feedbackMapper.selectById(10L)).thenReturn(fb);
        when(feedbackMapper.update(org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(1);

        feedbackService.revokePublished(10L, "spam");

        assertEquals(FeedbackStatus.PUBLICITY.name(), fb.getStatus());
        assertNotNull(fb.getPublicityStartAt());
        assertNotNull(fb.getPublicityUntil());
        assertNotNull(fb.getRevokedAt());
        assertEquals("spam", fb.getRevokeReason());
        verify(aiGateway).auditManual(AuditAction.REVOKE_PUBLISHED, 10L, "status", "PENDING",
                "PUBLICITY:spam", 1L);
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

    @Test
    void mergeRejectsInvalidTargetAndValidatesAllSourcesBeforeUpdating() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);

        // 目标意见状态不允许合并 → 400
        Feedback targetReplied = new Feedback();
        targetReplied.setId(10L);
        targetReplied.setStatus("REPLIED");
        when(feedbackMapper.selectById(10L)).thenReturn(targetReplied);
        BizException e = assertThrows(BizException.class, () -> feedbackService.merge(10L, List.of(20L)));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());

        // 含非法源意见时先全部校验，不产生部分更新
        Feedback target = new Feedback();
        target.setId(10L);
        target.setStatus("PENDING");
        when(feedbackMapper.selectById(10L)).thenReturn(target);
        Feedback ok = new Feedback();
        ok.setId(20L);
        ok.setStatus("PENDING");
        when(feedbackMapper.selectById(20L)).thenReturn(ok);
        Feedback bad = new Feedback();
        bad.setId(30L);
        bad.setStatus("REPLIED");
        when(feedbackMapper.selectById(30L)).thenReturn(bad);

        BizException e2 = assertThrows(BizException.class, () -> feedbackService.merge(10L, List.of(20L, 30L)));
        assertEquals(ErrorCode.BAD_REQUEST, e2.getCode());
        verify(feedbackMapper, never()).updateById(any(Feedback.class));

        // 重复源 ID 去重后只更新一次
        feedbackService.merge(10L, List.of(20L, 20L));
        verify(feedbackMapper, times(1)).updateById(ok);
        assertEquals("MERGED", ok.getStatus());
        assertEquals(10L, ok.getMergedFromId());
    }

    @Test
    void aiDraftUsesHistoricalAdminRepliesFromSameTag() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        Feedback fb = new Feedback();
        fb.setId(10L);
        fb.setTagId(2);
        fb.setTitle("t");
        fb.setContent("c");
        when(feedbackMapper.selectById(10L)).thenReturn(fb);
        when(replyMapper.selectHistoryAdminRepliesByTag(2, 10L, 20))
                .thenReturn(List.of("r1", "r2", "r1", "r3", "r4", "r5", "r6"));

        feedbackService.aiDraft(10L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(aiGateway).generateReplyDraft(eq("t c"), captor.capture(), eq(10L));
        assertEquals(List.of("r1", "r2", "r3", "r4", "r5"), captor.getValue());
    }

    @Test
    void removeImageChecksOwnershipAndDeletesObject() {
        FeedbackImage img = new FeedbackImage();
        img.setId(5L);
        img.setFeedbackId(10L);
        img.setMinioPath("p.png");
        Feedback fb = new Feedback();
        fb.setId(10L);
        fb.setStudentId(1L);
        when(imageMapper.selectById(5L)).thenReturn(img);
        when(feedbackMapper.selectById(10L)).thenReturn(fb);

        // 非所有者学生 → 403 且不删除
        AuthContext.set(2L, JwtUtil.TYPE_STUDENT);
        BizException denied = assertThrows(BizException.class, () -> feedbackService.removeImage(5L));
        assertEquals(ErrorCode.FORBIDDEN, denied.getCode());
        verify(imageMapper, never()).deleteById(anyLong());

        // 所有者学生可删，并同步删除对象
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        feedbackService.removeImage(5L);
        verify(imageMapper).deleteById(5L);
        verify(uploadService).deleteObjectQuietly("p.png");

        // 管理员可删
        AuthContext.set(9L, JwtUtil.TYPE_ADMIN);
        feedbackService.removeImage(5L);
        verify(imageMapper, times(2)).deleteById(5L);
    }

    @Test
    void submitRejectsMissingTagBeforeTransaction() {
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        SubmitFeedbackRequest req = new SubmitFeedbackRequest();
        req.setTitle("title");
        req.setContent("content");
        req.setTagId(999);
        when(tagMapper.selectById(999)).thenReturn(null);

        BizException e = assertThrows(BizException.class, () -> feedbackService.submit(req));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        verify(transactionTemplate, never()).execute(any());
        verify(feedbackMapper, never()).insert(any(Feedback.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitNullTagStoresRawTextAndUsesAiWithFeedbackId() {
        org.springframework.test.util.ReflectionTestUtils.setField(feedbackService, "dailySubmitLimit", 5);
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        SubmitFeedbackRequest req = new SubmitFeedbackRequest();
        req.setTitle("A&B <test>");
        req.setContent("食堂饭菜有垃圾 <b>");
        req.setTagId(null);

        StudentUser user = new StudentUser();
        user.setId(1L);
        when(studentMapper.selectByIdForUpdate(1L)).thenReturn(user);
        when(feedbackMapper.selectCount(any())).thenReturn(0L);
        // 执行 TransactionTemplate 回调
        doAnswer(inv -> {
            org.springframework.transaction.support.TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(org.springframework.transaction.TransactionStatus.class));
        }).when(transactionTemplate).execute(any());
        doAnswer(inv -> {
            Feedback row = inv.getArgument(0);
            row.setId(123L);
            return 1;
        }).when(feedbackMapper).insert(any(Feedback.class));

        when(aiGateway.classify(any(), eq(123L))).thenReturn(new ClassificationResult("后勤", 0.85));
        when(aiGateway.analyzeEmotion(any(), eq(123L)))
                .thenReturn(new EmotionResult("NEGATIVE", 0.9, List.of("垃圾")));
        when(aiGateway.detectSensitive(any(), eq(123L))).thenReturn(List.of("垃圾"));

        Feedback fb = feedbackService.submit(req);

        // 原文入库，不写入 HTML 实体
        assertEquals("A&B <test>", fb.getTitle());
        assertEquals("食堂饭菜有垃圾 <b>", fb.getContent());
        assertEquals(Integer.valueOf(2), fb.getTagId());
        assertEquals("NEGATIVE", fb.getEmotion());
        assertEquals(new BigDecimal("0.90"), fb.getEmotionScore());
        assertEquals("垃圾", fb.getAiFlagged());
        verify(aiGateway).classify(eq("A&B <test> 食堂饭菜有垃圾 <b>"), eq(123L));
        // M2：AI 回填只更新 AI 字段（LambdaUpdateWrapper），不得用 updateById 全字段回写覆盖管理员并发状态
        verify(feedbackMapper, never()).updateById(any(Feedback.class));
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Feedback>> captor =
                org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(feedbackMapper).update(org.mockito.ArgumentMatchers.isNull(), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertNotNull(sqlSet);
        assertTrue(sqlSet.contains("tag_id"));
        assertTrue(sqlSet.contains("emotion"));
        assertTrue(sqlSet.contains("ai_confidence"));
        assertTrue(sqlSet.contains("ai_flagged"));
        assertFalse(sqlSet.contains("status="));
        assertFalse(sqlSet.contains("title="));
        assertFalse(sqlSet.contains("content="));
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitClampsInvalidAiOutputAndRespectsConfiguredDailyLimit() {
        org.springframework.test.util.ReflectionTestUtils.setField(feedbackService, "dailySubmitLimit", 2);
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        SubmitFeedbackRequest req = new SubmitFeedbackRequest();
        req.setTitle("标题");
        req.setContent("内容");

        when(studentMapper.selectByIdForUpdate(1L)).thenReturn(new StudentUser());
        when(feedbackMapper.selectCount(any())).thenReturn(2L);
        doAnswer(inv -> {
            org.springframework.transaction.support.TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(org.springframework.transaction.TransactionStatus.class));
        }).when(transactionTemplate).execute(any());
        BizException overLimit = assertThrows(BizException.class, () -> feedbackService.submit(req));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, overLimit.getCode());
        assertTrue(overLimit.getMessage().contains("2"));

        // 低于上限：非法 AI 输出被清洗
        when(feedbackMapper.selectCount(any())).thenReturn(1L, 0L);
        doAnswer(inv -> {
            Feedback row = inv.getArgument(0);
            row.setId(321L);
            return 1;
        }).when(feedbackMapper).insert(any(Feedback.class));
        when(aiGateway.classify(any(), eq(321L))).thenReturn(new ClassificationResult("非法分类", 99.0));
        when(aiGateway.analyzeEmotion(any(), eq(321L))).thenReturn(new EmotionResult("HACK", -5.0, List.of()));
        when(aiGateway.detectSensitive(any(), eq(321L))).thenReturn(List.of());

        Feedback fb = feedbackService.submit(req);
        assertNull(fb.getTagId());
        assertEquals("NEUTRAL", fb.getEmotion());
        assertEquals(0, new BigDecimal("0.00").compareTo(fb.getEmotionScore()));
        assertTrue(fb.getAiConfidence().compareTo(BigDecimal.ONE) <= 0
                && fb.getAiConfidence().compareTo(BigDecimal.ZERO) >= 0);
    }

    @Test
    void submitUnboundReturns403BeforeTransaction() {
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        SubmitFeedbackRequest req = new SubmitFeedbackRequest();
        req.setTitle("标题");
        req.setContent("内容");
        doThrow(new BizException(ErrorCode.FORBIDDEN, "请先完成学号/姓名/手机身份绑定后再提交意见"))
                .when(studentIdentityService).requireBound(1L, "提交意见");

        BizException e = assertThrows(BizException.class, () -> feedbackService.submit(req));
        assertEquals(ErrorCode.FORBIDDEN, e.getCode());
        assertTrue(e.getMessage().contains("绑定"));
        verify(transactionTemplate, never()).execute(any());
        verify(feedbackMapper, never()).insert(any(Feedback.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitRejectsDuplicateContentWithinDedupeWindow() {
        org.springframework.test.util.ReflectionTestUtils.setField(feedbackService, "dailySubmitLimit", 5);
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        SubmitFeedbackRequest req = new SubmitFeedbackRequest();
        req.setTitle("食堂问题");
        req.setContent("内容重复测试");
        when(maskingService.hmacIdentity(eq("feedback_content"), anyString())).thenReturn("content-hmac");
        when(studentMapper.selectByIdForUpdate(1L)).thenReturn(new StudentUser());
        // 第一次 selectCount 为当日提交数 0，第二次为重复内容检查 1
        when(feedbackMapper.selectCount(any())).thenReturn(0L, 1L);
        doAnswer(inv -> {
            org.springframework.transaction.support.TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(org.springframework.transaction.TransactionStatus.class));
        }).when(transactionTemplate).execute(any());

        BizException e = assertThrows(BizException.class, () -> feedbackService.submit(req));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        assertTrue(e.getMessage().contains("重复"));
        verify(feedbackMapper, never()).insert(any(Feedback.class));
    }

    @Test
    void submitRiskQuotaExceededRejectedBeforeTransaction() {
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        SubmitFeedbackRequest req = new SubmitFeedbackRequest();
        req.setTitle("标题");
        req.setContent("内容");
        doThrow(new BizException(ErrorCode.TOO_MANY_REQUESTS, "当前网络今日提交意见次数已达上限", 3600L))
                .when(riskControlService).assertDailySubmitQuota(1L);

        BizException e = assertThrows(BizException.class, () -> feedbackService.submit(req));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getCode());
        verify(transactionTemplate, never()).execute(any());
    }

    @Test
    void revokePublishedRejectsMergedAndPublicityTargets() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        Feedback merged = new Feedback();
        merged.setId(50L);
        merged.setStatus("MERGED");
        when(feedbackMapper.selectById(50L)).thenReturn(merged);
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> feedbackService.revokePublished(50L, "r")).getCode());

        Feedback pub = new Feedback();
        pub.setId(51L);
        pub.setStatus("PUBLICITY");
        when(feedbackMapper.selectById(51L)).thenReturn(pub);
        BizException already = assertThrows(BizException.class, () -> feedbackService.revokePublished(51L, "r"));
        assertEquals(ErrorCode.BAD_REQUEST, already.getCode());
        assertTrue(already.getMessage().contains("公示"));
        verify(feedbackMapper, never()).updateById(any(Feedback.class));
    }

    @Test
    void detailAllowsSquareVisibleOthersButBlocksMergedAndExpiredPublicity() {
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        Feedback pending = new Feedback();
        pending.setId(2L);
        pending.setStudentId(9L);
        pending.setStatus("PENDING");
        when(feedbackMapper.selectById(2L)).thenReturn(pending);
        when(imageMapper.selectList(any())).thenReturn(List.of());
        assertNotNull(feedbackService.detail(2L));

        Feedback merged = new Feedback();
        merged.setId(3L);
        merged.setStudentId(9L);
        merged.setStatus("MERGED");
        when(feedbackMapper.selectById(3L)).thenReturn(merged);
        assertEquals(ErrorCode.FORBIDDEN,
                assertThrows(BizException.class, () -> feedbackService.detail(3L)).getCode());

        Feedback expiredPublicity = new Feedback();
        expiredPublicity.setId(4L);
        expiredPublicity.setStudentId(9L);
        expiredPublicity.setStatus("PUBLICITY");
        expiredPublicity.setPublicityUntil(java.time.LocalDateTime.now().minusMinutes(1));
        when(feedbackMapper.selectById(4L)).thenReturn(expiredPublicity);
        assertEquals(ErrorCode.FORBIDDEN,
                assertThrows(BizException.class, () -> feedbackService.detail(4L)).getCode());
    }

    @Test
    void supplementRejectsOthersFeedbackEvenWhenVisibleInSquare() {
        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        Feedback others = new Feedback();
        others.setId(2L);
        others.setStudentId(9L);
        others.setStatus("REPLIED");
        when(feedbackMapper.selectById(2L)).thenReturn(others);
        when(imageMapper.selectList(any())).thenReturn(List.of());
        BizException e = assertThrows(BizException.class, () -> feedbackService.supplement(2L, "补充"));
        assertEquals(ErrorCode.FORBIDDEN, e.getCode());
        assertTrue(e.getMessage().contains("他人"));
    }

    @Test
    void multipleRevocationsTriggerAutoBanAndRevokeAllSessions() {
        org.springframework.test.util.ReflectionTestUtils.setField(feedbackService, "revokeBanThreshold", 2);
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        Feedback fb = new Feedback();
        fb.setId(70L);
        fb.setStudentId(7L);
        fb.setStatus("HANDLING");
        when(feedbackMapper.selectById(70L)).thenReturn(fb);
        when(feedbackMapper.update(isNull(), any())).thenReturn(1);
        when(feedbackMapper.countRevokedByStudent(7L)).thenReturn(2L);
        when(studentMapper.ban(eq(7L), any(java.time.LocalDateTime.class), anyString())).thenReturn(1);

        feedbackService.revokePublished(70L, "多次违规");

        verify(studentMapper).ban(eq(7L), any(java.time.LocalDateTime.class), contains("2"));
        verify(authSessionMapper).revokeAll(7L, JwtUtil.TYPE_STUDENT);
        verify(aiGateway).auditManual(eq(AuditAction.BAN_USER), eq(70L), eq("studentBanned"),
                isNull(), contains("studentId=7"), eq(1L));
    }
}
