package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.AbstractIntegrationTest;
import com.artivisi.accountreceivable.service.ApiClientService;
import com.artivisi.accountreceivable.support.ApiClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code /api} is closed to everything but a registered client's token, and what a client does is
 * recorded under its name: the invoices it issues and the payments it reports as booked.
 */
class ApiAuthenticationIntegrationTest extends AbstractIntegrationTest {

    @Autowired ApiClientService apiClients;
    @Autowired JdbcTemplate jdbc;

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private ApiClientService.Credentials register(String name) {
        return apiClients.create("app-" + suffix(), name);
    }

    private String tokenOf(ApiClientService.Credentials c) {
        return given().auth().preemptive().basic(c.client().getClientId(), c.secret())
                .formParam("grant_type", "client_credentials")
                .when().post("/oauth2/token")
                .then().statusCode(200)
                .header("Cache-Control", containsString("no-store"))
                .body("token_type", equalTo("Bearer"))
                .body("expires_in", greaterThan(0))
                .extract().path("access_token");
    }

    @Test
    void withoutAToken_everyApiPathIsRefused() {
        given().header(ANONYMOUS, "1").get("/api/debtors").then().statusCode(401);
        given().header(ANONYMOUS, "1").get("/api/invoices").then().statusCode(401);
        given().header(ANONYMOUS, "1").contentType("application/json").body("{}")
                .post("/api/invoices").then().statusCode(401);
        given().header(ANONYMOUS, "1").post("/api/invoices/x/write-off?reason=x").then().statusCode(401);
        given().header(ANONYMOUS, "1").get("/api/no-such-path").then().statusCode(401);
        // Path variants a matcher might normalise differently from the dispatcher.
        given().header(ANONYMOUS, "1").get("/api/debtors/").then().statusCode(401);
        given().header(ANONYMOUS, "1").urlEncodingEnabled(false).get("/api//debtors").then().statusCode(org.hamcrest.Matchers.oneOf(400, 401));
        given().header(ANONYMOUS, "1").redirects().follow(false).get("/admin/api-clients/")
                .then().statusCode(302);
    }

    @Test
    void anUnknownToken_isRefused() {
        given().header("Authorization", "Bearer not-a-token").get("/api/debtors")
                .then().statusCode(401).header("WWW-Authenticate", containsString("invalid_token"));
    }

    @Test
    void anAdminSession_doesNotOpenTheApi() {
        // The API has no CSRF protection, so a logged-in browser must not be able to call it.
        String session = given().redirects().follow(false)
                .formParam("username", "admin").formParam("password", "admin-secret")
                .formParam("_csrf", csrfToken())
                .cookie("JSESSIONID", csrfSession)
                .post("/login").then().statusCode(302).extract().cookie("JSESSIONID");
        given().header(ANONYMOUS, "1").cookie("JSESSIONID", session)
                .get("/api/debtors").then().statusCode(401);
    }

    private String csrfSession;

    private String csrfToken() {
        var login = given().get("/login").then().statusCode(200).extract();
        csrfSession = login.cookie("JSESSIONID");
        String html = login.asString();
        int at = html.indexOf("name=\"_csrf\"");
        int value = html.indexOf("value=\"", at) + 7;
        return html.substring(value, html.indexOf('"', value));
    }

    @Test
    void clientCredentials_giveATokenThatOpensTheApi() {
        String token = tokenOf(register("Aplikasi Uji"));
        given().header("Authorization", "Bearer " + token).get("/api/debtors").then().statusCode(200);
    }

    @Test
    void credentialsInTheFormBody_areAcceptedToo() {
        var c = register("Aplikasi Uji Form");
        given().formParam("grant_type", "client_credentials")
                .formParam("client_id", c.client().getClientId()).formParam("client_secret", c.secret())
                .post("/oauth2/token").then().statusCode(200).body("access_token", notNullValue());
    }

    @Test
    void aWrongSecret_anUnknownClient_andAnotherGrant_areRefused() {
        var c = register("Aplikasi Uji Salah");
        given().auth().preemptive().basic(c.client().getClientId(), "wrong")
                .formParam("grant_type", "client_credentials").post("/oauth2/token")
                .then().statusCode(401).body("error", equalTo("invalid_client"));
        given().auth().preemptive().basic("nobody", c.secret())
                .formParam("grant_type", "client_credentials").post("/oauth2/token")
                .then().statusCode(401).body("error", equalTo("invalid_client"));
        given().auth().preemptive().basic(c.client().getClientId(), c.secret())
                .formParam("grant_type", "password").post("/oauth2/token")
                .then().statusCode(400).body("error", equalTo("unsupported_grant_type"));
        given().auth().preemptive().basic(c.client().getClientId(), c.secret())
                .contentType("application/x-www-form-urlencoded").post("/oauth2/token")
                .then().statusCode(400).body("error", equalTo("invalid_request"));
    }

    @Test
    void disablingAClient_stopsItsTokenAtOnce_andRefusesANewOne() {
        var c = register("Aplikasi Uji Nonaktif");
        String token = tokenOf(c);
        apiClients.setEnabled(c.client().getId(), false);

        given().header("Authorization", "Bearer " + token).get("/api/debtors").then().statusCode(401);
        given().auth().preemptive().basic(c.client().getClientId(), c.secret())
                .formParam("grant_type", "client_credentials").post("/oauth2/token").then().statusCode(401);
    }

    @Test
    void rotatingTheSecret_endsTheOldSecretAndItsTokens() {
        var c = register("Aplikasi Uji Rotasi");
        String oldToken = tokenOf(c);
        var rotated = apiClients.rotateSecret(c.client().getId());

        given().header("Authorization", "Bearer " + oldToken).get("/api/debtors").then().statusCode(401);
        given().auth().preemptive().basic(c.client().getClientId(), c.secret())
                .formParam("grant_type", "client_credentials").post("/oauth2/token").then().statusCode(401);
        given().header("Authorization", "Bearer " + tokenOf(rotated)).get("/api/debtors").then().statusCode(200);
    }

    @Test
    void anExpiredToken_isRefused() {
        var c = register("Aplikasi Uji Kedaluwarsa");
        String token = tokenOf(c);
        jdbc.update("update api_token set expires_at = now() - interval '1 second' where id_api_client = ?",
                c.client().getId());
        given().header("Authorization", "Bearer " + token).get("/api/debtors").then().statusCode(401);
    }

    @Test
    void neitherTheSecretNorTheToken_isStoredInPlain() {
        var c = register("Aplikasi Uji Simpan");
        String token = tokenOf(c);
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from api_client where secret_hash = ?", Integer.class, c.secret()));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from api_token where token_hash = ?", Integer.class, token));
    }

    @Test
    void anInvoiceIssuedByAClient_recordsThatClientAsItsSource() {
        var c = register("Aplikasi Akademik Uji");
        String token = tokenOf(c);
        String n = suffix();
        ApiClient api = new ApiClient(port, GATEWAY_CLIENT_SECRET);
        api.debtor("DEB-SRC-" + n, "Debitur " + n, null, null, "ACTIVE");
        api.invoiceType("SRC" + n, "Tipe SRC" + n, true);

        String id = given().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Map.of("debtorCode", "DEB-SRC-" + n, "invoiceTypeCode", "SRC" + n,
                        "issueDate", LocalDate.now().toString(), "dueDate", LocalDate.now().plusDays(30).toString(),
                        "lines", java.util.List.of(ApiClient.line("Biaya", 1, 500_000))))
                .post("/api/invoices").then().statusCode(201).extract().path("id");

        assertEquals(c.client().getId(),
                jdbc.queryForObject("select id_api_client from invoice where id = ?", String.class, id));
        assertEquals(c.client().getCode(), jdbc.queryForObject(
                "select actor from audit_event where entity_id = ? and event_type = 'INVOICE_ISSUED'", String.class, id));
    }

    /** A paid invoice; returns the bank reference of its payment. */
    private String paidPayment() {
        String n = suffix();
        ApiClient api = new ApiClient(port, GATEWAY_CLIENT_SECRET);
        api.debtor("DEB-BK-" + n, "Debitur " + n, null, null, "ACTIVE");
        api.invoiceType("BK" + n, "Tipe BK" + n, true);
        String id = api.issueSingle("DEB-BK-" + n, "BK" + n, 750_000, LocalDate.now(), LocalDate.now().plusDays(30)).path("id");
        api.openCharge(id);
        settleGatewayCharge(id);
        String reference = "BANK-BK-" + n;
        api.webhook(id, "PAYMENT_RECEIVED", "PAID", 750_000, reference);
        return reference;
    }

    @Test
    void aClientReportsItsBooking_andThePaymentCarriesTheTransactionId() {
        var c = register("Aplikasi Penagihan Uji");
        String token = tokenOf(c);
        String reference = paidPayment();

        given().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Map.of("transactionId", "TRX-0001"))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(204);
        // Saying it again changes nothing.
        given().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Map.of("transactionId", "TRX-0001"))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(204);

        Map<String, Object> row = jdbc.queryForMap(
                "select upstream_transaction_id, id_upstream_client, upstream_booked_at from cash_application where payment_reference = ?",
                reference);
        assertEquals("TRX-0001", row.get("upstream_transaction_id"));
        assertEquals(c.client().getId(), row.get("id_upstream_client"));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_event where event_type = 'PAYMENT_BOOKED_UPSTREAM' and detail like ?",
                Integer.class, "reference=" + reference + " %"));
    }

    @Test
    void aSecondDifferentBooking_isRefused() {
        String token = tokenOf(register("Aplikasi Penagihan Uji 2"));
        String reference = paidPayment();
        given().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Map.of("transactionId", "TRX-A"))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(204);

        given().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Map.of("transactionId", "TRX-B"))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(409);
        given().header("Authorization", "Bearer " + tokenOf(register("Aplikasi Lain Uji"))).contentType("application/json")
                .body(Map.of("transactionId", "TRX-A"))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(409);
    }

    @Test
    void aBooking_closesTheMissingUpstreamFlag() {
        String token = tokenOf(register("Aplikasi Penagihan Uji 3"));
        String reference = paidPayment();
        given().queryParam("note", "not booked upstream").post("/api/cash-applications/{ref}/upstream-missing", reference)
                .then().statusCode(204);

        given().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Map.of("transactionId", "TRX-LATE"))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(204);

        Map<String, Object> row = jdbc.queryForMap(
                "select upstream_cleared_at, upstream_cleared_note from cash_application where payment_reference = ?", reference);
        assertEquals(true, row.get("upstream_cleared_at") != null);
        assertEquals(true, row.get("upstream_cleared_note").toString().contains("TRX-LATE"));
    }

    @Test
    void aBookingWithoutATransactionId_orForAnUnknownPayment_isRefused() {
        String token = tokenOf(register("Aplikasi Penagihan Uji 4"));
        String reference = paidPayment();
        given().header("Authorization", "Bearer " + token).contentType("application/json").body(Map.of("transactionId", " "))
                .put("/api/payments/{ref}/upstream-booking", reference).then().statusCode(400);
        given().header("Authorization", "Bearer " + token).contentType("application/json").body(Map.of("transactionId", "TRX-X"))
                .put("/api/payments/{ref}/upstream-booking", "NO-SUCH-" + suffix()).then().statusCode(404);
        assertNull(jdbc.queryForObject(
                "select upstream_transaction_id from cash_application where payment_reference = ?", String.class, reference));
    }
}
