package com.campus.repair.module.material;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface MaterialRequestMapper extends BaseMapper<MaterialRequest> {
    String VIEW_QUERY = """
            SELECT r.id, r.order_id, o.order_no, r.material_id, m.name AS material_name,
                   m.unit, m.stock, u.name AS worker_name, r.quantity, r.note, r.status,
                   r.purchase_quantity, r.version, r.created_at,
                   IF(o.status = 'PROCESSING' AND o.worker_id = r.worker_id
                      AND o.dispatch_count = r.dispatch_count, 1, 0) AS active_order,
                   (SELECT MAX(l.created_at) FROM material_stock_log l
                     WHERE l.request_id = r.id AND l.kind = 'PURCHASE_IN') AS received_at,
                   (SELECT MAX(l.created_at) FROM material_stock_log l
                     WHERE l.request_id = r.id AND l.kind = 'ISSUE') AS issued_at,
                   (SELECT i.name FROM material_stock_log l
                      JOIN sys_user i ON i.id = l.operator_id
                     WHERE l.request_id = r.id AND l.kind = 'ISSUE'
                     ORDER BY l.id DESC LIMIT 1) AS issuer_name,
                   (SELECT MAX(l.created_at) FROM material_stock_log l
                     WHERE l.request_id = r.id AND l.kind = 'RETURN_IN') AS returned_at,
                   r.return_pending
            FROM material_request r
            JOIN repair_order o ON o.id = r.order_id
            JOIN repair_material m ON m.id = r.material_id
            JOIN sys_user u ON u.id = r.worker_id
            """;

    @Select("SELECT * FROM material_request WHERE id = #{id} FOR UPDATE")
    MaterialRequest lockById(@Param("id") Long id);

    @Select("""
            <script>
            """ + VIEW_QUERY + """
            <where>
              <if test="orderId != null">AND r.order_id = #{orderId}</if>
              <if test="status != null">AND r.status = #{status}</if>
            </where>
            ORDER BY r.id DESC
            </script>
            """)
    Page<MaterialRequest.View> findPage(Page<MaterialRequest.View> page, @Param("orderId") Long orderId,
                                       @Param("status") MaterialRequest.Status status);

    @Select(VIEW_QUERY + " WHERE r.order_id = #{orderId} AND r.worker_id = #{workerId} ORDER BY r.id DESC")
    List<MaterialRequest.View> findForWorker(@Param("orderId") Long orderId, @Param("workerId") Long workerId);
}
