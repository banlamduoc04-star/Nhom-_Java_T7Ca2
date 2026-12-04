package com.oism.application.order;

import java.util.List;
import java.util.UUID;
 //Tách record WebhookOrderRequest ra khỏi Controller để các Adapter có thể sử dụng.
 //Đây là mô hình Request chuẩn của hệ thống (Canonical Model) sau khi đã được Adapter "dịch".
public record WebhookOrderRequest(
        UUID branchId,
        String externalOrderId,
        String customerName,
        String customerPhone,
        String shippingAddress,
        List<WebhookItem> items) {

    public record WebhookItem(UUID skuId, int quantity) {}
}