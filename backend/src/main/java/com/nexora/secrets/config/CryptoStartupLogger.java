package com.nexora.secrets.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class CryptoStartupLogger implements ApplicationRunner {

    private final MasterKeyRing keyRing;

    public CryptoStartupLogger(MasterKeyRing keyRing) {
        this.keyRing = keyRing;
    }

    @Override
    public void run(ApplicationArguments args) {
        // Key ids are non-secret metadata. Key material is never logged.
        log.info("Envelope encryption ready: activeMasterKeyId={} availableKeyIds={}", keyRing.activeKeyId(), keyRing.keyIds());
    }
}
