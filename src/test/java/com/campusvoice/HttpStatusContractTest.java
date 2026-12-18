package com.campusvoice;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campusvoice.entity.AdminUser;
import com.campusvoice.entity.AuthSession;
import com.campusvoice.entity.EmailCode;
import com.campusvoice.entity.Feedback;
import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.AuthSessionMapper;
import com.campusvoice.mapper.AiAuditLogMapper;
import com.campusvoice.mapper.EmailCodeMapper;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.mapper.FeedbackReplyMapper;
import com.campusvoice.mapper.FeedbackTagMapper;
import com.campusvoice.mapper.StudentUserMapper;
import com.campusvoice.mapper.StudentIdentityMapper;
import com.campusvoice.mapper.RiskActionLogMapper;
import com.campusvoice.mapper.SmsCodeMapper;
import com.campusvoice.mapper.FeedbackUrgeMapper;
import com.campusvoice.mapper.FeedbackCommentMapper;
import com.campusvoice.entity.StudentIdentity;
import com.campusvoice.util.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.Mockito.verify;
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
    @MockitoBean private AuthSessionMapper authSessionMapper;
    @MockitoBean private AiAuditLogMapper aiAuditLogMapper;
    @MockitoBean private EmailCodeMapper emailCodeMapper;
    @MockitoBean private FeedbackImageMapper feedbackImageMapper;
    @MockitoBean private FeedbackMapper feedbackMapper;
    @MockitoBean private FeedbackReplyMapper feedbackReplyMapper;
    @MockitoBean private FeedbackTagMapper feedbackTagMapper;
    @MockitoBean private StudentUserMapper studentUserMapper;
    @MockitoBean private StudentIdentityMapper studentIdentityMapper;
    @MockitoBean private RiskActionLogMapper riskActionLogMapper;
    @MockitoBean private SmsCodeMapper smsCodeMapper;
    @MockitoBean private FeedbackUrgeMapper feedbackUrgeMapper;
    @MockitoBean private FeedbackCommentMapper feedbackCommentMapper;

    @BeforeEach
    void defaultAdminAccount() {
        // 拦截器会校验管理员账号存在/未锁定；默认提供可用管理员，个别用例可覆盖为 null/locked
        AdminUser admin = new AdminUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setLocked(false);
        admin.setLockedUntil(null);
        org.mockito.Mockito.lenient().when(adminUserMapper.selectById(1L)).thenReturn(admin);
    }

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
    void logoutRevokesSessionAndRevokedSessionTokenRejected() throws Exception {
        String sid = "sid-logout-contract";
        AuthSession active = new AuthSession();
        active.setSessionId(sid);
        active.setUserId(7L);
        active.setUserType(JwtUtil.TYPE_STUDENT);
        active.setTokenVersion(0);
        active.setExpiresAt(LocalDateTime.now().plusDays(1));
        active.setRevoked(false);
        when(authSessionMapper.selectBySessionId(sid)).thenReturn(active);
        String token = jwtUtil.sign(7L, JwtUtil.TYPE_STUDENT, null, sid);

        mockMvc.perform(post("/api/v1/student/auth/logout")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value(0));
        verify(authSessionMapper).revoke(sid);

        // 会话被吊销后，携带同一 sid 的 access token 立即 401（不等自然过期）
        active.setRevoked(true);
        mockMvc.perform(get("/api/v1/student/feedback/mine")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void studentLoginEntryPointsAreWhitelistedAndAccountRequiresAuth() throws Exception {
        // 登录接口免 Authorization，但参数校验失败返回 400（不先被拦截器 401 拦截）
        mockMvc.perform(post("/api/v1/student/auth/login/password")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(post("/api/v1/student/auth/login/code/send")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"identifier\":\"not-valid\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 账号接口需要登录
        mockMvc.perform(get("/api/v1/student/auth/account"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        mockMvc.perform(post("/api/v1/student/auth/email/change")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.edu.cn\",\"code\":\"123456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void adminLoginRejectsOversizedPasswordInput() throws Exception {
        String body = "{\"username\":\"admin\",\"password\":\"" + "a".repeat(73) + "\"}";
        mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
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

        // 伪装成 image/png 的 HTML → 415（魔数校验）
        mockMvc.perform(multipart("/api/v1/student/feedback/1/upload")
                        .file(new MockMultipartFile("file", "evil.png", "image/png",
                                "<html><script>alert(1)</script></html>".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Authorization", token))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value(415));

        // SVG 明确拒绝 → 415
        mockMvc.perform(multipart("/api/v1/student/feedback/1/upload")
                        .file(new MockMultipartFile("file", "a.svg", "image/svg+xml",
                                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>x</script></svg>"
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Authorization", token))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value(415));

        // 自己的意见 + 正常图片（合法 PNG 魔数），但 MinIO 未启用 → 503
        mockMvc.perform(multipart("/api/v1/student/feedback/1/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", pngBytes(16)))
                        .header("Authorization", token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503));
    }

    /** 真实可解码的 1x1 PNG，按需在末尾补 0 到指定大小 */
    static byte[] pngBytes(int size) {
        byte[] tiny = java.util.Base64.getDecoder()
                .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/p9sAAAAASUVORK5CYII=");
        byte[] b = new byte[Math.max(size, tiny.length)];
        System.arraycopy(tiny, 0, b, 0, tiny.length);
        return b;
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
                post("/api/v1/admin/feedback/1/revoke").contentType(MediaType.APPLICATION_JSON).content("{}"),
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
        // 学生刷新：不带 Authorization 头（账号存在且版本号匹配，刷新后轮转）
        com.campusvoice.entity.StudentUser student = new com.campusvoice.entity.StudentUser();
        student.setId(7L);
        student.setTokenVersion(0);
        when(studentUserMapper.selectById(7L)).thenReturn(student);
        when(studentUserMapper.rotateTokenVersion(7L, 0)).thenReturn(1);

        String studentRefresh = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0);
        mockMvc.perform(post("/api/v1/student/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + studentRefresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.data.type").value(JwtUtil.TYPE_STUDENT));
        org.mockito.Mockito.verify(studentUserMapper).rotateTokenVersion(7L, 0);

        // 管理员刷新：不带 Authorization 头
        AdminUser admin = new AdminUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setLocked(false);
        admin.setTokenVersion(0);
        when(adminUserMapper.selectById(1L)).thenReturn(admin);
        when(adminUserMapper.rotateTokenVersion(1L, 0)).thenReturn(1);

        String adminRefresh = jwtUtil.signRefresh(1L, JwtUtil.TYPE_ADMIN, 0);
        mockMvc.perform(post("/api/v1/admin/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + adminRefresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.type").value(JwtUtil.TYPE_ADMIN));
        org.mockito.Mockito.verify(adminUserMapper).rotateTokenVersion(1L, 0);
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
        String adminRefresh = jwtUtil.signRefresh(1L, JwtUtil.TYPE_ADMIN, 0);
        mockMvc.perform(post("/api/v1/student/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + adminRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 学生域 refresh token 调管理员刷新接口 → 401
        String studentRefresh = jwtUtil.signRefresh(7L, JwtUtil.TYPE_STUDENT, 0);
        mockMvc.perform(post("/api/v1/admin/auth/refresh-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + studentRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void adminAccessTokenIsRejectedImmediatelyWhenAccountDeletedOrLocked() throws Exception {
        when(adminUserMapper.selectById(1L)).thenReturn(null);
        mockMvc.perform(get("/api/v1/admin/feedback")
                        .header("Authorization", "Bearer " + adminToken(1)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        AdminUser locked = new AdminUser();
        locked.setId(1L);
        locked.setUsername("admin");
        locked.setLocked(true);
        locked.setLockedUntil(LocalDateTime.now().plusMinutes(10));
        when(adminUserMapper.selectById(1L)).thenReturn(locked);
        mockMvc.perform(get("/api/v1/admin/feedback")
                        .header("Authorization", "Bearer " + adminToken(1)))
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

    @Test
    void paginationTagValidationAndReplyLengthReturn400() throws Exception {
        String student = "Bearer " + studentToken(1);
        String admin = "Bearer " + adminToken(1);

        // 分页边界：size=1000 → 400；page=0 → 400；size=100 → 200
        mockMvc.perform(get("/api/v1/student/feedback/mine").param("size", "1000")
                        .header("Authorization", student))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mockMvc.perform(get("/api/v1/student/feedback/mine").param("page", "0")
                        .header("Authorization", student))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        when(feedbackMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Feedback> p = inv.getArgument(0);
            p.setRecords(List.of());
            p.setTotal(0);
            return p;
        });
        mockMvc.perform(get("/api/v1/student/feedback/mine").param("size", "100")
                        .header("Authorization", student))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.size").value(100));

        // 管理员列表 size 上限一致
        mockMvc.perform(get("/api/v1/admin/feedback").param("size", "101")
                        .header("Authorization", admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 未完成学号/姓名/手机绑定提交 → 403 引导绑定
        mockMvc.perform(post("/api/v1/student/feedback")
                        .header("Authorization", student)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\",\"content\":\"内容\",\"tagId\":999}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value(containsString("绑定")));

        // 已绑定后提交不存在的 tagId → 400
        StudentIdentity bound = new StudentIdentity();
        bound.setId(1L);
        bound.setStudentUserId(1L);
        bound.setStudentNoHmac("sn-hmac");
        bound.setNameHmac("name-hmac");
        bound.setPhoneHmac("phone-hmac");
        when(studentIdentityMapper.selectByUserId(1L)).thenReturn(bound);
        mockMvc.perform(post("/api/v1/student/feedback")
                        .header("Authorization", student)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\",\"content\":\"内容\",\"tagId\":999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 回复/补充超过 1000 字 → 400
        String tooLong = "a".repeat(1001);
        mockMvc.perform(post("/api/v1/student/feedback/1/reply")
                        .header("Authorization", student)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mockMvc.perform(post("/api/v1/admin/feedback/1/reply")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void aiHealthRequiresAdminAndStudentCannotAccess() throws Exception {
        mockMvc.perform(get("/actuator/ai-health"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/actuator/ai-health")
                        .header("Authorization", "Bearer " + studentToken(1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/actuator/ai-health")
                        .header("Authorization", "Bearer " + adminToken(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").exists())
                .andExpect(jsonPath("$.provider").exists());
    }

    @Test
    void rejectEndpointRemovedAndRevokeUsesPublicityPermission() throws Exception {
        // 管理员“驳回”接口已移除
        mockMvc.perform(post("/api/v1/admin/feedback/1/reject")
                        .header("Authorization", "Bearer " + adminToken(1))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());

        // 撤销已发布提交仅管理员可用（学生 token 403）
        mockMvc.perform(post("/api/v1/admin/feedback/1/revoke")
                        .header("Authorization", "Bearer " + studentToken(1))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 管理员撤销不存在的意见 → 404
        when(feedbackMapper.selectById(999L)).thenReturn(null);
        mockMvc.perform(post("/api/v1/admin/feedback/999/revoke")
                        .header("Authorization", "Bearer " + adminToken(1))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"测试\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        // 意见广场列表接口（学生 token）正常返回分页
        when(feedbackMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Feedback> p = inv.getArgument(0);
            p.setRecords(List.of());
            p.setTotal(0);
            return p;
        });
        mockMvc.perform(get("/api/v1/student/feedback/square")
                        .header("Authorization", "Bearer " + studentToken(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
    }
}
