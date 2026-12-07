package com.campus.repair.module.material;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("repair_material")
public class MaterialItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String unit;
    private Integer stock;
}
