package com.campus.repair.module.material;

import com.campus.repair.common.PageVO;
import com.campus.repair.common.RequireRole;
import com.campus.repair.common.Result;
import com.campus.repair.common.Role;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
@RequireRole({Role.ADMIN, Role.SYS_ADMIN})
@RequiredArgsConstructor
@Tag(name = "维修器材与采购")
public class MaterialController {
    private final MaterialService service;

    public record Create(@NotBlank @Size(max = 64) String name, @NotBlank @Size(max = 12) String unit) {
    }

    public record StockIn(@NotNull @Min(1) @Max(10000) Integer quantity,
                          @NotBlank @Size(max = 80) String operationKey) {
    }

    public record Request(@NotNull @Positive Long materialId, @NotNull @Min(1) @Max(10000) Integer quantity,
                          @Size(max = 200) String note, @NotBlank @Size(max = 80) String operationKey) {
    }

    public record Action(@NotNull MaterialService.Action action, @NotNull @Min(0) Integer version,
                         @Min(1) @Max(10000) Integer purchaseQuantity) {
    }

    public record ReturnConfirm(@NotNull Boolean returned) {
    }

    @GetMapping("/materials")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN, Role.REPAIRER})
    public Result<PageVO<MaterialItem>> catalog(@RequestParam(required = false) String keyword,
                                                @RequestParam(defaultValue = "1") long page,
                                                @RequestParam(defaultValue = "20") long pageSize) {
        return Result.ok(service.catalog(keyword, page, pageSize));
    }

    @PostMapping("/materials")
    public Result<MaterialItem> create(@Valid @RequestBody Create req) {
        return Result.ok(service.create(req.name(), req.unit()));
    }

    @PostMapping("/materials/{id}/stock-in")
    public Result<MaterialItem> stockIn(@PathVariable Long id, @Valid @RequestBody StockIn req) {
        return Result.ok(service.stockIn(id, req.quantity(), req.operationKey()));
    }

    @GetMapping("/materials/{id}/movements")
    public Result<PageVO<MaterialStockLog>> movements(@PathVariable Long id,
                                                       @RequestParam(defaultValue = "1") long page,
                                                       @RequestParam(defaultValue = "20") long pageSize) {
        return Result.ok(service.movements(id, page, pageSize));
    }

    @PostMapping("/orders/{id}/material-requests")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN, Role.REPAIRER})
    public Result<MaterialRequest> request(@PathVariable Long id, @Valid @RequestBody Request req) {
        return Result.ok(service.request(id, req.materialId(), req.quantity(), req.note(), req.operationKey()));
    }

    @GetMapping("/orders/{id}/material-requests")
    @RequireRole(Role.REPAIRER)
    public Result<List<MaterialRequest.View>> forWorker(@PathVariable Long id) {
        return Result.ok(service.workerRequests(id));
    }

    @GetMapping("/material-requests")
    public Result<PageVO<MaterialRequest.View>> requests(@RequestParam(required = false) Long orderId,
                                                         @RequestParam(required = false) MaterialRequest.Status status,
                                                         @RequestParam(defaultValue = "1") long page,
                                                         @RequestParam(defaultValue = "20") long pageSize) {
        return Result.ok(service.requests(orderId, status, page, pageSize));
    }

    @PostMapping("/material-requests/{id}/actions")
    public Result<MaterialRequest> act(@PathVariable Long id, @Valid @RequestBody Action req) {
        return Result.ok(service.act(id, req.action(), req.version(), req.purchaseQuantity()));
    }

    /** 转单后确认已领器材去向：returned=true 归还入库存，false 表示已用于本单（正常出库） */
    @PostMapping("/material-requests/{id}/return-confirm")
    @RequireRole({Role.REPAIRER, Role.ADMIN, Role.SYS_ADMIN})
    public Result<MaterialRequest> confirmReturn(@PathVariable Long id, @Valid @RequestBody ReturnConfirm req) {
        return Result.ok(service.confirmReturn(id, req.returned()));
    }
}
