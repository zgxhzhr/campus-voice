package com.campusvoice.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.constant.AuditAction;
import com.campusvoice.constant.RiskAction;
import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackComment;
import com.campusvoice.entity.FeedbackUrge;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackCommentMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackUrgeMapper;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.vo.FeedbackCommentVO;
import com.campusvoice.vo.FeedbackSquareVO;
import com.campusvoice.vo.UrgeVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** v1.2 意见广场：代催（附议提权/唯一/不可代催自己/只读公示期）、评论与管理、权重排序字段 */
@ExtendWith(MockitoExtension.class)
class FeedbackInteractionServiceTest {

    @Mock private FeedbackMapper feedbackMapper;
    @Mock private FeedbackUrgeMapper urgeMapper;
    @Mock private FeedbackCommentMapper commentMapper;
    @Mock private StudentIdentityService identityService;
    @Mock private RiskControlService riskControlService;
    @Mock private AiGateway aiGateway;

    private FeedbackInteractionService service;

    @BeforeEach
    void setUp() {
        service = new FeedbackInteractionService(feedbackMapper, urgeMapper, commentMapper,
                identityService, riskControlService, aiGateway);
        AuthContext.set(7L, JwtUtil.TYPE_STUDENT);
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private Feedback fb(long id, long studentId, String status) {
        Feedback f = new Feedback();
        f.setId(id);
        f.setStudentId(studentId);
        f.setStatus(status);
        f.setUrgeCount(0);
        f.setCommentCount(0);
        return f;
    }

    @Test
    void unboundStudentCannotUrgeOrComment() {
        doThrow(new BizException(ErrorCode.FORBIDDEN, "请先完成学号/姓名/手机身份绑定后再代催"))
                .when(identityService).requireBound(7L, "代催");
        BizException e = assertThrows(BizException.class, () -> service.urge(1L));
        assertEquals(ErrorCode.FORBIDDEN, e.getCode());
        verify(feedbackMapper, never()).selectById(anyLong());

        doThrow(new BizException(ErrorCode.FORBIDDEN, "请先完成学号/姓名/手机身份绑定后再评论"))
                .when(identityService).requireBound(7L, "评论");
        BizException c = assertThrows(BizException.class, () -> service.addStudentComment(1L, "评论"));
        assertEquals(ErrorCode.FORBIDDEN, c.getCode());
        verify(commentMapper, never()).insert(any(FeedbackComment.class));
    }

    @Test
    void urgeOwnFeedbackIsRejected() {
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 7L, "PENDING"));
        BizException e = assertThrows(BizException.class, () -> service.urge(1L));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        assertTrue(e.getMessage().contains("自己"));
        verify(urgeMapper, never()).insert(any(FeedbackUrge.class));
    }

    @Test
    void urgeSuccessInsertsUniqueRecordAndIncrementsCountForWeight() {
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"));
        when(urgeMapper.selectCount(any())).thenReturn(0L);
        Feedback latest = fb(1L, 9L, "PENDING");
        latest.setUrgeCount(3);
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"), latest);

        UrgeVO vo = service.urge(1L);

        assertTrue(vo.isUrged());
        assertEquals(3, vo.getUrgeCount());
        assertEquals(1L, vo.getFeedbackId());
        verify(urgeMapper).insert(any(FeedbackUrge.class));
        verify(feedbackMapper).incrementUrgeCount(1L);
        verify(riskControlService).record(RiskAction.URGE_FEEDBACK, 7L);
    }

    @Test
    void urgeDuplicateAndNonInteractableStatusRejected() {
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"));
        when(urgeMapper.selectCount(any())).thenReturn(1L);
        BizException dup = assertThrows(BizException.class, () -> service.urge(1L));
        assertEquals(ErrorCode.BAD_REQUEST, dup.getCode());
        assertTrue(dup.getMessage().contains("已代催"));

        reset(urgeMapper);
        when(feedbackMapper.selectById(2L)).thenReturn(fb(2L, 9L, "PUBLICITY"));
        BizException pub = assertThrows(BizException.class, () -> service.urge(2L));
        assertEquals(ErrorCode.BAD_REQUEST, pub.getCode());
        verify(urgeMapper, never()).insert(any(FeedbackUrge.class));
    }

    @Test
    void squareMapsUrgeWeightCommentCountAndUrgedByMe() {
        Feedback f1 = fb(1L, 7L, "PENDING");
        f1.setUrgeCount(5);
        f1.setCommentCount(2);
        Feedback f2 = fb(2L, 9L, "REPLIED");
        f2.setUrgeCount(1);
        when(feedbackMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Feedback> p = inv.getArgument(0);
            p.setRecords(List.of(f1, f2));
            p.setTotal(2);
            return p;
        });
        FeedbackUrge u = new FeedbackUrge();
        u.setFeedbackId(1L);
        u.setStudentId(7L);
        when(urgeMapper.selectList(any())).thenReturn(List.of(u));

        IPage<FeedbackSquareVO> result = service.square(1, 10, null, null, "hot");

        assertEquals(2, result.getRecords().size());
        FeedbackSquareVO v1 = result.getRecords().get(0);
        assertEquals(5, v1.getUrgeCount());
        assertEquals(2, v1.getCommentCount());
        assertTrue(v1.isUrgedByMe());
        assertTrue(v1.isMine());
        assertFalse(result.getRecords().get(1).isUrgedByMe());
        assertFalse(result.getRecords().get(1).isMine());
    }

    @Test
    void squareRejectsInvalidSortAndStatus() {
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> service.square(1, 10, null, null, "random")).getCode());
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> service.square(1, 10, null, "UNKNOWN", "hot")).getCode());
    }

    @Test
    void studentCommentIncrementsCountAndReturnsAnonymousLabel() {
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"));
        doAnswer(inv -> { FeedbackComment c = inv.getArgument(0); c.setId(11L); return 1; })
                .when(commentMapper).insert(any(FeedbackComment.class));

        FeedbackCommentVO vo = service.addStudentComment(1L, "附议，尽快处理");

        assertEquals("STUDENT", vo.getAuthorRole());
        assertEquals("匿名同学#0007", vo.getAuthorLabel());
        assertEquals("附议，尽快处理", vo.getContent());
        assertTrue(vo.isMine());
        verify(feedbackMapper).incrementCommentCount(1L);
        verify(riskControlService).record(RiskAction.COMMENT_FEEDBACK, 7L);
    }

    @Test
    void studentCommentOnPublicityOrClosedRejected() {
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PUBLICITY"));
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BizException.class, () -> service.addStudentComment(1L, "评论")).getCode());
        verify(commentMapper, never()).insert(any(FeedbackComment.class));
    }

    @Test
    void adminCanCommentAndDeleteWithAudit() {
        AuthContext.set(1L, JwtUtil.TYPE_ADMIN);
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"));
        doAnswer(inv -> { FeedbackComment c = inv.getArgument(0); c.setId(21L); return 1; })
                .when(commentMapper).insert(any(FeedbackComment.class));

        FeedbackCommentVO vo = service.addAdminComment(1L, "已转交后勤部门");
        assertEquals("ADMIN", vo.getAuthorRole());
        assertEquals("管理员", vo.getAuthorLabel());
        assertTrue(vo.isMine());
        verify(aiGateway).auditManual(AuditAction.COMMENT, 1L, "comment", null, "已转交后勤部门", 1L);

        FeedbackComment c = new FeedbackComment();
        c.setId(21L);
        c.setFeedbackId(1L);
        c.setAuthorRole("STUDENT");
        c.setAuthorId(7L);
        c.setContent("附议");
        when(commentMapper.selectById(21L)).thenReturn(c);
        service.deleteAdminComment(1L, 21L);
        verify(commentMapper).deleteById(21L);
        verify(feedbackMapper).decrementCommentCount(1L);
        verify(aiGateway).auditManual(AuditAction.DELETE_COMMENT, 1L, "comment", "附议", null, 1L);
    }

    @Test
    void studentCannotDeleteOthersComment() {
        FeedbackComment c = new FeedbackComment();
        c.setId(21L);
        c.setFeedbackId(1L);
        c.setAuthorRole("STUDENT");
        c.setAuthorId(9L);
        when(commentMapper.selectById(21L)).thenReturn(c);
        BizException e = assertThrows(BizException.class, () -> service.deleteStudentComment(1L, 21L));
        assertEquals(ErrorCode.FORBIDDEN, e.getCode());
        verify(commentMapper, never()).deleteById(anyLong());
    }

    @Test
    void commentsPaginatesAndHidesAuthorId() {
        FeedbackComment c = new FeedbackComment();
        c.setId(1L);
        c.setFeedbackId(1L);
        c.setAuthorRole("STUDENT");
        c.setAuthorId(7L);
        c.setContent("hi");
        c.setCreatedAt(LocalDateTime.now());
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"));
        when(commentMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<FeedbackComment> p = inv.getArgument(0);
            p.setRecords(List.of(c));
            p.setTotal(1);
            return p;
        });
        IPage<FeedbackCommentVO> result = service.comments(1L, 1, 10);
        assertEquals(1, result.getRecords().size());
        assertEquals("匿名同学#0007", result.getRecords().get(0).getAuthorLabel());
        assertTrue(result.getRecords().get(0).isMine());
    }

    @Test
    void commentsMarkOthersCommentNotMine() {
        FeedbackComment other = new FeedbackComment();
        other.setId(2L);
        other.setFeedbackId(1L);
        other.setAuthorRole("STUDENT");
        other.setAuthorId(99L);
        other.setContent("别人的评论");
        other.setCreatedAt(LocalDateTime.now());
        when(feedbackMapper.selectById(1L)).thenReturn(fb(1L, 9L, "PENDING"));
        when(commentMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<FeedbackComment> p = inv.getArgument(0);
            p.setRecords(List.of(other));
            p.setTotal(1);
            return p;
        });
        IPage<FeedbackCommentVO> result = service.comments(1L, 1, 10);
        assertFalse(result.getRecords().get(0).isMine());
        assertEquals("匿名同学#0099", result.getRecords().get(0).getAuthorLabel());
    }
}
