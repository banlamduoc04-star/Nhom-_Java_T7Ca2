package com.oism.application.order;

import com.oism.application.common.SecretCipher;
import com.oism.application.common.Sha256;
import com.oism.domain.exception.BusinessException;
import com.oism.domain.exception.ErrorCode;
import com.oism.domain.model.ChannelCredential;
import com.oism.domain.model.OrderChannel;
import com.oism.domain.repository.ChannelCredentialRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * API key webhook theo tenant x san (FR-SIM-01, Ke hoach muc 4 bang channel_credential).
 * Key tho chi tra ve mot lan luc sinh; DB chi giu ban bam SHA-256 (giong refresh token, NFR-SEC-01).
 * Tuy chon chu ky HMAC: bi mat ky sinh cung luc voi key, tra ve mot lan, luu ma hoa AES-GCM (SecretCipher)
 * vi HMAC can doi chieu bang bi mat dang ro. Owner co the thu hoi key (revoke) khong can sinh key moi.
 */
@Service
public class ChannelCredentialService {

    /** Ke hoach: channel_credential.channel thuoc SHOPEE/TIKTOK. */
    public static final Set<OrderChannel> WEBHOOK_CHANNELS = Set.of(OrderChannel.SHOPEE, OrderChannel.TIKTOK);

    private static final Logger log = LoggerFactory.getLogger(ChannelCredentialService.class);
    private static final String KEY_PREFIX = "oism_";
    private static final String SIGNING_SECRET_PREFIX = "whsec_";

    private final ChannelCredentialRepository repository;
    private final SecretCipher secretCipher;
    private final SecureRandom secureRandom = new SecureRandom();

    public ChannelCredentialService(ChannelCredentialRepository repository, SecretCipher secretCipher) {
        this.repository = repository;
        this.secretCipher = secretCipher;
    }

    /** Key tho vua sinh (chi tra ve mot lan); signingSecret chi co khi bat chu ky HMAC. */
    public record IssuedKey(OrderChannel channel, String apiKey, Instant createdAt,
                            boolean signatureRequired, String signingSecret) {
    }

    /** Trang thai key cua tung san, khong bao gio chua key hay bi mat ky. */
    public record ChannelKeyView(OrderChannel channel, boolean configured, Instant createdAt,
                                 boolean signatureRequired) {
    }

    /**
     * Key da xac thuc. signingSecret != null nghia la key nay bat buoc chu ky HMAC
     * (filter phai kiem tra X-Webhook-Signature truoc khi coi la da xac thuc).
     */
    public record VerifiedKey(WebhookCaller caller, String signingSecret) {
    }

    /** Sinh key moi chi voi X-Api-Key; key cu cua san do (neu co) bi vo hieu ngay. */
    @Transactional
    public IssuedKey issue(UUID tenantId, OrderChannel channel) {
        return issue(tenantId, channel, false);
    }

    /**
     * Sinh key moi cho san; key cu cua san do (neu co) bi vo hieu ngay.
     * requireSignature = true: sinh them bi mat ky HMAC (can OISM_WEBHOOK_SIGNING_KEY, neu khong -> SY50001).
     */
    @Transactional
    public IssuedKey issue(UUID tenantId, OrderChannel channel, boolean requireSignature) {
        assertWebhookChannel(channel);
        if (requireSignature && !secretCipher.isConfigured()) {
            throw new BusinessException(ErrorCode.SY50001, "Máy chủ chưa cấu hình khóa ký webhook (OISM_WEBHOOK_SIGNING_KEY)");
        }
        repository.findByTenantIdAndChannelAndActiveTrue(tenantId, channel).ifPresent(old -> {
            old.deactivate();
            // flush truoc khi them key moi: index duy nhat (tenant, channel) WHERE active
            repository.saveAndFlush(old);
        });
        String rawKey = newRawKey();
        ChannelCredential credential = new ChannelCredential(tenantId, channel, Sha256.hex(rawKey));
        String signingSecret = null;
        if (requireSignature) {
            signingSecret = newSigningSecret();
            credential.requireSigning(secretCipher.encrypt(signingSecret));
        }
        ChannelCredential saved = repository.save(credential);
        repository.flush();
        return new IssuedKey(channel, rawKey, saved.getCreatedAt(), requireSignature, signingSecret);
    }

    /**
     * Thu hoi (vo hieu) key dang hieu luc cua san, khong sinh key moi. Idempotent: chua co key thi khong lam gi.
     * Sau do webhook dung key cu nhan 401 OD40101.
     */
    @Transactional
    public void revoke(UUID tenantId, OrderChannel channel) {
        assertWebhookChannel(channel);
        repository.findByTenantIdAndChannelAndActiveTrue(tenantId, channel).ifPresent(credential -> {
            credential.deactivate();
            repository.saveAndFlush(credential);
        });
    }

    @Transactional(readOnly = true)
    public List<ChannelKeyView> list(UUID tenantId) {
        List<ChannelCredential> active = repository.findByTenantIdAndActiveTrue(tenantId);
        return WEBHOOK_CHANNELS.stream()
                .sorted()
                .map(ch -> active.stream().filter(c -> c.getChannel() == ch).findFirst()
                        .map(c -> new ChannelKeyView(ch, true, c.getCreatedAt(), c.isSigningRequired()))
                        .orElse(new ChannelKeyView(ch, false, null, false)))
                .toList();
    }

    /** Xac thuc key cua mot san (khong xet chu ky). Rong khi key thieu/sai, sai san, hoac san khong nhan webhook. */
    @Transactional(readOnly = true)
    public Optional<WebhookCaller> authenticate(OrderChannel channel, String rawKey) {
        return verify(channel, rawKey).map(VerifiedKey::caller);
    }

    /**
     * Xac thuc key va tra them bi mat ky (neu key bat HMAC). Khong giai ma duoc bi mat (doi khoa may chu, du lieu hong)
     * thi tu choi chu khong ha xuong che do chi can key.
     */
    @Transactional(readOnly = true)
    public Optional<VerifiedKey> verify(OrderChannel channel, String rawKey) {
        if (channel == null || !WEBHOOK_CHANNELS.contains(channel) || rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        return repository.findByApiKeyHashAndChannelAndActiveTrue(Sha256.hex(rawKey.trim()), channel)
                .flatMap(c -> {
                    WebhookCaller caller = new WebhookCaller(c.getTenantId(), c.getChannel());
                    if (!c.isSigningRequired()) {
                        return Optional.of(new VerifiedKey(caller, null));
                    }
                    try {
                        return Optional.of(new VerifiedKey(caller, secretCipher.decrypt(c.getSigningSecretEnc())));
                    } catch (IllegalStateException e) {
                        log.error("Không giải mã được bí mật ký webhook của kênh {}", c.getChannel(), e);
                        return Optional.empty();
                    }
                });
    }

    private static void assertWebhookChannel(OrderChannel channel) {
        if (!WEBHOOK_CHANNELS.contains(channel)) {
            throw new BusinessException(ErrorCode.OD40001, "Kênh " + channel + " không nhận webhook (chỉ SHOPEE, TIKTOK)");
        }
    }

    private String newSigningSecret() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return SIGNING_SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String newRawKey() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
