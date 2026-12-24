package com.artivisi.accountreceivable.ui;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** Invoice-type registry screens: create with GL template mapping, edit active flag. */
class InvoiceTypeUiTest extends PlaywrightTestBase {

    @org.springframework.beans.factory.annotation.Autowired
    com.artivisi.accountreceivable.service.ApiClientService apiClientService;

    @BeforeEach
    void authenticate() {
        loginAsAdmin();
    }

    @Test
    void createInvoiceType_throughForm() {
        String code = "TYP" + unique();
        page.navigate(baseUrl() + "/admin/invoice-types/new");
        page.fill("#type-code", code);
        page.fill("#type-name", "Tipe " + code);
        page.click("#btn-save-type");

        page.waitForURL("**/admin/invoice-types");
        assertThat(page.locator("#flash-msg")).containsText("berhasil dibuat");
        assertThat(page.locator("#type-row-" + code)).isVisible();
        assertThat(page.locator("#type-row-" + code)).containsText("AKTIF");
    }

    @Test
    void editInvoiceType_deactivate() {
        String code = "TYP" + unique();
        apiClient().invoiceType(code, "Untuk Dinonaktifkan", true);

        page.navigate(baseUrl() + "/admin/invoice-types");
        page.click("#edit-type-" + code);
        page.waitForURL("**/edit");
        // Uncheck 'active'.
        if (page.locator("#type-active").isChecked()) {
            page.locator("#type-active").uncheck();
        }
        page.click("#btn-save-type");

        page.waitForURL("**/admin/invoice-types");
        assertThat(page.locator("#type-row-" + code)).containsText("NONAKTIF");
    }

    @Test
    void theSourceApplication_isSetOnTheType_andShownOnItsInvoices() {
        String code = "TYP" + unique();
        String debtor = "DEB-SA-" + unique();
        String appName = "Aplikasi Akademik Uji " + code;
        apiClientService.create("akademik-" + code.toLowerCase(), appName);
        apiClient().invoiceType(code, "Tipe Bersumber", true);
        apiClient().debtor(debtor, "Debitur " + debtor, null, null, "ACTIVE");
        String invoiceId = apiClient().issueSingle(debtor, code, 100_000,
                java.time.LocalDate.now(), java.time.LocalDate.now().plusDays(30)).path("id");

        page.navigate(baseUrl() + "/admin/invoice-types");
        page.click("#edit-type-" + code);
        page.waitForURL("**/edit");
        page.selectOption("#type-source-app", new com.microsoft.playwright.options.SelectOption().setLabel(appName));
        page.click("#btn-save-type");

        page.waitForURL("**/admin/invoice-types");
        assertThat(page.locator("#type-source-app-" + code)).hasText(appName);
        // An invoice issued before the type was named shows it too: the source is read off the type.
        page.navigate(baseUrl() + "/admin/invoices/" + invoiceId);
        assertThat(page.locator("#invoice-source-app")).hasText(appName);
        assertThat(page.locator("#invoice-issuing-client")).hasText("Test Suite");
    }
}
