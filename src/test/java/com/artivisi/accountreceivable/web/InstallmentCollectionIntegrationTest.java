package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.AbstractIntegrationTest;
import com.artivisi.accountreceivable.entity.ChargeStatus;
import com.artivisi.accountreceivable.repository.ChargeRepository;
import com.artivisi.accountreceivable.service.InstallmentRepricer;
import com.artivisi.accountreceivable.support.ApiClient;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

/**
 * An instalment plan is collected on ONE CLOSED charge, on one VA number, whose amount is what the
 * plan is worth today. These tests pin the three things that make that work: the amount-due rule,
 * reopening on the same number after a leg is paid, and repricing when a leg falls due unpaid or
 * the plan is amended.
 */
class InstallmentCollectionIntegrationTest extends AbstractIntegrationTest {

    @Autowired ChargeRepository chargeRepository;
    @Autowired InstallmentRepricer repricer;
    @Autowired com.artivisi.accountreceivable.service.CollectionService collectionService;
    private ApiClient api;

    @BeforeEach
    void client() {
        api = new ApiClient(port, GATEWAY_CLIENT_SECRET);
    }

    private String seedPlan(String debtor, LocalDate... dueDates) {
        api.debtor(debtor, "Debtor " + debtor, null, null, "ACTIVE");
        api.invoiceType(debtor + "-type", "Type", true);
        int per = 6_000_000 / dueDates.length;
        List<Map<String, Object>> legs = new java.util.ArrayList<>();
        for (LocalDate d : dueDates) legs.add(ApiClient.installment(d, per));
        Response issued = api.issue(debtor, debtor + "-type", LocalDate.now(), dueDates[dueDates.length - 1],
                "Plan", List.of(ApiClient.line("Course", 1, 6_000_000)), legs);
        return issued.path("id");
    }

    private void payLive(String invoiceId, String reference, int amount) {
        String liveRef = chargeRepository.findByInvoiceId(invoiceId).stream()
                .filter(c -> c.getStatus() == ChargeStatus.ACTIVE).findFirst().orElseThrow().getConsumerReference();
        settleGatewayCharge(liveRef);
        api.webhook(liveRef, "CHARGE_PAID", "PAID", amount, reference);
    }

    private com.artivisi.accountreceivable.entity.Charge live(String invoiceId) {
        return chargeRepository.findByInvoiceId(invoiceId).stream()
                .filter(c -> c.getStatus() == ChargeStatus.ACTIVE).findFirst().orElse(null);
    }

    @Test
    void planCharge_walksTheVaThroughEveryLeg_thenStops() {
        String invoiceId = seedPlan("plan-walk", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40),
                LocalDate.now().plusDays(70));
        api.openCharge(invoiceId).then().body("amount", equalTo(2_000_000.0F));

        payLive(invoiceId, "WALK-1", 2_000_000);
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("2000000");
        assertThat(live(invoiceId).getConsumerReference()).isEqualTo(invoiceId + "#2");

        payLive(invoiceId, "WALK-2", 2_000_000);
        assertThat(live(invoiceId).getConsumerReference()).isEqualTo(invoiceId + "#3");

        payLive(invoiceId, "WALK-3", 2_000_000);
        // Nothing left to collect: no live charge, and every generation settled on the same number.
        assertThat(live(invoiceId)).isNull();
        var all = chargeRepository.findByInvoiceId(invoiceId);
        assertThat(all).hasSize(3).allMatch(c -> c.getStatus() == ChargeStatus.PAID);
        assertThat(all.stream().map(c -> c.getVaNumber()).distinct()).hasSize(1);
        given().when().get("/api/invoices/{id}", invoiceId).then()
                .body("paymentStatus", equalTo("PAID")).body("outstanding", equalTo(0.0F));
    }

    /**
     * A paid leg rolls the VA over to the next generation, so a reversal of that payment always
     * finds the number gone: the gateway reports the old charge ACTIVE with no VA. The successor is
     * the same plan's own charge, so nothing is queued and no third charge is opened — the dead
     * generation is retired and the live one keeps asking for what the plan is worth today.
     */
    @Test
    void reversingAPaidLeg_afterTheVaRolledOver_leavesTheSuccessorCollecting() {
        String invoiceId = seedPlan("plan-rev", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40),
                LocalDate.now().plusDays(70));
        api.openCharge(invoiceId);
        payLive(invoiceId, "PLANREV-1", 2_000_000);
        assertThat(live(invoiceId).getConsumerReference()).isEqualTo(invoiceId + "#2");
        resetGatewayCancelStub();

        api.rawWebhook("{\"eventType\":\"PAYMENT_REVERSED\",\"consumerReference\":\"" + invoiceId
                + "\",\"sequence\":3,\"chargeStatus\":\"ACTIVE\",\"activeVaCount\":0"
                + ",\"paymentAmount\":2000000,\"bankReference\":\"PLANREV-1\"}");

        given().when().get("/api/invoices/{id}", invoiceId).then()
                .body("outstanding", equalTo(6_000_000.0F));
        var all = chargeRepository.findByInvoiceId(invoiceId);
        assertThat(all).hasSize(2);
        var retired = all.stream().filter(c -> c.getConsumerReference().equals(invoiceId)).findFirst().orElseThrow();
        assertThat(retired.getStatus()).isEqualTo(ChargeStatus.CANCELLED);
        assertThat(retired.getSupersededAt()).as("not queued: its successor is the same plan").isNull();
        assertThat(gatewayCancelCount()).isEqualTo(1);
        // Leg 1 is owed again and is the earliest unpaid leg: the live charge asks for it.
        assertThat(live(invoiceId).getConsumerReference()).isEqualTo(invoiceId + "#2");
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("2000000");
    }

    @Test
    void anOverdueLeg_bringsTheNextLegForward_atOnce() {
        // Leg 1 overdue, leg 2 not yet due: the VA asks for 1+2 now, not from leg 2's own date.
        String invoiceId = seedPlan("plan-roll", LocalDate.now().minusDays(20), LocalDate.now().plusDays(10),
                LocalDate.now().plusDays(40));
        api.openCharge(invoiceId).then().body("amount", equalTo(4_000_000.0F));

        // Time passes: leg 2 lapses too. Moving its date is how a test makes that happen; leg 3 then
        // rides with both, and the live charge is repriced to the full remainder.
        int repricesBefore = gatewayRepriceCount();
        String secondLegId = given().when().get("/api/invoices/{id}", invoiceId).then().extract().path("installments[1].id");
        given().contentType("application/json").body(Map.of("dueDate", LocalDate.now().minusDays(1).toString()))
                .when().post("/api/installments/{id}/due-date", secondLegId).then().statusCode(204);
        assertThat(gatewayRepriceCount()).isEqualTo(repricesBefore + 1);
        assertThat(lastRepriceAmount).isEqualTo("6000000.00");
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("6000000");

        // The sync is idempotent: nothing moved, nothing repriced.
        repricer.sweep();
        assertThat(gatewayRepriceCount()).isEqualTo(repricesBefore + 1);
    }

    @Test
    void amendPlan_replacesTheUnpaidLegs_andRepricesTheCharge() {
        String invoiceId = seedPlan("plan-amend", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40),
                LocalDate.now().plusDays(70));
        api.openCharge(invoiceId);
        payLive(invoiceId, "AMEND-1", 2_000_000);

        int repricesBefore = gatewayRepriceCount();
        int extendsBefore = gatewayExtendCount();
        api.amendPlan(invoiceId, List.of(
                        ApiClient.installment(LocalDate.now().plusDays(40), 1_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(70), 1_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(100), 1_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(130), 1_000_000)),
                "Permohonan disetujui, sisa dibagi empat")
                .then().statusCode(200)
                .body("installments.size()", equalTo(5))
                .body("installments[0].paymentStatus", equalTo("PAID"))
                .body("installments[4].sequence", equalTo(5))
                .body("dueDate", equalTo(LocalDate.now().plusDays(130).toString()))
                .body("outstanding", equalTo(4_000_000.0F));

        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("1000000");
        assertThat(gatewayRepriceCount()).isEqualTo(repricesBefore + 1);
        assertThat(gatewayExtendCount()).as("the plan's deadline moved with its last leg").isEqualTo(extendsBefore + 1);
    }

    @Test
    void amendPlan_isHowAPlanIsSettledEarly() {
        String invoiceId = seedPlan("plan-early", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40),
                LocalDate.now().plusDays(70));
        api.openCharge(invoiceId);
        api.amendPlan(invoiceId, List.of(ApiClient.installment(LocalDate.now(), 6_000_000)), "Pelunasan dipercepat")
                .then().statusCode(200);
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("6000000");
        payLive(invoiceId, "EARLY-1", 6_000_000);
        given().when().get("/api/invoices/{id}", invoiceId).then().body("paymentStatus", equalTo("PAID"));
    }

    @Test
    void amendPlan_keepsWhatAPartPaidLegReceived_andReplacesOnlyItsRemainder() {
        LocalDate first = LocalDate.now().plusDays(10);
        String invoiceId = seedPlan("plan-hardship", first, LocalDate.now().plusDays(40), LocalDate.now().plusDays(70));
        api.openCharge(invoiceId);
        String firstLegId = given().when().get("/api/invoices/{id}", invoiceId).then().extract().path("installments[0].id");
        // A family in hardship pays what it can at the cashier; the upstream app approves a new
        // schedule for the rest.
        given().contentType("application/json").body(Map.of("amount", 500_000))
                .when().post("/api/installments/{id}/payments", firstLegId).then().statusCode(200)
                .body("installments[0].paymentStatus", equalTo("PARTIALLY_PAID"));

        api.amendPlan(invoiceId, List.of(
                        ApiClient.installment(LocalDate.now().plusDays(40), 1_500_000),
                        ApiClient.installment(LocalDate.now().plusDays(100), 4_000_000)),
                "Keringanan disetujui")
                .then().statusCode(200)
                .body("installments.size()", equalTo(3))
                .body("installments[0].id", equalTo(firstLegId))
                .body("installments[0].sequence", equalTo(1))
                .body("installments[0].amount", equalTo(500_000.0F))
                .body("installments[0].paymentStatus", equalTo("PAID"))
                .body("installments[0].dueDate", equalTo(first.toString()))
                .body("installments[1].sequence", equalTo(2))
                .body("installments[2].sequence", equalTo(3))
                .body("outstanding", equalTo(5_500_000.0F));

        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("1500000");
    }

    @Test
    void amendPlan_afterACreditSettledTheLastLeg_numbersTheNewLegsAfterIt() {
        // A credit note settles a plan from its END, so the paid leg is not a prefix: the new legs
        // must not reuse its sequence.
        String invoiceId = seedPlan("plan-credit", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40),
                LocalDate.now().plusDays(70));
        api.creditNote(invoiceId, 2_500_000, "DISCOUNT", "Potongan sebagian");

        api.amendPlan(invoiceId, List.of(
                        ApiClient.installment(LocalDate.now().plusDays(20), 1_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(50), 1_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(80), 1_500_000)),
                "Jadwal ulang setelah potongan")
                .then().statusCode(200)
                // The credit walked back from the end: leg 3 fully, then 500.000 of leg 2. Leg 2 is
                // split, so both survive as paid legs and the three new legs follow them.
                .body("installments.size()", equalTo(5))
                .body("installments.findAll { it.paymentStatus == 'PAID' }.amount.sort()",
                        equalTo(List.of(500_000.0F, 2_000_000.0F)))
                .body("installments.findAll { it.paymentStatus == 'PARTIALLY_PAID' }.size()", equalTo(0))
                .body("installments.sequence.sort()", equalTo(List.of(1, 2, 3, 4, 5)))
                .body("outstanding", equalTo(3_500_000.0F));
    }

    @Test
    void aLegDueToday_isNotYetOverdue() {
        // The due date is inclusive: on it the VA still answers leg 1 alone.
        String invoiceId = seedPlan("plan-today", LocalDate.now(), LocalDate.now().plusDays(30));
        api.openCharge(invoiceId).then().body("amount", equalTo(3_000_000.0F));
    }

    @Test
    void amendPlan_keepsAnOverdueLegOnItsDate_andTheNextLegRidesWithIt() {
        // Two legs overdue, so the VA asks for all three. The rest is rescheduled: the older leg
        // keeps the date it fell due — aging must still see it as late — so the next leg still
        // rides with it. Clearing an overdue leg alone is no longer possible on the VA.
        LocalDate older = LocalDate.now().minusDays(20);
        String invoiceId = seedPlan("plan-relief", older, LocalDate.now().minusDays(5), LocalDate.now().plusDays(40));
        api.openCharge(invoiceId).then().body("amount", equalTo(6_000_000.0F));

        api.amendPlan(invoiceId, List.of(
                        ApiClient.installment(older, 2_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(30), 2_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(60), 2_000_000)),
                "Keringanan disetujui: termin lama dahulu")
                .then().statusCode(200)
                .body("installments[0].dueDate", equalTo(older.toString()))
                .body("dueDate", equalTo(LocalDate.now().plusDays(60).toString()))
                .body("outstanding", equalTo(6_000_000.0F));
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("4000000");

        payLive(invoiceId, "RELIEF-1", 4_000_000);
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("2000000");
    }

    @Test
    void amendPlan_appendsAMonthBehindArrears_withoutMovingThem() {
        // Monthly billing: one month unpaid and overdue, the next one is added to the same invoice.
        // amended raises the total, then the plan gives the new month its own date while the arrears
        // stay where they fell due.
        LocalDate overdue = LocalDate.now().minusDays(10);
        String invoiceId = seedPlan("plan-append", overdue);
        api.openCharge(invoiceId).then().body("amount", equalTo(6_000_000.0F));

        collectionService.amendAmount(invoiceId, new java.math.BigDecimal("8000000"), "Bulan berikutnya", null);
        api.amendPlan(invoiceId, List.of(
                        ApiClient.installment(overdue, 6_000_000),
                        ApiClient.installment(LocalDate.now().plusDays(20), 2_000_000)),
                "Bulan berikutnya")
                .then().statusCode(200)
                .body("installments[0].dueDate", equalTo(overdue.toString()))
                .body("installments[1].dueDate", equalTo(LocalDate.now().plusDays(20).toString()));
        // The overdue month brings the new one forward with it.
        assertThat(live(invoiceId).getAmount()).isEqualByComparingTo("8000000");
    }

    @Test
    void amendPlan_refusesAPlanWhollyInThePast() {
        // The VA expires with the last leg, so such a plan would be unpayable the moment it lands.
        String invoiceId = seedPlan("plan-past", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40));
        api.amendPlan(invoiceId, List.of(
                        ApiClient.installment(LocalDate.now().minusDays(10), 3_000_000),
                        ApiClient.installment(LocalDate.now().minusDays(1), 3_000_000)),
                "salah")
                .then().statusCode(400);
    }

    @Test
    void amendPlan_refusesLegsThatDoNotSumToTheOutstanding() {
        String invoiceId = seedPlan("plan-sum", LocalDate.now().plusDays(10), LocalDate.now().plusDays(40));
        api.amendPlan(invoiceId, List.of(ApiClient.installment(LocalDate.now().plusDays(40), 1_000_000)), "salah")
                .then().statusCode(400);
    }

    @Test
    void issue_refusesAPlanWhoseLastLegDiffersFromTheInvoiceDueDate() {
        api.debtor("plan-due", "Debtor", null, null, "ACTIVE");
        api.invoiceType("plan-due-type", "Type", true);
        given().contentType("application/json").body(Map.of(
                        "debtorCode", "plan-due", "invoiceTypeCode", "plan-due-type",
                        "issueDate", LocalDate.now().toString(),
                        "dueDate", LocalDate.now().plusDays(90).toString(),
                        "lines", List.of(ApiClient.line("Course", 1, 2_000_000)),
                        "installments", List.of(
                                ApiClient.installment(LocalDate.now().plusDays(10), 1_000_000),
                                ApiClient.installment(LocalDate.now().plusDays(40), 1_000_000))))
                .when().post("/api/invoices").then().statusCode(400);
    }
}
