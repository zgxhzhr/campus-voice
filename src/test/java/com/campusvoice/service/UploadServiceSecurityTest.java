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

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** P1-6：上传魔数校验、SVG 拒绝、数量/累计大小限制、预签名 URL、补偿删除 */
@ExtendWith(MockitoExtension.class)
class UploadServiceSecurityTest {

    @Mock private FeedbackImageMapper imageMapper;
    @Mock private FeedbackMapper feedbackMapper;

    private UploadService uploadService;

    @BeforeEach
    void setUp() {
        uploadService = new UploadService(imageMapper, feedbackMapper);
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

    private static byte[] png(int size) {
        byte[] b = new byte[Math.max(12, size)];
        byte[] magic = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(magic, 0, b, 0, magic.length);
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
    void directUrlFallbackWhenNoCredentials() {
        ReflectionTestUtils.setField(uploadService, "enabled", true);
        ReflectionTestUtils.setField(uploadService, "accessKey", "");
        ReflectionTestUtils.setField(uploadService, "secretKey", "");
        ReflectionTestUtils.setField(uploadService, "publicUrl", "https://cdn.example.com");
        assertEquals("https://cdn.example.com/campus-voice/x.png", uploadService.toAccessUrl("x.png"));
    }
}
