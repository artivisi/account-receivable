package com.artivisi.accountreceivable.config;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

/** A request authenticated by an API client's token. Its name, the client code, is the audit actor. */
public class ApiClientAuthentication extends AbstractAuthenticationToken {

    public static final String AUTHORITY = "API_CLIENT";

    private final String clientDbId;
    private final String code;

    public ApiClientAuthentication(String clientDbId, String code) {
        super(List.of(new SimpleGrantedAuthority(AUTHORITY)));
        this.clientDbId = clientDbId;
        this.code = code;
        setAuthenticated(true);
    }

    /** Primary key of the {@code api_client} row. */
    public String clientDbId() {
        return clientDbId;
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public Object getPrincipal() {
        return code;
    }
}
