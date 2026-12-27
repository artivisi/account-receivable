package com.artivisi.accountreceivable.ui;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** User management: create and enable/disable. Needs MANAGE_USERS. */
class OperatorUiTest extends PlaywrightTestBase {

    @BeforeEach
    void authenticate() {
        loginAsAdmin();
    }

    @Test
    void createOperator_thenToggleEnabled() {
        String username = "op" + unique();
        page.navigate(baseUrl() + "/admin/operators");
        page.click("#btn-new-operator");
        page.fill("#operator-username", username);
        page.fill("#operator-display-name", "Operator " + username);
        page.fill("#operator-email", username + "@example.test");
        page.fill("#operator-password", "rahasia-panjang-" + username);
        page.check("#perm-VIEW_RECEIVABLES");
        page.check("#perm-MANAGE_RECEIVABLES");
        page.click("#btn-create-operator");

        // Lands on the new user's page.
        assertThat(page.locator("#flash-msg")).containsText("berhasil dibuat");
        assertThat(page.locator("#page-title")).hasText(username);
        assertThat(page.locator("#operator-state")).hasText("AKTIF");
        assertThat(page.locator("#perm-MANAGE_RECEIVABLES")).isChecked();
        assertThat(page.locator("#perm-RECORD_PAYMENT")).not().isChecked();

        page.click("#btn-toggle-operator");
        assertThat(page.locator("#operator-state")).hasText("NONAKTIF");

        page.click("#link-back-to-operators");
        assertThat(page.locator("#operator-row-" + username)).containsText("NONAKTIF");
        assertThat(page.locator("#operator-permissions-" + username)).containsText("Kelola piutang");
    }
}
