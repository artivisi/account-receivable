package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.AbstractIntegrationTest;
import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.entity.CashApplicationStatus;
import com.artivisi.accountreceivable.entity.Charge;
import com.artivisi.accountreceivable.entity.ChargeStatus;
import com.artivisi.accountreceivable.entity.ContractEventOutbox;
import com.artivisi.accountreceivable.entity.PaymentSource;
import com.artivisi.accountreceivable.repository.CashApplicationRepository;
import com.artivisi.accountreceivable.repository.ChargeRepository;
import com.artivisi.accountreceivable.repository.ContractEventOutboxRepository;
import io.restassured.path.json.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

class PaymentReversalIntegrationTest extends AbstractIntegrationTest {

    @Autowired ContractEventOutboxRepository outbox;
    @Autowired ChargeRepository chargeRepository;
    @Autowired CashApplicationRepository cashApplications;

    /** A PAYMENT_REVERSED as the gateway sends it: the charge it left behind, and where it falls. */
    private static String reversal(String consumerReference, String chargeStatus, int amount,
                                   String bankReference, long sequence, int activeVaCount) {
        return "{\"eventType\":\"PAYMENT_REVERSED\",\"consumerReference\":\"" + consumerReference
                + "\",\"sequence\":" + sequence + ",\"occurredAt\":\"2026-01-05T03:00:00Z\""
                + ",\"chargeStatus\":\"" + chargeStatus + "\",\"activeVaCount\":" + activeVaCount
                + ",\"paymentAmount\":" + amount + ",\"bankReference\":\"" + bankReference + "\"}";
    }

    private Charge chargeOf(String invoiceId) {
        return chargeRepository.findByInvoiceId(invoiceId).getFirst();
    }

    private void seed(String debtor, String type) {
        given().contentType("application/json")
                .body(Map.of("code", debtor, "name", "Debtor " + debtor, "status", "ACTIVE"))
                .when().post("/api/debtors").then().statusCode(201);
        given().contentType("application/json")
                .body(Map.of("code", type, "name", "Type " + type, "active", true))
                .when().post("/api/invoice-types").then().statusCode(201);
    }

    private String issueAndCharge(String debtor, String type, int amount) {
        String id = given().contentType("application/json").body(Map.of(
                        "debtorCode", debtor, "invoiceTypeCode", type,
                        "issueDate", LocalDate.now().toString(),
                        "dueDate", LocalDate.now().plusDays(30).toString(),
                        "lines", List.of(Map.of("description", "Item", "quantity", 1, "unitAmount", amount))))
                .when().post("/api/invoices").then().statusCode(201).extract().path("id");
        given().when().post("/api/invoices/{id}/charge", id).then().statusCode(201);
        return id;
    }

    private void postWebhook(String json) {
        given().contentType("application/json").header("X-Signature", sign(json)).body(json)
                .when().post("/webhooks/gateway").then().statusCode(200);
    }

    @Test
    void reversal_restoresOutstanding_andIsIdempotent() {
        seed("rev-acme", "rev-type");
        String invoiceId = issueAndCharge("rev-acme", "rev-type", 1000000);

        postWebhook("{\"eventType\":\"PAYMENT_RECEIVED\",\"consumerReference\":\"" + invoiceId
                + "\",\"chargeStatus\":\"PARTIALLY_PAID\",\"paymentAmount\":400000,\"bankReference\":\"BANK-REV-1\"}");
        given().when().get("/api/invoices/{id}", invoiceId)
                .then().statusCode(200).body("outstanding", equalTo(600000.0F));

        String reversal = reversal(invoiceId, "ACTIVE", 400000, "BANK-REV-1", 2, 1);
        given().contentType("application/json").header("X-Signature", sign(reversal)).body(reversal)
                .when().post("/webhooks/gateway")
                .then().statusCode(200).body("status", equalTo("REVERSED"));

        given().when().get("/api/invoices/{id}", invoiceId)
                .then().statusCode(200)
                .body("outstanding", equalTo(1000000.0F))
                .body("paymentStatus", equalTo("OPEN"));

        // Replay: idempotent no-op.
        given().contentType("application/json").header("X-Signature", sign(reversal)).body(reversal)
                .when().post("/webhooks/gateway")
                .then().statusCode(200).body("status", equalTo("REVERSED"));
        given().when().get("/api/invoices/{id}", invoiceId)
                .then().statusCode(200).body("outstanding", equalTo(1000000.0F));

    }

    /**
     * A reversal can reach AR before the payment it reverses: the payment's delivery failed for good,
     * the gateway does not hold later events behind a failed one, and an operator replays it
     * afterwards. Acknowledging the reversal with nothing kept meant the replayed payment was booked
     * as new money — money the bank had already taken back.
     */
    @Test
    void reversalThatArrivesBeforeItsPayment_stopsThePaymentFromBeingBooked() {
        seed("rev-early", "rev-early-type");
        String invoiceId = issueAndCharge("rev-early", "rev-early-type", 700000);

        postWebhook(reversal(invoiceId, "ACTIVE", 700000, "BANK-REV-EARLY", 2, 1));

        CashApplication held = cashApplications
                .findBySourceAndPaymentReference(PaymentSource.GATEWAY, "BANK-REV-EARLY").orElseThrow();
        assertThat(held.getStatus()).isEqualTo(CashApplicationStatus.REVERSED);
        assertThat(held.getAmount()).isEqualByComparingTo("700000");
        assertThat(held.getReversedAt()).isNotNull();

        // The replayed payment, and the CHARGE_PAID that travels with it.
        postWebhook("{\"eventType\":\"PAYMENT_RECEIVED\",\"consumerReference\":\"" + invoiceId
                + "\",\"sequence\":1,\"chargeStatus\":\"PAID\",\"activeVaCount\":0"
                + ",\"paymentAmount\":700000,\"bankReference\":\"BANK-REV-EARLY\"}");
        postWebhook("{\"eventType\":\"CHARGE_PAID\",\"consumerReference\":\"" + invoiceId
                + "\",\"sequence\":1,\"chargeStatus\":\"PAID\",\"activeVaCount\":0"
                + ",\"paymentAmount\":700000,\"bankReference\":\"BANK-REV-EARLY\"}");

        given().when().get("/api/invoices/{id}", invoiceId)
                .then().statusCode(200)
                .body("outstanding", equalTo(700000.0F))
                .body("paymentStatus", equalTo("OPEN"));
        assertThat(chargeOf(invoiceId).getStatus()).isEqualTo(ChargeStatus.ACTIVE);
        // Upstream was never told of a payment, so it is not told of a reversal either.
        assertThat(outbox.findByMessageKeyOrderByCreatedAtAsc("rev-early").stream()
                .map(ContractEventOutbox::getEventType)
                .filter(t -> t.startsWith("payment.")))
                .isEmpty();
    }

    /** A reversal that does not say what was reversed cannot be recorded, so it is not acknowledged. */
    @Test
    void reversal_ofUnknownReference_withoutAnAmount_isRefused() {
        String reversal = "{\"eventType\":\"PAYMENT_REVERSED\",\"consumerReference\":\"nope\","
                + "\"chargeStatus\":\"ACTIVE\",\"bankReference\":\"BANK-NOPE\"}";
        given().contentType("application/json").header("X-Signature", sign(reversal)).body(reversal)
                .when().post("/webhooks/gateway").then().statusCode(400);
    }

    /** The mirror follows the gateway: a paid charge whose payment went back is collecting again. */
    @Test
    void reversal_putsTheChargeBackToWhatTheGatewayReports() {
        seed("rev-mirror", "rev-mirror-type");
        String invoiceId = issueAndCharge("rev-mirror", "rev-mirror-type", 300000);

        postWebhook("{\"eventType\":\"PAYMENT_RECEIVED\",\"consumerReference\":\"" + invoiceId
                + "\",\"sequence\":1,\"chargeStatus\":\"PAID\",\"activeVaCount\":0"
                + ",\"paymentAmount\":300000,\"bankReference\":\"BANK-REV-MIRROR\"}");
        assertThat(chargeOf(invoiceId).getStatus()).isEqualTo(ChargeStatus.PAID);

        postWebhook(reversal(invoiceId, "ACTIVE", 300000, "BANK-REV-MIRROR", 3, 1));

        Charge charge = chargeOf(invoiceId);
        assertThat(charge.getStatus()).isEqualTo(ChargeStatus.ACTIVE);
        assertThat(charge.getCumulativePaid()).isEqualByComparingTo("0");
    }

    /**
     * A replayed event carries the charge as it was when the event happened. Its money still counts
     * — two payments on one charge are independent — but its status is older than what AR holds.
     */
    @Test
    void latePayment_isBooked_withoutOverwritingANewerChargeStatus() {
        seed("rev-late", "rev-late-type");
        String invoiceId = issueAndCharge("rev-late", "rev-late-type", 1000000);
        String gatewayChargeId = chargeOf(invoiceId).getGatewayChargeId();

        postWebhook("{\"eventType\":\"CHARGE_CANCELLED\",\"chargeId\":\"" + gatewayChargeId
                + "\",\"consumerReference\":\"" + invoiceId + "\",\"sequence\":2"
                + ",\"chargeStatus\":\"CANCELLED\",\"activeVaCount\":0}");
        postWebhook("{\"eventType\":\"PAYMENT_RECEIVED\",\"chargeId\":\"" + gatewayChargeId
                + "\",\"consumerReference\":\"" + invoiceId + "\",\"sequence\":1"
                + ",\"chargeStatus\":\"PARTIALLY_PAID\",\"activeVaCount\":1"
                + ",\"paymentAmount\":400000,\"bankReference\":\"BANK-REV-LATE\"}");

        given().when().get("/api/invoices/{id}", invoiceId)
                .then().statusCode(200).body("outstanding", equalTo(600000.0F));
        assertThat(chargeOf(invoiceId).getStatus()).isEqualTo(ChargeStatus.CANCELLED);
    }

    /**
     * The reversal has to reach the upstream application, and exactly once.
     *
     * <p>Nothing a consumer holds can tell it that a payment went back: it raised the applicant's
     * status when it saw {@code payment.received}, and no later data contradicts that. SPMB reported
     * this on 2026-09-11 — without the event the applicant reads as settled for good. The replay
     * must stay silent, because a second reversal event would be read as a second reversal.
     */
    @Test
    void reversal_emitsPaymentReversedOnce_andNotOnReplay() {
        seed("rev-evt", "rev-evt-type");
        String invoiceId = issueAndCharge("rev-evt", "rev-evt-type", 500000);

        postWebhook("{\"eventType\":\"PAYMENT_RECEIVED\",\"consumerReference\":\"" + invoiceId
                + "\",\"chargeStatus\":\"PAID\",\"paymentAmount\":500000,\"bankReference\":\"BANK-REV-EVT\"}");

        String reversal = reversal(invoiceId, "ACTIVE", 500000, "BANK-REV-EVT", 3, 1);
        postWebhook(reversal);

        List<ContractEventOutbox> reversed = outbox.findByMessageKeyOrderByCreatedAtAsc("rev-evt").stream()
                .filter(e -> "payment.reversed".equals(e.getEventType()))
                .toList();
        assertThat(reversed).hasSize(1);

        JsonPath event = JsonPath.from(reversed.getFirst().getPayload());
        assertThat(event.getString("payload.reference")).isEqualTo("BANK-REV-EVT");
        assertThat(event.getString("payload.source")).isEqualTo("GATEWAY");
        assertThat(event.getString("payload.debtorCode")).isEqualTo("rev-evt");
        // The receivable's state after the reversal, so the consumer overwrites instead of subtracting.
        assertThat(event.getString("payload.outstanding")).isEqualTo("500000.00");
        assertThat(event.getString("payload.invoiceStatus")).isEqualTo("OPEN");
        assertThat(event.getString("payload.reversedAt")).isNotBlank();

        postWebhook(reversal);
        assertThat(outbox.findByMessageKeyOrderByCreatedAtAsc("rev-evt").stream()
                .filter(e -> "payment.reversed".equals(e.getEventType()))
                .count()).isEqualTo(1);
    }

    private static String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(GATEWAY_CLIENT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
