package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;
import com.nexora.secrets.provider.CompositeKeyProvider;
import com.nexora.secrets.provider.KeyProvider;
import com.nexora.secrets.provider.LocalKeyProvider;
import com.nexora.secrets.provider.VaultTransitKeyProvider;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Locale;

/**
 * Selects the active KEK provider. {@code local} keeps the existing env/file
 * keyring; {@code vault} uses Vault/OpenBao Transit with the local keyring
 * retained (when configured) for unwrapping legacy ciphertext during migration.
 */
@Configuration
public class KeyProviderConfig {

    @Bean
    public KeyProvider keyProvider(AppProperties properties, MasterKeyRing masterKeyRing, ObjectMapper objectMapper) {
        String provider = properties.getCrypto().getProvider() == null
                ? "local"
                : properties.getCrypto().getProvider().trim().toLowerCase(Locale.ROOT);
        if (provider.isEmpty() || provider.equals("local")) {
            if (masterKeyRing.activeKeyId() == null) {
                throw new IllegalStateException("No master key configured. Set NEXORA_MASTER_KEY / NEXORA_MASTER_KEYS or use NEXORA_KEY_PROVIDER=vault.");
            }
            return new LocalKeyProvider(masterKeyRing);
        }
        if (provider.equals("vault")) {
            VaultTransitKeyProvider vault = new VaultTransitKeyProvider(properties.getCrypto().getVault(), objectMapper);
            vault.validate();
            LocalKeyProvider legacy = new LocalKeyProvider(masterKeyRing);
            return new CompositeKeyProvider(vault, List.of(legacy));
        }
        throw new IllegalStateException("Unsupported key provider '" + properties.getCrypto().getProvider()
                + "'. Supported providers: local, vault");
    }

    @Bean
    public StateSigningKey stateSigningKey(AppProperties properties, MasterKeyRing masterKeyRing) {
        return new StateSigningKey(properties, masterKeyRing);
    }
}
