package com.artivisi.accountreceivable.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Who-did-what record for a mutating action, and the channel it came through. */
@Getter
@Setter
@Entity
@Table(name = "audit_event")
public class AuditEvent extends BaseEntity {

    private String eventType;

    private String entityType;

    private String entityId;

    private String actor;

    /** How the change arrived. Null on rows written before the channel was recorded. */
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    private AuditChannel channel;

    private String detail;
}
