package com.campus.repair.module.material;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("material_stock_log")
public class MaterialStockLog {
    public enum Kind { STOCK_IN, PURCHASE_IN, ISSUE, RETURN_IN }

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long materialId;
    private Long requestId;
    private Long operatorId;
    private Kind kind;
    private Integer quantity;
    private Integer balanceAfter;
    private String operationKey;
    private LocalDateTime createdAt;
}
