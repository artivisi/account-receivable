package com.artivisi.accountreceivable.web;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    /** The start page of the role: a DEVELOPER has one page, everyone else the admin UI. */
    @GetMapping("/")
    public String home(Authentication authentication) {
        boolean developer = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_DEVELOPER"));
        return developer ? "redirect:/developer" : "redirect:/admin";
    }

    @GetMapping("/login")
    public String login() {
        return "login";
    }
}
