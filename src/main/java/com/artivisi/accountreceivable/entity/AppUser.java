package com.artivisi.accountreceivable.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Admin UI user (form login). */
@Getter
@Setter
@Entity
@Table(name = "app_user")
public class AppUser extends BaseEntity {

    private String username;

    private String passwordHash;

    private String displayName;

    /**
     * Where a password-reset link is mailed; lower case, unique. Null for a user who resets through
     * an ADMIN only.
     */
    private String email;

    @Enumerated(EnumType.STRING)
    private UserRole role;

    private boolean enabled;

    /** The one API client a DEVELOPER manages. Null for every other role. */
    @jakarta.persistence.ManyToOne(fetch = jakarta.persistence.FetchType.EAGER)
    @jakarta.persistence.JoinColumn(name = "id_api_client")
    private ApiClient apiClient;

    /** Set on creation and admin reset; the user must set their own password at next login. */
    private boolean mustChangePassword;

    /**
     * May allocate or refund parked payments. Not implied by any role: an ADMIN grants it per user,
     * and holds it only if granted too.
     */
    private boolean resolveUnappliedCash;
}
