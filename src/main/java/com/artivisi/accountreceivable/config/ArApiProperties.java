package com.artivisi.accountreceivable.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Required API settings; a missing value fails startup. */
@Validated
@ConfigurationProperties(prefix = "ar.api")
public record ArApiProperties(
        /** Lifetime of an access token issued at {@code /oauth2/token}. */
        @Min(60) long tokenTtlSeconds
) {
}
