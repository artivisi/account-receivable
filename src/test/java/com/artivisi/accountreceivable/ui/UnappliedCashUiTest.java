package com.artivisi.accountreceivable.ui;

import com.artivisi.accountreceivable.support.Grants;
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
 * Resolving a parked payment from the admin UI. The right to do it is separate from every other permission, so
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
        operatorService.create(username, "Operator " + username, username + "@example.test",
                "rahasia-" + username, Grants.STAFF, null);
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
        assertThat(page.locator("#cash-status")).containsText("BELUM DIALOKASIKAN");
        assertThat(page.locator("#cash-note")).containsText("CANCELLED");
        // The reason is taken apart, not left as one line of system text.
        assertThat(page.locator("#origin-cause")).hasText("Faktur yang dibayar sudah dibatalkan.");
        assertThat(page.locator("#origin-invoice-state")).containsText("CANCELLED");
        assertThat(page.locator("#origin-cancel-reason")).hasText("ISSUED_IN_ERROR");
        assertThat(page.locator("#origin-cancel-note")).hasText("test");
        assertThat(page.locator("#origin-charge")).containsText("PAID");
        // An account without the right is told so where the actions are described, and gets no
        // link to forms it is not shown.
        assertThat(page.locator("#no-permission-note")).isVisible();
        assertThat(page.locator("#link-to-allocate")).hasCount(0);
        assertThat(page.locator("#link-grant-right")).hasCount(0);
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
    void adminWithoutTheRight_isPointedToWhereItIsGranted_andSeesTheReplacementInvoice() {
        String n = unique();
        String debtor = "DEB-UCR-" + n;
        apiClient().debtor(debtor, "Debitur " + debtor, null, null, "ACTIVE");
        apiClient().invoiceType("UCRX" + n, "Tipe UCRX" + n, true);
        apiClient().invoiceType("UCRA" + n, "Tipe UCRA" + n, true);
        String old = apiClient().issueSingle(debtor, "UCRX" + n, 400_000, LocalDate.now(),
                LocalDate.now().plusDays(30)).path("id");
        apiClient().openCharge(old);
        var replacement = apiClient().issueSingle(debtor, "UCRA" + n, 450_000, LocalDate.now(), LocalDate.now().plusDays(30));
        String replacementNumber = replacement.path("invoiceNumber");
        given().port(port).contentType("application/json")
                .body(Map.of("reason", "SUPERSEDED", "replacedBy", replacementNumber, "note", "nominal salah"))
                .post("/api/invoices/{id}/cancel", old).then().statusCode(200);
        String reference = "BANK-UCR-" + n;
        apiClient().webhook(old, "PAYMENT_RECEIVED", "PAID", 400_000, reference);

        loginAsAdmin();
        openPayment(reference);
        assertThat(page.locator("#origin-cancel-reason")).hasText("SUPERSEDED");
        assertThat(page.locator("#origin-replacement")).containsText(replacementNumber);
        assertThat(page.locator("#origin-replacement")).containsText("OPEN");
        assertThat(page.locator("#origin-cancel-note")).hasText("nominal salah");
        assertThat(page.locator("#no-permission-note")).isVisible();
        assertThat(page.locator("#refund-form")).hasCount(0);
        page.click("#link-grant-right");
        page.waitForURL("**/admin/operators");
    }

    @Test
    void adminGrantsTheRight_thenTheOperatorAllocatesAndRefunds() {
        Parked parked = park(400_000, 300_000);
        String username = createOperator();

        // The right is granted to the user by name, on that user's page.
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators");
        assertThat(page.locator("#operator-permissions-" + username)).not().containsText("Selesaikan pembayaran tertahan");
        page.click("#btn-edit-operator-" + username);
        assertThat(page.locator("#perm-RESOLVE_UNAPPLIED_CASH")).not().isChecked();
        page.check("#perm-RESOLVE_UNAPPLIED_CASH");
        page.click("#btn-save-permissions");
        assertThat(page.locator("#flash-msg")).containsText("Hak akses sudah disimpan");
        assertThat(page.locator("#perm-RESOLVE_UNAPPLIED_CASH")).isChecked();
        context.clearCookies();

        login(username, "rahasia-" + username);
        openPayment(parked.reference());
        assertThat(page.locator("#cash-debtor")).containsText(parked.debtor());
        // The page says what the options are and that saving is final.
        assertThat(page.locator("#cash-guide-allocate")).containsText("Simpan Alokasi");
        assertThat(page.locator("#cash-guide-refund")).containsText("nomor bukti transfer");
        assertThat(page.locator("#cash-guide-final")).containsText("tidak dapat dibatalkan");
        assertThat(page.locator("#cash-guide-debtor")).hasCount(0);
        assertThat(page.locator("#no-permission-note")).hasCount(0);
        page.click("#link-to-refund");
        assertThat(page.locator("#refund-section")).isInViewport();
        page.click("#link-to-allocate");
        assertThat(page.locator("#allocate-section")).isInViewport();
        assertThat(page.locator("#payable-row-" + parked.openInvoiceNumber())).isVisible();

        // More than the invoice owes is refused and nothing moves.
        page.fill("#allocate-amount-" + parked.openInvoiceNumber(), "350000");
        page.click("#btn-allocate");
        assertThat(page.locator("#flash-error")).containsText("exceeds");
        assertThat(page.locator("#cash-status")).containsText("BELUM DIALOKASIKAN");

        page.fill("#allocate-amount-" + parked.openInvoiceNumber(), "300000");
        page.click("#btn-allocate");
        assertThat(page.locator("#flash-msg")).containsText("Alokasi sudah disimpan");
        assertThat(page.locator("#cash-status")).containsText("SEBAGIAN");
        assertThat(page.locator("#cash-line-0")).containsText(parked.openInvoiceNumber());
        assertThat(page.locator("#payable-empty")).isVisible();

        page.fill("#refund-reference", "TRF-" + parked.reference());
        page.fill("#refund-note", "kelebihan dikembalikan");
        page.click("#btn-refund");
        assertThat(page.locator("#flash-msg")).containsText("Pengembalian dana sudah dicatat");
        assertThat(page.locator("#cash-status")).containsText("TERALOKASI");
        assertThat(page.locator("#cash-refund")).containsText("TRF-" + parked.reference());
        assertThat(page.locator("#refund-form")).hasCount(0);
        assertThat(page.locator("#cash-guide")).hasCount(0);
        assertThat(page.locator("#cash-done")).isVisible();
        assertThat(page.locator("#cash-history-table")).containsText("UNAPPLIED_CASH_REFUNDED");
        assertThat(page.locator("#cash-history-table")).containsText(username);
    }
}
