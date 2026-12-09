package com.dugoutsanddragons.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.ObjectMapper;

class RequestSecurityFilterTest {
    private static final FilterChain PASS_THROUGH = (req, res) -> {};

    @Test
    void publicAuthQuotaDoesNotBlockLoginOrLogout() throws Exception {
        var budget = new RequestBudget();
        var filter =
                new RequestSecurityFilter(
                        budget, new ClientIpResolver(""), new ObjectMapper(), "", false, "");
        for (int i = 0; i < 300; i++) {
            assertThat(budget.allowRequest("/api/auth/nonce", 300, "fixture:" + i, 30)).isTrue();
        }
        assertThat(dispatch(filter, "198.51.100.20", null).getStatus()).isEqualTo(429);
        for (String path :
                new String[] {"/api/auth/login", "/api/auth/register", "/api/auth/logout"}) {
            var response = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("POST", path), response, PASS_THROUGH);
            assertThat(response.getStatus()).isEqualTo(200);
        }
    }

    @Test
    void ignoresForwardedHeadersUnlessImmediatePeerIsTrustedProxy() {
        var defaultResolver = new ClientIpResolver("");
        var direct = new MockHttpServletRequest("GET", "/api/auth/nonce");
        direct.setRemoteAddr("198.51.100.20");
        direct.addHeader("X-Forwarded-For", "198.51.100.99");
        assertThat(defaultResolver.resolve(direct)).isEqualTo("198.51.100.20");

        var proxyResolver = new ClientIpResolver("127.0.0.1, 10.0.0.0/8");
        var untrusted = new MockHttpServletRequest("GET", "/api/auth/nonce");
        untrusted.setRemoteAddr("198.51.100.20");
        untrusted.addHeader("X-Forwarded-For", "198.51.100.99");
        assertThat(proxyResolver.resolve(untrusted)).isEqualTo("198.51.100.20");

        var proxied = new MockHttpServletRequest("GET", "/api/auth/nonce");
        proxied.setRemoteAddr("127.0.0.1");
        proxied.addHeader("X-Forwarded-For", "203.0.113.99, 198.51.100.10, 10.0.0.5");
        assertThat(proxyResolver.resolve(proxied)).isEqualTo("198.51.100.10");
    }

    @Test
    void separatesRateLimitBudgetsForIndependentClientsBehindTrustedProxy() throws Exception {
        var filter =
                new RequestSecurityFilter(
                        new RequestBudget(),
                        new ClientIpResolver("127.0.0.1"),
                        new ObjectMapper(),
                        "",
                        false,
                        "");

        for (int i = 0; i < 30; i++) {
            var res = dispatch(filter, "127.0.0.1", "198.51.100.10");
            assertThat(res.getStatus()).isEqualTo(200);
        }
        assertThat(dispatch(filter, "127.0.0.1", "198.51.100.10").getStatus()).isEqualTo(429);
        assertThat(dispatch(filter, "127.0.0.1", "198.51.100.11").getStatus()).isEqualTo(200);
    }

    @Test
    void preventsSpoofedForwardedHeadersFromBypassingRateLimit() throws Exception {
        var filter =
                new RequestSecurityFilter(
                        new RequestBudget(),
                        new ClientIpResolver("127.0.0.1"),
                        new ObjectMapper(),
                        "",
                        false,
                        "");

        for (int i = 0; i < 30; i++) {
            var res = dispatch(filter, "198.51.100.20", "198.51.100." + (100 + i));
            assertThat(res.getStatus()).isEqualTo(200);
        }
        assertThat(dispatch(filter, "198.51.100.20", "198.51.100.250").getStatus()).isEqualTo(429);
    }

    @Test
    void enforcesMysqlVerifyIdentityWhenSecureCookiesEnabled() {
        assertThatThrownBy(
                        () ->
                                new RequestSecurityFilter(
                                        new RequestBudget(),
                                        new ClientIpResolver(""),
                                        new ObjectMapper(),
                                        "https://dugouts.example",
                                        true,
                                        "jdbc:mysql://db:3306/dugouts_and_dragons?sslMode=REQUIRED&serverTimezone=UTC"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("VERIFY_IDENTITY");

        var valid =
                new RequestSecurityFilter(
                        new RequestBudget(),
                        new ClientIpResolver(""),
                        new ObjectMapper(),
                        "https://dugouts.example",
                        true,
                        "jdbc:mysql://db:3306/dugouts_and_dragons?sslMode=VERIFY_IDENTITY&serverTimezone=UTC");
        assertThat(valid).isNotNull();
    }

    private static MockHttpServletResponse dispatch(
            RequestSecurityFilter filter, String remoteAddr, String forwardedFor) throws Exception {
        var req = new MockHttpServletRequest("GET", "/api/auth/nonce");
        req.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            req.addHeader("X-Forwarded-For", forwardedFor);
        }
        var res = new MockHttpServletResponse();
        filter.doFilter(req, res, PASS_THROUGH);
        return res;
    }
}
