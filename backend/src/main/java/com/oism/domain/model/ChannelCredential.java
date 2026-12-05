package com.oism.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.Filter;

import java.util.UUID;

/**
 * API key cua tenant cho webhook mot san TMDT (FR-SIM-01; Ke hoach muc 4, bang AUTH channel_credential).
 * Chi luu ban bam SHA-256 cua key; neu bat chu ky HMAC thi them bi mat ky da ma hoa.
 */
@Entity
@Table(name = "channel_credential")
@Filter(name = TenantScopedEntity.TENANT_FILTER, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class ChannelCredential extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 32)
    private OrderChannel channel;

    @Column(name = "api_key_hash", nullable = false, length = 64)
    private String apiKeyHash;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "default_branch_id")
    private UUID defaultBranchId;

    @Column(name = "webhook_secret_hash", length = 64)
    private String webhookSecretHash;

    /** Bi mat ky HMAC da ma hoa (AES-GCM); null = webhook chi can X-Api-Key. */
    @Column(name = "signing_secret_enc", length = 512)
    private String signingSecretEnc;

    protected ChannelCredential() {
    }

    public ChannelCredential(UUID tenantId, OrderChannel channel, String apiKeyHash) {
        super(tenantId);
        this.channel = channel;
        this.apiKeyHash = apiKeyHash;
        this.active = true;
    }

    public OrderChannel getChannel() {
        return channel;
    }

    public String getApiKeyHash() {
        return apiKeyHash;
    }

    public boolean isActive() {
        return active;
    }

    public UUID getDefaultBranchId() {
        return defaultBranchId;
    }

    public void setDefaultBranchId(UUID defaultBranchId) {
        this.defaultBranchId = defaultBranchId;
    }

    public String getWebhookSecretHash() {
        return webhookSecretHash;
    }

    public void setWebhookSecretHash(String webhookSecretHash) {
        this.webhookSecretHash = webhookSecretHash;
    }

    public String getSigningSecretEnc() {
        return signingSecretEnc;
    }

    public boolean isSigningRequired() {
        return signingSecretEnc != null;
    }

    public void requireSigning(String encryptedSecret) {
        this.signingSecretEnc = encryptedSecret;
    }

    public void deactivate() {
        this.active = false;
    }
}