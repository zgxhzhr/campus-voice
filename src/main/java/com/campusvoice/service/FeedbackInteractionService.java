package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.constant.AuditAction;
import com.campusvoice.constant.FeedbackStatus;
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
import com.campusvoice.util.ValidationUtil;
import com.campusvoice.vo.FeedbackCommentVO;
import com.campusvoice.vo.FeedbackSquareVO;
import com.campusvoice.vo.UrgeVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 意见广场互动（v1.2）：
 * - 广场列表：已发布状态（含公示期内 PUBLICITY）分页，热排序权重 = 代催数（urge_count），其次评论数、时间；
 * - 代催（附议提权）：仅已绑定学生可代催他人意见，同一意见每人一次，代催数原子计入 feedback.urge_count；
 * - 评论：已绑定学生可评论已发布意见，管理员也可评论/删除评论；评论数原子维护。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedbackInteractionService {

    private static final List<String> SQUARE_STATUSES = List.of(
            FeedbackStatus.PENDING.name(), FeedbackStatus.HANDLING.name(),
            FeedbackStatus.REPLIED.name(), FeedbackStatus.CLOSED.name(),
            FeedbackStatus.PUBLICITY.name());

    private static final Set<String> INTERACTABLE = Set.of(
            FeedbackStatus.PENDING.name(), FeedbackStatus.HANDLING.name(), FeedbackStatus.REPLIED.name());

    private final FeedbackMapper feedbackMapper;
    private final FeedbackUrgeMapper urgeMapper;
    private final FeedbackCommentMapper commentMapper;
    private final StudentIdentityService identityService;
    private final RiskControlService riskControlService;
    private final AiGateway aiGateway;

    /** 意见广场列表（需学生登录；支持分类/状态筛选与 hot/latest 排序） */
    public IPage<FeedbackSquareVO> square(int page, int size, Integer tagId, String status, String sort) {
        AuthContext.requireStudent();
        ValidationUtil.requirePage(page, size);
        String mode = sort == null || sort.isBlank() ? "hot" : sort.trim().toLowerCase(Locale.ROOT);
        if (!"hot".equals(mode) && !"latest".equals(mode)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "排序方式仅支持 hot 或 latest");
        }

        LambdaQueryWrapper<Feedback> qw = new LambdaQueryWrapper<>();
        qw.eq(tagId != null, Feedback::getTagId, tagId);
        if (status != null && !status.isBlank()) {
            String target = status.trim().toUpperCase(Locale.ROOT);
            if (!SQUARE_STATUSES.contains(target)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "无效的意见状态筛选");
            }
            qw.eq(Feedback::getStatus, target);
            if (FeedbackStatus.PUBLICITY.name().equals(target)) {
                qw.and(w -> w.isNull(Feedback::getPublicityUntil).or().gt(Feedback::getPublicityUntil, LocalDateTime.now()));
            }
        } else {
            qw.in(Feedback::getStatus, SQUARE_STATUSES);
            // 公示期已过期的意见不再在广场展示；公示中（未过期）仍展示且只读
            qw.and(w -> w.ne(Feedback::getStatus, FeedbackStatus.PUBLICITY.name())
                    .or().isNull(Feedback::getPublicityUntil)
                    .or().gt(Feedback::getPublicityUntil, LocalDateTime.now()));
        }
        if ("latest".equals(mode)) {
            qw.orderByDesc(Feedback::getCreatedAt);
        } else {
            // 代催数计入权重与排序：代催数 > 评论数 > 时间
            qw.orderByDesc(Feedback::getUrgeCount)
                    .orderByDesc(Feedback::getCommentCount)
                    .orderByDesc(Feedback::getCreatedAt);
        }

        IPage<Feedback> source = feedbackMapper.selectPage(new Page<>(page, size), qw);
        Page<FeedbackSquareVO> out = new Page<>(source.getCurrent(), source.getSize(), source.getTotal());
        List<Feedback> records = source.getRecords() == null ? List.of() : source.getRecords();
        Set<Long> urgedIds = new HashSet<>();
        List<Long> ids = records.stream().map(Feedback::getId).filter(Objects::nonNull).collect(Collectors.toList());
        if (!ids.isEmpty()) {
            List<FeedbackUrge> urges = urgeMapper.selectList(new LambdaQueryWrapper<FeedbackUrge>()
                    .eq(FeedbackUrge::getStudentId, AuthContext.userId())
                    .in(FeedbackUrge::getFeedbackId, ids));
            if (urges != null) {
                for (FeedbackUrge u : urges) {
                    if (u != null && u.getFeedbackId() != null) urgedIds.add(u.getFeedbackId());
                }
            }
        }
        List<FeedbackSquareVO> voList = new ArrayList<>();
        for (Feedback fb : records) {
            if (fb == null) continue;
            FeedbackSquareVO vo = new FeedbackSquareVO();
            BeanUtils.copyProperties(fb, vo);
            if (vo.getUrgeCount() == null) vo.setUrgeCount(0);
            if (vo.getCommentCount() == null) vo.setCommentCount(0);
            vo.setUrgedByMe(urgedIds.contains(fb.getId()));
            vo.setMine(Objects.equals(fb.getStudentId(), AuthContext.userId()));
            voList.add(vo);
        }
        out.setRecords(voList);
        return out;
    }

    /** 代催/附议提权：仅已绑定学生、非本人意见、同一意见仅一次、状态可互动 */
    @Transactional
    public UrgeVO urge(Long feedbackId) {
        AuthContext.requireStudent();
        Long studentId = AuthContext.userId();
        identityService.requireBound(studentId, "代催");
        Feedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        if (studentId.equals(fb.getStudentId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能代催自己的意见");
        }
        assertInteractable(fb);
        if (riskControlService != null) riskControlService.assertDailyUrgeQuota(studentId);

        long exists = urgeMapper.selectCount(new LambdaQueryWrapper<FeedbackUrge>()
                .eq(FeedbackUrge::getFeedbackId, feedbackId)
                .eq(FeedbackUrge::getStudentId, studentId));
        if (exists > 0) throw new BizException(ErrorCode.BAD_REQUEST, "您已代催过该意见");

        FeedbackUrge row = new FeedbackUrge();
        row.setFeedbackId(feedbackId);
        row.setStudentId(studentId);
        row.setCreatedAt(LocalDateTime.now());
        try {
            urgeMapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "您已代催过该意见");
        }
        feedbackMapper.incrementUrgeCount(feedbackId);
        if (riskControlService != null) riskControlService.record(RiskAction.URGE_FEEDBACK, studentId);

        Feedback latest = feedbackMapper.selectById(feedbackId);
        UrgeVO vo = new UrgeVO();
        vo.setFeedbackId(feedbackId);
        vo.setUrged(true);
        vo.setUrgeCount(latest != null && latest.getUrgeCount() != null ? latest.getUrgeCount() : 1);
        return vo;
    }

    /** 评论列表：登录学生/管理员可查看（学生仅可查看广场可见意见） */
    public IPage<FeedbackCommentVO> comments(Long feedbackId, int page, int size) {
        if (!AuthContext.isStudent() && !AuthContext.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看评论");
        }
        ValidationUtil.requirePage(page, size);
        Feedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        if (AuthContext.isStudent() && !isSquareVisible(fb)) {
            throw new BizException(ErrorCode.NOT_FOUND, "意见不存在或未公开展示");
        }
        IPage<FeedbackComment> source = commentMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<FeedbackComment>()
                        .eq(FeedbackComment::getFeedbackId, feedbackId)
                        .orderByAsc(FeedbackComment::getCreatedAt));
        Page<FeedbackCommentVO> out = new Page<>(source.getCurrent(), source.getSize(), source.getTotal());
        List<FeedbackCommentVO> records = new ArrayList<>();
        if (source.getRecords() != null) {
            for (FeedbackComment c : source.getRecords()) {
                if (c != null) records.add(toVO(c));
            }
        }
        out.setRecords(records);
        return out;
    }

    /** 学生评论（需绑定；仅可对 PENDING/HANDLING/REPLIED 互动） */
    @Transactional
    public FeedbackCommentVO addStudentComment(Long feedbackId, String content) {
        AuthContext.requireStudent();
        Long studentId = AuthContext.userId();
        identityService.requireBound(studentId, "评论");
        ValidationUtil.requireComment(content);
        Feedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        assertInteractable(fb);
        if (riskControlService != null) riskControlService.assertDailyCommentQuota(studentId);

        FeedbackComment row = new FeedbackComment();
        row.setFeedbackId(feedbackId);
        row.setAuthorRole("STUDENT");
        row.setAuthorId(studentId);
        row.setContent(content);
        row.setDeleted(false);
        row.setCreatedAt(LocalDateTime.now());
        commentMapper.insert(row);
        feedbackMapper.incrementCommentCount(feedbackId);
        if (riskControlService != null) riskControlService.record(RiskAction.COMMENT_FEEDBACK, studentId);
        return toVO(row);
    }

    /** 管理员评论（管理员评论能力，不要求身份绑定；写审计留痕） */
    @Transactional
    public FeedbackCommentVO addAdminComment(Long feedbackId, String content) {
        if (!AuthContext.isAdmin()) throw new BizException(ErrorCode.FORBIDDEN, "管理员权限不足");
        ValidationUtil.requireComment(content);
        Feedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        FeedbackComment row = new FeedbackComment();
        row.setFeedbackId(feedbackId);
        row.setAuthorRole("ADMIN");
        row.setAuthorId(AuthContext.userId());
        row.setContent(content);
        row.setDeleted(false);
        row.setCreatedAt(LocalDateTime.now());
        commentMapper.insert(row);
        feedbackMapper.incrementCommentCount(feedbackId);
        if (riskControlService != null) riskControlService.record(RiskAction.ADMIN_COMMENT, AuthContext.userId());
        if (aiGateway != null) {
            aiGateway.auditManual(AuditAction.COMMENT, feedbackId, "comment", null, content, AuthContext.userId());
        }
        return toVO(row);
    }

    /** 学生删除自己的评论 */
    @Transactional
    public void deleteStudentComment(Long feedbackId, Long commentId) {
        AuthContext.requireStudent();
        FeedbackComment c = requireComment(feedbackId, commentId);
        if (!"STUDENT".equals(c.getAuthorRole()) || !Objects.equals(c.getAuthorId(), AuthContext.userId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权删除他人评论");
        }
        commentMapper.deleteById(commentId);
        feedbackMapper.decrementCommentCount(feedbackId);
    }

    /** 管理员删除评论（管理员权限与评论管理，写审计） */
    @Transactional
    public void deleteAdminComment(Long feedbackId, Long commentId) {
        if (!AuthContext.isAdmin()) throw new BizException(ErrorCode.FORBIDDEN, "管理员权限不足");
        FeedbackComment c = requireComment(feedbackId, commentId);
        commentMapper.deleteById(commentId);
        feedbackMapper.decrementCommentCount(feedbackId);
        if (aiGateway != null) {
            aiGateway.auditManual(AuditAction.DELETE_COMMENT, feedbackId, "comment", c.getContent(), null, AuthContext.userId());
        }
    }

    private FeedbackComment requireComment(Long feedbackId, Long commentId) {
        FeedbackComment c = commentMapper.selectById(commentId);
        if (c == null || !Objects.equals(c.getFeedbackId(), feedbackId)) {
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        return c;
    }

    private static void assertInteractable(Feedback fb) {
        if (!INTERACTABLE.contains(fb.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "当前状态不支持该操作");
        }
    }

    private static boolean isSquareVisible(Feedback fb) {
        if (!SQUARE_STATUSES.contains(fb.getStatus())) return false;
        if (FeedbackStatus.PUBLICITY.name().equals(fb.getStatus())) {
            return fb.getPublicityUntil() == null || fb.getPublicityUntil().isAfter(LocalDateTime.now());
        }
        return true;
    }

    private static FeedbackCommentVO toVO(FeedbackComment c) {
        FeedbackCommentVO vo = new FeedbackCommentVO();
        vo.setId(c.getId());
        vo.setFeedbackId(c.getFeedbackId());
        vo.setAuthorRole(c.getAuthorRole());
        if ("ADMIN".equals(c.getAuthorRole())) {
            vo.setAuthorLabel("管理员");
        } else {
            long suffix = Math.abs((long) (c.getAuthorId() == null ? 0 : c.getAuthorId())) % 10000;
            vo.setAuthorLabel(String.format("匿名同学#%04d", suffix));
        }
        vo.setContent(c.getContent());
        Long currentUserId = AuthContext.userId();
        boolean sameAuthor = currentUserId != null && Objects.equals(c.getAuthorId(), currentUserId);
        if (AuthContext.isAdmin()) {
            vo.setMine(sameAuthor && "ADMIN".equals(c.getAuthorRole()));
        } else {
            vo.setMine(sameAuthor && "STUDENT".equals(c.getAuthorRole()));
        }
        vo.setCreatedAt(c.getCreatedAt());
        return vo;
    }
}
