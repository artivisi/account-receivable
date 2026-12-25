package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.entity.UserRole;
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
        model.addAttribute("roles", UserRole.values());
        model.addAttribute("clients", apiClients.list());
        return "admin/operator/list";
    }

    @PostMapping
    public String create(@RequestParam String username, @RequestParam String displayName,
                         @RequestParam UserRole role, @RequestParam String email,
                         @RequestParam(required = false) String apiClientId,
                         @RequestParam String password, RedirectAttributes ra) {
        try {
            if (role == UserRole.DEVELOPER) {
                service.createDeveloper(username, displayName, email, apiClientId, password);
            } else if (apiClientId != null && !apiClientId.isBlank()) {
                throw new com.artivisi.accountreceivable.exception.InvalidRequestException(
                        "Klien API hanya untuk role DEVELOPER");
            } else {
                service.create(username, displayName, role, email, password);
            }
            ra.addFlashAttribute("msg", "Operator " + username + " berhasil dibuat");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators";
    }

    @PostMapping("/{id}/enabled")
    public String setEnabled(@PathVariable String id, @RequestParam boolean enabled, RedirectAttributes ra) {
        service.setEnabled(id, enabled);
        ra.addFlashAttribute("msg", "Status operator sudah diubah");
        return "redirect:/admin/operators";
    }

    @PostMapping("/{id}/resolve-unapplied-cash")
    public String setResolveUnappliedCash(@PathVariable String id, @RequestParam boolean granted,
                                          RedirectAttributes ra) {
        service.setResolveUnappliedCash(id, granted);
        ra.addFlashAttribute("msg", granted
                ? "Hak Kas Belum Teralokasi sudah diberikan dan aktif setelah pengguna login ulang"
                : "Hak Kas Belum Teralokasi sudah dicabut dan tidak berlaku lagi setelah pengguna login ulang");
        return "redirect:/admin/operators";
    }

    @PostMapping("/{id}/email")
    public String setEmail(@PathVariable String id, @RequestParam String email, RedirectAttributes ra) {
        try {
            service.setEmail(id, email);
            ra.addFlashAttribute("msg", "Email operator sudah disimpan");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators";
    }

    @PostMapping("/{id}/reset-password")
    public String resetPassword(@PathVariable String id, @RequestParam String password, RedirectAttributes ra) {
        try {
            service.resetPassword(id, password);
            ra.addFlashAttribute("msg", "Kata sandi sementara sudah dipasang; operator wajib menggantinya saat login berikutnya");
        } catch (RuntimeException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/operators";
    }
}
