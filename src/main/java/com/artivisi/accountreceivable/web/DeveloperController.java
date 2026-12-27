package com.artivisi.accountreceivable.web;

import com.artivisi.accountreceivable.service.ApiClientService;
import com.artivisi.accountreceivable.service.OperatorService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The page of a user who holds API_CLIENT_CREDENTIALS: the API client of the application that person maintains, and the
 * replacement of its secret. The client is read off the logged-in user on every request and never
 * taken from the request, so there is no id to tamper with.
 */
@Controller
@RequestMapping("/developer")
public class DeveloperController {

    private final OperatorService operators;
    private final ApiClientService apiClients;

    public DeveloperController(OperatorService operators, ApiClientService apiClients) {
        this.operators = operators;
        this.apiClients = apiClients;
    }

    @GetMapping
    public String page(Authentication authentication, Model model) {
        model.addAttribute("client", operators.clientOfDeveloper(authentication.getName()));
        return "developer";
    }

    @PostMapping("/rotate-secret")
    public String rotateSecret(Authentication authentication, RedirectAttributes ra) {
        String clientId = operators.clientOfDeveloper(authentication.getName()).getId();
        ra.addFlashAttribute("issued", apiClients.rotateSecret(clientId));
        return "redirect:/developer";
    }
}
