package com.oism.application.order.adapter;

import java.util.UUID;

import com.oism.application.order.WebhookOrderRequest;
import com.oism.domain.model.OrderChannel;

/**
 * Định nghĩa interface chung cho việc "dịch" payload thô của từng sàn
 * thành mô hình Request chuẩn của hệ thống.
 */
public interface WebhookPayloadAdapter {
    
    /** Trả về kênh (sàn) mà Adapter này hỗ trợ */
    OrderChannel supportedChannel();
    
    /** 
     * "Dịch" payload thô thành Request chuẩn
     * @param rawPayload Chuỗi JSON thô từ sàn
     * @param tenantId Tenant ID (lấy từ API key)
     * @param defaultBranchId Chi nhánh mặc định (nếu payload không chỉ định)
     */
    WebhookOrderRequest adapt(String rawPayload, UUID tenantId, UUID defaultBranchId);
}