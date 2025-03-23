package com.nexora.auth.service.impl;

import com.nexora.auth.service.TotpService;

import org.apache.commons.codec.binary.Base32;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@Component
public class TotpServiceImpl implements TotpService {

    private static final int PERIOD_SECONDS = 30;
    private static final int DIGITS = 6;

    private final SecureRandom random = new SecureRandom();

    private final Clock clock;

    public TotpServiceImpl(Clock clock) {
            this.clock = clock;
        }

        @Override
        public String generateSecret() {
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        return new Base32().encodeAsString(bytes).replace("=", "");
    }

    @Override
    public String otpauthUri(String email, String secret) {
        String issuer = "Nexora";
        String label = URLEncoder.encode(issuer + ":" + email, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/" + label + "?secret=" + secret + "&issuer=" + issuer
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD_SECONDS;
    }

    @Override
    public boolean verify(String secret, String code) {
        if (secret == null || code == null) {
            return false;
        }
        String cleaned = code.trim();
        if (!cleaned.matches("\\d{6}")) {
            return false;
        }
        byte[] key = new Base32().decode(secret.toUpperCase(Locale.ROOT));
        if (key.length == 0) {
            return false;
        }
        long step = clock.millis() / 1000L / PERIOD_SECONDS;
        try {
            for (long offset = -1; offset <= 1; offset++) {
                String candidate = hotp(key, step + offset);
                if (MessageDigest.isEqual(candidate.getBytes(StandardCharsets.US_ASCII), cleaned.getBytes(StandardCharsets.US_ASCII))) {
                    return true;
                }
            }
            return false;
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private String hotp(byte[] key, long counter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % (int) Math.pow(10, DIGITS);
            return String.format(Locale.ROOT, "%0" + DIGITS + "d", otp);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to compute TOTP", e);
        }
    }
}
