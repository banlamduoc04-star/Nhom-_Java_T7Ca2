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
public class ShopeePayloadAdapter implements WebhookPayloadAdapter {

    private final ObjectMapper objectMapper;
    private final SkuRepository skuRepository;

    public ShopeePayloadAdapter(ObjectMapper objectMapper, SkuRepository skuRepository) {
        this.objectMapper = objectMapper;
        this.skuRepository = skuRepository;
    }

    @Override
    public OrderChannel supportedChannel() {
        return OrderChannel.SHOPEE;
    }
    @Override
    public WebhookOrderRequest adapt(String rawPayload, UUID tenantId, UUID defaultBranchId) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            
            // 1. Ánh xạ các trường cơ bản của Shopee
            String externalOrderId = root.path("ordersn").asText();
            String customerName = root.path("buyer_username").asText();
            String address = root.path("recipient_address").path("full_address").asText();
            
            // 2. Ánh xạ danh sách sản phẩm (item_list)
            List<WebhookOrderRequest.WebhookItem> items = new ArrayList<>();
            JsonNode itemListNode = root.path("item_list");
            
            for (JsonNode item : itemListNode) {
                // Shopee trả về model_sku, ta phải tra cứu để lấy skuId nội bộ
                String skuCode = item.path("model_sku").asText();
                int quantity = item.path("quantity").asInt();
                
                Sku sku = skuRepository.findByTenantIdAndCode(tenantId, skuCode)
                        .orElseThrow(() -> new BusinessException(ErrorCode.PR40401, 
                                "Không tìm thấy SKU: " + skuCode));
                
                items.add(new WebhookOrderRequest.WebhookItem(sku.getId(), quantity));
            }
            
            // 3. Trả về Request chuẩn (dùng defaultBranchId theo yêu cầu)
            return new WebhookOrderRequest(defaultBranchId, externalOrderId, customerName, null, address, items);
            
        } catch (Exception e) {
            if (e instanceof BusinessException) throw (BusinessException) e;
            throw new BusinessException(ErrorCode.OD40001, "Payload Shopee không hợp lệ: " + e.getMessage());
        }
    }
}