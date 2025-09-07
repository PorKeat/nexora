package com.nexora.secrets.service.impl;

import com.nexora.common.config.AppProperties;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.secrets.config.MasterKeyRing;
import com.nexora.secrets.entity.DataEncryptionKey;
import com.nexora.secrets.exception.CryptoException;
import com.nexora.secrets.model.DekRef;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

@Slf4j
@Service
public class KeyManagementServiceImpl implements KeyManagementService {

    private static final int MAX_CACHE_ENTRIES = 2048;
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;
    private final DataEncryptionKeyRepository dekRepository;
    private final OrganizationRepository organizationRepository;
    private final MasterKeyRing keyRing;

    private final SecureRandom random = new SecureRandom();

    private final Duration cacheTtl;

    private final Map<UUID, CachedDek> cacheById = new ConcurrentHashMap<>();

    private final Map<UUID, UUID> activeIdByOrg = new ConcurrentHashMap<>();

    public KeyManagementServiceImpl(DataEncryptionKeyRepository dekRepository,
                                    OrganizationRepository organizationRepository,
                                    MasterKeyRing keyRing,
                                    AppProperties properties) {
        this.dekRepository = dekRepository;
        this.organizationRepository = organizationRepository;
        this.keyRing = keyRing;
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
                active.setKekKeyId(keyRing.activeKeyId());
                active.setCreatedAt(now);
                byte[] rawDek = new byte[32];
                random.nextBytes(rawDek);
                try {
                    byte[] nonce = new byte[NONCE_BYTES];
                    random.nextBytes(nonce);
                    byte[] wrapped = wrap(rawDek, keyRing.activeKeyId(), nonce, wrapAad(organizationId));
                    active.setWrappedKey(wrapped);
                    active.setWrapNonce(nonce);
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
            DataEncryptionKey entity = new DataEncryptionKey();
            entity.setId(UUID.randomUUID());
            entity.setOrganizationId(organizationId);
            entity.setStatus(DataEncryptionKey.ACTIVE);
            entity.setKekKeyId(keyRing.activeKeyId());
            entity.setCreatedAt(now);
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            entity.setWrapNonce(nonce);
            entity.setWrappedKey(wrap(rawDek, keyRing.activeKeyId(), nonce, wrapAad(organizationId)));
            dekRepository.save(entity);
            CachedDek cachedDek = new CachedDek(entity.getId(), organizationId, rawDek, keyRing.activeKeyId(), now.plus(cacheTtl));
            cache(entity, cachedDek);
            return entity;
        } catch (RuntimeException e) {
            Arrays.fill(rawDek, (byte) 0);
            throw e;
        }
    }

    @Override
    public DekRef unwrap(DataEncryptionKey entity) {
        try {
            SecretKeySpec kek = keyRing.requireKey(entity.getKekKeyId());
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, kek, new GCMParameterSpec(GCM_TAG_BITS, entity.getWrapNonce()));
            cipher.updateAAD(wrapAad(entity.getOrganizationId()));
            byte[] raw = cipher.doFinal(entity.getWrappedKey());
            if (raw.length != 32) {
                Arrays.fill(raw, (byte) 0);
                throw new CryptoException("Wrapped data encryption key has an invalid length");
            }
            return new DekRef(entity.getId(), entity.getOrganizationId(), raw, entity.getKekKeyId());
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to unwrap data encryption key", e);
        }
    }

    @Override
    public byte[] wrap(byte[] rawDek, String kekKeyId, byte[] nonce, byte[] aad) {
        try {
            SecretKeySpec kek = keyRing.requireKey(kekKeyId);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, kek, new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(rawDek);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to wrap data encryption key", e);
        }
    }

    @Override
    public byte[] wrapAad(UUID organizationId) {
        return ("nexora:dek:" + organizationId).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public byte[] newNonce() {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        return nonce;
    }

    @Override
    public void cacheDek(DataEncryptionKey entity, DekRef ref) {
        cache(entity, new CachedDek(ref.id(), ref.organizationId(), ref.key().clone(), ref.kekKeyId(), Instant.now().plus(cacheTtl)));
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
