package com.artivisi.accountreceivable.ui;

import com.artivisi.accountreceivable.support.Grants;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** Password reset by a mailed link: asking for one, using it, and every way a link stops working. */
class PasswordResetUiTest extends PlaywrightTestBase {

    private static final Pattern LINK = Pattern.compile(Pattern.quote(RESET_BASE_URL) + "(/reset-password\\?token=[A-Za-z0-9_-]+)");

    @Test
    void mailedLink_setsNewPassword_andWorksOnce() throws Exception {
        String username = newOperator();
        String link = requestLink(username);

        page.navigate(link);
        assertThat(page.locator("#reset-password-username")).hasText(username);
        page.fill("#newPassword", "kata-sandi-baru-" + username);
        page.fill("#confirmPassword", "kata-sandi-baru-" + username);
        page.click("#btn-reset-password");
        page.waitForURL("**/login?reset");
        assertThat(page.locator("#login-reset")).isVisible();

        // The old password is gone, and the forced first-login change with it: the user has just
        // chosen a password.
        page.fill("#username", username);
        page.fill("#password", "kata-sandi-baru-" + username);
        page.click("#btn-login");
        page.waitForURL("**/admin");
        assertThat(page.locator("#current-user")).hasText(username);

        page.navigate(link);
        assertThat(page.locator("#reset-password-invalid")).isVisible();
        assertThat(page.locator("#reset-password-form")).hasCount(0);

        assertThat(jdbcTemplate.queryForList(
                "select event_type from audit_event where entity_id = (select id from app_user where username = ?)"
                        + " order by created_at", String.class, username))
                .contains("OPERATOR_PASSWORD_RESET_REQUESTED", "OPERATOR_PASSWORD_RESET_BY_EMAIL");
    }

    @Test
    void loginPage_linksToTheRequestForm() {
        page.navigate(baseUrl() + "/login");
        page.click("#link-forgot-password");
        page.waitForURL("**/forgot-password");
        assertThat(page.locator("#forgot-password-form")).isVisible();
    }

    @Test
    void unknownAddress_getsTheSameAnswer_andNoMail() {
        String address = "nobody" + unique() + "@example.test";
        submitRequest(address);
        assertThat(page.locator("#forgot-password-sent")).isVisible();
        assertThat(mailsTo(address)).isEmpty();
    }

    @Test
    void disabledUser_getsNoMail() {
        String username = newOperator();
        jdbcTemplate.update("update app_user set enabled = false where username = ?", username);
        submitRequest(addressOf(username));
        assertThat(page.locator("#forgot-password-sent")).isVisible();
        assertThat(mailsTo(addressOf(username))).isEmpty();
    }

    @Test
    void secondRequestWithinAMinute_sendsNothing() {
        String username = newOperator();
        submitRequest(addressOf(username));
        submitRequest(addressOf(username));
        assertThat(page.locator("#forgot-password-sent")).isVisible();
        assertThat(mailsTo(addressOf(username))).hasSize(1);
    }

    @Test
    void laterRequest_replacesTheEarlierLink() throws Exception {
        String username = newOperator();
        String first = requestLink(username);
        // Past the flood window.
        jdbcTemplate.update("update password_reset_token set issued_at = issued_at - interval '2 minutes'"
                + " where id_app_user = (select id from app_user where username = ?)", username);
        submitRequest(addressOf(username));
        List<MimeMessage> mails = mailsTo(addressOf(username));
        assertThat(mails).hasSize(2);

        page.navigate(first);
        assertThat(page.locator("#reset-password-invalid")).isVisible();
        page.navigate(linkIn(mails.get(1)));
        assertThat(page.locator("#reset-password-form")).isVisible();
    }

    @Test
    void expiredLink_isRefused_onOpeningAndOnSubmitting() throws Exception {
        String username = newOperator();
        String link = requestLink(username);
        page.navigate(link);
        assertThat(page.locator("#reset-password-form")).isVisible();

        jdbcTemplate.update("update password_reset_token set expires_at = now() - interval '1 second'"
                + " where id_app_user = (select id from app_user where username = ?)", username);
        page.fill("#newPassword", "kata-sandi-baru-" + username);
        page.fill("#confirmPassword", "kata-sandi-baru-" + username);
        page.click("#btn-reset-password");
        assertThat(page.locator("#reset-password-invalid")).isVisible();

        page.navigate(link);
        assertThat(page.locator("#reset-password-invalid")).isVisible();
        assertThat(passwordHashOf(username)).isEqualTo(originalHash(username));
    }

    @Test
    void mismatchedConfirmation_keepsTheLinkUsable() throws Exception {
        String username = newOperator();
        page.navigate(requestLink(username));
        page.fill("#newPassword", "kata-sandi-baru-" + username);
        page.fill("#confirmPassword", "kata-sandi-lain-" + username);
        page.click("#btn-reset-password");
        assertThat(page.locator("#reset-password-error")).containsText("tidak sama");
        assertThat(page.locator("#reset-password-form")).isVisible();
    }

    @Test
    void unknownToken_andNoToken_showTheInvalidNotice() {
        page.navigate(baseUrl() + "/reset-password?token=not-a-token");
        assertThat(page.locator("#reset-password-invalid")).isVisible();
        page.navigate(baseUrl() + "/reset-password");
        assertThat(page.locator("#reset-password-invalid")).isVisible();
    }

    @Test
    void adminSetsAnOperatorsAddress_whichThenReceivesTheLink() {
        String username = "op" + unique();
        // Through the service with an address, then the address is replaced on the screen.
        String id = operatorService.create(username, "Operator " + username,
                "lama-" + username + "@example.test", "rahasia-panjang-" + username, Grants.STAFF, null).getId();
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators/" + id);
        page.fill("#input-email", "Baru-" + username + "@Example.Test");
        page.click("#btn-set-email");
        assertThat(page.locator("#flash-msg")).containsText("Email pengguna sudah disimpan");
        assertThat(page.locator("#input-email")).hasValue("baru-" + username + "@example.test");

        context.clearCookies();
        submitRequest("baru-" + username + "@example.test");
        assertThat(mailsTo("baru-" + username + "@example.test")).hasSize(1);
        assertThat(mailsTo("lama-" + username + "@example.test")).isEmpty();
    }

    @Test
    void addressOfAnotherUser_isRefused() {
        String first = newOperator();
        String second = newOperator();
        loginAsAdmin();
        page.navigate(baseUrl() + "/admin/operators");
        page.click("#btn-edit-operator-" + second);
        page.fill("#input-email", addressOf(first));
        page.click("#btn-set-email");
        assertThat(page.locator("#flash-error")).containsText(first);
        assertThat(page.locator("#input-email")).hasValue(addressOf(second));
    }

    private final java.util.Map<String, String> originalHashes = new java.util.HashMap<>();

    private String newOperator() {
        String username = "reset" + unique();
        operatorService.create(username, "Operator " + username, addressOf(username),
                "rahasia-panjang-" + username, Grants.STAFF, null);
        originalHashes.put(username, passwordHashOf(username));
        return username;
    }

    private String originalHash(String username) {
        return originalHashes.get(username);
    }

    private String passwordHashOf(String username) {
        return jdbcTemplate.queryForObject("select password_hash from app_user where username = ?",
                String.class, username);
    }

    private static String addressOf(String username) {
        return username + "@example.test";
    }

    private void submitRequest(String address) {
        page.navigate(baseUrl() + "/forgot-password");
        page.fill("#email", address);
        page.click("#btn-forgot-password");
        page.waitForSelector("#forgot-password-sent, #forgot-password-error");
    }

    /** Asks for a link and returns it, pointed at this test's port. */
    private String requestLink(String username) throws Exception {
        submitRequest(addressOf(username));
        assertThat(page.locator("#forgot-password-sent")).isVisible();
        List<MimeMessage> mails = mailsTo(addressOf(username));
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).getSubject()).isEqualTo("Atur ulang kata sandi Accounts Receivable");
        assertThat(mails.get(0).getFrom()[0].toString()).isEqualTo("ar@example.test");
        return linkIn(mails.get(0));
    }

    private String linkIn(MimeMessage mail) throws Exception {
        Matcher m = LINK.matcher(mail.getContent().toString());
        assertThat(m.find()).as("mail carries a link under the configured base URL").isTrue();
        return baseUrl() + m.group(1);
    }

    private static List<MimeMessage> mailsTo(String address) {
        return Arrays.stream(MAIL.getReceivedMessages()).filter(m -> {
            try {
                Address[] to = m.getRecipients(Message.RecipientType.TO);
                return to != null && Arrays.stream(to).anyMatch(a -> a.toString().equalsIgnoreCase(address));
            } catch (jakarta.mail.MessagingException e) {
                throw new IllegalStateException(e);
            }
        }).toList();
    }
}
