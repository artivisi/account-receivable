package com.artivisi.accountreceivable.service;

/**
 * Marks the current thread as executing a command that arrived over Kafka, so the audit rows written
 * meanwhile name the channel and the producer. A request over HTTP needs no mark: {@link AuditService}
 * reads its channel off the request and the authentication.
 */
public final class AuditOrigin {

    private static final ThreadLocal<String> KAFKA_PRODUCER = new ThreadLocal<>();

    private AuditOrigin() {
    }

    /** Closes with the command; use in try-with-resources. */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /** {@code producer} is the name the message states for itself; the broker's ACLs decide who may send. */
    public static Scope kafka(String producer) {
        KAFKA_PRODUCER.set(producer);
        return KAFKA_PRODUCER::remove;
    }

    static String kafkaProducer() {
        return KAFKA_PRODUCER.get();
    }
}
