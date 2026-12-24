package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.AbstractIntegrationTest;
import com.artivisi.accountreceivable.entity.AuditEvent;
import com.artivisi.accountreceivable.entity.CashApplication;
import com.artivisi.accountreceivable.entity.CashApplicationStatus;
import com.artivisi.accountreceivable.entity.Charge;
import com.artivisi.accountreceivable.entity.ChargeStatus;
import com.artivisi.accountreceivable.entity.ContractEventOutbox;
import com.artivisi.accountreceivable.entity.PaymentSource;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.repository.AuditEventRepository;
import com.artivisi.accountreceivable.repository.CashApplicationRepository;
import com.artivisi.accountreceivable.repository.ChargeRepository;
import com.artivisi.accountreceivable.repository.ContractEventOutboxRepository;
import com.artivisi.accountreceivable.service.UnappliedCashService;
import com.artivisi.accountreceivable.service.UnappliedCashService.Allocation;
import com.artivisi.accountreceivable.support.ApiClient;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

/**
 * A gateway payment is never refused for the state of the bill it was paid on, and a parked
 * payment has a way out: allocation to the debtor's open invoices, or a recorded refund.
 */
class UnappliedCashIntegrationTest extends AbstractIntegrationTest {

    private static final String OPERATOR = "finance-operator";

    @Autowired UnappliedCashService unappliedCash;
    @Autowired CashApplicationRepository cashApplications;
    @Autowired ChargeRepository chargeRepository;
    @Autowired ContractEventOutboxRepository outbox;
    @Autowired AuditEventRepository auditEvents;
    @Autowired TransactionTemplate tx;

    @Autowired com.artivisi.accountreceivable.service.ChargeCancellationDispatcher cancellationDispatcher;

    /**
     * Cancelling and settling invoices queues charge cancellations. Sent here, so they are not left
     * for a later test that counts what its own dispatch sent.
     */
    @org.junit.jupiter.api.AfterEach
    void drainCancellations() {
        cancellationDispatcher.dispatchDue();
    }

    private ApiClient api() {
        return new ApiClient(port, GATEWAY_CLIENT_SECRET);
    }

    private void debtor(String code) {
        api().debtor(code, "Debtor " + code, null, null, "ACTIVE");
    }

    /** One invoice type per invoice: two bills of one type would compete for one VA number. */
    private String issueAndCharge(String debtor, String type, int amount) {
        api().invoiceType(type, "Type " + type, true);
        String id = api().issueSingle(debtor, type, amount, LocalDate.now(), LocalDate.now().plusDays(30)).path("id");
        api().openCharge(id);
        return id;
    }

    private String numberOf(String invoiceId) {
        return given().when().get("/api/invoices/{id}", invoiceId).then().statusCode(200).extract().path("invoiceNumber");
    }

    private float outstandingOf(String invoiceId) {
        return given().when().get("/api/invoices/{id}", invoiceId).then().statusCode(200).extract().path("outstanding");
    }

    private String statusOf(String invoiceId) {
        return given().when().get("/api/invoices/{id}", invoiceId).then().statusCode(200).extract().path("paymentStatus");
    }

    private CashApplication payment(String reference) {
        return cashApplications.findBySourceAndPaymentReference(PaymentSource.GATEWAY, reference).orElseThrow();
    }

    private BigDecimal held(String reference) {
        return tx.execute(s -> payment(reference).heldAmount());
    }

    private Charge chargeOf(String invoiceId) {
        return chargeRepository.findByInvoiceId(invoiceId).getFirst();
    }

    /** A payment of {@code amount} parked on a cancelled invoice of {@code debtor}; returns its row id. */
    private String parkOnCancelledInvoice(String debtor, String type, int amount, String reference) {
        String cancelled = issueAndCharge(debtor, type, amount);
        given().contentType("application/json").body(Map.of("reason", "ISSUED_IN_ERROR", "note", "test"))
                .when().post("/api/invoices/{id}/cancel", cancelled).then().statusCode(200);
        api().webhook(cancelled, "PAYMENT_RECEIVED", "PAID", amount, reference);
        assertThat(payment(reference).getStatus()).isEqualTo(CashApplicationStatus.UNAPPLIED);
        return payment(reference).getId();
    }

    private List<JsonPath> events(String debtor, String type) {
        return outbox.findByMessageKeyOrderByCreatedAtAsc(debtor).stream()
                .filter(e -> type.equals(e.getEventType()))
                .map(ContractEventOutbox::getPayload).map(JsonPath::from).toList();
    }

    @Test
    void paymentOnACancelledInvoice_isParkedWithTheReason_andTheChargeFollowsTheGateway() {
        debtor("uc-cancel");
        String old = issueAndCharge("uc-cancel", "uc-cancel-a", 400000);
        String replacement = issueAndCharge("uc-cancel", "uc-cancel-b", 450000);
        given().contentType("application/json")
                .body(Map.of("reason", "SUPERSEDED", "replacedBy", numberOf(replacement), "note", "wrong amount"))
                .when().post("/api/invoices/{id}/cancel", old).then().statusCode(200);

        // As the gateway stored it before events were numbered: no sequence, occurredAt, activeVaCount.
        String received = "{\"eventType\":\"PAYMENT_RECEIVED\",\"consumerReference\":\"" + old
                + "\",\"chargeStatus\":\"PAID\",\"paymentAmount\":400000,\"bankReference\":\"UC-CANCEL-1\"}";
        api().rawWebhook(received);

        CashApplication parked = payment("UC-CANCEL-1");
        assertThat(parked.getStatus()).isEqualTo(CashApplicationStatus.UNAPPLIED);
        assertThat(parked.getNote()).contains("is CANCELLED").contains("SUPERSEDED").contains(numberOf(replacement));
        assertThat(outstandingOf(old)).isEqualTo(400000.0F);
        assertThat(statusOf(old)).isEqualTo("CANCELLED");
        assertThat(chargeOf(old).getStatus()).isEqualTo(ChargeStatus.PAID);
        assertThat(chargeOf(old).getCumulativePaid()).isEqualByComparingTo("400000");
        assertThat(events("uc-cancel", "payment.received")).isEmpty();

        // The second event of the same payment finds the parked row and books nothing more.
        api().webhook(old, "CHARGE_PAID", "PAID", 400000, "UC-CANCEL-1");
        assertThat(cashApplications.findAllByPaymentReference("UC-CANCEL-1")).hasSize(1);
        assertThat(chargeOf(old).getCumulativePaid()).isEqualByComparingTo("400000");
        assertThat(held("UC-CANCEL-1")).isEqualByComparingTo("400000");
    }

    @Test
    void paymentOnAWrittenOffOrPaidInvoice_isParked_notRefused() {
        debtor("uc-state");
        String writtenOff = issueAndCharge("uc-state", "uc-state-a", 200000);
        api().writeOff(writtenOff);
        api().webhook(writtenOff, "PAYMENT_RECEIVED", "PAID", 200000, "UC-STATE-1");
        assertThat(payment("UC-STATE-1").getStatus()).isEqualTo(CashApplicationStatus.UNAPPLIED);
        assertThat(payment("UC-STATE-1").getNote()).contains("is WRITTEN_OFF");
        assertThat(statusOf(writtenOff)).isEqualTo("WRITTEN_OFF");

        String paid = issueAndCharge("uc-state", "uc-state-b", 300000);
        api().webhook(paid, "PAYMENT_RECEIVED", "PAID", 300000, "UC-STATE-2");
        api().webhook(paid, "PAYMENT_RECEIVED", "PAID", 300000, "UC-STATE-3");
        assertThat(payment("UC-STATE-2").getStatus()).isEqualTo(CashApplicationStatus.APPLIED);
        assertThat(payment("UC-STATE-3").getStatus()).isEqualTo(CashApplicationStatus.UNAPPLIED);
        assertThat(payment("UC-STATE-3").getNote()).contains("is PAID");
        assertThat(chargeOf(paid).getCumulativePaid()).isEqualByComparingTo("600000");
    }

    @Test
    void allocation_splitsOverInvoicesOfTheDebtor_andKeepsTheRemainderHeld() {
        debtor("uc-split");
        String id = parkOnCancelledInvoice("uc-split", "uc-split-x", 400000, "UC-SPLIT-1");
        String settled = issueAndCharge("uc-split", "uc-split-a", 300000);
        String reduced = issueAndCharge("uc-split", "uc-split-b", 500000);
        int repricesBefore = gatewayRepriceCount();

        unappliedCash.allocate(id, List.of(new Allocation(settled, new BigDecimal("300000")),
                new Allocation(reduced, new BigDecimal("60000"))), OPERATOR);

        assertThat(statusOf(settled)).isEqualTo("PAID");
        assertThat(outstandingOf(reduced)).isEqualTo(440000.0F);
        assertThat(payment("UC-SPLIT-1").getStatus()).isEqualTo(CashApplicationStatus.PARTIALLY_APPLIED);
        assertThat(held("UC-SPLIT-1")).isEqualByComparingTo("40000");
        // The reduced invoice's VA asks for what is left; the settled one is queued for cancellation.
        assertThat(gatewayRepriceCount()).isEqualTo(repricesBefore + 1);
        assertThat(new BigDecimal(lastRepriceAmount)).isEqualByComparingTo("440000");
        assertThat(chargeOf(reduced).getAmount()).isEqualByComparingTo("440000");

        // Upstream hears of one payment per invoice, each for its own share, on the VA it was paid on.
        List<JsonPath> received = events("uc-split", "payment.received");
        assertThat(received).hasSize(2);
        assertThat(received.get(0).getString("payload.invoiceNumber")).isEqualTo(numberOf(settled));
        assertThat(new BigDecimal(received.get(0).getString("payload.amount"))).isEqualByComparingTo("300000");
        assertThat(received.get(0).getString("payload.invoiceStatus")).isEqualTo("PAID");
        assertThat(received.get(0).getString("payload.reference")).isEqualTo("UC-SPLIT-1");
        assertThat(received.get(0).getString("payload.vaNumber")).isEqualTo(tx.execute(st -> payment("UC-SPLIT-1").getCharge().getVaNumber()));
        assertThat(new BigDecimal(received.get(1).getString("payload.amount"))).isEqualByComparingTo("60000");
        assertThat(received.get(1).getString("payload.invoiceStatus")).isEqualTo("PARTIALLY_PAID");

        List<AuditEvent> audit = auditEvents.findByEntityTypeAndEntityIdOrderByCreatedAtDesc("CashApplication", id);
        assertThat(audit.getFirst().getEventType()).isEqualTo("UNAPPLIED_CASH_ALLOCATED");
        assertThat(audit.getFirst().getDetail()).contains("by=" + OPERATOR)
                .contains(numberOf(settled) + "=300000").contains(numberOf(reduced) + "=60000");

        // More than what is still held is refused whole.
        assertThatThrownBy(() -> unappliedCash.allocate(id,
                List.of(new Allocation(reduced, new BigDecimal("40001"))), OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("only 40000");
        assertThat(outstandingOf(reduced)).isEqualTo(440000.0F);

        // The remainder goes back to the payer and the row is finished.
        unappliedCash.refund(id, "payer asked for the excess back", "TRF-UC-SPLIT", OPERATOR);
        CashApplication done = payment("UC-SPLIT-1");
        assertThat(done.getStatus()).isEqualTo(CashApplicationStatus.APPLIED);
        assertThat(done.getRefundedAmount()).isEqualByComparingTo("40000");
        assertThat(held("UC-SPLIT-1")).isEqualByComparingTo("0");
    }

    @Test
    void allocation_isRefusedForAnotherDebtorsInvoice_aSettledInvoice_andAnEmptyRequest() {
        debtor("uc-own");
        debtor("uc-other");
        String id = parkOnCancelledInvoice("uc-own", "uc-own-x", 250000, "UC-OWN-1");
        String foreign = issueAndCharge("uc-other", "uc-other-a", 250000);
        String settled = issueAndCharge("uc-own", "uc-own-a", 100000);
        api().webhook(settled, "PAYMENT_RECEIVED", "PAID", 100000, "UC-OWN-2");

        assertThatThrownBy(() -> unappliedCash.allocate(id,
                List.of(new Allocation(foreign, new BigDecimal("250000"))), OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("belongs to debtor uc-other");
        assertThatThrownBy(() -> unappliedCash.allocate(id,
                List.of(new Allocation(settled, new BigDecimal("1"))), OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("takes no payment");
        assertThatThrownBy(() -> unappliedCash.allocate(id, List.of(), OPERATOR))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> unappliedCash.allocate(id,
                List.of(new Allocation(foreign, new BigDecimal("250000"))), " "))
                .isInstanceOf(InvalidRequestException.class);

        assertThat(outstandingOf(foreign)).isEqualTo(250000.0F);
        assertThat(held("UC-OWN-1")).isEqualByComparingTo("250000");
        assertThat(events("uc-other", "payment.received")).isEmpty();
    }

    @Test
    void allocationToAPlan_landsOnTheEarliestUnpaidInstalments() {
        debtor("uc-plan");
        String id = parkOnCancelledInvoice("uc-plan", "uc-plan-x", 500000, "UC-PLAN-1");
        api().invoiceType("uc-plan-a", "Type uc-plan-a", true);
        String plan = api().issue("uc-plan", "uc-plan-a", LocalDate.now(), LocalDate.now().plusDays(90), "Plan",
                List.of(ApiClient.line("Item", 1, 900000)),
                List.of(ApiClient.installment(LocalDate.now().plusDays(30), 300000),
                        ApiClient.installment(LocalDate.now().plusDays(60), 300000),
                        ApiClient.installment(LocalDate.now().plusDays(90), 300000))).path("id");
        api().openCharge(plan);

        unappliedCash.allocate(id, List.of(new Allocation(plan, new BigDecimal("500000"))), OPERATOR);

        assertThat(outstandingOf(plan)).isEqualTo(400000.0F);
        List<BigDecimal> legs = tx.execute(s -> payment("UC-PLAN-1").getLines().stream()
                .sorted(java.util.Comparator.comparing(l -> l.getInstallment().getSequence()))
                .map(l -> l.getAllocatedAmount()).toList());
        assertThat(legs).hasSize(2);
        assertThat(legs.get(0)).isEqualByComparingTo("300000");
        assertThat(legs.get(1)).isEqualByComparingTo("200000");
        assertThat(payment("UC-PLAN-1").getStatus()).isEqualTo(CashApplicationStatus.APPLIED);
    }

    @Test
    void refund_takesTheWholePayment_outOfTheQueue() {
        debtor("uc-refund");
        String id = parkOnCancelledInvoice("uc-refund", "uc-refund-x", 150000, "UC-REFUND-1");
        String open = issueAndCharge("uc-refund", "uc-refund-a", 150000);

        assertThatThrownBy(() -> unappliedCash.refund(id, "returned", " ", OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("reference");
        assertThatThrownBy(() -> unappliedCash.refund(id, null, "TRF-1", OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("note");

        unappliedCash.refund(id, "paid a withdrawn bill", "TRF-UC-REFUND", OPERATOR);

        CashApplication refunded = payment("UC-REFUND-1");
        assertThat(refunded.getStatus()).isEqualTo(CashApplicationStatus.REFUNDED);
        assertThat(refunded.getRefundedAmount()).isEqualByComparingTo("150000");
        assertThat(refunded.getRefundReference()).isEqualTo("TRF-UC-REFUND");
        assertThat(refunded.getRefundedAt()).isNotNull();
        AuditEvent audit = auditEvents.findByEntityTypeAndEntityIdOrderByCreatedAtDesc("CashApplication", id).getFirst();
        assertThat(audit.getEventType()).isEqualTo("UNAPPLIED_CASH_REFUNDED");
        assertThat(audit.getDetail()).contains("by=" + OPERATOR).contains("TRF-UC-REFUND");

        assertThatThrownBy(() -> unappliedCash.allocate(id,
                List.of(new Allocation(open, new BigDecimal("150000"))), OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("holds no unapplied money");
        assertThat(outstandingOf(open)).isEqualTo(150000.0F);
    }

    @Test
    void paymentWithoutACharge_needsItsDebtorStated_beforeItCanBeAllocated() {
        debtor("uc-nocharge");
        String open = issueAndCharge("uc-nocharge", "uc-nocharge-a", 120000);
        api().webhook("no-such-reference-uc", "PAYMENT_RECEIVED", "PAID", 120000, "UC-NOCHARGE-1");
        String id = payment("UC-NOCHARGE-1").getId();

        assertThatThrownBy(() -> unappliedCash.allocate(id,
                List.of(new Allocation(open, new BigDecimal("120000"))), OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("assign the debtor first");
        assertThatThrownBy(() -> unappliedCash.assignDebtor(id, "uc-nocharge", "12AB", "test-escrow", "gateway record", OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("digits");
        assertThatThrownBy(() -> unappliedCash.assignDebtor(id, "uc-nocharge", "990011", "test-escrow", "", OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("note");

        unappliedCash.assignDebtor(id, "uc-nocharge", "990011", "test-escrow", "matched in the gateway by bank reference", OPERATOR);
        AuditEvent assigned = auditEvents.findByEntityTypeAndEntityIdOrderByCreatedAtDesc("CashApplication", id).getFirst();
        assertThat(assigned.getEventType()).isEqualTo("UNAPPLIED_CASH_DEBTOR_ASSIGNED");
        assertThat(assigned.getDetail()).contains("debtor=uc-nocharge").contains("by=" + OPERATOR);

        unappliedCash.allocate(id, List.of(new Allocation(open, new BigDecimal("120000"))), OPERATOR);

        assertThat(statusOf(open)).isEqualTo("PAID");
        JsonPath event = events("uc-nocharge", "payment.received").getFirst();
        assertThat(event.getString("payload.vaNumber")).isEqualTo("990011");
        assertThat(event.getString("payload.bank")).isEqualTo("test-escrow");
        assertThatThrownBy(() -> unappliedCash.assignDebtor(id, "uc-nocharge", "990011", "test-escrow", "again", OPERATOR))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void debtorOfAPaymentMadeOnAKnownVa_cannotBeReassigned() {
        debtor("uc-fixed");
        debtor("uc-fixed-other");
        String id = parkOnCancelledInvoice("uc-fixed", "uc-fixed-x", 90000, "UC-FIXED-1");

        assertThatThrownBy(() -> unappliedCash.assignDebtor(id, "uc-fixed-other", "990012", "test-escrow", "moved", OPERATOR))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("cannot be assigned");
    }

    @Test
    void bankReversal_afterAllocation_undoesEveryShare_andTellsUpstream() {
        debtor("uc-rev");
        String cancelled = issueAndCharge("uc-rev", "uc-rev-x", 400000);
        given().contentType("application/json").body(Map.of("reason", "ISSUED_IN_ERROR", "note", "test"))
                .when().post("/api/invoices/{id}/cancel", cancelled).then().statusCode(200);
        api().webhook(cancelled, "PAYMENT_RECEIVED", "PAID", 400000, "UC-REV-1");
        String id = payment("UC-REV-1").getId();
        String first = issueAndCharge("uc-rev", "uc-rev-a", 300000);
        String second = issueAndCharge("uc-rev", "uc-rev-b", 500000);
        unappliedCash.allocate(id, List.of(new Allocation(first, new BigDecimal("300000")),
                new Allocation(second, new BigDecimal("100000"))), OPERATOR);
        assertThat(chargeOf(second).getAmount()).isEqualByComparingTo("400000");

        api().rawWebhook("{\"eventType\":\"PAYMENT_REVERSED\",\"consumerReference\":\"" + cancelled
                + "\",\"chargeStatus\":\"ACTIVE\",\"paymentAmount\":400000,\"bankReference\":\"UC-REV-1\"}");

        assertThat(payment("UC-REV-1").getStatus()).isEqualTo(CashApplicationStatus.REVERSED);
        assertThat(outstandingOf(first)).isEqualTo(300000.0F);
        assertThat(outstandingOf(second)).isEqualTo(500000.0F);
        assertThat(chargeOf(cancelled).getCumulativePaid()).isEqualByComparingTo("0");
        // The invoice that was only reduced has its VA asking for the full figure again.
        assertThat(chargeOf(second).getAmount()).isEqualByComparingTo("500000");

        List<JsonPath> reversed = events("uc-rev", "payment.reversed");
        assertThat(reversed).hasSize(2);
        assertThat(reversed.get(0).getString("payload.invoiceNumber")).isEqualTo(numberOf(first));
        assertThat(new BigDecimal(reversed.get(0).getString("payload.amount"))).isEqualByComparingTo("300000");
        assertThat(new BigDecimal(reversed.get(1).getString("payload.amount"))).isEqualByComparingTo("100000");
    }

    @Test
    void bankReversal_ofAParkedPayment_takesItOffTheChargeMirror() {
        debtor("uc-revpark");
        String id = parkOnCancelledInvoice("uc-revpark", "uc-revpark-x", 70000, "UC-REVPARK-1");
        Charge charge = chargeRepository.findById(
                tx.execute(s -> cashApplications.findById(id).orElseThrow().getCharge().getId())).orElseThrow();
        assertThat(chargeRepository.findById(charge.getId()).orElseThrow().getCumulativePaid()).isEqualByComparingTo("70000");

        api().webhook(charge.getConsumerReference(), "PAYMENT_REVERSED", "ACTIVE", 70000, "UC-REVPARK-1");

        assertThat(payment("UC-REVPARK-1").getStatus()).isEqualTo(CashApplicationStatus.REVERSED);
        assertThat(chargeRepository.findById(charge.getId()).orElseThrow().getCumulativePaid()).isEqualByComparingTo("0");
        assertThatThrownBy(() -> unappliedCash.refund(id, "late", "TRF-LATE", OPERATOR))
                .isInstanceOf(InvalidRequestException.class);
    }
}
