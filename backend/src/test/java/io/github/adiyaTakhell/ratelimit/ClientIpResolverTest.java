package io.github.adiyaTakhell.ratelimit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    @Test
    @DisplayName("Uses remoteAddr and ignores X-Forwarded-For when trustProxyHeaders is false")
    void resolveClientIp_UntrustedProxy_UsesRemoteAddr() {
        ClientIpResolver resolver = new ClientIpResolver(false);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.168.1.50");
        request.addHeader("X-Forwarded-For", "203.0.113.10");
        request.addHeader("X-Real-IP", "203.0.113.20");

        assertThat(resolver.resolveClientIp(request)).isEqualTo("192.168.1.50");
    }

    @Test
    @DisplayName("Extracts first hop from X-Forwarded-For when trustProxyHeaders is true")
    void resolveClientIp_TrustedProxy_UsesFirstForwardedForIp() {
        ClientIpResolver resolver = new ClientIpResolver(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.2");

        assertThat(resolver.resolveClientIp(request)).isEqualTo("203.0.113.10");
    }

    @Test
    @DisplayName("Falls back to X-Real-IP and then remoteAddr when X-Forwarded-For is absent or unknown")
    void resolveClientIp_TrustedProxy_FallbacksWork() {
        ClientIpResolver resolver = new ClientIpResolver(true);

        MockHttpServletRequest withRealIp = new MockHttpServletRequest();
        withRealIp.setRemoteAddr("10.0.0.1");
        withRealIp.addHeader("X-Forwarded-For", "unknown");
        withRealIp.addHeader("X-Real-IP", "[2001:db8::1]");
        assertThat(resolver.resolveClientIp(withRealIp)).isEqualTo("2001:db8::1");

        MockHttpServletRequest remoteOnly = new MockHttpServletRequest();
        remoteOnly.setRemoteAddr("198.51.100.7");
        assertThat(resolver.resolveClientIp(remoteOnly)).isEqualTo("198.51.100.7");
    }

    @Test
    @DisplayName("Returns 'unknown' when request or remoteAddr is missing")
    void resolveClientIp_NullRequest_ReturnsUnknown() {
        ClientIpResolver resolver = new ClientIpResolver(false);

        assertThat(resolver.resolveClientIp(null)).isEqualTo("unknown");

        MockHttpServletRequest blankRemote = new MockHttpServletRequest();
        blankRemote.setRemoteAddr("");
        assertThat(resolver.resolveClientIp(blankRemote)).isEqualTo("unknown");
    }

    @Test
    @DisplayName("Selects rightmost non-proxy hop to defeat leftmost X-Forwarded-For spoofing")
    void resolveClientIp_TrustedProxy_IgnoresSpoofedLeftmostHop() {
        ClientIpResolver resolver = new ClientIpResolver(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        request.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.55, 10.0.0.2");

        assertThat(resolver.resolveClientIp(request)).isEqualTo("203.0.113.55");
    }

    @Test
    @DisplayName("Ignores proxy headers when immediate remoteAddr is not a trusted proxy")
    void resolveClientIp_DirectPublicClientWithSpoofedHeader_UsesRemoteAddr() {
        ClientIpResolver resolver = new ClientIpResolver(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.77");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        request.addHeader("X-Real-IP", "5.6.7.8");

        assertThat(resolver.resolveClientIp(request)).isEqualTo("198.51.100.77");
    }

    @Test
    @DisplayName("Rejects malformed/non-IP X-Forwarded-For values and strips optional port")
    void resolveClientIp_RejectsMalformedHeadersAndStripsPort() {
        ClientIpResolver resolver = new ClientIpResolver(true);

        MockHttpServletRequest withPort = new MockHttpServletRequest();
        withPort.setRemoteAddr("127.0.0.1");
        withPort.addHeader("X-Forwarded-For", "203.0.113.9:54321");
        assertThat(resolver.resolveClientIp(withPort)).isEqualTo("203.0.113.9");

        MockHttpServletRequest malformed = new MockHttpServletRequest();
        malformed.setRemoteAddr("127.0.0.1");
        malformed.addHeader("X-Forwarded-For", "evil-host\r\ninjection");
        assertThat(resolver.resolveClientIp(malformed)).isEqualTo("127.0.0.1");
    }
}
