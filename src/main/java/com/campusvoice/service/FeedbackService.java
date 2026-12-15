package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.constant.*;
import com.campusvoice.dto.*;
import com.campusvoice.entity.*;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.*;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.service.ai.dto.*;
import com.campusvoice.util.ValidationUtil;
import com.campusvoice.vo.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 意见核心服务（F-B2）：提交（含 AI 链）、我的意见、详情、状态流转、回复、合并。
 * 所有写操作带事务；学生身份从 AuthContext 取，杜绝越权。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedbackService {

    private final FeedbackMapper feedbackMapper;
    private final FeedbackReplyMapper replyMapper;
    private final FeedbackImageMapper imageMapper;
    private final FeedbackTagMapper tagMapper;
    private final StudentUserMapper studentMapper;
    private final AiGateway aiGateway;
    private final StateMachine stateMachine;
    private final EmailService emailService;
    private final MaskingService maskingService;

    @Value("${minio.public-url:${minio.endpoint:http://localhost:9000}}") private String minioPublicUrl;
    @Value("${minio.bucket:campus-voice}") private String minioBucket;

    /** 学生提交意见：AI 分类/情绪/敏感词 -> 入库 -> 返回 */
    @Transactional
    public Feedback submit(SubmitFeedbackRequest req) {
        AuthContext.requireStudent();
        Long studentId = AuthContext.userId();
        ValidationUtil.requireTitle(req.getTitle());
        ValidationUtil.requireContent(req.getContent());

        // 频率限制：同学生每日 5 条
        long todayCount = feedbackMapper.selectCount(new LambdaQueryWrapper<Feedback>()
                .eq(Feedback::getStudentId, studentId)
                .ge(Feedback::getCreatedAt, java.time.LocalDate.now().atStartOfDay()));
        if (todayCount >= 5) {
            long retryAfter = Math.max(1, java.time.Duration.between(java.time.LocalDateTime.now(),
                    java.time.LocalDate.now().plusDays(1).atStartOfDay()).getSeconds());
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "每日最多提交 5 条意见", retryAfter);
        }

        String content = ValidationUtil.escapeHtml(req.getContent());
        String title = ValidationUtil.escapeHtml(req.getTitle());

        Feedback fb = new Feedback();
        fb.setStudentId(studentId);
        fb.setTitle(title);
        fb.setContent(content);
        fb.setStatus(FeedbackStatus.PENDING.name());
        fb.setDeleted(false);

        // AI 链路（带降级与审计）
        ClassificationResult cls = aiGateway.classify(title + " " + content, null);
        EmotionResult emo = aiGateway.analyzeEmotion(content, null);
        List<String> sensitive = aiGateway.detectSensitive(content, null);

        if (req.getTagId() != null) {
            fb.setTagId(req.getTagId());
        } else if ("UNCERTAIN".equals(cls.category())) {
            fb.setTagId(null); // 待人工确认
        } else {
            fb.setTagId(TagConstant.idByName(cls.category()));
        }
        fb.setAiConfidence(BigDecimal.valueOf(cls.confidence()));
        fb.setEmotion(emo.polarity());
        fb.setEmotionScore(BigDecimal.valueOf(emo.intensity()));
        if (!sensitive.isEmpty()) fb.setAiFlagged(String.join(",", sensitive));

        feedbackMapper.insert(fb);
        log.info("意见提交成功 id={} studentId={} tag={} emotion={}", fb.getId(), studentId, fb.getTagId(), fb.getEmotion());
        return fb;
    }

    /** 我的意见列表（凭匿名 token） */
    public IPage<Feedback> mine(int page, int size) {
        AuthContext.requireStudent();
        return feedbackMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<Feedback>()
                        .eq(Feedback::getStudentId, AuthContext.userId())
                        .orderByDesc(Feedback::getCreatedAt));
    }

    /** 意见详情（学生只能看自己的；管理员看全部），带图片列表（问题清单 A1） */
    public FeedbackDetailVO detail(Long id) {
        Feedback fb = feedbackMapper.selectById(id);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        if (AuthContext.isStudent() && !fb.getStudentId().equals(AuthContext.userId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看他人意见");
        }
        if (!AuthContext.isStudent() && !AuthContext.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看该意见");
        }
        FeedbackDetailVO vo = new FeedbackDetailVO();
        BeanUtils.copyProperties(fb, vo);
        vo.setImages(toImageVOs(imageMapper.selectList(new LambdaQueryWrapper<FeedbackImage>()
                .eq(FeedbackImage::getFeedbackId, id)
                .orderByAsc(FeedbackImage::getCreatedAt))));
        return vo;
    }

    /** FeedbackImage -> ImageVO，把内部 minioPath 转成可访问 URL */
    private List<ImageVO> toImageVOs(List<FeedbackImage> rows) {
        List<ImageVO> out = new ArrayList<>();
        String base = minioPublicUrl.replaceAll("/+$", "");
        for (FeedbackImage img : rows) {
            ImageVO iv = new ImageVO();
            iv.setId(img.getId());
            iv.setFileName(img.getFileName());
            iv.setFileSize(img.getFileSize());
            iv.setMimeType(img.getMimeType());
            iv.setCreatedAt(img.getCreatedAt());
            iv.setUrl(base + "/" + minioBucket + "/" + img.getMinioPath());
            out.add(iv);
        }
        return out;
    }

    /** 回复历史 */
    public List<FeedbackReply> replies(Long feedbackId) {
        detail(feedbackId);
        return replyMapper.selectList(new LambdaQueryWrapper<FeedbackReply>()
                .eq(FeedbackReply::getFeedbackId, feedbackId)
                .orderByAsc(FeedbackReply::getCreatedAt));
    }

    /** 学生补充信息：已回复状态下追加，状态回退 HANDLING */
    @Transactional
    public void supplement(Long id, String content) {
        Feedback fb = detail(id);
        if (!FeedbackStatus.REPLIED.name().equals(fb.getStatus())) {
            throw new BizException("仅已回复的意见可补充信息");
        }
        appendReply(id, "STUDENT", ValidationUtil.escapeHtml(content), "MANUAL", null);
        fb.setStatus(FeedbackStatus.HANDLING.name());
        feedbackMapper.updateById(fb);
    }

    /** 管理员发送最终回复：状态 -> REPLIED + 邮件通知 */
    @Transactional
    public void replyAsAdmin(Long id, String content, String replyType, String aiDraftRef) {
        Feedback fb = getForAdmin(id);
        appendReply(id, "ADMIN", ValidationUtil.escapeHtml(content), replyType, aiDraftRef);
        stateMachine.assertTransition(fb.getStatus(), FeedbackStatus.REPLIED.name());
        fb.setStatus(FeedbackStatus.REPLIED.name());
        feedbackMapper.updateById(fb);

        StudentUser user = studentMapper.selectById(fb.getStudentId());
        if (user != null) emailService.notifyReply(user, fb.getTitle());
    }

    /** 管理员状态流转 */
    @Transactional
    public void changeStatus(Long id, String targetStatus, String reason) {
        Feedback fb = getForAdmin(id);
        stateMachine.assertTransition(fb.getStatus(), targetStatus);
        String old = fb.getStatus();
        fb.setStatus(targetStatus);
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.MODIFY_STATUS, id, "status", old, targetStatus, AuthContext.userId());
        log.info("状态流转 id={} {} -> {} reason={}", id, old, targetStatus, reason);
    }

    /** 管理员修正分类（人工确认 AI，写审计） */
    @Transactional
    public void changeTag(Long id, Integer tagId) {
        Feedback fb = getForAdmin(id);
        if (tagId == null || tagMapper.selectById(tagId) == null) throw new BizException("无效的分类标签");
        Integer old = fb.getTagId();
        fb.setTagId(tagId);
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.MODIFY_TAG, id, "tagId", String.valueOf(old), String.valueOf(tagId), AuthContext.userId());
    }

    /** 管理员修正情绪（写审计） */
    @Transactional
    public void changeEmotion(Long id, String emotion) {
        Feedback fb = getForAdmin(id);
        try { Emotion.valueOf(emotion); } catch (Exception e) { throw new BizException("无效的情绪值"); }
        String old = fb.getEmotion();
        fb.setEmotion(emotion);
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.MODIFY_EMOTION, id, "emotion", old, emotion, AuthContext.userId());
    }

    /** 生成 AI 回复草稿（引用历史同类回复） */
    public String aiDraft(Long id) {
        Feedback fb = getForAdmin(id);
        List<String> history = replyMapper.selectList(new LambdaQueryWrapper<FeedbackReply>()
                        .eq(FeedbackReply::getFeedbackId, id)
                        .eq(FeedbackReply::getSenderRole, "ADMIN")
                        .last("LIMIT 5"))
                .stream().map(FeedbackReply::getReplyContent).collect(Collectors.toList());
        return aiGateway.generateReplyDraft(fb.getTitle() + " " + fb.getContent(), history, id);
    }

    /** 相似意见检测（AI + 关键词兜底） */
    public List<SimilarFeedback> similar(Long id) {
        Feedback fb = getForAdmin(id);
        List<SimilarFeedback> aiResult = aiGateway.findSimilar(fb.getContent(), id, id);
        if (!aiResult.isEmpty()) return aiResult;
        // 降级：按标签相同的其他意见做关键词重叠（简单词频）
        List<Feedback> candidates = feedbackMapper.selectList(new LambdaQueryWrapper<Feedback>()
                .ne(Feedback::getId, id)
                .eq(fb.getTagId() != null, Feedback::getTagId, fb.getTagId())
                .in(Feedback::getStatus, List.of(FeedbackStatus.PENDING.name(), FeedbackStatus.HANDLING.name()))
                .last("LIMIT 20"));
        Set<String> tokens = tokenize(fb.getContent());
        List<SimilarFeedback> out = new ArrayList<>();
        for (Feedback c : candidates) {
            Set<String> t2 = tokenize(c.getContent());
            t2.retainAll(tokens);
            double sim = tokens.isEmpty() ? 0 : (double) t2.size() / tokens.size();
            if (sim >= 0.5) out.add(new SimilarFeedback(c.getId(), c.getTitle(), sim));
        }
        out.sort((a, b) -> Double.compare(b.similarity(), a.similarity()));
        return out;
    }

    /** 合并相似意见：源意见 -> MERGED，指向主意见（人工确认后生效） */
    @Transactional
    public void merge(Long id, List<Long> sourceIds) {
        Feedback target = getForAdmin(id);
        if (sourceIds == null || sourceIds.isEmpty()) throw new BizException("请选择要合并的意见");
        for (Long sid : sourceIds) {
            if (sid == null) throw new BizException("源意见 ID 不能为空");
            if (sid.equals(id)) throw new BizException("不能将意见合并到自身");
            Feedback src = feedbackMapper.selectById(sid);
            if (src == null) throw new BizException(ErrorCode.NOT_FOUND, "源意见不存在: " + sid);
            if (!FeedbackStatus.PENDING.name().equals(src.getStatus())
                    && !FeedbackStatus.HANDLING.name().equals(src.getStatus())) {
                throw new BizException("仅待处理或处理中的意见可以合并，当前状态: " + src.getStatus());
            }
            src.setMergedFromId(id);
            src.setStatus(FeedbackStatus.MERGED.name());
            feedbackMapper.updateById(src);
        }
        aiGateway.auditManual(AuditAction.MERGE, id, "mergedFrom", null, String.valueOf(sourceIds), AuthContext.userId());
    }

    /** 下架敏感意见 */
    @Transactional
    public void reject(Long id, String reason) {
        Feedback fb = getForAdmin(id);
        String old = fb.getStatus();
        stateMachine.assertTransition(old, FeedbackStatus.REJECTED.name());
        fb.setStatus(FeedbackStatus.REJECTED.name());
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.REJECT, id, "status", old,
                reason == null || reason.isBlank() ? "REJECTED" : "REJECTED:" + reason, AuthContext.userId());
    }

    /** 删除图片记录（MinIO 不可用时仅删 DB 记录） */
    @Transactional
    public void removeImage(Long imageId) {
        imageMapper.deleteById(imageId);
    }

    private Feedback getForAdmin(Long id) {
        if (!AuthContext.isAdmin()) throw new BizException(ErrorCode.FORBIDDEN, "管理员权限不足");
        Feedback fb = feedbackMapper.selectById(id);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        return fb;
    }

    private void appendReply(Long feedbackId, String role, String content, String type, String ref) {
        FeedbackReply row = new FeedbackReply();
        row.setFeedbackId(feedbackId);
        row.setSenderRole(role);
        row.setReplyContent(content);
        row.setReplyType(type);
        row.setAiDraftRef(ref);
        replyMapper.insert(row);
    }

    /** 中文简单分词：按 2 字滑窗（MVP 降级方案） */
    private Set<String> tokenize(String text) {
        Set<String> set = new HashSet<>();
        if (text == null) return set;
        String s = text.replaceAll("[^\\u4e00-\\u9fa5a-zA-Z0-9]", "");
        for (int i = 0; i + 2 <= s.length(); i++) set.add(s.substring(i, i + 2));
        return set;
    }
}
