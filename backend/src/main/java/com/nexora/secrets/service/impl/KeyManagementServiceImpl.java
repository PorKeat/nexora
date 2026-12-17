package com.nexora.secrets.service.impl;

import com.nexora.common.config.AppProperties;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.secrets.entity.DataEncryptionKey;
import com.nexora.secrets.exception.CryptoException;
import com.nexora.secrets.model.DekRef;
import com.nexora.secrets.provider.KeyProvider;
import com.nexora.secrets.repository.DataEncryptionKeyRepository;
import com.nexora.secrets.service.KeyManagementService;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class KeyManagementServiceImpl implements KeyManagementService {

    private static final int MAX_CACHE_ENTRIES = 2048;
    private final DataEncryptionKeyRepository dekRepository;
    private final OrganizationRepository organizationRepository;
    private final KeyProvider keyProvider;

    private final SecureRandom random = new SecureRandom();

    private final Duration cacheTtl;

    private final Map<UUID, CachedDek> cacheById = new ConcurrentHashMap<>();

    private final Map<UUID, UUID> activeIdByOrg = new ConcurrentHashMap<>();

    public KeyManagementServiceImpl(DataEncryptionKeyRepository dekRepository,
                                    OrganizationRepository organizationRepository,
                                    KeyProvider keyProvider,
                                    AppProperties properties) {
        this.dekRepository = dekRepository;
        this.organizationRepository = organizationRepository;
        this.keyProvider = keyProvider;
        this.cacheTtl = Duration.ofMinutes(Math.max(1, properties.getCrypto().getDekCacheTtlMinutes()));
    }

    @Override
    @Transactional
    public DekRef getOrCreateActiveDek(UUID organizationId) {
        DekRef cached = cachedActive(organizationId);
        if (cached != null) {
            return cached;
        }
        DataEncryptionKey active = dekRepository.findByOrganizationIdAndStatus(organizationId, DataEncryptionKey.ACTIVE).orElse(null);
        if (active == null) {
            // Serialize creation across concurrent first-secret requests without relying on constraint-error recovery.
            organizationRepository.findByIdForUpdate(organizationId)
                    .orElseThrow(() -> new CryptoException("Organization not found while creating encryption key"));
            active = dekRepository.findByOrganizationIdAndStatus(organizationId, DataEncryptionKey.ACTIVE).orElse(null);
            if (active == null) {
                Instant now = Instant.now();
                active = new DataEncryptionKey();
                active.setId(UUID.randomUUID());
                active.setOrganizationId(organizationId);
                active.setStatus(DataEncryptionKey.ACTIVE);
                active.setCreatedAt(now);
                byte[] rawDek = new byte[32];
                random.nextBytes(rawDek);
                try {
                    WrappedDek wrapped = wrapDek(rawDek, organizationId);
                    active.setKekKeyId(wrapped.kekKeyId());
                    active.setWrappedKey(wrapped.ciphertext());
                    active.setWrapNonce(wrapped.nonce());
                    dekRepository.saveAndFlush(active);
                    CachedDek cachedDek = new CachedDek(active.getId(), organizationId, rawDek, active.getKekKeyId(), now.plus(cacheTtl));
                    cache(active, cachedDek);
                    return new DekRef(active.getId(), organizationId, rawDek.clone(), active.getKekKeyId());
                } catch (RuntimeException e) {
                    Arrays.fill(rawDek, (byte) 0);
                    throw new CryptoException("Unable to provision a data encryption key", e);
                }
            }
        }
        return unwrapAndCache(active);
    }

    @Override
    @Transactional
    public DekRef getDek(UUID keyId) {
        CachedDek cached = cacheById.get(keyId);
        Instant now = Instant.now();
        if (cached != null && cached.expiresAt.isAfter(now)) {
            return new DekRef(cached.id, cached.organizationId, cached.key.clone(), cached.kekKeyId);
        }
        if (cached != null) {
            evict(keyId);
        }
        DataEncryptionKey entity = dekRepository.findById(keyId)
                .orElseThrow(() -> new CryptoException("Data encryption key is unavailable"));
        return unwrapAndCache(entity);
    }

    @Override
    @Transactional
    public DataEncryptionKey createReplacementDek(UUID organizationId, Instant now) {
        byte[] rawDek = new byte[32];
        random.nextBytes(rawDek);
        try {
            WrappedDek wrapped = wrapDek(rawDek, organizationId);
            DataEncryptionKey entity = new DataEncryptionKey();
            entity.setId(UUID.randomUUID());
            entity.setOrganizationId(organizationId);
            entity.setStatus(DataEncryptionKey.ACTIVE);
            entity.setKekKeyId(wrapped.kekKeyId());
            entity.setCreatedAt(now);
            entity.setWrapNonce(wrapped.nonce());
            entity.setWrappedKey(wrapped.ciphertext());
            dekRepository.save(entity);
            CachedDek cachedDek = new CachedDek(entity.getId(), organizationId, rawDek, wrapped.kekKeyId(), now.plus(cacheTtl));
            cache(entity, cachedDek);
            return entity;
        } catch (RuntimeException e) {
            Arrays.fill(rawDek, (byte) 0);
            throw e;
        }
    }

    @Override
    public DekRef unwrap(DataEncryptionKey entity) {
        byte[] raw = unwrapDek(entity.getWrappedKey(), entity.getWrapNonce(), entity.getKekKeyId(), entity.getOrganizationId());
        if (raw.length != 32) {
            Arrays.fill(raw, (byte) 0);
            throw new CryptoException("Wrapped data encryption key has an invalid length");
        }
        return new DekRef(entity.getId(), entity.getOrganizationId(), raw, entity.getKekKeyId());
    }

    @Override
    public WrappedDek wrapDek(byte[] rawDek, UUID organizationId) {
        KeyProvider.WrappedKey wrapped = keyProvider.wrap(rawDek, wrapAad(organizationId));
        return new WrappedDek(wrapped.ciphertext(), wrapped.nonce(), wrapped.keyId());
    }

    @Override
    public byte[] unwrapDek(byte[] wrappedKey, byte[] wrapNonce, String kekKeyId, UUID organizationId) {
        return keyProvider.unwrap(wrappedKey, wrapNonce, kekKeyId, wrapAad(organizationId));
    }

    @Override
    public String activeKekId() {
        return keyProvider.activeKeyId();
    }

    @Override
    public List<String> availableKekIds() {
        return keyProvider.availableKeyIds();
    }

    @Override
    public String keyProviderName() {
        return keyProvider.providerName();
    }

    @Override
    public boolean isCurrentWrap(byte[] wrappedKey, byte[] wrapNonce, String kekKeyId) {
        return keyProvider.isCurrentWrap(wrappedKey, wrapNonce, kekKeyId);
    }

    @Override
    public void refreshActiveKey() {
        keyProvider.refreshActiveKey();
    }

    private byte[] wrapAad(UUID organizationId) {
        return ("nexora:dek:" + organizationId).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void evictOrganization(UUID organizationId) {
        UUID id = activeIdByOrg.remove(organizationId);
        if (id != null) {
            evict(id);
        }
    }

    @Override
    public void evict(UUID keyId) {
        CachedDek removed = cacheById.remove(keyId);
        if (removed != null) {
            Arrays.fill(removed.key, (byte) 0);
            activeIdByOrg.remove(removed.organizationId, removed.id);
        }
    }

    @Override
    @PreDestroy
    public void evictAll() {
        cacheById.keySet().forEach(this::evict);
        activeIdByOrg.clear();
    }

    private DekRef cachedActive(UUID organizationId) {
        UUID keyId = activeIdByOrg.get(organizationId);
        if (keyId == null) {
            return null;
        }
        CachedDek cached = cacheById.get(keyId);
        if (cached == null) {
            activeIdByOrg.remove(organizationId, keyId);
            return null;
        }
        if (!cached.expiresAt.isAfter(Instant.now())) {
            evict(keyId);
            return null;
        }
        return new DekRef(cached.id, cached.organizationId, cached.key.clone(), cached.kekKeyId);
    }

    private DekRef unwrapAndCache(DataEncryptionKey entity) {
        DekRef ref = unwrap(entity);
        cache(entity, new CachedDek(ref.id(), ref.organizationId(), ref.key().clone(), ref.kekKeyId(), Instant.now().plus(cacheTtl)));
        return ref;
    }

    private void cache(DataEncryptionKey entity, CachedDek cachedDek) {
        Instant now = Instant.now();
        if (cacheById.size() > MAX_CACHE_ENTRIES) {
            cacheById.forEach((id, cached) -> {
                if (!cached.expiresAt.isAfter(now)) {
                    evict(id);
                }
            });
            if (cacheById.size() > MAX_CACHE_ENTRIES) {
                evictAll();
            }
        }
        CachedDek previous = cacheById.put(cachedDek.id, cachedDek);
        if (previous != null) {
            Arrays.fill(previous.key, (byte) 0);
        }
        if (DataEncryptionKey.ACTIVE.equals(entity.getStatus())) {
            activeIdByOrg.put(entity.getOrganizationId(), cachedDek.id);
        }
    }

    private static final class CachedDek {
        final UUID id;
        final UUID organizationId;
        final byte[] key;
        final String kekKeyId;
        final Instant expiresAt;

        CachedDek(UUID id, UUID organizationId, byte[] key, String kekKeyId, Instant expiresAt) {
            this.id = id;
            this.organizationId = organizationId;
            this.key = key;
            this.kekKeyId = kekKeyId;
            this.expiresAt = expiresAt;
        }
    }
}
