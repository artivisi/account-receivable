package com.artivisi.accountreceivable.ui;

import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;

/** Registering an API client: the secret appears once, and it works at the token endpoint. */
class ApiClientUiTest extends PlaywrightTestBase {

    @Test
    void anAdminRegistersAClient_seesTheSecretOnce_andCanDisableIt() {
        String code = "app-ui-" + unique();
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/api-clients");
        assertThat(page.locator("#page-title")).containsText("Klien API");
        page.fill("#api-client-code", code);
        page.fill("#api-client-name", "Aplikasi Akademik");
        page.click("#btn-create-api-client");

        assertThat(page.locator("#issued-code")).hasText(code);
        String clientId = page.locator("#issued-client-id").textContent();
        String secret = page.locator("#issued-secret").textContent();
        assertThat(page.locator("#api-client-state-" + code)).hasText("AKTIF");

        given().port(port).auth().preemptive().basic(clientId, secret)
                .formParam("grant_type", "client_credentials").post("/oauth2/token").then().statusCode(200);

        // Shown once: a reload no longer carries it.
        page.reload();
        assertThat(page.locator("#issued-credentials")).hasCount(0);

        page.click("#btn-toggle-api-client-" + code);
        assertThat(page.locator("#api-client-state-" + code)).hasText("NONAKTIF");
        given().port(port).auth().preemptive().basic(clientId, secret)
                .formParam("grant_type", "client_credentials").post("/oauth2/token").then().statusCode(401);
    }
}
