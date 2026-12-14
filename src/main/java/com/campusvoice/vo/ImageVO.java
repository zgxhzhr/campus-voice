package com.campusvoice.vo;

import lombok.Data;
import java.time.LocalDateTime;

/** 图片对外视图：minioPath 是内部对象名，前端应使用 url 字段 */
@Data
public class ImageVO {
    private Long id;
    private String fileName;
    private Integer fileSize;
    private String mimeType;
    /** 可直接访问的图片 URL（由 minio.public-url + bucket + minioPath 拼出） */
    private String url;
    private LocalDateTime createdAt;
}
