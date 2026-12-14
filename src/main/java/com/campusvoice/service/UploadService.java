package com.campusvoice.service;

import com.campusvoice.entity.FeedbackImage;
import com.campusvoice.exception.BizException;
import com.campusvoice.mapper.FeedbackImageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

/**
 * 图片上传服务（F-S8 / NFR-E3）：MinIO（S3 兼容）存储。
 * MVP 用 MinIO 原生 PUT 接口（免第三方 SDK）；未启用时抛业务异常，前端可降级为不传图。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UploadService {

    private final FeedbackImageMapper imageMapper;

    @Value("${minio.enabled:false}") private boolean enabled;
    @Value("${minio.endpoint:http://localhost:9000}") private String endpoint;
    @Value("${minio.access-key:}") private String accessKey;
    @Value("${minio.secret-key:}") private String secretKey;
    @Value("${minio.bucket:campus-voice}") private String bucket;

    /** 上传单张图片，返回图片记录 */
    public FeedbackImage upload(Long feedbackId, MultipartFile file) {
        if (!enabled) throw new BizException(503, "图片存储未启用，请稍后再试");
        if (file.isEmpty()) throw new BizException("图片不能为空");
        if (file.getSize() > 5 * 1024 * 1024) throw new BizException("单张图片不能超过 5MB");
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) throw new BizException("仅支持图片格式");

        String objectName = UUID.randomUUID() + "-" + file.getOriginalFilename();
        String url = endpoint + "/" + bucket + "/" + objectName;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", contentType)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(file.getBytes()))
                    .timeout(Duration.ofSeconds(10)).build();
            HttpResponse<Void> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() / 100 != 2) throw new IllegalStateException("MinIO 返回 " + resp.statusCode());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("MinIO 上传失败: {}", e.getMessage());
            throw new BizException(503, "图片上传失败，请稍后重试");
        }

        FeedbackImage row = new FeedbackImage();
        row.setFeedbackId(feedbackId);
        row.setMinioPath(objectName);
        row.setFileName(file.getOriginalFilename());
        row.setFileSize((int) file.getSize());
        row.setMimeType(contentType);
        imageMapper.insert(row);
        return row;
    }
}
