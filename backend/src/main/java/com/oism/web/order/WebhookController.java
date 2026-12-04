package com.oism.web.order;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.oism.application.order.OrderLine;
import com.oism.application.order.OrderService;
import com.oism.application.order.OrderView;
import com.oism.application.order.WebhookCaller;
import com.oism.application.order.WebhookOrderRequest;
import com.oism.application.order.adapter.WebhookPayloadAdapter;
import com.oism.domain.exception.BusinessException;
import com.oism.domain.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;

/**
 * Webhook nhan don tu san TMDT (FR-ORD-01, FR-SIM-01): POST /webhooks/{channel}, header X-Api-Key.
 * Tenant va san lay tu API key (WebhookApiKeyFilter), khong lay tu request. Don duoc tao va giu hang ngay.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
@Tag(name = "Webhooks", description = "FR-SIM-01: nhận đơn từ sàn, xác thực bằng API key của tenant (header X-Api-Key)")
public class WebhookController {

    private final OrderService orderService;
    private final List<WebhookPayloadAdapter> adapters;

    // [SỬA LỖI ARCHITECTURE] Bỏ BranchRepository khỏi constructor
    public WebhookController(OrderService orderService, List<WebhookPayloadAdapter> adapters) {
        this.orderService = orderService;
        this.adapters = adapters;
    }

    public record CancelWebhookRequest(@NotBlank String externalOrderId, @NotBlank String reason) {}

    @PostMapping("/{channel}")
    @Operation(summary = "Nhận đơn từ sàn SHOPEE/TIKTOK, tạo và giữ hàng (header X-Api-Key). "
            + "Lỗi: 401 OD40101 key sai, 400 OD40001, 409 OD40902 đơn trùng, 409 IV40901 hết hàng",
            parameters = @Parameter(name = "X-Api-Key", in = ParameterIn.HEADER, required = true,
                    description = "API key webhook của tenant cho đúng sàn (Owner sinh ở Cài đặt)"))
    public ResponseEntity<OrderView> receiveWebhook(@AuthenticationPrincipal WebhookCaller caller,
                                                    @RequestBody String rawPayload) {
        
        // 1. Tìm Adapter tương ứng với sàn
        WebhookPayloadAdapter adapter = adapters.stream()
                .filter(a -> a.supportedChannel() == caller.channel())
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.OD40001, 
                        "Sàn không hỗ trợ: " + caller.channel()));

        // 2. Lấy chi nhánh mặc định (Gọi qua Service, không gọi trực tiếp Repository)
        UUID defaultBranchId = orderService.getDefaultBranchId(caller.tenantId());

        // 3. Dùng Adapter để "dịch" payload thô
        WebhookOrderRequest req = adapter.adapt(rawPayload, caller.tenantId(), defaultBranchId);

        // 4. Gọi OrderService
        List<OrderLine> lines = req.items().stream()
                .map(i -> new OrderLine(i.skuId(), i.quantity()))
                .toList();
        OrderView view = orderService.createAndReserve(
                caller.tenantId(), null, req.branchId(), caller.channel(), req.externalOrderId(),
                req.customerName(), req.customerPhone(), req.shippingAddress(), lines);
                
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @PostMapping("/{channel}/cancel")
    @Operation(summary = "Nhận webhook hủy đơn từ sàn, nhả tồn kho tương ứng")
    public ResponseEntity<Void> cancelWebhook(@AuthenticationPrincipal WebhookCaller caller,
                                              @RequestBody CancelWebhookRequest req) {
        orderService.cancelByExternalOrderId(caller.tenantId(), caller.channel(), 
                req.externalOrderId(), req.reason());
        return ResponseEntity.noContent().build();
    }
}