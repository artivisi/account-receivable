package com.artivisi.accountreceivable.config;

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
 * <p>VIEWER is enforced here, by HTTP method, and not by hiding buttons: every change in the admin
 * UI is a POST, so a VIEWER gets the GET pages and nothing else. The new/edit form pages are GETs
 * that lead only to a POST, so they are refused too rather than shown and then rejected on submit.
 * Hiding the buttons in the templates is only so a VIEWER is not offered what will be refused.
 */
@Configuration
public class SecurityConfig {

    /**
     * Allocating or refunding a parked payment. An authority of its own, granted per user
     * ({@code app_user.resolve_unapplied_cash}): no role carries it, ADMIN included.
     */
    public static final String RESOLVE_UNAPPLIED_CASH = "RESOLVE_UNAPPLIED_CASH";

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(AppUserRepository repository) {
        return username -> repository.findByUsername(username)
                .map(u -> User.withUsername(u.getUsername())
                        .password(u.getPasswordHash())
                        .authorities(u.isResolveUnappliedCash()
                                ? new String[]{"ROLE_" + u.getRole().name(), RESOLVE_UNAPPLIED_CASH}
                                : new String[]{"ROLE_" + u.getRole().name()})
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
                        .requestMatchers("/admin/operators/**", "/admin/api-clients/**").hasRole("ADMIN")
                        // A DEVELOPER is in none of the /admin rules below, so it reads no admin page.
                        .requestMatchers("/developer", "/developer/**").hasRole("DEVELOPER")
                        .requestMatchers(HttpMethod.POST, "/admin/cash-applications/*/debtor",
                                "/admin/cash-applications/*/allocate", "/admin/cash-applications/*/refund")
                                .hasAuthority(RESOLVE_UNAPPLIED_CASH)
                        .requestMatchers(HttpMethod.GET, "/admin/*/new", "/admin/*/*/edit", "/admin/bulk-uploads/**")
                                .hasAnyRole("ADMIN", "OPERATOR")
                        .requestMatchers(HttpMethod.GET, "/admin", "/admin/**").hasAnyRole("ADMIN", "OPERATOR", "VIEWER")
                        .requestMatchers("/admin", "/admin/**").hasAnyRole("ADMIN", "OPERATOR")
                        .anyRequest().authenticated())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**", "/webhooks/**", "/oauth2/token"))
                // Always to "/", which sends each role to its own start page (HomeController).
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/", true).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout").permitAll());
        return http.build();
    }
}
