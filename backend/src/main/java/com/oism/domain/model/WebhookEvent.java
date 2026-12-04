package com.oism.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.UUID;

/**
 * Nhat ky truy vet su kien webhook nhan tu san TMDT (SHOPEE/TIKTOK) phuc vu doi soat va retry.
 * Tuan thu quy uoc TenantScopedEntity & @Filter (Chuan muc 5 & 7.1).
 */
@Entity
@Table(name = "webhook_event")
@Filter(name = TenantScopedEntity.TENANT_FILTER, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class WebhookEvent extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 20)
    private OrderChannel channel;

    @Column(name = "external_order_id", nullable = false, length = 100)
    private String externalOrderId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WebhookEventStatus status;

    @Column(name = "error_code", length = 32)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "order_id")
    private UUID orderId;

    protected WebhookEvent() {
    }

    public WebhookEvent(UUID tenantId, OrderChannel channel, String externalOrderId, String eventType,
                        String payload, WebhookEventStatus status, String errorCode, String errorMessage,
                        UUID orderId) {
        super(tenantId);
        this.channel = channel;
        this.externalOrderId = externalOrderId;
        this.eventType = eventType;
        this.payload = payload;
        this.status = status;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.orderId = orderId;
    }

    public OrderChannel getChannel() {
        return channel;
    }

    public String getExternalOrderId() {
        return externalOrderId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public WebhookEventStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public UUID getOrderId() {
        return orderId;
    }
}
