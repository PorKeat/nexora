package com.nexora.auth.repository;

import com.nexora.auth.entity.Session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SessionRepository extends JpaRepository<Session, UUID> {

    Optional<Session> findByTokenHash(String tokenHash);

    List<Session> findByUserIdOrderByCreatedAtDesc(UUID userId);

    Optional<Session> findByIdAndUserId(UUID id, UUID userId);

    @Modifying
    @Transactional
    @Query("update Session s set s.lastUsedAt = :now where s.id = :id")
    int touchLastUsed(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying
    @Query("update Session s set s.revokedAt = :now where s.userId = :userId and s.id <> :exceptId and s.revokedAt is null")
    int revokeAllExcept(@Param("userId") UUID userId, @Param("exceptId") UUID exceptId, @Param("now") Instant now);

    @Modifying
    @Query("update Session s set s.revokedAt = :now where s.userId = :userId and s.revokedAt is null")
    int revokeAll(@Param("userId") UUID userId, @Param("now") Instant now);
}
