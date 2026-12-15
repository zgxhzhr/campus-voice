package com.campusvoice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.entity.Feedback;
import com.campusvoice.entity.FeedbackImage;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.mapper.FeedbackImageMapper;
import com.campusvoice.mapper.FeedbackMapper;
import com.campusvoice.vo.ImageVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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
import java.util.List;
import java.util.UUID;

/**
 * 图片上传服务（F-S8 / NFR-E3）：MinIO（S3 兼容）存储。
 *
 * 安全加固（10_后端修改文档 P1-6）：
 * - 按文件魔数识别真实格式，仅允许 JPEG/PNG/GIF/WebP，拒绝 SVG 与伪装文件（415）；
 * - 扩展名与 MIME 由识别结果生成，不信任原始文件名/Content-Type；
 * - 每条意见限制最多 N 张（upload.max-images-per-feedback，默认 5）与累计大小（upload.max-total-size-mb）；
 * - 私有 bucket 下详情接口返回短时效预签名 GET URL（minio.presign-expiry-seconds，默认 300 秒），
 *   前端仍可直接 <img :src="url">；
 * - HttpClient 单例复用；DB 写入失败时补偿删除已上传对象，避免孤儿文件；
 * - 上传失败/删除对象失败只记录告警或返回明确业务错误。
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

    private record DetectedImage(String mime, String extension) {}

    private final FeedbackImageMapper imageMapper;
    private final FeedbackMapper feedbackMapper;
    private final TransactionTemplate transactionTemplate;

    /** 单例 HTTP 客户端，避免每次上传新建连接池 */
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @Value("${minio.enabled:false}") private boolean enabled;
    @Value("${minio.endpoint:http://localhost:9000}") private String endpoint;
    @Value("${minio.public-url:}") private String publicUrl;
    @Value("${minio.access-key:}") private String accessKey;
    @Value("${minio.secret-key:}") private String secretKey;
    @Value("${minio.bucket:campus-voice}") private String bucket;
    @Value("${minio.presign-expiry-seconds:300}") private long presignExpirySeconds;
    @Value("${upload.max-images-per-feedback:5}") private int maxImagesPerFeedback;
    @Value("${upload.max-total-size-mb:25}") private long maxTotalSizeMb;

    /** 上传单张图片，返回对外图片视图 ImageVO（不含内部 minioPath；校验意见存在且属于当前学生） */
    public ImageVO upload(Long feedbackId, MultipartFile file) {
        AuthContext.requireStudent();
        Feedback fb = feedbackMapper.selectById(feedbackId);
        if (fb == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
        if (!AuthContext.userId().equals(fb.getStudentId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权为他人的意见上传图片");
        }

        if (file == null || file.isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "图片不能为空");
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BizException(ErrorCode.PAYLOAD_TOO_LARGE, "单张图片不能超过 5MB");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "读取图片失败，请重试");
        }

        // 按魔数识别真实图片格式，拒绝 SVG（可含脚本）与伪装文件
        DetectedImage detected = detectImage(bytes);
        if (detected == null || !isDecodableImage(bytes, detected.mime())) {
            throw new BizException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "仅支持 JPEG/PNG/GIF/WebP 图片（不支持 SVG 或伪装格式）");
        }

        // 每意见数量与累计大小限制（先快速失败，最终在事务内加行锁复核）
        assertImageQuota(feedbackId, file.getSize());

        if (!enabled) throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "图片存储未启用，请稍后再试");

        // objectName 仅用 UUID + 由魔数识别出的扩展名，原始文件名不进入对象路径
        String objectName = UUID.randomUUID() + detected.extension();
        String url = trimSlash(endpoint) + "/" + bucket + "/" + objectName;
        try {
            HttpRequest req = buildPutRequest(url, detected.mime(), bytes);
            HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() / 100 != 2) throw new IllegalStateException("MinIO 返回 " + resp.statusCode());
        } catch (Exception e) {
            log.warn("MinIO 上传失败: {}", e.getMessage());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "图片上传失败，请稍后重试");
        }

        FeedbackImage row = new FeedbackImage();
        row.setFeedbackId(feedbackId);
        row.setMinioPath(objectName);
        row.setFileName(sanitizeDisplayName(file.getOriginalFilename(), objectName));
        row.setFileSize((int) file.getSize());
        row.setMimeType(detected.mime());
        try {
            // 事务内对意见行加锁后复核数量/累计大小并落库，缩小并发上传 TOCTOU 窗口
            FeedbackImage saved = transactionTemplate != null
                    ? transactionTemplate.execute(status -> {
                        Feedback locked = feedbackMapper.selectByIdForUpdate(feedbackId);
                        if (locked == null) throw new BizException(ErrorCode.NOT_FOUND, "意见不存在");
                        assertImageQuota(feedbackId, file.getSize());
                        imageMapper.insert(row);
                        return row;
                    })
                    : insertWithoutTransaction(row, feedbackId, file.getSize());
            FeedbackImage result = saved != null ? saved : row;
            ImageVO vo = new ImageVO();
            vo.setId(result.getId());
            vo.setFileName(result.getFileName());
            vo.setFileSize(result.getFileSize());
            vo.setMimeType(result.getMimeType());
            vo.setUrl(toAccessUrl(objectName));
            vo.setCreatedAt(result.getCreatedAt());
            return vo;
        } catch (BizException e) {
            // 复核失败：补偿删除已上传对象，保留业务错误码（400/413）
            deleteObjectQuietly(objectName);
            throw e;
        } catch (Exception e) {
            // DB 失败补偿删除已上传对象，避免遗留孤儿文件
            deleteObjectQuietly(objectName);
            log.error("图片记录写入失败，已尝试清理对象 object={}", objectName, e);
            throw new BizException(ErrorCode.INTERNAL, "图片保存失败，请稍后重试");
        }
    }

    private FeedbackImage insertWithoutTransaction(FeedbackImage row, Long feedbackId, long size) {
        assertImageQuota(feedbackId, size);
        imageMapper.insert(row);
        return row;
    }

    /** 校验每条意见的图片数量与累计大小上限 */
    private void assertImageQuota(Long feedbackId, long incomingSize) {
        Long existingCount = imageMapper.selectCount(new LambdaQueryWrapper<FeedbackImage>()
                .eq(FeedbackImage::getFeedbackId, feedbackId));
        if (existingCount != null && existingCount >= maxImagesPerFeedback) {
            throw new BizException(ErrorCode.BAD_REQUEST, "每条意见最多上传 " + maxImagesPerFeedback + " 张图片");
        }
        List<FeedbackImage> existing = imageMapper.selectList(new LambdaQueryWrapper<FeedbackImage>()
                .eq(FeedbackImage::getFeedbackId, feedbackId));
        long totalSize = 0L;
        if (existing != null) {
            for (FeedbackImage img : existing) {
                if (img != null && img.getFileSize() != null) totalSize += img.getFileSize();
            }
        }
        long maxTotalBytes = Math.max(1, maxTotalSizeMb) * 1024 * 1024;
        if (totalSize + incomingSize > maxTotalBytes) {
            throw new BizException(ErrorCode.PAYLOAD_TOO_LARGE,
                    "该意见图片累计大小不能超过 " + maxTotalSizeMb + "MB");
        }
    }

    /** 进一步校验图片可解码（PNG/JPEG/GIF 用 ImageIO；WebP 校验 RIFF 长度字段），拦截仅伪造魔数的文件 */
    private boolean isDecodableImage(byte[] bytes, String mime) {
        try {
            if ("image/webp".equals(mime)) {
                if (bytes.length < 16) return false;
                long riffSize = ((long) (bytes[4] & 0xFF) << 24) | ((bytes[5] & 0xFF) << 16)
                        | ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
                return riffSize >= 12 && riffSize + 8 <= bytes.length;
            }
            try (ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
                BufferedImage img = ImageIO.read(in);
                return img != null && img.getWidth() > 0 && img.getHeight() > 0;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** 按文件头魔数识别图片格式；仅允许 JPEG/PNG/GIF/WebP，其余（含 SVG/HTML/EXE）返回 null */
    private DetectedImage detectImage(byte[] b) {
        if (b == null || b.length < 12) return null;
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if ((b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return new DetectedImage("image/png", ".png");
        }
        // JPEG: FF D8 FF
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return new DetectedImage("image/jpeg", ".jpg");
        }
        // GIF: GIF87a / GIF89a
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8'
                && (b[4] == '7' || b[4] == '9') && b[5] == 'a') {
            return new DetectedImage("image/gif", ".gif");
        }
        // WebP: RIFF....WEBP
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return new DetectedImage("image/webp", ".webp");
        }
        return null;
    }

    /**
     * 详情接口使用的图片访问 URL：
     * - 已启用且配置了访问密钥（私有 bucket）→ 短时效预签名 GET URL（按对外地址的 Host 签名）；
     * - 否则回退为末端拼接直链（仅适用于公开只读 bucket）。
     */
    public String toAccessUrl(String objectName) {
        if (objectName == null || objectName.isBlank()) return null;
        if (enabled && hasCredentials()) {
            return presignGetUrl(objectName);
        }
        return externalBaseUrl() + "/" + bucket + "/" + objectName;
    }

    /**
     * 对外可访问的基础地址：优先 minio.public-url（公网域名/CDN/Nginx 反代），未配置时回退 minio.endpoint。
     * 预签名签名与 Host 绑定，必须用浏览器实际访问的 Host 生成签名，否则远程浏览器无法加载图片。
     */
    private String externalBaseUrl() {
        return trimSlash(publicUrl == null || publicUrl.isBlank() ? endpoint : publicUrl);
    }

    /** 生成 SigV4 预签名 GET URL（有效期 minio.presign-expiry-seconds，Host 取对外访问地址） */
    public String presignGetUrl(String objectName) {
        String baseUrl = externalBaseUrl();
        String path = "/" + bucket + "/" + objectName;
        URI uri = URI.create(baseUrl + path);
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        String amzDate = now.format(AMZ_DATE);
        String dateStamp = now.format(DATE_STAMP);
        long expires = Math.max(1, presignExpirySeconds);
        String credentialScope = dateStamp + "/" + S3_REGION + "/" + S3_SERVICE + "/aws4_request";
        String host = hostHeader(uri);
        String canonicalQuery = "X-Amz-Algorithm=AWS4-HMAC-SHA256"
                + "&X-Amz-Credential=" + urlEncode(accessKey + "/" + credentialScope)
                + "&X-Amz-Date=" + amzDate
                + "&X-Amz-Expires=" + expires
                + "&X-Amz-SignedHeaders=host";
        String canonicalRequest = "GET\n" + uri.getRawPath() + "\n" + canonicalQuery + "\n"
                + "host:" + host + "\n\nhost\nUNSIGNED-PAYLOAD";
        String signature = sign(canonicalRequest, amzDate, dateStamp);
        return uri + "?" + canonicalQuery + "&X-Amz-Signature=" + signature;
    }

    /** 删除对象（失败只记录告警） */
    public void deleteObjectQuietly(String objectName) {
        if (!enabled || objectName == null || objectName.isBlank()) return;
        try {
            String url = trimSlash(endpoint) + "/" + bucket + "/" + objectName;
            HttpRequest req = buildSignedRequest("DELETE", URI.create(url), null, new byte[0]);
            HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() / 100 != 2 && resp.statusCode() != 404) {
                log.warn("MinIO 删除对象返回 {} object={}", resp.statusCode(), objectName);
            }
        } catch (Exception e) {
            log.warn("MinIO 删除对象失败 object={} err={}", objectName, e.getMessage());
        }
    }

    public void deleteObject(String objectName) {
        deleteObjectQuietly(objectName);
    }

    /** 展示用文件名校验：去掉路径/控制字符并截断到列宽内 */
    private String sanitizeDisplayName(String originalName, String objectName) {
        if (originalName == null || originalName.isBlank()) return objectName;
        String name = originalName.replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
        return name.length() > 120 ? name.substring(0, 120) : name;
    }

    /** 构造 PUT 请求：配置了密钥则附加 AWS SigV4 签名，未配置则匿名 PUT（仅公开可写桶） */
    private HttpRequest buildPutRequest(String url, String contentType, byte[] body) {
        return buildSignedRequest("PUT", URI.create(url), contentType, body);
    }

    /** 通用 S3 请求构造：配置密钥时按 SigV4 对请求头签名 */
    private HttpRequest buildSignedRequest(String method, URI uri, String contentType, byte[] body) {
        byte[] payload = body == null ? new byte[0] : body;
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10));
        if (contentType != null) builder.header("Content-Type", contentType);
        if (hasCredentials()) {
            ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
            String amzDate = now.format(AMZ_DATE);
            String dateStamp = now.format(DATE_STAMP);
            String payloadHash = hex(sha256(payload));
            String host = hostHeader(uri);
            String canonicalUri = uri.getRawPath();
            String canonicalHeaders = (contentType != null ? "content-type:" + contentType + "\n" : "")
                    + "host:" + host + "\n"
                    + "x-amz-content-sha256:" + payloadHash + "\n"
                    + "x-amz-date:" + amzDate + "\n";
            String signedHeaders = (contentType != null ? "content-type;" : "")
                    + "host;x-amz-content-sha256;x-amz-date";
            String canonicalRequest = method + "\n" + canonicalUri + "\n\n" + canonicalHeaders + "\n"
                    + signedHeaders + "\n" + payloadHash;
            String signature = sign(canonicalRequest, amzDate, dateStamp);
            String credentialScope = dateStamp + "/" + S3_REGION + "/" + S3_SERVICE + "/aws4_request";
            String authorization = "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + credentialScope
                    + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;
            builder.header("x-amz-content-sha256", payloadHash)
                    .header("x-amz-date", amzDate)
                    .header("Authorization", authorization);
        }
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body));
        return builder.build();
    }

    private String sign(String canonicalRequest, String amzDate, String dateStamp) {
        String credentialScope = dateStamp + "/" + S3_REGION + "/" + S3_SERVICE + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + credentialScope + "\n"
                + hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        byte[] signingKey = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        signingKey = hmac(signingKey, S3_REGION);
        signingKey = hmac(signingKey, S3_SERVICE);
        signingKey = hmac(signingKey, "aws4_request");
        return hex(hmac(signingKey, stringToSign));
    }

    private boolean hasCredentials() {
        return accessKey != null && !accessKey.isBlank() && secretKey != null && !secretKey.isBlank();
    }

    private static String hostHeader(URI uri) {
        return uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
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
