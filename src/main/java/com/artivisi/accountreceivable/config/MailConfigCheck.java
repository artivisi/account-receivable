package com.artivisi.accountreceivable.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SMTP credentials follow {@code mail.smtp.auth}: both set when it is true, neither when it is
 * false. A relay that admits the server by address takes no login, and credentials left in the
 * configuration for it would be a secret nobody uses. Fail loud, at startup.
 */
@Component
public class MailConfigCheck {

    private final boolean auth;
    private final String username;
    private final String password;

    public MailConfigCheck(@Value("${spring.mail.properties.mail.smtp.auth}") boolean auth,
                           @Value("${spring.mail.username}") String username,
                           @Value("${spring.mail.password}") String password) {
        this.auth = auth;
        this.username = username;
        this.password = password;
    }

    @PostConstruct
    void check() {
        boolean hasUsername = username != null && !username.isBlank();
        boolean hasPassword = password != null && !password.isBlank();
        if (auth && !(hasUsername && hasPassword)) {
            throw new IllegalStateException(
                    "spring.mail.username and spring.mail.password are required when mail.smtp.auth is true");
        }
        if (!auth && (hasUsername || hasPassword)) {
            throw new IllegalStateException(
                    "spring.mail.username and spring.mail.password must be unset when mail.smtp.auth is false");
        }
    }
}
