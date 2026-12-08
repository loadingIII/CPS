package com.campus.repair.module.material;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MaterialItemMapper extends BaseMapper<MaterialItem> {
    @Select("SELECT * FROM repair_material WHERE id = #{id} FOR UPDATE")
    MaterialItem lockById(@Param("id") Long id);
}
