package com.nexora.integrations.support;

import com.nexora.integrations.entity.Webhook;

import com.nexora.common.web.ApiException;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

@Component
public class WebhookUrlValidator {

    public void validate(String url, boolean allowHttp, boolean allowPrivateTargets) {
        if (url == null || url.length() > 1000 || url.chars().anyMatch(Character::isWhitespace)) {
            throw invalid("Webhook URL is invalid");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw invalid("Webhook URL is invalid");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("https") && !(scheme.equals("http") && allowHttp)) {
            throw invalid(allowHttp ? "Webhook URL must use http or https" : "Webhook URL must use https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
            throw invalid("Webhook URL must include a host and must not contain credentials");
        }
        if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
            throw invalid("Webhook URL has an invalid port");
        }
        if (!allowPrivateTargets) {
            try {
                for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                    if (isBlocked(address)) {
                        throw invalid("Webhook URL targets a private or loopback address");
                    }
                }
            } catch (UnknownHostException e) {
                throw invalid("Webhook URL host could not be resolved");
            }
        }
    }

    private static boolean isBlocked(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            return isBlockedIpv4(raw);
        }
        if (raw.length == 16) {
            return isBlockedIpv6(raw);
        }
        return true;
    }

    private static boolean isBlockedIpv4(byte[] raw) {
        int a = raw[0] & 0xFF;
        int b = raw[1] & 0xFF;
        int c = raw[2] & 0xFF;
        return a == 0                                      // 0.0.0.0/8 "this network"
                || (a == 10)                               // 10.0.0.0/8 private
                || (a == 100 && b >= 64 && b <= 127)       // 100.64.0.0/10 CGNAT
                || (a == 127)                              // 127.0.0.0/8 loopback
                || (a == 169 && b == 254)                  // 169.254.0.0/16 link-local / metadata
                || (a == 172 && b >= 16 && b <= 31)        // 172.16.0.0/12 private
                || (a == 192 && b == 168)                  // 192.168.0.0/16 private
                || (a == 192 && b == 0 && (c == 0 || c == 2)) // 192.0.0.0/24, 192.0.2.0/24 documentation
                || (a == 198 && (b == 18 || b == 19))      // 198.18.0.0/15 benchmarking
                || (a == 198 && b == 51 && c == 100)       // 198.51.100.0/24 documentation
                || (a == 203 && b == 0 && c == 113)        // 203.0.113.0/24 documentation
                || (a >= 224);                             // multicast + reserved/broadcast
    }

    private static boolean isBlockedIpv6(byte[] raw) {
        int b0 = raw[0] & 0xFF;
        int b1 = raw[1] & 0xFF;
        int b2 = raw[2] & 0xFF;
        int b3 = raw[3] & 0xFF;
        if ((b0 & 0xFE) == 0xFC) return true;              // fc00::/7 unique local
        if (b0 == 0xFF) return true;                       // ff00::/8 multicast
        if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) return true; // 64:ff9b::/96 NAT64
        if (b0 == 0x20 && b1 == 0x02) return true;         // 2002::/16 6to4
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return true; // 2001:db8::/32 documentation
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true; // 2001::/32 Teredo
        if (b0 == 0x01 && b1 == 0x00 && b2 == 0 && b3 == 0) { // 100::/64 discard
            boolean discarded = true;
            for (int i = 4; i < 8; i++) {
                if (raw[i] != 0) {
                    discarded = false;
                    break;
                }
            }
            if (discarded) return true;
        }
        boolean mapped = true;
        for (int i = 0; i < 10; i++) {
            if (raw[i] != 0) {
                mapped = false;
                break;
            }
        }
        if (mapped && (raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
            return isBlockedIpv4(new byte[]{raw[12], raw[13], raw[14], raw[15]});
        }
        boolean compatible = true;
        for (int i = 0; i < 12; i++) {
            if (raw[i] != 0) {
                compatible = false;
                break;
            }
        }
        return compatible && isBlockedIpv4(new byte[]{raw[12], raw[13], raw[14], raw[15]});
    }

    private static ApiException invalid(String message) {
        return ApiException.unprocessable("INVALID_WEBHOOK_URL", message);
    }
}
