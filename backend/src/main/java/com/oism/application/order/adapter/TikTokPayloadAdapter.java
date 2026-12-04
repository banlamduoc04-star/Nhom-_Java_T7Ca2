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
        JsonNode root = WebhookPayloadSupport.parseJson(objectMapper, rawPayload, "TikTok");
        UUID branchId = WebhookPayloadSupport.resolveBranchId(root, defaultBranchId);
        String externalOrderId = WebhookPayloadSupport.firstNonBlank(
                root.path("order_id").asText(null),
                root.path("externalOrderId").asText(null));
        JsonNode recipient = root.path("recipient");
        String customerName = WebhookPayloadSupport.firstNonBlank(
                recipient.path("name").asText(null),
                root.path("buyer_email").asText(null),
                root.path("customerName").asText(null));
        String customerPhone = WebhookPayloadSupport.firstNonBlank(
                recipient.path("phone_number").asText(null),
                root.path("customerPhone").asText(null));
        String address = WebhookPayloadSupport.firstNonBlank(
                recipient.path("full_address").asText(null),
                root.path("shipping_address").asText(null),
                root.path("shippingAddress").asText(null));
        List<WebhookOrderRequest.WebhookItem> items = WebhookPayloadSupport.parseItems(
                root, "line_items", "seller_sku", null, tenantId, skuRepository);
        return new WebhookOrderRequest(branchId, externalOrderId, customerName, customerPhone, address, items);
    }
}
