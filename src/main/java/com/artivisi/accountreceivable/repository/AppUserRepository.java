package com.artivisi.accountreceivable.repository;

import com.artivisi.accountreceivable.entity.AppUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, String> {

    Optional<AppUser> findByUsername(String username);

    boolean existsByUsername(String username);

    /** Addresses are stored in lower case; pass one in lower case. */
    Optional<AppUser> findByEmail(String email);
}
