package com.oism.domain.repository;

import com.oism.domain.model.OrderChannel;
import com.oism.domain.model.WebhookEvent;
import com.oism.domain.model.WebhookEventStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository truy van webhook_event. Moi truy van deu bat buoc truyen tenantId (Chuan muc 7.1).
 */
public interface WebhookEventRepository extends JpaRepository<WebhookEvent, UUID> {

    Optional<WebhookEvent> findByIdAndTenantId(UUID id, UUID tenantId);

    Page<WebhookEvent> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);

    Page<WebhookEvent> findByTenantIdAndStatusOrderByCreatedAtDesc(
            UUID tenantId, WebhookEventStatus status, Pageable pageable);

    List<WebhookEvent> findByTenantIdAndChannelAndExternalOrderIdOrderByCreatedAtDesc(
            UUID tenantId, OrderChannel channel, String externalOrderId);
}
