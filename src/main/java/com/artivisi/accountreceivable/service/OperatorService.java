package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.entity.ApiClient;
import com.artivisi.accountreceivable.entity.AppUser;
import com.artivisi.accountreceivable.entity.Permission;
import com.artivisi.accountreceivable.exception.DuplicateException;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.exception.NotFoundException;
import com.artivisi.accountreceivable.repository.ApiClientRepository;
import com.artivisi.accountreceivable.repository.AppUserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

@Service
public class OperatorService {

    private static final java.util.regex.Pattern EMAIL =
            java.util.regex.Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private final AppUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final ApiClientRepository apiClients;

    public OperatorService(AppUserRepository repository, PasswordEncoder passwordEncoder,
                           AuditService auditService, ApiClientRepository apiClients) {
        this.apiClients = apiClients;
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<AppUser> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public AppUser get(String id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("User not found: " + id));
    }

    /**
     * A new user with the permissions stated. {@code apiClientId} is the client whose secret the user
     * may replace: required with API_CLIENT_CREDENTIALS, refused without it.
     */
    @Transactional
    public AppUser create(String username, String displayName, String email, String password,
                          Set<Permission> permissions, String apiClientId) {
        if (repository.existsByUsername(username)) {
            throw new DuplicateException("Username sudah digunakan: " + username);
        }
        String address = normalizeEmail(email);
        if (address == null) {
            throw new InvalidRequestException("Email wajib diisi");
        }
        requireEmailFree(address, null);
        validatePassword(password);
        Set<Permission> granted = ordered(permissions);
        ApiClient client = clientFor(granted, apiClientId);
        AppUser user = new AppUser();
        user.setUsername(username);
        user.setDisplayName(displayName);
        user.getPermissions().addAll(granted);
        user.setApiClient(client);
        user.setEmail(address);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEnabled(true);
        user.setMustChangePassword(true);
        AppUser saved = repository.save(user);
        auditService.record("OPERATOR_CREATED", "AppUser", saved.getId(),
                "username=" + username + grantDetail(granted, client));
        return saved;
    }

    /**
     * Replaces the user's permissions and API client. Takes effect at the user's next login, because
     * a session keeps the authorities it was opened with.
     */
    @Transactional
    public void setPermissions(String id, Set<Permission> permissions, String apiClientId) {
        AppUser user = get(id);
        Set<Permission> granted = ordered(permissions);
        ApiClient client = clientFor(granted, apiClientId);
        if (user.isEnabled() && user.has(Permission.MANAGE_USERS) && !granted.contains(Permission.MANAGE_USERS)) {
            requireAnotherUserManager(id);
        }
        user.getPermissions().clear();
        user.getPermissions().addAll(granted);
        user.setApiClient(client);
        auditService.record("OPERATOR_PERMISSIONS_SET", "AppUser", id,
                "username=" + user.getUsername() + grantDetail(granted, client));
    }

    /** The API client of a user who holds API_CLIENT_CREDENTIALS, read from the database on every call. */
    @Transactional(readOnly = true)
    public ApiClient clientOfDeveloper(String username) {
        AppUser user = repository.findByUsername(username)
                .orElseThrow(() -> new NotFoundException("User not found: " + username));
        if (!user.has(Permission.API_CLIENT_CREDENTIALS) || user.getApiClient() == null) {
            throw new IllegalStateException("User " + username + " holds no API client credentials");
        }
        return user.getApiClient();
    }

    private static Set<Permission> ordered(Set<Permission> permissions) {
        if (permissions == null || permissions.isEmpty()) {
            throw new InvalidRequestException("Pilih minimal satu hak akses");
        }
        Set<Permission> granted = new TreeSet<>(permissions);
        for (Permission p : granted) {
            if (p.needsView() && !granted.contains(Permission.VIEW_RECEIVABLES)) {
                throw new InvalidRequestException("Hak " + p.getLabel() + " memerlukan hak "
                        + Permission.VIEW_RECEIVABLES.getLabel());
            }
        }
        return granted;
    }

    /** The client that goes with the permissions: one with API_CLIENT_CREDENTIALS, none without. */
    private ApiClient clientFor(Set<Permission> granted, String apiClientId) {
        boolean stated = apiClientId != null && !apiClientId.isBlank();
        if (!granted.contains(Permission.API_CLIENT_CREDENTIALS)) {
            if (stated) {
                throw new InvalidRequestException("Klien API hanya untuk hak "
                        + Permission.API_CLIENT_CREDENTIALS.getLabel());
            }
            return null;
        }
        if (!stated) {
            throw new InvalidRequestException("Hak " + Permission.API_CLIENT_CREDENTIALS.getLabel()
                    + " memerlukan Klien API");
        }
        return apiClients.findById(apiClientId)
                .orElseThrow(() -> new NotFoundException("API client not found: " + apiClientId));
    }

    private static String grantDetail(Set<Permission> granted, ApiClient client) {
        return " permissions=" + granted + (client == null ? "" : " client=" + client.getCode());
    }

    /** Refuses the change that would leave no enabled user able to manage users. */
    private void requireAnotherUserManager(String exceptUserId) {
        if (repository.countOtherEnabledHolders(Permission.MANAGE_USERS, exceptUserId) == 0) {
            throw new InvalidRequestException("Pengguna ini satu-satunya pengguna aktif dengan hak "
                    + Permission.MANAGE_USERS.getLabel() + ". Berikan hak tersebut kepada pengguna lain terlebih dahulu");
        }
    }

    /** Admin sets a temporary password; the operator must replace it at next login. */
    @Transactional
    public void resetPassword(String id, String temporaryPassword) {
        validatePassword(temporaryPassword);
        AppUser user = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found: " + id));
        user.setPasswordHash(passwordEncoder.encode(temporaryPassword));
        user.setMustChangePassword(true);
        auditService.record("OPERATOR_PASSWORD_RESET", "AppUser", id, "username=" + user.getUsername());
    }

    @Transactional
    public void changeOwnPassword(String username, String currentPassword, String newPassword) {
        AppUser user = repository.findByUsername(username)
                .orElseThrow(() -> new NotFoundException("User not found: " + username));
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new InvalidRequestException("Kata sandi saat ini salah");
        }
        validatePassword(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        auditService.record("OPERATOR_PASSWORD_CHANGED", "AppUser", user.getId(),
                "username=" + user.getUsername());
    }

    /** The one password rule, shared with the mailed reset. */
    public static void validatePassword(String password) {
        if (password == null || password.length() < 12) {
            throw new InvalidRequestException("Kata sandi minimal 12 karakter");
        }
    }

    /** Sets or, with a blank value, removes the address a reset link is mailed to. */
    @Transactional
    public void setEmail(String id, String email) {
        AppUser user = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found: " + id));
        String address = normalizeEmail(email);
        if (address != null) {
            requireEmailFree(address, id);
        }
        user.setEmail(address);
        auditService.record("OPERATOR_EMAIL_SET", "AppUser", id,
                "username=" + user.getUsername() + (address == null ? " removed" : ""));
    }

    /** Lower case and trimmed; null for blank. Refuses what is not an address. */
    public static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String address = email.strip().toLowerCase(java.util.Locale.ROOT);
        if (address.length() > 255 || !EMAIL.matcher(address).matches()) {
            throw new InvalidRequestException("Alamat email tidak valid");
        }
        return address;
    }

    private void requireEmailFree(String address, String exceptUserId) {
        repository.findByEmail(address)
                .filter(other -> !other.getId().equals(exceptUserId))
                .ifPresent(other -> {
                    throw new DuplicateException("Email sudah digunakan pengguna lain: " + other.getUsername());
                });
    }

    @Transactional
    public void setEnabled(String id, boolean enabled) {
        AppUser user = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found: " + id));
        if (!enabled && user.isEnabled() && user.has(Permission.MANAGE_USERS)) {
            requireAnotherUserManager(id);
        }
        user.setEnabled(enabled);
        auditService.record("OPERATOR_" + (enabled ? "ENABLED" : "DISABLED"), "AppUser", id,
                "username=" + user.getUsername());
    }
}
