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
        if (raw.length == 16) {
            int first = raw[0] & 0xFF;
            // IPv6 unique local fc00::/7
            return (first & 0xFE) == 0xFC;
        }
        return false;
    }

    private static ApiException invalid(String message) {
        return ApiException.unprocessable("INVALID_WEBHOOK_URL", message);
    }
}
