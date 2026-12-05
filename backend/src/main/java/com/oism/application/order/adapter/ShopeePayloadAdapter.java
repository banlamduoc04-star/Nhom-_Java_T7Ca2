package com.oism.application.order.adapter;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oism.application.order.WebhookOrderRequest;
import com.oism.domain.model.OrderChannel;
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
        JsonNode root = WebhookPayloadSupport.parseJson(objectMapper, rawPayload, "Shopee");
        UUID branchId = WebhookPayloadSupport.resolveBranchId(root, defaultBranchId);
        String externalOrderId = WebhookPayloadSupport.firstNonBlank(
                root.path("ordersn").asText(null),
                root.path("externalOrderId").asText(null));
        String customerName = WebhookPayloadSupport.firstNonBlank(
                root.path("buyer_username").asText(null),
                root.path("customerName").asText(null));
        String customerPhone = WebhookPayloadSupport.firstNonBlank(
                root.path("recipient_address").path("phone").asText(null),
                root.path("customerPhone").asText(null));
        String address = WebhookPayloadSupport.firstNonBlank(
                root.path("recipient_address").path("full_address").asText(null),
                root.path("shippingAddress").asText(null));
        List<WebhookOrderRequest.WebhookItem> items = WebhookPayloadSupport.parseItems(
                root, "item_list", "model_sku", "model_quantity_purchased", tenantId, skuRepository);
        return new WebhookOrderRequest(branchId, externalOrderId, customerName, customerPhone, address, items);
    }
}
