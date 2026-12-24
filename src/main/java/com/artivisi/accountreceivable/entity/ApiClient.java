package com.artivisi.accountreceivable.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * An application allowed to call {@code /api}: an upstream system that issues invoices here, or an
 * operations script. Its calls are audited under {@code code}; {@code name} is what the UI shows.
 */
@Getter
@Setter
@Entity
@Table(name = "api_client")
public class ApiClient extends BaseEntity {

    private String code;

    private String name;

    private String clientId;

    /** BCrypt. The secret is shown once, when created or rotated, and cannot be read back. */
    private String secretHash;

    private boolean enabled;

    private Instant secretRotatedAt;
}
