package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.service.ApiClientService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Registers the applications that may call {@code /api}. ADMIN only (SecurityConfig). A secret is
 * passed to the page once, as a flash attribute, after creation or rotation.
 */
@Controller
@RequestMapping("/admin/api-clients")
public class ApiClientAdminController {

    private final ApiClientService service;

    public ApiClientAdminController(ApiClientService service) {
        this.service = service;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("clients", service.list());
        return "admin/api-client/list";
    }

    @PostMapping
    public String create(@RequestParam String code, @RequestParam String name, RedirectAttributes ra) {
        try {
            ra.addFlashAttribute("issued", service.create(code.strip(), name));
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/api-clients";
    }

    @PostMapping("/{id}/rotate-secret")
    public String rotateSecret(@PathVariable String id, RedirectAttributes ra) {
        ra.addFlashAttribute("issued", service.rotateSecret(id));
        return "redirect:/admin/api-clients";
    }

    @PostMapping("/{id}/enabled")
    public String setEnabled(@PathVariable String id, @RequestParam boolean enabled, RedirectAttributes ra) {
        service.setEnabled(id, enabled);
        ra.addFlashAttribute("msg", enabled ? "Klien API sudah diaktifkan" : "Klien API sudah dinonaktifkan");
        return "redirect:/admin/api-clients";
    }
}
