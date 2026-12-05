package com.oism.integration;

import com.oism.domain.model.Branch;
import com.oism.domain.model.BranchType;
import com.oism.domain.model.ChannelCredential;
import com.oism.domain.model.OrderChannel;
import com.oism.domain.model.Tenant;
import com.oism.domain.model.WebhookEvent;
import com.oism.domain.model.WebhookEventStatus;
import com.oism.domain.repository.BranchRepository;
import com.oism.domain.repository.ChannelCredentialRepository;
import com.oism.domain.repository.TenantRepository;
import com.oism.domain.repository.WebhookEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kiem thu tich hop schema V14 (webhook_event & channel_credential) va co lap tenant (Chuan muc 7.1 & 9).
 */
class WebhookEventMigrationIT extends AbstractIntegrationTest {

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private BranchRepository branchRepository;

    @Autowired
    private ChannelCredentialRepository channelCredentialRepository;

    @Autowired
    private WebhookEventRepository webhookEventRepository;

    @Test
    void persistsWebhookEventAndIsolatesByTenant() {
        Tenant tenantA = tenantRepository.save(new Tenant("Shop M4 A"));
        Tenant tenantB = tenantRepository.save(new Tenant("Shop M4 B"));

        Branch defaultBranch = branchRepository.save(
                new Branch(tenantA.getId(), "Kho mac dinh A", BranchType.WAREHOUSE));

        ChannelCredential cred = new ChannelCredential(
                tenantA.getId(), OrderChannel.SHOPEE, "a".repeat(64));
        cred.setDefaultBranchId(defaultBranch.getId());
        cred.setWebhookSecretHash("b".repeat(64));
        ChannelCredential savedCred = channelCredentialRepository.saveAndFlush(cred);

        assertThat(savedCred.getDefaultBranchId()).isEqualTo(defaultBranch.getId());
        assertThat(savedCred.getWebhookSecretHash()).isEqualTo("b".repeat(64));

        WebhookEvent event = webhookEventRepository.saveAndFlush(new WebhookEvent(
                tenantA.getId(),
                OrderChannel.SHOPEE,
                "SPX-2026-0001",
                "ORDER_CREATED",
                "{\"externalOrderId\":\"SPX-2026-0001\"}",
                WebhookEventStatus.SUCCESS,
                null,
                null,
                null
        ));

        assertThat(webhookEventRepository.findByIdAndTenantId(event.getId(), tenantA.getId())).isPresent();
        assertThat(webhookEventRepository.findByIdAndTenantId(event.getId(), tenantB.getId())).isEmpty();
        assertThat(webhookEventRepository.findByTenantIdOrderByCreatedAtDesc(
                tenantA.getId(), PageRequest.of(0, 10)).getTotalElements()).isEqualTo(1);
        assertThat(webhookEventRepository.findByTenantIdOrderByCreatedAtDesc(
                tenantB.getId(), PageRequest.of(0, 10)).getTotalElements()).isZero();
    }
}
