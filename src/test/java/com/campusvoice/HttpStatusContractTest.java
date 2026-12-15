package com.campusvoice;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.EmailCode;
import com.campusvoice.entity.Feedback;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AiAuditLogMapper;
import com.campusvoice.mapper.EmailCodeMapper;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackReplyMapper;
import com.campusvoice.mapper.FeedbackTagMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.util.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 状态码契约回归测试（审查报告 C1–C4 / M4 / M5）：
 * - HTTP 状态码 = body.code，不再除 401 外一律 200；
 * - 框架级 400/404/405/413/415 不再被兜底为 500；
 * - refresh-token 免 Authorization 头可用，非法 refresh token 返回 401；
 * - 学生/管理员 token 不可跨域访问。
 */
@SpringBootTest
@AutoConfigureMockMvc
class HttpStatusContractTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtUtil jwtUtil;

    @MockitoBean private AdminUserMapper adminUserMapper;
    @MockitoBean private AiAuditLogMapper aiAuditLogMapper;
    @MockitoBean private EmailCodeMapper emailCodeMapper;
    @MockitoBean private FeedbackImageMapper feedbackImageMapper;
    @MockitoBean private FeedbackMapper feedbackMapper;
    @MockitoBean private FeedbackReplyMapper feedbackReplyMapper;
    @MockitoBean private FeedbackTagMapper feedbackTagMapper;
    @MockitoBean private StudentUserMapper studentUserMapper;

    private String studentToken(long id) {
        return jwtUtil.sign(id, JwtUtil.TYPE_STUDENT, null);
    }

    private String adminToken(long id) {
        return jwtUtil.sign(id, JwtUtil.TYPE_ADMIN, "admin");
    }

    @Test
    void frameworkErrorsMapToRealHttpStatus() throws Exception {
        // 非法 JSON → 400
        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.APPLICATION_JSON).content("{bad"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 空 body → 400
        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.APPLICATION_JSON).content(""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 缺少必填字段（Bean Validation）→ 400
        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // GET 调 POST-only 接口 → 405
        mockMvc.perform(get("/api/v1/student/auth/send-code"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value(405));

        // 不存在的路由 → 404
        mockMvc.perform(get("/api/v1/not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        // Content-Type 不支持 → 415
        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.TEXT_PLAIN).content("{\"email\":\"a@b.com\"}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value(415));

        // 邮箱格式错误（业务校验）→ 400
        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 未处理异常 → 500（内部细节不泄漏）
        doThrow(new IllegalStateException("boom")).when(feedbackMapper).selectPage(any(), any());
        mockMvc.perform(get("/api/v1/admin/feedback")
                        .header("Authorization", "Bearer " + adminToken(1)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("服务器内部错误"));
    }

    @Test
    void unauthorizedAndRateLimitedResponsesCarryStandardHeaders() throws Exception {
        // 无 token → 401 + WWW-Authenticate
        mockMvc.perform(get("/api/v1/student/feedback/mine"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.code").value(401));

        // 验证码冷却中 → 429 + Retry-After
        EmailCode recent = new EmailCode();
        recent.setEmailHash("any");
        recent.setCreatedAt(LocalDateTime.now());
        recent.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        when(emailCodeMapper.selectOne(any())).thenReturn(recent);
        mockMvc.perform(post("/api/v1/student/auth/send-code")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"student@example.edu.cn\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.code").value(429));

        // 管理员账号锁定中 → 429 + Retry-After
        AdminUser locked = new AdminUser();
        locked.setUsername("admin");
        locked.setLocked(true);
        locked.setLockedUntil(LocalDateTime.now().plusMinutes(20));
        locked.setFailedAttempts(5);
        when(adminUserMapper.selectOne(any())).thenReturn(locked);
        mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value(429));
    }

    @Test
    void uploadEnforcesOwnershipAndStatusCodeSemantics() throws Exception {
        String token = "Bearer " + studentToken(1);
        Feedback mine = new Feedback();
        mine.setId(1L);
        mine.setStudentId(1L);
        when(feedbackMapper.selectById(1L)).thenReturn(mine);

        Feedback others = new Feedback();
        others.setId(2L);
        others.setStudentId(99L);
        when(feedbackMapper.selectById(2L)).thenReturn(others);

        // 意见不存在 → 404
        mockMvc.perform(multipart("/api/v1/student/feedback/404/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", new byte[]{1}))
                        .header("Authorization", token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        // 向他人意见上传 → 403
        mockMvc.perform(multipart("/api/v1/student/feedback/2/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", new byte[]{1}))
                        .header("Authorization", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 图片超过 5MB → 413
        mockMvc.perform(multipart("/api/v1/student/feedback/1/upload")
                        .file(new MockMultipartFile("file", "big.png", "image/png", new byte[6 * 1024 * 1024]))
                        .header("Authorization", token))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value(413));

        // 自己的意见 + 正常图片，但 MinIO 未启用 → 503
        mockMvc.perform(multipart("/api/v1/student/feedback/1/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", new byte[]{1}))
                        .header("Authorization", token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503));
    }

    @Test
    void studentTokenCannotAccessAnyAdminEndpoint() throws Exception {
        String auth = "Bearer " + studentToken(1);
        List<MockHttpServletRequestBuilder> requests = List.of(
                get("/api/v1/admin/feedback"),
                get("/api/v1/admin/feedback/1"),
                get("/api/v1/admin/feedback/1/replies"),
                get("/api/v1/admin/feedback/1/similar"),
                put("/api/v1/admin/feedback/1/tag").contentType(MediaType.APPLICATION_JSON).content("{}"),
                put("/api/v1/admin/feedback/1/emotion").contentType(MediaType.APPLICATION_JSON).content("{}"),
                put("/api/v1/admin/feedback/1/status").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post("/api/v1/admin/feedback/1/ai-draft"),
                post("/api/v1/admin/feedback/1/reply").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post("/api/v1/admin/feedback/1/merge").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post("/api/v1/admin/feedback/1/reject").contentType(MediaType.APPLICATION_JSON).content("{}"),
                get("/api/v1/admin/stats/overview")
        );
        for (MockHttpServletRequestBuilder req : requests) {
            mockMvc.perform(req.header("Authorization", auth))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        }
    }

    @Test
    void adminTokenCannotAccessStudentEndpoints() throws Exception {
        String auth = "Bearer " + adminToken(1);
        List<MockHttpServletRequestBuilder> requests = List.of(
                get("/api/v1/student/feedback/mine"),
                post("/api/v1/student/feedback").contentType(MediaType.APPLICATION_JSON).content("{}"),
                get("/api/v1/student/feedback/1"),
                get("/api/v1/student/feedback/1/replies"),
                post("/api/v1/student/feedback/1/reply").contentType(MediaType.APPLICATION_JSON).content("{}"),
                get("/api/v1/student/tags/suggest")
        );
        for (MockHttpServletRequestBuilder req : requests) {
            mockMvc.perform(req.header("Authorization", auth))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        }
        mockMvc.perform(multipart("/api/v1/student/feedback/1/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", new byte[]{1}))
                        .header("Authorization", auth))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void refreshTokenWorksWithoutAuthorizationHeader() throws Exception {
        // 学生刷新：不带 Authorization 头
        String studentRefresh = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT);
        mockMvc.perform(post("/api/v1/student/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + studentRefresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.data.type").value(JwtUtil.TYPE_STUDENT));

        // 管理员刷新：不带 Authorization 头
        String adminRefresh = jwtUtil.signRefresh(1L, JwtUtil.TYPE_ADMIN);
        mockMvc.perform(post("/api/v1/admin/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + adminRefresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.type").value(JwtUtil.TYPE_ADMIN));
    }

    @Test
    void refreshTokenRejectsInvalidOrCrossRealmTokens() throws Exception {
        // 非法 refresh token → 401（不再被兜底成 500）
        mockMvc.perform(post("/api/v1/student/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"not-a-jwt\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 携带有效 access token 但刷新令牌非法 → 401
        mockMvc.perform(post("/api/v1/admin/auth/refresh-token")
                        .header("Authorization", "Bearer " + adminToken(1))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"bad.token.value\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 把 access token 当 refresh token 用 → 401
        mockMvc.perform(post("/api/v1/student/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + studentToken(7) + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 管理员域 refresh token 调学生刷新接口 → 401
        String adminRefresh = jwtUtil.signRefresh(1L, JwtUtil.TYPE_ADMIN);
        mockMvc.perform(post("/api/v1/student/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + adminRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 学生域 refresh token 调管理员刷新接口 → 401
        String studentRefresh = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT);
        mockMvc.perform(post("/api/v1/admin/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + studentRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void adminCanListFeedbackWithSuccessEnvelope() throws Exception {
        when(feedbackMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Feedback> p = inv.getArgument(0);
            p.setRecords(List.of());
            p.setTotal(0);
            return p;
        });
        mockMvc.perform(get("/api/v1/admin/feedback")
                        .header("Authorization", "Bearer " + adminToken(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void expiredOrGarbageTokenReturns401WithChallenge() throws Exception {
        mockMvc.perform(get("/api/v1/student/feedback/mine")
                        .header("Authorization", "Bearer garbage.token.here"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("Bearer")))
                .andExpect(jsonPath("$.code").value(401));
    }
}
