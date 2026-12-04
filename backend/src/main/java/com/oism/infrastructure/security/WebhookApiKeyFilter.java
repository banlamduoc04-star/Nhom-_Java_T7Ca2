package com.oism.infrastructure.security;

import com.oism.application.order.ChannelCredentialService;
import com.oism.application.order.WebhookCaller;
import com.oism.domain.model.OrderChannel;
import com.oism.infrastructure.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Xac thuc webhook san (FR-SIM-01; Ke hoach muc 4 "Webhook lay tenantId tu API key").
 * Chay sau JwtAuthenticationFilter: tren duong dan webhook bo moi xac thuc JWT, chi chap nhan API key cua dung san.
 * <ol>
 *   <li>X-Api-Key: tra key (bam SHA-256) -> tenant va san. Thieu/sai -> khong xac thuc.</li>
 *   <li>Neu key bat chu ky HMAC: bat buoc X-Webhook-Signature + X-Webhook-Timestamp hop le
 *       (HMAC-SHA256 cua "timestamp.body", timestamp trong cua so chong phat lai). Sai/thieu/qua han -> khong xac thuc.</li>
 * </ol>
 * Khong xac thuc -> RestAuthenticationEntryPoint tra 401 OD40101 truoc ca buoc validate body: controller chua doc body.
 * TenantContext chi duoc dat khi xac thuc day du (key + chu ky) va duoc xoa o dau moi request.
 * Body chi duoc doc san (toi da maxBodyBytes) khi key bat chu ky; request sau do duoc boc lai de controller doc duoc body.
 */
public class WebhookApiKeyFilter extends OncePerRequestFilter {

    public static final String WEBHOOK_PATH_PREFIX = "/api/v1/webhooks/";
    public static final String API_KEY_HEADER = "X-Api-Key";
    public static final String ROLE_WEBHOOK = "WEBHOOK";

    private final ChannelCredentialService channelCredentialService;
    private final WebhookSignatureVerifier signatureVerifier;
    private final long maxBodyBytes;

    public WebhookApiKeyFilter(ChannelCredentialService channelCredentialService,
                               WebhookSignatureVerifier signatureVerifier,
                               long maxBodyBytes) {
        this.channelCredentialService = channelCredentialService;
        this.signatureVerifier = signatureVerifier;
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + WEBHOOK_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.clearContext();
        TenantContext.clear();

        HttpServletRequest effective = request;
        Optional<ChannelCredentialService.VerifiedKey> verified =
                channelCredentialService.verify(channelOf(request), request.getHeader(API_KEY_HEADER));
        if (verified.isPresent()) {
            ChannelCredentialService.VerifiedKey key = verified.get();
            if (key.signingSecret() == null) {
                authenticate(key.caller());
            } else {
                byte[] body = readBody(request);
                if (body != null && signatureVerifier.verify(key.signingSecret(),
                        request.getHeader(WebhookSignatureVerifier.TIMESTAMP_HEADER),
                        request.getHeader(WebhookSignatureVerifier.SIGNATURE_HEADER), body)) {
                    authenticate(key.caller());
                    effective = new CachedBodyHttpServletRequest(request, body);
                }
            }
        }
        chain.doFilter(effective, response);
    }

    /** Doc toan bo body toi da maxBodyBytes; vuot gioi han -> null (coi nhu chu ky khong hop le, khong dem bo nho vo han). */
    private byte[] readBody(HttpServletRequest request) throws IOException {
        long declared = request.getContentLengthLong();
        if (declared > maxBodyBytes) {
            return null;
        }
        try (InputStream in = request.getInputStream()) {
            byte[] data = in.readNBytes((int) maxBodyBytes + 1);
            return data.length > maxBodyBytes ? null : data;
        }
    }

    private void authenticate(WebhookCaller caller) {
        var authentication = new UsernamePasswordAuthenticationToken(
                caller, null, List.of(new SimpleGrantedAuthority("ROLE_" + ROLE_WEBHOOK)));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        TenantContext.set(caller.tenantId());
    }

    private static OrderChannel channelOf(HttpServletRequest request) {
        String rest = request.getRequestURI().substring(request.getContextPath().length() + WEBHOOK_PATH_PREFIX.length());
        int slash = rest.indexOf('/');
        String segment = slash >= 0 ? rest.substring(0, slash) : rest;
        try {
            return OrderChannel.valueOf(segment.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
