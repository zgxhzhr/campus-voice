package com.campusvoice.vo;

import lombok.Data;

import java.time.LocalDateTime;

/** 身份绑定状态（不返回任何明文 PII；displayCode 为脱敏展示码） */
@Data
public class IdentityBindingVO {
    private boolean bound;
    private boolean studentNoBound;
    private boolean nameBound;
    private boolean phoneBound;
    /** 脱敏展示码，由 per-user salt SHA-256 派生，不用于判重 */
    private String displayCode;
    private LocalDateTime boundAt;
}
