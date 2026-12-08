package com.campus.repair.module.material;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("material_request")
public class MaterialRequest {
    public enum Status { REQUESTED, PURCHASING, ISSUED, CANCELLED }

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Long materialId;
    private Long workerId;
    private Integer dispatchCount;
    private Long createdBy;
    private String operationKey;
    private Integer quantity;
    private String note;
    private Status status;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer purchaseQuantity;
    private Integer version;
    private LocalDateTime createdAt;
    /** 转单后，已发放的申请是否待原承接人确认归还 */
    private Boolean returnPending;

    public record View(Long id, Long orderId, String orderNo, Long materialId, String materialName,
                       String unit, Integer stock, String workerName, Integer quantity,
                       String note, Status status, Integer purchaseQuantity,
                       Integer version, LocalDateTime createdAt, boolean activeOrder,
                       LocalDateTime receivedAt, LocalDateTime issuedAt, String issuerName,
                       LocalDateTime returnedAt, Boolean returnPending) {
    }
}
