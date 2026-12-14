package com.campusvoice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusvoice.entity.AdminUser;
import org.apache.ibatis.annotations.Mapper;

/** AdminUser 数据访问 */
@Mapper
public interface AdminUserMapper extends BaseMapper<AdminUser> {}
