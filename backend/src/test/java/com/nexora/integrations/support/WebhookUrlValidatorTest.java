package com.nexora.integrations.support;

import com.nexora.common.web.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WebhookUrlValidatorTest {

    private final WebhookUrlValidator validator = new WebhookUrlValidator();

    @Test
    void rejectsNonPublicIpv4AndIpv6RangesByDefault() {
        String[] blocked = {
                "https://0.0.0.0/hook",
                "https://100.64.0.1/hook",
                "https://169.254.169.254/latest/meta-data",
                "https://192.0.0.8/hook",
                "https://198.18.0.1/hook",
                "https://198.51.100.7/hook",
                "https://203.0.113.9/hook",
                "https://240.0.0.1/hook",
                "https://[fc00::1]/hook",
                "https://[64:ff9b::7f00:1]/hook",
                "https://[2002:7f00:1::]/hook",
                "https://[2001:db8::1]/hook",
        };
        for (String url : blocked) {
            ApiException error = assertThrows(ApiException.class, () -> validator.validate(url, false, false), url);
            assertEquals("INVALID_WEBHOOK_URL", error.getCode(), url);
        }
    }

    @Test
    void allowsPublicTargetsAndExplicitPrivateOptIn() {
        assertDoesNotThrow(() -> validator.validate("https://93.184.216.34/hook", false, false));
        assertDoesNotThrow(() -> validator.validate("https://100.64.0.1/hook", false, true));
        assertDoesNotThrow(() -> validator.validate("https://[fd00::1]/hook", false, true));
    }
}
