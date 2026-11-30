package com.wisebase.teach.client;

import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * 抓取层 SSRF 防护（P1-B）。
 *
 * <p>任何外部网页在发起请求前、以及每一跳重定向后都必须经过本类校验：
 * <ol>
 *   <li>协议：仅允许 http / https，拒绝 file、ftp、javascript 等；</li>
 *   <li>端口：默认仅 80 / 443，防止借抓取探测内网非 Web 服务；</li>
 *   <li>主机名：拒绝带用户信息、单标签主机、localhost 与 .local/.internal 等内网后缀；</li>
 *   <li>解析地址：域名解析出的全部 IP 必须都是公网地址，拒绝环回、私网、链路本地、
 *       运营商级 NAT、保留网段、IPv4 映射与 6to4/NAT64 内嵌私网地址。</li>
 * </ol>
 *
 * <p>注意：DNS 解析结果与真正建连之间仍存在极小的重绑定窗口，因此抓取端必须
 * 关闭自动重定向并逐跳复检，同时限制响应体大小与超时，形成多层防护。
 */
public class SsrfGuard {

    /** 解析主机名，抽成接口便于单元测试注入确定性结果 */
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** 内网/保留后缀，命中即拒绝（防止解析前就进入内网域） */
    private static final Set<String> BLOCKED_SUFFIXES = Set.of(
            "localhost", "local", "internal", "lan", "home", "corp", "intranet", "onion");

    private final HostResolver resolver;
    private final Set<Integer> allowedPorts;

    public SsrfGuard() {
        this(InetAddress::getAllByName, Set.of(80, 443));
    }

    public SsrfGuard(Set<Integer> allowedPorts) {
        this(InetAddress::getAllByName, allowedPorts);
    }

    /** 包可见构造函数：测试注入固定解析结果 */
    SsrfGuard(HostResolver resolver, Set<Integer> allowedPorts) {
        this.resolver = resolver;
        this.allowedPorts = allowedPorts == null || allowedPorts.isEmpty()
                ? Set.of(80, 443) : Set.copyOf(allowedPorts);
    }

    /**
     * 校验并规范化 URL。
     *
     * @return 校验通过的 URI（主机小写、去端口默认化、去 fragment）
     * @throws BlockedException 任一校验不通过
     */
    public URI check(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new BlockedException("URL 不能为空");
        }
        String value = rawUrl.trim();
        if (value.length() > 2048) {
            throw new BlockedException("URL 长度超过上限");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new BlockedException("URL 格式非法");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new BlockedException("不允许的协议：" + scheme);
        }
        if (!uri.isAbsolute()) {
            throw new BlockedException("URL 必须是绝对地址");
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw new BlockedException("URL 不允许携带用户信息");
        }
        String host = normalizeHost(uri.getHost());
        if (host.isEmpty()) {
            throw new BlockedException("URL 缺少主机名");
        }
        if (host.length() > 253) {
            throw new BlockedException("主机名过长");
        }
        int port = uri.getPort();
        if (port != -1 && (port <= 0 || !allowedPorts.contains(port))) {
            throw new BlockedException("不允许访问的端口：" + port);
        }
        boolean ipLiteral = isIpLiteral(host);
        if (!ipLiteral) {
            if (!host.contains(".")) {
                throw new BlockedException("不允许访问单标签主机：" + host);
            }
            if (blockedSuffix(host)) {
                throw new BlockedException("不允许访问内网域名：" + host);
            }
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new BlockedException("域名解析失败：" + host);
        }
        if (addresses == null || addresses.length == 0) {
            throw new BlockedException("域名未解析到地址：" + host);
        }
        for (InetAddress address : addresses) {
            if (isForbidden(address)) {
                throw new BlockedException("目标地址位于内网或保留网段：" + address.getHostAddress());
            }
        }
        return rebuild(uri, host, scheme.toLowerCase(Locale.ROOT));
    }

    private static URI rebuild(URI uri, String host, String scheme) {
        String authority = host.contains(":") ? "[" + host + "]" : host;
        if (uri.getPort() != -1) {
            authority = authority + ":" + uri.getPort();
        }
        StringBuilder sb = new StringBuilder(scheme).append("://").append(authority);
        String path = uri.getRawPath();
        if (path != null) {
            sb.append(path);
        }
        String query = uri.getRawQuery();
        if (query != null && !query.isEmpty()) {
            sb.append('?').append(query);
        }
        return URI.create(sb.toString());
    }

    /** 去掉 IPv6 方括号、末尾点，转小写并做 IDN ASCII 化 */
    static String normalizeHost(String rawHost) {
        if (rawHost == null) {
            return "";
        }
        String host = rawHost.trim();
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.contains(":")) {
            return host;
        }
        try {
            return IDN.toASCII(host);
        } catch (IllegalArgumentException e) {
            return host;
        }
    }

    static boolean isIpLiteral(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        if (host.contains(":")) {
            return true;
        }
        return host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    static boolean blockedSuffix(String host) {
        for (String suffix : BLOCKED_SUFFIXES) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    /** 单个解析地址是否属于禁止访问的网段 */
    static boolean isForbidden(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isForbiddenIpv4(bytes);
        }
        if (bytes.length == 16) {
            return isForbiddenIpv6(bytes);
        }
        return true;
    }

    private static boolean isForbiddenIpv4(byte[] b) {
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        int third = b[2] & 0xFF;
        if (first == 0) {
            return true;
        }
        // 10.0.0.0/8
        if (first == 10) {
            return true;
        }
        // 172.16.0.0/12
        if (first == 172 && second >= 16 && second <= 31) {
            return true;
        }
        // 192.168.0.0/16
        if (first == 192 && second == 168) {
            return true;
        }
        // 运营商级 NAT 100.64.0.0/10（含云厂商元数据 100.100.100.200）
        if (first == 100 && second >= 64 && second <= 127) {
            return true;
        }
        // 192.0.0.0/24 协议保留 + 192.0.2.0/24 文档网段
        if (first == 192 && second == 0 && (third == 0 || third == 2)) {
            return true;
        }
        // 198.18.0.0/15 基准测试网段
        if (first == 198 && (second == 18 || second == 19)) {
            return true;
        }
        // 198.51.100.0/24 文档网段
        if (first == 198 && second == 51 && third == 100) {
            return true;
        }
        // 203.0.113.0/24 文档网段
        if (first == 203 && second == 0 && third == 113) {
            return true;
        }
        // 224.0.0.0/4 组播 + 240.0.0.0/4 保留
        return first >= 224;
    }

    private static boolean isForbiddenIpv6(byte[] b) {
        // fc00::/7 唯一本地地址
        if ((b[0] & 0xFE) == 0xFC) {
            return true;
        }
        // 2001:db8::/32 文档网段
        if ((b[0] & 0xFF) == 0x20 && (b[1] & 0xFF) == 0x01
                && (b[2] & 0xFF) == 0x0D && (b[3] & 0xFF) == 0xB8) {
            return true;
        }
        // 2001::/32 Teredo（隧道内可封装内网地址）
        if ((b[0] & 0xFF) == 0x20 && (b[1] & 0xFF) == 0x01
                && (b[2] & 0xFF) == 0x00 && (b[3] & 0xFF) == 0x00) {
            return true;
        }
        // 2002::/16 6to4：内嵌 IPv4 位于第 2~5 字节
        if ((b[0] & 0xFF) == 0x20 && (b[1] & 0xFF) == 0x02) {
            return isForbiddenIpv4(Arrays.copyOfRange(b, 2, 6));
        }
        // 64:ff9b::/96 NAT64：内嵌 IPv4 位于最后 4 字节
        if ((b[0] & 0xFF) == 0x00 && (b[1] & 0xFF) == 0x64
                && (b[2] & 0xFF) == 0xFF && (b[3] & 0xFF) == 0x9B) {
            return isForbiddenIpv4(Arrays.copyOfRange(b, 12, 16));
        }
        // ::ffff:a.b.c.d IPv4 映射 / ::a.b.c.d IPv4 兼容
        boolean zeroPrefix = true;
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                zeroPrefix = false;
                break;
            }
        }
        if (zeroPrefix && (((b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF)
                || ((b[10] & 0xFF) == 0 && (b[11] & 0xFF) == 0))) {
            return isForbiddenIpv4(Arrays.copyOfRange(b, 12, 16));
        }
        return false;
    }

    /** SSRF 校验不通过 */
    public static class BlockedException extends RuntimeException {
        public BlockedException(String message) {
            super(message);
        }
    }
}
