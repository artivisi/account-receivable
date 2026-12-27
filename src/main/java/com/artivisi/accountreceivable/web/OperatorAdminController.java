package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.entity.Permission;
import com.artivisi.accountreceivable.service.ApiClientService;
import com.artivisi.accountreceivable.service.OperatorService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Set;

/**
 * Admin UI users: the list, the form for a new one, and one page per user holding everything that
 * can be changed about it. All of it needs MANAGE_USERS (SecurityConfig).
 */
@Controller
@RequestMapping("/admin/operators")
public class OperatorAdminController {

    private final OperatorService service;
    private final ApiClientService apiClients;

    public OperatorAdminController(OperatorService service, ApiClientService apiClients) {
        this.service = service;
        this.apiClients = apiClients;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("operators", service.list());
        model.addAttribute("permissions", Permission.values());
        return "admin/operator/list";
    }

    @GetMapping("/new")
    public String newForm(Model model) {
        model.addAttribute("permissions", Permission.values());
        model.addAttribute("clients", apiClients.list());
        return "admin/operator/form";
    }

    @PostMapping
    public String create(@RequestParam String username, @RequestParam String displayName,
                         @RequestParam String email, @RequestParam String password,
                         @RequestParam(required = false) Set<Permission> permissions,
                         @RequestParam(required = false) String apiClientId, RedirectAttributes ra) {
        try {
            String id = service.create(username, displayName, email, password, permissions, apiClientId).getId();
            ra.addFlashAttribute("msg", "Pengguna " + username + " berhasil dibuat");
            return "redirect:/admin/operators/" + id;
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/operators/new";
        }
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable String id, Model model) {
        model.addAttribute("operator", service.get(id));
        model.addAttribute("permissions", Permission.values());
        model.addAttribute("clients", apiClients.list());
        return "admin/operator/detail";
    }

    @PostMapping("/{id}/permissions")
    public String setPermissions(@PathVariable String id,
                                 @RequestParam(required = false) Set<Permission> permissions,
                                 @RequestParam(required = false) String apiClientId, RedirectAttributes ra) {
        try {
            service.setPermissions(id, permissions, apiClientId);
            ra.addFlashAttribute("msg", "Hak akses sudah disimpan dan berlaku setelah pengguna login ulang");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators/" + id;
    }

    @PostMapping("/{id}/enabled")
    public String setEnabled(@PathVariable String id, @RequestParam boolean enabled, RedirectAttributes ra) {
        try {
            service.setEnabled(id, enabled);
            ra.addFlashAttribute("msg", "Status pengguna sudah diubah");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators/" + id;
    }

    @PostMapping("/{id}/email")
    public String setEmail(@PathVariable String id, @RequestParam String email, RedirectAttributes ra) {
        try {
            service.setEmail(id, email);
            ra.addFlashAttribute("msg", "Email pengguna sudah disimpan");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators/" + id;
    }

    @PostMapping("/{id}/reset-password")
    public String resetPassword(@PathVariable String id, @RequestParam String password, RedirectAttributes ra) {
        try {
            service.resetPassword(id, password);
            ra.addFlashAttribute("msg",
                    "Kata sandi sementara sudah dipasang; pengguna wajib menggantinya saat login berikutnya");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators/" + id;
    }
}
