package com.oism.application.order.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oism.application.order.WebhookOrderRequest;
import com.oism.domain.exception.BusinessException;
import com.oism.domain.exception.ErrorCode;
import com.oism.domain.model.Sku;
import com.oism.domain.repository.SkuRepository;

/**
 * Helper dung chung cho cac adapter webhook san (Shopee, TikTok):
 * ho tro payload tho cua san va tuong thich nguoc voi payload noi bo (externalOrderId/items/skuId/branchId).
 */
final class WebhookPayloadSupport {

    private WebhookPayloadSupport() {
    }

    static JsonNode parseJson(ObjectMapper objectMapper, String rawPayload, String channelLabel) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            if (root == null || !root.isObject()) {
                throw new BusinessException(ErrorCode.OD40001, "Payload " + channelLabel + " phải là JSON object");
            }
            return root;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OD40001, "Payload " + channelLabel + " không hợp lệ: " + e.getMessage());
        }
    }

    static UUID resolveBranchId(JsonNode root, UUID defaultBranchId) {
        String raw = firstNonBlank(root.path("branchId").asText(null), root.path("branch_id").asText(null));
        if (raw == null) {
            return defaultBranchId;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.OD40001, "Chi nhánh không hợp lệ");
        }
    }

    static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
    }

    static List<WebhookOrderRequest.WebhookItem> parseItems(JsonNode root,
                                                            String platformArrayField,
                                                            String platformSkuField,
                                                            String platformQtyField,
                                                            UUID tenantId,
                                                            SkuRepository skuRepository) {
        JsonNode itemListNode = root.path(platformArrayField);
        if (!itemListNode.isArray() || itemListNode.isEmpty()) {
            itemListNode = root.path("items");
        }
        if (!itemListNode.isArray()) {
            return List.of();
        }
        List<WebhookOrderRequest.WebhookItem> items = new ArrayList<>();
        for (JsonNode item : itemListNode) {
            int quantity = resolveQuantity(item, platformQtyField);
            UUID skuId = resolveSkuId(item, platformSkuField, tenantId, skuRepository);
            items.add(new WebhookOrderRequest.WebhookItem(skuId, quantity));
        }
        return items;
    }

    private static int resolveQuantity(JsonNode item, String platformQtyField) {
        if (item.hasNonNull("quantity")) {
            return item.path("quantity").asInt();
        }
        if (platformQtyField != null && item.hasNonNull(platformQtyField)) {
            return item.path(platformQtyField).asInt();
        }
        return 0;
    }

    private static UUID resolveSkuId(JsonNode item, String platformSkuField, UUID tenantId, SkuRepository skuRepository) {
        String rawSkuId = firstNonBlank(item.path("skuId").asText(null));
        if (rawSkuId != null) {
            return parseUuidOrBadRequest(rawSkuId);
        }
        String skuCode = firstNonBlank(item.path(platformSkuField).asText(null));
        if (skuCode == null) {
            throw new BusinessException(ErrorCode.OD40001, "Thiếu mã SKU trong dòng hàng");
        }
        return skuRepository.findByTenantIdAndCode(tenantId, skuCode)
                .map(Sku::getId)
                .or(() -> tryParseUuid(skuCode))
                .orElseThrow(() -> new BusinessException(ErrorCode.PR40401, "Không tìm thấy SKU: " + skuCode));
    }

    private static java.util.Optional<UUID> tryParseUuid(String value) {
        try {
            return java.util.Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty();
        }
    }

    private static UUID parseUuidOrBadRequest(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.OD40001, "SKU không hợp lệ: " + raw);
        }
    }
}
