package com.artivisi.accountreceivable.repository;

import com.artivisi.accountreceivable.entity.AppUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, String> {

    Optional<AppUser> findByUsername(String username);

    boolean existsByUsername(String username);

    /** Addresses are stored in lower case; pass one in lower case. */
    Optional<AppUser> findByEmail(String email);

    /** Enabled users other than {@code exceptId} who hold the permission. */
    @org.springframework.data.jpa.repository.Query("""
            select count(u) from AppUser u
            where u.enabled = true and u.id <> :exceptId and :permission member of u.permissions""")
    long countOtherEnabledHolders(com.artivisi.accountreceivable.entity.Permission permission, String exceptId);
}
