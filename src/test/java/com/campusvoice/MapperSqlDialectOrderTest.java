package com.campusvoice;

import com.campusvoice.mapper.AdminUserMapper;
import com.campusvoice.mapper.EmailCodeMapper;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M1 防回归：MySQL 单表 UPDATE 的 SET 从左到右求值，CASE 判定必须写在自增赋值之前，
 * 否则第 4 次失败就会提前锁定/作废（H2 测不出，故直接断言 SQL 文本顺序）。
 */
class MapperSqlDialectOrderTest {

    private static String sql(Class<?> mapper, String method, Class<?>... params) throws Exception {
        Method m = mapper.getMethod(method, params);
        Update update = m.getAnnotation(Update.class);
        return String.join(" ", update.value()).toLowerCase(Locale.ROOT);
    }

    @Test
    void adminFailureCaseIsEvaluatedBeforeIncrement() throws Exception {
        String sql = sql(AdminUserMapper.class, "incrementFailedAttempts", Long.class, int.class, java.time.LocalDateTime.class);
        int casePos = sql.indexOf("case when failed_attempts + 1 >= #{maxattempts}");
        int incPos = sql.indexOf("failed_attempts = failed_attempts + 1");
        assertTrue(casePos >= 0 && incPos > casePos,
                "CASE 必须先于 failed_attempts 自增赋值: " + sql);
    }

    @Test
    void emailCodeUsedCaseIsEvaluatedBeforeIncrement() throws Exception {
        String sql = sql(EmailCodeMapper.class, "incrementAttempts", Long.class, int.class);
        int casePos = sql.indexOf("case when attempts + 1 >= #{maxattempts}");
        int incPos = sql.indexOf("attempts = attempts + 1");
        assertTrue(casePos >= 0 && incPos > casePos,
                "CASE 必须先于 attempts 自增赋值: " + sql);
    }
}
