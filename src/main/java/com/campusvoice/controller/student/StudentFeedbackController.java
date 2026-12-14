package com.campusvoice.controller.student;

import com.campusvoice.dto.ReplyRequest;
import com.campusvoice.dto.SubmitFeedbackRequest;
import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackImage;
import com.campusvoice.entity.FeedbackReply;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.service.UploadService;
import com.campusvoice.vo.ApiResponse;
import com.campusvoice.vo.FeedbackDetailVO;
import com.campusvoice.vo.PageVO;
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

    /** 意见详情（含越权校验） */
    @GetMapping("/{id}")
    public ApiResponse<FeedbackDetailVO> detail(@PathVariable Long id) {
        return ApiResponse.ok(feedbackService.detail(id));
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
    public ApiResponse<FeedbackImage> upload(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        return ApiResponse.ok(uploadService.upload(id, file));
    }
}
