package com.campusvoice.service;

import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackImage;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.FeedbackMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * 图片上传服务（F-S8 / NFR-E3）：MinIO（S3 兼容）存储。
 * MVP 用 MinIO 原生 PUT 接口（免第三方 SDK）；未启用时抛业务异常，前端可降级为不传图。
 * 配置了 access-key/secret-key 时按 AWS SigV4 对 PUT 请求签名。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UploadService {

    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;
    private static final String S3_REGION = "us-east-1";
    private static final String S3_SERVICE = "s3";
    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final DateTimeFormatter DATE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final FeedbackImageMapper imageMapper;
    private final FeedbackMapper feedbackMapper;

    @Value("${minio.enabled:false}") private boolean enabled;
    @Value("${minio.endpoint:http://localhost:9000}") private String endpoint;
    @Value("${minio.access-key:}") private String accessKey;
    @Value("${minio.secret-key:}") private String secretKey;
    @Value("${minio.bucket:campus-voice}") private String bucket;

    /** 上传单张图片，返回图片记录（校验意见存在且属于当前学生） */
    public FeedbackImage upload(Long feedbackId, MultipartFile file) {
        AuthContext.requireStudent();
        Feedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        if (!AuthContext.userId().equals(fb.getStudentId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权为他人的意见上传图片");
        }

        if (file == null || file.isEmpty()) throw new BizException("图片不能为空");
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BizException(ErrorCode.PAYLOAD_TOO_LARGE, "单张图片不能超过 5MB");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            throw new BizException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "仅支持图片格式");
        }
        if (!enabled) throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "图片存储未启用，请稍后再试");

        // objectName 只用 UUID + 白名单扩展名，原始文件名不进入对象路径
        String objectName = UUID.randomUUID() + safeExtension(contentType, file.getOriginalFilename());
        String url = trimSlash(endpoint) + "/" + bucket + "/" + objectName;
        try {
            byte[] bytes = file.getBytes();
            HttpRequest req = buildPutRequest(url, contentType, bytes);
            HttpResponse<Void> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() / 100 != 2) throw new IllegalStateException("MinIO 返回 " + resp.statusCode());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("MinIO 上传失败: {}", e.getMessage());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "图片上传失败，请稍后重试");
        }

        FeedbackImage row = new FeedbackImage();
        row.setFeedbackId(feedbackId);
        row.setMinioPath(objectName);
        row.setFileName(sanitizeDisplayName(file.getOriginalFilename(), objectName));
        row.setFileSize((int) file.getSize());
        row.setMimeType(contentType);
        imageMapper.insert(row);
        return row;
    }

    /** 仅保留安全扩展名（字母数字，最长 10 位）；缺失时按 Content-Type 推断 */
    private String safeExtension(String contentType, String originalName) {
        if (originalName != null) {
            int dot = originalName.lastIndexOf('.');
            if (dot >= 0 && dot < originalName.length() - 1) {
                String ext = originalName.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                if (!ext.isEmpty() && ext.length() <= 10) return "." + ext;
            }
        }
        if (contentType == null) return "";
        return switch (contentType.toLowerCase(Locale.ROOT)) {
            case "image/jpeg", "image/jpg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            case "image/bmp" -> ".bmp";
            case "image/svg+xml" -> ".svg";
            default -> "";
        };
    }

    /** 展示用文件名校验：去掉路径/控制字符并截断到列宽内 */
    private String sanitizeDisplayName(String originalName, String objectName) {
        if (originalName == null || originalName.isBlank()) return objectName;
        String name = originalName.replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
        return name.length() > 120 ? name.substring(0, 120) : name;
    }

    /** 构造 PUT 请求：配置了密钥则附加 AWS SigV4 签名，未配置则匿名 PUT（公开可写桶） */
    private HttpRequest buildPutRequest(String url, String contentType, byte[] body) {
        URI uri = URI.create(url);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                .timeout(Duration.ofSeconds(10));
        if (accessKey == null || accessKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            return builder.build();
        }

        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        String amzDate = now.format(AMZ_DATE);
        String dateStamp = now.format(DATE_STAMP);
        String payloadHash = hex(sha256(body));
        String host = uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        String canonicalUri = uri.getRawPath();
        String canonicalHeaders = "content-type:" + contentType + "\n"
                + "host:" + host + "\n"
                + "x-amz-content-sha256:" + payloadHash + "\n"
                + "x-amz-date:" + amzDate + "\n";
        String signedHeaders = "content-type;host;x-amz-content-sha256;x-amz-date";
        String canonicalRequest = "PUT\n" + canonicalUri + "\n\n" + canonicalHeaders + "\n"
                + signedHeaders + "\n" + payloadHash;
        String credentialScope = dateStamp + "/" + S3_REGION + "/" + S3_SERVICE + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + credentialScope + "\n"
                + hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        byte[] signingKey = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        signingKey = hmac(signingKey, S3_REGION);
        signingKey = hmac(signingKey, S3_SERVICE);
        signingKey = hmac(signingKey, "aws4_request");
        String signature = hex(hmac(signingKey, stringToSign));
        String authorization = "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;
        return builder
                .header("x-amz-content-sha256", payloadHash)
                .header("x-amz-date", amzDate)
                .header("Authorization", authorization)
                .build();
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }

    private static String trimSlash(String s) {
        return s == null ? "" : s.replaceAll("/+$", "");
    }
}
