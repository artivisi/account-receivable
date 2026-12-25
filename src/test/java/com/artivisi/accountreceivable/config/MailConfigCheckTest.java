package com.artivisi.accountreceivable.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MailConfigCheckTest {

    @Test
    void authNeedsBothCredentials() {
        assertThatCode(() -> new MailConfigCheck(true, "user", "secret").check()).doesNotThrowAnyException();
        assertThatThrownBy(() -> new MailConfigCheck(true, "user", "").check())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("required");
        assertThatThrownBy(() -> new MailConfigCheck(true, "", "").check())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void relayByAddressTakesNone() {
        assertThatCode(() -> new MailConfigCheck(false, "", "").check()).doesNotThrowAnyException();
        assertThatThrownBy(() -> new MailConfigCheck(false, "user", "secret").check())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("must be unset");
    }
}
