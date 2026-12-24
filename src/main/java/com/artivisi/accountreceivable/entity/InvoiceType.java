package com.artivisi.accountreceivable.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Receivable category. Carries the GL JournalTemplate id used to post this type's issue journal
 * (the template bakes in Dr A/R control · Cr [this type's revenue]); AR resolves no accounts.
 */
@Getter
@Setter
@Entity
@Table(name = "invoice_type")
public class InvoiceType extends BaseEntity {

    private String code;

    private String name;

    private boolean active;

    /**
     * The upstream application that sends bills of this type, as a registered API client; null when
     * the type is not tied to one. Eager: types are few and are rendered outside a transaction.
     */
    @jakarta.persistence.ManyToOne(fetch = jakarta.persistence.FetchType.EAGER)
    @jakarta.persistence.JoinColumn(name = "id_source_client")
    private ApiClient sourceClient;
}
