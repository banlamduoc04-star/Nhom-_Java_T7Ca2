package com.oism.integration;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import com.oism.infrastructure.security.WebhookSignatureVerifier;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * FR-SIM-01, FR-ORD-01, NFR-TENANT-01: webhook san xac thuc bang API key cua tenant (header X-Api-Key),
 * tenant lay tu key chu khong tu request; key sai/thieu/sai san -> 401 OD40101.
 */
class WebhookIT extends AbstractIntegrationTest {

    @Test
    void validKeyCreatesReservedOrderForKeyOwnerTenant() {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHA", 5);
        String key = issueKey(owner, "SHOPEE");

        JsonNode order = webhook("shopee", key, payload(owner.branchId(), "SP-1001", skuId, 2), 201);

        assertEquals("SHOPEE", order.get("channel").asText());
        assertEquals("RESERVED", order.get("status").asText());
        // don thuoc tenant cua key: owner thay, tenant khac nhan 404
        GET(owner, "/api/v1/orders/" + order.get("id").asText(), 200);
        GET(newTenant(), "/api/v1/orders/" + order.get("id").asText(), 404);
    }

    @Test
    void missingWrongOrOtherChannelKeyIsRejectedWithOD40101() {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHB", 5);
        String shopeeKey = issueKey(owner, "SHOPEE");
        Map<String, Object> body = payload(owner.branchId(), "SP-2001", skuId, 1);

        assertEquals("OD40101", webhook("shopee", null, body, 401).get("errorCode").asText());
        assertEquals("OD40101", webhook("shopee", "oism_khong-ton-tai", body, 401).get("errorCode").asText());
        // key Shopee khong dung duoc cho TikTok; san ngoai ke hoach cung bi tu choi
        assertEquals("OD40101", webhook("tiktok", shopeeKey, body, 401).get("errorCode").asText());
        assertEquals("OD40101", webhook("lazada", shopeeKey, body, 401).get("errorCode").asText());
        // JWT dang nhap khong thay duoc API key
        assertEquals("OD40101", body(call(post("/api/v1/webhooks/shopee"), owner.token(), body, 401))
                .get("errorCode").asText());
        // X-Tenant-Id tu client khong con tac dung
        assertEquals("OD40101", body(call(post("/api/v1/webhooks/shopee").header("X-Tenant-Id", owner.tenantId()),
                null, body, 401)).get("errorCode").asText());
    }

    @Test
    void keyAuthRunsBeforeBodyValidation() {
        // body rong + khong key -> 401 chu khong phai 400
        assertEquals("OD40101", webhook("shopee", null, Map.of(), 401).get("errorCode").asText());
    }

    @Test
    void reissuingKeyRevokesOldKey() {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHC", 5);
        String oldKey = issueKey(owner, "TIKTOK");
        String newKey = issueKey(owner, "TIKTOK");

        webhook("tiktok", oldKey, payload(owner.branchId(), "TT-1", skuId, 1), 401);
        webhook("tiktok", newKey, payload(owner.branchId(), "TT-1", skuId, 1), 201);

        JsonNode keys = GET(owner, "/api/v1/settings/channel-keys", 200);
        assertEquals(2, keys.size());
        for (JsonNode k : keys) {
            assertFalse(k.has("apiKey"), "Danh sach key khong duoc tra ve key");
            assertEquals("TIKTOK".equals(k.get("channel").asText()), k.get("configured").asBoolean());
        }
    }

    @Test
    void duplicateExternalOrderIsRejectedWithOD40902() {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHD", 5);
        String key = issueKey(owner, "SHOPEE");

        webhook("shopee", key, payload(owner.branchId(), "SP-DUP", skuId, 1), 201);
        assertEquals("OD40902", webhook("shopee", key, payload(owner.branchId(), "SP-DUP", skuId, 1), 409)
                .get("errorCode").asText());
    }

    @Test
    void keyOfTenantACannotUseBranchOfTenantB() {
        Session a = newTenant();
        Session b = newTenant();
        String skuB = stockedSku(b, "WHE", 5);
        String keyA = issueKey(a, "SHOPEE");

        // tenant suy ra tu key (A) nen chi nhanh cua B khong hop le voi A
        JsonNode error = webhook("shopee", keyA, payload(b.branchId(), "SP-X", skuB, 1), 400);
        assertEquals("OD40001", error.get("errorCode").asText());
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

    /** San gui lai cung mot don dong thoi: dung 1 don duoc tao, cac lan con lai 409 OD40902, khong co 500. */
    @Test
    void concurrentDuplicateWebhooksCreateOneOrderAndRejectRestWithOD40902() throws Exception {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHR", 50);
        String key = issueKey(owner, "TIKTOK");
        byte[] content = json.writeValueAsBytes(payload(owner.branchId(), "TT-RACE", skuId, 1));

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

    // ---- Thu hoi key (DELETE /settings/channel-keys/{channel}) ----

    @Test
    void ownerRevokesKeyWithoutIssuingNewOne() {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHV", 5);
        String key = issueKey(owner, "SHOPEE");
        webhook("shopee", key, payload(owner.branchId(), "SP-REV-1", skuId, 1), 201);

        DELETE(owner, "/api/v1/settings/channel-keys/SHOPEE", 204);

        assertEquals("OD40101", webhook("shopee", key, payload(owner.branchId(), "SP-REV-2", skuId, 1), 401)
                .get("errorCode").asText());
        for (JsonNode k : GET(owner, "/api/v1/settings/channel-keys", 200)) {
            assertFalse(k.get("configured").asBoolean(), "Khong con key nao sau khi thu hoi");
        }
        // idempotent, va owner van sinh lai key moi duoc
        DELETE(owner, "/api/v1/settings/channel-keys/SHOPEE", 204);
        webhook("shopee", issueKey(owner, "SHOPEE"), payload(owner.branchId(), "SP-REV-3", skuId, 1), 201);
    }

    @Test
    void revokeOnlyAffectsOwnTenantAndChannelAndOnlyOwner() {
        Session a = newTenant();
        Session b = newTenant();
        String staff = newEmployee(a, "STAFF");
        String skuA = stockedSku(a, "WHW", 5);
        String keyA = issueKey(a, "SHOPEE");
        String keyATikTok = issueKey(a, "TIKTOK");
        String keyB = issueKey(b, "SHOPEE");

        assertEquals("AU40301", body(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/settings/channel-keys/SHOPEE"), staff, null, 403)).get("errorCode").asText());
        assertEquals("OD40001", body(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/settings/channel-keys/POS"), a.token(), null, 400)).get("errorCode").asText());
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/settings/channel-keys/SHOPEE"), null, null, 401);

        DELETE(b, "/api/v1/settings/channel-keys/SHOPEE", 204);

        // key cua A (cung san) va key TikTok cua A khong bi anh huong; key B da bi thu hoi
        webhook("shopee", keyA, payload(a.branchId(), "SP-ISO-1", skuA, 1), 201);
        webhook("tiktok", keyATikTok, payload(a.branchId(), "TT-ISO-1", skuA, 1), 201);
        webhook("shopee", keyB, payload(b.branchId(), "SP-ISO-2", skuA, 1), 401);
    }

    // ---- Chu ky HMAC (X-Webhook-Signature + X-Webhook-Timestamp) ----

    @Test
    void signedKeyRequiresValidSignatureAndFreshTimestamp() throws Exception {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHS", 10);
        JsonNode issued = POST(owner, "/api/v1/settings/channel-keys/SHOPEE", Map.of("requireSignature", true), 201);
        String key = issued.get("apiKey").asText();
        String secret = issued.get("signingSecret").asText();
        assertTrue(issued.get("signatureRequired").asBoolean());
        assertTrue(secret.startsWith("whsec_"));

        long now = System.currentTimeMillis() / 1000;
        byte[] okBody = json.writeValueAsBytes(payload(owner.branchId(), "SP-SIG-1", skuId, 1));

        // dung chu ky -> 201 (hai dinh dang: sha256=<hex> va hex tran)
        assertEquals(201, signedStatus("shopee", key, now, "sha256=" + WebhookSignatureVerifier.sign(secret, now, okBody), okBody));
        byte[] second = json.writeValueAsBytes(payload(owner.branchId(), "SP-SIG-2", skuId, 1));
        assertEquals(201, signedStatus("shopee", key, now, WebhookSignatureVerifier.sign(secret, now, second), second));

        // thieu chu ky, sai chu ky, sai bi mat, body bi sua, timestamp qua han/tuong lai -> 401 OD40101
        byte[] other = json.writeValueAsBytes(payload(owner.branchId(), "SP-SIG-3", skuId, 1));
        assertEquals(401, signedStatus("shopee", key, now, null, other));
        assertEquals(401, signedStatus("shopee", key, now, "sha256=" + "0".repeat(64), other));
        assertEquals(401, signedStatus("shopee", key, now, WebhookSignatureVerifier.sign("whsec_khac", now, other), other));
        assertEquals(401, signedStatus("shopee", key, now, WebhookSignatureVerifier.sign(secret, now, okBody), other));
        long stale = now - 3600;
        assertEquals(401, signedStatus("shopee", key, stale, WebhookSignatureVerifier.sign(secret, stale, other), other));
        long future = now + 3600;
        assertEquals(401, signedStatus("shopee", key, future, WebhookSignatureVerifier.sign(secret, future, other), other));
        // phat lai dung goi tin hop le trong cua so: khong tao don thu hai (chong trung FR-ORD-01)
        assertEquals(409, signedStatus("shopee", key, now, WebhookSignatureVerifier.sign(secret, now, okBody), okBody));
        assertEquals(2, GET(owner, "/api/v1/orders?channel=SHOPEE", 200).get("totalElements").asInt());
    }

    @Test
    void signatureFailureIsRejectedBeforeBodyValidation() {
        Session owner = newTenant();
        String key = POST(owner, "/api/v1/settings/channel-keys/TIKTOK", Map.of("requireSignature", true), 201)
                .get("apiKey").asText();
        // body rong/sai dinh dang + khong chu ky -> 401 OD40101 chu khong phai 400 OD40001
        assertEquals("OD40101", webhook("tiktok", key, Map.of(), 401).get("errorCode").asText());
    }

    @Test
    void signedKeyWithoutSignatureDoesNotFallBackAndUnsignedKeysStillWork() {
        Session owner = newTenant();
        String skuId = stockedSku(owner, "WHU", 5);
        String signedKey = POST(owner, "/api/v1/settings/channel-keys/SHOPEE", Map.of("requireSignature", true), 201)
                .get("apiKey").asText();
        webhook("shopee", signedKey, payload(owner.branchId(), "SP-NOSIG", skuId, 1), 401);

        // sinh lai khong bat chu ky -> chi can X-Api-Key nhu cu
        JsonNode plain = POST(owner, "/api/v1/settings/channel-keys/SHOPEE", null, 201);
        assertFalse(plain.get("signatureRequired").asBoolean());
        webhook("shopee", plain.get("apiKey").asText(), payload(owner.branchId(), "SP-PLAIN", skuId, 1), 201);
        JsonNode view = GET(owner, "/api/v1/settings/channel-keys", 200);
        for (JsonNode k : view) {
            assertFalse(k.has("signingSecret"), "Danh sach key khong duoc tra ve bi mat ky");
            assertFalse(k.get("signatureRequired").asBoolean());
        }
    }

    private int signedStatus(String channel, String apiKey, long timestamp, String signature, byte[] content) throws Exception {
        MockHttpServletRequestBuilder builder = post("/api/v1/webhooks/" + channel)
                .header("X-Api-Key", apiKey)
                .header(WebhookSignatureVerifier.TIMESTAMP_HEADER, String.valueOf(timestamp))
                .contentType(MediaType.APPLICATION_JSON).content(content);
        if (signature != null) {
            builder.header(WebhookSignatureVerifier.SIGNATURE_HEADER, signature);
        }
        return mvc.perform(builder).andReturn().getResponse().getStatus();
    }

    @Test
    void validShopeeRawPayloadCreatesReservedOrder() {
        Session owner = newTenant();
        String skuCode = "SHOPEESKU" + UUID.randomUUID().toString().substring(0, 6);
        stockedSkuByCode(owner, skuCode, 5);
        String key = issueKey(owner, "SHOPEE");

        Map<String, Object> rawPayload = Map.of(
                "ordersn", "SP-RAW-1001",
                "buyer_username", "Khach Shopee",
                "recipient_address", Map.of("full_address", "123 Duong ABC", "phone", "0909123456"),
                "item_list", List.of(Map.of("model_sku", skuCode, "model_quantity_purchased", 2))
        );

        JsonNode order = webhook("shopee", key, rawPayload, 201);
        assertEquals("SHOPEE", order.get("channel").asText());
        assertEquals("RESERVED", order.get("status").asText());
        assertEquals("SP-RAW-1001", order.get("externalOrderId").asText());
        GET(owner, "/api/v1/orders/" + order.get("id").asText(), 200);
        GET(newTenant(), "/api/v1/orders/" + order.get("id").asText(), 404);
    }

    @Test
    void validTikTokRawPayloadCreatesReservedOrder() {
        Session owner = newTenant();
        String skuCode = "TIKTOKSKU" + UUID.randomUUID().toString().substring(0, 6);
        stockedSkuByCode(owner, skuCode, 5);
        String key = issueKey(owner, "TIKTOK");

        Map<String, Object> rawPayload = Map.of(
                "order_id", "TT-RAW-1001",
                "buyer_email", "khach@tiktok.com",
                "shipping_address", "456 Duong XYZ",
                "line_items", List.of(Map.of("seller_sku", skuCode, "quantity", 3))
        );

        JsonNode order = webhook("tiktok", key, rawPayload, 201);
        assertEquals("TIKTOK", order.get("channel").asText());
        assertEquals("RESERVED", order.get("status").asText());
        assertEquals("TT-RAW-1001", order.get("externalOrderId").asText());
    }

    @Test
    void cancelWebhookReleasesReservedStock() {
        Session owner = newTenant();
        String skuCode = "CANCELSKU" + UUID.randomUUID().toString().substring(0, 6);
        String skuId = stockedSkuByCode(owner, skuCode, 5);
        String key = issueKey(owner, "SHOPEE");

        webhook("shopee", key, Map.of(
                "ordersn", "SP-CANCEL-01",
                "item_list", List.of(Map.of("model_sku", skuCode, "quantity", 2))
        ), 201);

        call(post("/api/v1/webhooks/shopee/cancel").header("X-Api-Key", key), null,
                Map.of("externalOrderId", "SP-CANCEL-01", "reason", "Khach huy don"), 204);

        JsonNode order = GET(owner, "/api/v1/orders?channel=SHOPEE", 200).get("content").get(0);
        assertEquals("CANCELLED", order.get("status").asText());
        JsonNode stock = GET(owner, "/api/v1/stock?skuId=" + skuId, 200).get("content").get(0);
        assertEquals(0, stock.get("reserved").asInt());
        assertEquals(5, stock.get("available").asInt());
    }

    @Test
    void keyOfTenantACannotUseSkuCodeOfTenantB() {
        Session a = newTenant();
        Session b = newTenant();
        String skuCodeB = "BSKU" + UUID.randomUUID().toString().substring(0, 6);
        stockedSkuByCode(b, skuCodeB, 5);
        String keyA = issueKey(a, "SHOPEE");

        JsonNode error = webhook("shopee", keyA, Map.of(
                "ordersn", "SP-CROSS-SKU",
                "item_list", List.of(Map.of("model_sku", skuCodeB, "quantity", 1))
        ), 404);
        assertEquals("PR40401", error.get("errorCode").asText());
    }

    private String issueKey(Session owner, String channel) {
        return POST(owner, "/api/v1/settings/channel-keys/" + channel, null, 201).get("apiKey").asText();
    }

    private String stockedSku(Session owner, String code, int qty) {
        String skuCode = code + "-" + UUID.randomUUID().toString().substring(0, 6);
        return stockedSkuByCode(owner, skuCode, qty);
    }

    private String stockedSkuByCode(Session owner, String skuCode, int qty) {
        String safeProductName = "SanPham" + skuCode.replaceAll("[^a-zA-Z0-9]", "");
        String skuId = newProduct(owner, safeProductName, skuCode, "100000").get("id").asText();
        confirmedReceipt(owner, skuId, qty, "60000");
        return skuId;
    }

    private static Map<String, Object> payload(String branchId, String externalId, String skuId, int qty) {
        return Map.of("branchId", branchId, "externalOrderId", externalId, "customerName", "Khach San",
                "items", List.of(Map.of("skuId", skuId, "quantity", qty)));
    }
}
