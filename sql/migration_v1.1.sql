-- ============================================================
-- CampusVoice 数据库迁移脚本：旧库（基准 schema.sql @ 22dcbb3 / 4831187）-> v1.1（BACKEND-FIX-v1.0 + 审查修复）
-- 适用：MySQL 8.0+，仅在已用旧 schema.sql 初始化过的数据库执行一次；
--       新库直接执行 src/main/resources/schema.sql 即可，无需运行本脚本。
-- 执行示例：mysql -u root -p campus_voice < sql/migration_v1.1.sql
-- 建议执行前备份：mysqldump -u root -p campus_voice > backup_before_v1.1.sql
-- ============================================================

-- 1) 管理员：refresh token 版本列
ALTER TABLE admin_user
    ADD COLUMN token_version INT NOT NULL DEFAULT 0 COMMENT 'refresh token 轮转版本' AFTER failed_attempts;

-- 2) 学生：refresh token 版本列
ALTER TABLE student_user
    ADD COLUMN token_version INT NOT NULL DEFAULT 0 COMMENT 'refresh token 轮转版本' AFTER email_verified;

-- 3) 学生 email_hash 改唯一索引：先清理历史重复值，避免唯一索引创建失败
--    保留每组 email_hash 中 id 最小的一条，其余置 NULL（应用层仍按 email_cipher 完整保留邮箱，不丢数据）
UPDATE student_user s
JOIN (
    SELECT email_hash, MIN(id) AS keep_id
    FROM student_user
    WHERE email_hash IS NOT NULL
    GROUP BY email_hash
    HAVING COUNT(*) > 1
) d ON d.email_hash = s.email_hash AND s.id <> d.keep_id
SET s.email_hash = NULL;

ALTER TABLE student_user
    DROP INDEX idx_email_hash,
    ADD UNIQUE KEY uk_email_hash (email_hash);

-- 4) 邮箱验证码：持久化错误次数（多实例共享，达上限作废）
ALTER TABLE email_code
    ADD COLUMN attempts INT NOT NULL DEFAULT 0 COMMENT '连续校验失败次数（达上限作废）' AFTER code_hash;

-- 5) AI 审计日志：记录改前值，扩展 human_input 列宽（防草稿/长文本写入失败）
ALTER TABLE ai_audit_log
    ADD COLUMN old_value VARCHAR(512) NULL COMMENT '人工修改前的值' AFTER ai_output,
    MODIFY COLUMN human_input VARCHAR(1024) NULL COMMENT '人工修改后的值（修改场景）';

-- 6) 登录会话表：每个登录会话独立轮转 refresh token，支持同账号多设备/多标签页并行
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

-- 7) 停用旧 data.sql 内置的公开弱口令管理员 admin/admin123（BCrypt 哈希与旧 data.sql 一致）
--    说明：AdminInitializer 启动时会识别该弱口令账号：
--      - 已配置 ADMIN_INIT_PASSWORD / ADMIN_INIT_PASSWORD_HASH -> 自动重置为强口令并解锁；
--      - 未配置 -> 保持停用（锁定至 9999 年）并输出 ERROR 告警。
--    MySQL 的 UPDATE 按从左到右赋值，locked_until 放在 token_version 之前读取旧值无影响（不引用被更新列）。
UPDATE admin_user
SET password_bcrypt = '$2a$10$X8BFR6PMmsRmEpw8CvNzpu5Kjs9FgqRtpIu2NrES92wsVNN5hbPfu',
    locked = 1,
    locked_until = '9999-12-31 23:59:59',
    token_version = token_version + 1
WHERE username = 'admin'
  AND password_bcrypt = '$2a$10$X8BFR6PMmsRmEpw8CvNzpu5Kjs9FgqRtpIu2NrES92wsVNN5hbPfu';

-- 8) 校验（人工执行确认）：
-- SHOW COLUMNS FROM admin_user LIKE 'token_version';
-- SHOW COLUMNS FROM student_user LIKE 'token_version';
-- SHOW COLUMNS FROM email_code LIKE 'attempts';
-- SHOW COLUMNS FROM ai_audit_log LIKE 'old_value';
-- SHOW INDEX FROM student_user WHERE Key_name = 'uk_email_hash';
-- SHOW TABLES LIKE 'auth_session';
