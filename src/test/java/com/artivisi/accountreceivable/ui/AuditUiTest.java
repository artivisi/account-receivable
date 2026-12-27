package com.artivisi.accountreceivable.ui;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** The audit log records every state-changing action, with the channel it came through. */
class AuditUiTest extends PlaywrightTestBase {

    @org.springframework.beans.factory.annotation.Autowired
    com.artivisi.accountreceivable.contract.ContractCommandHandler commandHandler;

    private String debtor;
    private String type;
    private String invoiceId;

    @BeforeEach
    void setUp() {
        debtor = "DEB-" + unique();
        type = "TYP" + unique();
        apiClient().debtor(debtor, "Debitur " + debtor, debtor.toLowerCase() + "@example.com", "0811", "ACTIVE");
        apiClient().invoiceType(type, "Tipe " + type, true);
        invoiceId = apiClient().issueSingle(debtor, type, 1_000_000, LocalDate.now(), LocalDate.now().plusDays(30))
                .path("id");
        loginAsAdmin();
    }

    @Test
    void invoiceActions_recordedInAuditLog() {
        page.navigate(baseUrl() + "/admin/audit");
        assertThat(page.locator("#audit-table")).containsText("INVOICE_ISSUED");
    }

    @Test
    void eachChannel_isRecordedWithItsActor() throws Exception {
        // REST API: the client is the actor.
        assertThat(origin("INVOICE_ISSUED", invoiceId)).startsWith("API/test-suite-");

        // The gateway's webhook names nobody.
        apiClient().openCharge(invoiceId);
        apiClient().webhook(invoiceId, "PAYMENT_RECEIVED", "PAID", 1_000_000, "BANK-AUD-" + unique());
        assertThat(origin("PAYMENT_APPLIED", invoiceId)).isEqualTo("WEBHOOK/system");

        // A Kafka command: the producer the message names.
        String code = "26" + String.format("%08d", new java.util.Random().nextInt(100_000_000));
        String command = java.nio.file.Files.readString(
                java.nio.file.Path.of("contracts", "v2", "examples", "commands", "debtor.upserted", "valid.json"))
                .replace("2600000001", code);
        commandHandler.handle("debtor-command", command);
        String debtorId = jdbcTemplate.queryForObject("select id from debtor where code = ?", String.class, code);
        assertThat(origin("DEBTOR_CREATED", debtorId)).isEqualTo("KAFKA/aplikasi-akademik");

        // The admin UI: the logged-in user.
        String uiCode = "DEB-UI-" + unique();
        page.navigate(baseUrl() + "/admin/debtors/new");
        page.fill("#debtor-code", uiCode);
        page.fill("#debtor-name", "Debitur " + uiCode);
        page.click("#btn-save-debtor");
        page.waitForURL("**/admin/debtors**");
        String uiDebtorId = jdbcTemplate.queryForObject("select id from debtor where code = ?", String.class, uiCode);
        assertThat(origin("DEBTOR_CREATED", uiDebtorId)).isEqualTo("UI/" + ADMIN_USER);

        // The screen names the channel and filters by it.
        page.navigate(baseUrl() + "/admin/audit");
        page.fill("#audit-search", code);
        page.selectOption("#audit-channel", "KAFKA");
        page.click("#btn-search");
        assertThat(page.locator("#audit-table tbody tr")).hasCount(1);
        assertThat(page.locator("#audit-table tbody tr")).containsText("Kafka");
        assertThat(page.locator("#audit-table tbody tr")).containsText("aplikasi-akademik");
        page.selectOption("#audit-channel", "WEBHOOK");
        page.click("#btn-search");
        assertThat(page.locator("#audit-empty")).isVisible();
    }

    private String origin(String eventType, String entityId) {
        return jdbcTemplate.queryForObject(
                "select channel || '/' || actor from audit_event where event_type = ? and entity_id = ?",
                String.class, eventType, entityId);
    }
}
