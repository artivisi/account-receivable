package com.artivisi.accountreceivable.entity;

/** The way a change reached the application. Recorded on every audit row. */
public enum AuditChannel {

    /** A person in the admin UI, or one of its public pages (password reset). */
    UI("Layar admin"),
    /** A registered API client over REST. */
    API("REST API"),
    /** A command from an upstream application on a contract topic. */
    KAFKA("Kafka"),
    /** The payment gateway's webhook. */
    WEBHOOK("Webhook gateway"),
    /** The application's own background work: schedulers, outbox dispatchers, start-up. */
    INTERNAL("Proses internal");

    private final String label;

    AuditChannel(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
