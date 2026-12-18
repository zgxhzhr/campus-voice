-- v1.3 学生登录方式升级（手机号/邮箱 + 密码/验证码登录；邮箱换绑）
-- 适用于 v1.2 及更早版本的数据库；新库直接执行 schema.sql 即包含本表。
-- 邮箱字段仍存于 student_user；手机号登录与密码凭证存于新表（手机号仅存 HMAC + 密文，不落明文）。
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
