-- ============================================================
-- CampusVoice Server 建表 DDL
-- 依据：04_详细设计文档_DDD.md §二
-- 说明：email_hash 为技术债 TD-5 的落地——加密邮箱无法直接查重，
--       额外存一份 SHA-256(email+pepper) 哈希专用于查找。
-- 安全加固（10_后端修改文档）：email_hash 唯一约束、refresh token 轮转版本、
--       验证码错误次数持久化（attempts）、审计日志区分改前/改后值。
-- ============================================================

CREATE TABLE IF NOT EXISTS student_user (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '自增主键',
    anonymous_id    VARCHAR(128) NOT NULL UNIQUE COMMENT 'SHA-256(student_id + per-user salt)',
    nickname_hash   VARCHAR(128) NOT NULL COMMENT 'SHA-256(昵称 + per-user salt)，展示一律同学A',
    email_cipher    VARCHAR(512) NOT NULL COMMENT 'AES-256-GCM 加密邮箱(Base64)',
    email_iv        VARCHAR(64)  NOT NULL COMMENT 'AES-GCM 12字节 IV(Base64)',
    email_hash      VARCHAR(128) NULL COMMENT 'SHA-256(email+pepper)，仅用于按邮箱查重/查找',
    algo_version    VARCHAR(16)  NOT NULL DEFAULT 'v2' COMMENT 'v1=MD5, v2=SHA-256',
    salt            VARCHAR(64)  NOT NULL COMMENT 'per-user 随机盐 64 hex',
    email_verified  TINYINT(1)   NOT NULL DEFAULT 1,
    token_version   INT          NOT NULL DEFAULT 0 COMMENT 'refresh token 轮转版本',
    banned          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '多次被撤销/驳回后封禁账号',
    banned_at       DATETIME     NULL COMMENT '封禁时间',
    banned_reason   VARCHAR(255) NULL COMMENT '封禁原因',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_anonymous_id (anonymous_id),
    UNIQUE KEY uk_email_hash (email_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生用户（脱敏存储 v2）';

CREATE TABLE IF NOT EXISTS admin_user (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    username        VARCHAR(64)  NOT NULL UNIQUE,
    password_bcrypt VARCHAR(128) NOT NULL COMMENT 'BCrypt 哈希',
    display_name    VARCHAR(64)  NOT NULL,
    role            VARCHAR(32)  NOT NULL DEFAULT 'ADMIN',
    locked          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '5次失败后锁定30分钟',
    locked_until    DATETIME     NULL,
    failed_attempts INT          NOT NULL DEFAULT 0,
    token_version   INT          NOT NULL DEFAULT 0 COMMENT 'refresh token 轮转版本',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='管理员账号';

CREATE TABLE IF NOT EXISTS feedback_tag (
    id          TINYINT PRIMARY KEY,
    name        VARCHAR(32) NOT NULL UNIQUE COMMENT '教学/后勤/设施/安全/其他',
    color       VARCHAR(16) DEFAULT '#0FDC78',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='分类标签（预置5条）';

CREATE TABLE IF NOT EXISTS feedback (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id      BIGINT       NOT NULL COMMENT '关联 student_user.id',
    title           VARCHAR(100) NOT NULL COMMENT '意见标题',
    content         TEXT         NOT NULL COMMENT '意见正文',
    tag_id          TINYINT      NULL COMMENT '分类结果（AI 初判，可人工修改）',
    emotion         VARCHAR(16)  NULL COMMENT 'POSITIVE/NEGATIVE/NEUTRAL',
    emotion_score   DECIMAL(3,2) NULL COMMENT '情绪强度 0-1',
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/HANDLING/REPLIED/CLOSED/PUBLICITY/REJECTED(历史)/MERGED',
    ai_confidence   DECIMAL(3,2) NULL COMMENT 'AI 分类置信度 <0.7 标记待人工',
    merged_from_id  BIGINT       NULL COMMENT '被合并时指向主意见',
    ai_flagged      VARCHAR(255) NULL COMMENT 'AI 敏感词命中，逗号分隔',
    urge_count      INT          NOT NULL DEFAULT 0 COMMENT '代催/附议数（计入广场与管理员队列排序权重）',
    comment_count   INT          NOT NULL DEFAULT 0 COMMENT '评论数',
    content_hash    VARCHAR(64)  NULL COMMENT 'HMAC(pepper, 归一化标题+正文)，用于内容去重',
    publicity_start_at DATETIME  NULL COMMENT '撤销已发布提交进入公示期的开始时间',
    publicity_until DATETIME     NULL COMMENT '公示期截止时间',
    revoked_at      DATETIME     NULL COMMENT '撤销发布时间',
    revoke_reason   VARCHAR(255) NULL COMMENT '撤销发布原因',
    deleted         TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '逻辑删除（管理员软删除）',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_student_id (student_id),
    INDEX idx_tag_id (tag_id),
    INDEX idx_status (status),
    INDEX idx_emotion (emotion),
    INDEX idx_urge_count (urge_count),
    INDEX idx_content_hash (content_hash),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见主表';

CREATE TABLE IF NOT EXISTS feedback_reply (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id     BIGINT      NOT NULL,
    sender_role     VARCHAR(16) NOT NULL COMMENT 'ADMIN / STUDENT',
    reply_content   TEXT        NOT NULL,
    reply_type      VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL / AI_DRAFT / HUMAN_EDITED',
    ai_draft_ref    VARCHAR(64) NULL COMMENT '基于 AI 草稿时关联 ai_audit_log.id',
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_feedback_id (feedback_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='回复历史（支持多轮）';

CREATE TABLE IF NOT EXISTS feedback_image (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id     BIGINT      NOT NULL,
    minio_path      VARCHAR(512) NOT NULL COMMENT 'MinIO 存储路径',
    file_name       VARCHAR(128) NULL,
    file_size       INT          NULL,
    mime_type       VARCHAR(64)  NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_feedback_id_2 (feedback_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见图片';

CREATE TABLE IF NOT EXISTS ai_audit_log (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id     BIGINT      NULL COMMENT '关联意见 ID',
    action_type     VARCHAR(32) NOT NULL COMMENT 'CLASSIFY/EMOTION/SIMILAR/DRAFT/MODIFY_*',
    target_field    VARCHAR(64) NULL COMMENT '修改的字段',
    ai_output       JSON        NULL COMMENT 'AI 原始输出',
    old_value       VARCHAR(512) NULL COMMENT '人工修改前的值',
    human_input     VARCHAR(1024) NULL COMMENT '人工修改后的值',
    human_action    VARCHAR(16) NOT NULL DEFAULT 'CONFIRMED' COMMENT 'CONFIRMED/MODIFIED/DISMISSED',
    executed_by     BIGINT      NULL COMMENT '操作人（管理员ID或系统）',
    ai_provider     VARCHAR(32) NULL COMMENT '大模型供应商',
    duration_ms     INT         NULL COMMENT 'AI 调用耗时',
    success         TINYINT(1)  NOT NULL DEFAULT 1,
    error_msg       VARCHAR(512) NULL,
    prompt_snippet  VARCHAR(1024) NULL COMMENT 'Prompt 片段留痕',
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_feedback_id_3 (feedback_id),
    INDEX idx_action_type (action_type),
    INDEX idx_created_at_2 (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 审计日志（人机协同全程可追溯）';

-- 邮箱验证码（持久化为表，替代内存 Map，便于多实例与过期清理）
CREATE TABLE IF NOT EXISTS email_code (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    email_hash      VARCHAR(128) NOT NULL COMMENT '邮箱哈希',
    code_hash       VARCHAR(128) NOT NULL COMMENT '验证码 HMAC-SHA256 哈希（不明文存）',
    attempts        INT          NOT NULL DEFAULT 0 COMMENT '连续校验失败次数（持久化，多实例共享）',
    expires_at      DATETIME     NOT NULL,
    used            TINYINT(1)   NOT NULL DEFAULT 0,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_email_hash_2 (email_hash),
    INDEX idx_expires_at (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='邮箱验证码';

-- 登录会话（refresh token 轮转单位：每个会话独立版本，支持同账号多设备/多标签页并行，互不踢下线）
CREATE TABLE IF NOT EXISTS auth_session (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id      VARCHAR(64)  NOT NULL COMMENT '会话 ID（refresh token sid claim）',
    user_id         BIGINT       NOT NULL,
    user_type       VARCHAR(16)  NOT NULL COMMENT 'STUDENT / ADMIN',
    token_version   INT          NOT NULL DEFAULT 0 COMMENT '该会话当前 refresh token 版本',
    expires_at      DATETIME     NOT NULL COMMENT '会话过期时间（与 refresh token 有效期一致）',
    revoked         TINYINT(1)   NOT NULL DEFAULT 0,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_session_id (session_id),
    INDEX idx_auth_session_user (user_id, user_type),
    INDEX idx_auth_session_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录会话（多会话 refresh token 轮转）';


-- 学生实名身份绑定（全局 pepper HMAC 用于学号/姓名/手机判重；per-user salt SHA-256 仅脱敏展示）
CREATE TABLE IF NOT EXISTS student_identity (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_user_id         BIGINT       NOT NULL,
    student_no_hmac         VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化学号)，全局唯一判重',
    name_hmac               VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化姓名)，全局判重',
    phone_hmac              VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化手机号)，全局唯一判重',
    student_no_display_hash VARCHAR(64)  NULL COMMENT 'per-user salt SHA-256，仅脱敏展示',
    name_display_hash       VARCHAR(64)  NULL COMMENT 'per-user salt SHA-256，仅脱敏展示',
    phone_display_hash      VARCHAR(64)  NULL COMMENT 'per-user salt SHA-256，仅脱敏展示',
    bound_ip                VARCHAR(64)  NULL,
    bound_device            VARCHAR(128) NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_identity_user (student_user_id),
    UNIQUE KEY uk_identity_student_no (student_no_hmac),
    UNIQUE KEY uk_identity_phone (phone_hmac),
    INDEX idx_identity_name (name_hmac)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生身份绑定（学号/姓名/手机）';

-- 短信验证码（手机号绑定验证；手机号仅存 HMAC，不存明文）
CREATE TABLE IF NOT EXISTS sms_code (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    phone_hmac      VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化手机号)',
    code_hash       VARCHAR(128) NOT NULL COMMENT '验证码 HMAC-SHA256 哈希',
    attempts        INT          NOT NULL DEFAULT 0 COMMENT '错误次数（达上限作废）',
    expires_at      DATETIME     NOT NULL,
    used            TINYINT(1)   NOT NULL DEFAULT 0,
    request_ip      VARCHAR(64)  NULL,
    device_id       VARCHAR(128) NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_sms_phone (phone_hmac, created_at),
    INDEX idx_sms_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='短信验证码';

-- 风控行为日志（IP/设备/绑定失败/每日配额计数依据）
CREATE TABLE IF NOT EXISTS risk_action_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    action      VARCHAR(32)  NOT NULL COMMENT 'SEND_EMAIL_CODE/SEND_SMS_CODE/SUBMIT_FEEDBACK/URGE_FEEDBACK/COMMENT_FEEDBACK/IDENTITY_BIND_FAIL/IDENTITY_BIND_SUCCESS',
    student_id  BIGINT       NULL,
    ip          VARCHAR(64)  NULL,
    device_id   VARCHAR(128) NULL,
    detail      VARCHAR(128) NULL,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_risk_action_time (action, created_at),
    INDEX idx_risk_student (action, student_id, created_at),
    INDEX idx_risk_ip (action, ip, created_at),
    INDEX idx_risk_device (action, device_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='风控行为日志（频控与配额）';

-- 意见代催/附议（同一用户对同一意见只能代催一次；代催数计入 feedback.urge_count 排序权重）
CREATE TABLE IF NOT EXISTS feedback_urge (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id BIGINT NOT NULL,
    student_id  BIGINT NOT NULL,
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_urge_feedback_student (feedback_id, student_id),
    INDEX idx_urge_feedback (feedback_id),
    INDEX idx_urge_student (student_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见代催（附议提权）';

-- 意见广场评论（学生/管理员均可评论；作者展示用匿名标识）
CREATE TABLE IF NOT EXISTS feedback_comment (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id BIGINT       NOT NULL,
    author_role VARCHAR(16)  NOT NULL COMMENT 'STUDENT / ADMIN',
    author_id   BIGINT       NOT NULL,
    content     VARCHAR(500) NOT NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_comment_feedback (feedback_id, created_at),
    INDEX idx_comment_author (author_role, author_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见广场评论';

-- 学生登录凭证（v1.3：手机号登录/密码登录；邮箱仍存于 student_user）
-- 手机号仅以 HMAC(pepper) 判重查找 + AES 加密用于本人脱敏展示；密码为 BCrypt 哈希
CREATE TABLE IF NOT EXISTS student_auth_credential (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_user_id BIGINT       NOT NULL COMMENT '关联 student_user.id',
    phone_hash      VARCHAR(128) NULL COMMENT 'HMAC-SHA256(pepper, 归一化手机号)，登录查找与唯一判重',
    phone_cipher    VARCHAR(512) NULL COMMENT 'AES-256-GCM 加密手机号（Base64）',
    phone_iv        VARCHAR(64)  NULL COMMENT 'AES-GCM IV（Base64）',
    password_hash   VARCHAR(128) NULL COMMENT 'BCrypt 登录密码哈希（验证码注册用户可为空）',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_auth_cred_user (student_user_id),
    UNIQUE KEY uk_auth_cred_phone (phone_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生登录凭证（手机号登录、密码登录）';
