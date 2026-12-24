package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.config.ArApiProperties;
import com.artivisi.accountreceivable.entity.ApiClient;
import com.artivisi.accountreceivable.entity.ApiToken;
import com.artivisi.accountreceivable.exception.DuplicateException;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.exception.NotFoundException;
import com.artivisi.accountreceivable.repository.ApiClientRepository;
import com.artivisi.accountreceivable.repository.ApiTokenRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * API clients and their tokens (OAuth 2.0 client credentials, RFC 6749 section 4.4).
 *
 * <p>Tokens are opaque and kept as a SHA-256, so there is no signing key to deploy or rotate and a
 * disabled client is refused on its next request. The secret is 256 random bits, kept as BCrypt, and
 * returned in plain exactly once: by {@link #create} and by {@link #rotateSecret}.
 */
@Service
public class ApiClientService {

    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{1,48}[a-z0-9]");
    private static final int NAME_MAX = 150;

    private final ApiClientRepository clients;
    private final ApiTokenRepository tokens;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final ArApiProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public ApiClientService(ApiClientRepository clients, ApiTokenRepository tokens,
                            PasswordEncoder passwordEncoder, AuditService auditService,
                            ArApiProperties properties, Clock clock) {
        this.clients = clients;
        this.tokens = tokens;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.properties = properties;
        this.clock = clock;
    }

    /** A client with the secret it was just given. The secret exists nowhere else in plain. */
    public record Credentials(ApiClient client, String secret) {
    }

    public record IssuedToken(String token, long expiresInSeconds) {
    }

    @Transactional(readOnly = true)
    public List<ApiClient> list() {
        return clients.findAllByOrderByCodeAsc();
    }

    @Transactional
    public Credentials create(String code, String name) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw new InvalidRequestException("Client code must be 3-50 characters of a-z, 0-9 and '-'");
        }
        if (name == null || name.isBlank() || name.strip().length() > NAME_MAX) {
            throw new InvalidRequestException("Client name is required, at most " + NAME_MAX + " characters");
        }
        if (clients.existsByCode(code)) {
            throw new DuplicateException("Client code already exists: " + code);
        }
        String secret = randomValue();
        ApiClient client = new ApiClient();
        client.setCode(code);
        client.setName(name.strip());
        client.setClientId(code + "-" + randomValue().substring(0, 12));
        client.setSecretHash(passwordEncoder.encode(secret));
        client.setEnabled(true);
        client.setSecretRotatedAt(Instant.now(clock));
        ApiClient saved = clients.save(client);
        auditService.record("API_CLIENT_CREATED", "ApiClient", saved.getId(), "code=" + code);
        return new Credentials(saved, secret);
    }

    /** Replaces the secret and drops every token issued under the old one. */
    @Transactional
    public Credentials rotateSecret(String id) {
        ApiClient client = byId(id);
        String secret = randomValue();
        client.setSecretHash(passwordEncoder.encode(secret));
        client.setSecretRotatedAt(Instant.now(clock));
        tokens.deleteByClient(id);
        auditService.record("API_CLIENT_SECRET_ROTATED", "ApiClient", id, "code=" + client.getCode());
        return new Credentials(client, secret);
    }

    @Transactional
    public void setEnabled(String id, boolean enabled) {
        ApiClient client = byId(id);
        client.setEnabled(enabled);
        if (!enabled) {
            tokens.deleteByClient(id);
        }
        auditService.record(enabled ? "API_CLIENT_ENABLED" : "API_CLIENT_DISABLED", "ApiClient", id,
                "code=" + client.getCode());
    }

    /** Empty when the credentials are not those of an enabled client; the caller answers 401. */
    @Transactional
    public Optional<IssuedToken> issueToken(String clientId, String secret) {
        if (clientId == null || secret == null) {
            return Optional.empty();
        }
        Optional<ApiClient> found = clients.findByClientId(clientId);
        if (found.isEmpty() || !found.get().isEnabled()
                || !passwordEncoder.matches(secret, found.get().getSecretHash())) {
            return Optional.empty();
        }
        Instant now = Instant.now(clock);
        tokens.deleteExpired(now);
        String value = randomValue();
        ApiToken token = new ApiToken();
        token.setApiClient(found.get());
        token.setTokenHash(sha256(value));
        token.setExpiresAt(now.plusSeconds(properties.tokenTtlSeconds()));
        tokens.save(token);
        return Optional.of(new IssuedToken(value, properties.tokenTtlSeconds()));
    }

    /** The enabled client a live token belongs to. */
    @Transactional(readOnly = true)
    public Optional<ApiClient> authenticate(String tokenValue) {
        return tokens.findByTokenHash(sha256(tokenValue))
                .filter(t -> t.getExpiresAt().isAfter(Instant.now(clock)))
                .map(ApiToken::getApiClient)
                .filter(ApiClient::isEnabled);
    }

    @Transactional(readOnly = true)
    public ApiClient byId(String id) {
        return clients.findById(id).orElseThrow(() -> new NotFoundException("API client not found: " + id));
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
