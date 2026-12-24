package com.artivisi.accountreceivable.entity;

/**
 * Outcome of applying a received payment. UNAPPLIED = parked for review (over-payment, unknown
 * charge, or a target that no longer takes payment); the money is recorded but never silently
 * allocated. An operator moves it on: PARTIALLY_APPLIED while part is still held, APPLIED when
 * all of it is allocated (or the rest refunded), REFUNDED when all of it went back to the payer.
 */
public enum CashApplicationStatus {
    UNAPPLIED,
    PARTIALLY_APPLIED,
    APPLIED,
    REFUNDED,
    REVERSED
}
