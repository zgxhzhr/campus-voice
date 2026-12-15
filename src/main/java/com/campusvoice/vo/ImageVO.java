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
    /** 可直接访问的图片 URL（私有 bucket 为短时效预签名 GET URL；未配密钥时回退对外直链） */
    private String url;
    private LocalDateTime createdAt;
}
