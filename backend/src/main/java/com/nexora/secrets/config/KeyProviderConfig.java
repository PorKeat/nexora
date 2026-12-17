package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;
import com.nexora.secrets.provider.KeyProviderManager;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wires the runtime {@link KeyProviderManager}: {@code local} or {@code vault}
 * uses strict environment configuration; {@code auto} (default) can load a
 * Vault connection saved from the Security UI and otherwise starts in setup
 * mode until an administrator connects Vault.
 */
@Configuration
public class KeyProviderConfig {

    @Bean
    public KeyProviderManager keyProviderManager(AppProperties properties, MasterKeyRing masterKeyRing,
                                                 ObjectMapper objectMapper, JdbcTemplate jdbcTemplate) {
        return new KeyProviderManager(properties, masterKeyRing, objectMapper, jdbcTemplate);
    }

    @Bean
    public StateSigningKey stateSigningKey(AppProperties properties, MasterKeyRing masterKeyRing) {
        return new StateSigningKey(properties, masterKeyRing);
    }
}
