package com.artivisi.accountreceivable.config;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Required password-reset settings; a missing value fails startup. */
@Validated
@ConfigurationProperties(prefix = "ar.password-reset")
public record ArPasswordResetProperties(
        /** Public base URL of the application; the mailed link starts with it. */
        @NotBlank @Pattern(regexp = "https?://.*[^/]", message = "must be an http(s) URL without a trailing slash")
        String baseUrl,
        /** Sender address of the mail. */
        @NotBlank @Email String mailFrom,
        /** Lifetime of a mailed link. */
        @Min(5) long tokenTtlMinutes
) {
}
