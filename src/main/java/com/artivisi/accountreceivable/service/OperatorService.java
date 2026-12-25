package com.artivisi.accountreceivable.service;

import com.artivisi.accountreceivable.entity.ApiClient;
import com.artivisi.accountreceivable.entity.AppUser;
import com.artivisi.accountreceivable.entity.UserRole;
import com.artivisi.accountreceivable.exception.DuplicateException;
import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.exception.NotFoundException;
import com.artivisi.accountreceivable.repository.ApiClientRepository;
import com.artivisi.accountreceivable.repository.AppUserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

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

    @Transactional
    public AppUser create(String username, String displayName, UserRole role, String email, String password) {
        if (role == UserRole.DEVELOPER) {
            throw new InvalidRequestException("Pengguna DEVELOPER wajib memiliki Klien API");
        }
        return newUser(username, displayName, role, email, null, password);
    }

    /** A DEVELOPER, bound to the API client of the application that person maintains. */
    @Transactional
    public AppUser createDeveloper(String username, String displayName, String email, String apiClientId,
                                   String password) {
        if (apiClientId == null || apiClientId.isBlank()) {
            throw new InvalidRequestException("Pengguna DEVELOPER wajib memiliki Klien API");
        }
        ApiClient client = apiClients.findById(apiClientId)
                .orElseThrow(() -> new NotFoundException("API client not found: " + apiClientId));
        return newUser(username, displayName, UserRole.DEVELOPER, email, client, password);
    }

    /** The API client of a DEVELOPER, read from the database on every call. */
    @Transactional(readOnly = true)
    public ApiClient clientOfDeveloper(String username) {
        AppUser user = repository.findByUsername(username)
                .orElseThrow(() -> new NotFoundException("User not found: " + username));
        if (user.getRole() != UserRole.DEVELOPER || user.getApiClient() == null) {
            throw new IllegalStateException("User " + username + " is not a DEVELOPER with an API client");
        }
        return user.getApiClient();
    }

    private AppUser newUser(String username, String displayName, UserRole role, String email, ApiClient client,
                            String password) {
        if (repository.existsByUsername(username)) {
            throw new DuplicateException("Username sudah digunakan: " + username);
        }
        String address = normalizeEmail(email);
        if (address == null) {
            throw new InvalidRequestException("Email wajib diisi");
        }
        requireEmailFree(address, null);
        validatePassword(password);
        AppUser user = new AppUser();
        user.setUsername(username);
        user.setDisplayName(displayName);
        user.setRole(role);
        user.setApiClient(client);
        user.setEmail(address);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEnabled(true);
        user.setMustChangePassword(true);
        AppUser saved = repository.save(user);
        auditService.record("OPERATOR_CREATED", "AppUser", saved.getId(), "username=" + username + " role=" + role
                + (client == null ? "" : " client=" + client.getCode()));
        return saved;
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

    /**
     * Grant or withdraw the right to allocate and refund parked payments. Takes effect at the
     * user's next login, because a session keeps the authorities it was opened with.
     */
    @Transactional
    public void setResolveUnappliedCash(String id, boolean granted) {
        AppUser user = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found: " + id));
        user.setResolveUnappliedCash(granted);
        auditService.record("OPERATOR_RESOLVE_UNAPPLIED_CASH_" + (granted ? "GRANTED" : "WITHDRAWN"),
                "AppUser", id, "username=" + user.getUsername());
    }

    @Transactional
    public void setEnabled(String id, boolean enabled) {
        AppUser user = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found: " + id));
        user.setEnabled(enabled);
        auditService.record("OPERATOR_" + (enabled ? "ENABLED" : "DISABLED"), "AppUser", id,
                "username=" + user.getUsername());
    }
}
