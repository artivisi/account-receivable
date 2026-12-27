package com.artivisi.accountreceivable.ui;

import com.artivisi.accountreceivable.entity.Permission;
import com.artivisi.accountreceivable.service.ApiClientService;
import com.artivisi.accountreceivable.support.Grants;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.EnumSet;
import java.util.Set;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Permissions are granted per user and each change in the admin UI belongs to one of them. Refusals
 * are checked on the server with a valid CSRF token, so a 403 can only come from the permission.
 */
class PermissionUiTest extends PlaywrightTestBase {

    @Autowired
    ApiClientService apiClientService;

    @Test
    void eachChangeBelongsToOnePermission() {
        loginAs(newUser(EnumSet.of(Permission.VIEW_RECEIVABLES, Permission.RECORD_PAYMENT), null), "/admin");
        page.navigate(baseUrl() + "/admin/invoices");
        assertThat(page.locator("#btn-new-invoice")).hasCount(0);
        assertThat(post("/admin/invoices/does-not-exist/payments").status()).isNotEqualTo(403);
        assertThat(post("/admin/anomalies/does-not-exist/book-payment").status()).isNotEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/write-off").status()).isEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/credit-notes").status()).isEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/due-date").status()).isEqualTo(403);
        assertThat(post("/admin/debtors").status()).isEqualTo(403);
        assertThat(post("/admin/cash-applications/does-not-exist/refund").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/invoices/new").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/operators").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/api-clients").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/developer").status()).isEqualTo(403);
        context.clearCookies();

        loginAs(newUser(EnumSet.of(Permission.VIEW_RECEIVABLES, Permission.CREDIT_AND_WRITE_OFF), null), "/admin");
        page.navigate(baseUrl() + "/admin/invoices");
        assertThat(post("/admin/invoices/does-not-exist/write-off").status()).isNotEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/credit-notes").status()).isNotEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/keep").status()).isNotEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/payments").status()).isEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/due-date").status()).isEqualTo(403);
        context.clearCookies();

        loginAs(newUser(EnumSet.of(Permission.VIEW_RECEIVABLES, Permission.MANAGE_RECEIVABLES), null), "/admin");
        page.navigate(baseUrl() + "/admin/invoices");
        assertThat(page.locator("#btn-new-invoice")).isVisible();
        assertThat(post("/admin/invoices/does-not-exist/due-date").status()).isNotEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/invoices/new").status()).isEqualTo(200);
        assertThat(post("/admin/invoices/does-not-exist/payments").status()).isEqualTo(403);
        assertThat(post("/admin/invoices/does-not-exist/write-off").status()).isEqualTo(403);
    }

    @Test
    void userManagerWithoutTheReceivables_startsOnTheUserList() {
        loginAs(newUser(EnumSet.of(Permission.MANAGE_USERS), null), "/admin/operators");
        assertThat(page.locator("#page-title")).hasText("Pengguna");
        assertThat(page.locator("#nav-operators")).isVisible();
        assertThat(page.locator("#nav-invoices")).hasCount(0);
        assertThat(page.locator("#nav-api-clients")).hasCount(0);
        assertThat(page.request().get(baseUrl() + "/admin").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/invoices").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/api-clients").status()).isEqualTo(403);
    }

    @Test
    void permissionsChangedOnTheUserPage_applyAtTheNextLogin() {
        String username = newUser(Grants.VIEW, null);
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators");
        page.click("#btn-edit-operator-" + username);

        // An action on the receivables pages needs the pages.
        page.uncheck("#perm-VIEW_RECEIVABLES");
        page.check("#perm-MANAGE_RECEIVABLES");
        page.click("#btn-save-permissions");
        assertThat(page.locator("#flash-error")).containsText("Hak Kelola piutang memerlukan hak Lihat data piutang");
        assertThat(page.locator("#perm-MANAGE_RECEIVABLES")).not().isChecked();

        page.uncheck("#perm-VIEW_RECEIVABLES");
        page.click("#btn-save-permissions");
        assertThat(page.locator("#flash-error")).containsText("Pilih minimal satu hak akses");
        assertThat(page.locator("#perm-VIEW_RECEIVABLES")).isChecked();

        page.check("#perm-MANAGE_RECEIVABLES");
        page.click("#btn-save-permissions");
        assertThat(page.locator("#flash-msg")).containsText("Hak akses sudah disimpan");
        assertThat(page.locator("#perm-MANAGE_RECEIVABLES")).isChecked();
        assertThat(jdbcTemplate.queryForObject("""
                select detail from audit_event where event_type = 'OPERATOR_PERMISSIONS_SET'
                order by created_at desc limit 1""", String.class))
                .isEqualTo("username=" + username + " permissions=[VIEW_RECEIVABLES, MANAGE_RECEIVABLES]");
        context.clearCookies();

        loginAs(username, "/admin");
        page.navigate(baseUrl() + "/admin/invoices");
        assertThat(page.locator("#btn-new-invoice")).isVisible();
        assertThat(page.locator("#nav-bulk-upload")).isVisible();
    }

    @Test
    void theLastUserManager_keepsTheRightAndStaysEnabled() {
        String adminId = jdbcTemplate.queryForObject("select id from app_user where username = ?", String.class,
                ADMIN_USER);
        jdbcTemplate.update("delete from app_user_permission where permission = 'MANAGE_USERS' and id_app_user <> ?",
                adminId);
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators/" + adminId);
        page.uncheck("#perm-MANAGE_USERS");
        page.click("#btn-save-permissions");
        assertThat(page.locator("#flash-error")).containsText("satu-satunya pengguna aktif dengan hak Kelola pengguna");
        assertThat(page.locator("#perm-MANAGE_USERS")).isChecked();
        page.click("#btn-toggle-operator");
        assertThat(page.locator("#flash-error")).containsText("satu-satunya pengguna aktif dengan hak Kelola pengguna");
        assertThat(page.locator("#operator-state")).hasText("AKTIF");

        // With a second holder, either of them can lose it.
        String second = newUser(EnumSet.of(Permission.MANAGE_USERS), null);
        page.navigate(baseUrl() + "/admin/operators");
        page.click("#btn-edit-operator-" + second);
        page.click("#btn-toggle-operator");
        assertThat(page.locator("#operator-state")).hasText("NONAKTIF");
    }

    @Test
    void credentialsBesideOtherPermissions_areReachedFromTheMenu() {
        String clientId = apiClientService.create("gabung-" + unique(), "Aplikasi Gabungan").client().getId();
        String username = newUser(EnumSet.of(Permission.VIEW_RECEIVABLES, Permission.API_CLIENT_CREDENTIALS), clientId);
        loginAs(username, "/admin");
        page.click("#nav-developer");
        page.waitForURL("**/developer");
        assertThat(page.locator("#developer-client-name")).hasText("Aplikasi Gabungan");
        page.click("#link-home");
        page.waitForURL("**/admin");
    }

    private String newUser(Set<Permission> permissions, String apiClientId) {
        String username = "hak" + unique();
        operatorService.create(username, "Pengguna " + username, username + "@example.test",
                "rahasia-panjang-" + username, permissions, apiClientId);
        return username;
    }

    private void loginAs(String username, String landingPath) {
        jdbcTemplate.update("update app_user set must_change_password = false where username = ?", username);
        page.navigate(baseUrl() + "/login");
        page.fill("#username", username);
        page.fill("#password", "rahasia-panjang-" + username);
        page.click("#btn-login");
        page.waitForURL("**" + landingPath);
    }

    private APIResponse post(String path) {
        String token = page.locator("input[name=_csrf]").first().inputValue();
        return page.request().post(baseUrl() + path, RequestOptions.create()
                .setForm(FormData.create().set("_csrf", token).set("reason", "test"))
                .setMaxRedirects(0));
    }
}
