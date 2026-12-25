package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.exception.InvalidRequestException;
import com.artivisi.accountreceivable.service.PasswordResetService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Password reset by a mailed link: ask for one at {@code /forgot-password}, use it at
 * {@code /reset-password}. Both are open to a visitor without a session.
 */
@Controller
public class PasswordResetController {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetController.class);

    private final PasswordResetService service;

    public PasswordResetController(PasswordResetService service) {
        this.service = service;
    }

    @GetMapping("/forgot-password")
    public String requestForm() {
        return "forgot-password";
    }

    @PostMapping("/forgot-password")
    public String request(@RequestParam String email, Model model) {
        try {
            service.request(email);
        } catch (MailException e) {
            log.error("Password-reset mail could not be sent", e);
            model.addAttribute("error",
                    "Email tidak dapat dikirim karena gangguan pada server email. Hubungi administrator.");
            return "forgot-password";
        }
        // The same answer whether or not the address belongs to a user.
        model.addAttribute("sent", true);
        model.addAttribute("minutes", service.linkLifetimeMinutes());
        return "forgot-password";
    }

    @GetMapping("/reset-password")
    public String resetForm(@RequestParam(required = false) String token, Model model,
                            HttpServletResponse response) {
        keepLinkPrivate(response);
        return show(token, model);
    }

    @PostMapping("/reset-password")
    public String reset(@RequestParam String token, @RequestParam String newPassword,
                        @RequestParam String confirmPassword, Model model, HttpServletResponse response) {
        keepLinkPrivate(response);
        if (!newPassword.equals(confirmPassword)) {
            model.addAttribute("error", "Kata sandi baru dan konfirmasinya tidak sama");
            return show(token, model);
        }
        try {
            if (!service.reset(token, newPassword)) {
                return show(token, model);
            }
        } catch (InvalidRequestException e) {
            model.addAttribute("error", e.getMessage());
            return show(token, model);
        }
        return "redirect:/login?reset";
    }

    private String show(String token, Model model) {
        service.userOf(token).ifPresent(user -> {
            model.addAttribute("token", token);
            model.addAttribute("username", user.getUsername());
        });
        return "reset-password";
    }

    /** The token is in the address: keep it out of caches and out of any Referer header. */
    private static void keepLinkPrivate(HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");
    }
}
