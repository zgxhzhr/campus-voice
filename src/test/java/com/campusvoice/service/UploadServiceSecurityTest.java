package com.campusvoice.service;

import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackImage;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.util.JwtUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** P1-6：上传魔数校验、SVG 拒绝、数量/累计大小限制、预签名 URL、补偿删除 */
@ExtendWith(MockitoExtension.class)
class UploadServiceSecurityTest {

    @Mock private FeedbackImageMapper imageMapper;
    @Mock private FeedbackMapper feedbackMapper;
    @Mock private TransactionTemplate transactionTemplate;

    private UploadService uploadService;

    @BeforeEach
    void setUp() {
        uploadService = new UploadService(imageMapper, feedbackMapper, transactionTemplate);
        ReflectionTestUtils.setField(uploadService, "enabled", false);
        ReflectionTestUtils.setField(uploadService, "endpoint", "http://localhost:9000");
        ReflectionTestUtils.setField(uploadService, "publicUrl", "");
        ReflectionTestUtils.setField(uploadService, "accessKey", "ak-test");
        ReflectionTestUtils.setField(uploadService, "secretKey", "sk-test");
        ReflectionTestUtils.setField(uploadService, "bucket", "campus-voice");
        ReflectionTestUtils.setField(uploadService, "presignExpirySeconds", 300L);
        ReflectionTestUtils.setField(uploadService, "maxImagesPerFeedback", 5);
        ReflectionTestUtils.setField(uploadService, "maxTotalSizeMb", 25L);

        AuthContext.set(1L, JwtUtil.TYPE_STUDENT);
        Feedback mine = new Feedback();
        mine.setId(1L);
        mine.setStudentId(1L);
        lenient().when(feedbackMapper.selectById(1L)).thenReturn(mine);
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    /** 真实可解码的 1x1 PNG，按需在末尾补 0 到指定大小（ImageIO 会忽略 IEND 之后的填充字节） */
    private static final byte[] TINY_PNG = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/p9sAAAAASUVORK5CYII=");

    private static byte[] png(int size) {
        byte[] b = new byte[Math.max(TINY_PNG.length, size)];
        System.arraycopy(TINY_PNG, 0, b, 0, TINY_PNG.length);
        return b;
    }

    @Test
    void rejectsFakeImageAndSvgByMagicBytes() {
        MockMultipartFile html = new MockMultipartFile("file", "evil.png", "image/png",
                "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8));
        BizException e1 = assertThrows(BizException.class, () -> uploadService.upload(1L, html));
        assertEquals(ErrorCode.UNSUPPORTED_MEDIA_TYPE, e1.getCode());

        MockMultipartFile svg = new MockMultipartFile("file", "a.svg", "image/svg+xml",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8));
        BizException e2 = assertThrows(BizException.class, () -> uploadService.upload(1L, svg));
        assertEquals(ErrorCode.UNSUPPORTED_MEDIA_TYPE, e2.getCode());
        verify(imageMapper, never()).insert(any(FeedbackImage.class));
    }

    @Test
    void enforcesPerFeedbackImageCountLimit() {
        when(imageMapper.selectCount(any())).thenReturn(5L);
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", png(32));
        BizException e = assertThrows(BizException.class, () -> uploadService.upload(1L, file));
        assertEquals(ErrorCode.BAD_REQUEST, e.getCode());
        assertTrue(e.getMessage().contains("5"));
    }

    @Test
    void enforcesTotalSizeLimit() {
        ReflectionTestUtils.setField(uploadService, "maxTotalSizeMb", 1L);
        when(imageMapper.selectCount(any())).thenReturn(1L);
        FeedbackImage existing = new FeedbackImage();
        existing.setFileSize(900 * 1024);
        when(imageMapper.selectList(any())).thenReturn(List.of(existing));
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", png(200 * 1024));
        BizException e = assertThrows(BizException.class, () -> uploadService.upload(1L, file));
        assertEquals(ErrorCode.PAYLOAD_TOO_LARGE, e.getCode());
    }

    @Test
    void validImageFallsBackTo503WhenMinioDisabled() {
        when(imageMapper.selectCount(any())).thenReturn(0L);
        when(imageMapper.selectList(any())).thenReturn(List.of());
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", png(32));
        BizException e = assertThrows(BizException.class, () -> uploadService.upload(1L, file));
        assertEquals(ErrorCode.SERVICE_UNAVAILABLE, e.getCode());
    }

    @Test
    void presignedGetUrlIsShortLivedAndSigned() {
        ReflectionTestUtils.setField(uploadService, "enabled", true);
        String url = uploadService.toAccessUrl("abc.png");
        assertNotNull(url);
        assertTrue(url.startsWith("http://localhost:9000/campus-voice/abc.png?X-Amz-Algorithm=AWS4-HMAC-SHA256"));
        assertTrue(url.contains("X-Amz-Expires=300"));
        assertTrue(url.contains("X-Amz-Credential=ak-test%2F"));
        assertTrue(url.contains("X-Amz-SignedHeaders=host"));
        assertTrue(url.contains("X-Amz-Signature="));
    }

    @Test
    void presignedGetUrlSignsAgainstPublicHostWhenConfigured() {
        ReflectionTestUtils.setField(uploadService, "enabled", true);
        ReflectionTestUtils.setField(uploadService, "publicUrl", "https://cdn.example.com/");
        String url = uploadService.toAccessUrl("abc.png");
        assertNotNull(url);
        // 签名 Host 必须取对外访问地址，而不是内部 localhost endpoint，否则远程浏览器无法加载
        assertTrue(url.startsWith("https://cdn.example.com/campus-voice/abc.png?X-Amz-Algorithm=AWS4-HMAC-SHA256"));
        assertFalse(url.contains("localhost"));
        assertTrue(url.contains("X-Amz-Signature="));
    }

    @Test
    void directUrlFallbackWhenNoCredentials() {
        ReflectionTestUtils.setField(uploadService, "enabled", true);
        ReflectionTestUtils.setField(uploadService, "accessKey", "");
        ReflectionTestUtils.setField(uploadService, "secretKey", "");
        ReflectionTestUtils.setField(uploadService, "publicUrl", "https://cdn.example.com");
        assertEquals("https://cdn.example.com/campus-voice/x.png", uploadService.toAccessUrl("x.png"));
    }
}
