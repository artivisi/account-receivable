package com.artivisi.accountreceivable.client;

import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Thin client over the gateway Consumer API. Auth headers are applied by the configured RestClient. */
@Component
public class GatewayConsumerClient {

    /** How many times one change is sent before a persisting CONCURRENT_CHANGE is the caller's. */
    private static final int CONCURRENT_CHANGE_ATTEMPTS = 3;

    private final RestClient gatewayRestClient;

    public GatewayConsumerClient(RestClient gatewayRestClient) {
        this.gatewayRestClient = gatewayRestClient;
    }

    public GatewayChargeResponse openCharge(GatewayChargeRequest request) {
        return gatewayRestClient.post()
                .uri("/api/charges")
                .body(request)
                .retrieve()
                .body(GatewayChargeResponse.class);
    }

    public void cancelCharge(String gatewayChargeId) {
        repeatingOnConcurrentChange(() -> gatewayRestClient.post()
                .uri("/api/charges/{id}/cancel", gatewayChargeId)
                .retrieve()
                .toBodilessEntity());
    }

    /**
     * Move a charge's deadline. The gateway also restores a VA its expiry sweep already retired, so
     * this is what makes a corrected due date reach the payer instead of stopping at our books.
     */
    public void extendCharge(String gatewayChargeId, java.time.Instant expiresAt) {
        repeatingOnConcurrentChange(() -> gatewayRestClient.post()
                .uri("/api/charges/{id}/extend", gatewayChargeId)
                .body(new ExtendChargeRequest(expiresAt))
                .retrieve()
                .toBodilessEntity());
    }

    /** Change what the charge answers on inquiry; the VA number and deadline stay. */
    public void repriceCharge(String gatewayChargeId, java.math.BigDecimal amount) {
        repeatingOnConcurrentChange(() -> gatewayRestClient.post()
                .uri("/api/charges/{id}/reprice", gatewayChargeId)
                .body(new RepriceChargeRequest(amount))
                .retrieve()
                .toBodilessEntity());
    }

    /**
     * Send a change to a charge, repeating it while the gateway answers 409 CONCURRENT_CHANGE.
     *
     * <p>That answer means another request changed the same charge at the same moment and this one
     * lost: nothing was written, and the gateway decides a repeat on the state the other request
     * left. It is not a verdict on the change, so surfacing the first one would roll back a credit
     * note or an amended due date over a race that has already resolved itself. The repeats are
     * bounded; the last answer is thrown as it came, and the caller sees an ordinary 409.
     */
    private static void repeatingOnConcurrentChange(Runnable request) {
        for (int attempt = 1; ; attempt++) {
            try {
                request.run();
                return;
            } catch (HttpClientErrorException.Conflict e) {
                if (attempt == CONCURRENT_CHANGE_ATTEMPTS || !GatewayProblem.of(e).concurrentChange()) {
                    throw e;
                }
            }
        }
    }

    /** Request body for {@code POST /api/charges/{id}/reprice}. */
    public record RepriceChargeRequest(java.math.BigDecimal amount) {
    }

    /** Request body for {@code POST /api/charges/{id}/extend}. */
    public record ExtendChargeRequest(java.time.Instant expiresAt) {
    }
}
