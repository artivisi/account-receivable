package com.artivisi.accountreceivable.repository;

import com.artivisi.accountreceivable.entity.ApiClient;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApiClientRepository extends JpaRepository<ApiClient, String> {

    Optional<ApiClient> findByClientId(String clientId);

    boolean existsByCode(String code);

    List<ApiClient> findAllByOrderByCodeAsc();
}
