package com.artivisi.accountreceivable.dto;

import com.artivisi.accountreceivable.entity.InvoiceType;

import java.time.Instant;

public record InvoiceTypeResponse(
        String id,
        String code,
        String name,
        boolean active,
        /** Name of the API client that sends bills of this type; null when none is set. */
        String sourceApp,
        String sourceClientId,
        Instant createdAt,
        Instant updatedAt
) {
    public static InvoiceTypeResponse from(InvoiceType t) {
        return new InvoiceTypeResponse(
                t.getId(), t.getCode(), t.getName(),
                t.isActive(),
                t.getSourceClient() == null ? null : t.getSourceClient().getName(),
                t.getSourceClient() == null ? null : t.getSourceClient().getId(),
                t.getCreatedAt(), t.getUpdatedAt());
    }
}
