package ru.tubetv.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.Proxy;

public final class RutubeLoginProxyTest {
    @Test public void rulesUseSelectedProxyType() {
        assertEquals("http://proxy.example:8080", RutubeLoginProxy.proxyRule(
                new NetworkProxy.Config(Proxy.Type.HTTP, "proxy.example", 8080, "", "")));
        assertEquals("socks://[2001:db8::1]:1080", RutubeLoginProxy.proxyRule(
                new NetworkProxy.Config(Proxy.Type.SOCKS, "2001:db8::1", 1080, "", "")));
    }

    @Test public void proxyCredentialsOnlyGoToConfiguredHttpProxy() {
        NetworkProxy.Config proxy = new NetworkProxy.Config(
                Proxy.Type.HTTP, "proxy.example", 8080, "user", "secret");
        assertTrue(RutubeLoginProxy.matchesHttpProxyAuth(proxy, "PROXY.EXAMPLE"));
        assertFalse(RutubeLoginProxy.matchesHttpProxyAuth(proxy, "rutube.ru"));
        assertFalse(RutubeLoginProxy.matchesHttpProxyAuth(proxy, "proxy.example.evil.test"));
        assertFalse(RutubeLoginProxy.matchesHttpProxyAuth(new NetworkProxy.Config(
                Proxy.Type.SOCKS, "proxy.example", 1080, "user", "secret"), "proxy.example"));
    }

    @Test public void loginRoutingIsIndependentOfContentProxy() {
        NetworkProxy.Config socks = new NetworkProxy.Config(
                Proxy.Type.SOCKS, "proxy.example", 1080, "", "");
        NetworkProxy.Config http = new NetworkProxy.Config(
                Proxy.Type.HTTP, "login.example", 8080, "", "");
        assertEquals(Proxy.Type.DIRECT, RutubeLoginProxy.selectConfig(
                RutubeLoginProxy.Mode.DIRECT, socks, http, true).type);
        assertEquals(Proxy.Type.SOCKS, RutubeLoginProxy.selectConfig(
                RutubeLoginProxy.Mode.SHARED, socks, http, true).type);
        assertEquals(Proxy.Type.HTTP, RutubeLoginProxy.selectConfig(
                RutubeLoginProxy.Mode.HTTP, socks, http, true).type);
        assertFalse(RutubeLoginProxy.shouldUseCommonProxy(false, socks, true));
        assertTrue(RutubeLoginProxy.shouldUseCommonProxy(true, socks, true));
        assertFalse(RutubeLoginProxy.shouldUseCommonProxy(true, socks, false));
        assertFalse(RutubeLoginProxy.shouldUseCommonProxy(true,
                new NetworkProxy.Config(Proxy.Type.DIRECT, "", 0, "", ""), true));
    }
}
