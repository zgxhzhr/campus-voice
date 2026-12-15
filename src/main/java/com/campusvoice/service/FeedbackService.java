package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.constant.*;
import com.campusvoice.dto.*;
import com.campusvoice.entity.*;
import com.campusvoice.event.ReplyCreatedEvent;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.*;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.service.ai.dto.*;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.util.ValidationUtil;
import com.campusvoice.vo.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.text.Normalizer;

/**
 * 意见核心服务（F-B2）：提交（含 AI 链）、我的意见、详情、状态流转、回复、合并。
 * 所有写操作带事务；学生身份从 AuthContext 取，杜绝越权。
 *
 * 修复（10_后端修改文档 P0-5/P1-1/P1-2/P1-3/P1-4/P1-7/P1-9/P1-10/P2-3）：
 * - 先插入意见获得 feedbackId，再在事务外调用 AI 并回填字段/写审计，AI HTTP 不再占用事务；
 * - AI 输出入库前再次限制范围（置信度/强度 clamp 到 [0,1]，情绪白名单）；
 * - 提交限频在事务内对当前学生行加锁（select ... for update）后计数，每日上限读取配置且避免并发绕过；
 * - 显式 tagId 必须存在（400），为 null 时走 AI 分类；
 * - 原文入库/输出，不做 HTML 写时转义（由前端输出编码）；
 * - 回复邮件通过事务提交后事件发送，异常不回滚回复；AI 草稿取同分类其他意见的历史管理员回复；
 * - 合并校验目标/源状态与去重，先全部校验再更新；removeImage 校验归属并同步删除对象存储。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedbackService {

    private static final int MAX_FLAGGED_LEN = 255;

    /** AI 调用专用线程池：分类/情绪/敏感词并行执行，最坏耗时从 3×超时降为 1×超时 */
    private static final ExecutorService AI_EXECUTOR = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "ai-call");
        t.setDaemon(true);
        return t;
    });

    private final FeedbackMapper feedbackMapper;
    private final FeedbackReplyMapper replyMapper;
    private final FeedbackImageMapper imageMapper;
    private final FeedbackTagMapper tagMapper;
    private final StudentUserMapper studentMapper;
    private final AiGateway aiGateway;
    private final StateMachine stateMachine;
    private final UploadService uploadService;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final StudentIdentityService studentIdentityService;
    private final RiskControlService riskControlService;
    private final MaskingService maskingService;
    private final AuthSessionMapper authSessionMapper;

    @Value("${security.daily-submit-limit:5}") private int dailySubmitLimit;
    @Value("${security.content-dedupe-hours:24}") private int contentDedupeHours;
    @Value("${security.publicity-days:7}") private int publicityDays;
    @Value("${security.revoke-ban-threshold:3}") private int revokeBanThreshold;

    /**
     * 学生提交意见：
     * 1) 事务内（学生行锁）限频计数 + 插入 PENDING 意见；
     * 2) 事务外调用 AI 分类/情绪/敏感词（自动降级），按 feedbackId 写审计；
     * 3) 回填 AI 字段并返回。
     */
    public Feedback submit(SubmitFeedbackRequest req) {
        AuthContext.requireStudent();
        Long studentId = AuthContext.userId();
        // 必须先完成学号/姓名/手机（短信验证）绑定，否则 403 引导绑定
        studentIdentityService.requireBound(studentId, "提交意见");
        ValidationUtil.requireTitle(req.getTitle());
        ValidationUtil.requireContent(req.getContent());
        if (req.getTagId() != null && tagMapper.selectById(req.getTagId()) == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分类标签不存在");
        }

        final String title = req.getTitle();
        final String content = req.getContent();
        final Integer explicitTagId = req.getTagId();
        final String contentHash = contentHash(title, content);
        if (riskControlService != null) riskControlService.assertDailySubmitQuota(studentId);

        // 事务 1：限频 + 内容去重 + 插入，短事务快速提交，AI 网络调用不在事务内
        Feedback fb = transactionTemplate.execute(status -> {
            // 行锁串行化同一学生的并发提交，避免并发绕过每日上限
            studentMapper.selectByIdForUpdate(studentId);
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime dayStart = LocalDate.now().atStartOfDay();
            long todayCount = feedbackMapper.selectCount(new LambdaQueryWrapper<Feedback>()
                    .eq(Feedback::getStudentId, studentId)
                    .ge(Feedback::getCreatedAt, dayStart));
            if (todayCount >= dailySubmitLimit) {
                long retryAfter = Math.max(1, Duration.between(now,
                        LocalDate.now().plusDays(1).atStartOfDay()).getSeconds());
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "每日最多提交 " + dailySubmitLimit + " 条意见", retryAfter);
            }
            // 内容去重：窗口内相同归一化标题+正文（跨账号同样生效，防批量注册重复灌水）
            long dup = feedbackMapper.selectCount(new LambdaQueryWrapper<Feedback>()
                    .eq(Feedback::getContentHash, contentHash)
                    .ge(Feedback::getCreatedAt, now.minusHours(Math.max(1, contentDedupeHours))));
            if (dup > 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "相同内容已提交，请勿重复提交");
            }
            Feedback row = new Feedback();
            row.setStudentId(studentId);
            row.setTitle(title);
            row.setContent(content);
            row.setContentHash(contentHash);
            row.setTagId(explicitTagId);
            row.setStatus(FeedbackStatus.PENDING.name());
            row.setUrgeCount(0);
            row.setCommentCount(0);
            row.setDeleted(false);
            feedbackMapper.insert(row);
            if (riskControlService != null) riskControlService.record(RiskAction.SUBMIT_FEEDBACK, studentId);
            return row;
        });
        if (fb == null) throw new BizException(ErrorCode.INTERNAL, "意见提交失败，请稍后重试");

        // 事务外 AI 链路（失败自动降级，审计带真实 feedbackId）
        Long feedbackId = fb.getId();
        try {
            // 并行调用三个 AI 动作，单项失败/超时不影响其他字段回填
            CompletableFuture<ClassificationResult> clsFuture = explicitTagId == null
                    ? CompletableFuture.supplyAsync(
                            () -> aiGateway.classify(title + " " + content, feedbackId), AI_EXECUTOR)
                    : CompletableFuture.completedFuture(null);
            CompletableFuture<EmotionResult> emoFuture = CompletableFuture.supplyAsync(
                    () -> aiGateway.analyzeEmotion(content, feedbackId), AI_EXECUTOR);
            CompletableFuture<List<String>> sensitiveFuture = CompletableFuture.supplyAsync(
                    () -> aiGateway.detectSensitive(content, feedbackId), AI_EXECUTOR);

            ClassificationResult cls = awaitAi(clsFuture, null, "classify", feedbackId);
            EmotionResult emo = awaitAi(emoFuture, null, "emotion", feedbackId);
            List<String> sensitive = awaitAi(sensitiveFuture, List.of(), "sensitive", feedbackId);

            LambdaUpdateWrapper<Feedback> patch = new LambdaUpdateWrapper<Feedback>()
                    .eq(Feedback::getId, feedbackId);
            boolean hasPatch = false;
            if (cls != null) {
                String category = cls.category();
                Integer newTagId;
                if ("UNCERTAIN".equals(category) || !isAllowedCategory(category)) {
                    newTagId = null; // 待人工确认
                } else {
                    newTagId = TagConstant.idByName(category);
                }
                BigDecimal confidence = clampDecimal(cls.confidence());
                fb.setTagId(newTagId);
                fb.setAiConfidence(confidence);
                patch.set(Feedback::getTagId, newTagId).set(Feedback::getAiConfidence, confidence);
                hasPatch = true;
            }
            if (emo != null) {
                String emotion = normalizePolarity(emo.polarity());
                BigDecimal score = clampDecimal(emo.intensity());
                fb.setEmotion(emotion);
                fb.setEmotionScore(score);
                patch.set(Feedback::getEmotion, emotion).set(Feedback::getEmotionScore, score);
                hasPatch = true;
            }
            String flagged = joinFlagged(sensitive);
            if (flagged != null) {
                fb.setAiFlagged(flagged);
                patch.set(Feedback::getAiFlagged, flagged);
                hasPatch = true;
            }
            // 仅回填 AI 相关字段，绝不回写 status/title/content 等，避免覆盖管理员在 AI 调用窗口内的并发操作
            if (hasPatch) feedbackMapper.update(null, patch);
        } catch (Exception e) {
            // AI 字段回填失败不否定已成功落库的意见，记录 ERROR 便于排查
            log.error("意见已提交但 AI 字段回填失败 id={}", feedbackId, e);
        }
        log.info("意见提交成功 id={} studentId={} tag={} emotion={}", feedbackId, studentId, fb.getTagId(), fb.getEmotion());
        return fb;
    }

    /** 我的意见列表（凭匿名 token） */
    public IPage<Feedback> mine(int page, int size) {
        AuthContext.requireStudent();
        ValidationUtil.requirePage(page, size);
        return feedbackMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<Feedback>()
                        .eq(Feedback::getStudentId, AuthContext.userId())
                        .orderByDesc(Feedback::getCreatedAt));
    }

    /**
     * 意见详情：学生可查看自己的意见，或意见广场公开展示中的他人意见（含图片/回复，用于广场详情与评论代催）；
     * REJECTED/MERGED 及公示期已过期的意见仅管理员可见；管理员可看全部。
     */
    public FeedbackDetailVO detail(Long id) {
        Feedback fb = feedbackMapper.selectById(id);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        if (AuthContext.isStudent() && !Objects.equals(fb.getStudentId(), AuthContext.userId())
                && !isSquareVisible(fb)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看他人意见");
        }
        if (!AuthContext.isStudent() && !AuthContext.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看该意见");
        }
        FeedbackDetailVO vo = new FeedbackDetailVO();
        BeanUtils.copyProperties(fb, vo);
        List<FeedbackImage> images = imageMapper.selectList(new LambdaQueryWrapper<FeedbackImage>()
                .eq(FeedbackImage::getFeedbackId, id)
                .orderByAsc(FeedbackImage::getCreatedAt));
        vo.setImages(toImageVOs(images));
        return vo;
    }

    /** FeedbackImage -> ImageVO，把内部 minioPath 转成可访问 URL（私有桶为短时效预签名 URL） */
    private List<ImageVO> toImageVOs(List<FeedbackImage> rows) {
        List<ImageVO> out = new ArrayList<>();
        if (rows == null) return out;
        for (FeedbackImage img : rows) {
            if (img == null) continue;
            ImageVO iv = new ImageVO();
            iv.setId(img.getId());
            iv.setFileName(img.getFileName());
            iv.setFileSize(img.getFileSize());
            iv.setMimeType(img.getMimeType());
            iv.setCreatedAt(img.getCreatedAt());
            if (uploadService != null) iv.setUrl(uploadService.toAccessUrl(img.getMinioPath()));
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
        AuthContext.requireStudent();
        ValidationUtil.requireReply(content);
        studentIdentityService.requireBound(AuthContext.userId(), "补充信息");
        Feedback fb = detail(id);
        if (!Objects.equals(fb.getStudentId(), AuthContext.userId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权补充他人意见");
        }
        if (!FeedbackStatus.REPLIED.name().equals(fb.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "仅已回复的意见可补充信息");
        }
        appendReply(id, "STUDENT", content, "MANUAL", null);
        fb.setStatus(FeedbackStatus.HANDLING.name());
        feedbackMapper.updateById(fb);
    }

    /** 管理员发送最终回复：状态 -> REPLIED；邮件通知在事务提交后发送（异常不回滚回复） */
    @Transactional
    public void replyAsAdmin(Long id, String content, String replyType, String aiDraftRef) {
        ValidationUtil.requireReply(content);
        Feedback fb = getForAdmin(id);
        appendReply(id, "ADMIN", content, replyType, aiDraftRef);
        stateMachine.assertTransition(fb.getStatus(), FeedbackStatus.REPLIED.name());
        fb.setStatus(FeedbackStatus.REPLIED.name());
        feedbackMapper.updateById(fb);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new ReplyCreatedEvent(id, fb.getStudentId(), fb.getTitle()));
        }
    }

    /** 管理员状态流转 */
    @Transactional
    public void changeStatus(Long id, String targetStatus, String reason) {
        Feedback fb = getForAdmin(id);
        stateMachine.assertTransition(fb.getStatus(), targetStatus);
        String old = fb.getStatus();
        fb.setStatus(targetStatus);
        if (FeedbackStatus.PUBLICITY.name().equals(targetStatus)) {
            LocalDateTime now = LocalDateTime.now();
            fb.setPublicityStartAt(now);
            fb.setPublicityUntil(now.plusDays(Math.max(1, publicityDays)));
            fb.setRevokedAt(now);
            fb.setRevokeReason(reason == null || reason.isBlank() ? null : truncate(reason, 255));
        }
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.MODIFY_STATUS, id, "status", old, targetStatus, AuthContext.userId());
        log.info("状态流转 id={} {} -> {} reason={}", id, old, targetStatus, reason);
    }

    /** 管理员修正分类（人工确认 AI，写审计） */
    @Transactional
    public void changeTag(Long id, Integer tagId) {
        Feedback fb = getForAdmin(id);
        if (tagId == null || tagMapper.selectById(tagId) == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "无效的分类标签");
        }
        String old = fb.getTagId() == null ? null : String.valueOf(fb.getTagId());
        fb.setTagId(tagId);
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.MODIFY_TAG, id, "tagId", old, String.valueOf(tagId), AuthContext.userId());
    }

    /** 管理员修正情绪（写审计） */
    @Transactional
    public void changeEmotion(Long id, String emotion) {
        Feedback fb = getForAdmin(id);
        try { Emotion.valueOf(emotion); } catch (Exception e) { throw new BizException(ErrorCode.BAD_REQUEST, "无效的情绪值"); }
        String old = fb.getEmotion();
        fb.setEmotion(emotion);
        feedbackMapper.updateById(fb);
        aiGateway.auditManual(AuditAction.MODIFY_EMOTION, id, "emotion", old, emotion, AuthContext.userId());
    }

    /** 生成 AI 回复草稿：参考同分类其他意见的历史管理员回复（最多 5 条，去重并截断） */
    public String aiDraft(Long id) {
        Feedback fb = getForAdmin(id);
        List<String> history = List.of();
        if (fb.getTagId() != null) {
            List<String> rows = replyMapper.selectHistoryAdminRepliesByTag(fb.getTagId(), id, 20);
            if (rows != null) {
                history = rows.stream()
                        .filter(s -> s != null && !s.isBlank())
                        .map(s -> s.length() > 200 ? s.substring(0, 200) : s)
                        .distinct()
                        .limit(5)
                        .collect(Collectors.toList());
            }
        }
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

    /** 合并相似意见：目标与源均须为 PENDING/HANDLING；源去重；先全部校验成功再统一更新 */
    @Transactional
    public void merge(Long id, List<Long> sourceIds) {
        Feedback target = getForAdmin(id);
        if (!FeedbackStatus.PENDING.name().equals(target.getStatus())
                && !FeedbackStatus.HANDLING.name().equals(target.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "仅待处理或处理中的意见可以合并，当前状态: " + target.getStatus());
        }
        if (sourceIds == null || sourceIds.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择要合并的意见");
        }
        // 去重并保持顺序
        LinkedHashSet<Long> uniqueIds = new LinkedHashSet<>();
        for (Long sid : sourceIds) {
            if (sid == null) throw new BizException(ErrorCode.BAD_REQUEST, "源意见 ID 不能为空");
            if (sid.equals(id)) throw new BizException(ErrorCode.BAD_REQUEST, "不能将意见合并到自身");
            uniqueIds.add(sid);
        }
        List<Feedback> sources = new ArrayList<>();
        for (Long sid : uniqueIds) {
            Feedback src = feedbackMapper.selectById(sid);
            if (src == null) throw new BizException(ErrorCode.NOT_FOUND, "源意见不存在: " + sid);
            if (!FeedbackStatus.PENDING.name().equals(src.getStatus())
                    && !FeedbackStatus.HANDLING.name().equals(src.getStatus())) {
                throw new BizException(ErrorCode.BAD_REQUEST,
                        "仅待处理或处理中的意见可以合并，当前状态: " + src.getStatus());
            }
            sources.add(src);
        }
        List<Long> mergedIds = new ArrayList<>();
        for (Feedback src : sources) {
            src.setMergedFromId(id);
            src.setStatus(FeedbackStatus.MERGED.name());
            feedbackMapper.updateById(src);
            mergedIds.add(src.getId());
        }
        aiGateway.auditManual(AuditAction.MERGE, id, "mergedFrom", null, mergedIds.toString(), AuthContext.userId());
    }

    /**
     * 管理员撤销已发布提交（替代原“驳回”权限）：进入公示期 PUBLICITY。
     * 仅 PENDING/HANDLING/REPLIED/CLOSED 可撤销；公示期内可在广场查看但不可代催/评论。
     */
    @Transactional
    public void revokePublished(Long id, String reason) {
        Feedback fb = getForAdmin(id);
        String old = fb.getStatus();
        if (FeedbackStatus.PUBLICITY.name().equals(old)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该意见已处于公示期");
        }
        stateMachine.assertTransition(old, FeedbackStatus.PUBLICITY.name());
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime until = now.plusDays(Math.max(1, publicityDays));
        String revokeReason = reason == null || reason.isBlank() ? null : truncate(reason, 255);
        // 仅更新状态与公示期字段，避免全字段回写覆盖并发的代催/评论计数
        LambdaUpdateWrapper<Feedback> patch = new LambdaUpdateWrapper<Feedback>()
                .eq(Feedback::getId, id)
                .eq(Feedback::getStatus, old)
                .set(Feedback::getStatus, FeedbackStatus.PUBLICITY.name())
                .set(Feedback::getPublicityStartAt, now)
                .set(Feedback::getPublicityUntil, until)
                .set(Feedback::getRevokedAt, now)
                .set(Feedback::getRevokeReason, revokeReason);
        if (feedbackMapper.update(null, patch) == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "意见状态已变化，请刷新后重试");
        }
        fb.setStatus(FeedbackStatus.PUBLICITY.name());
        fb.setPublicityStartAt(now);
        fb.setPublicityUntil(until);
        fb.setRevokedAt(now);
        fb.setRevokeReason(revokeReason);
        String reasonText = reason == null || reason.isBlank() ? "" : ":" + truncate(reason, 200);
        aiGateway.auditManual(AuditAction.REVOKE_PUBLISHED, id, "status", old,
                FeedbackStatus.PUBLICITY.name() + reasonText, AuthContext.userId());
        log.info("撤销已发布提交 id={} {} -> PUBLICITY until={} reason={}", id, old, fb.getPublicityUntil(), reason);

        // 多次被撤销发布/驳回 → 自动封禁学生账号（并吊销其所有登录会话）
        if (revokeBanThreshold > 0 && fb.getStudentId() != null) {
            long revokedCount = feedbackMapper.countRevokedByStudent(fb.getStudentId());
            if (revokedCount >= revokeBanThreshold) {
                String banReason = "意见多次被撤销/驳回（" + revokedCount + " 次）";
                int banned = studentMapper.ban(fb.getStudentId(), now, banReason);
                if (banned > 0) {
                    if (authSessionMapper != null) {
                        authSessionMapper.revokeAll(fb.getStudentId(), JwtUtil.TYPE_STUDENT);
                    }
                    if (aiGateway != null) {
                        aiGateway.auditManual(AuditAction.BAN_USER, id, "studentBanned", null,
                                "studentId=" + fb.getStudentId() + ",revokedCount=" + revokedCount,
                                AuthContext.userId());
                    }
                    log.warn("学生多次违规自动封禁 studentId={} revokedCount={} reason={}",
                            fb.getStudentId(), revokedCount, banReason);
                }
            }
        }
    }

    /** 与广场可见性一致：已发布状态，PUBLICITY 需未过公示期 */
    private static boolean isSquareVisible(Feedback fb) {
        String status = fb.getStatus();
        if (FeedbackStatus.PENDING.name().equals(status) || FeedbackStatus.HANDLING.name().equals(status)
                || FeedbackStatus.REPLIED.name().equals(status) || FeedbackStatus.CLOSED.name().equals(status)) {
            return true;
        }
        return FeedbackStatus.PUBLICITY.name().equals(status)
                && (fb.getPublicityUntil() == null || fb.getPublicityUntil().isAfter(LocalDateTime.now()));
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** 内容去重指纹：归一化（NFKC/压缩空白/小写）标题+正文 的全局 HMAC */
    private String contentHash(String title, String content) {
        String normalizedTitle = Normalizer.normalize(title == null ? "" : title, Normalizer.Form.NFKC)
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String normalizedContent = Normalizer.normalize(content == null ? "" : content, Normalizer.Form.NFKC)
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        return maskingService.hmacIdentity("feedback_content", normalizedTitle + "\n" + normalizedContent);
    }

    /**
     * 删除图片记录：校验图片存在、所属意见存在，仅意见所有者（学生）或管理员可删；
     * 同步删除 MinIO 对象（失败只告警）。
     */
    @Transactional
    public void removeImage(Long imageId) {
        FeedbackImage img = imageMapper.selectById(imageId);
        if (img == null) throw new BizException(ErrorCode.NOT_FOUND, "图片不存在");
        Feedback fb = feedbackMapper.selectById(img.getFeedbackId());
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        boolean owner = AuthContext.isStudent() && AuthContext.userId() != null
                && AuthContext.userId().equals(fb.getStudentId());
        if (!owner && !AuthContext.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权删除该图片");
        }
        imageMapper.deleteById(imageId);
        if (uploadService != null) uploadService.deleteObjectQuietly(img.getMinioPath());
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

    /** 等待并行 AI 结果；异常/超时安全降级为 fallback，避免拖垮提交响应 */
    private <T> T awaitAi(CompletableFuture<T> future, T fallback, String action, Long feedbackId) {
        try {
            T value = future.get(12, TimeUnit.SECONDS);
            return value != null ? value : fallback;
        } catch (Exception e) {
            log.warn("AI {} 调用失败或超时，已降级 feedbackId={}: {}", action, feedbackId, e.getMessage());
            return fallback;
        }
    }

    private static boolean isAllowedCategory(String category) {
        return "教学".equals(category) || "后勤".equals(category) || "设施".equals(category)
                || "安全".equals(category) || "其他".equals(category);
    }

    /** 情绪白名单：非法值统一降级为 NEUTRAL，避免污染统计 */
    private static String normalizePolarity(String polarity) {
        if (polarity == null) return Emotion.NEUTRAL.name();
        String p = polarity.trim().toUpperCase(Locale.ROOT);
        return switch (p) {
            case "POSITIVE" -> Emotion.POSITIVE.name();
            case "NEGATIVE" -> Emotion.NEGATIVE.name();
            default -> Emotion.NEUTRAL.name();
        };
    }

    private static BigDecimal clampDecimal(double value) {
        if (!Double.isFinite(value)) return BigDecimal.ZERO;
        double v = Math.max(0.0, Math.min(1.0, value));
        return BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static String joinFlagged(List<String> sensitive) {
        if (sensitive == null || sensitive.isEmpty()) return null;
        String joined = sensitive.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .limit(20)
                .collect(Collectors.joining(","));
        if (joined.isEmpty()) return null;
        return joined.length() > MAX_FLAGGED_LEN ? joined.substring(0, MAX_FLAGGED_LEN) : joined;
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
