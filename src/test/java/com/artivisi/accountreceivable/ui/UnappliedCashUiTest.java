package com.artivisi.accountreceivable.ui;

import com.artivisi.accountreceivable.entity.UserRole;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.Map;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Resolving a parked payment from the admin UI. The right to do it is separate from the role, so
 * the refusal is checked on the server with a valid CSRF token, as {@link ViewerUiTest} does.
 */
class UnappliedCashUiTest extends PlaywrightTestBase {

    @Autowired com.artivisi.accountreceivable.service.ChargeCancellationDispatcher cancellationDispatcher;

    /**
     * Cancelling and settling invoices queues charge cancellations. Sent here, so they are not left
     * for a later test that counts what its own dispatch sent.
     */
    @org.junit.jupiter.api.AfterEach
    void drainCancellations() {
        cancellationDispatcher.dispatchDue();
    }

    /** A payment parked on a cancelled invoice, plus one open invoice of the same debtor. */
    private record Parked(String debtor, String reference, String openInvoiceNumber) {
    }

    private Parked park(int amount, int openAmount) {
        String n = unique();
        String debtor = "DEB-UC-" + n;
        apiClient().debtor(debtor, "Debitur " + debtor, null, null, "ACTIVE");
        apiClient().invoiceType("UCX" + n, "Tipe UCX" + n, true);
        apiClient().invoiceType("UCA" + n, "Tipe UCA" + n, true);
        String cancelled = apiClient().issueSingle(debtor, "UCX" + n, amount, LocalDate.now(),
                LocalDate.now().plusDays(30)).path("id");
        apiClient().openCharge(cancelled);
        given().port(port).contentType("application/json").body(Map.of("reason", "ISSUED_IN_ERROR", "note", "test"))
                .post("/api/invoices/{id}/cancel", cancelled).then().statusCode(200);
        String reference = "BANK-UC-" + n;
        apiClient().webhook(cancelled, "PAYMENT_RECEIVED", "PAID", amount, reference);
        var open = apiClient().issueSingle(debtor, "UCA" + n, openAmount, LocalDate.now(), LocalDate.now().plusDays(30));
        apiClient().openCharge(open.path("id"));
        return new Parked(debtor, reference, open.path("invoiceNumber"));
    }

    private String createOperator() {
        String username = "kas" + unique();
        operatorService.create(username, "Operator " + username, UserRole.OPERATOR, "rahasia-" + username);
        return username;
    }

    private void openPayment(String reference) {
        page.navigate(baseUrl() + "/admin/cash-applications?status=UNAPPLIED");
        page.click("#cash-application-link-" + reference);
        assertThat(page.locator("#cash-reference")).hasText(reference);
    }

    @Test
    void operatorWithoutTheRight_seesThePayment_butCannotResolveIt() {
        Parked parked = park(400_000, 400_000);
        String username = createOperator();
        login(username, "rahasia-" + username);

        openPayment(parked.reference());
        assertThat(page.locator("#cash-status")).containsText("UNAPPLIED");
        assertThat(page.locator("#cash-note")).containsText("CANCELLED");
        assertThat(page.locator("#no-permission-note")).isVisible();
        assertThat(page.locator("#allocate-form")).hasCount(0);
        assertThat(page.locator("#refund-form")).hasCount(0);

        String token = page.locator("input[name=_csrf]").first().inputValue();
        String action = page.url() + "/refund";
        APIResponse refused = page.request().post(action, RequestOptions.create()
                .setForm(FormData.create().set("_csrf", token).set("note", "x").set("reference", "y"))
                .setMaxRedirects(0));
        assertThat(refused.status()).isEqualTo(403);
    }

    @Test
    void adminGrantsTheRight_thenTheOperatorAllocatesAndRefunds() {
        Parked parked = park(400_000, 300_000);
        String username = createOperator();

        // No role carries the right: the admin grants it to the operator by name.
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators");
        assertThat(page.locator("#resolve-cash-state-" + username)).hasText("TIDAK");
        page.click("#btn-toggle-resolve-cash-" + username);
        assertThat(page.locator("#resolve-cash-state-" + username)).hasText("BOLEH");
        context.clearCookies();

        login(username, "rahasia-" + username);
        openPayment(parked.reference());
        assertThat(page.locator("#cash-debtor")).containsText(parked.debtor());
        // The page says what the options are and that saving is final.
        assertThat(page.locator("#cash-guide-allocate")).containsText("Simpan Alokasi");
        assertThat(page.locator("#cash-guide-refund")).containsText("nomor bukti transfer");
        assertThat(page.locator("#cash-guide-final")).containsText("tidak dapat dibatalkan");
        assertThat(page.locator("#cash-guide-debtor")).hasCount(0);
        assertThat(page.locator("#payable-row-" + parked.openInvoiceNumber())).isVisible();

        // More than the invoice owes is refused and nothing moves.
        page.fill("#allocate-amount-" + parked.openInvoiceNumber(), "350000");
        page.click("#btn-allocate");
        assertThat(page.locator("#flash-error")).containsText("exceeds");
        assertThat(page.locator("#cash-status")).containsText("UNAPPLIED");

        page.fill("#allocate-amount-" + parked.openInvoiceNumber(), "300000");
        page.click("#btn-allocate");
        assertThat(page.locator("#flash-msg")).containsText("Alokasi tersimpan");
        assertThat(page.locator("#cash-status")).containsText("SEBAGIAN");
        assertThat(page.locator("#cash-line-0")).containsText(parked.openInvoiceNumber());
        assertThat(page.locator("#payable-empty")).isVisible();

        page.fill("#refund-reference", "TRF-" + parked.reference());
        page.fill("#refund-note", "kelebihan dikembalikan");
        page.click("#btn-refund");
        assertThat(page.locator("#flash-msg")).containsText("Pengembalian dana tercatat");
        assertThat(page.locator("#cash-status")).containsText("APPLIED");
        assertThat(page.locator("#cash-refund")).containsText("TRF-" + parked.reference());
        assertThat(page.locator("#refund-form")).hasCount(0);
        assertThat(page.locator("#cash-guide")).hasCount(0);
        assertThat(page.locator("#cash-done")).isVisible();
        assertThat(page.locator("#cash-history-table")).containsText("UNAPPLIED_CASH_REFUNDED");
        assertThat(page.locator("#cash-history-table")).containsText(username);
    }
}
