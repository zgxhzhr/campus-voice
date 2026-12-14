package com.campusvoice.controller.student;

import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.vo.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 标签自动补全接口（A6，学生输入时建议） */
@RestController
@RequestMapping("/api/v1/student/tags")
@RequiredArgsConstructor
public class StudentTagController {
    private final AiGateway aiGateway;

    @GetMapping("/suggest")
    public ApiResponse<List<String>> suggest(@RequestParam(required = false) String prefix) {
        return ApiResponse.ok(aiGateway.suggestTags(prefix));
    }
}
