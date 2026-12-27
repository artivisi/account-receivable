package com.artivisi.accountreceivable.ui;

import com.artivisi.accountreceivable.support.Grants;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.service.ApiClientService;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A DEVELOPER account: bound to one API client, lands on its own page, replaces that client's
 * secret, and reaches nothing else.
 */
class DeveloperUiTest extends PlaywrightTestBase {

    @Autowired
    ApiClientService apiClientService;

    @Test
    void adminCreatesDeveloper_whoRotatesTheSecretOfTheirOwnClient() {
        String code = "akademik-" + unique();
        ApiClientService.Credentials original = apiClientService.create(code, "Aplikasi Akademik " + code);
        String username = "dev" + unique();

        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators/new");
        page.fill("#operator-username", username);
        page.fill("#operator-display-name", "Developer " + username);
        page.check("#perm-API_CLIENT_CREDENTIALS");
        page.fill("#operator-email", username + "@example.test");
        page.selectOption("#operator-api-client", original.client().getId());
        page.fill("#operator-password", "rahasia-panjang-" + username);
        page.click("#btn-create-operator");
        assertThat(page.locator("#flash-msg")).containsText("berhasil dibuat");
        page.click("#link-back-to-operators");
        assertThat(page.locator("#operator-client-" + username)).hasText("Aplikasi Akademik " + code);
        context.clearCookies();

        loginAsDeveloper(username, "rahasia-panjang-" + username);
        assertThat(page.locator("#page-title")).hasText("Kredensial API");
        assertThat(page.locator("#current-user")).hasText(username);
        assertThat(page.locator("#developer-client-name")).hasText("Aplikasi Akademik " + code);
        assertThat(page.locator("#developer-client-code")).hasText(code);
        assertThat(page.locator("#developer-client-id")).hasText(original.client().getClientId());
        assertThat(page.locator("#developer-client-state")).hasText("AKTIF");
        assertThat(page.locator("#issued-credentials")).hasCount(0);

        page.onDialog(dialog -> dialog.accept());
        page.click("#btn-rotate-secret");
        page.waitForURL("**/developer");
        assertThat(page.locator("#issued-client-id")).hasText(original.client().getClientId());
        String secret = page.locator("#issued-secret").textContent();

        assertThat(tokenStatus(original.client().getClientId(), secret)).isEqualTo(200);
        assertThat(tokenStatus(original.client().getClientId(), original.secret())).isEqualTo(401);

        // Shown once.
        page.reload();
        assertThat(page.locator("#issued-credentials")).hasCount(0);

        assertThat(jdbcTemplate.queryForObject("select actor from audit_event where event_type = 'API_CLIENT_SECRET_ROTATED'"
                + " and entity_id = ?", String.class, original.client().getId())).isEqualTo(username);
    }

    @Test
    void developerReachesNothingElse() {
        ApiClientService.Credentials own = apiClientService.create("own-" + unique(), "Aplikasi Sendiri");
        ApiClientService.Credentials other = apiClientService.create("other-" + unique(), "Aplikasi Lain");
        String username = newDeveloper(own);
        loginAsDeveloper(username, "rahasia-panjang-" + username);

        assertThat(page.request().get(baseUrl() + "/admin").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/invoices").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/api-clients").status()).isEqualTo(403);
        assertThat(page.request().get(baseUrl() + "/admin/operators").status()).isEqualTo(403);
        assertThat(post("/admin/api-clients/" + other.client().getId() + "/rotate-secret").status()).isEqualTo(403);
        assertThat(post("/admin/api-clients/" + own.client().getId() + "/enabled").status()).isEqualTo(403);
        // The session is no API credential either.
        assertThat(page.request().get(baseUrl() + "/api/debtors").status()).isEqualTo(401);

        assertThat(tokenStatus(other.client().getClientId(), other.secret())).isEqualTo(200);
    }

    @Test
    void developerSeesThatTheClientIsDisabled() {
        ApiClientService.Credentials own = apiClientService.create("off-" + unique(), "Aplikasi Nonaktif");
        String username = newDeveloper(own);
        apiClientService.setEnabled(own.client().getId(), false);
        loginAsDeveloper(username, "rahasia-panjang-" + username);
        assertThat(page.locator("#developer-client-state")).hasText("NONAKTIF");
        assertThat(page.locator("#developer-client-disabled")).isVisible();
    }

    @Test
    void forcedPasswordChange_endsOnTheDeveloperPage() {
        ApiClientService.Credentials own = apiClientService.create("first-" + unique(), "Aplikasi Baru");
        String username = newDeveloper(own);
        page.navigate(baseUrl() + "/login");
        page.fill("#username", username);
        page.fill("#password", "rahasia-panjang-" + username);
        page.click("#btn-login");
        page.waitForURL("**/change-password");
        page.fill("#currentPassword", "rahasia-panjang-" + username);
        page.fill("#newPassword", "kata-sandi-baru-" + username);
        page.fill("#confirmPassword", "kata-sandi-baru-" + username);
        page.click("#btn-change-password");
        page.waitForURL("**/developer");
        assertThat(page.locator("#page-title")).hasText("Kredensial API");
    }

    @Test
    void otherRolesDoNotOpenTheDeveloperPage() {
        loginAsAdmin();
        assertThat(page.request().get(baseUrl() + "/developer").status()).isEqualTo(403);
        assertThat(post("/developer/rotate-secret").status()).isEqualTo(403);
    }

    @Test
    void developerNeedsAClient_andOnlyADeveloperHasOne() {
        ApiClientService.Credentials client = apiClientService.create("rule-" + unique(), "Aplikasi Aturan");
        assertThatThrownBy(() -> operatorService.create("nodev" + unique(), "Tanpa Klien",
                "nodev" + unique() + "@example.test", "rahasia-panjang-nodev", Grants.CLIENT_CREDENTIALS, null))
                .isInstanceOf(InvalidRequestException.class);

        String username = "op" + unique();
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators/new");
        page.fill("#operator-username", username);
        page.fill("#operator-display-name", "Operator " + username);
        page.check("#perm-VIEW_RECEIVABLES");
        page.fill("#operator-email", username + "@example.test");
        page.selectOption("#operator-api-client", client.client().getId());
        page.fill("#operator-password", "rahasia-panjang-" + username);
        page.click("#btn-create-operator");
        page.waitForURL("**/admin/operators/new");
        assertThat(page.locator("#flash-error")).containsText("Klien API hanya untuk hak Kredensial klien API");

        page.fill("#operator-username", username);
        page.fill("#operator-display-name", "Developer " + username);
        page.check("#perm-API_CLIENT_CREDENTIALS");
        page.fill("#operator-email", username + "@example.test");
        page.fill("#operator-password", "rahasia-panjang-" + username);
        page.click("#btn-create-operator");
        page.waitForURL("**/admin/operators/new");
        assertThat(page.locator("#flash-error")).containsText("memerlukan Klien API");
        page.navigate(baseUrl() + "/admin/operators");
        assertThat(page.locator("#operator-row-" + username)).hasCount(0);
    }

    private String newDeveloper(ApiClientService.Credentials client) {
        String username = "dev" + unique();
        operatorService.create(username, "Developer " + username, username + "@example.test",
                "rahasia-panjang-" + username, Grants.CLIENT_CREDENTIALS, client.client().getId());
        return username;
    }

    private void loginAsDeveloper(String username, String password) {
        jdbcTemplate.update("update app_user set must_change_password = false where username = ?", username);
        page.navigate(baseUrl() + "/login");
        page.fill("#username", username);
        page.fill("#password", password);
        page.click("#btn-login");
        page.waitForURL("**/developer");
    }

    private int tokenStatus(String clientId, String secret) {
        return given().port(port).auth().preemptive().basic(clientId, secret)
                .formParam("grant_type", "client_credentials").post("/oauth2/token").statusCode();
    }

    private APIResponse post(String path) {
        String token = page.locator("input[name=_csrf]").first().inputValue();
        return page.request().post(baseUrl() + path, RequestOptions.create()
                .setForm(FormData.create().set("_csrf", token).set("enabled", "false"))
                .setMaxRedirects(0));
    }
}
