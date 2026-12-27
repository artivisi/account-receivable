package com.artivisi.accountreceivable.config;

import com.artivisi.accountreceivable.entity.Permission;
import com.artivisi.accountreceivable.repository.AppUserRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Form-login security for the admin UI, token security for the JSON API. {@code /admin/**} needs a
 * logged-in user. {@code /api/**} needs a Bearer token of a registered API client ({@link ApiTokenFilter};
 * tokens come from {@code POST /oauth2/token}, client credentials grant) and never accepts a browser
 * session. The gateway webhook is HMAC-verified in its controller. CSRF protects admin forms and is
 * off for the API, the webhook and the token endpoint. The password-reset pages are open: whoever
 * holds a mailed link is the user, and has no session yet.
 *
 * <p>{@code /actuator/**} is open here and exposes health only; a deployment keeps it off the public
 * site at its reverse proxy.
 *
 * <p>The session's authorities are the user's {@link Permission}s, by name. Reading is one
 * permission and enforced by HTTP method: every change in the admin UI is a POST, so
 * VIEW_RECEIVABLES opens the GET pages and nothing else. Each POST belongs to one permission; what
 * is not listed below belongs to MANAGE_RECEIVABLES. The new/edit form pages are GETs that lead
 * only to a POST, so they are refused too rather than shown and then rejected on submit. Hiding
 * the buttons in the templates is only so a user is not offered what will be refused.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(AppUserRepository repository) {
        return username -> repository.findByUsername(username)
                .map(u -> User.withUsername(u.getUsername())
                        .password(u.getPasswordHash())
                        .authorities(u.getPermissions().stream().map(Permission::name).toArray(String[]::new))
                        .disabled(!u.isEnabled())
                        .build())
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user: " + username));
    }

    @Bean
    public SecurityFilterChain securityFilterChain(org.springframework.security.config.annotation.web.builders.HttpSecurity http,
                                                   com.artivisi.accountreceivable.service.ApiClientService apiClients)
            throws Exception {
        http
                // Not a bean: as one it would also be registered as a servlet filter and run twice.
                .addFilterBefore(new ApiTokenFilter(apiClients),
                        org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/css/**", "/js/**", "/img/**", "/login", "/error").permitAll()
                        .requestMatchers("/forgot-password", "/reset-password").permitAll()
                        .requestMatchers("/webhooks/**", "/actuator/**", "/oauth2/token").permitAll()
                        .requestMatchers("/api", "/api/**").hasAuthority(ApiClientAuthentication.AUTHORITY)
                        .requestMatchers("/admin/operators/**").hasAuthority(Permission.MANAGE_USERS.name())
                        .requestMatchers("/admin/api-clients/**").hasAuthority(Permission.MANAGE_API_CLIENTS.name())
                        .requestMatchers("/developer", "/developer/**")
                                .hasAuthority(Permission.API_CLIENT_CREDENTIALS.name())
                        .requestMatchers(HttpMethod.POST, "/admin/cash-applications/*/debtor",
                                "/admin/cash-applications/*/allocate", "/admin/cash-applications/*/refund")
                                .hasAuthority(Permission.RESOLVE_UNAPPLIED_CASH.name())
                        .requestMatchers(HttpMethod.POST, "/admin/invoices/*/payments",
                                "/admin/anomalies/*/book-payment")
                                .hasAuthority(Permission.RECORD_PAYMENT.name())
                        .requestMatchers(HttpMethod.POST, "/admin/invoices/*/credit-notes",
                                "/admin/invoices/*/write-off", "/admin/invoices/*/keep")
                                .hasAuthority(Permission.CREDIT_AND_WRITE_OFF.name())
                        .requestMatchers(HttpMethod.GET, "/admin/*/new", "/admin/*/*/edit", "/admin/bulk-uploads/**")
                                .hasAuthority(Permission.MANAGE_RECEIVABLES.name())
                        .requestMatchers(HttpMethod.GET, "/admin", "/admin/**")
                                .hasAuthority(Permission.VIEW_RECEIVABLES.name())
                        .requestMatchers("/admin", "/admin/**").hasAuthority(Permission.MANAGE_RECEIVABLES.name())
                        .anyRequest().authenticated())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**", "/webhooks/**", "/oauth2/token"))
                // Always to "/", which sends each user to the first page it may open (HomeController).
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/", true).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout").permitAll());
        return http.build();
    }
}
