package com.artivisi.accountreceivable.repository;

import com.artivisi.accountreceivable.entity.ApiToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;

public interface ApiTokenRepository extends JpaRepository<ApiToken, String> {

    @Query("select t from ApiToken t join fetch t.apiClient where t.tokenHash = :hash")
    Optional<ApiToken> findByTokenHash(String hash);

    @Modifying
    @Query("delete from ApiToken t where t.apiClient.id = :clientId")
    void deleteByClient(String clientId);

    @Modifying
    @Query("delete from ApiToken t where t.expiresAt < :now")
    void deleteExpired(Instant now);
}
