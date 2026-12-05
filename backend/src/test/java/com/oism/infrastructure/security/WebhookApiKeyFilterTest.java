package com.oism.infrastructure.security;

import com.oism.application.order.ChannelCredentialService;
import com.oism.application.order.ChannelCredentialService.VerifiedKey;
import com.oism.application.order.WebhookCaller;
import com.oism.domain.model.OrderChannel;
import com.oism.infrastructure.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * FR-SIM-01, NFR-TENANT-01: key + chu ky HMAC. Khong xac thuc -> khong dat TenantContext/Authentication
 * (Spring Security se tra 401 OD40101 truoc khi controller doc body).
 */
class WebhookApiKeyFilterTest {

    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    private static final long TS = NOW.getEpochSecond();
    private static final String SECRET = "whsec_test";
    private static final String BODY = "{\"externalOrderId\":\"SP-1\"}";

    private final ChannelCredentialService service = mock(ChannelCredentialService.class);
    private final UUID tenantId = UUID.randomUUID();
    private final WebhookCaller caller = new WebhookCaller(tenantId, OrderChannel.SHOPEE);
    private final WebhookApiKeyFilter filter = new WebhookApiKeyFilter(service,
            new WebhookSignatureVerifier(Duration.ofSeconds(300), Clock.fixed(NOW, java.time.ZoneOffset.UTC)), 1024);

    @BeforeEach
    @AfterEach
    void cleanContexts() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private MockHttpServletRequest request(String key) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/webhooks/shopee");
        req.setContent(BODY.getBytes(StandardCharsets.UTF_8));
        if (key != null) {
            req.addHeader("X-Api-Key", key);
        }
        return req;
    }

    private MockHttpServletRequest signed(long ts, String signature) {
        MockHttpServletRequest req = request("k");
        req.addHeader(WebhookSignatureVerifier.TIMESTAMP_HEADER, String.valueOf(ts));
        if (signature != null) {
            req.addHeader(WebhookSignatureVerifier.SIGNATURE_HEADER, signature);
        }
        return req;
    }

    private record Seen(boolean authenticated, UUID tenant, String body) {
    }

    private Seen run(MockHttpServletRequest req) throws Exception {
        AtomicReference<Seen> seen = new AtomicReference<>();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                String body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                seen.set(new Seen(SecurityContextHolder.getContext().getAuthentication() != null,
                        TenantContext.get().orElse(null), body));
                super.doFilter(request, response);
            }
        };
        filter.doFilter(req, new MockHttpServletResponse(), chain);
        return seen.get();
    }

    @Test
    void unsignedKeyAuthenticatesWithKeyOnlyAndIgnoresSignatureHeaders() throws Exception {
        when(service.verify(eq(OrderChannel.SHOPEE), eq("k"))).thenReturn(Optional.of(new VerifiedKey(caller, null)));
        Seen seen = run(request("k"));
        assertTrue(seen.authenticated());
        assertEquals(tenantId, seen.tenant());
    }

    @Test
    void validSignatureAuthenticatesAndControllerCanStillReadBody() throws Exception {
        when(service.verify(any(), any())).thenReturn(Optional.of(new VerifiedKey(caller, SECRET)));
        String sig = "sha256=" + WebhookSignatureVerifier.sign(SECRET, TS, BODY.getBytes(StandardCharsets.UTF_8));
        Seen seen = run(signed(TS, sig));
        assertTrue(seen.authenticated());
        assertEquals(tenantId, seen.tenant());
        assertEquals(BODY, seen.body());
    }

    @Test
    void signedKeyWithMissingWrongStaleOrOversizedIsNotAuthenticated() throws Exception {
        when(service.verify(any(), any())).thenReturn(Optional.of(new VerifiedKey(caller, SECRET)));
        String good = WebhookSignatureVerifier.sign(SECRET, TS, BODY.getBytes(StandardCharsets.UTF_8));

        for (MockHttpServletRequest req : new MockHttpServletRequest[] {
                signed(TS, null),
                signed(TS, "00" + good.substring(2)),
                signed(TS - 301, WebhookSignatureVerifier.sign(SECRET, TS - 301, BODY.getBytes(StandardCharsets.UTF_8))),
                request("k")}) {
            Seen seen = run(req);
            assertEquals(false, seen.authenticated());
            assertNull(seen.tenant(), "TenantContext chi duoc dat sau khi xac thuc day du");
        }

        MockHttpServletRequest big = signed(TS, good);
        big.setContent(new byte[2048]);
        Seen seen = run(big);
        assertEquals(false, seen.authenticated());
        assertNull(seen.tenant());
    }

    @Test
    void wrongOrMissingApiKeyIsNotAuthenticatedAndStaleContextIsCleared() throws Exception {
        when(service.verify(any(), any())).thenReturn(Optional.empty());
        TenantContext.set(UUID.randomUUID());
        Seen seen = run(request("sai"));
        assertEquals(false, seen.authenticated());
        assertNull(seen.tenant(), "Tenant cua request truoc khong duoc ro sang webhook");
        assertNotNull(seen);
    }

    @Test
    void nonWebhookPathIsSkipped() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/products");
        HttpServletRequest[] passed = new HttpServletRequest[1];
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response) {
                passed[0] = (HttpServletRequest) request;
            }
        });
        assertEquals(req, passed[0]);
    }
}
