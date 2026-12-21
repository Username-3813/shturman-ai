package ru.shturmanai.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.Arrays;

/** Доверять X-Real-IP только от явно перечисленных прокси, перезаписывающих этот заголовок. */
public final class ClientIpResolver {
    private final String trustedProxies;
    public ClientIpResolver(String trustedProxies) { this.trustedProxies = trustedProxies == null ? "" : trustedProxies; }

    public String resolve(HttpServletRequest request) {
        String peer = literal(request.getRemoteAddr());
        if (peer == null) return "unknown";
        if (!allowed(peer, trustedProxies)) return peer;
        String forwarded = literal(request.getHeader("X-Real-IP"));
        // Если прокси настроен неверно, все его запросы остаются под единым IP-лимитом.
        return forwarded == null ? "unknown" : forwarded;
    }

    public static boolean allowed(String ip, String ranges) {
        if (ip == null || ranges == null) return false;
        String canonical = literal(ip);
        if (canonical == null) return false;
        for (String item : ranges.split(",")) {
            try {
                String[] parts = item.trim().split("/", -1);
                if (parts.length > 2) continue;
                String network = literal(parts[0]);
                if (network == null) continue;
                byte[] candidate = InetAddress.getByName(canonical).getAddress();
                byte[] net = InetAddress.getByName(network).getAddress();
                if (net.length != candidate.length) continue;
                int prefix = parts.length == 1 ? net.length * 8 : Integer.parseInt(parts[1]);
                if (prefix < 0 || prefix > net.length * 8) continue;
                int bytes = prefix / 8, tail = prefix % 8;
                if (!Arrays.equals(net, 0, bytes, candidate, 0, bytes)) continue;
                if (tail == 0) return true;
                int mask = 0xff << (8-tail);
                if ((net[bytes] & mask) == (candidate[bytes] & mask)) return true;
            } catch (Exception ignored) { }
        }
        return false;
    }

    private static String literal(String text) {
        if (text == null) return null;
        String value = text.trim();
        // Запрещены DNS-имена, список адресов, зона IPv6 и порт. DNS-запрос не выполняется.
        if (value.contains(":")) {
            if (!value.matches("[0-9a-fA-F:.]+")) return null;
        } else {
            if (!value.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return null;
            for (String part : value.split("\\.")) if (Integer.parseInt(part) > 255) return null;
        }
        try { return InetAddress.getByName(value).getHostAddress(); }
        catch (Exception e) { return null; }
    }
}
