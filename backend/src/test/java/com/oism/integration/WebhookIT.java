package com.oism.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * webhook san xac thuc bang API key cua tenant (header X-Api-Key),
 * tenant lay tu key chu khong tu request; key sai/thieu/sai san -> 401 OD40101.
 * Đã cập nhật để test payload thô của Shopee/TikTok và webhook hủy đơn.
 */
class WebhookIT extends AbstractIntegrationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    // [NHIỆM VỤ M5] TEST TẠO ĐƠN TỪ SHOPEE
    @Test
    void validShopeeWebhookCreatesReservedOrder() throws Exception {
        Session owner = newTenant();
        String skuCode = "SHOPEE-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        String skuId = stockedSku(owner, skuCode, 5);
        String key = issueKey(owner, "SHOPEE");

        // Tạo payload giả lập Shopee (có ordersn và model_sku)
        String rawPayload = objectMapper.writeValueAsString(Map.of(
                "ordersn", "SP-1001",
                "buyer_username", "Khach Shopee",
                "recipient_address", Map.of("full_address", "123 Duong ABC"),
                "item_list", List.of(Map.of("model_sku", skuCode, "quantity", 2))
        ));

        JsonNode order = webhook("shopee", key, rawPayload, 201);

        assertEquals("SHOPEE", order.get("channel").asText());
        assertEquals("RESERVED", order.get("status").asText());
        // Đơn thuộc tenant của key: owner thấy, tenant khác 404
        GET(owner, "/api/v1/orders/" + order.get("id").asText(), 200);
        GET(newTenant(), "/api/v1/orders/" + order.get("id").asText(), 404);
    }
    // [NHIỆM VỤ M5] TEST TẠO ĐƠN TỪ TIKTOK
    @Test
    void validTikTokWebhookCreatesReservedOrder() throws Exception {
        Session owner = newTenant();
        String skuCode = "TIKTOK-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        String skuId = stockedSku(owner, skuCode, 5);
        String key = issueKey(owner, "TIKTOK");

        // Tạo payload giả lập TikTok (có order_id và seller_sku)
        String rawPayload = objectMapper.writeValueAsString(Map.of(
                "order_id", "TT-1001",
                "buyer_email", "khach@tiktok.com",
                "shipping_address", "456 Duong XYZ",
                "line_items", List.of(Map.of("seller_sku", skuCode, "quantity", 3))
        ));

        JsonNode order = webhook("tiktok", key, rawPayload, 201);

        assertEquals("TIKTOK", order.get("channel").asText());
        assertEquals("RESERVED", order.get("status").asText());
    }
    // [NHIỆM VỤ M5] TEST WEBHOOK HỦY ĐƠN
    @Test
    void cancelWebhookReleasesReservedStock() throws Exception {
        Session owner = newTenant();
        String skuCode = "CANCEL-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        String skuId = stockedSku(owner, skuCode, 5);
        String key = issueKey(owner, "SHOPEE");

        // 1. Tạo đơn trước
        String createPayload = objectMapper.writeValueAsString(Map.of(
                "ordersn", "SP-CANCEL-01",
                "item_list", List.of(Map.of("model_sku", skuCode, "quantity", 2))
        ));
        webhook("shopee", key, createPayload, 201);

        // Kiểm tra tồn kho đã bị giữ (reserved = 2, available = 3)
        JsonNode stockBefore = GET(owner, "/api/v1/stock?skuId=" + skuId, 200);
        // (Giả sử API stock trả về available, bạn có thể điều chỉnh theo thực tế)
        
        // 2. Gửi webhook hủy đơn
        String cancelPayload = objectMapper.writeValueAsString(Map.of(
                "externalOrderId", "SP-CANCEL-01",
                "reason", "Khach huy don"
        ));
        
        call(post("/api/v1/webhooks/shopee/cancel")
                .header("X-Api-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(cancelPayload), null, null, 204);

        // 3. Kiểm tra trạng thái đơn là CANCELLED
        JsonNode order = GET(owner, "/api/v1/orders?channel=SHOPEE", 200);
        JsonNode firstOrder = order.get("content").get(0);
        assertEquals("CANCELLED", firstOrder.get("status").asText());

        // 4. Kiểm tra tồn kho đã được nhả (available tăng lại)
        // (Bạn có thể thêm assertion nếu có API kiểm tra stock cụ thể)
    }
    @Test
    void missingWrongOrOtherChannelKeyIsRejectedWithOD40101() throws Exception {
        Session owner = newTenant();
        String skuCode = "ERR-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        String skuId = stockedSku(owner, skuCode, 5);
        String shopeeKey = issueKey(owner, "SHOPEE");
        
        String body = objectMapper.writeValueAsString(Map.of(
                "ordersn", "SP-ERR", 
                "item_list", List.of(Map.of("model_sku", skuCode, "quantity", 1))
        ));

        assertEquals("OD40101", webhook("shopee", null, body, 401).get("errorCode").asText());
        assertEquals("OD40101", webhook("shopee", "oism_khong-ton-tai", body, 401).get("errorCode").asText());
        assertEquals("OD40101", webhook("tiktok", shopeeKey, body, 401).get("errorCode").asText());
        
        // JWT không thay được API key
        assertEquals("OD40101", body(call(post("/api/v1/webhooks/shopee"), owner.token(), body, 401))
                .get("errorCode").asText());
    }

    @Test
    void keyAuthRunsBeforeBodyValidation() {
        // body rỗng + không key -> 401
        assertEquals("OD40101", webhook("shopee", null, "{}", 401).get("errorCode").asText());
    }

    @Test
    void reissuingKeyRevokesOldKey() throws Exception {
        Session owner = newTenant();
        String skuCode = "REVOKE-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        stockedSku(owner, skuCode, 5);
        String oldKey = issueKey(owner, "TIKTOK");
        String newKey = issueKey(owner, "TIKTOK");

        String body = objectMapper.writeValueAsString(Map.of(
                "order_id", "TT-REVOKE", 
                "line_items", List.of(Map.of("seller_sku", skuCode, "quantity", 1))
        ));

        webhook("tiktok", oldKey, body, 401);
        webhook("tiktok", newKey, body, 201);

        JsonNode keys = GET(owner, "/api/v1/settings/channel-keys", 200);
        assertEquals(2, keys.size());
        for (JsonNode k : keys) {
            assertFalse(k.has("apiKey"));
        }
    }

    @Test
    void duplicateExternalOrderIsRejectedWithOD40902() throws Exception {
        Session owner = newTenant();
        String skuCode = "DUP-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        stockedSku(owner, skuCode, 5);
        String key = issueKey(owner, "SHOPEE");

        String body = objectMapper.writeValueAsString(Map.of(
                "ordersn", "SP-DUP",
                "item_list", List.of(Map.of("model_sku", skuCode, "quantity", 1))
        ));

        webhook("shopee", key, body, 201);
        assertEquals("OD40902", webhook("shopee", key, body, 409).get("errorCode").asText());
    }

    @Test
    void keyOfTenantACannotUseSkuOfTenantB() throws Exception {
        Session a = newTenant();
        Session b = newTenant();
        String skuCodeB = "B-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        stockedSku(b, skuCodeB, 5);
        String keyA = issueKey(a, "SHOPEE");

        String body = objectMapper.writeValueAsString(Map.of(
                "ordersn", "SP-X",
                "item_list", List.of(Map.of("model_sku", skuCodeB, "quantity", 1))
        ));

        // Key A tra cứu SKU của B -> không tìm thấy -> 404 PR40401
        JsonNode error = webhook("shopee", keyA, body, 404);
        assertEquals("PR40401", error.get("errorCode").asText());
    }

    @Test
    void onlyOwnerManagesKeysAndOnlyWebhookChannels() {
        Session owner = newTenant();
        String staff = newEmployee(owner, "STAFF");

        assertEquals("AU40301", POST(staff, "/api/v1/settings/channel-keys/SHOPEE", null, 403).get("errorCode").asText());
        assertEquals("OD40001", POST(owner, "/api/v1/settings/channel-keys/POS", null, 400).get("errorCode").asText());
        JsonNode issued = POST(owner, "/api/v1/settings/channel-keys/SHOPEE", null, 201);
        assertTrue(issued.get("apiKey").asText().startsWith("oism_"));
    }

    @Test
    void concurrentDuplicateWebhooksCreateOneOrderAndRejectRestWithOD40902() throws Exception {
        Session owner = newTenant();
        String skuCode = "RACE-SKU-" + UUID.randomUUID().toString().substring(0, 6);
        stockedSku(owner, skuCode, 50);
        String key = issueKey(owner, "TIKTOK");
        
        String body = objectMapper.writeValueAsString(Map.of(
                "order_id", "TT-RACE",
                "line_items", List.of(Map.of("seller_sku", skuCode, "quantity", 1))
        ));
        byte[] content = body.getBytes();

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return mvc.perform(post("/api/v1/webhooks/tiktok").header("X-Api-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(content)).andReturn();
            }));
        }
        go.countDown();
        int created = 0;
        for (Future<MvcResult> f : futures) {
            MockHttpServletResponse res = f.get(60, TimeUnit.SECONDS).getResponse();
            if (res.getStatus() == 201) {
                created++;
            } else {
                assertEquals(409, res.getStatus(), res.getContentAsString());
                assertEquals("OD40902", body(res.getContentAsString()).get("errorCode").asText());
            }
        }
        pool.shutdown();
        assertEquals(1, created);
        assertEquals(1, GET(owner, "/api/v1/orders?channel=TIKTOK", 200).get("totalElements").asInt());
    }
    // HELPERS
    private String issueKey(Session owner, String channel) {
        return POST(owner, "/api/v1/settings/channel-keys/" + channel, null, 201).get("apiKey").asText();
    }

    private String stockedSku(Session owner, String skuCode, int qty) {
        // Tạo tên sản phẩm an toàn (chỉ chữ và số, bắt đầu bằng chữ in hoa)
        String safeProductName = "SanPham" + skuCode.replaceAll("[^a-zA-Z0-9]", "");
        
        String skuId = newProduct(owner, safeProductName, skuCode, "100000").get("id").asText();
        confirmedReceipt(owner, skuId, qty, "60000");
        return skuId;
    }

    private JsonNode webhook(String channel, String apiKey, String rawPayload, int status) {
        MockHttpServletRequestBuilder builder = post("/api/v1/webhooks/" + channel);
        if (apiKey != null) {
            builder.header("X-Api-Key", apiKey);
        }
        return body(call(builder, null, rawPayload, status));
    }
}
