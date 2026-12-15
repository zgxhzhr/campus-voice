-- 初始化数据：仅预置分类标签
-- 管理员账号不再写入固定弱口令：
--   首次部署由 AdminInitializer 在 admin_user 表为空时按环境变量 ADMIN_INIT_PASSWORD
--   （或 ADMIN_INIT_PASSWORD_HASH，BCrypt 哈希）创建；未配置则不创建并输出告警。
--   详见 docs/07_部署手册.md 与 docs/10_后端修改文档.md P0-4。

INSERT IGNORE INTO feedback_tag (id, name, color) VALUES
    (1, '教学', '#3B82F6'),
    (2, '后勤', '#EFAA17'),
    (3, '设施', '#27D2BF'),
    (4, '安全', '#E8463A'),
    (5, '其他', '#85FABF');
