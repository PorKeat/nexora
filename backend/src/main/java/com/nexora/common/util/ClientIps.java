package com.nexora.common.util;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

public final class ClientIps {

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:]+$");

    private ClientIps() {
    }

    public static boolean isLiteralIp(String value) {
        if (value == null || value.isEmpty() || value.length() > 45) {
            return false;
        }
        return IPV4.matcher(value).matches() || (value.contains(":") && IPV6.matcher(value).matches());
    }

    public static boolean isInternalAddress(String ip) {
        try {
            InetAddress address = InetAddress.getByName(ip);
            if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || address.isAnyLocalAddress() || address.isMulticastAddress()) {
                return true;
            }
            byte[] raw = address.getAddress();
            // IPv6 unique local addresses fc00::/7
            return raw.length == 16 && (raw[0] & 0xFE) == 0xFC;
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
