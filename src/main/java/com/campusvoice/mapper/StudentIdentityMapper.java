package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.StudentIdentity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface StudentIdentityMapper extends BaseMapper<StudentIdentity> {
    @Select("SELECT * FROM student_identity WHERE student_user_id = #{userId} LIMIT 1")
    StudentIdentity selectByUserId(@Param("userId") Long userId);

    @Select("SELECT * FROM student_identity WHERE student_no_hmac = #{hmac} LIMIT 1")
    StudentIdentity selectByStudentNoHmac(@Param("hmac") String hmac);

    @Select("SELECT * FROM student_identity WHERE phone_hmac = #{hmac} LIMIT 1")
    StudentIdentity selectByPhoneHmac(@Param("hmac") String hmac);
}
