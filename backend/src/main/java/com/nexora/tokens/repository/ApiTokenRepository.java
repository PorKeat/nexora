package com.nexora.tokens.repository;

import com.nexora.tokens.entity.ApiToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApiTokenRepository extends JpaRepository<ApiToken, UUID> {

    Optional<ApiToken> findByTokenHash(String tokenHash);

    List<ApiToken> findByUserIdOrderByCreatedAtDesc(UUID userId);

    Optional<ApiToken> findByIdAndUserId(UUID id, UUID userId);

    @Modifying
    @Transactional
    @Query("update ApiToken t set t.lastUsedAt = :now where t.id = :id")
    int touchLastUsed(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying
    @Query("update ApiToken t set t.revokedAt = :now where t.userId = :userId and t.organizationId = :organizationId and t.tokenType = 'SERVICE' and t.revokedAt is null")
    int revokeServiceTokensForOrgMember(@Param("userId") UUID userId, @Param("organizationId") UUID organizationId, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ApiToken t set t.revokedAt = :now where t.userId = :userId and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") UUID userId, @Param("now") Instant now);
}
