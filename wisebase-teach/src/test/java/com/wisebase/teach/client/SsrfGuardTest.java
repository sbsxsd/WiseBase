package com.wisebase.teach.client;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSRF 防护回归：协议、端口、主机名与解析地址四层校验。
 *
 * <p>使用固定解析结果，避免单测依赖真实 DNS。
 */
class SsrfGuardTest {

    private static final Map<String, List<String>> DNS = Map.of(
            "docs.python.org", List.of("104.18.32.47"),
            "rebind.example.net", List.of("10.1.2.3"),
            "mixed.example.net", List.of("93.184.216.34", "169.254.169.254")
    );

    private final SsrfGuard guard = new SsrfGuard(host -> {
        List<String> ips = DNS.get(host);
        if (ips == null) {
            if (SsrfGuard.isIpLiteral(host)) {
                return InetAddress.getAllByName(host);
            }
            throw new UnknownHostException(host);
        }
        InetAddress[] addresses = new InetAddress[ips.size()];
        for (int i = 0; i < ips.size(); i++) {
            addresses[i] = InetAddress.getByName(ips.get(i));
        }
        return addresses;
    }, Set.of(80, 443));

    @Test
    void acceptsPublicHttpsUrlAndNormalizes() {
        URI uri = guard.check("HTTPS://Docs.Python.org./3/library/?b=2&a=1#section");
        assertEquals("https", uri.getScheme());
        assertEquals("docs.python.org", uri.getHost());
        assertEquals("/3/library/", uri.getPath());
        assertEquals("b=2&a=1", uri.getQuery());
        assertEquals(null, uri.getFragment(), "fragment 不应保留");
    }

    @Test
    void acceptsPublicIpLiteral() {
        assertEquals("93.184.216.34", guard.check("http://93.184.216.34/page").getHost());
        assertEquals("[2606:4700:4700::1111]",
                guard.check("http://[2606:4700:4700::1111]/").getHost());
    }

    @Test
    void rejectsNonHttpScheme() {
        assertBlocked("file:///etc/passwd");
        assertBlocked("ftp://docs.python.org/");
        assertBlocked("javascript:alert(1)");
        assertBlocked("gopher://docs.python.org/");
    }

    @Test
    void rejectsUserInfo() {
        assertBlocked("http://user:pass@docs.python.org/");
        assertBlocked("http://docs.python.org@127.0.0.1/");
    }

    @Test
    void rejectsNonWebPorts() {
        assertBlocked("https://docs.python.org:8080/");
        assertBlocked("http://docs.python.org:22/");
        assertBlocked("http://docs.python.org:6379/");
        assertEquals(443, guard.check("https://docs.python.org:443/").getPort());
    }

    @Test
    void rejectsLocalHosts() {
        assertBlocked("http://localhost/");
        assertBlocked("http://intranet/");
        assertBlocked("http://foo.local/");
        assertBlocked("http://metadata.google.internal/");
        assertBlocked("http://service.corp/");
        assertBlocked("http://abc.onion/");
    }

    @Test
    void rejectsPrivateIpv4Ranges() {
        for (String ip : List.of("127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1",
                "169.254.169.254", "0.0.0.0", "100.64.0.1", "100.100.100.200",
                "192.0.0.8", "192.0.2.1", "198.18.0.1", "198.51.100.7", "203.0.113.9",
                "224.0.0.1", "255.255.255.255")) {
            assertBlocked("http://" + ip + "/");
        }
    }

    @Test
    void rejectsPrivateIpv6Ranges() {
        for (String ip : List.of("::1", "::", "fd00::1", "fe80::1", "::ffff:10.0.0.1",
                "2001:db8::1", "2002:0a00:0001::1", "64:ff9b::192.168.1.1")) {
            assertBlocked("http://[" + ip + "]/");
        }
    }

    @Test
    void rejectsHostResolvingToPrivateAddress() {
        SsrfGuard.BlockedException ex =
                assertThrows(SsrfGuard.BlockedException.class, () -> guard.check("https://rebind.example.net/"));
        assertTrue(ex.getMessage().contains("内网或保留网段"));
    }

    @Test
    void rejectsWhenAnyResolvedAddressIsPrivate() {
        assertBlocked("https://mixed.example.net/");
    }

    @Test
    void rejectsUnresolvableHost() {
        SsrfGuard.BlockedException ex =
                assertThrows(SsrfGuard.BlockedException.class, () -> guard.check("https://no-such-host.test/"));
        assertTrue(ex.getMessage().contains("解析失败"));
    }

    @Test
    void rejectsBlankAndOversizedUrl() {
        assertBlocked(" ");
        assertBlocked("https://docs.python.org/" + "a".repeat(2100));
    }

    private void assertBlocked(String url) {
        assertThrows(SsrfGuard.BlockedException.class, () -> guard.check(url), url);
    }
}
