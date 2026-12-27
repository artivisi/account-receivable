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

    private boolean enabled;

    /**
     * What the user may do; the names are the authorities of the session. Changes take effect at
     * the next login, because a session keeps the authorities it was opened with.
     */
    @jakarta.persistence.ElementCollection(fetch = jakarta.persistence.FetchType.EAGER)
    @jakarta.persistence.CollectionTable(name = "app_user_permission",
            joinColumns = @jakarta.persistence.JoinColumn(name = "id_app_user"))
    @jakarta.persistence.Column(name = "permission")
    @Enumerated(EnumType.STRING)
    private java.util.Set<Permission> permissions = new java.util.TreeSet<>();

    /** The API client whose secret the user may replace. Set exactly when the user holds API_CLIENT_CREDENTIALS. */
    @jakarta.persistence.ManyToOne(fetch = jakarta.persistence.FetchType.EAGER)
    @jakarta.persistence.JoinColumn(name = "id_api_client")
    private ApiClient apiClient;

    /** Set on creation and admin reset; the user must set their own password at next login. */
    private boolean mustChangePassword;

    public boolean has(Permission permission) {
        return permissions.contains(permission);
    }
}
