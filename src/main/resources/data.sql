-- 初始化数据：分类标签 + 默认管理员
-- 默认管理员 admin / admin123
-- BCrypt('admin123') log_rounds=10
-- 哈希: $2a$10$X8BFR6PMmsRmEpw8CvNzpu5Kjs9FgqRtpIu2NrES92wsVNN5hbPfu

INSERT IGNORE INTO feedback_tag (id, name, color) VALUES
    (1, '教学', '#3B82F6'),
    (2, '后勤', '#EFAA17'),
    (3, '设施', '#27D2BF'),
    (4, '安全', '#E8463A'),
    (5, '其他', '#85FABF');

INSERT IGNORE INTO admin_user (username, password_bcrypt, display_name, role) VALUES
    ('admin', '$2a$10$X8BFR6PMmsRmEpw8CvNzpu5Kjs9FgqRtpIu2NrES92wsVNN5hbPfu', '系统管理员', 'ADMIN');
