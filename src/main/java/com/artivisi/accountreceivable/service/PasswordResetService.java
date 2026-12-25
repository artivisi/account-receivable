package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.config.ArPasswordResetProperties;
import com.artivisi.accountreceivable.entity.AppUser;
import com.artivisi.accountreceivable.entity.PasswordResetToken;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.repository.AppUserRepository;
import com.artivisi.accountreceivable.repository.PasswordResetTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Password reset by a mailed link, for admin UI users who have an email address on record.
 *
 * <p>The link carries 256 random bits and is kept as a SHA-256. It works once, until it expires, and
 * a newer request replaces it. A request for an address nobody has, or a disabled user's, does
 * nothing and looks the same from outside, so the form does not tell who has an account.
 *
 * <p>The mail is sent inside the request. A send that fails is an error the requester sees and the
 * log records: nothing is queued and nothing retries by itself.
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    /** A second request inside this window sends nothing: one address cannot be flooded. */
    static final Duration MIN_INTERVAL = Duration.ofMinutes(1);

    private final AppUserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final PasswordEncoder passwordEncoder;
    private final JavaMailSender mailSender;
    private final AuditService auditService;
    private final ArPasswordResetProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(AppUserRepository users, PasswordResetTokenRepository tokens,
                                PasswordEncoder passwordEncoder, JavaMailSender mailSender,
                                AuditService auditService, ArPasswordResetProperties properties, Clock clock) {
        this.users = users;
        this.tokens = tokens;
        this.passwordEncoder = passwordEncoder;
        this.mailSender = mailSender;
        this.auditService = auditService;
        this.properties = properties;
        this.clock = clock;
    }

    public long linkLifetimeMinutes() {
        return properties.tokenTtlMinutes();
    }

    /**
     * Mails a link to the enabled user with this address. Returns normally when there is none.
     *
     * @throws org.springframework.mail.MailException when the mail could not be handed to the server;
     *         no link exists then
     */
    @Transactional
    public void request(String email) {
        String address;
        try {
            address = OperatorService.normalizeEmail(email);
        } catch (InvalidRequestException e) {
            return;
        }
        if (address == null) {
            return;
        }
        Optional<AppUser> found = users.findByEmail(address).filter(AppUser::isEnabled);
        if (found.isEmpty()) {
            log.info("Password reset requested for an address no enabled user has");
            return;
        }
        AppUser user = found.get();
        Instant now = Instant.now(clock);
        Optional<PasswordResetToken> previous = tokens.findByUser(user.getId());
        if (previous.isPresent() && previous.get().getIssuedAt().isAfter(now.minus(MIN_INTERVAL))) {
            log.info("Password reset for user '{}' requested again within {}; nothing sent",
                    user.getUsername(), MIN_INTERVAL);
            return;
        }
        tokens.deleteExpired(now);
        tokens.deleteByUser(user.getId());

        String value = randomValue();
        PasswordResetToken token = new PasswordResetToken();
        token.setUser(user);
        token.setTokenHash(sha256(value));
        token.setIssuedAt(now);
        token.setExpiresAt(now.plus(Duration.ofMinutes(properties.tokenTtlMinutes())));
        tokens.save(token);
        auditService.record("OPERATOR_PASSWORD_RESET_REQUESTED", "AppUser", user.getId(),
                "username=" + user.getUsername());

        // Last, so a refused mail rolls the link back: a link nobody received must not exist.
        mailSender.send(mail(user, value));
    }

    /** The user a link belongs to, while it is live. */
    @Transactional(readOnly = true)
    public Optional<AppUser> userOf(String tokenValue) {
        return live(tokenValue).map(PasswordResetToken::getUser);
    }

    /**
     * Sets the password and spends the link.
     *
     * @return false when the link is unknown, used or expired
     */
    @Transactional
    public boolean reset(String tokenValue, String newPassword) {
        OperatorService.validatePassword(newPassword);
        Optional<PasswordResetToken> found = live(tokenValue);
        if (found.isEmpty()) {
            return false;
        }
        AppUser user = found.get().getUser();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        tokens.deleteByUser(user.getId());
        auditService.record("OPERATOR_PASSWORD_RESET_BY_EMAIL", "AppUser", user.getId(),
                "username=" + user.getUsername());
        return true;
    }

    private Optional<PasswordResetToken> live(String tokenValue) {
        if (tokenValue == null || tokenValue.isBlank()) {
            return Optional.empty();
        }
        return tokens.findByTokenHash(sha256(tokenValue))
                .filter(t -> t.getExpiresAt().isAfter(Instant.now(clock)))
                .filter(t -> t.getUser().isEnabled());
    }

    private SimpleMailMessage mail(AppUser user, String tokenValue) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.mailFrom());
        message.setTo(user.getEmail());
        message.setSubject("Atur ulang kata sandi Accounts Receivable");
        message.setText("""
                Ada permintaan untuk mengatur ulang kata sandi akun %s di Accounts Receivable.

                Buka tautan berikut untuk membuat kata sandi baru:
                %s/reset-password?token=%s

                Tautan berlaku %d menit dan hanya dapat digunakan satu kali.

                Email ini dapat diabaikan jika pemilik akun tidak meminta pengaturan ulang. Kata sandi lama tetap berlaku.
                """.formatted(user.getUsername(), properties.baseUrl(), tokenValue, properties.tokenTtlMinutes()));
        return message;
    }

    private String randomValue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
