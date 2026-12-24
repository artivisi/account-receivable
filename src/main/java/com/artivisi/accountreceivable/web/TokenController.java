package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.service.ApiClientService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * OAuth 2.0 token endpoint, client credentials grant only (RFC 6749 sections 4.4 and 5). The client
 * authenticates with HTTP Basic or with {@code client_id} / {@code client_secret} in the form body.
 */
@RestController
public class TokenController {

    private static final String BASIC = "Basic ";

    private final ApiClientService apiClients;

    public TokenController(ApiClientService apiClients) {
        this.apiClients = apiClients;
    }

    @PostMapping(value = "/oauth2/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "grant_type", required = false) String grantType,
            @RequestParam(value = "client_id", required = false) String clientId,
            @RequestParam(value = "client_secret", required = false) String clientSecret) {
        if (grantType == null) {
            return error(400, "invalid_request", "grant_type is required");
        }
        if (!"client_credentials".equals(grantType)) {
            return error(400, "unsupported_grant_type", "Only client_credentials is supported");
        }
        String id = clientId;
        String secret = clientSecret;
        if (authorization != null && authorization.regionMatches(true, 0, BASIC, 0, BASIC.length())) {
            String[] pair = decode(authorization.substring(BASIC.length()).strip());
            if (pair == null) {
                return error(401, "invalid_client", "Malformed Basic credentials");
            }
            id = pair[0];
            secret = pair[1];
        }
        Optional<ApiClientService.IssuedToken> issued = apiClients.issueToken(id, secret);
        if (issued.isEmpty()) {
            return error(401, "invalid_client", "Unknown client, wrong secret, or client disabled");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", issued.get().token());
        body.put("token_type", "Bearer");
        body.put("expires_in", issued.get().expiresInSeconds());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static String[] decode(String encoded) {
        try {
            String pair = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            int colon = pair.indexOf(':');
            return colon < 0 ? null : new String[]{pair.substring(0, colon), pair.substring(colon + 1)};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String code, String description) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("error_description", description);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (status == 401) {
            builder.header(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"account-receivable\"");
        }
        return builder.body(body);
    }
}
