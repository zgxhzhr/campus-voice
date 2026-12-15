-- ============================================================
-- CampusVoice 数据库迁移：v1.1 -> v1.2（匿名身份绑定 + 意见广场代催/评论 + 管理员撤销发布）
-- 适用：已执行过 schema.sql（v1.1，提交 82d8993/2ef3513 时期）的 MySQL 8.0+ 数据库；
--       若仍为更早旧库，请先执行 sql/migration_v1.1.sql 再执行本脚本。新库直接执行 schema.sql 即可。
-- 执行：mysql -u root -p campus_voice < sql/migration_v1.2.sql
-- ============================================================

-- 学生账号封禁字段（多次被撤销已发布提交/驳回后自动封禁）
ALTER TABLE student_user
    ADD COLUMN banned TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否封禁' AFTER token_version,
    ADD COLUMN banned_at DATETIME NULL COMMENT '封禁时间' AFTER banned,
    ADD COLUMN banned_reason VARCHAR(255) NULL COMMENT '封禁原因' AFTER banned_at;

ALTER TABLE feedback
    ADD COLUMN urge_count INT NOT NULL DEFAULT 0 COMMENT '代催/附议数（排序权重）' AFTER ai_flagged,
    ADD COLUMN comment_count INT NOT NULL DEFAULT 0 COMMENT '评论数' AFTER urge_count,
    ADD COLUMN content_hash VARCHAR(64) NULL COMMENT 'HMAC(pepper, 归一化标题+正文)，内容去重' AFTER comment_count,
    ADD COLUMN publicity_start_at DATETIME NULL COMMENT '公示期开始时间' AFTER content_hash,
    ADD COLUMN publicity_until DATETIME NULL COMMENT '公示期截止时间' AFTER publicity_start_at,
    ADD COLUMN revoked_at DATETIME NULL COMMENT '撤销发布时间' AFTER publicity_until,
    ADD COLUMN revoke_reason VARCHAR(255) NULL COMMENT '撤销发布原因' AFTER revoked_at,
    ADD INDEX idx_urge_count (urge_count),
    ADD INDEX idx_content_hash (content_hash);

CREATE TABLE IF NOT EXISTS student_identity (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_user_id         BIGINT       NOT NULL,
    student_no_hmac         VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化学号)',
    name_hmac               VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化姓名)',
    phone_hmac              VARCHAR(64)  NOT NULL COMMENT 'HMAC-SHA256(pepper, 归一化手机号)',
    student_no_display_hash VARCHAR(64)  NULL COMMENT 'per-user salt SHA-256，仅脱敏展示',
    name_display_hash       VARCHAR(64)  NULL,
    phone_display_hash      VARCHAR(64)  NULL,
    bound_ip                VARCHAR(64)  NULL,
    bound_device            VARCHAR(128) NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_identity_user (student_user_id),
    UNIQUE KEY uk_identity_student_no (student_no_hmac),
    UNIQUE KEY uk_identity_phone (phone_hmac),
    INDEX idx_identity_name (name_hmac)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生身份绑定（学号/姓名/手机）';

CREATE TABLE IF NOT EXISTS sms_code (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    phone_hmac      VARCHAR(64)  NOT NULL,
    code_hash       VARCHAR(128) NOT NULL,
    attempts        INT          NOT NULL DEFAULT 0,
    expires_at      DATETIME     NOT NULL,
    used            TINYINT(1)   NOT NULL DEFAULT 0,
    request_ip      VARCHAR(64)  NULL,
    device_id       VARCHAR(128) NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_sms_phone (phone_hmac, created_at),
    INDEX idx_sms_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='短信验证码';

CREATE TABLE IF NOT EXISTS risk_action_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    action      VARCHAR(32)  NOT NULL,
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

CREATE TABLE IF NOT EXISTS feedback_urge (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id BIGINT NOT NULL,
    student_id  BIGINT NOT NULL,
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_urge_feedback_student (feedback_id, student_id),
    INDEX idx_urge_feedback (feedback_id),
    INDEX idx_urge_student (student_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见代催（附议提权）';

CREATE TABLE IF NOT EXISTS feedback_comment (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id BIGINT       NOT NULL,
    author_role VARCHAR(16)  NOT NULL,
    author_id   BIGINT       NOT NULL,
    content     VARCHAR(500) NOT NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_comment_feedback (feedback_id, created_at),
    INDEX idx_comment_author (author_role, author_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见广场评论';

-- 历史 REJECTED 状态数据保留只读；新流程不再产生驳回，统一由 PUBLICITY（公示期）承接撤销发布。
