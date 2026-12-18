package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.StudentAuthCredential;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 学生登录凭证数据访问（手机号登录查找 + BCrypt 密码） */
@Mapper
public interface StudentAuthCredentialMapper extends BaseMapper<StudentAuthCredential> {

    @Select("SELECT * FROM student_auth_credential WHERE student_user_id = #{userId} LIMIT 1")
    StudentAuthCredential selectByUserId(@Param("userId") Long userId);

    @Select("SELECT * FROM student_auth_credential WHERE phone_hash = #{phoneHash} LIMIT 1")
    StudentAuthCredential selectByPhoneHash(@Param("phoneHash") String phoneHash);
}
