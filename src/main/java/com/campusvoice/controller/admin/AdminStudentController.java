package com.campusvoice.controller.admin;

import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.vo.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 管理员学生账号治理：解除多次违规自动封禁（封禁由撤销发布达到阈值自动触发） */
@RestController
@RequestMapping("/api/v1/admin/students")
@RequiredArgsConstructor
public class AdminStudentController {
    private final StudentUserMapper studentUserMapper;

    @PutMapping("/{id}/unban")
    public ApiResponse<Void> unban(@PathVariable Long id) {
        AuthContext.requireAdmin();
        if (studentUserMapper.unban(id) == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "学生账号不存在");
        }
        return ApiResponse.ok();
    }
}
