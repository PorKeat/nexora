package com.nexora.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "nexora")
public class AppProperties {

    private String appUrl = "http://localhost:3000";
    private String corsAllowedOrigins = "http://localhost:3000";
    private Cookies cookies = new Cookies();
    private Auth auth = new Auth();
    private Crypto crypto = new Crypto();
    private Limits limits = new Limits();
    private Webhooks webhooks = new Webhooks();
    private RateLimit rateLimit = new RateLimit();
    private Metrics metrics = new Metrics();

    @Getter
    @Setter
    public static class Cookies {
        private boolean secure = false;
        private String sessionName = "nexora_session";
        private String csrfName = "nexora_csrf";
    }

    @Getter
    @Setter
    public static class Auth {
        private boolean localEnabled = true;
        private boolean exposeResetToken = false;
        private long resetTokenTtlMinutes = 30;
        private long invitationTtlHours = 168;
        private long cliTokenTtlDays = 30;
        private OAuth oauth = new OAuth();

        @Getter
        @Setter
        public static class OAuth {
            private Provider google = new Provider();
            private Provider github = new Provider();
        }

        @Getter
        @Setter
        public static class Provider {
            private String clientId = "";
            private String clientSecret = "";
            private String authorizationUri = "";
            private String tokenUri = "";
            private String userInfoUri = "";
            private String emailsUri = "";
        }
    }

    @Getter
    @Setter
    public static class Crypto {
        private String provider = "auto";
        private String masterKey = "";
        private String masterKeyId = "mk-1";
        private String masterKeyFile = "";
        private String masterKeys = "";
        private String activeMasterKeyId = "";
        private String masterKeysFile = "";
        private String stateSigningKey = "";
        private String dataDir = "./data";
        private Vault vault = new Vault();
        private long dekCacheTtlMinutes = 10;

        @Getter
        @Setter
        public static class Vault {
            private String address = "";
            private String token = "";
            private String tokenFile = "";
            private String namespace = "";
            private String transitMount = "transit";
            private String keyName = "nexora-kek";
            private String caCertFile = "";
            private int timeoutSeconds = 10;
        }
    }

    @Getter
    @Setter
    public static class Limits {
        private int maxVariablesPerEnvironment = 1000;
        private int maxValueBytes = 65536;
        private int maxImportBytes = 1048576;
        private int maxEnvironmentsPerProject = 20;
        private int maxProjectsPerOrg = 100;
        private int maxEnvironmentsListed = 200;
    }

    @Getter
    @Setter
    public static class Webhooks {
        private boolean allowHttp = false;
        private boolean allowPrivateTargets = false;
        private int timeoutSeconds = 8;
    }

    @Getter
    @Setter
    public static class RateLimit {
        private boolean enabled = true;
        private int authPer5Minutes = 15;
        private int passwordResetPer15Minutes = 10;
        private int syncMutationsPerMinute = 120;
        private int mutationsPerMinute = 240;
        private int readsPerMinute = 1200;
    }

    @Getter
    @Setter
    public static class Metrics {
        private boolean publicEndpoint = false;
    }
}
