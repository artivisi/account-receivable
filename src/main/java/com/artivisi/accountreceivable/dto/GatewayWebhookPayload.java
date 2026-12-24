package com.artivisi.accountreceivable.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Inbound gateway payment webhook body. Unknown fields ignored (Spring Boot Jackson default).
 *
 * <p>{@code sequence}, {@code occurredAt} and {@code activeVaCount} are null when the event does
 * not state them, which is every event the gateway queued before it began sending them. Null means
 * "not stated" and is never replaced by a value: an absent {@code activeVaCount} is not zero VAs,
 * and an absent {@code sequence} is not the first event.
 *
 * @param sequence      the event's place among its charge's events, from 1 without gaps
 * @param occurredAt    when the event happened at the gateway
 * @param activeVaCount how many VAs the charge can be paid through as of the event
 */
public record GatewayWebhookPayload(
        String eventType,
        String chargeId,
        String consumerReference,
        String chargeStatus,
        BigDecimal paymentAmount,
        String bankReference,
        Long sequence,
        Instant occurredAt,
        Integer activeVaCount
) {
}
