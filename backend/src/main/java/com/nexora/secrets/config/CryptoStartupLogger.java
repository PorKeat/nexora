package com.nexora.secrets.config;

import com.nexora.secrets.provider.KeyProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class CryptoStartupLogger implements ApplicationRunner {

    private final KeyProvider keyProvider;

    public CryptoStartupLogger(KeyProvider keyProvider) {
        this.keyProvider = keyProvider;
    }

    @Override
    public void run(ApplicationArguments args) {
        // Key ids and provider names are non-secret metadata. Key material is never logged.
        log.info("Envelope encryption ready: provider={} activeMasterKeyId={} availableKeyIds={}",
                keyProvider.providerName(), keyProvider.activeKeyId(), keyProvider.availableKeyIds());
    }
}
