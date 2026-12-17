package com.nexora.auth.repository;

import com.nexora.auth.entity.User;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    @Query("""
            select distinct u from User u, OrganizationMember m
            where m.userId = u.id
              and m.organizationId = :organizationId
              and (u.mfaKekId is not null or u.mfaPendingKekId is not null)
            """)
    List<User> findUsersWithMfaSecretsInOrganization(@Param("organizationId") UUID organizationId);
}
