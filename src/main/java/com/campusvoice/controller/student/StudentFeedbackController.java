package com.campusvoice.controller.student;

import com.campusvoice.dto.CommentRequest;
import com.campusvoice.dto.ReplyRequest;
import com.campusvoice.dto.SubmitFeedbackRequest;
import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackComment;
import com.campusvoice.entity.FeedbackReply;
import com.campusvoice.service.FeedbackInteractionService;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.service.UploadService;
import com.campusvoice.vo.ApiResponse;
import com.campusvoice.vo.FeedbackDetailVO;
import com.campusvoice.vo.ImageVO;
import com.campusvoice.vo.FeedbackCommentVO;
import com.campusvoice.vo.FeedbackSquareVO;
import com.campusvoice.vo.PageVO;
import com.campusvoice.vo.UrgeVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** 学生端意见接口（DDD §5.1，需学生 token） */
@RestController
@RequestMapping("/api/v1/student/feedback")
@RequiredArgsConstructor
public class StudentFeedbackController {
    private final FeedbackService feedbackService;
    private final FeedbackInteractionService interactionService;
    private final UploadService uploadService;

    /** 提交意见（自动触发 AI 分类/情绪/敏感词） */
    @PostMapping
    public ApiResponse<Feedback> submit(@Valid @RequestBody SubmitFeedbackRequest req) {
        return ApiResponse.ok(feedbackService.submit(req));
    }

    /** 我的意见列表 */
    @GetMapping("/mine")
    public ApiResponse<PageVO<Feedback>> mine(@RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(PageVO.of(feedbackService.mine(page, size)));
    }

    /** 意见广场列表（需学生登录；sort=hot|latest，hot 按代催数权重排序） */
    @GetMapping("/square")
    public ApiResponse<PageVO<FeedbackSquareVO>> square(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer tagId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(PageVO.of(interactionService.square(page, size, tagId, status, sort)));
    }

    /** 意见详情（含越权校验） */
    @GetMapping("/{id}")
    public ApiResponse<FeedbackDetailVO> detail(@PathVariable Long id) {
        return ApiResponse.ok(feedbackService.detail(id));
    }

    /** 代催/附议提权（其他已绑定学生；同一意见每人一次，代催数计入排序权重） */
    @PostMapping("/{id}/urge")
    public ApiResponse<UrgeVO> urge(@PathVariable Long id) {
        return ApiResponse.ok(interactionService.urge(id));
    }

    /** 评论列表 */
    @GetMapping("/{id}/comments")
    public ApiResponse<PageVO<FeedbackCommentVO>> comments(@PathVariable Long id,
                                                          @RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(PageVO.of(interactionService.comments(id, page, size)));
    }

    /** 发表评论（需完成身份绑定） */
    @PostMapping("/{id}/comments")
    public ApiResponse<FeedbackCommentVO> addComment(@PathVariable Long id, @Valid @RequestBody CommentRequest req) {
        return ApiResponse.ok(interactionService.addStudentComment(id, req.getContent()));
    }

    /** 删除自己的评论 */
    @DeleteMapping("/{id}/comments/{commentId}")
    public ApiResponse<Void> deleteComment(@PathVariable Long id, @PathVariable Long commentId) {
        interactionService.deleteStudentComment(id, commentId);
        return ApiResponse.ok();
    }

    /** 回复历史 */
    @GetMapping("/{id}/replies")
    public ApiResponse<List<FeedbackReply>> replies(@PathVariable Long id) {
        return ApiResponse.ok(feedbackService.replies(id));
    }

    /** 补充信息（已回复状态下） */
    @PostMapping("/{id}/reply")
    public ApiResponse<Void> supplement(@PathVariable Long id, @Valid @RequestBody ReplyRequest req) {
        feedbackService.supplement(id, req.getContent());
        return ApiResponse.ok();
    }

    /** 上传图片（可选，MinIO 未启用时返回错误，前端可跳过） */
    @PostMapping("/{id}/upload")
    public ApiResponse<ImageVO> upload(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        return ApiResponse.ok(uploadService.upload(id, file));
    }
}
