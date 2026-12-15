-- 修复已初始化旧库中因 data.sql 按 GBK 读取导致的分类标签乱码（UTF-8 中文 -> 鏁欏/鍚庡嫟/璁炬柦/瀹夊叏/鍏朵粬）
-- 用法：mysql --default-character-set=utf8mb4 -u root -p campus_voice < sql/fix_feedback_tag_encoding.sql
-- 说明：新库已通过 spring.sql.init.encoding=UTF-8 永久修复，无需执行本脚本。
SET NAMES utf8mb4;
UPDATE feedback_tag SET name = '教学' WHERE id = 1;
UPDATE feedback_tag SET name = '后勤' WHERE id = 2;
UPDATE feedback_tag SET name = '设施' WHERE id = 3;
UPDATE feedback_tag SET name = '安全' WHERE id = 4;
UPDATE feedback_tag SET name = '其他' WHERE id = 5;
