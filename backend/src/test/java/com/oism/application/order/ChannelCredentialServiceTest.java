package com.oism.application.order;

import com.oism.application.common.SecretCipher;
import com.oism.application.common.Sha256;
import com.oism.domain.exception.BusinessException;
import com.oism.domain.exception.ErrorCode;
import com.oism.domain.model.ChannelCredential;
import com.oism.domain.model.OrderChannel;
import com.oism.domain.repository.ChannelCredentialRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FR-SIM-01, NFR-SEC-01: thu hoi key, bi mat ky HMAC luu ma hoa, xac thuc key + bi mat ky. */
class ChannelCredentialServiceTest {

    private static final String KEY = "0123456789-0123456789-0123456789-xx";

    private final ChannelCredentialRepository repository = mock(ChannelCredentialRepository.class);
    private final SecretCipher cipher = new SecretCipher(KEY);
    private final ChannelCredentialService service = new ChannelCredentialService(repository, cipher);
    private final UUID tenantId = UUID.randomUUID();

    @Test
    void revokeDeactivatesActiveKeyWithoutIssuingNewOne() {
        ChannelCredential active = new ChannelCredential(tenantId, OrderChannel.SHOPEE, "hash");
        when(repository.findByTenantIdAndChannelAndActiveTrue(tenantId, OrderChannel.SHOPEE)).thenReturn(Optional.of(active));

        service.revoke(tenantId, OrderChannel.SHOPEE);

        assertFalse(active.isActive());
        verify(repository).saveAndFlush(active);
        verify(repository, never()).save(any());
    }

    @Test
    void revokeIsIdempotentWhenNoKeyExists() {
        when(repository.findByTenantIdAndChannelAndActiveTrue(tenantId, OrderChannel.TIKTOK)).thenReturn(Optional.empty());

        service.revoke(tenantId, OrderChannel.TIKTOK);

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void revokeRejectsChannelsWithoutWebhook() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.revoke(tenantId, OrderChannel.POS));
        assertEquals(ErrorCode.OD40001, ex.getErrorCode());
    }

    @Test
    void issueWithoutSignatureHasNoSigningSecret() {
        when(repository.findByTenantIdAndChannelAndActiveTrue(tenantId, OrderChannel.SHOPEE)).thenReturn(Optional.empty());
        when(repository.save(any(ChannelCredential.class))).thenAnswer(i -> i.getArgument(0));

        ChannelCredentialService.IssuedKey issued = service.issue(tenantId, OrderChannel.SHOPEE);

        assertTrue(issued.apiKey().startsWith("oism_"));
        assertFalse(issued.signatureRequired());
        assertNull(issued.signingSecret());
    }

    @Test
    void issueWithSignatureStoresOnlyEncryptedSecretAndHashedKey() {
        when(repository.findByTenantIdAndChannelAndActiveTrue(tenantId, OrderChannel.SHOPEE)).thenReturn(Optional.empty());
        when(repository.save(any(ChannelCredential.class))).thenAnswer(i -> i.getArgument(0));

        ChannelCredentialService.IssuedKey issued = service.issue(tenantId, OrderChannel.SHOPEE, true);

        assertTrue(issued.signatureRequired());
        assertTrue(issued.signingSecret().startsWith("whsec_"));
        ArgumentCaptor<ChannelCredential> saved = ArgumentCaptor.forClass(ChannelCredential.class);
        verify(repository).save(saved.capture());
        assertEquals(Sha256.hex(issued.apiKey()), saved.getValue().getApiKeyHash());
        assertNotNull(saved.getValue().getSigningSecretEnc());
        assertFalse(saved.getValue().getSigningSecretEnc().contains(issued.signingSecret()));
        assertEquals(issued.signingSecret(), cipher.decrypt(saved.getValue().getSigningSecretEnc()));
    }

    @Test
    void issueWithSignatureFailsWhenServerKeyNotConfigured() {
        ChannelCredentialService noKey = new ChannelCredentialService(repository, new SecretCipher(""));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> noKey.issue(tenantId, OrderChannel.SHOPEE, true));
        assertEquals(ErrorCode.SY50001, ex.getErrorCode());
        verify(repository, never()).save(any());
    }

    @Test
    void verifyReturnsSigningSecretOnlyForSignedKeys() {
        ChannelCredential plain = new ChannelCredential(tenantId, OrderChannel.SHOPEE, Sha256.hex("k1"));
        ChannelCredential signed = new ChannelCredential(tenantId, OrderChannel.SHOPEE, Sha256.hex("k2"));
        signed.requireSigning(cipher.encrypt("whsec_x"));
        when(repository.findByApiKeyHashAndChannelAndActiveTrue(Sha256.hex("k1"), OrderChannel.SHOPEE)).thenReturn(Optional.of(plain));
        when(repository.findByApiKeyHashAndChannelAndActiveTrue(Sha256.hex("k2"), OrderChannel.SHOPEE)).thenReturn(Optional.of(signed));

        assertNull(service.verify(OrderChannel.SHOPEE, "k1").orElseThrow().signingSecret());
        assertEquals("whsec_x", service.verify(OrderChannel.SHOPEE, "k2").orElseThrow().signingSecret());
        assertEquals(tenantId, service.authenticate(OrderChannel.SHOPEE, "k2").orElseThrow().tenantId());
    }

    @Test
    void verifyDeniesSignedKeyWhenSecretCannotBeDecrypted() {
        ChannelCredential signed = new ChannelCredential(tenantId, OrderChannel.TIKTOK, Sha256.hex("k"));
        signed.requireSigning(new SecretCipher("0123456789-0123456789-0123456789-yy").encrypt("whsec_x"));
        when(repository.findByApiKeyHashAndChannelAndActiveTrue(Sha256.hex("k"), OrderChannel.TIKTOK)).thenReturn(Optional.of(signed));

        assertTrue(service.verify(OrderChannel.TIKTOK, "k").isEmpty(), "Khong duoc ha xuong che do chi can key");
    }

    @Test
    void verifyRejectsMissingKeyOrUnsupportedChannel() {
        assertTrue(service.verify(OrderChannel.SHOPEE, null).isEmpty());
        assertTrue(service.verify(OrderChannel.SHOPEE, " ").isEmpty());
        assertTrue(service.verify(null, "k").isEmpty());
        assertTrue(service.verify(OrderChannel.POS, "k").isEmpty());
    }
}
