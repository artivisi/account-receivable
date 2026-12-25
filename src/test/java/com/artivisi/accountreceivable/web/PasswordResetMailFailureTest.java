package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.AbstractIntegrationTest;
import com.artivisi.accountreceivable.entity.UserRole;
import com.artivisi.accountreceivable.service.OperatorService;
import com.artivisi.accountreceivable.service.PasswordResetService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/** A mail the server refuses is an error to the requester, and leaves no link behind. */
class PasswordResetMailFailureTest extends AbstractIntegrationTest {

    @MockitoBean
    JavaMailSender mailSender;

    @Autowired
    PasswordResetService service;

    @Autowired
    OperatorService operatorService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void refusedMail_fails_andLeavesNoToken() {
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));
        operatorService.create("mailfail", "Mail Failure", UserRole.OPERATOR, "mailfail@example.test",
                "rahasia-panjang-mailfail");

        assertThatThrownBy(() -> service.request("mailfail@example.test")).isInstanceOf(MailSendException.class);

        assertThat(jdbcTemplate.queryForObject("select count(*) from password_reset_token t"
                + " join app_user u on u.id = t.id_app_user where u.username = 'mailfail'", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from audit_event"
                + " where event_type = 'OPERATOR_PASSWORD_RESET_REQUESTED'"
                + " and entity_id = (select id from app_user where username = 'mailfail')", Integer.class)).isZero();
    }
}
