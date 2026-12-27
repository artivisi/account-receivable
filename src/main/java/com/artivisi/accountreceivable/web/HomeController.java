package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.entity.Permission;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    /**
     * The start page of the logged-in user: the receivables dashboard for whoever may read it,
     * otherwise the first page the user's permissions open.
     */
    @GetMapping("/")
    public String home(Authentication authentication) {
        java.util.Set<String> held = authentication.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .collect(java.util.stream.Collectors.toSet());
        if (held.contains(Permission.VIEW_RECEIVABLES.name())) {
            return "redirect:/admin";
        }
        if (held.contains(Permission.MANAGE_USERS.name())) {
            return "redirect:/admin/operators";
        }
        if (held.contains(Permission.MANAGE_API_CLIENTS.name())) {
            return "redirect:/admin/api-clients";
        }
        if (held.contains(Permission.API_CLIENT_CREDENTIALS.name())) {
            return "redirect:/developer";
        }
        throw new org.springframework.security.access.AccessDeniedException(
                "User " + authentication.getName() + " holds no permission");
    }

    @GetMapping("/login")
    public String login() {
        return "login";
    }
}
