package com.oism.application.order.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oism.application.order.WebhookOrderRequest;
import com.oism.domain.exception.BusinessException;
import com.oism.domain.exception.ErrorCode;
import com.oism.domain.model.OrderChannel;
import com.oism.domain.model.Sku;
import com.oism.domain.repository.SkuRepository;
@Component
public class TikTokPayloadAdapter implements WebhookPayloadAdapter {

    private final ObjectMapper objectMapper;
    private final SkuRepository skuRepository;

    public TikTokPayloadAdapter(ObjectMapper objectMapper, SkuRepository skuRepository) {
        this.objectMapper = objectMapper;
        this.skuRepository = skuRepository;
    }

    @Override
    public OrderChannel supportedChannel() {
        return OrderChannel.TIKTOK;
    }
    @Override
    public WebhookOrderRequest adapt(String rawPayload, UUID tenantId, UUID defaultBranchId) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            
            // 1. Ánh xạ các trường cơ bản của TikTok
            String externalOrderId = root.path("order_id").asText();
            String customerName = root.path("buyer_email").asText();
            String address = root.path("shipping_address").asText();
            
            // 2. Ánh xạ danh sách sản phẩm (line_items)
            List<WebhookOrderRequest.WebhookItem> items = new ArrayList<>();
            JsonNode itemListNode = root.path("line_items");
            
            for (JsonNode item : itemListNode) {
                // TikTok trả về seller_sku, ta phải tra cứu để lấy skuId nội bộ
                String skuCode = item.path("seller_sku").asText();
                int quantity = item.path("quantity").asInt();
                
                Sku sku = skuRepository.findByTenantIdAndCode(tenantId, skuCode)
                        .orElseThrow(() -> new BusinessException(ErrorCode.PR40401, 
                                "Không tìm thấy SKU: " + skuCode));
                
                items.add(new WebhookOrderRequest.WebhookItem(sku.getId(), quantity));
            }
            
            // 3. Trả về Request chuẩn
            return new WebhookOrderRequest(defaultBranchId, externalOrderId, customerName, null, address, items);
            
        } catch (Exception e) {
            if (e instanceof BusinessException) throw (BusinessException) e;
            throw new BusinessException(ErrorCode.OD40001, "Payload TikTok không hợp lệ: " + e.getMessage());
        }
    }
}