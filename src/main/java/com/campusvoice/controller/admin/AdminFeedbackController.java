package com.campusvoice.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.dto.*;
import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackReply;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.service.FeedbackInteractionService;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.service.ai.dto.SimilarFeedback;
import com.campusvoice.util.ValidationUtil;
import com.campusvoice.vo.ApiResponse;
import com.campusvoice.vo.FeedbackCommentVO;
import com.campusvoice.vo.FeedbackDetailVO;
import com.campusvoice.vo.PageVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 管理员意见处理接口（DDD §5.2） */
@RestController
@RequestMapping("/api/v1/admin/feedback")
@RequiredArgsConstructor
public class AdminFeedbackController {
    private final FeedbackService feedbackService;
    private final FeedbackInteractionService interactionService;
    private final FeedbackMapper feedbackMapper;

    /** 意见列表：按分类/状态/情绪筛选 + AI 预排序（负面优先、时间倒序） */
    @GetMapping
    public ApiResponse<PageVO<Feedback>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer tagId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String emotion) {
        AuthContext.requireAdmin();
        ValidationUtil.requirePage(page, size);
        IPage<Feedback> result = feedbackMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<Feedback>()
                        .eq(tagId != null, Feedback::getTagId, tagId)
                        .eq(status != null && !status.isBlank(), Feedback::getStatus, status)
                        .eq(emotion != null && !emotion.isBlank(), Feedback::getEmotion, emotion)
                        .orderByDesc(Feedback::getUrgeCount) // 代催数（附议提权）计入管理员队列排序权重
                        .orderByAsc(Feedback::getEmotion) // NEGATIVE 排在前面（字典序）
                        .orderByDesc(Feedback::getCreatedAt));
        return ApiResponse.ok(PageVO.of(result));
    }

    @GetMapping("/{id}")
    public ApiResponse<FeedbackDetailVO> detail(@PathVariable Long id) {
        AuthContext.requireAdmin();
        return ApiResponse.ok(feedbackService.detail(id));
    }

    @GetMapping("/{id}/replies")
    public ApiResponse<List<FeedbackReply>> replies(@PathVariable Long id) {
        AuthContext.requireAdmin();
        return ApiResponse.ok(feedbackService.replies(id));
    }

    /** 修改分类（人工确认 AI，写审计） */
    @PutMapping("/{id}/tag")
    public ApiResponse<Void> changeTag(@PathVariable Long id, @Valid @RequestBody TagChangeRequest req) {
        feedbackService.changeTag(id, req.getTagId());
        return ApiResponse.ok();
    }

    /** 修改情绪（写审计） */
    @PutMapping("/{id}/emotion")
    public ApiResponse<Void> changeEmotion(@PathVariable Long id, @Valid @RequestBody EmotionChangeRequest req) {
        feedbackService.changeEmotion(id, req.getEmotion());
        return ApiResponse.ok();
    }

    /** 状态流转（状态机校验） */
    @PutMapping("/{id}/status")
    public ApiResponse<Void> changeStatus(@PathVariable Long id, @Valid @RequestBody StatusChangeRequest req) {
        feedbackService.changeStatus(id, req.getTargetStatus(), req.getReason());
        return ApiResponse.ok();
    }

    /** AI 生成回复草稿 */
    @PostMapping("/{id}/ai-draft")
    public ApiResponse<Map<String, String>> aiDraft(@PathVariable Long id) {
        return ApiResponse.ok(Map.of("draft", feedbackService.aiDraft(id)));
    }

    /** 发送最终回复 */
    @PostMapping("/{id}/reply")
    public ApiResponse<Void> reply(@PathVariable Long id, @Valid @RequestBody ReplyRequest req) {
        feedbackService.replyAsAdmin(id, req.getContent(), "MANUAL", null);
        return ApiResponse.ok();
    }

    /** 相似意见列表（AI + 降级） */
    @GetMapping("/{id}/similar")
    public ApiResponse<List<SimilarFeedback>> similar(@PathVariable Long id) {
        return ApiResponse.ok(feedbackService.similar(id));
    }

    /** 合并相似意见（人工确认后生效） */
    @PostMapping("/{id}/merge")
    public ApiResponse<Void> merge(@PathVariable Long id, @Valid @RequestBody MergeRequest req) {
        feedbackService.merge(id, req.getSourceIds());
        return ApiResponse.ok();
    }

    /** 撤销已发布提交（替代原“驳回”权限）：进入公示期 PUBLICITY，公示期内只读展示 */
    @PostMapping("/{id}/revoke")
    public ApiResponse<Void> revoke(@PathVariable Long id, @Valid @RequestBody(required = false) RevokeRequest req) {
        feedbackService.revokePublished(id, req == null ? null : req.getReason());
        return ApiResponse.ok();
    }

    /** 管理员查看评论 */
    @GetMapping("/{id}/comments")
    public ApiResponse<PageVO<FeedbackCommentVO>> comments(@PathVariable Long id,
                                                          @RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(PageVO.of(interactionService.comments(id, page, size)));
    }

    /** 管理员发表评论 */
    @PostMapping("/{id}/comments")
    public ApiResponse<FeedbackCommentVO> addComment(@PathVariable Long id, @Valid @RequestBody CommentRequest req) {
        return ApiResponse.ok(interactionService.addAdminComment(id, req.getContent()));
    }

    /** 管理员删除评论（评论管理与审计） */
    @DeleteMapping("/{id}/comments/{commentId}")
    public ApiResponse<Void> deleteComment(@PathVariable Long id, @PathVariable Long commentId) {
        interactionService.deleteAdminComment(id, commentId);
        return ApiResponse.ok();
    }
}
